package com.mancat.ui;

import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mancat.api.Show;
import com.mancat.app.App;
import com.mancat.engine.comments.Comments;
import com.mancat.image.Images;
import com.mancat.source.Art;
import com.mancat.source.Finder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

final class Gallery {
    private static final int CHAPTERS = 15;
    private static final int PER_CHAPTER = 2;
    private static final int THUMB = 360;
    private static final int SOURCES = 5;
    private static final ExecutorService TAGS = Executors.newFixedThreadPool(2, com.mancat.app.Pools.low("gallery-tag"));
    private static final ExecutorService WORK = Executors.newFixedThreadPool(6, com.mancat.app.Pools.low("gallery"));
    private static final Map<Integer, Found> FOUND = new ConcurrentHashMap<>();
    private static final Pattern NOISE = Pattern.compile("(?i)\\.gif(\\?|$)|sticker|emoji|emote|reaction|avatar|/smilies/");

    private static final class Found {
        final List<Art.Pic> shots = Collections.synchronizedList(new ArrayList<>());
        boolean paged;
        final List<Art.Pic> art = Collections.synchronizedList(new ArrayList<>());
        final List<Art.Pic> covers = Collections.synchronizedList(new ArrayList<>());
        final List<Art.Pic> people = Collections.synchronizedList(new ArrayList<>());
        final Set<String> seen = ConcurrentHashMap.newKeySet();
        final Set<String> asked = ConcurrentHashMap.newKeySet();
        final Set<String> checked = ConcurrentHashMap.newKeySet();
        final int[] page = new int[SOURCES];
        final boolean[] ended = new boolean[SOURCES];
        final boolean[] busy = new boolean[SOURCES];
        boolean listed;
        boolean tagged;
        String tag;
        String zero;
    }

    static void clearCache() {
        FOUND.clear();
    }

    private final SeriesActivity a;
    private final Show show;
    private final FrameLayout root;
    final LinearLayout box;
    final int id;
    private final Found found;
    private FrameLayout sheet;
    private DragSheet panel;
    private View dim;
    private View viewer;
    private TextView count;
    private Spinner spin;
    private BaseAdapter adapter;
    private final List<Art.Pic> shown = new ArrayList<>();
    private int running;

    Gallery(SeriesActivity a, Show show, FrameLayout root) {
        this.a = a;
        this.show = show;
        this.root = root;
        id = show.id;
        Found f = FOUND.get(show.id);
        if (f == null) {
            f = new Found();
            FOUND.put(show.id, f);
        }
        found = f;
        box = new LinearLayout(a);
        box.setGravity(Gravity.CENTER_VERTICAL);
        TextView h = Ui.text(a, 18, 600, Ui.WHITE);
        h.setText(com.mancat.app.L.t("Gallery"));
        box.addView(h, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView arrow = Ui.icon(a, com.mancat.R.drawable.ic_chevron_right, 22, Ui.WHITE);
        box.addView(arrow, new LinearLayout.LayoutParams(Ui.dp(a, 24), Ui.dp(a, 24)));
        box.setOnClickListener(v -> open());
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, Ui.dp(a, 48));
        bl.topMargin = Ui.dp(a, 10);
        box.setLayoutParams(bl);
    }

    private List<Art.Pic> items() {
        List<Art.Pic> out = new ArrayList<>();
        for (List<Art.Pic> l : java.util.Arrays.asList(found.shots, found.art, found.covers, found.people)) {
            synchronized (l) {
                out.addAll(l);
            }
        }
        return out;
    }

    boolean back() {
        if (viewer != null) {
            closeViewer();
            return true;
        }
        if (sheet != null) {
            close();
            return true;
        }
        return false;
    }

    void attach() {
        if (sheet != null && sheet.getParent() == null) root.addView(sheet, new FrameLayout.LayoutParams(-1, -1));
        if (viewer != null && viewer.getParent() == null) root.addView(viewer, new FrameLayout.LayoutParams(-1, -1));
    }

