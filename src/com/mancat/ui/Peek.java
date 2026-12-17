package com.mancat.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mancat.api.Show;
import com.mancat.engine.source.MangaSource;
import com.mancat.source.Finder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class Peek {
    private static final int CHAPTERS = 3;
    private static final int PREFETCH = 6;
    private static final ExecutorService LIST = Executors.newFixedThreadPool(2, com.mancat.app.Pools.low("peek-list"));
    private static final ExecutorService RACE = Executors.newFixedThreadPool(4, com.mancat.app.Pools.low("peek-race"));
    private static final ExecutorService IMAGES = Executors.newFixedThreadPool(6, com.mancat.app.Pools.low("peek-img"));
    private static final ExecutorService DECODE = Executors.newFixedThreadPool(2, com.mancat.app.Pools.low("peek-decode"));
    private static final Map<String, CompletableFuture<byte[]>> FETCHING = new ConcurrentHashMap<>();

    private final SeriesActivity a;
    private final Show show;
    final LinearLayout box;
    private final LinearLayout inner;
    private final ImageView arrow;
    private final List<Finder.Entry> list = new ArrayList<>();
    private final int cell;
    private final int gap;
    private boolean placed;
    private boolean open;
    private int opened;
    private TextView more;
    private final Map<String, Pages> pages = new java.util.HashMap<>();
    private final List<Block> blocks = new ArrayList<>();

    static final class Found {
        final MangaSource src;
        final List<String> urls;
        final Finder.Option option;

        Found(MangaSource src, List<String> urls, Finder.Option option) {
            this.src = src;
            this.urls = urls;
            this.option = option;
        }
    }

    private static final class Pages {
        Found found;
        boolean done;
        int tried;
        final List<Runnable> waiting = new ArrayList<>();
    }

    private final class Block {
        final Finder.Entry entry;
        final LinearLayout wrap;
        final LinearLayout grid;
        final List<ImageView> cells = new ArrayList<>();
        final java.util.Set<Integer> started = new java.util.HashSet<>();
        Found found;

        Block(Finder.Entry entry, int index) {
            this.entry = entry;
            wrap = new LinearLayout(a);
            wrap.setOrientation(LinearLayout.VERTICAL);
            TextView title = Ui.text(a, 14, 500, 0x99FFFFFF);
            title.setText(com.mancat.app.L.f("Chapter %s", entry.key));
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
            tl.bottomMargin = Ui.dp(a, 8);
            wrap.addView(title, tl);
            grid = new LinearLayout(a);
            grid.setOrientation(LinearLayout.VERTICAL);
            fill(9);
            wrap.addView(grid);
            LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(-1, -2);
            wl.bottomMargin = Ui.dp(a, 18);
            inner.addView(wrap, index, wl);
            blocks.add(this);
        }

        void fill(int count) {
            grid.removeAllViews();
            cells.clear();
            int rows = (count + 2) / 3;
            for (int r = 0; r < rows; r++) {
                LinearLayout line = new LinearLayout(a);
                for (int c = 0; c < 3 && r * 3 + c < count; c++) {
                    ImageView img = new ImageView(a);
                    img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    img.setBackground(Ui.round(a, 0x1FFFFFFF, 6));
                    img.setClipToOutline(true);
                    int page = r * 3 + c;
                    img.setOnClickListener(v -> {
                        if (found != null && page < found.urls.size()) ReaderActivity.open(a, show.id, entry, found.option, found.urls, page);
                        else ReaderActivity.open(a, show.id, entry.key, page);
                    });
                    LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(cell, cell * 3 / 2);
                    if (c < 2) cl.setMarginEnd(gap);
                    line.addView(img, cl);
                    cells.add(img);
                }
                LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-2, -2);
                if (r < rows - 1) ll.bottomMargin = gap;
                grid.addView(line, ll);
            }
        }
    }

    Peek(SeriesActivity a, Show show) {
        this.a = a;
        this.show = show;
        gap = Ui.dp(a, 6);
        cell = (a.getResources().getDisplayMetrics().widthPixels - Ui.dp(a, 32) - gap * 2) / 3;
        box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(View.GONE);
        LinearLayout head = new LinearLayout(a);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView h = Ui.text(a, 18, 600, Ui.WHITE);
        h.setText(com.mancat.app.L.t("First pages"));
        head.addView(h, new LinearLayout.LayoutParams(0, -2, 1));
        arrow = Ui.icon(a, com.mancat.R.drawable.ic_chevron_right, 22, Ui.WHITE);
        arrow.setRotation(90);
        head.addView(arrow, new LinearLayout.LayoutParams(Ui.dp(a, 24), Ui.dp(a, 24)));
        head.setOnClickListener(v -> toggle());
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, Ui.dp(a, 48));
        hl.topMargin = Ui.dp(a, 10);
        box.addView(head, hl);
        inner = new LinearLayout(a);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setVisibility(View.GONE);
        box.addView(inner, new LinearLayout.LayoutParams(-1, -2));
        box.getViewTreeObserver().addOnScrollChangedListener(this::check);
    }

    static boolean wanted(Show s) {
        String c = s.country == null ? "" : s.country;
        return !"KR".equals(c) && !"CN".equals(c) && !"TW".equals(c) && !"NOVEL".equals(s.format);
    }

    void update(Finder.Result r) {
        if (r == null) return;
        List<Finder.Entry> got = new ArrayList<>();
        for (Finder.Entry e : r.entries) if (e.number >= 1 && !e.options.isEmpty()) got.add(e);
        if (!placed && got.size() < CHAPTERS && !r.done && !show.mature) return;
        if (got.isEmpty()) return;
        for (Finder.Entry e : got) {
            Pages old = pages.get(e.key);
            if (old != null && old.done && old.found == null && e.options.size() > old.tried) {
                pages.remove(e.key);
                for (Block b : blocks) if (b.entry.key.equals(e.key) && b.found == null) {
                    b.wrap.setVisibility(View.VISIBLE);
                    start(b);
                }
            }
        }
        Collections.sort(got, (x, y) -> Float.compare(x.number, y.number));
        float last = opened > 0 ? list.get(opened - 1).number : -1;
        java.util.Set<String> have = new java.util.HashSet<>();
        for (Finder.Entry e : list) have.add(e.key);
        for (Finder.Entry e : got) if (!have.contains(e.key) && e.number > last) list.add(e);
        if (opened < list.size()) Collections.sort(list.subList(opened, list.size()), (x, y) -> Float.compare(x.number, y.number));
        if (!placed) {
            placed = true;
            box.setVisibility(View.VISIBLE);
            warm(list.get(0));
        }
        if (more != null) more.setText(com.mancat.app.L.f("Chapter %s", list.get(opened).key));
        else if (opened > 0 && opened < list.size()) addMore();
    }

    private void toggle() {
        open = !open;
        arrow.animate().rotation(open ? -90 : 90).setDuration(200).start();
        inner.setVisibility(open ? View.VISIBLE : View.GONE);
        if (open && opened == 0) next();
        if (open) inner.post(this::check);
    }

    private void next() {
        if (opened >= list.size()) return;
        Block b = new Block(list.get(opened), opened);
        opened++;
        start(b);
        if (opened < list.size()) {
            resolve(list.get(opened));
            addMore();
        }
    }

    private void addMore() {
        TextView m = Ui.text(a, 15, 500, Ui.WHITE);
        m.setText(com.mancat.app.L.f("Chapter %s", list.get(opened).key));
        m.setGravity(android.view.Gravity.CENTER);
        m.setBackground(Ui.round(a, 0x14FFFFFF, 8));
        m.setOnClickListener(v -> {
            inner.removeView(m);
            more = null;
            next();
        });
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-1, Ui.dp(a, 44));
        ml.bottomMargin = Ui.dp(a, 18);
        inner.addView(m, ml);
        more = m;
    }

    private void start(Block b) {
        Pages p = resolve(b.entry);
        when(p, () -> {
            if (a.isFinishing()) return;
            if (p.found == null) {
                b.wrap.setVisibility(View.GONE);
                return;
            }
            b.found = p.found;
            b.fill(p.found.urls.size());
            inner.post(this::check);
        });
    }

    private void warm(Finder.Entry e) {
        Pages p = resolve(e);
        when(p, () -> {
            if (p.found == null) return;
            int most = com.mancat.app.Data.saving() ? 2 : PREFETCH;
            for (int k = 0; k < Math.min(most, p.found.urls.size()); k++) fetch(p.found.src, p.found.src.previewUrl(p.found.urls.get(k)));
        });
    }

    private void when(Pages p, Runnable r) {
        if (p.done) r.run();
        else p.waiting.add(r);
    }

    private Pages resolve(Finder.Entry e) {
        Pages known = pages.get(e.key);
        if (known != null) return known;
        Pages p = new Pages();
        pages.put(e.key, p);
        List<Finder.Option> options = new ArrayList<>(e.options);
        p.tried = options.size();
        Finder.Option first = e.best();
        if (first != null) {
            options.remove(first);
            options.add(0, first);
        }
        LIST.execute(() -> {
            Found won = race(options);
            a.runOnUiThread(() -> {
                if (pages.get(e.key) != p) return;
                p.found = won;
                p.done = true;
                for (Runnable r : p.waiting) r.run();
                p.waiting.clear();
            });
        });
        return p;
    }

    static Found race(List<Finder.Option> options) {
        CompletionService<Found> cs = new ExecutorCompletionService<>(RACE);
        int next = 0;
        int running = 0;
        while (next < options.size() && running < 2) {
            cs.submit(attempt(options.get(next++)));
            running++;
        }
        while (running > 0) {
            Found f;
            try {
                f = cs.take().get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            } catch (ExecutionException e) {
                f = null;
            }
            running--;
            if (f != null) return f;
            if (next < options.size()) {
                cs.submit(attempt(options.get(next++)));
                running++;
            }
        }
        return null;
    }

    private static java.util.concurrent.Callable<Found> attempt(Finder.Option o) {
        return () -> {
            MangaSource src = o.engine();
            if (src == null) return null;
            try {
                List<String> urls = Finder.dropAds(src.pages(o.manga, o.chapter));
                return urls == null || urls.isEmpty() ? null : new Found(src, new ArrayList<>(urls), o);
            } catch (Exception failed) {
                Finder.broken(o.source);
                return null;
            }
        };
    }

    private void check() {
        if (!open) return;
        int h = a.getResources().getDisplayMetrics().heightPixels;
        int[] at = new int[2];
        for (Block b : blocks) {
            if (b.found == null) continue;
            for (int k = 0; k < b.cells.size() && k < b.found.urls.size(); k++) {
                if (b.started.contains(k)) continue;
                ImageView v = b.cells.get(k);
                if (v.getHeight() == 0) continue;
                v.getLocationOnScreen(at);
                if (at[1] > h * 2 || at[1] + v.getHeight() < -h) continue;
                b.started.add(k);
                thumb(v, b.found.src, b.found.urls.get(k));
            }
        }
    }

    private CompletableFuture<byte[]> fetch(MangaSource src, String url) {
        return FETCHING.computeIfAbsent(url, u -> CompletableFuture.supplyAsync(() -> download(src, u), IMAGES));
    }

    private byte[] download(MangaSource src, String url) {
        try {
            return ReaderActivity.shared(a, url, src.imageHeaders(url));
        } catch (Exception e) {
            return null;
        } finally {
            FETCHING.remove(url);
        }
    }

    private void thumb(ImageView v, MangaSource src, String url) {
        String small = src.previewUrl(url);
        CompletableFuture<byte[]> got = small.equals(url) ? fetch(src, url)
                : fetch(src, small).thenCompose(b -> b != null ? CompletableFuture.completedFuture(b) : fetch(src, url));
        got.thenAcceptAsync(bytes -> {
            if (bytes == null) return;
            BitmapFactory.Options bo = new BitmapFactory.Options();
            bo.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bo);
            int sample = 1;
            while (bo.outWidth / (sample * 2) >= cell) sample *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            d.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, d);
            if (raw == null) return;
            Bitmap bm = raw;
            if (raw.getWidth() > cell) {
                bm = Bitmap.createScaledBitmap(raw, cell, Math.max(1, raw.getHeight() * cell / raw.getWidth()), true);
                if (bm != raw) raw.recycle();
            }
            Bitmap shown = bm;
            a.runOnUiThread(() -> {
                if (a.isFinishing()) return;
                v.setImageBitmap(shown);
                v.setAlpha(0f);
                v.animate().alpha(1f).setDuration(200).start();
            });
        }, DECODE);
    }
}
