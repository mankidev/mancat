package com.mancat.ui;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mancat.R;
import com.mancat.app.L;
import com.mancat.local.Trace;
import com.mancat.source.Finder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class SourceSheet {

    private static final String[] ORDER = {"Series info", "Description", "Categories", "Category weights", "Characters", "Staff", "Chapters", "Gallery", "User lists", "Your taste", "Similar series", "Requests"};

    private final Activity a;
    private final FrameLayout over;
    private final DragSheet panel;

    private SourceSheet(Activity a, int id, String title) {
        this.a = a;
        this.series = id;
        FrameLayout root = a.findViewById(android.R.id.content);
        over = new FrameLayout(a);
        View dim = new View(a);
        dim.setBackgroundColor(0x99000000);
        dim.setOnClickListener(v -> close());
        over.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        int h = (int) (a.getResources().getDisplayMetrics().heightPixels * 0.9f);
        panel = new DragSheet(a, h, dim, this::close);
        GradientDrawable bg = new GradientDrawable();
        float r = Ui.dp(a, 16);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        bg.setColor(0xFF141414);
        panel.setBackground(bg);
        View grip = new View(a);
        grip.setBackground(Ui.round(a, 0x40FFFFFF, 2));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(Ui.dp(a, 36), Ui.dp(a, 4));
        gl.gravity = Gravity.CENTER_HORIZONTAL;
        gl.topMargin = Ui.dp(a, 10);
        panel.addView(grip, gl);


        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Ui.dp(a, 20), Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 8));
        LinearLayout names = new LinearLayout(a);
        names.setOrientation(LinearLayout.VERTICAL);
        TextView t = Ui.text(a, 18, 600, Ui.WHITE);
        t.setText(L.t("Where the data comes from"));
        names.addView(t);
        TextView sub = Ui.line(a, 13, 400, Ui.DIM);
        sub.setText(title);
        names.addView(sub);
        head.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView copy = Ui.icon(a, R.drawable.ic_copy, 20, Ui.WHITE);
        copy.setScaleType(ImageView.ScaleType.CENTER);
        copy.setContentDescription(L.t("Copy log"));
        copy.setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) a.getSystemService(Activity.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("mancat sources", plain(title, collect(id))));
            android.widget.Toast.makeText(a, L.t("Log copied"), android.widget.Toast.LENGTH_SHORT).show();
        });
        head.addView(copy, new LinearLayout.LayoutParams(Ui.dp(a, 44), Ui.dp(a, 44)));
        panel.addView(head);

        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        panel.grid = scroll;
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), Ui.dp(a, 32));
        scroll.addView(col);
        fill(col, id);
        watch(col, id, 0);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        over.addView(panel, new FrameLayout.LayoutParams(-1, h, Gravity.BOTTOM));
        root.addView(over, new FrameLayout.LayoutParams(-1, -1));
        panel.setTranslationY(h);
        panel.animate().translationY(0).setDuration(220).start();
        over.setAlpha(0f);
        over.animate().alpha(1f).setDuration(180).start();
    }

    private boolean ready;
    private final int series;

    private void fill(LinearLayout col, int id) {
        col.removeAllViews();
        Map<String, List<Object>> groups = collect(id);
        if (groups.isEmpty()) {
            TextView none = Ui.text(a, 14, 400, Ui.DIM);
            none.setText(L.t("Nothing recorded yet. Close and reopen this series."));
            none.setPadding(Ui.dp(a, 4), Ui.dp(a, 12), Ui.dp(a, 4), 0);
            col.addView(none);
        }
        for (Map.Entry<String, List<Object>> g : groups.entrySet()) {
            TextView gh = Ui.text(a, 14, 700, 0xFF4CC2FF);
            gh.setText(L.t(g.getKey()) + "  " + g.getValue().size());
            gh.setPadding(Ui.dp(a, 4), Ui.dp(a, 16), 0, Ui.dp(a, 6));
            col.addView(gh);
            List<Trace.Entry> cards = new ArrayList<>();
            for (Object o : g.getValue()) {
                if (o instanceof Trace.Entry) cards.add((Trace.Entry) o);
                else if (((String[]) o).length == 4) col.addView(weightRow((String[]) o));
                else col.addView(row((String[]) o));
            }
            if ("Similar series".equals(g.getKey())) {
                if (cards.isEmpty()) {
                    TextView w = Ui.text(a, 13, 400, Ui.DIM);
                    w.setText(L.t("Similar series are still being worked out, they appear here when ready."));
                    w.setPadding(Ui.dp(a, 4), 0, 0, Ui.dp(a, 8));
                    col.addView(w);
                } else ready = true;
                similarBox(col, id, cards);
            } else if (!cards.isEmpty()) grid(col, cards);
        }
    }

    private void watch(LinearLayout col, int id, int round) {
        if (ready || round > 30) return;
        col.postDelayed(() -> {
            if (over.getParent() == null) return;
            boolean has = false;
            for (Trace.Entry e : Trace.of(id)) if (e.reasons != null) has = true;
            if (has) fill(col, id);
            else watch(col, id, round + 1);
        }, 2000);
    }

    static SourceSheet open(Activity a, int id, String title) {
        return new SourceSheet(a, id, title);
    }

    boolean close() {
        if (over.getParent() == null) return false;
        panel.animate().translationY(panel.full).setDuration(200).start();
        over.animate().alpha(0f).setDuration(200).withEndAction(() -> {
            if (over.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) over.getParent()).removeView(over);
        }).start();
        return true;
    }

    private static Map<String, List<Object>> collect(int id) {
        Map<String, List<Object>> out = new LinkedHashMap<>();
        for (String k : ORDER) out.put(k, new ArrayList<>());
        for (Trace.Entry e : Trace.of(id)) {
            List<Object> l = out.get(e.area);
            if (l == null) {
                l = new ArrayList<>();
                out.put(e.area, l);
            }
            if (e.reasons != null) l.add(e);
            else l.add(new String[]{e.source, e.text, e.ms >= 0 ? e.ms + " ms" : ""});
        }
        for (String[] t : com.mancat.app.App.api().weightLog(id)) out.get("Category weights").add(t[2].isEmpty() ? new String[]{t[0], t[1], ""} : t);
        for (String[] t : com.mancat.app.App.api().tasteLog(id)) out.get("Your taste").add(new String[]{t[0], t[1], ""});
        Finder.Result r = Finder.last(id);
        if (r != null) {
            Map<String, int[]> per = new LinkedHashMap<>();
            Map<String, java.util.Set<String>> langs = new LinkedHashMap<>();
            for (Finder.Entry en : r.entries) for (Finder.Option o : en.options) {
                per.computeIfAbsent(o.source, k -> new int[1])[0]++;
                langs.computeIfAbsent(o.source, k -> new java.util.TreeSet<>()).add(o.lang);
            }
            List<Object> l = out.get("Chapters");
            l.add(new String[]{"Mancat", r.entries.size() + " chapters merged, " + r.searched + "/" + r.total + " sources searched" + (r.done ? "" : ", still searching"), ""});
            for (Map.Entry<String, int[]> e : per.entrySet()) {
                com.mancat.engine.source.SourceInfo info = com.mancat.app.Sources.info(e.getKey());
                String name = info != null && !info.name.isEmpty() ? info.name : e.getKey();
                String host = info != null ? info.host() : null;
                l.add(new String[]{host != null && !host.isEmpty() ? host : name, name + ": " + e.getValue()[0] + " chapters, languages " + langs.get(e.getKey()), ""});
            }
        }
        out.entrySet().removeIf(e -> e.getValue().isEmpty() && !"Similar series".equals(e.getKey()));
        return out;
    }

    private String plain(String title, Map<String, List<Object>> groups) {
        StringBuilder b = new StringBuilder("Mancat sources: ").append(title).append('\n');
        for (Map.Entry<String, List<Object>> g : groups.entrySet()) {
            b.append("\n[").append(g.getKey()).append("]\n");
            for (Object o : g.getValue()) {
                if (o instanceof Trace.Entry) {
                    Trace.Entry te = (Trace.Entry) o;
                    b.append(te.text).append('\n');
                    continue;
                }
                String[] e = (String[]) o;
                if (e.length == 4) {
                    b.append(String.format(java.util.Locale.ROOT, "%3s ", e[2])).append(e[1]).append(" (").append(e[0]).append(": ").append(e[3]).append(")\n");
                    continue;
                }
                b.append("- ").append(e[0]).append(": ").append(e[1]);
                if (!e[2].isEmpty()) b.append(" (").append(e[2]).append(')');
                b.append('\n');
            }
        }
        return b.toString();
    }

    private ImageView logo(String src, int size) {
        ImageView logo = new ImageView(a);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        String domain = Trace.domain(src);
        if ("Cache".equals(src)) {
            logo.setImageResource(R.drawable.ic_history);
            logo.setColorFilter(0xB3FFFFFF);
        } else if ("Mancat".equals(src)) {
            logo.setImageResource(R.drawable.ic_cat_loader);
        } else if (domain != null) {
            com.mancat.image.Images.load(logo, "https://www.google.com/s2/favicons?sz=64&domain=" + domain, Ui.dp(a, Math.max(size, 22)));
        } else {
            logo.setImageResource(R.drawable.ic_compass);
            logo.setColorFilter(0xB3FFFFFF);
        }
        return logo;
    }

    private static final String[] FILTERS = {"Shown", "All", "AniList", "MyAnimeList", "MangaUpdates", "MangaDex", "Lists", "Co-read", "Taste"};

    private static boolean match(String f, String[] r) {
        switch (f) {
            case "Lists":
                return r[1].contains("user lists with");
            case "Co-read":
                return r[1].contains("also read");
            case "Taste":
                return r[1].contains("taste");
            default:
                return f.equals(r[0]);
        }
    }

    private static double strength(String f, Trace.Entry e) {
        if ("All".equals(f) || "Rest".equals(f) || "AniList".equals(f) || "MyAnimeList".equals(f) || "MangaUpdates".equals(f) || "MangaDex".equals(f)) return e.score;
        for (String[] r : e.reasons) if (match(f, r)) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+(?:\\.\\d+)?)%").matcher(r[1]);
            if (m.find()) return Double.parseDouble(m.group(1));
        }
        return e.score;
    }

    private void similarBox(LinearLayout col, int id, List<Trace.Entry> shown) {
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(a);
        hs.addView(chips);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.bottomMargin = Ui.dp(a, 10);
        col.addView(hs, hl);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        col.addView(box);
        List<TextView> all = new ArrayList<>();
        for (String f : FILTERS) {
            TextView chip = Ui.text(a, 13, 600, Ui.WHITE);
            chip.setText(L.t(f));
            chip.setPadding(Ui.dp(a, 12), Ui.dp(a, 6), Ui.dp(a, 12), Ui.dp(a, 6));
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
            cl.setMarginEnd(Ui.dp(a, 6));
            chips.addView(chip, cl);
            all.add(chip);
            chip.setOnClickListener(v -> {
                for (TextView x : all) x.setBackground(Ui.round(a, x == chip ? 0xFF4CC2FF : 0x1AFFFFFF, 14));
                for (TextView x : all) x.setTextColor(x == chip ? 0xFF000000 : Ui.WHITE);
                box.removeAllViews();
                if ("Shown".equals(f)) {
                    grid(box, shown);
                    TextView more = Ui.text(a, 14, 600, 0xFF4CC2FF);
                    more.setText(L.t("Show more"));
                    more.setGravity(Gravity.CENTER);
                    more.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 10));
                    more.setOnClickListener(x -> {
                        box.removeView(more);
                        load(box, id, "Rest");
                    });
                    box.addView(more);
                    return;
                }
                load(box, id, f);
            });
        }
        all.get(0).performClick();
    }

    private void load(LinearLayout box, int id, String f) {
        TextView wait = Ui.text(a, 13, 400, Ui.DIM);
        wait.setText(L.t("Loading..."));
        box.addView(wait);
        new Thread(() -> {
            List<Trace.Entry> pool = com.mancat.app.App.api().simPool(id);
            List<Trace.Entry> pick = new ArrayList<>();
            for (Trace.Entry e : pool) {
                if ("Rest".equals(f)) {
                    if (!e.picked) pick.add(e);
                    continue;
                }
                if ("All".equals(f)) {
                    pick.add(e);
                    continue;
                }
                for (String[] r : e.reasons) if (match(f, r)) {
                    pick.add(e);
                    break;
                }
            }
            pick.sort((x, y) -> Double.compare(strength(f, y), strength(f, x)));
            a.runOnUiThread(() -> {
                if ("Rest".equals(f)) box.removeView(wait);
                else box.removeAllViews();
                if (pool.isEmpty()) {
                    wait.setText(L.t("No candidate list yet. It is saved the next time similar series are worked out."));
                    box.addView(wait);
                    return;
                }
                TextView count = Ui.text(a, 12, 400, Ui.DIM);
                count.setText(pick.size() + " " + L.t("candidates") + ", " + L.t("blue = shown on the series page"));
                count.setPadding(Ui.dp(a, 2), 0, 0, Ui.dp(a, 8));
                box.addView(count);
                LinearLayout list = new LinearLayout(a);
                list.setOrientation(LinearLayout.VERTICAL);
                box.addView(list);
                page(list, box, pick, 0);
            });
        }, "simpool").start();
    }

    private void page(LinearLayout list, LinearLayout box, List<Trace.Entry> pick, int from) {
        int to = Math.min(pick.size(), from + 30);
        List<Trace.Entry> part = new ArrayList<>(pick.subList(from, to));
        TextView more = Ui.text(a, 14, 600, 0xFF4CC2FF);
        more.setText(L.t("Loading..."));
        more.setGravity(Gravity.CENTER);
        more.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 10));
        box.addView(more);
        boolean adult = com.mancat.app.App.prefs().mature();
        new Thread(() -> {
            com.mancat.app.App.api().dress(part);
            a.runOnUiThread(() -> {
                List<Trace.Entry> ok = new ArrayList<>();
                for (Trace.Entry e : part) if (e.title != null && (adult || !e.mature)) ok.add(e);
                grid(list, ok);
                box.removeView(more);
                if (to < pick.size()) {
                    TextView next = Ui.text(a, 14, 600, 0xFF4CC2FF);
                    next.setText(L.t("Load more") + " (" + (pick.size() - to) + ")");
                    next.setGravity(Gravity.CENTER);
                    next.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 10));
                    next.setOnClickListener(v -> {
                        box.removeView(next);
                        page(list, box, pick, to);
                    });
                    box.addView(next);
                }
            });
        }, "simdress").start();
    }

    private void grid(LinearLayout col, List<Trace.Entry> cards) {
        int gap = Ui.dp(a, 8);
        int w = (a.getResources().getDisplayMetrics().widthPixels - Ui.dp(a, 32) - gap * 2) / 3;
        LinearLayout line = null;
        for (int i = 0; i < cards.size(); i++) {
            if (i % 3 == 0) {
                line = new LinearLayout(a);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
                rl.bottomMargin = Ui.dp(a, 12);
                col.addView(line, rl);
            }
            Trace.Entry e = cards.get(i);
            LinearLayout cell = new LinearLayout(a);
            cell.setOrientation(LinearLayout.VERTICAL);
            ImageView img = new ImageView(a);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackground(Ui.round(a, 0xFF1A1A1A, 8));
            img.setClipToOutline(true);
            if (e.cover != null) com.mancat.image.Images.load(img, e.cover, w);
            if (e.picked) {
                GradientDrawable ring = new GradientDrawable();
                ring.setCornerRadius(Ui.dp(a, 8));
                ring.setColor(0xFF1A1A1A);
                ring.setStroke(Ui.dp(a, 2), 0xFF4CC2FF);
                img.setBackground(ring);
                img.setPadding(Ui.dp(a, 2), Ui.dp(a, 2), Ui.dp(a, 2), Ui.dp(a, 2));
            }
            cell.addView(img, new LinearLayout.LayoutParams(w, w * 3 / 2));
            TextView name = Ui.line(a, 12, 600, Ui.WHITE);
            name.setText(e.title);
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(w, -2);
            nl.topMargin = Ui.dp(a, 5);
            cell.addView(name, nl);
            for (String[] r : e.reasons) {
                LinearLayout why = new LinearLayout(a);
                why.setGravity(Gravity.CENTER_VERTICAL);
                why.addView(logo(r[0], 12), new LinearLayout.LayoutParams(Ui.dp(a, 12), Ui.dp(a, 12)));
                TextView t = Ui.line(a, 11, 400, r[2].startsWith("=") ? Ui.WHITE : 0xFFB4B4B4);
                t.setText(r[2]);
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1);
                tl.setMarginStart(Ui.dp(a, 4));
                why.addView(t, tl);
                LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(w, -2);
                wl.topMargin = Ui.dp(a, 2);
                cell.addView(why, wl);
            }
            cell.setClickable(true);
            cell.setOnClickListener(v -> detail(e));
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(w, -2);
            if (i % 3 != 2) cl.setMarginEnd(gap);
            line.addView(cell, cl);
        }
    }

    private void detail(Trace.Entry e) {
        android.app.Dialog d = new android.app.Dialog(a);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.round(a, 0xFF1C1C1C, 14));
        box.setPadding(Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 12));
        TextView h = Ui.text(a, 16, 600, Ui.WHITE);
        h.setText(e.title);
        box.addView(h);
        for (String[] r : e.reasons) {
            String[] row = {r[0], r[1], ""};
            View v = row(row);
            LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(-1, -2);
            vl.topMargin = Ui.dp(a, 8);
            box.addView(v, vl);
        }
        TextView open = Ui.text(a, 14, 600, 0xFF4CC2FF);
        open.setText(L.t("Open series"));
        open.setPadding(0, Ui.dp(a, 14), 0, Ui.dp(a, 4));
        open.setOnClickListener(v -> {
            d.dismiss();
            SeriesActivity.open(a, e.show);
        });
        box.addView(open);
        d.setContentView(box);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            w.setLayout((int) (a.getResources().getDisplayMetrics().widthPixels * 0.9f), android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        d.show();
    }

    private View weightRow(String[] e) {
        LinearLayout r = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(a, 6), Ui.dp(a, 3), Ui.dp(a, 6), Ui.dp(a, 3));
        int score = 0;
        try {
            score = Integer.parseInt(e[2]);
        } catch (NumberFormatException ignored) {
        }
        TextView num = Ui.text(a, 13, 700, score >= 60 ? Ui.WHITE : score >= 30 ? 0xFFC8C8C8 : 0xFF808080);
        num.setText(e[2]);
        num.setGravity(Gravity.END);
        r.addView(num, new LinearLayout.LayoutParams(Ui.dp(a, 30), -2));
        FrameLayout bar = new FrameLayout(a);
        View fill = new View(a);
        fill.setBackground(Ui.round(a, "MangaUpdates".equals(e[0]) ? 0xFFF59E3B : 0xFF4CC2FF, 2));
        bar.setBackground(Ui.round(a, 0x14FFFFFF, 2));
        bar.addView(fill, new FrameLayout.LayoutParams(Ui.dp(a, 40) * Math.max(2, Math.min(100, score)) / 100, -1));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(Ui.dp(a, 40), Ui.dp(a, 4));
        bl.setMarginStart(Ui.dp(a, 8));
        r.addView(bar, bl);
        ImageView logo = logo(e[0], 14);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(Ui.dp(a, 14), Ui.dp(a, 14));
        ll.setMarginStart(Ui.dp(a, 8));
        r.addView(logo, ll);
        TextView name = Ui.line(a, 13, 500, score >= 30 ? Ui.WHITE : 0xFFA0A0A0);
        name.setText(e[1]);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(0, -2, 1);
        nl.setMarginStart(Ui.dp(a, 8));
        r.addView(name, nl);
        r.setOnClickListener(v -> android.widget.Toast.makeText(a, e[1] + ": " + e[3], android.widget.Toast.LENGTH_LONG).show());
        return r;
    }

    private View row(String[] e) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.TOP);
        row.setPadding(Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10));
        row.setBackground(Ui.round(a, 0x0FFFFFFF, 10));
        String src = e[0];
        ImageView logo = logo(src, 22);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(Ui.dp(a, 22), Ui.dp(a, 22));
        ll.topMargin = Ui.dp(a, 1);
        row.addView(logo, ll);
        LinearLayout words = new LinearLayout(a);
        words.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(a);
        TextView name = Ui.text(a, 14, 600, Ui.WHITE);
        name.setText("Cache".equals(src) ? L.t("Cache") : src);
        top.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        if (!e[2].isEmpty()) {
            TextView ms = Ui.text(a, 12, 400, Ui.DIM);
            ms.setText(e[2]);
            top.addView(ms);
        }
        words.addView(top);
        TextView text = Ui.text(a, 13, 400, 0xFFC8C8C8);
        text.setText(e[1]);
        text.setTextIsSelectable(true);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
        tl.topMargin = Ui.dp(a, 2);
        words.addView(text, tl);
        LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(0, -2, 1);
        wl.setMarginStart(Ui.dp(a, 10));
        row.addView(words, wl);
        LinearLayout wrap = new LinearLayout(a);
        wrap.setPadding(0, 0, 0, Ui.dp(a, 6));
        wrap.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return wrap;
    }
}