    private boolean add(List<Art.Pic> into, Art.Pic p) {
        if (p == null || p.thumb == null || p.thumb.isEmpty() || !found.seen.add(p.full)) return false;
        into.add(p);
        return true;
    }

    private void ui(Runnable r) {
        a.runOnUiThread(() -> {
            if (!a.isFinishing()) r.run();
        });
    }

    private void list() {
        if (found.listed) return;
        found.listed = true;
        if (show.backdrop != null) add(found.covers, new Art.Pic(show.backdrop, show.backdrop, "backdrop"));
        if (show.info != null) for (Show.Cast c : show.info.cast) {
            String u = c.characterImage;
            if (u != null && !u.isEmpty() && !u.contains("/default.")) add(found.people, new Art.Pic(u, u, "cast"));
        }
        task(() -> {
            List<String> got = App.api().covers(show.id);
            ui(() -> {
                for (String u : got) add(found.covers, new Art.Pic(com.mancat.api.Api.img("w92", u), com.mancat.api.Api.img("original", u), "cover"));
                refresh();
            });
        });
        List<String> names = new ArrayList<>();
        if (show.romaji != null) names.add(show.romaji);
        for (String n : show.names) if (!names.contains(n)) names.add(n);
        java.util.concurrent.Future<String> tagging = TAGS.submit(() -> Art.tag(names.size() > 5 ? names.subList(0, 5) : names));
        task(() -> {
            String zero = null;
            for (String n : names.size() > 3 ? names.subList(0, 3) : names) {
                if (!n.matches(".*[A-Za-z].*")) continue;
                try {
                    List<Art.Pic> z = Art.zerochan(n, 0);
                    if (!z.isEmpty()) {
                        zero = n;
                        List<Art.Pic> first = z;
                        ui(() -> {
                            for (Art.Pic p : first) add(found.art, p);
                            refresh();
                        });
                        break;
                    }
                } catch (Exception ignored) {
                }
            }
            String tag = null;
            try {
                tag = tagging.get();
            } catch (Exception ignored) {
            }
            String t = tag;
            String zn = zero;
            ui(() -> {
                found.tag = t;
                found.zero = zn;
                found.tagged = true;
                found.page[3] = zn == null ? 0 : 1;
                found.ended[3] = zn == null;
                if (t == null) for (int i : new int[]{0, 1, 2, 4}) found.ended[i] = true;
                more();
            });
        });
    }

    private void task(Job job) {
        running++;
        WORK.execute(() -> {
            try {
                job.run();
            } catch (Exception ignored) {
            }
            ui(() -> {
                running--;
                refresh();
            });
        });
    }

    private interface Job {
        void run() throws Exception;
    }

    private void more() {
        if (!found.tagged) return;
        for (int i = 0; i < SOURCES; i++) {
            if (found.ended[i] || found.busy[i]) continue;
            int src = i;
            int page = found.page[i];
            String tag = found.tag;
            String zero = found.zero;
            found.busy[i] = true;
            task(() -> {
                List<Art.Pic> got = new ArrayList<>();
                try {
                    if (src == 0) got = Art.safebooru(tag, page);
                    else if (src == 1) got = Art.konachan(tag, page);
                    else if (src == 2) got = Art.yandere(tag, page);
                    else if (src == 3) got = Art.zerochan(zero, page);
                    else got = Art.wallhaven(tag.replaceAll("[_~]+", " ").replaceAll("\\(.*?\\)", "").trim(), page);
                } catch (Exception ignored) {
                }
                List<Art.Pic> list = got;
                ui(() -> {
                    found.busy[src] = false;
                    found.page[src] = page + 1;
                    int fresh = 0;
                    for (Art.Pic p : list) if (add(found.art, p)) fresh++;
                    if (fresh == 0) found.ended[src] = true;
                    refresh();
                });
            });
        }
    }

