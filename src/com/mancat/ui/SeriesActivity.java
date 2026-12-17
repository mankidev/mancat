package com.mancat.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.os.SystemClock;

import com.mancat.R;
import com.mancat.api.Api;
import com.mancat.api.Show;
import com.mancat.app.App;
import com.mancat.app.Library;
import com.mancat.image.Images;
import com.mancat.source.Finder;

import java.util.List;

public final class SeriesActivity extends Activity implements Finder.Listener {

    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private Show show;
    private SourceSheet sourceSheet;
    private boolean findParked;
    private TagSheet tagSheet;
    private Ui.Button follow;
    private Ui.Button playButton;
    private ScrollView scroller;
    private final boolean[] heroOpen = {false};
    private android.widget.ListView chapterList;
    private final List<Finder.Entry> chapterItems = new java.util.ArrayList<>();
    private ChapterAdapter chapterAdapter;
    private boolean chapterPlaced;
    private static final int VISIBLE_ROWS = 7;
    private TextView chapterNote;
    private Spinner chapterSpin;
    private ImageView chapterSort;
    private boolean sortRetry;
    private Finder.Result result;
    private int seenVersion;
    private int readVersion;

    private volatile Finder.Result latest;
    private boolean posted;
    private boolean shown;
    private boolean stale;

    public static void open(Context c, int id) {
        open(c, id, false);
    }

    public static void open(Context c, int id, boolean expanded) {
        open(c, id, expanded, null);
    }

    public static void open(Context c, int id, boolean expanded, String art) {
        if (id < 0) {
            int a = App.api().anilistOfMu(id, false);
            if (a > 0) id = a;
        }
        App.prefs().addInterest(id);
        c.startActivity(new Intent(c, SeriesActivity.class).putExtra("id", id).putExtra("expanded", expanded).putExtra("art", art));
    }

    private String art() {
        String given = getIntent().getStringExtra("art");
        return given != null && App.prefs().cover(show.id) == null ? given : show.art();
    }

    @Override
    protected void onCreate(Bundle state) {
        LoadLog.start("series " + getIntent().getIntExtra("id", 0));
        Finder.TRACE = com.mancat.app.AppLog.on() ? LoadLog::mark : null;
        super.onCreate(state);
        LoadLog.mark("super.onCreate done");
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        LoadLog.mark("orientation set");
        heroOpen[0] = getIntent().getBooleanExtra("expanded", false);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        setContentView(root);
        LoadLog.mark("window ready");
        load();
    }

