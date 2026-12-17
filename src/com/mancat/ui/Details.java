package com.mancat.ui;

import android.app.Activity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mancat.api.Show;
import com.mancat.app.App;
import com.mancat.image.Images;

public final class Details {

    private final Activity a;
    private final Show s;

    Details(Activity a, Show s) {
        this.a = a;
        this.s = s;
    }

    private LinearLayout col;
    private LinearLayout row;
    private int count;
    private int page = 1;
    private boolean loading;
    private boolean ended;
    private final java.util.Set<Integer> seen = new java.util.HashSet<>();

    void similar(LinearLayout col) {
        if (s.info == null) return;
        this.col = col;
        seen.add(s.id);
        TextView h = Ui.text(a, 18, 500, Ui.WHITE);
        h.setText(com.mancat.app.L.t("Similar series"));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-2, -2);
        hl.setMargins(0, Ui.dp(a, 26), 0, Ui.dp(a, 14));
        col.addView(h, hl);
        if (!s.info.later) {
            place();
            return;
        }
        loading = true;
        LinearLayout bones = skeleton();
        col.addView(bones);
        new Thread(() -> {
            try {
                App.api().similar(s);
            } catch (Exception ignored) {
            }
            a.runOnUiThread(() -> {
                loading = false;
                col.removeView(bones);
                if (!a.isFinishing()) place();
            });
            if (s.info.sitesLater) {
                s.info.sitesLater = false;
                java.util.List<Show> extra;
                try {
                    extra = App.api().similarSites(s.id);
                } catch (Exception e) {
                    extra = null;
                }
                java.util.List<Show> got = extra;
                if (got != null && !got.isEmpty()) warm(got);
                if (got != null && !got.isEmpty()) a.runOnUiThread(() -> {
                    if (a.isFinishing()) return;
                    boolean mature = App.prefs().mature();
                    java.util.List<Show> list = new java.util.ArrayList<>();
                    for (Show x : got) {
                        if (x.mature && !mature || !seen.add(x.id)) continue;
                        list.add(x);
                    }
                    if (!list.isEmpty()) drip(list, 0);
                });
            }
        }).start();
    }

    private LinearLayout skeleton() {
        int gap = Ui.dp(a, 10);
        int w = (a.getResources().getDisplayMetrics().widthPixels - Ui.dp(a, 32) - gap * 2) / 3;
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        for (int r = 0; r < 3; r++) {
            LinearLayout line = new LinearLayout(a);
            for (int c = 0; c < 3; c++) {
                LinearLayout cell = new LinearLayout(a);
                cell.setOrientation(LinearLayout.VERTICAL);
                View poster = new View(a);
                poster.setBackground(Ui.round(a, 0x1FFFFFFF, 8));
                cell.addView(poster, new LinearLayout.LayoutParams(w, w * 3 / 2));
                View title = new View(a);
                title.setBackground(Ui.round(a, 0x1FFFFFFF, 4));
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(w * (c == 1 ? 3 : 4) / 5, Ui.dp(a, 13));
                tl.topMargin = Ui.dp(a, 9);
                cell.addView(title, tl);
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(w, -2);
                if (c < 2) cl.setMarginEnd(gap);
                line.addView(cell, cl);
            }
            LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, -2);
            ll.bottomMargin = Ui.dp(a, 16);
            box.addView(line, ll);
        }
        return box;
    }

    private void place() {
        java.util.List<Show> list = new java.util.ArrayList<>();
        boolean mature = App.prefs().mature();
        for (Show x : s.info.similar) {
            if (x.mature && !mature || !seen.add(x.id)) continue;
            list.add(x);
        }
        if (list.isEmpty()) more();
        else drip(list, 0);
    }

    private void drip(java.util.List<Show> list, int from) {
        if (a.isFinishing()) return;
        int to = Math.min(list.size(), from + 6);
        for (int i = from; i < to; i++) add(list.get(i));
        if (to < list.size()) col.postOnAnimation(() -> drip(list, to));
    }

    boolean wantsMore() {
        return col != null && !loading && !ended;
    }

    void more() {
        if (!wantsMore()) return;
        loading = true;
        int next = ++page;
        int id = s.id;
        boolean mature = App.prefs().mature();
        new Thread(() -> {
            java.util.List<Show> got;
            try {
                got = App.api().moreSimilar(id, next, true);
            } catch (Exception e) {
                com.mancat.app.AppLog.add("similar more " + id + " page " + next + " failed: " + e);
                got = null;
            }
            if (got != null && !got.isEmpty() && next < 20 && !com.mancat.app.Data.saving()) new Thread(() -> {
                try {
                    App.api().moreSimilar(id, next + 1, true);
                } catch (Exception ignored) {
                }
            }).start();
            java.util.List<Show> found = got;
            a.runOnUiThread(() -> {
                loading = false;
                if (a.isFinishing()) return;
                if (found == null) {
                    page--;
                    return;
                }
                if (found.isEmpty() || page >= 20) ended = true;
                java.util.List<Show> fresh = new java.util.ArrayList<>();
                for (Show x : found) if ((!x.mature || mature) && seen.add(x.id)) fresh.add(x);
                com.mancat.app.AppLog.add("similar more " + id + " page " + next + ": got " + found.size() + ", new " + fresh.size() + (ended ? ", ended" : ""));
                drip(fresh, 0);
            });
        }).start();
    }

    public static void warmUrls(java.util.List<String> urls) {
        android.content.Context c = App.get();
        int w = (c.getResources().getDisplayMetrics().widthPixels - Ui.dp(c, 32) - Ui.dp(c, 10) * 2) / 3;
        for (int i = 0; i < Math.min(24, urls.size()); i++) com.mancat.image.Images.prefetch(com.mancat.image.Images.small(urls.get(i)), w);
    }

    public static void warm(java.util.List<Show> shows) {
        android.content.Context c = App.get();
        int w = (c.getResources().getDisplayMetrics().widthPixels - Ui.dp(c, 32) - Ui.dp(c, 10) * 2) / 3;
        boolean mature = App.prefs().mature();
        int n = 0;
        for (Show x : shows) {
            if (n >= 24) break;
            if (x.mature && !mature) continue;
            n++;
            com.mancat.image.Images.prefetch(com.mancat.image.Images.small(x.art()), w);
        }
    }

    private void add(Show x) {
        int gap = Ui.dp(a, 10);
        int w = (a.getResources().getDisplayMetrics().widthPixels - Ui.dp(a, 32) - gap * 2) / 3;
        if (count % 3 == 0) {
            row = new LinearLayout(a);
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
            rl.bottomMargin = Ui.dp(a, 16);
            col.addView(row, rl);
        }
        int i = count++;
        LinearLayout cell = new LinearLayout(a);
        cell.setOrientation(LinearLayout.VERTICAL);
        ImageView img = new ImageView(a);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setBackground(Ui.round(a, 0xFF1A1A1A, 8));
        img.setClipToOutline(true);
        Images.near(img, Images.small(x.art()), w);
        cell.addView(img, new LinearLayout.LayoutParams(w, w * 3 / 2));
        TextView t = Ui.line(a, 13, 500, Ui.WHITE);
        t.setText(x.title);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(w, -2);
        tl.topMargin = Ui.dp(a, 7);
        cell.addView(t, tl);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(w, -2);
        if (i % 3 != 2) cl.setMarginEnd(gap);
        row.addView(cell, cl);
        cell.setOnClickListener(v -> {
            App.prefs().addInterest(x.id);
            com.mancat.app.Signals.alike(s.id, x.id);
            SeriesActivity.PREVIEW.put(x.id, x);
            SeriesActivity.open(a, x.id);
        });
        SeriesActivity.warmOn(cell, x.id);
    }
}
