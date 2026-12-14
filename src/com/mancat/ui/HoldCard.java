package com.mancat.ui;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mancat.api.Api;
import com.mancat.app.App;
import com.mancat.image.Images;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.mancat.api.Genres;
import com.mancat.api.Show;

final class HoldCard {
    private final Activity a;
    private final View cell;
    private final ImageView poster;
    private final FrameLayout frame;
    private final ImageView slide;
    private final List<android.graphics.Bitmap> pages = new ArrayList<>();
    private final Runnable cycle = this::nextPage;
    private final Runnable early = this::seek;
    private com.mancat.source.Finder.Result latest;
    private boolean grace;
    private boolean timing;
    private com.mancat.source.Finder.Listener seek;
    private boolean seeking;
    private boolean picked;
    private int shown = -1;
    private boolean loaded;
    private boolean waiting;
    private int pw;
    private int ph;
    private final Show show;
    private Show base;
    private final Runnable opener = this::show;
    private LinearLayout panel;
    private TextView desc;
    private TextView cats;
    private TextView head;
    private View under;
    private volatile String named;
    private boolean open;
    private float downX;
    private float downY;

    private HoldCard(Activity a, View cell, ImageView poster, Show show) {
        this.a = a;
        this.cell = cell;
        this.poster = poster;
        this.show = show;
        frame = new FrameLayout(a);
        ViewGroup parent = (ViewGroup) poster.getParent();
        ViewGroup.LayoutParams lp = poster.getLayoutParams();
        int idx = parent.indexOfChild(poster);
        parent.removeView(poster);
        frame.setBackground(poster.getBackground());
        frame.setClipToOutline(true);
        frame.addView(poster, new FrameLayout.LayoutParams(-1, -1));
        slide = new ImageView(a);
        slide.setScaleType(ImageView.ScaleType.CENTER_CROP);
        slide.setAlpha(0f);
        frame.addView(slide, new FrameLayout.LayoutParams(-1, -1));
        parent.addView(frame, idx, lp);
    }

    static void attach(Activity a, View cell, ImageView poster, Show show) {
        attach(a, cell, poster, show, null);
    }