    private void load() {
        int id = getIntent().getIntExtra("id", 0);
        com.mancat.local.Trace.enable(com.mancat.app.AppLog.on());
        if (id < 0) FRONT.execute(() -> {
            int a = App.api().anilistOfMu(id, true);
            if (a > 0 && CACHE.get(a) == null) {
                long t = System.currentTimeMillis();
                try {
                    fetch(a, true);
                } catch (Exception ignored) {
                }
                LoadLog.mark("anilist twin " + a + " fetched before switching, " + (System.currentTimeMillis() - t) + " ms");
            }
            if (a > 0 && CACHE.get(a) == null) {
                LoadLog.mark("anilist twin " + a + " not loaded, staying on " + id);
                return;
            }
            if (a > 0) runOnUiThread(() -> {
                if (isFinishing()) return;
                open(this, a, getIntent().getBooleanExtra("expanded", false));
                finish();
                overridePendingTransition(0, 0);
            });
        });
        TextView wait = Ui.text(this, 15, 400, Ui.DIM);
        wait.setText(com.mancat.app.L.t("Loading"));
        Show cached = CACHE.get(id);
        if (cached != null) {
            if (cached.info != null && cached.info.later) FRONT.execute(() -> {
                try {
                    App.api().similar(cached);
                    LoadLog.mark("similar series ready: " + cached.info.similarTrace);
                } catch (Exception ignored) {
                }
            });
            render(cached, true);
            return;
        }
        Show preview = PREVIEW.get(id);
        FRONT.execute(() -> Details.warmUrls(App.api().staleCovers(id)));
        FRONT.execute(() -> App.api().warmSimilar(id));
        java.util.concurrent.Future<Show> quick = FRONT.submit(() -> {
            Show got = patient(id);
            if (got.info != null && got.info.later) FRONT.execute(() -> {
                try {
                    App.api().similar(got);
                    LoadLog.mark("similar series ready: " + got.info.similarTrace);
                } catch (Exception ignored) {
                }
            });
            return got;
        });
        if (quick.isDone()) {
            try {
                Show fast = quick.get();
                LoadLog.mark("series info arrived at once, preview skipped");
                render(fast, true);
                return;
            } catch (Exception ignored) {
            }
        }
        if (preview != null) {
            render(preview, false);
            if (!preview.names.isEmpty()) findSoon(preview);
        } else {
            wait.setAlpha(0f);
            root.addView(wait, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            wait.animate().alpha(1f).setStartDelay(250).setDuration(180).start();
        }
        FRONT.execute(() -> {
            try {
                Show s = quick.get();
                LoadLog.mark(s.light ? "series info from cache, AniList limited" : "series info downloaded");
                main.post(() -> {
                    if (!isFinishing()) render(s, true);
                });
                if (s.light) {
                    try {
                        Show full = complete(id);
                        LoadLog.mark("series info completed");
                        main.post(() -> {
                            if (!isFinishing()) render(full, true);
                        });
                    } catch (Exception e) {
                        LoadLog.mark("series info incomplete: " + e.getMessage());
                    }
                }
            } catch (Exception e) {
                main.post(() -> {
                    if (preview == null) wait.setText(com.mancat.app.L.t("Can't connect"));
                    else Toast.makeText(this, com.mancat.app.L.t("Couldn't load the details"), Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    static final java.util.Map<Integer, Show> CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    static final java.util.Map<Integer, Show> PREVIEW = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<Integer> LOADING = java.util.concurrent.ConcurrentHashMap.newKeySet();
    static final java.util.concurrent.ExecutorService WARM = java.util.concurrent.Executors.newFixedThreadPool(2);
    static final java.util.concurrent.ExecutorService FRONT = java.util.concurrent.Executors.newCachedThreadPool();

    static Show known(int id) {
        return CACHE.get(id);
    }

    static String playLabel(Show s) {
        com.mancat.app.History.Item h = com.mancat.app.History.of(s.id);
        if (h != null && h.resumable()) return com.mancat.app.L.t("Continue: ") + h.playLabel();
        return com.mancat.app.L.t("Read");
    }

    static void playShow(Activity a, Show preview) {
        if (preview == null) return;
        com.mancat.app.History.Item h = com.mancat.app.History.of(preview.id);
        if (h != null && h.resumable()) {
            resume(a, h);
            return;
        }
        open(a, preview.id);
    }

    static void playLatest(Activity a, Show preview) {
        if (preview != null) open(a, preview.id);
    }

    static void resume(Activity a, com.mancat.app.History.Item h) {
        Show s = known(h.show);
        if (s != null) {
            ReaderActivity.open(a, s.id, h.playKey(), h.done ? 0 : (int) h.pos);
            return;
        }
        FRONT.execute(() -> {
            try {
                fetch(h.show, true);
                a.runOnUiThread(() -> ReaderActivity.open(a, h.show, h.playKey(), h.done ? 0 : (int) h.pos));
            } catch (Exception e) {
                a.runOnUiThread(() -> open(a, h.show));
            }
        });
    }

    static void warmLogo(Show s) {
        if (s == null || s.logo == null) return;
        android.util.DisplayMetrics dm = android.content.res.Resources.getSystem().getDisplayMetrics();
        Images.prefetchFirst(s.logoUrl("w500"), Math.round(260 * dm.density));
    }

    static void prefetchQuiet(int id) {
        if (known(id) != null || com.mancat.local.Catalog.busy() || !LOADING.add(id)) return;
        WARM.execute(() -> {
            try {
                if (com.mancat.local.Catalog.busy()) return;
                warmLogo(fetch(id, false));
            } catch (Exception ignored) {
            } finally {
                LOADING.remove(id);
            }
        });
    }

    static void warmDeep(int id) {
        warmImages(id);
        prefetchQuiet(id);
    }

    static void warmResume(com.mancat.app.History.Item h) {
        if (h != null) prefetchQuiet(h.show);
    }

    static void warmOn(View v, int id) {
        v.setOnTouchListener((x, e) -> {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) warmDeep(id);
            return false;
        });
    }

    static void warmImages(int id) {
        Show pv = PREVIEW.get(id);
        if (pv != null && pv.poster != null) {
            Images.prefetchFirst(Api.img("original", pv.poster), android.content.res.Resources.getSystem().getDisplayMetrics().widthPixels);
            warmLogo(pv);
        }
    }

    static void prefetch(int id) {
        warmImages(id);
        if (CACHE.containsKey(id) || com.mancat.local.Catalog.busy() || !LOADING.add(id)) return;
        MainActivity.IO.execute(() -> {
            try {
                Show s = fetch(id, false);
                warmLogo(s);
                int w = android.content.res.Resources.getSystem().getDisplayMetrics().widthPixels;
                if (s.art() != null) Images.prefetchFirst(s.art(), (int) (w * 0.46f));
            } catch (Exception ignored) {
            } finally {
                LOADING.remove(id);
            }
        });
    }

    static Show fetch(int id, boolean urgent) throws java.io.IOException {
        Show s = App.api().show(id, urgent);
        if (!s.light) CACHE.put(id, s);
        return s;
    }

    private Show complete(int id) throws Exception {
        long until = System.currentTimeMillis() + 180000;
        while (true) {
            Thread.sleep(5000);
            if (isFinishing()) throw new java.io.IOException("closed");
            try {
                Show s = fetch(id, true);
                if (!s.light) return s;
            } catch (java.io.IOException e) {
                if (System.currentTimeMillis() > until) throw e;
            }
            if (System.currentTimeMillis() > until) throw new java.io.IOException("limited");
        }
    }

    private Show patient(int id) throws Exception {
        long until = System.currentTimeMillis() + 180000;
        boolean first = true;
        while (true) {
            try {
                return fetch(id, first);
            } catch (java.io.IOException e) {
                LoadLog.mark("series info failed: " + e.getClass().getSimpleName() + " " + e.getMessage() + (System.currentTimeMillis() > until ? ", gave up" : ", retry in 3 s"));
                if (isFinishing() || System.currentTimeMillis() > until) throw e;
                first = false;
                Thread.sleep(3000);
            }
        }
    }

    private boolean partial;
    private boolean rendered;
    private final java.util.Set<String> shownParts = new java.util.HashSet<>();
    private final java.util.Set<String> nowParts = new java.util.HashSet<>();

    private void reveal(View v, String part) {
        nowParts.add(part);
        if (!rendered || shownParts.contains(part)) return;
        v.setAlpha(0f);
        v.animate().alpha(1f).setDuration(260).setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start();
    }

    private Show pendingShow;
    private boolean pendingFull;

    @Override
    public void onBackPressed() {
        if (sourceSheet != null) {
            SourceSheet s = sourceSheet;
            sourceSheet = null;
            if (s.close()) return;
        }
        if (tagSheet != null) {
            TagSheet t = tagSheet;
            tagSheet = null;
            if (t.close()) return;
        }
        if (people != null && people.back()) return;
        if (gallery != null && gallery.back()) return;
        if (grow != null && grow.open) grow.collapse();
        else super.onBackPressed();
    }

    private void render(Show s, boolean full) {
        if (!shown) {
            pendingShow = s;
            pendingFull = full;
            LoadLog.mark("page hidden, drawing on return");
            return;
        }
        if (grow != null && !grow.open && grow.progress > 0f) {
            pendingShow = s;
            pendingFull = full;
            LoadLog.mark("cover is being pulled, drawing after release");
            return;
        }
        LoadLog.mark(full ? "full info arrived, drawing" : "drawing preview");
        if (full && s.info != null && !s.info.later && s.info.similarTrace != null && s != show) LoadLog.mark("similar series ready: " + s.info.similarTrace);
        Grow was = grow != null && grow.open ? grow : null;
        int pagerX = was != null && was.pager != null ? was.pager.getScrollX() : 0;
        if (was != null && was.anim != null) was.anim.cancel();
        show = s;
        partial = !full;
        nowParts.clear();
        int y = heroOpen[0] || was != null ? 0 : scroller != null ? scroller.getScrollY() : 0;
        oldCover = coverView == null ? null : coverView.getDrawable();
        scroller = null;
        long b0 = SystemClock.uptimeMillis();
        root.removeAllViews();
        long b1 = SystemClock.uptimeMillis();
        View page = buildPhone();
        long b2 = SystemClock.uptimeMillis();
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
        LoadLog.mark("page built " + (SystemClock.uptimeMillis() - b0) + " ms (clear old " + (b1 - b0) + ", build " + (b2 - b1) + ", attach " + (SystemClock.uptimeMillis() - b2) + ")");
        LoadLog.measureNextFrame(root, full ? "full page" : "preview");
        if (gallery != null) gallery.attach();
        if (was != null && grow != null) {
            Grow g = grow;
            g.open = true;
            root.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    root.getViewTreeObserver().removeOnPreDrawListener(this);
                    if (g != grow) return true;
                    g.measure();
                    g.apply(1f);
                    g.showGallery();
                    if (g.pager != null && pagerX > 0) g.pager.post(() -> {
                        if (g.pager != null) g.pager.scrollTo(pagerX, 0);
                    });
                    return true;
                }
            });
        }
        if (y > 0 && scroller != null) {
            ScrollView sv = scroller;
            sv.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    sv.getViewTreeObserver().removeOnPreDrawListener(this);
                    sv.scrollTo(0, y);
                    return true;
                }
            });
        }
        shownParts.clear();
        shownParts.addAll(nowParts);
        rendered = true;
        if (full) findSoon(s);
    }

    private final java.util.List<Runnable> waiting = new java.util.ArrayList<>();
    private final java.util.Set<Object> pendingUi = new java.util.HashSet<>();

    private <T> void bg(java.util.concurrent.Callable<T> work, java.util.function.Consumer<T> done) {
        pendingUi.add(done);
        java.lang.ref.WeakReference<java.util.function.Consumer<T>> later = new java.lang.ref.WeakReference<>(done);
        java.lang.ref.WeakReference<SeriesActivity> me = new java.lang.ref.WeakReference<>(this);
        FRONT.execute(() -> {
            T got;
            try {
                got = work.call();
            } catch (Exception e) {
                got = null;
            }
            T result = got;
            SeriesActivity a = me.get();
            java.util.function.Consumer<T> d = later.get();
            if (a == null || d == null) return;
            a.runOnUiThread(() -> {
                a.pendingUi.remove(d);
                if (!a.isFinishing()) d.accept(result);
            });
        });
    }


    private void findSoon(Show s) {
        Finder.Listener warm = r -> {
        };
        Finder.find(s, warm);
        afterEnter(() -> {
            Finder.find(s, this);
            Finder.forget(warm);
        });
    }

    private void afterEnter(Runnable r) {
        if (entered) r.run();
        else {
            waiting.add(r);
            main.postDelayed(this::runRest, 700);
        }
    }

    @Override
    public void update(Finder.Result r) {
        LoadLog.mark("source result: " + r.searched + "/" + r.total + " sites searched, " + r.entries.size() + " chapters" + (r.done ? ", done" : ""));
        latest = r;
        main.post(() -> {
            if (posted) return;
            posted = true;
            long since = SystemClock.uptimeMillis() - lastDraw;
            long wait = lastCount == 0 && !r.entries.isEmpty() ? 50 : r.done || lastDraw == 0 ? 200 : Math.max(200, 1500 - since);
            main.postDelayed(this::drawLatest, wait);
        });
    }

    private long lastDraw;
    private int lastCount;
    private String lastSig;

    private static String sig(Finder.Result r) {
        StringBuilder b = new StringBuilder();
        b.append(r.done).append('|').append(r.entries.size());
        for (Finder.Entry e : r.entries) b.append('|').append(e.key).append(':').append(e.title).append(':').append(e.date).append(':').append(e.options.isEmpty() ? 0 : 1);
        return b.toString();
    }

    private void calm(Runnable r) {
        Grow g = grow;
        if (g != null && g.busy() && !isFinishing() && root != null) {
            root.postDelayed(() -> calm(r), 120);
            return;
        }
        r.run();
    }

    private void drawLatest() {
        Grow g = grow;
        if (g != null && g.busy() && !isFinishing() && root != null) {
            root.postDelayed(this::drawLatest, 120);
            return;
        }
        LoadLog.mark("drawing chapter list");
        posted = false;
        if (isFinishing() || show == null || latest == null) return;
        if (!shown) {
            stale = true;
            return;
        }
        result = latest;
        String sg = sig(latest);
        if (sg.equals(lastSig)) {
            LoadLog.mark("chapter list unchanged, not drawn");
            if (peek != null) peek.update(latest);
            return;
        }
        lastSig = sg;
        lastDraw = SystemClock.uptimeMillis();
        lastCount = latest.entries.size();
        fillChapters();
        LoadLog.mark("chapter list built " + (SystemClock.uptimeMillis() - lastDraw) + " ms, " + latest.entries.size() + " chapters");
        LoadLog.measureNextFrame(root, "chapter list");
        updatePlay();
        if (peek != null) peek.update(latest);
    }

    private int builds;
    private boolean entered;
    private Runnable pendingRest;

    private void runRest() {
        entered = true;
        Runnable r = pendingRest;
        pendingRest = null;
        if (r != null) {
            LoadLog.mark("adding lower sections");
            calm(r);
        }
        if (grow != null && show != null && !partial) grow.warmGallery();
        if (!waiting.isEmpty() && !isFinishing()) {
            java.util.List<Runnable> w = new java.util.ArrayList<>(waiting);
            waiting.clear();
            for (Runnable x : w) x.run();
        }
    }

    @Override
    public void onEnterAnimationComplete() {
        super.onEnterAnimationComplete();
        LoadLog.mark("opening animation done");
        runRest();
        Grow g = grow;
        if (g != null && root != null) root.postDelayed(() -> {
            if (g == grow && !isFinishing()) g.prewarm();
        }, 400);
    }

    private long seenAt;
    private long dwell;

    @Override
    protected void onPause() {
        super.onPause();
        shown = false;
        if (seenAt > 0) dwell += android.os.SystemClock.uptimeMillis() - seenAt;
        seenAt = 0;
        if (isFinishing()) {
            com.mancat.app.Signals.visit(getIntent().getIntExtra("id", 0), dwell);
            dwell = 0;
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        Show s = show != null ? show : pendingShow;
        if (s == null || isFinishing()) return;
        Finder.forget(this);
        Finder.park(s.id);
        findParked = true;
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        Show s = show != null ? show : pendingShow;
        if (findParked && s != null) {
            findParked = false;
            Finder.find(s, this);
        }
        LoadLog.mark("returned to page");
        LoadLog.measureNextFrame(root, "return");
    }

    @Override
    protected void onResume() {
        super.onResume();
        shown = true;
        seenAt = android.os.SystemClock.uptimeMillis();
        if (pendingShow != null && (grow == null || !grow.open)) {
            Show later = pendingShow;
            pendingShow = null;
            render(later, pendingFull);
            if (latest != null) stale = true;
        }
        if (stale) {
            stale = false;
            drawLatest();
        }
        if (show != null && (seenVersion != Library.version() || readVersion != com.mancat.app.History.version())) {
            seenVersion = Library.version();
            readVersion = com.mancat.app.History.version();
            fillChapters();
            updatePlay();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        LoadLog.stop();
        Finder.forget(this);
    }

    @Override
    public void finish() {
        super.finish();
        if (getIntent().getBooleanExtra("expanded", false)) overridePendingTransition(0, 0);
    }

    private String lateAbout;
    private int lateId;

    private TextView overviewText(String text) {
        TextView ov = Ui.text(this, 14, 400, 0xFFD0D0D0);
        ov.setText(text);
        ov.setMaxLines(3);
        ov.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ov.setLineSpacing(0, 1.25f);
        ov.setOnClickListener(v -> expand(ov, 3));
        return ov;
    }

    private LinearLayout.LayoutParams overviewAt() {
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(-1, -2);
        ol.topMargin = Ui.dp(this, 20);
        return ol;
    }

    private android.animation.ValueAnimator aboutAnim;

    private void expand(TextView ov, int collapsed) {
        android.graphics.Rect clip = ov.getClipBounds();
        int from = clip != null ? clip.bottom : ov.getHeight();
        if (aboutAnim != null) aboutAnim.cancel();
        int w = ov.getWidth();
        boolean open = !Boolean.TRUE.equals(ov.getTag());
        ov.setTag(open);
        int to;
        if (open) {
            ov.setMaxLines(Integer.MAX_VALUE);
            ov.setEllipsize(null);
            ov.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            to = ov.getMeasuredHeight();
        } else {
            android.text.Layout l = ov.getLayout();
            int lines = l == null ? 0 : Math.min(collapsed, l.getLineCount());
            to = lines == 0 ? from : l.getLineBottom(lines - 1) + ov.getTotalPaddingTop() + ov.getTotalPaddingBottom();
        }
        ov.setClipBounds(new android.graphics.Rect(0, 0, w, from));
        android.animation.ValueAnimator a = android.animation.ValueAnimator.ofInt(from, to);
        a.setDuration(open ? 320 : 220);
        a.setInterpolator(ease);
        a.addUpdateListener(x -> ov.setClipBounds(new android.graphics.Rect(0, 0, w, (int) x.getAnimatedValue())));
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(android.animation.Animator x) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(android.animation.Animator x) {
                ov.setClipBounds(null);
                if (!open && !cancelled) {
                    ov.setMaxLines(collapsed);
                    ov.setEllipsize(android.text.TextUtils.TruncateAt.END);
                }
                if (aboutAnim == x) aboutAnim = null;
            }
        });
        aboutAnim = a;
        a.start();
    }

    private View buildPhone() {
        LoadLog.lap(null);
        int top = statusBar();
        int screen = getResources().getDisplayMetrics().widthPixels;
        PullScroll scroll = new PullScroll(this);
        scroller = scroll;
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(col);

        col.setClipChildren(false);
        col.setClipToPadding(false);
        FrameLayout head = new FrameLayout(this);
        head.setClipChildren(false);
        head.setClipToPadding(false);
        col.addView(head, new LinearLayout.LayoutParams(-1, -2));
        FrameLayout bg = new FrameLayout(this);
        head.addView(bg, new FrameLayout.LayoutParams(-1, -1));
        ImageView back = new Blurred(this);
        backView = back;
        back.setScaleType(ImageView.ScaleType.CENTER_CROP);
        String art = art();
        Images.load(back, art, Ui.dp(this, 160));
        bg.addView(back, new FrameLayout.LayoutParams(-1, -1));
        View dark = new View(this);
        dark.setBackgroundColor(0x8C000000);
        bg.addView(dark, new FrameLayout.LayoutParams(-1, -1));
        View fade = new View(this);
        fade.setBackground(Ui.fade(GradientDrawable.Orientation.TOP_BOTTOM, Ui.BG, 0f, 1f));
        FrameLayout.LayoutParams fadeAt = new FrameLayout.LayoutParams(-1, Ui.dp(this, 160), Gravity.BOTTOM);
        fadeAt.bottomMargin = Ui.dp(this, 6);
        bg.addView(fade, fadeAt);
        View floor = new View(this);
        floor.setBackgroundColor(Ui.BG);
        bg.addView(floor, new FrameLayout.LayoutParams(-1, Ui.dp(this, 6) + 2, Gravity.BOTTOM));

        LinearLayout top0 = new LinearLayout(this);
        top0.setOrientation(LinearLayout.VERTICAL);
        top0.setClipChildren(false);
        top0.setClipToPadding(false);
        top0.setPadding(0, top, 0, Ui.dp(this, 8));
        head.addView(top0, new FrameLayout.LayoutParams(-1, -2));
        ImageView backBtn = Ui.icon(this, R.drawable.ic_arrow_left, 24, Ui.WHITE);
        backBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        backBtn.setOnClickListener(v -> onBackPressed());
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(backBtn, bl);
        if (App.prefs().dev()) {
            bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            ImageView wrench = Ui.icon(this, R.drawable.ic_wrench, 22, Ui.WHITE);
            wrench.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            wrench.setContentDescription(com.mancat.app.L.t("Where the data comes from"));
            wrench.setOnClickListener(v -> {
                if (sourceSheet != null && sourceSheet.close()) {
                    sourceSheet = null;
                    return;
                }
                sourceSheet = SourceSheet.open(this, show.id, show.title);
            });
            bar.addView(wrench, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        }
        LinearLayout.LayoutParams barL = new LinearLayout.LayoutParams(-1, -2);
        barL.setMargins(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 8));
        top0.addView(bar, barL);

        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        top0.addView(row, new LinearLayout.LayoutParams(-1, -2));
        View growSpace = new View(this);
        top0.addView(growSpace, new LinearLayout.LayoutParams(-1, 0));
        int cw = (int) (screen * 0.46f);
        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(Ui.round(this, 0xFF1A1A1A, 8));
        cover.setClipToOutline(true);

        if (oldCover != null) cover.setImageDrawable(oldCover);
        String coverUrl = art();
        if (coverUrl != null) Images.direct(cover, coverUrl, cw);
        coverView = cover;
        cover.setOnLongClickListener(v -> {
            if (!App.prefs().dev()) return false;
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("mancat", LoadLog.text()));
            Toast.makeText(this, com.mancat.app.L.t("Load log copied"), Toast.LENGTH_SHORT).show();
            return true;
        });
        coverWidth = cw;
        FrameLayout coverBox = new FrameLayout(this);
        coverBox.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        int flagRes = flag(show.country);
        ImageView flag = null;
        if (flagRes != 0) {
            flag = new ImageView(this);
            flag.setImageResource(flagRes);
            flag.setScaleType(ImageView.ScaleType.FIT_XY);
            FrameLayout.LayoutParams fl = new FrameLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 16), Gravity.BOTTOM | Gravity.END);
            fl.setMargins(0, 0, Ui.dp(this, 8), Ui.dp(this, 8));
            coverBox.addView(flag, fl);
        }
        row.addView(coverBox, new LinearLayout.LayoutParams(cw, cw * 3 / 2));
        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(0, -1, 1);
        sl.setMarginStart(Ui.dp(this, 14));
        row.addView(side, sl);
        LoadLog.lap("cover");
        header(side);
        LoadLog.lap("title");

        LinearLayout buttons = buttons();
        buttons.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        LinearLayout.LayoutParams btl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 48));
        btl.topMargin = Ui.dp(this, 16);
        top0.addView(buttons, btl);
        LoadLog.lap("buttons");
        View chips = chips();
        LoadLog.lap("tags");
        LinearLayout.LayoutParams chl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 32));
        chl.topMargin = Ui.dp(this, 14);
        top0.addView(chips, chl);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 48));
        col.addView(body);
        grow = new Grow(row, coverBox, flag, side, growSpace, cw);
        scroll.setListener(grow);
        String about = show.overview.isEmpty() ? HomePhone.about(show) : show.overview;
        if (about.isEmpty() && lateId == show.id && lateAbout != null) about = lateAbout;
        LinearLayout aboutBones = null;
        if (about.isEmpty() && (partial || show.overviewLater)) {
            aboutBones = new LinearLayout(this);
            aboutBones.setOrientation(LinearLayout.VERTICAL);
            int[] widths = {-1, -1, Ui.dp(this, 200)};
            for (int i = 0; i < widths.length; i++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(widths[i], Ui.dp(this, 12));
                if (i > 0) lp.topMargin = Ui.dp(this, 10);
                aboutBones.addView(bone(4), lp);
            }
            LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(-1, -2);
            ol.topMargin = Ui.dp(this, 24);
            body.addView(aboutBones, ol);
        }
        TextView ov = null;
        if (!about.isEmpty()) {
            ov = overviewText(about);
            body.addView(ov, overviewAt());
            reveal(ov, "overview");
        }
        if (show.overviewLater && !partial) {
            TextView shown = ov;
            LinearLayout bones = aboutBones;
            String had = about;
            int sid = show.id;
            bg(() -> App.api().overviewLater(sid), t -> {
                    boolean got = t != null && !t.trim().isEmpty();
                    if (got) {
                        lateId = sid;
                        lateAbout = t;
                    }
                    if (shown != null) {
                        if (got && !t.equals(had)) shown.setText(t);
                        return;
                    }
                    if (bones == null || bones.getParent() == null) return;
                    android.view.ViewGroup parent = (android.view.ViewGroup) bones.getParent();
                    int at = parent.indexOfChild(bones);
                    parent.removeView(bones);
                    if (!got) return;
                    TextView text = overviewText(t);
                    parent.addView(text, at, overviewAt());
                    text.setAlpha(0f);
                    text.animate().alpha(1f).setDuration(260).setInterpolator(ease).start();
            });
        }

        LoadLog.lap("description");
        LinearLayout noteBox = new LinearLayout(this);
        noteBox.setGravity(Gravity.CENTER_VERTICAL);
        chapterNote = Ui.line(this, 18, 600, Ui.WHITE);
        noteBox.addView(chapterNote, new LinearLayout.LayoutParams(0, -2, 1));
        chapterSpin = new Spinner(this, 3);
        noteBox.addView(chapterSpin, new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24)));
        ImageView sort = Ui.icon(this, R.drawable.ic_arrow_up_down, 22, Ui.WHITE);
        sort.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        chapterSort = sort;
        sort.setOnClickListener(v -> {
            if (sortRetry) {
                retryChapters();
                return;
            }
            newestFirst = !newestFirst;
            chapterPlaced = false;
            fillChapters();
        });
        LinearLayout.LayoutParams so = new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44));
        so.setMarginEnd(-Ui.dp(this, 10));
        noteBox.addView(sort, so);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 48));
        nl.topMargin = Ui.dp(this, 18);
        body.addView(noteBox, nl);
        noteSkeleton = bone(6);
        noteBox.addView(noteSkeleton, 0, new LinearLayout.LayoutParams(Ui.dp(this, 110), Ui.dp(this, 18)));

        chapterList = new InnerList(this);
        chapterList.setDivider(null);
        chapterList.setDividerHeight(0);
        chapterList.setSelector(new android.graphics.drawable.ColorDrawable(0));
        chapterList.setVerticalScrollBarEnabled(false);
        chapterList.setOverScrollMode(View.OVER_SCROLL_NEVER);
        chapterAdapter = new ChapterAdapter();
        chapterList.setAdapter(chapterAdapter);
        chapterList.setOnItemClickListener((p, v, i, id) -> ReaderActivity.open(this, show.id, chapterItems.get(i), App.prefs().page(show.id, chapterItems.get(i).key)));
        body.addView(chapterList, new LinearLayout.LayoutParams(-1, 0));
        chapterSkeleton = new LinearLayout(this);
        chapterSkeleton.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < VISIBLE_ROWS; i++) {
            LinearLayout r = new LinearLayout(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout lines = new LinearLayout(this);
            lines.setOrientation(LinearLayout.VERTICAL);
            lines.addView(bone(4), new LinearLayout.LayoutParams(Ui.dp(this, 120 + (i * 37) % 60), Ui.dp(this, 14)));
            LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(Ui.dp(this, 72), Ui.dp(this, 11));
            l2.topMargin = Ui.dp(this, 8);
            lines.addView(bone(4), l2);
            r.addView(lines, new LinearLayout.LayoutParams(-2, -2));
            chapterSkeleton.addView(r, new LinearLayout.LayoutParams(-1, rowHeight()));
        }
        body.addView(chapterSkeleton, new LinearLayout.LayoutParams(-1, -2));
        chapterPlaced = false;
        LoadLog.lap("header");
        if (result == null) result = Finder.last(show.id);
        fillChapters();
        LoadLog.lap("chapters");
        int gen = ++builds;
        Show built = show;
        boolean part = partial;
        Runnable rest = () -> {
            if (gen != builds || isFinishing()) return;
            LoadLog.laps();
            LoadLog.lap(null);
            if (!part) {
                if (gallery == null || gallery.id != built.id) gallery = new Gallery(this, built, root);
                if (gallery.box.getParent() != null) ((android.view.ViewGroup) gallery.box.getParent()).removeView(gallery.box);
                body.addView(gallery.box);
                LoadLog.lap("gallery");
            }
            peek = null;
            if (Peek.wanted(built)) {
                peek = new Peek(this, built);
                body.addView(peek.box);
                peek.update(result);
                LoadLog.lap("browse");
            }
            if (built.info != null && !part) {
                body.addView(new Stacks(this, built).box);
                LoadLog.lap("lists");
            }
            LoadLog.laps();
            if (built.info != null && !part) body.postOnAnimation(() -> calm(() -> {
                if (gen != builds || isFinishing()) return;
                LoadLog.lap(null);
                View people = characters();
                if (people != null) {
                    body.addView(people);
                    reveal(people, "cast");
                }
                LoadLog.lap("characters");
                LoadLog.laps();
                body.postOnAnimation(() -> calm(() -> {
                    if (gen != builds || isFinishing()) return;
                    LoadLog.lap(null);
                    Details more = new Details(this, built);
                    more.similar(body);
                    LoadLog.lap("similar");
                    LoadLog.laps();
                    scroll.getViewTreeObserver().addOnScrollChangedListener(() -> {
                        if (!more.wantsMore() || scroll.getChildCount() == 0) return;
                        int left = scroll.getChildAt(0).getBottom() - scroll.getScrollY() - scroll.getHeight();
                        if (left < scroll.getHeight()) more.more();
                    });
                }));
            }));
        };
        if (entered) calm(rest);
        else {
            pendingRest = rest;
            main.postDelayed(this::runRest, 700);
        }
        LoadLog.laps();
        return scroll;
    }

    private boolean newestFirst = true;
    private Gallery gallery;
    private CharacterGallery people;
    private Grow grow;
    private ImageView backView;
    private ImageView coverView;
    private android.graphics.drawable.Drawable oldCover;
    private int coverWidth;

    private final android.view.animation.PathInterpolator ease = new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f);

    private final class Grow implements PullScroll.Listener {
        final LinearLayout row;
        final FrameLayout box;
        final View flag;
        final View side;
        final View space;
        final int cw;
        final int ch;
        float progress;
        boolean open;
        android.animation.ValueAnimator anim;
        Pager pager;
        LinearLayout strip;
        final List<String> urls = new java.util.ArrayList<>();
        int inner;
        int tw;
        int th;

        Grow(LinearLayout row, FrameLayout box, View flag, View side, View space, int cw) {
            this.row = row;
            this.box = box;
            this.flag = flag;
            this.side = side;
            this.space = space;
            this.cw = cw;
            ch = cw * 3 / 2;
        }

        void measure() {
            inner = row.getWidth() - row.getPaddingLeft() - row.getPaddingRight();
            int[] at = new int[2];
            box.getLocationInWindow(at);
            int[] base = new int[2];
            root.getLocationInWindow(base);
            int room = root.getHeight() - (at[1] - base[1]) - Ui.dp(SeriesActivity.this, 84);
            tw = inner;
            th = tw * 3 / 2;
            if (th > room) {
                th = Math.max(ch, room);
                tw = th * 2 / 3;
            }
        }

        void apply(float p) {
            progress = p;
            if (cw <= 0 || tw <= 0) return;
            float s = 1f + ((float) tw / cw - 1f) * p;
            if (Float.isNaN(s) || Float.isInfinite(s)) return;
            box.setPivotX(0);
            box.setPivotY(0);
            box.setScaleX(s);
            box.setScaleY(s);
            box.setTranslationX((inner - tw) / 2f * p);
            box.setTranslationZ(p > 0f ? 1f : 0f);
            if (flag != null) {
                flag.setPivotX(flag.getWidth());
                flag.setPivotY(flag.getHeight());
                flag.setScaleX(1f / s);
                flag.setScaleY(1f / s);
            }
            int delta = Math.round((th - ch) * p);
            android.view.ViewGroup.LayoutParams sl = space.getLayoutParams();
            if (sl.height != delta) {
                sl.height = delta;
                space.setLayoutParams(sl);
            }
            side.setAlpha(Math.max(0f, 1f - p * 1.8f));
        }

        void animateTo(float target, Runnable end) {
            if (anim != null) anim.cancel();
            anim = android.animation.ValueAnimator.ofFloat(progress, target);
            anim.setDuration(360);
            anim.setInterpolator(ease);
            anim.addUpdateListener(v -> apply((float) v.getAnimatedValue()));
            if (end != null) anim.addListener(new android.animation.AnimatorListenerAdapter() {
                boolean cancelled;

                @Override
                public void onAnimationCancel(android.animation.Animator x) {
                    cancelled = true;
                }

                @Override
                public void onAnimationEnd(android.animation.Animator x) {
                    if (!cancelled) end.run();
                }
            });
            anim.start();
        }

        @Override
        public void pull(float dy) {
            if (anim != null) anim.cancel();
            if (progress == 0f) {
                measure();
                warmGallery();
            }
            apply(Math.min(1f, dy / Ui.dp(SeriesActivity.this, 300)));
        }

        @Override
        public void release(float dy) {
            if (dy > Ui.dp(SeriesActivity.this, 90)) {
                open = true;
                animateTo(1f, this::showGallery);
            } else {
                open = false;
                animateTo(0f, this::renderPending);
            }
        }

        @Override
        public boolean expanded() {
            return open;
        }

        @Override
        public void collapse() {
            if (!open) return;
            open = false;
            pick();
            hideGallery();
            animateTo(0f, this::renderPending);
        }

        void renderPending() {
            Show later = pendingShow;
            if (later == null || open) return;
            pendingShow = null;
            render(later, pendingFull);
        }

        List<String> warmed;
        boolean warming;

        boolean busy() {
            return progress > 0f && !open || anim != null && anim.isRunning();
        }

        void prewarm() {
            if (progress > 0f || open) return;
            measure();
            if (tw <= 0) return;
            Images.prefetch(art(), tw);
            warmGallery();
        }

        void warmGallery() {
            if (warming || warmed != null) return;
            warming = true;
            int id = show.id;
            FRONT.execute(() -> {
                try {
                    List<String> more = App.api().covers(id);
                    for (int i = 0; i < more.size() && i < 4; i++) Images.prefetch(Api.img("w342", more.get(i)), 120);
                    main.post(() -> {
                        if (show.id == id) warmed = more;
                    });
                } catch (Exception ignored) {
                }
                main.post(() -> warming = false);
            });
        }

        final java.util.Set<Integer> sharp = new java.util.HashSet<>();

        void sharpen() {
            if (pager == null || strip == null) return;
            int w = pager.getWidth();
            if (w <= 0) return;
            int idx = Math.round((float) pager.getScrollX() / w);
            for (int i = idx; i <= idx + 1; i++) {
                if (i <= 0 || i >= strip.getChildCount() || sharp.contains(i)) continue;
                View v = strip.getChildAt(i);
                Object tag = v.getTag(com.mancat.R.id.cover_high);
                if (!(v instanceof ImageView) || !(tag instanceof String[])) continue;
                sharp.add(i);
                String[] c = (String[]) tag;
                Images.progressive((ImageView) v, c[0], 342, c[1], tw);
            }
        }

        void showGallery() {
            if (!open || pager != null) return;
            Pager pg = new Pager(SeriesActivity.this, this::collapse);
            pager = pg;
            pg.setBackground(Ui.round(SeriesActivity.this, 0x00000000, 8));
            pg.setClipToOutline(true);
            LinearLayout strip = new LinearLayout(SeriesActivity.this);
            this.strip = strip;
            urls.clear();
            pg.addView(strip, new FrameLayout.LayoutParams(-2, -1));
            sharp.clear();
            pg.setOnScrollChangeListener((v, x, y, ox, oy) -> sharpen());
            box.addView(pg, 1, new FrameLayout.LayoutParams(-1, -1));
            addCatcher(pg);
            addFirst(strip);
            urls.add(show.cover);
            prints.clear();
            View c0 = box.getChildAt(0);
            android.graphics.Bitmap first = bitmapOf(c0 instanceof ImageView ? ((ImageView) c0).getDrawable() : null);
            if (first != null) prints.add(new long[]{Images.dhash(first), 0});
            List<String[]> cand = new java.util.ArrayList<>();
            if (show.baseCover != null && !show.baseCover.equals(show.cover)) cand.add(new String[]{show.baseCover, null});
            offer(pg, cand);
            int id = show.id;
            List<String> ready = warmed;
            FRONT.execute(() -> {
                try {
                    List<String> more = ready != null ? ready : App.api().covers(id);
                    main.post(() -> {
                        if (pager != pg || isFinishing()) return;
                        List<String[]> next = new java.util.ArrayList<>();
                        for (String m : more) next.add(new String[]{Api.img("w342", m), Api.img("w780", m)});
                        offer(pg, next);
                    });
                } catch (Exception ignored) {
                }
            });
        }

        final List<long[]> prints = new java.util.ArrayList<>();
        ImageView firstSharp;

        void better(int page, String[] c) {
            if (strip == null || page >= strip.getChildCount() || page >= urls.size() || urls.get(page).endsWith(".512.jpg")) return;
            if (page == 0) {
                urls.set(0, c[0]);
                if (firstSharp != null) Images.load(firstSharp, c[1], tw, b -> main.post(() -> firstSharp.animate().alpha(1f).setDuration(220).start()));
                return;
            }
            View v = strip.getChildAt(page);
            urls.set(page, c[0]);
            v.setTag(com.mancat.R.id.cover_high, new String[]{c[0], c[1]});
            sharp.remove(page);
            sharpen();
        }
        final List<Object[]> waiting = new java.util.ArrayList<>();

        void offer(Pager pg, List<String[]> cand) {
            for (String[] c : cand) {
                if (urls.contains(c[0])) continue;
                Object[] slot = {c, null, false};
                waiting.add(slot);
                Images.peek(c[0], 120, b -> {
                    slot[1] = b;
                    slot[2] = true;
                    flush(pg);
                });
            }
        }

        void flush(Pager pg) {
            if (pager != pg || isFinishing()) {
                waiting.clear();
                return;
            }
            java.util.Iterator<Object[]> it = waiting.iterator();
            while (it.hasNext()) {
                Object[] slot = it.next();
                if (!(Boolean) slot[2]) continue;
                it.remove();
                String[] c = (String[]) slot[0];
                android.graphics.Bitmap b = (android.graphics.Bitmap) slot[1];
                if (b == null || urls.contains(c[0])) continue;
                long h = Images.dhash(b);
                int same = -1;
                for (long[] p : prints) if (Long.bitCount(p[0] ^ h) <= 10) {
                    same = (int) p[1];
                    break;
                }
                if (same >= 0) {
                    if (c[1] != null) better(same, c);
                    continue;
                }
                prints.add(new long[]{h, urls.size()});
                addPage(strip, c[0], c[1]);
                urls.add(c[0]);
            }
            sharpen();
        }

        void addFirst(LinearLayout strip) {
            FrameLayout page = new FrameLayout(SeriesActivity.this);
            ImageView base = new ImageView(SeriesActivity.this);
            base.setScaleType(ImageView.ScaleType.CENTER_CROP);
            View c = box.getChildAt(0);
            android.graphics.drawable.Drawable d = c instanceof ImageView ? ((ImageView) c).getDrawable() : null;
            android.graphics.drawable.Drawable.ConstantState cs = d == null ? null : d.getConstantState();
            if (cs != null) base.setImageDrawable(cs.newDrawable(getResources()).mutate());
            else if (d != null) {
                android.graphics.Bitmap bm = bitmapOf(d);
                if (bm != null) base.setImageBitmap(bm);
            }
            page.addView(base, new FrameLayout.LayoutParams(-1, -1));
            ImageView sharp = new ImageView(SeriesActivity.this);
            sharp.setScaleType(ImageView.ScaleType.CENTER_CROP);
            sharp.setAlpha(0f);
            firstSharp = sharp;
            page.addView(sharp, new FrameLayout.LayoutParams(-1, -1));
            String url = art();
            Images.load(sharp, url, tw, b -> main.post(() -> sharp.animate().alpha(1f).setDuration(220).setInterpolator(ease).start()));
            strip.addView(page, new LinearLayout.LayoutParams(cw, ch));
        }

        void addPage(LinearLayout strip, String low, String high) {
            ImageView img = new ImageView(SeriesActivity.this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Images.load(img, low, high == null ? tw : 342);
            if (high != null) img.setTag(com.mancat.R.id.cover_high, new String[]{low, high});
            strip.addView(img, new LinearLayout.LayoutParams(cw, ch));
        }

        void pick() {
            if (pager == null || strip == null) return;
            int w = pager.getWidth();
            if (w <= 0) return;
            int idx = Math.round((float) pager.getScrollX() / w);
            if (idx <= 0 || idx >= urls.size() || idx >= strip.getChildCount()) return;
            View page = strip.getChildAt(idx);
            android.graphics.Bitmap bm = bitmapOf(page instanceof ImageView ? ((ImageView) page).getDrawable() : null);
            View c = box.getChildAt(0);
            if (bm != null && c instanceof ImageView) ((ImageView) c).setImageBitmap(bm);
            String url = urls.get(idx);
            App.prefs().cover(show.id, url.equals(show.baseCover) ? null : url);
            for (Show x : new Show[]{show, CACHE.get(show.id), PREVIEW.get(show.id)}) {
                if (x == null) continue;
                x.cover = url;
                x.poster = null;
                x.hero = url.endsWith(".512.jpg") ? url.substring(0, url.length() - 8) : null;
            }
            if (backView != null) {
                android.graphics.drawable.Drawable old = backView.getDrawable();
                if (bm != null && old != null) {
                    android.graphics.Bitmap ob = bitmapOf(old);
                    android.graphics.drawable.TransitionDrawable fade = new android.graphics.drawable.TransitionDrawable(new android.graphics.drawable.Drawable[]{
                            ob != null ? new android.graphics.drawable.BitmapDrawable(getResources(), ob) : old,
                            new android.graphics.drawable.BitmapDrawable(getResources(), bm)});
                    fade.setCrossFadeEnabled(true);
                    backView.setTag(null);
                    backView.setImageDrawable(fade);
                    fade.startTransition(420);
                } else if (bm != null) {
                    backView.setTag(null);
                    backView.setImageBitmap(bm);
                } else {
                    Images.load(backView, url, Ui.dp(SeriesActivity.this, 160));
                }
            }
        }

        android.graphics.Bitmap bitmapOf(android.graphics.drawable.Drawable d) {
            while (d instanceof android.graphics.drawable.LayerDrawable) {
                android.graphics.drawable.LayerDrawable l = (android.graphics.drawable.LayerDrawable) d;
                if (l.getNumberOfLayers() == 0) return null;
                d = l.getDrawable(l.getNumberOfLayers() - 1);
            }
            return d instanceof android.graphics.drawable.BitmapDrawable ? ((android.graphics.drawable.BitmapDrawable) d).getBitmap() : null;
        }

        View catcher;

        void addCatcher(Pager pg) {
            int[] at = new int[2];
            box.getLocationInWindow(at);
            int[] base = new int[2];
            root.getLocationInWindow(base);
            float s = box.getScaleX();
            View v = new View(SeriesActivity.this);
            v.setOnTouchListener((x, e) -> {
                android.view.MotionEvent ev = android.view.MotionEvent.obtain(e);
                ev.setLocation(e.getX() / s, e.getY() / s);
                pg.dispatchTouchEvent(ev);
                ev.recycle();
                return true;
            });
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(cw * s), Math.round(ch * s));
            lp.leftMargin = at[0] - base[0];
            lp.topMargin = at[1] - base[1];
            root.addView(v, lp);
            catcher = v;
        }

        void hideGallery() {
            if (catcher != null) {
                root.removeView(catcher);
                catcher = null;
            }
            if (pager == null) return;
            box.removeView(pager);
            pager = null;
        }
    }

    
    private static final class Pager extends HorizontalScrollView {
        private final Runnable close;
        private final int slop;
        private final int fling;
        private float downX;
        private float downY;
        private int startX;
        private boolean vertical;
        private android.view.VelocityTracker velocity;

        Pager(Context c, Runnable close) {
            super(c);
            this.close = close;
            android.view.ViewConfiguration vc = android.view.ViewConfiguration.get(c);
            slop = vc.getScaledTouchSlop();
            fling = vc.getScaledMinimumFlingVelocity() * 3;
            setHorizontalScrollBarEnabled(false);
            setOverScrollMode(View.OVER_SCROLL_NEVER);
        }

        private void begin(android.view.MotionEvent e) {
            downX = e.getX();
            downY = e.getY();
            startX = getScrollX();
            vertical = false;
            if (velocity != null) velocity.recycle();
            velocity = android.view.VelocityTracker.obtain();
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        }

        @Override
        public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) begin(e);
            return super.onInterceptTouchEvent(e);
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            if (velocity != null) velocity.addMovement(e);
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    begin(e);
                    velocity.addMovement(e);
                    break;
                case android.view.MotionEvent.ACTION_MOVE: {
                    float dx = e.getX() - downX;
                    float dy = e.getY() - downY;
                    if (!vertical && Math.abs(dy) > slop * 3 && Math.abs(dy) > Math.abs(dx) * 2f) vertical = true;
                    if (vertical) return true;
                    break;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL: {
                    float vx = 0;
                    if (velocity != null) {
                        velocity.computeCurrentVelocity(1000);
                        vx = velocity.getXVelocity();
                        velocity.recycle();
                        velocity = null;
                    }
                    boolean up = e.getActionMasked() == android.view.MotionEvent.ACTION_UP;
                    if (up && (vertical || Math.abs(e.getX() - downX) < slop && Math.abs(e.getY() - downY) < slop)) {
                        close.run();
                        return true;
                    }
                    int w = getWidth();
                    if (w <= 0) return true;
                    int page = Math.round((float) startX / w);
                    float moved = getScrollX() - startX;
                    if (vx < -fling || moved > w * 0.12f) page++;
                    else if (vx > fling || moved < -w * 0.12f) page--;
                    View c = getChildAt(0);
                    int pages = c == null ? 1 : Math.max(1, Math.round((float) c.getWidth() / w));
                    page = Math.max(0, Math.min(pages - 1, page));
                    smoothScrollTo(page * w, 0);
                    return true;
                }
                default:
                    break;
            }
            return super.onTouchEvent(e);
        }
    }
    private Peek peek;
    private LinearLayout chapterSkeleton;
    private View noteSkeleton;

    private View bone(int radius) {
        View v = new View(this);
        v.setBackground(Ui.round(this, 0x1FFFFFFF, radius));
        return v;
    }

    private void header(LinearLayout side) {
        TextView t = Ui.text(this, 21, 700, Ui.WHITE);
        t.setText(show.title);
        t.setOnLongClickListener(v -> {
            android.content.ClipboardManager cb = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cb != null) cb.setPrimaryClip(android.content.ClipData.newPlainText("title", show.title));
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            Toast.makeText(this, com.mancat.app.L.t("Title copied"), Toast.LENGTH_SHORT).show();
            return true;
        });
        t.setMaxLines(4);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        side.addView(t);
        reveal(t, "title");
        java.util.List<String> alts = new java.util.ArrayList<>();
        java.util.List<String> pool = new java.util.ArrayList<>();
        if (!com.mancat.app.L.en()) pool.addAll(show.trNames);
        if (!show.romanized()) pool.add(show.romaji);
        pool.addAll(show.names);
        pool.add(show.nativeTitle);
        pool.addAll(show.rawNames);
        java.util.Set<String> seen = new java.util.HashSet<>();
        if (show.title != null) seen.add(show.title.trim().toLowerCase(java.util.Locale.ROOT));
        if (show.romanized() && show.romaji != null) seen.add(show.romaji.trim().toLowerCase(java.util.Locale.ROOT));
        for (String n : pool) {
            if (n == null || n.trim().isEmpty()) continue;
            if (seen.add(n.trim().toLowerCase(java.util.Locale.ROOT))) alts.add(n.trim());
        }
        if (!alts.isEmpty()) {
            TextView alt = Ui.text(this, 14, 400, 0xFFA0A0A0);
            alt.setText(String.join(", ", alts));
            alt.setMaxLines(2);
            alt.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, -2);
            al.topMargin = Ui.dp(this, 6);
            side.addView(alt, al);
        }
        View gap = new View(this);
        side.addView(gap, new LinearLayout.LayoutParams(-1, 0, 1));
        if (!alts.isEmpty()) {
            TextView alt = (TextView) side.getChildAt(side.indexOfChild(gap) - 1);
            alt.setOnClickListener(v -> {
                boolean open = alt.getMaxLines() <= 2;
                int lines = 2;
                if (open) {
                    int room = alt.getHeight() + gap.getHeight() - Ui.dp(this, 16);
                    lines = Math.max(2, room / Math.max(1, alt.getLineHeight()));
                }
                if (lines == alt.getMaxLines()) return;
                android.transition.TransitionManager.beginDelayedTransition(side, new android.transition.ChangeBounds().setDuration(220));
                alt.setMaxLines(lines);
            });
        }
        if (show.info == null && partial) {
            LinearLayout.LayoutParams sk = new LinearLayout.LayoutParams(Ui.dp(this, 130), Ui.dp(this, 14));
            sk.bottomMargin = Ui.dp(this, 8);
            side.addView(bone(4), sk);
        }
        java.util.List<String> authors = new java.util.ArrayList<>();
        java.util.List<Show.Staff> people = new java.util.ArrayList<>();
        if (show.info != null) for (Show.Staff st : show.info.staff) {
            String r = st.role.toLowerCase(java.util.Locale.ROOT);
            if ((r.contains("story") || r.contains("art")) && !authors.contains(st.name)) {
                authors.add(st.name);
                people.add(st);
            }
        }
        if (!authors.isEmpty()) {
            TextView au = Ui.text(this, 14, 600, Ui.WHITE);
            android.text.SpannableStringBuilder names = new android.text.SpannableStringBuilder();
            for (Show.Staff st : people) {
                if (names.length() > 0) names.append(", ");
                int from = names.length();
                names.append(st.name);
                names.setSpan(new android.text.style.ClickableSpan() {
                    @Override
                    public void onClick(View v) {
                        StackActivity.staff(SeriesActivity.this, st);
                    }

                    @Override
                    public void updateDrawState(android.text.TextPaint p) {
                        p.setUnderlineText(false);
                    }
                }, from, names.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            au.setText(names);
            au.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
            au.setHighlightColor(0x33FFFFFF);
            au.setMaxLines(2);
            au.setEllipsize(android.text.TextUtils.TruncateAt.END);
            side.addView(au);
            reveal(au, "authors");
        }
        StringBuilder m = new StringBuilder();
        if (show.year > 0) m.append(show.year);
        if (show.info != null && show.info.score > 0) {
            if (m.length() > 0) m.append(", ");
            m.append(com.mancat.app.L.f("%s score", String.format(com.mancat.app.L.locale(), "%.1f", show.info.score / 10f)));
        }
        if (m.length() > 0) {
            TextView meta = Ui.line(this, 14, 400, 0xFFA0A0A0);
            meta.setText(m.toString());
            LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-1, -2);
            ml.topMargin = Ui.dp(this, 4);
            side.addView(meta, ml);
        }
    }

    private static final java.util.regex.Pattern SEXY = java.util.regex.Pattern.compile(
            "(?i)breast|nud|sex|nipple|borderline|tentacle|pant(y|ies)|pervert|fan ?service|erotic|lewd|ecchi|smut|bust|butt|underwear|naked|incest|rape|assault|harass|fetish|bdsm|bondage|sadis|masoch|dominant");

    private View chips() {
        HorizontalScrollView chips = new HorizontalScrollView(this);
        chips.setHorizontalScrollBarEnabled(false);
        chips.setOverScrollMode(View.OVER_SCROLL_NEVER);
        chips.setClipToPadding(false);
        chips.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        chips.addView(row, new FrameLayout.LayoutParams(-2, -1));
        if (partial && show.genres.isEmpty()) {
            int[] widths = {72, 64, 80, 70, 88};
            for (int w : widths) {
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(Ui.dp(this, w), Ui.dp(this, 32));
                if (row.getChildCount() > 0) cl.setMarginStart(Ui.dp(this, 8));
                row.addView(bone(8), cl);
            }
            return chips;
        }
        java.util.List<String> tags = new java.util.ArrayList<>();
        tags.add(show.kind());
        if ("ONE_SHOT".equals(show.format)) tags.add("One-Shot");
        for (String g : show.genres) if (!tags.contains(g)) tags.add(g);
        for (String g : tags) chip(row, g);
        java.util.List<String> topics = new java.util.ArrayList<>();
        boolean mature = App.prefs().mature();
        for (String t : show.topics) if (!tags.contains(t) && (mature || !SEXY.matcher(t).find())) topics.add(t);
        if (!topics.isEmpty() && !partial && show.id < 0) for (String t : topics) chip(row, t, true);
        else if (!topics.isEmpty() && !partial) bg(() -> {
            try {
                return App.api().labels(topics);
            } catch (Exception e) {
                return topics;
            }
        }, shown -> {
            java.util.List<String> names = shown == null ? topics : shown;
            for (int i = 0; i < topics.size(); i++) {
                com.mancat.api.Genres.learn(topics.get(i), names.get(i));
                chip(row, topics.get(i));
            }
        });
        if (!partial && show.id > 0) {
            int sid = show.id;
            bg(() -> App.api().muLate(sid), late -> {
                if (late == null || isFinishing() || show == null || show.id != sid) return;
                for (String l : late) if (!tags.contains(l) && !topics.contains(l) && (mature || !SEXY.matcher(l).find())) {
                    topics.add(l);
                    chip(row, l);
                }
            });
        }
        reveal(chips, "meta");
        return chips;
    }

    private void chip(LinearLayout row, String g) {
        chip(row, g, false);
    }

    private void chip(LinearLayout row, String g, boolean raw) {
        TextView c = Ui.line(this, 13, 500, Ui.WHITE);
        c.setText(raw ? g : com.mancat.api.Genres.tr(g));
        c.setGravity(Gravity.CENTER);
        c.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        c.setBackground(Ui.round(this, 0x2EFFFFFF, 8));
        c.setOnClickListener(v -> startActivity(new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("genre", g).putExtra("from", show.id)));
        c.setOnLongClickListener(v -> {
            if (tagSheet != null) tagSheet.close();
            tagSheet = TagSheet.open(this, root, g, () -> startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("genre", g).putExtra("from", show.id)));
            return true;
        });
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, Ui.dp(this, 32));
        if (row.getChildCount() > 0) cl.setMarginStart(Ui.dp(this, 8));
        row.addView(c, cl);
    }

    private View characters() {
        java.util.List<Show.Cast> cast = new java.util.ArrayList<>();
        for (Show.Cast c : show.info.cast) {
            if (c.characterImage != null && !c.characterImage.isEmpty() && !c.characterImage.contains("/default.")) cast.add(c);
        }
        if (cast.isEmpty()) return null;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView h = Ui.text(this, 18, 600, Ui.WHITE);
        h.setText(com.mancat.app.L.t("Characters"));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-2, -2);
        hl.setMargins(0, Ui.dp(this, 22), 0, Ui.dp(this, 12));
        box.addView(h, hl);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        hs.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        LinearLayout row = new LinearLayout(this);
        row.setMotionEventSplittingEnabled(false);
        hs.addView(row);
        int size = Ui.dp(this, 64);
        int w = Ui.dp(this, 80);
        for (Show.Cast c : cast) {
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable oval = new GradientDrawable();
            oval.setShape(GradientDrawable.OVAL);
            oval.setColor(0xFF262626);
            img.setBackground(oval);
            img.setClipToOutline(true);
            Images.load(img, c.characterImage, size);
            cell.addView(img, new LinearLayout.LayoutParams(size, size));
            cell.setOnClickListener(v -> {
                if (show != null && (people == null || !people.shown())) CharacterGallery.open(this, root, c, show, g -> people = g);
            });
            TextView n = Ui.text(this, 13, 400, 0xFFE6E6E6);
            n.setText(c.character);
            n.setGravity(Gravity.CENTER_HORIZONTAL);
            n.setMaxLines(2);
            n.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(w, -2);
            nl.topMargin = Ui.dp(this, 8);
            cell.addView(n, nl);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, -2);
            if (row.getChildCount() > 0) lp.setMarginStart(Ui.dp(this, 6));
            row.addView(cell, lp);
        }
        LinearLayout.LayoutParams hsl = new LinearLayout.LayoutParams(-1, -2);
        hsl.setMarginStart(-Ui.dp(this, 16));
        hsl.setMarginEnd(-Ui.dp(this, 16));
        box.addView(hs, hsl);
        return box;
    }

    private static int flag(String country) {
        return "JP".equals(country) ? R.drawable.flag_jp : "KR".equals(country) ? R.drawable.flag_kr
                : "CN".equals(country) ? R.drawable.flag_cn : "TW".equals(country) ? R.drawable.flag_tw : 0;
    }

    private LinearLayout buttons() {
        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        Ui.Button play = new Ui.Button(this, com.mancat.app.L.t("Read"), R.drawable.ic_book_open, true, false);
        playButton = play;
        seenVersion = Library.version();
        readVersion = com.mancat.app.History.version();
        row.addView(play, new LinearLayout.LayoutParams(0, -1, 1));
        follow = new Ui.Button(this, null, R.drawable.ic_heart, false, false);
        follow.beat();
        Ui.likeState(follow, show.id);
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(Ui.dp(this, 48), -1);
        fl.setMarginStart(Ui.dp(this, 12));
        row.addView(follow, fl);
        play.setOnClickListener(v -> readNext());
        Ui.like(follow, () -> show.id);
        updatePlay();
        reveal(row, "buttons");
        return row;
    }

    private void prepareRead() {
        if (show == null || !shown) return;
        Finder.Entry e = target();
        if (e == null) return;
        com.mancat.app.History.Item h = com.mancat.app.History.of(show.id);
        int page = h != null && h.resumable() && e.key.equals(h.playKey()) ? (h.done ? 0 : (int) h.pos) : App.prefs().page(show.id, e.key);
        android.content.Context app = getApplicationContext();
        int id = show.id;
        FRONT.execute(() -> ReaderActivity.prepare(app, id, e, page));
    }

    private Finder.Entry target() {
        if (result == null || result.entries.isEmpty()) return null;
        com.mancat.app.History.Item h = com.mancat.app.History.of(show.id);
        if (h != null && h.resumable()) {
            Finder.Entry e = result.find(h.playKey());
            if (e != null) return e;
        }
        boolean any = false;
        for (Finder.Entry e : result.entries) if (Library.read(show.id, e.key)) any = true;
        if (!any) return result.first();
        for (Finder.Entry e : result.entries) if (e.number >= 1 && !Library.read(show.id, e.key)) return e;
        return result.first();
    }

    private void updatePlay() {
        if (playButton == null) return;
        com.mancat.app.History.Item h = com.mancat.app.History.of(show.id);
        if (h != null && h.resumable()) {
            playButton.setText(com.mancat.app.L.t("Continue: ") + h.playLabel());
            return;
        }
        Finder.Entry e = target();
        playButton.setText(e == null || e == result.first() ? com.mancat.app.L.t("Start reading") : com.mancat.app.L.f("Continue: chapter %s", e.key));
    }

    private void readNext() {
        com.mancat.app.History.Item h = com.mancat.app.History.of(show.id);
        if (h != null && h.resumable()) {
            Finder.Result r = result;
            Finder.Entry he = r == null || h.playKey() == null ? null : r.find(h.playKey());
            if (he != null) ReaderActivity.open(this, show.id, he, h.done ? 0 : (int) h.pos);
            else ReaderActivity.open(this, show.id, h.playKey(), h.done ? 0 : (int) h.pos);
            return;
        }
        Finder.Entry e = target();
        if (e == null && result != null && result.done) {
            Toast.makeText(this, com.mancat.app.L.t(result.blocked > 0 ? "This series may be blocked in your country. Try again with a VPN." : "No chapters found for this series"), Toast.LENGTH_SHORT).show();
            return;
        }
        if (e != null) ReaderActivity.open(this, show.id, e, App.prefs().page(show.id, e.key));
        else ReaderActivity.open(this, show.id, (String) null, 0);
    }

    private static String languageNames(java.util.List<String> codes) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (String c : codes) {
            String n = java.util.Locale.forLanguageTag(c).getDisplayLanguage(com.mancat.app.L.locale());
            if (!n.isEmpty()) out.add(n);
        }
        return android.text.TextUtils.join(", ", out);
    }

    private void fillChapters() {
        if (chapterList == null) return;
        Finder.Result r = result;
        boolean done = r != null && r.done;
        int count = r == null ? 0 : r.entries.size();
        chapterSpin.setVisibility(done ? View.GONE : View.VISIBLE);
        chapterItems.clear();
        if (r != null) chapterItems.addAll(r.entries);
        prepareRead();
        if (newestFirst) java.util.Collections.reverse(chapterItems);
        chapterAdapter.notifyDataSetChanged();
        if (done || count > 0) retrying = false;
        boolean elsewhere = r != null && r.elsewhere != null;
        boolean waiting = count == 0 && !done && !retrying && !elsewhere;
        chapterSkeleton.setVisibility(waiting ? View.VISIBLE : View.GONE);
        noteSkeleton.setVisibility(waiting ? View.VISIBLE : View.GONE);
        chapterNote.setVisibility(waiting ? View.GONE : View.VISIBLE);
        if (waiting) chapterSpin.setVisibility(View.GONE);
        if (chapterSort != null) chapterSort.setVisibility(retrying ? View.GONE : View.VISIBLE);
        boolean retry = done && count == 0;
        if (chapterSort != null && retry != sortRetry) {
            sortRetry = retry;
            chapterSort.setImageResource(retry ? R.drawable.ic_rotate_cw : R.drawable.ic_arrow_up_down);
        }
        if (count == 0 && elsewhere && !retrying && (!done || r.blocked == 0)) {
            String langs = languageNames(r.elsewhere);
            chapterNote.setText(!done ? com.mancat.app.L.f("Not translated to your language or English yet. Searching other sites (%s/%s)", r.searched, r.total)
                    : langs.isEmpty() ? com.mancat.app.L.t("Not translated to your language or English yet.")
                    : com.mancat.app.L.f("Not translated to your language or English. MangaDex has it in: %s", langs));
            setBoxHeight(0);
            return;
        }
        if (count == 0) {
            chapterNote.setText(!done ? (retrying ? com.mancat.app.L.t("Searching again") : "") : r.blocked > 0 ? com.mancat.app.L.t("This series may be blocked in your country. Try again with a VPN.")
                    : com.mancat.app.L.t("No chapters found for this series"));
            setBoxHeight(0);
            return;
        }
        chapterNote.setText(com.mancat.app.L.f("%s chapters", count));
        setBoxHeight(Math.min(VISIBLE_ROWS, count) * rowHeight());
        if (!chapterPlaced) {
            chapterPlaced = true;
            Finder.Entry t = target();
            int at = t == null || t == result.first() ? 0 : Math.max(0, chapterItems.indexOf(t) - 1);
            chapterList.setSelectionFromTop(at, 0);
        }
    }

    private boolean retrying;

    private void retryChapters() {
        if (show == null) return;
        result = null;
        latest = null;
        lastSig = null;
        chapterPlaced = false;
        retrying = true;
        fillChapters();
        Finder.again(show, this);
    }

    private int rowHeight() {
        return Ui.dp(this, 64);
    }

    private void setBoxHeight(int h) {
        if (boxLp().height == h) return;
        boxLp().height = h;
        chapterList.requestLayout();
    }

    private android.view.ViewGroup.LayoutParams boxLp() {
        return chapterList.getLayoutParams();
    }

    private final class ChapterAdapter extends android.widget.BaseAdapter {
        @Override
        public int getCount() {
            return chapterItems.size();
        }

        @Override
        public Object getItem(int i) {
            return chapterItems.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int i, View old, android.view.ViewGroup parent) {
            View row = old != null ? old : chapterRow();
            bindChapter(row, chapterItems.get(i));
            return row;
        }
    }

    private static final class InnerList extends android.widget.ListView {
        private float lastY;

        InnerList(Context c) {
            super(c);
        }

        @Override
        public boolean dispatchTouchEvent(android.view.MotionEvent e) {
            boolean handled = super.dispatchTouchEvent(e);
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    lastY = e.getY();
                    getParent().requestDisallowInterceptTouchEvent(canScrollVertically(1) || canScrollVertically(-1));
                    break;
                case android.view.MotionEvent.ACTION_MOVE:
                    float dy = lastY - e.getY();
                    lastY = e.getY();
                    if (dy > 0 && !canScrollVertically(1) || dy < 0 && !canScrollVertically(-1)) getParent().requestDisallowInterceptTouchEvent(false);
                    break;
                default:
                    break;
            }
            return handled;
        }
    }

    private View chapterRow() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        TextView n = Ui.line(this, 15, 500, Ui.WHITE);
        text.addView(n);
        TextView sub = Ui.line(this, 12, 400, Ui.DIM);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.topMargin = Ui.dp(this, 4);
        text.addView(sub, sl);
        row.setTag(new TextView[]{n, sub});
        row.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1, rowHeight()));
        return row;
    }

    private void bindChapter(View row, Finder.Entry e) {
        TextView[] views = (TextView[]) row.getTag();
        TextView n = views[0];
        TextView sub = views[1];
        boolean read = Library.read(show.id, e.key);
        n.setTextColor(read ? Ui.DIM : Ui.WHITE);
        n.setText(e.title.isEmpty() ? com.mancat.app.L.f("Chapter %s", e.key) : com.mancat.app.L.f("Chapter %s", e.key) + ": " + e.title);
        StringBuilder b = new StringBuilder(e.turkish() ? "Türkçe" : e.raw() ? "Raw" : "English");
        String when = ago(e.date);
        if (!when.isEmpty()) b.append(", ").append(when.toLowerCase(com.mancat.app.L.locale()));
        com.mancat.app.History.Item h = com.mancat.app.History.of(show.id);
        if (h != null && !h.done && e.key.equals(h.key)) b.append(", ").append(h.remaining().toLowerCase(com.mancat.app.L.locale()));
        sub.setText(b.toString());
    }

    static String ago(long at) {
        if (at <= 0) return "";
        long days = (System.currentTimeMillis() - at) / 86400000L;
        if (days <= 0) return com.mancat.app.L.t("Today");
        if (days == 1) return com.mancat.app.L.t("Yesterday");
        if (days < 30) return com.mancat.app.L.f("%s days ago", days);
        if (days < 365) return com.mancat.app.L.f("%s months ago", days / 30);
        return com.mancat.app.L.f("%s years ago", days / 365);
    }

    private int statusBar() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : Ui.dp(this, 24);
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        return Panic.on(this, e) || super.dispatchTouchEvent(e);
    }
}
