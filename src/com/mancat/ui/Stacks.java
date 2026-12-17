package com.mancat.ui;

import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mancat.api.Api;
import com.mancat.api.Show;
import com.mancat.app.App;
import com.mancat.image.Images;

import java.util.List;

final class Stacks {
    private final android.app.Activity a;
    final LinearLayout box;
    private final LinearLayout row;
    private HorizontalScrollView hs;
    private int shown;
    boolean bare;

    Stacks(SeriesActivity a, Show show) {
        this(a);
        int id = show.id;
        Runnable go = () -> SeriesActivity.FRONT.execute(() -> {
            boolean[] later = {false};
            List<Api.Stack> got;
            try {
                got = App.api().stacks(id, 1500, later);
            } catch (Exception e) {
                return;
            }
            if (!got.isEmpty() || !later[0]) a.runOnUiThread(() -> {
                if (!a.isFinishing()) show(got);
            });
            if (!later[0]) return;
            List<Api.Stack> all;
            try {
                all = App.api().stacks(id);
            } catch (Exception e) {
                return;
            }
            if (all.size() == got.size()) return;
            a.runOnUiThread(() -> {
                if (!a.isFinishing()) show(all);
            });
        });
        if (!com.mancat.app.Data.saving()) {
            go.run();
            return;
        }
        android.view.ViewTreeObserver.OnPreDrawListener[] hold = new android.view.ViewTreeObserver.OnPreDrawListener[1];
        hold[0] = () -> {
            if (onScreen(box)) {
                box.getViewTreeObserver().removeOnPreDrawListener(hold[0]);
                go.run();
            }
            return true;
        };
        box.getViewTreeObserver().addOnPreDrawListener(hold[0]);
    }

    private void keepPlace(int before) {
        android.widget.ScrollView sv = null;
        int top = 0;
        for (View v = box; v != null; ) {
            android.view.ViewParent p = v.getParent();
            if (p instanceof android.widget.ScrollView) {
                sv = (android.widget.ScrollView) p;
                break;
            }
            top += v.getTop();
            v = p instanceof View ? (View) p : null;
        }
        if (sv == null || top >= sv.getScrollY()) return;
        android.widget.ScrollView scroll = sv;
        android.view.ViewTreeObserver.OnPreDrawListener[] once = new android.view.ViewTreeObserver.OnPreDrawListener[1];
        once[0] = () -> {
            box.getViewTreeObserver().removeOnPreDrawListener(once[0]);
            int now = box.getVisibility() == View.VISIBLE ? box.getHeight() : 0;
            if (now != before) scroll.scrollBy(0, now - before);
            return true;
        };
        box.getViewTreeObserver().addOnPreDrawListener(once[0]);
    }

    private static boolean onScreen(View v) {
        if (!v.isAttachedToWindow() || !v.isShown()) return false;
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return at[1] < v.getResources().getDisplayMetrics().heightPixels;
    }

    Stacks(android.app.Activity a) {
        this(a, com.mancat.app.L.t("User lists"));
    }