    private void scanComments() {
        Finder.Result r = Finder.last(show.id);
        if (r == null) return;
        List<Finder.Entry> entries = new ArrayList<>(r.entries);
        Collections.sort(entries, (x, y) -> Float.compare(y.number, x.number));
        int used = 0;
        for (Finder.Entry e : entries) {
            if (used >= CHAPTERS) break;
            if (e.options.isEmpty()) continue;
            used++;
            int per = 0;
            for (Finder.Option o : e.options) {
                if (per >= PER_CHAPTER) break;
                if (o.chapter == null || !found.asked.add(o.source + "|" + o.chapter.url)) continue;
                per++;
                task(() -> {
                    List<String> urls = new ArrayList<>();
                    com.mancat.engine.source.MangaSource src = o.engine();
                    if (src != null) for (Comments.Comment c : src.comments(o.chapter)) {
                        for (String u : c.images) if (!NOISE.matcher(u).find()) urls.add(u);
                    }
                    ui(() -> {
                        for (String u : urls) shot(u);
                    });
                });
            }
        }
    }

    private static final com.mancat.engine.net.Http PAGES = new com.mancat.engine.net.Http();
    private static final float[] SPOTS = {0.1f, 0.35f, 0.6f, 0.85f};

    private void scanPages() {
        Finder.Result r = Finder.last(show.id);
        if (r == null || found.paged) return;
        found.paged = true;
        List<Finder.Entry> entries = new ArrayList<>();
        for (Finder.Entry e : r.entries) if (!e.options.isEmpty()) entries.add(e);
        if (entries.isEmpty()) return;
        Collections.sort(entries, (x, y) -> Float.compare(x.number, y.number));
        java.util.Set<Integer> picked = new java.util.LinkedHashSet<>();
        for (float f : SPOTS) picked.add(Math.min(entries.size() - 1, (int) (entries.size() * f)));
        for (int i : picked) {
            Finder.Entry e = entries.get(i);
            task(() -> {
                for (int k = 0; k < Math.min(2, e.options.size()); k++) {
                    Finder.Option o = e.options.get(k);
                    com.mancat.engine.source.MangaSource src = o.engine();
                    if (src == null || o.chapter == null) continue;
                    List<String> pages;
                    try {
                        pages = Finder.dropAds(src.pages(o.manga, o.chapter));
                    } catch (Exception failed) {
                        continue;
                    }
                    if (pages == null || pages.isEmpty()) continue;
                    int n = pages.size();
                    int lo = n > 6 ? 2 : 0;
                    int hi = n > 6 ? n - 3 : n - 1;
                    java.util.Set<Integer> at = new java.util.LinkedHashSet<>();
                    at.add(Math.max(lo, Math.min(hi, (int) (n * 0.4f))));
                    at.add(Math.max(lo, Math.min(hi, (int) (n * 0.7f))));
                    for (int j : at) {
                        String url = pages.get(j);
                        if (!found.checked.add(url)) continue;
                        try {
                            com.mancat.engine.net.Http.Response res = PAGES.execute(new com.mancat.engine.net.Http.Request(com.mancat.engine.source.Pages.resolve(url)).image().headers(src.imageHeaders(url)));
                            if (!res.ok() || res.body == null || !Images.seed(url, res.body)) continue;
                        } catch (Exception failed) {
                            continue;
                        }
                        Bitmap b = Images.now(url, THUMB);
                        if (!usable(b) || !framed(b) || blank(b)) continue;
                        ui(() -> {
                            add(found.shots, new Art.Pic(url, url, "page"));
                            refresh();
                        });
                    }
                    return;
                }
            });
        }
    }

    private static boolean framed(Bitmap b) {
        float r = (float) Math.max(b.getWidth(), b.getHeight()) / Math.min(b.getWidth(), b.getHeight());
        return r <= 2.2f;
    }