    static void attach(Activity a, View cell, ImageView poster, Show show, Show base) {
        HoldCard h = new HoldCard(a, cell, poster, show);
        h.base = base;
        int slop = ViewConfiguration.get(a).getScaledTouchSlop();
        cell.setOnTouchListener((v, e) -> {
            float mx = e.getRawX() - h.downX;
            float my = e.getRawY() - h.downY;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    SeriesActivity.warmDeep(show.id);
                    h.downX = e.getRawX();
                    h.downY = e.getRawY();
                    v.removeCallbacks(h.opener);
                    v.postDelayed(h.opener, ViewConfiguration.getLongPressTimeout());
                    v.removeCallbacks(h.early);
                    v.postDelayed(h.early, 150);
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (!h.open && (Math.abs(mx) > slop || Math.abs(my) > slop)) {
                        v.removeCallbacks(h.opener);
                        v.removeCallbacks(h.early);
                    }
                    return h.open;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.removeCallbacks(h.opener);
                    v.removeCallbacks(h.early);
                    if (!h.open) return false;
                    h.hide();
                    v.setPressed(false);
                    ViewParent p = v.getParent();
                    if (p != null) p.requestDisallowInterceptTouchEvent(false);
                    return true;
                default:
                    return h.open;
            }
        });
    }

    private void show() {
        if (open || a.isFinishing()) return;
        ViewGroup root = a.findViewById(android.R.id.content);
        int w = poster.getWidth();
        int h = poster.getHeight();
        if (root == null || w == 0 || h == 0) return;
        int[] p = new int[2];
        int[] r = new int[2];
        poster.getLocationInWindow(p);
        root.getLocationInWindow(r);
        int x = p[0] - r[0];
        int y = p[1] - r[1];
        int gap = Ui.dp(a, 10);
        boolean right = x + w + gap + w <= root.getWidth() - Ui.dp(a, 6);
        int left = right ? x + w + gap : Math.max(Ui.dp(a, 6), x - gap - w);
        View near = neighbor(right);
        if (near != null && near.getWidth() > 0) {
            int[] q = new int[2];
            near.getLocationInWindow(q);
            left = q[0] - r[0];
        }
        panel = build(h);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w + 2, h + 2);
        lp.leftMargin = left - 1;
        lp.topMargin = y - 1;
        root.addView(panel, lp);
        under = near;
        if (under != null) under.animate().alpha(0f).setStartDelay(60).setDuration(160).start();
        open = true;
        ViewParent parent = cell.getParent();
        if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
        cell.setPressed(false);
        cell.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        panel.setPivotX(right ? 0 : w);
        panel.setPivotY(h / 2f);
        panel.setScaleX(0.55f);
        panel.setScaleY(0.9f);
        panel.setAlpha(0f);
        panel.setTranslationX(right ? -gap * 2 : gap * 2);
        panel.animate().scaleX(1f).scaleY(1f).alpha(1f).translationX(0f).setDuration(260)
                .setInterpolator(new DecelerateInterpolator(2.2f)).start();
        for (int i = 0; i < panel.getChildCount(); i++) {
            View c = panel.getChildAt(i);
            c.setAlpha(0f);
            c.setTranslationY(Ui.dp(a, 6));
            c.animate().alpha(1f).translationY(0f).setStartDelay(90 + i * 45L).setDuration(220)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
        fill();
        if (named == null) MainActivity.IO.execute(this::name);
        pw = poster.getWidth();
        ph = poster.getHeight();
        pages();
    }

    private void pages() {
        if (!pages.isEmpty()) {
            cell.removeCallbacks(cycle);
            cell.postDelayed(cycle, 250);
            return;
        }
        seek();
    }

    private void seek() {
        if (seeking || !pages.isEmpty()) return;
        if (pw == 0) {
            pw = poster.getWidth();
            ph = poster.getHeight();
        }
        seeking = true;
        began = android.os.SystemClock.uptimeMillis();
        mark("searching");
        Show cached = SeriesActivity.CACHE.get(show.id);
        Show ready = cached != null ? cached : !show.names.isEmpty() && !show.genres.isEmpty() ? show : null;
        if (ready != null) {
            seek = r -> cell.post(() -> pick(r));
            com.mancat.source.Finder.find(ready, seek);
            return;
        }
        MainActivity.IO.execute(() -> {
            Show full = SeriesActivity.CACHE.get(show.id);
            if (full == null) {
                try {
                    full = SeriesActivity.fetch(show.id, true);
                } catch (Exception e) {
                    cell.post(() -> seeking = false);
                    return;
                }
            }
            Show target = full;
            mark("series info arrived");
            cell.post(() -> {
                seek = r -> cell.post(() -> pick(r));
                com.mancat.source.Finder.find(target, seek);
            });
        });
    }

    private void pick(com.mancat.source.Finder.Result r) {
        if (r == null || picked) return;
        latest = r;
        com.mancat.source.Finder.Entry first = null;
        for (com.mancat.source.Finder.Entry e : r.entries) {
            if (e.options.isEmpty() || e.number < 0) continue;
            if (first == null || e.number < first.number) first = e;
        }
        if (first == null) {
            if (r.done) mark("not found in any source");
            return;
        }
        if (first.number > 1 && !r.done && !grace) {
            if (!timing) {
                timing = true;
                cell.postDelayed(() -> {
                    grace = true;
                    pick(latest);
                }, 1500);
            }
            return;
        }
        picked = true;
        mark("chapter " + first.key + " picked, " + first.options.size() + " sources");
        com.mancat.source.Finder.Listener l = seek;
        cell.post(() -> com.mancat.source.Finder.forget(l));
        List<com.mancat.source.Finder.Option> options = new ArrayList<>(first.options);
        com.mancat.source.Finder.Option best = first.best();
        if (best != null) {
            options.remove(best);
            options.add(0, best);
        }
        float want = first.number;
        PAGES.execute(() -> {
            try {
                fetch(options, want);
            } finally {
                cell.post(this::loadedAll);
            }
        });
    }

    private void fetch(List<com.mancat.source.Finder.Option> options, float want) {
        Peek.Found f = null;
        android.graphics.Bitmap head = null;
        int start = 0;
        java.util.Set<String> tried = new java.util.HashSet<>();
        List<com.mancat.source.Finder.Option> queue = options;
        long giveUp = android.os.SystemClock.uptimeMillis() + 25000;
        boolean waited = false;
        while (true) {
            if (queue.isEmpty()) {
                queue = fresh(want, tried);
                if (queue.isEmpty()) {
                    com.mancat.source.Finder.Result now = com.mancat.source.Finder.last(show.id);
                    if (now == null || now.done || !open || android.os.SystemClock.uptimeMillis() > giveUp) break;
                    if (!waited) {
                        mark("waiting for another source");
                        waited = true;
                    }
                    try {
                        Thread.sleep(600);
                    } catch (InterruptedException e) {
                        return;
                    }
                    continue;
                }
                mark("new source: " + queue.size());
            }
            f = Peek.race(queue);
            if (f == null) {
                for (com.mancat.source.Finder.Option o : queue) tried.add(optionId(o));
                queue = new ArrayList<>();
                continue;
            }
            mark("page list arrived, " + f.urls.size() + " pages");
            Object[] h = head(f);
            if (h != null) {
                start = (Integer) h[0];
                head = (android.graphics.Bitmap) h[1];
                break;
            }
            mark("first pages did not load, switching source");
            tried.add(optionId(f.option));
            queue.remove(f.option);
            f = null;
        }
        if (f == null) {
            mark("no source delivered pages");
            return;
        }
        mark("first page loaded: " + start);
        Peek.Found got = f;
        boolean tall = head != null && (head.getHeight() > head.getWidth() * 2 || show.romanized() && head.getHeight() >= head.getWidth());
        if (tall) {
            int most = com.mancat.app.Data.saving() ? 4 : 8;
            int count = 0;
            for (int i = start; i < got.urls.size() && i < start + 12 && count < most; i++) {
                android.graphics.Bitmap b = i == start ? head : page(got, got.urls.get(i), true);
                if (b == null) continue;
                for (android.graphics.Bitmap p : panels(b)) {
                    if (count >= most) {
                        p.recycle();
                        continue;
                    }
                    addPage(p);
                    count++;
                }
            }
            return;
        }
        addPage(head);
        List<java.util.concurrent.Future<android.graphics.Bitmap>> later = new ArrayList<>();
        for (int i : spread(got.urls.size())) {
            if (i <= start) continue;
            later.add(LOAD.submit(() -> {
                android.graphics.Bitmap b = page(got, got.urls.get(i), false);
                if (b == null && i + 1 < got.urls.size()) b = page(got, got.urls.get(i + 1), false);
                return b;
            }));
        }
        for (java.util.concurrent.Future<android.graphics.Bitmap> x : later) {
            try {
                android.graphics.Bitmap b = x.get();
                if (b != null) addPage(b);
            } catch (Exception ignored) {
            }
        }
    }

    private List<com.mancat.source.Finder.Option> fresh(float want, java.util.Set<String> tried) {
        List<com.mancat.source.Finder.Option> out = new ArrayList<>();
        com.mancat.source.Finder.Result r = com.mancat.source.Finder.last(show.id);
        if (r == null) return out;
        com.mancat.source.Finder.Entry pick = null;
        for (com.mancat.source.Finder.Entry e : r.entries) {
            if (e.options.isEmpty() || e.number < 0) continue;
            boolean left = false;
            for (com.mancat.source.Finder.Option o : e.options) if (!tried.contains(optionId(o))) left = true;
            if (!left) continue;
            if (e.number == want) {
                pick = e;
                break;
            }
            if (pick == null || e.number < pick.number) pick = e;
        }
        if (pick == null) return out;
        com.mancat.source.Finder.Option best = pick.best();
        for (com.mancat.source.Finder.Option o : pick.options) {
            if (tried.contains(optionId(o))) continue;
            if (o == best) out.add(0, o);
            else out.add(o);
        }
        return out;
    }

    private static String optionId(com.mancat.source.Finder.Option o) {
        return o.source + "|" + (o.chapter == null ? "" : o.chapter.url);
    }

    private Object[] head(Peek.Found f) {
        int n = Math.min(3, f.urls.size());
        List<java.util.concurrent.Future<android.graphics.Bitmap>> got = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String url = f.urls.get(i);
            got.add(HEAD.submit(() -> page(f, url, true)));
        }
        long end = android.os.SystemClock.uptimeMillis() + 10000;
        int[] order = new int[n + 1];
        for (int i = 0; i < n; i++) order[i] = i;
        order[n] = 0;
        for (int k = 0; k <= n; k++) {
            int i = order[k];
            long wait = k == 0 ? 5000 : end - android.os.SystemClock.uptimeMillis();
            if (wait <= 0) break;
            try {
                android.graphics.Bitmap b = got.get(i).get(wait, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (b != null) return new Object[]{i, b};
            } catch (java.util.concurrent.TimeoutException ignored) {
            } catch (Exception e) {
                if (k == n) break;
            }
        }
        for (java.util.concurrent.Future<android.graphics.Bitmap> x : got) x.cancel(true);
        return null;
    }

    private static final ExecutorService HEAD = Executors.newCachedThreadPool(com.mancat.app.Pools.low("card-page-head"));

    private void loadedAll() {
        loaded = true;
        if (open && waiting) {
            waiting = false;
            cell.removeCallbacks(cycle);
            cell.post(cycle);
        }
    }

    private static final ExecutorService LOAD = Executors.newFixedThreadPool(3, com.mancat.app.Pools.low("card-page-load"));

    private void addPage(android.graphics.Bitmap b) {
        cell.post(() -> {
            pages.add(b);
            if (open && (pages.size() == 1 || waiting)) {
                waiting = false;
                cell.removeCallbacks(cycle);
                cell.post(cycle);
            }
        });
    }

    static List<Integer> spread(int n) {
        List<Integer> out = new ArrayList<>();
        int last = n > 8 ? n - 2 : n - 1;
        if (last < 1) return out;
        int want = Math.min(6, last);
        java.util.Random r = new java.util.Random();
        double step = (double) last / want;
        for (int k = 0; k < want; k++) {
            int lo = 1 + (int) Math.floor(k * step);
            int hi = Math.max(lo, (int) Math.floor((k + 1) * step));
            int pick = lo + r.nextInt(hi - lo + 1);
            if (pick > last) pick = last;
            if (out.isEmpty() || pick > out.get(out.size() - 1)) out.add(pick);
        }
        return out;
    }

    private long began;

    private void mark(String what) {
        com.mancat.app.AppLog.add("preview " + show.id + ": " + what + " +" + (android.os.SystemClock.uptimeMillis() - began) + " ms");
    }

    private static final ExecutorService PAGES = Executors.newFixedThreadPool(2, com.mancat.app.Pools.low("card-pages"));

    private List<android.graphics.Bitmap> panels(android.graphics.Bitmap b) {
        List<android.graphics.Bitmap> out = new ArrayList<>();
        int step = Math.max(1, b.getWidth() * Math.max(1, ph) / Math.max(1, pw));
        for (int y = 0; y < b.getHeight(); y += step) {
            int h = Math.min(step, b.getHeight() - y);
            if (h < step * 6 / 10) break;
            android.graphics.Bitmap p = android.graphics.Bitmap.createBitmap(b, 0, y, b.getWidth(), h);
            if (blank(p)) {
                if (p != b) p.recycle();
                continue;
            }
            out.add(p);
        }
        if (!out.contains(b)) b.recycle();
        return out;
    }

    private static boolean blank(android.graphics.Bitmap b) {
        int w = b.getWidth();
        int h = b.getHeight();
        long sum = 0;
        long sq = 0;
        int n = 0;
        for (int yi = 1; yi <= 12; yi++) {
            for (int xi = 1; xi <= 8; xi++) {
                int c = b.getPixel(Math.min(w - 1, w * xi / 9), Math.min(h - 1, h * yi / 13));
                int l = (android.graphics.Color.red(c) * 3 + android.graphics.Color.green(c) * 6 + android.graphics.Color.blue(c)) / 10;
                sum += l;
                sq += (long) l * l;
                n++;
            }
        }
        double mean = sum / (double) n;
        return sq / (double) n - mean * mean < 100;
    }

    private android.graphics.Bitmap page(Peek.Found f, String url, boolean keepTall) {
        try {
            byte[] bytes = ReaderActivity.shared(a, url, f.src.imageHeaders(url));
            int want = Math.max(1, pw);
            android.graphics.BitmapFactory.Options bo = new android.graphics.BitmapFactory.Options();
            bo.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bo);
            int sample = 1;
            while (bo.outWidth / (sample * 2) >= want) sample *= 2;
            android.graphics.BitmapFactory.Options d = new android.graphics.BitmapFactory.Options();
            d.inSampleSize = sample;
            d.inPreferredConfig = android.graphics.Bitmap.Config.RGB_565;
            android.graphics.Bitmap raw = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, d);
            if (raw == null) return null;
            int tall = raw.getWidth() * Math.max(1, ph) / want;
            if (!keepTall && raw.getHeight() > tall * 13 / 10) {
                android.graphics.Bitmap top = android.graphics.Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), Math.min(raw.getHeight(), tall));
                if (top != raw) raw.recycle();
                raw = top;
            }
            if (raw.getWidth() > want) {
                android.graphics.Bitmap s = android.graphics.Bitmap.createScaledBitmap(raw, want, Math.max(1, raw.getHeight() * want / raw.getWidth()), true);
                if (s != raw) raw.recycle();
                raw = s;
            }
            return raw;
        } catch (Exception e) {
            return null;
        }
    }

    private void nextPage() {
        if (!open || pages.isEmpty()) return;
        int next = shown + 1;
        if (next >= pages.size()) {
            if (!loaded) {
                waiting = true;
                return;
            }
            next = 0;
        }
        shown = next;
        android.graphics.Bitmap b = pages.get(shown);
        android.graphics.drawable.Drawable now = slide.getDrawable();
        if (slide.getAlpha() < 0.01f || now == null) {
            slide.setImageBitmap(b);
            slide.animate().cancel();
            slide.animate().alpha(1f).setDuration(450).start();
        } else if (pages.size() > 1) {
            android.graphics.drawable.Drawable from = now instanceof android.graphics.drawable.TransitionDrawable
                    ? ((android.graphics.drawable.TransitionDrawable) now).getDrawable(1) : now;
            android.graphics.drawable.TransitionDrawable fade = new android.graphics.drawable.TransitionDrawable(new android.graphics.drawable.Drawable[]{
                    from, new android.graphics.drawable.BitmapDrawable(a.getResources(), b)});
            fade.setCrossFadeEnabled(false);
            slide.setImageDrawable(fade);
            fade.startTransition(500);
        }
        cell.postDelayed(cycle, 1500);
    }

    private View neighbor(boolean right) {
        if (!(cell.getParent() instanceof ViewGroup)) return null;
        ViewGroup row = (ViewGroup) cell.getParent();
        int i = row.indexOfChild(cell) + (right ? 1 : -1);
        if (i < 0 || i >= row.getChildCount()) return null;
        View c = row.getChildAt(i);
        return c instanceof ViewGroup && ((ViewGroup) c).getChildCount() > 0 ? ((ViewGroup) c).getChildAt(0) : c;
    }

    private LinearLayout build(int h) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(a, 10);
        box.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = Ui.round(a, 0xF2171717, 8);
        bg.setStroke(Ui.dp(a, 1), 0x26FFFFFF);
        box.setBackground(bg);
        box.setElevation(Ui.dp(a, 16));
        box.setClickable(true);
        Show full = SeriesActivity.CACHE.get(show.id);
        Show s = full != null ? full : show;

        TextView title = Ui.text(a, 12.5f, 700, Ui.WHITE);
        title.setText(named != null ? named : local(s));
        head = title;
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView meta = Ui.text(a, 10.5f, 500, Ui.DIM);
        meta.setText(meta(s));
        meta.setMaxLines(2);
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-1, -2);
        ml.topMargin = Ui.dp(a, 4);
        box.addView(meta, ml);

        cats = Ui.text(a, 10f, 500, 0xD9FFFFFF);
        cats.setText(genres(s));
        cats.setMaxLines(6);
        cats.setLineSpacing(0, 1.1f);
        cats.setEllipsize(TextUtils.TruncateAt.END);
        cats.setVisibility(cats.getText().length() == 0 ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, -2);
        gl.topMargin = Ui.dp(a, 6);
        box.addView(cats, gl);

        View line = new View(a);
        line.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, Math.max(1, Ui.dp(a, 1) / 2));
        ll.topMargin = Ui.dp(a, 8);
        ll.bottomMargin = Ui.dp(a, 7);
        box.addView(line, ll);

        desc = Ui.text(a, 10.5f, 400, 0xFFC8C8C8);
        desc.setLineSpacing(0, 1.15f);
        desc.setEllipsize(TextUtils.TruncateAt.END);
        String ov = s.overview == null ? "" : s.overview.trim();
        desc.setText(ov.isEmpty() ? "…" : ov);
        box.addView(desc, new LinearLayout.LayoutParams(-1, 0, 1f));
        desc.post(this::fit);
        return box;
    }

    private void fit() {
        TextView d = desc;
        if (d == null || d.getHeight() == 0 || d.getLineHeight() == 0) return;
        d.setMaxLines(Math.max(1, d.getHeight() / d.getLineHeight()));
    }

    private String meta(Show s) {
        StringBuilder b = new StringBuilder(com.mancat.app.L.t(s.kind()));
        int count = s.total > 0 ? s.total : show.total;
        if (count > 0) b.append(" · ").append(com.mancat.app.L.f("%s chapters", count));
        int year = s.year > 0 ? s.year : show.year;
        if (year > 0) b.append(" · ").append(year);
        return b.toString();
    }

    private String genres(Show s) {
        java.util.Set<String> every = new java.util.LinkedHashSet<>();
        for (Show x : new Show[]{s, show}) {
            every.addAll(x.genres);
            every.addAll(x.topics);
        }
        java.util.List<String> list = new java.util.ArrayList<>(every);
        if (base != null) {
            java.util.Set<String> mine = new java.util.LinkedHashSet<>();
            for (Show x : new Show[]{s, show}) {
                mine.addAll(x.genres);
                mine.addAll(x.topics);
            }
            java.util.Set<String> theirs = new java.util.HashSet<>(base.genres);
            theirs.addAll(base.topics);
            Show bf = SeriesActivity.CACHE.get(base.id);
            if (bf != null) {
                theirs.addAll(bf.genres);
                theirs.addAll(bf.topics);
            }
            java.util.List<String> shared = new java.util.ArrayList<>();
            for (String g : mine) if (theirs.contains(g)) shared.add(g);
            if (!shared.isEmpty()) list = shared;
        }
        StringBuilder b = new StringBuilder();
        for (String g : list) {
            if (b.length() > 0) b.append(" · ");
            b.append(Genres.tr(g));
        }
        return b.toString();
    }

    private void fill() {
        String ov = desc == null ? "" : desc.getText().toString();
        if (!"…".equals(ov) && SeriesActivity.CACHE.get(show.id) != null) return;
        LinearLayout mine = panel;
        MainActivity.IO.execute(() -> {
            try {
                Show full = SeriesActivity.fetch(show.id, true);
                a.runOnUiThread(() -> {
                    if (!open || panel != mine || desc == null) return;
                    String g = genres(full);
                    if (cats != null && !g.contentEquals(cats.getText())) {
                        cats.setText(g);
                        cats.setVisibility(g.isEmpty() ? View.GONE : View.VISIBLE);
                    }
                    if (!"…".contentEquals(desc.getText())) return;
                    String text = full.overview == null ? "" : full.overview.trim();
                    desc.setText(text.isEmpty() ? com.mancat.app.L.t("No description") : text);
                    desc.setAlpha(0f);
                    desc.animate().alpha(1f).setDuration(180).start();
                    fit();
                });
            } catch (Exception ignored) {
            }
        });
    }

    private String local(Show s) {
        if (com.mancat.app.L.en()) return show.title;
        for (Show x : new Show[]{s, show}) if (!x.trNames.isEmpty()) return x.trNames.get(0);
        return show.title;
    }

    private void name() {
        if (named != null) return;
        String n = local(show);
        if (n.equals(show.title) && !com.mancat.app.L.en()) {
            List<String> got = App.api().listTitles(java.util.Collections.singletonList(show.title), show.mature);
            if (!got.isEmpty() && got.get(0) != null && !got.get(0).trim().isEmpty()) n = got.get(0);
        }
        named = n;
        String done = n;
        cell.post(() -> {
            if (open && head != null && !done.contentEquals(head.getText())) head.setText(done);
        });
    }

    private void hide() {
        open = false;
        cell.removeCallbacks(cycle);
        shown = -1;
        waiting = false;
        slide.animate().cancel();
        slide.animate().alpha(0f).setDuration(280).withEndAction(() -> {
            if (!open) slide.setImageDrawable(null);
        }).start();
        if (under != null) {
            under.animate().cancel();
            under.animate().alpha(1f).setStartDelay(0).setDuration(170).start();
            under = null;
        }
        LinearLayout p = panel;
        panel = null;
        desc = null;
        if (p == null) return;
        p.animate().cancel();
        p.animate().alpha(0f).scaleX(0.7f).scaleY(0.94f).setDuration(170).setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    ViewParent pr = p.getParent();
                    if (pr instanceof ViewGroup) ((ViewGroup) pr).removeView(p);
                }).start();
    }
}