    Stacks(android.app.Activity a, String title) {
        this.a = a;
        box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(View.GONE);
        TextView h = Ui.text(a, 18, 600, Ui.WHITE);
        h.setText(title);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-2, -2);
        hl.setMargins(0, Ui.dp(a, 22), 0, Ui.dp(a, 12));
        box.addView(h, hl);
        hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        hs.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), 0);
        row = new LinearLayout(a);
        hs.addView(row);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.setMarginStart(-Ui.dp(a, 16));
        sl.setMarginEnd(-Ui.dp(a, 16));
        box.addView(hs, sl);
    }

    private static final java.util.Map<String, String> LOCAL = new java.util.concurrent.ConcurrentHashMap<>();

    static void warmTitles(List<String> names) {
        List<String> need = new java.util.ArrayList<>();
        for (String n : names) if (n != null && !n.trim().isEmpty() && !LOCAL.containsKey(n) && !need.contains(n)) need.add(n);
        if (need.isEmpty()) return;
        MainActivity.IO.execute(() -> {
            List<String> got = com.mancat.app.App.api().listTitles(need, com.mancat.app.App.prefs().mature());
            for (int i = 0; i < need.size() && i < got.size(); i++) LOCAL.put(need.get(i), got.get(i));
        });
    }

    static void toggleTitle(TextView t, String original) {
        t.setOnClickListener(v -> {
            if ("local".equals(t.getTag())) {
                t.setTag(null);
                swap(t, original);
                return;
            }
            String done = LOCAL.get(original);
            if (done != null) {
                if (done.equals(original)) return;
                t.setTag("local");
                swap(t, done);
                return;
            }
            MainActivity.IO.execute(() -> {
                List<String> got = com.mancat.app.App.api().listTitles(java.util.Collections.singletonList(original), com.mancat.app.App.prefs().mature());
                String x = got.isEmpty() ? original : got.get(0);
                LOCAL.put(original, x);
                t.post(() -> {
                    if (x.equals(original) || "local".equals(t.getTag())) return;
                    t.setTag("local");
                    swap(t, x);
                });
            });
        });
    }

    private static void swap(TextView t, String text) {
        t.animate().cancel();
        t.animate().alpha(0f).translationY(-Ui.dp(t.getContext(), 3)).setDuration(90).withEndAction(() -> {
            t.setText(text);
            t.setTranslationY(Ui.dp(t.getContext(), 3));
            t.animate().alpha(1f).translationY(0f).setDuration(160).start();
        }).start();
    }

    void show(List<Api.Stack> got) {
        row.removeAllViews();
        int total = Math.min(30, got.size());
        int early = Math.min(5, total);
        List<String> names = new java.util.ArrayList<>();
        for (int i = 0; i < early; i++) names.add(got.get(i).title);
        warmTitles(names);
        shown = Math.min(2, total);
        for (int i = 0; i < shown; i++) add(got.get(i), i);
        int cw = Ui.dp(a, 70);
        for (int i = shown; i < early; i++) {
            Api.Stack s = got.get(i);
            for (int k = 0; k < Math.min(3, s.covers.size()); k++) Images.prefetch(small(s.covers.get(k), cw), cw);
        }
        hs.setOnScrollChangeListener(shown >= total ? null : (v, x, y, ox, oy) -> {
            if (x <= 0 || shown >= total) return;
            List<String> rest = new java.util.ArrayList<>();
            for (int i = early; i < total; i++) rest.add(got.get(i).title);
            warmTitles(rest);
            for (int i = shown; i < total; i++) add(got.get(i), i);
            shown = total;
        });
        int before = box.getVisibility() == View.VISIBLE ? box.getHeight() : 0;
        box.setVisibility(got.isEmpty() ? View.GONE : View.VISIBLE);
        keepPlace(before);
        hs.post(() -> {
            if (shown >= total || hs.canScrollHorizontally(1)) return;
            List<String> rest = new java.util.ArrayList<>();
            for (int i = early; i < total; i++) rest.add(got.get(i).title);
            warmTitles(rest);
            for (int i = shown; i < total; i++) add(got.get(i), i);
            shown = total;
        });
    }

    private static String small(String url, int w) {
        String mal = "https://cdn.myanimelist.net/images/";
        if (url == null || !url.startsWith(mal) || w >= 110) return url;
        return "https://cdn.myanimelist.net/r/" + w + "x" + (w * 326 / 225) + "/images/" + url.substring(mal.length());
    }

    private void add(Api.Stack s, int index) {
        int cw = Ui.dp(a, 70);
        int ch = cw * 3 / 2;
        int step = Ui.dp(a, 40);
        int w = cw + step * 2;
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        FrameLayout fan = new FrameLayout(a);
        for (int i = Math.min(3, s.covers.size()) - 1; i >= 0; i--) {
            ImageView img = new ImageView(a);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackground(Ui.round(a, 0xFF1A1A1A, 6));
            img.setClipToOutline(true);
            img.setElevation(Ui.dp(a, 3 - i));
            Images.near(img, small(s.covers.get(i), cw), cw);
            FrameLayout.LayoutParams fl = new FrameLayout.LayoutParams(cw, ch - Ui.dp(a, 8) * i);
            fl.leftMargin = step * i;
            fl.topMargin = Ui.dp(a, 4) * i;
            fan.addView(img, fl);
        }
        card.addView(fan, new LinearLayout.LayoutParams(w, ch + Ui.dp(a, 4)));
        TextView t = Ui.text(a, 14, 600, Ui.WHITE);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setText(s.title);
        toggleTitle(t, s.title);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(w, -2);
        tl.topMargin = Ui.dp(a, 8);
        card.addView(t, tl);
        if (!bare) {
            TextView sub = Ui.line(a, 12, 400, 0x99FFFFFF);
            sub.setText(com.mancat.app.L.f("%s series", s.count) + (s.by.isEmpty() ? "" : ", " + s.by));
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(w, -2);
            bl.topMargin = Ui.dp(a, 3);
            card.addView(sub, bl);
        }
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(w, -2);
        if (index > 0) cl.setMarginStart(Ui.dp(a, 16));
        row.addView(card, cl);
        card.setOnClickListener(v -> StackActivity.open(a, s));
    }
}