    private static boolean blank(Bitmap b) {
        Bitmap soft = b.getConfig() == Bitmap.Config.HARDWARE ? b.copy(Bitmap.Config.ARGB_8888, false) : b;
        Bitmap s = Bitmap.createScaledBitmap(soft, 24, 24, true);
        int[] px = new int[24 * 24];
        s.getPixels(px, 0, 24, 0, 0, 24, 24);
        if (s != b) s.recycle();
        double sum = 0;
        double sq = 0;
        for (int c : px) {
            int l = ((c >> 16 & 255) * 3 + (c >> 8 & 255) * 6 + (c & 255)) / 10;
            sum += l;
            sq += l * l;
        }
        double mean = sum / px.length;
        return Math.sqrt(Math.max(0, sq / px.length - mean * mean)) < 18;
    }

    private void shot(String url) {
        if (found.seen.contains(url) || !found.checked.add(url)) return;
        task(() -> {
            boolean ok = usable(Images.now(url, THUMB));
            ui(() -> {
                if (ok) add(found.shots, new Art.Pic(url, url, "comment"));
                refresh();
            });
        });
    }

    private static boolean usable(Bitmap b) {
        if (b == null) return false;
        return Math.min(b.getWidth(), b.getHeight()) >= 180 && Math.max(b.getWidth(), b.getHeight()) >= 300;
    }

    private void refresh() {
        if (sheet == null || adapter == null) return;
        adapter.notifyDataSetChanged();
        int n = shown.size();
        count.setText(n > 0 ? String.valueOf(n) : running == 0 ? com.mancat.app.L.t("No images found") : "");
        spin.setVisibility(running > 0 ? View.VISIBLE : View.GONE);
    }

    private void open() {
        if (sheet != null) return;
        list();
        FrameLayout over = new FrameLayout(a);
        dim = new View(a);
        dim.setBackgroundColor(0x99000000);
        dim.setOnClickListener(v -> close());
        over.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        int h = (int) (a.getResources().getDisplayMetrics().heightPixels * 0.94f);
        DragSheet p = new DragSheet(a, h, dim, this::close);
        panel = p;
        GradientDrawable bg = new GradientDrawable();
        float r = Ui.dp(a, 16);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        bg.setColor(0xFF141414);
        p.setBackground(bg);
        View grip = new View(a);
        grip.setBackground(Ui.round(a, 0x40FFFFFF, 2));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(Ui.dp(a, 36), Ui.dp(a, 4));
        gl.gravity = Gravity.CENTER_HORIZONTAL;
        gl.topMargin = Ui.dp(a, 10);
        p.addView(grip, gl);
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Ui.dp(a, 20), Ui.dp(a, 10), Ui.dp(a, 20), Ui.dp(a, 12));
        TextView title = Ui.text(a, 18, 600, Ui.WHITE);
        title.setText(com.mancat.app.L.t("Gallery"));
        head.addView(title, new LinearLayout.LayoutParams(-2, -2));
        count = Ui.text(a, 14, 400, Ui.DIM);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -2, 1);
        cl.setMarginStart(Ui.dp(a, 10));
        head.addView(count, cl);
        spin = new Spinner(a, 3);
        head.addView(spin, new LinearLayout.LayoutParams(Ui.dp(a, 22), Ui.dp(a, 22)));
        p.addView(head);
        int gap = Ui.dp(a, 4);
        int side = Ui.dp(a, 12);
        int cell = (a.getResources().getDisplayMetrics().widthPixels - side * 2 - gap * 2) / 3;
        GridView grid = new GridView(a);
        p.grid = grid;
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(gap);
        grid.setVerticalSpacing(gap);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setPadding(side, 0, side, Ui.dp(a, 24) + (int) (h * 0.35f));
        grid.setClipToPadding(false);
        grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grid.setVerticalScrollBarEnabled(false);
        grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        shown.clear();
        adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return shown.size();
            }

            @Override
            public Object getItem(int i) {
                return shown.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public void notifyDataSetChanged() {
                shown.clear();
                shown.addAll(items());
                super.notifyDataSetChanged();
            }

            @Override
            public View getView(int i, View old, ViewGroup parent) {
                ImageView img = old instanceof ImageView ? (ImageView) old : new ImageView(a);
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                img.setBackground(Ui.round(a, 0x1FFFFFFF, 6));
                img.setClipToOutline(true);
                img.setLayoutParams(new AbsListView.LayoutParams(-1, cell * 4 / 3));
                Images.load(img, shown.get(i).thumb, THUMB);
                return img;
            }
        };
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((pa, v, i, idx) -> view(i));
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView v, int state) {
            }

            @Override
            public void onScroll(AbsListView v, int first, int visible, int total) {
                if (total > 0 && first + visible >= total - 12) more();
            }
        });
        p.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        over.addView(p, new FrameLayout.LayoutParams(-1, h, Gravity.BOTTOM));
        root.addView(over, new FrameLayout.LayoutParams(-1, -1));
        sheet = over;
        dim.setAlpha(0f);
        dim.animate().alpha(1f).setDuration(200).start();
        p.setTranslationY(h);
        p.animate().translationY(p.half).setDuration(280).setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start();
        refresh();
        scanComments();
        scanPages();
        more();
    }

    private void close() {
        FrameLayout s = sheet;
        DragSheet p = panel;
        if (s == null) return;
        sheet = null;
        panel = null;
        adapter = null;
        if (p != null) p.animate().translationY(p.full).setDuration(200).start();
        s.animate().alpha(0f).setDuration(200).withEndAction(() -> root.removeView(s)).start();
    }

    private int at;
    private ImageView big;

    private void view(int index) {
        if (viewer != null) return;
        FrameLayout over = new FrameLayout(a);
        over.setBackgroundColor(0xF2000000);
        big = new ImageView(a);
        big.setScaleType(ImageView.ScaleType.FIT_CENTER);
        over.addView(big, new FrameLayout.LayoutParams(-1, -1));
        ImageView x = Ui.icon(a, com.mancat.R.drawable.ic_x, 24, Ui.WHITE);
        x.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        x.setOnClickListener(v -> closeViewer());
        FrameLayout.LayoutParams xl = new FrameLayout.LayoutParams(Ui.dp(a, 48), Ui.dp(a, 48), Gravity.TOP | Gravity.END);
        xl.setMargins(0, Ui.dp(a, 32), Ui.dp(a, 8), 0);
        over.addView(x, xl);
        int slop = ViewConfiguration.get(a).getScaledTouchSlop();
        float[] down = new float[2];
        over.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                down[0] = e.getX();
                down[1] = e.getY();
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                float dx = e.getX() - down[0];
                float dy = e.getY() - down[1];
                if (Math.abs(dx) > Ui.dp(a, 60) && Math.abs(dx) > Math.abs(dy)) show(at + (dx < 0 ? 1 : -1));
                else if (dy > Ui.dp(a, 100)) closeViewer();
                else if (Math.abs(dx) < slop && Math.abs(dy) < slop) closeViewer();
            }
            return true;
        });
        root.addView(over, new FrameLayout.LayoutParams(-1, -1));
        viewer = over;
        show(index);
        over.setAlpha(0f);
        over.animate().alpha(1f).setDuration(160).start();
    }

    private void show(int index) {
        if (big == null || index < 0 || index >= shown.size()) return;
        at = index;
        Art.Pic p = shown.get(index);
        Images.progressive(big, p.thumb, THUMB, p.full, a.getResources().getDisplayMetrics().widthPixels);
        if (index >= shown.size() - 6) more();
    }

    private void closeViewer() {
        View v = viewer;
        if (v == null) return;
        viewer = null;
        big = null;
        v.animate().alpha(0f).setDuration(160).withEndAction(() -> root.removeView(v)).start();
    }
}
