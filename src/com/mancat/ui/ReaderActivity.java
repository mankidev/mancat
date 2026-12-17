package com.mancat.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.mancat.R;
import com.mancat.api.Show;
import com.mancat.app.App;
import com.mancat.app.Library;
import com.mancat.engine.net.Http;
import com.mancat.engine.source.MangaSource;
import com.mancat.reader.PageView;
import com.mancat.reader.Tiles;
import com.mancat.source.Finder;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ReaderActivity extends Activity implements Finder.Listener {

    private static final ExecutorService DECODE = Executors.newFixedThreadPool(2, low("page-decode"));
    private static final ExecutorService LOAD = Executors.newCachedThreadPool();
    private static final ExecutorService FETCH = Executors.newCachedThreadPool();
    private static final ExecutorService AHEAD = Executors.newFixedThreadPool(4, low("page-ahead"));
    private static final java.util.concurrent.ThreadPoolExecutor LIGHT = new java.util.concurrent.ThreadPoolExecutor(2, 2, 0L,
            java.util.concurrent.TimeUnit.MILLISECONDS, new java.util.concurrent.PriorityBlockingQueue<Runnable>(), low("page-light"));
    private static final java.util.concurrent.ThreadPoolExecutor TUNNEL = new java.util.concurrent.ThreadPoolExecutor(5, 5, 0L,
            java.util.concurrent.TimeUnit.MILLISECONDS, new java.util.concurrent.PriorityBlockingQueue<Runnable>(), low("page-tunnel"));

    private static java.util.concurrent.ThreadPoolExecutor ranked() {
        return com.mancat.app.Data.light() ? LIGHT : TUNNEL;
    }

    private static final java.util.concurrent.atomic.AtomicLong LIGHT_SEQ = new java.util.concurrent.atomic.AtomicLong();

    private static final class Ranked implements Runnable, Comparable<Ranked> {
        final int rank;
        final long seq = LIGHT_SEQ.incrementAndGet();
        final Runnable r;

        Ranked(int rank, Runnable r) {
            this.rank = rank;
            this.r = r;
        }

        @Override
        public void run() {
            r.run();
        }

        @Override
        public int compareTo(Ranked o) {
            if (rank != o.rank) return Integer.compare(rank, o.rank);
            return Long.compare(seq, o.seq);
        }
    }
    private static final ExecutorService RESOLVE = Executors.newFixedThreadPool(3, low("page-resolve"));
    private final java.util.Set<String> resolving = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final ExecutorService PAGE = Executors.newFixedThreadPool(4);
    private static final ExecutorService PREP = Executors.newSingleThreadExecutor(low("next-translate"));
    private static final ExecutorService TRANSLATE = Executors.newFixedThreadPool(6, low("page-translate"));
    private static final ExecutorService GSCAN = Executors.newSingleThreadExecutor(low("gemini-scan"));
    private int translating;
    private View trPanel;
    private boolean translateOn;
    private String trKey;
    private ImageView translateBtn;
    private ImageView devBtn;
    private FrameLayout translateCell;
    private Spinner translateSpin;
    private static final int AHEAD_PAGES = 10;
    private static final int DECODE_PAGES = 4;
    private final java.util.Set<String> queued = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private int aheadFrom = -1;

    private static java.util.concurrent.ThreadFactory low(String name) {
        return r -> {
            Thread t = new Thread(() -> {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                r.run();
            }, name);
            t.setDaemon(true);
            return t;
        };
    }
    private static final Map<String, Float> ASPECT = new java.util.concurrent.ConcurrentHashMap<>();

    private static float aspect(String url) {
        Float a = ASPECT.get(url);
        return a == null ? 0f : a;
    }

    private static void measure(String url, byte[] bytes) {
        if (ASPECT.containsKey(url)) return;
        float a = Tiles.aspectOf(bytes);
        if (a > 0) ASPECT.put(url, a);
    }

    private static final Map<String, java.util.concurrent.FutureTask<byte[]>> FLIGHT = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<String> decoding = java.util.concurrent.ConcurrentHashMap.newKeySet();
    public static void trimMemory() {
        MEMORY.evictAll();
    }

    private static final LruCache<String, Tiles> MEMORY = new LruCache<String, Tiles>((int) Math.min(Runtime.getRuntime().maxMemory() / 4, 220L * 1024 * 1024)) {
        @Override
        protected int sizeOf(String key, Tiles value) {
            return value.byteCount();
        }
    };

    private final Handler main = new Handler(Looper.getMainLooper());
    private static final long IDLE_SCREEN_MS = 5 * 60 * 1000L;
    private final Runnable sleepy = () -> getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    private final Object pause = new Object();
    private volatile boolean stopped;

    private void awake() {
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        main.removeCallbacks(sleepy);
        main.postDelayed(sleepy, IDLE_SCREEN_MS);
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        awake();
    }

    @Override
    protected void onStop() {
        super.onStop();
        stopped = true;
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (entry == null || pages.isEmpty()) return;
        out.putString("at_key", entry.key);
        if (paged) {
            out.putInt("at_page", flip.index);
            return;
        }
        int first = list.getFirstVisiblePosition();
        View c = list.getChildAt(0);
        float frac = 0f;
        if (c instanceof PageView && ((PageView) c).hasImage() && c.getHeight() > 0) frac = Math.max(0f, Math.min(0.99f, -c.getTop() / (float) c.getHeight()));
        out.putInt("at_page", Math.min(first, pages.size() - 1));
        out.putFloat("at_frac", frac);
    }

    private void settle() {
        if (restorePage < 0 || paged || list == null) return;
        if (android.os.SystemClock.uptimeMillis() > restoreUntil) {
            restorePage = -1;
            return;
        }
        int k = restorePage - list.getFirstVisiblePosition();
        if (k < 0 || k >= list.getChildCount()) return;
        View c = list.getChildAt(k);
        if (!(c instanceof PageView) || !((PageView) c).hasImage() || c.getHeight() <= 0) return;
        int at = restorePage;
        int top = -(int) (restoreFrac * c.getHeight());
        restorePage = -1;
        list.setSelectionFromTop(at, top);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (devBtn != null) devBtn.setVisibility(App.prefs().dev() ? View.VISIBLE : View.GONE);
        if (!stopped) return;
        stopped = false;
        synchronized (pause) {
            pause.notifyAll();
        }
        awake();
        pumpSpots();
        if (list != null) list.post(() -> {
            if (list.getAdapter() instanceof BaseAdapter) ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
            list.invalidateViews();
        });
        if (flip != null) flip.post(() -> flip.invalidate());
    }

    private boolean held() {
        synchronized (pause) {
            while (stopped && !isFinishing() && !isDestroyed()) {
                try {
                    pause.wait(60000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return !isFinishing();
    }
    private final Http http = new Http();
    private Show show;

    private com.mancat.reader.NameGuard guard() {
        List<String[]> cast = new ArrayList<>();
        Show s = show;
        if (s != null && s.info != null) for (Show.Cast c : s.info.cast) cast.add(new String[]{c.character, c.characterNative});
        return com.mancat.reader.NameGuard.of(cast);
    }
    private String key;
    private int startPage;
    private boolean exact;
    private String startKey;
    private int restorePage = -1;
    private float restoreFrac;
    private long restoreUntil;
    private Finder.Result result;
    private Finder.Entry entry;
    private Finder.Option option;
    private List<String> pages = Collections.emptyList();
    private ListView list;
    private PagesAdapter adapter;
    private View topBar;
    private View bottomBar;
    private TextView titleView;

    private static boolean fromSeries(android.content.Context c) {
        if (c instanceof SeriesActivity) return true;
        return c instanceof ReaderActivity && ((ReaderActivity) c).getIntent().getBooleanExtra("fromSeries", false);
    }

    private void toSeries() {
        if (show == null) return;
        if (!getIntent().getBooleanExtra("fromSeries", false)) SeriesActivity.open(this, show.id);
        finish();
    }
    private TextView chapterView;
    private TextView status;
    private Spinner spinner;
    private boolean barsShown = true;
    private boolean graceSet;
    private static final long TR_GRACE_MS = 1500;
    private volatile int loadToken;
    private int width;

    public static void open(Context c, int show, String key, int page) {
        c.startActivity(new Intent(c, ReaderActivity.class).putExtra("show", show).putExtra("key", key).putExtra("page", page).putExtra("fromSeries", fromSeries(c)));
    }

    private static volatile Object[] handoff;
    private static volatile Object[] warmList;

    private static List<String> listPages(MangaSource engine, Finder.Option o) throws Exception {
        com.mancat.engine.net.Http.QUICK.set(10000);
        try {
            return Finder.dropAds(engine.pages(o.manga, o.chapter));
        } finally {
            com.mancat.engine.net.Http.QUICK.remove();
        }
    }

    public static void open(Context c, int show, Finder.Entry e, int page) {
        prepare(c, show, e, page);
        handoff = new Object[]{show, e, null, null};
        open(c, show, e.key, page);
    }

    private static final long WARM_MS = 10 * 60 * 1000;

    private static final java.util.concurrent.atomic.AtomicBoolean POOLS = new java.util.concurrent.atomic.AtomicBoolean();

    private static void warmPools() {
        if (!POOLS.compareAndSet(false, true)) return;
        FETCH.execute(() -> {
            for (ExecutorService x : new ExecutorService[]{DECODE, AHEAD, RESOLVE, PAGE}) {
                if (x instanceof java.util.concurrent.ThreadPoolExecutor) ((java.util.concurrent.ThreadPoolExecutor) x).prestartAllCoreThreads();
            }
        });
    }

    static void prepare(Context c, int show, Finder.Entry e, int page) {
        warmPools();
        Finder.Option o = e.best();
        if (o == null) return;
        Object[] w = warmList;
        if (w != null && (int) w[0] == show && e.key.equals(w[1]) && (int) w[4] == page && System.currentTimeMillis() - (long) w[5] < WARM_MS) {
            Finder.Option was = (Finder.Option) w[2];
            java.util.concurrent.Future<?> pf = (java.util.concurrent.Future<?>) w[3];
            boolean bad = false;
            if (pf.isDone()) try {
                pf.get();
            } catch (Exception x) {
                bad = true;
            }
            if (!bad && was.source.equals(o.source) && was.chapter.url.equals(o.chapter.url)) return;
        }
        android.content.Context app = c.getApplicationContext();
        java.util.concurrent.FutureTask<List<String>> f = new java.util.concurrent.FutureTask<>(() -> {
            MangaSource engine = o.engine();
            if (engine == null) throw new java.io.IOException("no engine for " + o.source);
            List<String> wp = listPages(engine, o);
            if (!com.mancat.app.Data.light() && !wp.isEmpty()) {
                int from = Math.max(0, Math.min(page, wp.size() - 1));
                List<String> lead = new ArrayList<>(wp.subList(from, Math.min(from + 2, wp.size())));
                FETCH.execute(() -> {
                    for (String pu : lead) try {
                        shared(app, pu, engine.imageHeaders(pu));
                    } catch (Exception ignored) {
                    }
                });
            }
            return wp;
        });
        warmList = new Object[]{show, e.key, o, f, page, System.currentTimeMillis()};
        FETCH.execute(f);
    }

    static void open(Context c, int show, Finder.Entry e, Finder.Option option, List<String> urls, int page) {
        handoff = new Object[]{show, e, option, new ArrayList<>(urls)};
        c.startActivity(new Intent(c, ReaderActivity.class).putExtra("show", show).putExtra("key", e.key).putExtra("page", page).putExtra("exact", true).putExtra("fromSeries", fromSeries(c)));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        awake();
        width = getResources().getDisplayMetrics().widthPixels;
        key = getIntent().getStringExtra("key");
        java.io.File translations = new java.io.File(getFilesDir(), "translations");
        TRANSLATE.execute(() -> com.mancat.reader.BubbleTranslator.store = translations);
        TRANSLATE.execute(() -> {
            if (!isDestroyed()) com.mancat.reader.Gemini.listener = gemini;
        });
        com.mancat.reader.Fonts.start(getApplicationContext());
        PageView.shown = this::pageShown;
        startPage = getIntent().getIntExtra("page", 0);
        exact = getIntent().getBooleanExtra("exact", false);
        startKey = key;
        if (state != null && state.getString("at_key") != null) {
            key = state.getString("at_key");
            startKey = key;
            startPage = state.getInt("at_page", 0);
            exact = true;
            restoreFrac = state.getFloat("at_frac", 0f);
            if (restoreFrac > 0f) {
                restorePage = startPage;
                restoreUntil = android.os.SystemClock.uptimeMillis() + 20000;
            }
        }
        setContentView(build());
        int id = getIntent().getIntExtra("show", 0);
        if (state == null) com.mancat.app.Signals.chapter(id);
        show = SeriesActivity.known(id);
        Object[] given = handoff;
        handoff = null;
        Finder.Entry direct = null;
        if (given != null && (int) given[0] == id && (exact || given[3] == null) && state == null) {
            direct = (Finder.Entry) given[1];
            if (given[3] != null) {
                nextOption = (Finder.Option) given[2];
                @SuppressWarnings("unchecked") List<String> urls = (List<String>) given[3];
                nextPages = urls;
                nextKey = direct.key;
            }
        }
        if (show != null) {
            if (direct != null) start(direct, startPage);
            Finder.find(show, this);
            warmPicks(show);
        }
        else SeriesActivity.FRONT.execute(() -> {
            try {
                Show s = SeriesActivity.fetch(id, true);
                main.post(() -> {
                    if (isFinishing()) return;
                    show = s;
                    titleView.setText(s.title);
                    Finder.find(s, this);
                    warmPicks(s);
                });
            } catch (Exception e) {
                main.post(() -> fail(com.mancat.app.L.t("Can't connect")));
            }
        });
        if (show != null) titleView.setText(show.title);
        chapterView.setText(key == null ? "" : com.mancat.app.L.f("Chapter %s", key));
    }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        list.setCacheColorHint(0);
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        adapter = new PagesAdapter();
        list.setAdapter(adapter);
        list.getViewTreeObserver().addOnGlobalLayoutListener(this::settle);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView v, int s) {
                if (s == SCROLL_STATE_TOUCH_SCROLL) restorePage = -1;
            }

            @Override
            public void onScroll(AbsListView v, int first, int visible, int total) {
                progress(first, visible);
            }
        });
        gestures = new GestureTap();
        zoom = new ZoomFrame(this);
        zoom.onPinch = () -> {
            gestures.tracking = false;
            gestures.stopHold();
        };
        root.addView(zoom, new FrameLayout.LayoutParams(-1, -1));
        zoom.stage.addView(list, new FrameLayout.LayoutParams(-1, -1));
        flip = new Flip(this);
        flip.setVisibility(View.GONE);
        zoom.stage.addView(flip, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        spinner = new Spinner(this, 3);
        center.addView(spinner, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        status = Ui.text(this, 14, 400, Ui.DIM);
        status.setGravity(Gravity.CENTER);
        status.setPadding(Ui.dp(this, 32), Ui.dp(this, 12), Ui.dp(this, 32), 0);
        center.addView(status, new LinearLayout.LayoutParams(-2, -2));
        root.addView(center, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        int top = statusBar();
        LinearLayout tb = new LinearLayout(this);
        tb.setGravity(Gravity.CENTER_VERTICAL);
        tb.setPadding(Ui.dp(this, 4), top, Ui.dp(this, 16), 0);
        tb.setBackground(Ui.fade(GradientDrawable.Orientation.TOP_BOTTOM, 0, 0.85f, 0f));
        ImageView back = Ui.icon(this, R.drawable.ic_arrow_left, 24, Ui.WHITE);
        back.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        back.setOnClickListener(v -> finish());
        tb.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        titleView = Ui.line(this, 15, 600, Ui.WHITE);
        chapterView = Ui.line(this, 12, 400, 0xFFB4B4B4);
        names.addView(titleView);
        names.addView(chapterView);
        names.setClickable(true);
        names.setOnClickListener(v -> toSeries());
        tb.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        translateBtn = Ui.icon(this, R.drawable.ic_languages, 22, Ui.WHITE);
        translateBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        translateBtn.setOnClickListener(v -> translateMenu());
        translateCell = new FrameLayout(this);
        translateCell.setVisibility(View.GONE);
        translateCell.addView(translateBtn, new FrameLayout.LayoutParams(-1, -1));
        translateSpin = new Spinner(this, 2);
        translateSpin.setVisibility(View.GONE);
        translateSpin.setClickable(true);
        translateSpin.setOnClickListener(v -> translateMenu());
        translateCell.addView(translateSpin, new FrameLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 28), Gravity.CENTER));
        devBtn = Ui.icon(this, R.drawable.ic_wrench, 20, Ui.WHITE);
        devBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        devBtn.setOnClickListener(v -> devMenu());
        devBtn.setVisibility(App.prefs().dev() ? View.VISIBLE : View.GONE);
        tb.addView(devBtn, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        tb.addView(translateCell, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        topBar = tb;
        root.addView(tb, new FrameLayout.LayoutParams(-1, top + Ui.dp(this, 72), Gravity.TOP));

        LinearLayout bb = new LinearLayout(this);
        bb.setBackgroundColor(0xF50A0A0A);
        bb.setGravity(Gravity.CENTER_VERTICAL);
        bb.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        bb.addView(navCell(R.drawable.ic_chevron_left, v -> jump(-1)), new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout mid = new LinearLayout(this);
        mid.setGravity(Gravity.CENTER);
        mid.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 16), 0);
        mid.setBackground(Ui.round(this, 0x1CFFFFFF, 8));
        mid.addView(Ui.icon(this, R.drawable.ic_list, 20, Ui.WHITE), new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20)));
        midLabel = Ui.line(this, 14, 500, Ui.WHITE);
        midLabel.setText(com.mancat.app.L.t("Chapters"));
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-2, -2);
        ml.setMarginStart(Ui.dp(this, 8));
        mid.addView(midLabel, ml);
        mid.setOnClickListener(v -> openSheet());
        FrameLayout midCell = new FrameLayout(this);
        midCell.addView(mid, new FrameLayout.LayoutParams(-2, Ui.dp(this, 36), Gravity.CENTER));
        bb.addView(midCell, new LinearLayout.LayoutParams(0, -1, 2));
        bb.addView(navCell(R.drawable.ic_chevron_right, v -> jump(1)), new LinearLayout.LayoutParams(0, -1, 1));
        bottomBar = bb;
        root.addView(bb, new FrameLayout.LayoutParams(-1, Ui.dp(this, 64), Gravity.BOTTOM));
        this.root = root;
        return root;
    }

    private View navCell(int icon, View.OnClickListener click) {
        FrameLayout cell = new FrameLayout(this);
        ImageView ic = Ui.icon(this, icon, 24, Ui.WHITE);
        ic.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        cell.addView(ic, new FrameLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 36), Gravity.CENTER));
        cell.setOnClickListener(click);
        return cell;
    }

    private String target() {
        return com.mancat.app.L.code();
    }

    private android.content.SharedPreferences readerPrefs() {
        return getSharedPreferences("reader", MODE_PRIVATE);
    }

    private void updateTranslate() {
        boolean need = option != null && !target().equals(option.lang);
        translateCell.setVisibility(need ? View.VISIBLE : View.GONE);
        translateOn = need && translateOn;
        trMode = readerPrefs().getInt("trmode", 0);
        boolean restore = need && !translateOn && trKey != null && readerPrefs().getBoolean("on|" + trKey, false);
        if (translateOn && trKey != null) readerPrefs().edit().putBoolean("on|" + trKey, true).apply();
        applySpots();
        if (translateOn) TRANSLATE.execute(() -> com.mancat.reader.BubbleTranslator.warm(option == null ? null : option.lang));
        styleTranslate();
        if (restore) main.post(() -> {
            if (!isFinishing() && !translateOn) setTranslate(true, trMode, false);
        });
    }

    private void styleTranslate() {
        translateBtn.setBackground(translateOn ? Ui.round(this, 0x33FFFFFF, 22) : null);
        translateBtn.setAlpha(1f);
    }

    private int trMode;
    private android.widget.PopupWindow trMenu;

    private boolean fullMode() {
        return translateOn && trMode == 1;
    }

    private void devMenu() {
        if (trMenu != null) {
            trMenu.dismiss();
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.round(this, 0xF21C1C1C, 14));
        int p = Ui.dp(this, 6);
        box.setPadding(p, p, p, p);
        box.addView(menuRow(R.drawable.ic_scan_text, com.mancat.app.L.t("Copy log"), false, this::copyTrace));
        box.addView(menuRow(R.drawable.ic_languages, com.mancat.app.L.t("Show raw"), false, this::showRaw));
        box.addView(menuRow(R.drawable.ic_rotate_ccw, com.mancat.app.L.t("Clear chapter cache"), false, this::clearChapter));
        android.widget.PopupWindow w = new android.widget.PopupWindow(box, Ui.dp(this, 220), ViewGroup.LayoutParams.WRAP_CONTENT, true);
        w.setOutsideTouchable(true);
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        w.setElevation(Ui.dp(this, 8));
        w.setOnDismissListener(() -> trMenu = null);
        trMenu = w;
        w.showAsDropDown(devBtn, -Ui.dp(this, 176), Ui.dp(this, 4));
    }

    private void clearChapter() {
        com.mancat.reader.BubbleTranslator.forgetAll(new ArrayList<>(pages));
        com.mancat.reader.Gemini.reset();
        SPOTS.clear();
        preOCR.clear();
        held.clear();
        upgradedOnce.clear();
        android.widget.Toast.makeText(this, com.mancat.app.L.t("Chapter cache cleared"), android.widget.Toast.LENGTH_SHORT).show();
        if (translateOn) setTranslate(true, trMode, false);
    }

    private void showRaw() {
        Finder.Entry raw = show == null ? null : Finder.rawEntry(show.id, entry);
        if (raw == null) {
            android.widget.Toast.makeText(this, com.mancat.app.L.t("No raw version of this chapter"), android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        start(raw, readingAt());
    }

    private void translateMenu() {
        if (trMenu != null) {
            trMenu.dismiss();
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.round(this, 0xF21C1C1C, 14));
        int p = Ui.dp(this, 6);
        box.setPadding(p, p, p, p);
        box.addView(menuRow(R.drawable.ic_pointer, com.mancat.app.L.t("Tap mode"), translateOn && trMode == 0, () -> setTranslate(true, 0)));
        box.addView(menuRow(R.drawable.ic_scan_text, com.mancat.app.L.t("Full page mode"), translateOn && trMode == 1, () -> setTranslate(true, 1)));
        if (translateOn) box.addView(menuRow(R.drawable.ic_x, com.mancat.app.L.t("Turn off translation"), false, () -> setTranslate(false, trMode)));
        android.widget.PopupWindow w = new android.widget.PopupWindow(box, Ui.dp(this, 220), ViewGroup.LayoutParams.WRAP_CONTENT, true);
        w.setOutsideTouchable(true);
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        w.setElevation(Ui.dp(this, 8));
        w.setOnDismissListener(() -> trMenu = null);
        trMenu = w;
        w.showAsDropDown(translateCell, -Ui.dp(this, 176), Ui.dp(this, 4));
    }

    private View menuRow(int icon, String label, boolean on, Runnable act) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int p = Ui.dp(this, 12);
        row.setPadding(p, 0, p, 0);
        row.setBackground(on ? Ui.round(this, 0x26FFFFFF, 10) : null);
        ImageView i = Ui.icon(this, icon, 20, Ui.WHITE);
        row.addView(i, new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20)));
        TextView t = Ui.text(this, 15, on ? 600 : 400, Ui.WHITE);
        t.setText(label);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1);
        tl.setMarginStart(Ui.dp(this, 12));
        row.addView(t, tl);
        row.setOnClickListener(v -> {
            if (trMenu != null) trMenu.dismiss();
            act.run();
        });
        row.setLayoutParams(new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));
        return row;
    }

    private void setTranslate(boolean on, int mode) {
        setTranslate(on, mode, true);
    }

    private void setTranslate(boolean on, int mode, boolean hint) {
        translateOn = on;
        trMode = mode;
        android.content.SharedPreferences.Editor ed = readerPrefs().edit().putInt("trmode", mode);
        if (trKey != null) {
            if (on) ed.putBoolean("on|" + trKey, true);
            else ed.remove("on|" + trKey);
        }
        ed.apply();
        styleTranslate();
        closeTranslation();
        if (on) {
            TRANSLATE.execute(() -> com.mancat.reader.BubbleTranslator.warm(option == null ? null : option.lang));
            if (mode == 0 && hint) android.widget.Toast.makeText(this, com.mancat.app.L.t("Tap the bubble you want to translate"), android.widget.Toast.LENGTH_SHORT).show();
        }
        applySpots();
        if (fullMode()) {
            decodeAhead(decodeFrom);
            main.post(this::applySpots);
            main.postDelayed(this::applySpots, 350);
            scanChapter(readingAt());
        }
    }

    private int gscanToken;
    private final java.util.Set<String> upgradedOnce = new java.util.HashSet<>();
    private final com.mancat.reader.Gemini.Listener gemini = u -> main.post(() -> upgraded(u));

    private void scanChapter(int from) {
        if (!fullMode() || option == null || entry == null || pages.isEmpty() || !com.mancat.reader.Gemini.enabled()) return;
        String lang = target();
        String src = option.lang;
        if (lang.equals(src)) return;
        List<String> names = new ArrayList<>();
        if (show != null) names.addAll(show.names);
        String country = show == null ? null : show.country;
        List<String> urls = new ArrayList<>(pages);
        int start = Math.max(0, Math.min(from, urls.size() - 1));
        com.mancat.reader.Gemini.chapter(entry.key + "|" + src + "|" + urls.get(0), urls, start, lang, src, names);
        int token = ++gscanToken;
        if (com.mancat.app.Data.saving()) return;
        int chapter = loadToken;
        MangaSource engine = option.engine();
        int w = width;
        List<String> order = new ArrayList<>();
        for (int i = start + 2; i < urls.size(); i++) order.add(urls.get(i));
        for (int i = 0; i < Math.min(start + 2, urls.size()); i++) order.add(urls.get(i));
        GSCAN.execute(() -> {
            for (String url : order) {
                if (token != gscanToken || chapter != loadToken || isFinishing() || !fullMode()) return;
                if (com.mancat.reader.Gemini.known(url)) continue;
                Tiles t = null;
                try {
                    Map<String, String> headers = engine == null ? Collections.<String, String>emptyMap() : engine.imageHeaders(url);
                    t = Tiles.decode(bytes(url, headers), w);
                    com.mancat.reader.BubbleTranslator.preread(url, t, src, names, country);
                } catch (Throwable ignored) {
                } finally {
                    if (t != null) for (android.graphics.Bitmap b : t.parts) b.recycle();
                }
            }
        });
    }

    private void upgraded(String url) {
        if (isFinishing() || !translateOn || !pages.contains(url)) return;
        List<com.mancat.reader.BubbleTranslator.Spot> old = SPOTS.get(url);
        if (old != null && !old.isEmpty() && "gemini".equals(old.get(0).engine)) return;
        com.mancat.reader.BubbleTranslator.forget(url);
        if (old == null || !upgradedOnce.add(url)) return;
        SPOTS.remove(url);
        com.mancat.reader.Trace.at(url, "reader: Gemini translation arrived, retypesetting page");
        Tiles[] use = {null};
        eachPage(v -> {
            if (url.equals(v.url()) && v.tiles() != null) use[0] = v.tiles();
        });
        if (use[0] == null) use[0] = MEMORY.get(url);
        if (use[0] == null) return;
        held.put(url, old);
        enqueueSpots(url, use[0], true);
    }

    private final Map<String, List<com.mancat.reader.BubbleTranslator.Spot>> SPOTS = Collections.synchronizedMap(new java.util.LinkedHashMap<String, List<com.mancat.reader.BubbleTranslator.Spot>>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<com.mancat.reader.BubbleTranslator.Spot>> e) {
            return size() > 240;
        }
    });
    private final Map<String, List<com.mancat.reader.BubbleTranslator.Spot>> preOCR = Collections.synchronizedMap(new java.util.LinkedHashMap<String, List<com.mancat.reader.BubbleTranslator.Spot>>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<com.mancat.reader.BubbleTranslator.Spot>> e) {
            return size() > 12;
        }
    });
    private final java.util.Set<String> preWanted = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.concurrent.ExecutorService SCAN = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pre-ocr");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private final java.util.ArrayDeque<Object[]> spotQueue = new java.util.ArrayDeque<>();
    private final java.util.Set<String> spotWanted = new java.util.HashSet<>();
    private final Map<String, Integer> spotTries = new java.util.HashMap<>();
    private final Map<String, List<com.mancat.reader.BubbleTranslator.Spot>> held = new java.util.HashMap<>();
    private int spotWorkers;
    private boolean spotWarned;

    private void eachPage(java.util.function.Consumer<PageView> f) {
        for (ViewGroup host : new ViewGroup[]{list, flip}) {
            if (host == null) continue;
            for (int k = 0; k < host.getChildCount(); k++) {
                View c = host.getChildAt(k);
                if (c instanceof PageView) f.accept((PageView) c);
            }
        }
    }

    private void applySpots() {
        eachPage(v -> {
            if (!translateOn) v.setSpots(null);
            else pageShown(v);
        });
    }

    private void pageShown(PageView v) {
        if (v.url() == null || v.tiles() == null) return;
        if (fullMode()) {
            List<com.mancat.reader.BubbleTranslator.Spot> hit = SPOTS.get(v.url());
            if (hit != null) v.setSpots(hit);
            else enqueueSpots(v.url(), v.tiles(), true);
        } else if (translateOn && trMode == 0) {
            prescan(v.url(), v.tiles());
            enqueueSpots(v.url(), v.tiles(), true);
        }
    }

    private void prescan(String url, Tiles t) {
        if (url == null || t == null || preOCR.containsKey(url) || !preWanted.add(url)) return;
        String from = option == null ? null : option.lang;
        SCAN.execute(() -> {
            List<com.mancat.reader.BubbleTranslator.Spot> got = null;
            try {
                got = com.mancat.reader.BubbleTranslator.readPage(t, from);
            } catch (Throwable ignored) {
            }
            List<com.mancat.reader.BubbleTranslator.Spot> res = got;
            main.post(() -> {
                preWanted.remove(url);
                if (res != null) preOCR.put(url, res);
            });
        });
    }

    private void enqueueSpots(String url, Tiles t, boolean urgent) {
        if (url == null || t == null || !translateOn || SPOTS.containsKey(url)) return;
        Object[] job = {url, t};
        if (spotWanted.contains(url)) {
            if (!urgent) return;
            java.util.Iterator<Object[]> it = spotQueue.iterator();
            boolean queued = false;
            while (it.hasNext()) if (url.equals(it.next()[0])) {
                it.remove();
                queued = true;
            }
            if (!queued) return;
        }
        boolean again = spotWanted.contains(url);
        spotWanted.add(url);
        if (urgent) spotQueue.addFirst(job);
        else spotQueue.addLast(job);
        if (!again) com.mancat.reader.Trace.at(url, "reader: full page translation queued (" + (urgent ? "on screen, moved up" : "arkaya") + "), queue " + spotQueue.size());
        pumpSpots();
    }

    private int readingAt() {
        if (paged && flip != null) return flip.index;
        ViewGroup host = list;
        int best = Integer.MAX_VALUE;
        if (host != null) for (int k = 0; k < host.getChildCount(); k++) {
            View c = host.getChildAt(k);
            if (!(c instanceof PageView) || ((PageView) c).url() == null) continue;
            if (c.getBottom() <= 0 || c.getTop() >= host.getHeight()) continue;
            int idx = pages.indexOf(((PageView) c).url());
            if (idx >= 0) best = Math.min(best, idx);
        }
        return best == Integer.MAX_VALUE ? Math.max(0, decodeFrom) : best;
    }

    private void pumpSpots() {
        if (stopped) return;
        int anchor = readingAt();
        while (spotWorkers < 6 && !spotQueue.isEmpty()) {
            Object[] job = null;
            int bestKey = Integer.MAX_VALUE;
            for (Object[] q : spotQueue) {
                int idx = pages.indexOf((String) q[0]);
                int key = idx < 0 ? Integer.MAX_VALUE - 1 : idx >= anchor ? idx - anchor : 1000 + anchor - idx;
                if (key < bestKey) {
                    bestKey = key;
                    job = q;
                }
            }
            if (job == null) break;
            if (bestKey > 1 && spotWorkers >= 2) break;
            if (bestKey == 1 && spotWorkers >= 4) break;
            spotQueue.remove(job);
            String url = (String) job[0];
            Tiles t = (Tiles) job[1];
            if (!translateOn || !pages.contains(url)) {
                spotWanted.remove(url);
                continue;
            }
            spotWorkers++;
            translating++;
            noteTranslating();
            String lang = target();
            String from = option == null ? null : option.lang;
            List<String> names = new ArrayList<>();
            if (show != null) names.addAll(show.names);
            String country = show == null ? null : show.country;
            List<String> before = new ArrayList<>();
            int at = pages.indexOf(url);
            List<com.mancat.reader.BubbleTranslator.Spot> prev = at > 0 ? SPOTS.get(pages.get(at - 1)) : null;
            if (prev != null) for (com.mancat.reader.BubbleTranslator.Spot sp : prev) before.add(sp.source + " => " + sp.text);
            while (before.size() > 10) before.remove(0);
            boolean ahead = bestKey > 1;
            com.mancat.reader.NameGuard guard = guard();
            TRANSLATE.execute(() -> {
                List<com.mancat.reader.BubbleTranslator.Spot> got = null;
                int code = 0;
                if (ahead) com.mancat.reader.BubbleTranslator.BACKGROUND.set(true);
                try {
                    got = com.mancat.reader.BubbleTranslator.page(url, t, lang, from, names, country, before, guard);
                } catch (com.mancat.reader.BubbleTranslator.Failure f) {
                    code = f.code;
                } catch (Throwable ignored) {
                } finally {
                    com.mancat.reader.BubbleTranslator.BACKGROUND.remove();
                }
                List<com.mancat.reader.BubbleTranslator.Spot> done = got;
                int fail = code;
                main.post(() -> {
                    spotWorkers--;
                    translating--;
                    noteTranslating();
                    spotWanted.remove(url);
                    if (isFinishing()) return;
                    List<com.mancat.reader.BubbleTranslator.Spot> old = held.remove(url);
                    if (done != null) {
                        com.mancat.reader.Trace.at(url, "okuyucu: " + done.size() + " bubbles applied to page");
                        SPOTS.put(url, done);
                        if (fullMode()) eachPage(v -> {
                            if (url.equals(v.url())) v.setSpots(done);
                        });
                        if (!done.isEmpty() && "google".equals(done.get(0).engine) && com.mancat.reader.Gemini.has(url)) main.post(() -> upgraded(url));
                    } else if (old != null) {
                        com.mancat.reader.Trace.at(url, "reader: retranslation failed (code " + fail + "), kept previous result");
                        SPOTS.put(url, old);
                    } else if (translateOn && fail != com.mancat.reader.BubbleTranslator.NOT_READY && spotTries.merge(url, 1, Integer::sum) <= 2) {
                        com.mancat.reader.Trace.at(url, "reader: translation failed (code " + fail + "), " + (4 * spotTries.get(url)) + " s until retry (attempt " + spotTries.get(url) + "/2)");
                        main.postDelayed(() -> {
                            if (!isFinishing()) enqueueSpots(url, t, false);
                        }, 4000L * spotTries.get(url));
                    } else if (!spotWarned && fullMode()) {
                        com.mancat.reader.Trace.at(url, "reader: translation given up (code " + fail + "), user warned");
                        spotWarned = true;
                        android.widget.Toast.makeText(this, fail == com.mancat.reader.BubbleTranslator.NOT_READY ? com.mancat.app.L.t("Text recognition is getting ready, try again in a moment") : com.mancat.app.L.t("Can't translate right now"), android.widget.Toast.LENGTH_SHORT).show();
                    }
                    pumpSpots();
                });
            });
        }
    }

    private void noteTranslating() {
        boolean busy = translating > 0;
        translateSpin.setVisibility(busy ? View.VISIBLE : View.GONE);
        translateBtn.setVisibility(busy ? View.INVISIBLE : View.VISIBLE);
    }

    private PageView pageAt(float rawX, float rawY, float[] local) {
        ViewGroup host = paged ? flip : list;
        if (host == null) return null;
        int[] at = new int[2];
        for (int k = 0; k < host.getChildCount(); k++) {
            View c = host.getChildAt(k);
            if (!(c instanceof PageView) || c.getVisibility() != View.VISIBLE) continue;
            c.getLocationOnScreen(at);
            float x = rawX - at[0];
            float y = rawY - at[1];
            if (x < 0 || y < 0 || x >= c.getWidth() || y >= c.getHeight()) continue;
            local[0] = x;
            local[1] = y;
            return (PageView) c;
        }
        return null;
    }

    private void bubbleTap(float rawX, float rawY) {
        bubbleTap(rawX, rawY, null);
    }

    private void bubbleTap(float rawX, float rawY, Runnable noBubble) {
        if (trPanel != null && shownSpot != null && shownSpot.contains(rawX, rawY)) {
            closeTranslation();
            return;
        }
        float[] local = new float[2];
        PageView v = pageAt(rawX, rawY, local);
        if (v == null || !v.hasImage()) {
            if (paged && trPanel != null) closeTranslation();
            if (noBubble != null) noBubble.run();
            return;
        }
        String lang = target();
        String from = option == null ? null : option.lang;
        com.mancat.reader.BubbleTranslator.Spot hot = v.spotAt(local[0], local[1], SPOTS.get(v.url()));
        if (hot != null && hot.text != null && !hot.text.trim().isEmpty()) {
            com.mancat.reader.Trace.at(v.url(), "tap: shown from full page translation: " + hot.source + " => " + hot.text);
            android.graphics.RectF spot = v.viewRect(hot.box);
            spot.offset(rawX - local[0], rawY - local[1]);
            showTranslation(new com.mancat.reader.BubbleTranslator.Result(hot.source, hot.text), spot);
            return;
        }
        String known = v.sourceAt(local[0], local[1], preOCR.get(v.url()));
        boolean webtoon = !paged;
        android.graphics.RectF knownBox = known == null ? null : v.sourceBox(local[0], local[1], preOCR.get(v.url()));
        translating++;
        noteTranslating();
        TRANSLATE.execute(() -> {
            String problem = null;
            boolean[] empty = {false};
            com.mancat.reader.BubbleTranslator.Result got = null;
            boolean missing = false;
            float near = Ui.dp(this, 40);
            android.graphics.RectF[] spot = {new android.graphics.RectF(rawX - near, rawY - near, rawX + near, rawY + near)};
            try {
                com.mancat.reader.BubbleFinder.Region region = v.bubbleAt(local[0], local[1], preOCR.get(v.url()));
                if (region != null) {
                    spot[0] = new android.graphics.RectF(region.left, region.top, region.right, region.bottom);
                    spot[0].offset(rawX - local[0], rawY - local[1]);
                }
                if (region == null) {
                    missing = true;
                    if (noBubble == null && webtoon) problem = com.mancat.app.L.t("No speech bubble found here");
                } else {
                    got = com.mancat.reader.BubbleTranslator.translate(region, lang, from, region.known != null ? region.known : known, guard());
                    if (webtoon && !region.bubble) {
                        android.graphics.RectF tight = null;
                        if (region.text == null && knownBox != null) tight = new android.graphics.RectF(knownBox);
                        else if (region.text != null) {
                            float k = (region.right - region.left) / region.crop.getWidth();
                            tight = new android.graphics.RectF(region.left + region.text.left * k, region.top + region.text.top * k,
                                    region.left + region.text.right * k, region.top + region.text.bottom * k);
                        }
                        if (tight != null) {
                            tight.offset(rawX - local[0], rawY - local[1]);
                            spot[0] = tight;
                        }
                    }
                }
            } catch (com.mancat.reader.BubbleTranslator.Failure f) {
                empty[0] = f.code == com.mancat.reader.BubbleTranslator.NO_TEXT;
                problem = empty[0] ? null
                        : f.code == com.mancat.reader.BubbleTranslator.NOT_READY ? com.mancat.app.L.t("Text recognition is getting ready, try again in a moment")
                        : f.code == 429 ? com.mancat.app.L.t("Translation limit reached, try again later") : com.mancat.app.L.t("Can't translate right now");
            } catch (Throwable t) {
                problem = com.mancat.app.L.t("Can't translate right now");
            }
            String warn = problem;
            boolean skip = missing && noBubble != null;
            boolean blank = missing;
            com.mancat.reader.BubbleTranslator.Result done = got;
            main.post(() -> {
                translating--;
                noteTranslating();
                if (isFinishing()) return;
                if (skip) {
                    noBubble.run();
                    return;
                }
                if ((empty[0] || blank) && paged && trPanel != null) closeTranslation();
                if (warn != null) android.widget.Toast.makeText(this, warn, android.widget.Toast.LENGTH_SHORT).show();
                else if (done != null) showTranslation(done, spot[0]);
            });
        });
    }

    private void copyTrace() {
        StringBuilder b = new StringBuilder();
        b.append("MANCAT TRANSLATION LOG\n");
        String version = "?";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        b.append("zaman: ").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date())).append('\n');
        b.append("uygulama: ").append(version).append(", cihaz: ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL)
                .append(", Android ").append(android.os.Build.VERSION.RELEASE).append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n");
        b.append("series: ").append(show == null ? "-" : show.title + " (id " + show.id + ", country " + show.country + ")").append('\n');
        b.append("chapter: ").append(key).append(" | ").append(chapterView == null ? "" : chapterView.getText()).append('\n');
        b.append("source: ").append(option == null ? "-" : option.source + ", language " + option.lang + ", kalite " + option.quality).append('\n');
        b.append("translation: ").append(translateOn ? "on" : "off").append(", mod ").append(trMode == 1 ? "full page" : "dokunarak")
                .append(", hedef ").append(target()).append(", translator Google").append('\n');
        int at = readingAt();
        b.append("page read: ").append(at + 1).append('/').append(pages.size()).append(", screen width ").append(width).append(" px\n");
        List<Object[]> parts = new ArrayList<>();
        List<Integer> none = new ArrayList<>();
        for (int i = 0; i < pages.size(); i++) {
            String u = pages.get(i);
            String tx = com.mancat.reader.Trace.text(u);
            if (tx == null) {
                none.add(i + 1);
                continue;
            }
            List<com.mancat.reader.BubbleTranslator.Spot> mem = SPOTS.get(u);
            String head = "\n===== PAGE " + (i + 1) + "/" + pages.size() + (mem != null ? " (bellekte " + mem.size() + " baloncuk)" : "") + " =====\n";
            parts.add(new Object[]{i, head + tx});
        }
        int cap = 200_000;
        parts.sort((x, y) -> Integer.compare(Math.abs((int) x[0] - at), Math.abs((int) y[0] - at)));
        List<Object[]> chosen = new ArrayList<>();
        int used = b.length();
        int cut = 0;
        for (Object[] p : parts) {
            int len = ((String) p[1]).length();
            if (used + len > cap) {
                cut++;
                continue;
            }
            used += len;
            chosen.add(p);
        }
        chosen.sort((x, y) -> Integer.compare((int) x[0], (int) y[0]));
        if (!none.isEmpty()) b.append("pages without log (not translated, or translated with developer mode off): ").append(none).append('\n');
        if (cut > 0) b.append("pages skipped by length limit: ").append(cut).append('\n');
        for (Object[] p : chosen) b.append((String) p[1]);
        List<String> taps = new ArrayList<>();
        for (String k : com.mancat.reader.Trace.keys()) if (k.startsWith("tap ")) taps.add(k);
        for (int i = Math.max(0, taps.size() - 20); i < taps.size(); i++) {
            String tx = com.mancat.reader.Trace.text(taps.get(i));
            if (tx == null || b.length() + tx.length() > cap + 40_000) continue;
            b.append("\n===== ").append(taps.get(i).toUpperCase(java.util.Locale.forLanguageTag("tr"))).append(" =====\n").append(tx);
        }
        List<Integer> shots = new ArrayList<>();
        for (Object[] p : chosen) shots.add((int) p[0]);
        saveTrace(b.toString(), shots);
        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        try {
            cm.setPrimaryClip(android.content.ClipData.newPlainText("mancat log", b.toString()));
            String msg = chosen.isEmpty() && taps.isEmpty() ? com.mancat.app.L.t("No translation log yet, turn translation on and translate some pages; basic info was copied anyway")
                    : com.mancat.app.L.f("Log copied: %d pages, %d taps, %d KB", chosen.size(), taps.size(), b.length() / 1024);
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show();
        } catch (RuntimeException e) {
            android.widget.Toast.makeText(this, com.mancat.app.L.t("The log is too large for the clipboard"), android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void saveTrace(String text, List<Integer> shots) {
        String dir = "Download/mancat-kayit/" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT).format(new java.util.Date());
        List<Object[]> jobs = new ArrayList<>();
        boolean quiet = show == null || show.mature || com.mancat.app.Library.secret(show.id);
        if (!quiet) for (int i : shots) {
            String u = pages.get(i);
            Tiles t = MEMORY.get(u);
            if (t == null) continue;
            List<com.mancat.reader.BubbleTranslator.Spot> sp = SPOTS.get(u);
            jobs.add(new Object[]{i, t, sp == null ? null : new ArrayList<>(sp), com.mancat.reader.BubbleTranslator.sheet(u)});
        }
        new Thread(() -> {
            int saved = 0;
            try {
                saveFile(dir, "kayit.txt", "text/plain", text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                for (Object[] j : jobs) {
                    String n = String.format(java.util.Locale.ROOT, "s%02d", (int) j[0] + 1);
                    Tiles t = (Tiles) j[1];
                    @SuppressWarnings("unchecked")
                    List<com.mancat.reader.BubbleTranslator.Spot> sp = (List<com.mancat.reader.BubbleTranslator.Spot>) j[2];
                    try {
                        android.graphics.Bitmap done = PageView.render(this, t, sp);
                        saveFile(dir, n + "_ceviri.jpg", "image/jpeg", jpeg(done));
                        done.recycle();
                        android.graphics.Bitmap boxes = PageView.render(this, t, null);
                        markBoxes(boxes, sp);
                        saveFile(dir, n + "_kutular.jpg", "image/jpeg", jpeg(boxes));
                        boxes.recycle();
                        android.graphics.Bitmap sh = (android.graphics.Bitmap) j[3];
                        if (sh != null && !sh.isRecycled()) saveFile(dir, n + "_ocr.jpg", "image/jpeg", jpeg(sh));
                        saved++;
                    } catch (RuntimeException | OutOfMemoryError ignored) {
                    }
                }
            } catch (Exception ignored) {
            }
            int count = saved;
            main.post(() -> android.widget.Toast.makeText(this, com.mancat.app.L.f("%d page images saved: %s", count, dir), android.widget.Toast.LENGTH_SHORT).show());
        }).start();
    }

    private static byte[] jpeg(android.graphics.Bitmap b) {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, o);
        return o.toByteArray();
    }

    private static void markBoxes(android.graphics.Bitmap b, List<com.mancat.reader.BubbleTranslator.Spot> sp) {
        if (sp == null) return;
        android.graphics.Canvas c = new android.graphics.Canvas(b);
        android.graphics.Paint line = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        line.setStyle(android.graphics.Paint.Style.STROKE);
        android.graphics.Paint tag = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        tag.setTextSize(Math.max(14f, b.getWidth() / 45f));
        tag.setFakeBoldText(true);
        android.graphics.Paint back = new android.graphics.Paint();
        for (int i = 0; i < sp.size(); i++) {
            com.mancat.reader.BubbleTranslator.Spot s = sp.get(i);
            int color = s.keep ? 0xFF808080 : s.patches.isEmpty() ? 0xFFE08000 : 0xFF00A040;
            line.setColor(color);
            line.setStrokeWidth(1.5f);
            for (android.graphics.Rect r : s.parts) c.drawRect(r, line);
            line.setStrokeWidth(3f);
            c.drawRect(s.box, line);
            String label = String.valueOf(i + 1);
            float w = tag.measureText(label) + 8;
            float h = tag.getTextSize() + 4;
            back.setColor(color);
            c.drawRect(s.box.left, s.box.top - h, s.box.left + w, s.box.top, back);
            tag.setColor(0xFFFFFFFF);
            c.drawText(label, s.box.left + 4, s.box.top - 5, tag);
        }
    }

    private void saveFile(String dir, String name, String mime, byte[] data) throws java.io.IOException {
        android.content.ContentValues cv = new android.content.ContentValues();
        boolean folders = android.os.Build.VERSION.SDK_INT >= 29;
        cv.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, folders ? name : dir.replace('/', '_') + "_" + name);
        cv.put(android.provider.MediaStore.Downloads.MIME_TYPE, mime);
        if (folders) cv.put(android.provider.MediaStore.Downloads.RELATIVE_PATH, dir);
        android.net.Uri uri = getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
        if (uri == null) throw new java.io.IOException("insert");
        try (java.io.OutputStream os = getContentResolver().openOutputStream(uri)) {
            if (os != null) os.write(data);
        }
    }

    private View reading() {
        return paged ? flip : list;
    }

    private void clearShift() {
        for (View c : new View[]{list, flip}) if (c != null && c.getTranslationY() != 0) c.animate().translationY(0).setDuration(200).start();
    }

    private static final class OutlineText extends TextView {
        private final float stroke;

        OutlineText(android.content.Context c, float stroke) {
            super(c);
            this.stroke = stroke;
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            android.text.Layout l = getLayout();
            if (l == null) {
                super.onDraw(canvas);
                return;
            }
            android.graphics.Paint p = getPaint();
            canvas.save();
            canvas.translate(getCompoundPaddingLeft(), getExtendedPaddingTop());
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            p.setStrokeWidth(stroke);
            p.setColor(0xFFFFFFFF);
            l.draw(canvas);
            p.setStyle(android.graphics.Paint.Style.FILL);
            p.setColor(0xFF000000);
            l.draw(canvas);
            canvas.restore();
        }
    }

    private android.graphics.RectF shownSpot;

    private void showTranslation(com.mancat.reader.BubbleTranslator.Result r, android.graphics.RectF spot) {
        shownSpot = new android.graphics.RectF(spot);
        if (trPanel != null) {
            View old = trPanel;
            trPanel = null;
            root.removeView(old);
        }
        int[] at = new int[2];
        root.getLocationOnScreen(at);
        android.graphics.RectF box = new android.graphics.RectF(spot);
        box.offset(-at[0], -at[1]);
        int w = root.getWidth();
        int h = root.getHeight();
        int gap = Ui.dp(this, 6);
        int edge = Ui.dp(this, 8);
        int minSide = Ui.dp(this, 130);
        float rightRoom = w - box.right - gap - edge;
        float leftRoom = box.left - gap - edge;
        int boxW = Math.max(Ui.dp(this, 56), Math.min(w - edge * 2, Math.round(box.width())));
        int boxH = Math.max(Ui.dp(this, 28), Math.round(box.height()));
        boolean side = Math.max(rightRoom, leftRoom) >= Math.min(boxW, minSide);
        int maxW = side ? (int) Math.min(boxW, Math.max(rightRoom, leftRoom)) : boxW;
        OutlineText label = new OutlineText(this, Ui.dp(this, 4));
        label.setText(r.translated);
        label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        label.setLineSpacing(0, 1.05f);
        int pad = Ui.dp(this, 6);
        label.setPadding(pad, pad, pad, pad);
        label.setMaxWidth(maxW);
        label.setGravity(side && leftRoom > rightRoom ? Gravity.END : Gravity.START);
        label.setOnClickListener(v -> closeTranslation());
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            label.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
            label.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        }
        String[] words = r.translated == null ? new String[0] : r.translated.trim().split("\\s+");
        float longest = 0;
        for (float size = paged ? 17 : 24; ; size -= 0.5f) {
            label.setTextSize(size);
            longest = 0;
            for (String word : words) longest = Math.max(longest, label.getPaint().measureText(word));
            label.measure(View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            if (longest <= maxW - pad * 2 && label.getMeasuredHeight() <= boxH || size <= 9) break;
        }
        if (longest > maxW - pad * 2) {
            maxW = Math.min(w - edge * 2, (int) Math.ceil(longest) + pad * 2 + 2);
            label.setMaxWidth(maxW);
            label.measure(View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        }
        int lw = label.getMeasuredWidth();
        int lh = label.getMeasuredHeight();
        float x;
        float y;
        if (side) {
            x = rightRoom >= leftRoom ? box.right + gap : box.left - gap - lw;
            y = box.centerY() - lh / 2f;
        } else {
            x = box.centerX() - lw / 2f;
            y = box.bottom + gap;
            if (y + lh > h - edge) y = box.top - gap - lh;
        }
        x = Math.max(edge, Math.min(w - edge - lw, x));
        y = Math.max(edge, Math.min(h - edge - lh, y));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(lw, lh, Gravity.TOP | Gravity.START);
        lp.leftMargin = Math.round(x);
        lp.topMargin = Math.round(y);
        root.addView(label, lp);
        trPanel = label;
        if (barsShown) showBars(false);
        label.setAlpha(0f);
        label.setScaleX(0.96f);
        label.setScaleY(0.96f);
        label.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160).start();
    }

    private void closeTranslation() {
        View p = trPanel;
        shownSpot = null;
        if (p == null) return;
        trPanel = null;
        clearShift();
        p.animate().alpha(0f).setDuration(150).withEndAction(() -> root.removeView(p)).start();
    }

    private GestureTap gestures;
    private ZoomFrame zoom;
    private boolean paged;
    private Flip flip;

    private final class Flip extends FrameLayout {
        final View[] slots = new View[3];
        final int slop;
        final int fling;
        int index;
        float downX;
        float downY;
        float offset;
        boolean dragging;
        long downAt;
        android.view.VelocityTracker velocity;
        android.animation.ValueAnimator anim;

        Flip(android.content.Context c) {
            super(c);
            android.view.ViewConfiguration vc = android.view.ViewConfiguration.get(c);
            slop = vc.getScaledTouchSlop();
            fling = vc.getScaledMinimumFlingVelocity() * 4;
            setBackgroundColor(0xFF000000);
        }

        int count() {
            return pages.isEmpty() ? 0 : pages.size() + (following() == null ? 1 : 0);
        }

        boolean onward() {
            return !pages.isEmpty() && index == pages.size() - 1 && following() != null;
        }

        void reset(int i) {
            if (anim != null) anim.cancel();
            offset = 0;
            index = Math.max(0, Math.min(Math.max(0, count() - 1), i));
            removeAllViews();
            for (int k = 0; k < 3; k++) {
                slots[k] = make(index - 1 + k);
                if (slots[k] != null) addView(slots[k], new LayoutParams(-1, -1));
            }
            place();
            if (count() > 0) progress(index, 1);
        }

        View make(int i) {
            if (i < 0 || i >= count()) return null;
            if (i >= pages.size()) {
                android.widget.ScrollView sv = new android.widget.ScrollView(getContext());
                sv.setFillViewport(true);
                sv.setVerticalScrollBarEnabled(false);
                FrameLayout wrap = new FrameLayout(getContext());
                wrap.addView(footer(), new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
                sv.addView(wrap, new FrameLayout.LayoutParams(-1, -1));
                sv.setBackgroundColor(0xFF000000);
                return sv;
            }
            com.mancat.reader.PageView v = new com.mancat.reader.PageView(getContext());
            v.setFit(true);
            v.setBackgroundColor(0xFF000000);
            String url = pages.get(i);
            v.bind(url, aspect(url));
            v.setBackgroundColor(0xFF000000);
            com.mancat.reader.Tiles hit = MEMORY.get(url);
            if (hit != null) v.show(hit);
            else fetch(v, url, i);
            return v;
        }

        void place() {
            int w = getWidth();
            for (int k = 0; k < 3; k++) if (slots[k] != null) slots[k].setTranslationX((k - 1) * w + offset);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            place();
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    begin(e);
                    return false;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getX() - downX;
                    if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(e.getY() - downY)) {
                        dragging = true;
                        return true;
                    }
                    return false;
                }
                default:
                    return false;
            }
        }

        void begin(MotionEvent e) {
            downX = e.getX();
            downY = e.getY();
            downAt = e.getEventTime();
            dragging = false;
            if (anim != null && anim.isRunning()) anim.end();
            if (velocity != null) velocity.recycle();
            velocity = android.view.VelocityTracker.obtain();
            velocity.addMovement(e);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (velocity != null && e.getActionMasked() != MotionEvent.ACTION_DOWN) velocity.addMovement(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    begin(e);
                    held = false;
                    removeCallbacks(holdBars);
                    if (translateOn) postDelayed(holdBars, 420);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getX() - downX;
                    if (held) return true;
                    if (Math.abs(dx) > slop || Math.abs(e.getY() - downY) > slop) removeCallbacks(holdBars);
                    if (!dragging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(e.getY() - downY)) dragging = true;
                    if (dragging) {
                        closeTranslation();
                        boolean blocked = dx < 0 ? index >= count() - 1 && !onward() : index <= 0;
                        offset = blocked ? dx * 0.25f : dx;
                        place();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    removeCallbacks(holdBars);
                    float vx = 0;
                    if (held) {
                        held = false;
                        peekOriginal(false);
                        dragging = false;
                        offset = 0;
                        place();
                        if (velocity != null) {
                            velocity.recycle();
                            velocity = null;
                        }
                        return true;
                    }
                    if (velocity != null) {
                        velocity.computeCurrentVelocity(1000);
                        vx = velocity.getXVelocity();
                        velocity.recycle();
                        velocity = null;
                    }
                    if (!dragging) {
                        if (e.getActionMasked() == MotionEvent.ACTION_UP && e.getEventTime() - downAt < 350) zone(e.getX(), e.getRawX(), e.getRawY());
                        return true;
                    }
                    dragging = false;
                    int w = getWidth();
                    int dir = 0;
                    if ((offset < -w * 0.18f || vx < -fling) && (index < count() - 1 || onward())) dir = 1;
                    else if ((offset > w * 0.18f || vx > fling) && index > 0) dir = -1;
                    settle(dir);
                    return true;
                }
                default:
                    return true;
            }
        }

        boolean held;
        final Runnable holdBars = () -> {
            if (dragging || !translateOn) return;
            held = true;
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            closeTranslation();
            if (fullMode()) peekOriginal(true);
            else showBars(true);
        };

        void zone(float x, float rawX, float rawY) {
            if (translateOn && trMode == 0) {
                bubbleTap(rawX, rawY);
                return;
            }
            int w = getWidth();
            if (x > w * 2f / 3f) go(1);
            else if (x < w / 3f) go(-1);
            else if (!translateOn || trMode == 1) showBars(!barsShown);
        }

        void go(int dir) {
            if (dir > 0 && index >= count() - 1 && !onward() || dir < 0 && index <= 0) return;
            closeTranslation();
            if (barsShown) showBars(false);
            settle(dir);
        }

        void settle(int dir) {
            if (anim != null && anim.isRunning()) anim.end();
            float target = -dir * getWidth();
            anim = android.animation.ValueAnimator.ofFloat(offset, target);
            anim.setDuration(dir == 0 ? 220 : 300);
            anim.setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f));
            anim.addUpdateListener(a -> {
                offset = (float) a.getAnimatedValue();
                place();
            });
            anim.addListener(new android.animation.AnimatorListenerAdapter() {
                boolean cancelled;

                @Override
                public void onAnimationCancel(android.animation.Animator a) {
                    cancelled = true;
                }

                @Override
                public void onAnimationEnd(android.animation.Animator a) {
                    if (cancelled || dir == 0) return;
                    if (dir > 0 && onward()) {
                        Finder.Entry next = following();
                        post(() -> start(next, 0));
                        return;
                    }
                    shift(dir);
                }
            });
            anim.start();
        }

        void shift(int dir) {
            index += dir;
            offset = 0;
            if (dir > 0) {
                if (slots[0] != null) removeView(slots[0]);
                slots[0] = slots[1];
                slots[1] = slots[2];
                slots[2] = make(index + 1);
                if (slots[2] != null) addView(slots[2], new LayoutParams(-1, -1));
            } else {
                if (slots[2] != null) removeView(slots[2]);
                slots[2] = slots[1];
                slots[1] = slots[0];
                slots[0] = make(index - 1);
                if (slots[0] != null) addView(slots[0], new LayoutParams(-1, -1));
            }
            place();
            progress(index, 1);
        }
    }

    private boolean inside(View v, MotionEvent e) {
        if (v == null || v.getVisibility() != View.VISIBLE || v.getAlpha() == 0f) return false;
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        float x = e.getRawX() - at[0];
        float y = e.getRawY() - at[1];
        return x >= 0 && y >= 0 && x < v.getWidth() && y < v.getHeight();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (Panic.on(this, e)) return true;
        boolean mine = gestures != null && list != null && sheet == null && !paged;
        if (mine && e.getActionMasked() == MotionEvent.ACTION_DOWN && trPanel != null && inside(trPanel, e)) mine = false;
        if (mine && e.getActionMasked() == MotionEvent.ACTION_DOWN && barsShown && (inside(topBar, e) || inside(bottomBar, e))) mine = false;
        if (mine && e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            int[] at = new int[2];
            list.getLocationOnScreen(at);
            int pos = list.pointToPosition((int) (e.getRawX() - at[0]), (int) (e.getRawY() - at[1]));
            if (pos != AbsListView.INVALID_POSITION && pos >= pages.size()) mine = false;
        }
        if (mine && e.getActionMasked() != MotionEvent.ACTION_DOWN && !gestures.tracking) mine = false;
        if (mine && gestures.onTouch(list, e)) return true;
        return super.dispatchTouchEvent(e);
    }

    private final class GestureTap implements View.OnTouchListener, android.view.Choreographer.FrameCallback {
        float x;
        float y;
        float lastY;
        float travel;
        long at;
        boolean holding;
        boolean tracking;
        long holdStart;
        long lastFrame;
        float carry;
        final Runnable hold = this::startHold;

        void startHold() {
            holding = true;
            holdStart = System.nanoTime();
            lastFrame = holdStart;
            carry = 0f;
            MotionEvent cancel = MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 0, 0, 0);
            ReaderActivity.super.dispatchTouchEvent(cancel);
            cancel.recycle();
            closeTranslation();
            if (translateOn) {
                list.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                if (fullMode()) peekOriginal(true);
                else showBars(true);
                return;
            }
            if (barsShown) showBars(false);
            android.view.Choreographer.getInstance().postFrameCallback(this);
        }

        void stopHold() {
            list.removeCallbacks(hold);
            if (!holding) return;
            holding = false;
            peekOriginal(false);
            android.view.Choreographer.getInstance().removeFrameCallback(this);
        }

        @Override
        public void doFrame(long now) {
            if (!holding) return;
            float dt = Math.min(0.05f, (now - lastFrame) / 1e9f);
            lastFrame = now;
            float t = Math.min(1f, (now - holdStart) / 1e9f / 0.6f);
            float ramp = t * t * (3f - 2f * t);
            carry += Ui.dp(ReaderActivity.this, 320) * ramp * dt;
            int step = (int) carry;
            if (step > 0) {
                carry -= step;
                list.scrollListBy(step);
            }
            android.view.Choreographer.getInstance().postFrameCallback(this);
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x = e.getX();
                    y = e.getY();
                    lastY = y;
                    travel = 0;
                    at = e.getEventTime();
                    tracking = true;
                    stopHold();
                    list.postDelayed(hold, 500);
                    return false;
                case MotionEvent.ACTION_MOVE: {
                    if (holding) return true;
                    float far = Ui.dp(ReaderActivity.this, 14);
                    if (Math.abs(e.getX() - x) > far || Math.abs(e.getY() - y) > far) list.removeCallbacks(hold);
                    float dy = e.getY() - lastY;
                    lastY = e.getY();
                    travel = (travel > 0) == (dy > 0) ? travel + dy : dy;
                    float slop = Ui.dp(ReaderActivity.this, 24);
                    if (Math.abs(travel) > slop && trPanel != null) closeTranslation();
                    if (travel > slop && !barsShown) showBars(true);
                    else if (travel < -slop && barsShown) showBars(false);
                    return false;
                }
                case MotionEvent.ACTION_UP: {
                    tracking = false;
                    boolean was = holding;
                    stopHold();
                    if (was) return true;
                    float slop = Ui.dp(ReaderActivity.this, 12);
                    if (Math.abs(e.getX() - x) < slop && Math.abs(e.getY() - y) < slop && e.getEventTime() - at < 300) {
                        int h = v.getHeight();
                        int w = v.getWidth();
                        float tx = e.getX();
                        float ty = e.getY();
                        float rx = e.getRawX();
                        float ry = e.getRawY();
                        list.post(() -> {
                            if (translateOn && trMode == 0) bubbleTap(rx, ry);
                            else if (fullMode() && tx > w / 3f && tx < w * 2f / 3f && ty > h / 3f && ty < h * 2f / 3f) showBars(!barsShown);
                            else if (!zoom.zoomed()) tap(h);
                        });
                    }
                    return false;
                }
                case MotionEvent.ACTION_CANCEL: {
                    tracking = false;
                    boolean was = holding;
                    stopHold();
                    return was;
                }
                default:
                    return holding;
            }
        }
    }

    private android.animation.ValueAnimator veilAnim;
    private boolean peeking;

    private void peekOriginal(boolean on) {
        if (peeking == on) return;
        peeking = on;
        if (veilAnim != null) veilAnim.cancel();
        veilAnim = android.animation.ValueAnimator.ofFloat(PageView.veil, on ? 0f : 1f);
        veilAnim.setDuration(180);
        veilAnim.setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f));
        veilAnim.addUpdateListener(a -> {
            PageView.veil = (float) a.getAnimatedValue();
            eachPage(View::invalidate);
        });
        veilAnim.start();
    }

    private void tap(int h) {
        if (barsShown) showBars(false);
        closeTranslation();
        list.smoothScrollBy(h * 2 / 3, 900);
    }

    private void showBars(boolean on) {
        barsShown = on;
        android.view.animation.PathInterpolator ease = new android.view.animation.PathInterpolator(on ? 0.2f : 0.4f, 0f, on ? 0f : 1f, 1f);
        topBar.animate().cancel();
        topBar.animate().translationY(on ? 0 : -topBar.getHeight()).setDuration(on ? 240 : 200).setInterpolator(ease).start();
        bottomBar.animate().cancel();
        bottomBar.animate().translationY(on ? 0 : bottomBar.getHeight() + Ui.dp(this, 8)).setDuration(on ? 240 : 200).setInterpolator(ease).start();
    }

    private FrameLayout root;
    private TextView midLabel;
    private View sheet;

    private void openSheet() {
        if (sheet != null || result == null || result.entries.isEmpty()) return;
        FrameLayout over = new FrameLayout(this);
        View dim = new View(this);
        dim.setBackgroundColor(0x99000000);
        dim.setOnClickListener(v -> closeSheet());
        over.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        float r = Ui.dp(this, 16);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        bg.setColor(0xFF141414);
        panel.setBackground(bg);
        panel.setClickable(true);
        TextView head = Ui.text(this, 18, 600, Ui.WHITE);
        head.setText(com.mancat.app.L.f("Chapters (%s)", result.entries.size()));
        head.setPadding(Ui.dp(this, 20), Ui.dp(this, 18), Ui.dp(this, 20), Ui.dp(this, 10));
        panel.addView(head);
        ListView lv = new ListView(this);
        lv.setDivider(null);
        lv.setSelector(new android.graphics.drawable.ColorDrawable(0));
        lv.setVerticalScrollBarEnabled(false);
        List<Finder.Entry> entries = new ArrayList<>(result.entries);
        lv.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() {
                return entries.size();
            }

            @Override
            public Object getItem(int i) {
                return entries.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View old, ViewGroup parent) {
                Finder.Entry e = entries.get(i);
                boolean now = entry != null && e.key.equals(entry.key);
                boolean read = show != null && Library.read(show.id, e.key);
                LinearLayout row = new LinearLayout(ReaderActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Ui.dp(ReaderActivity.this, 20), 0, Ui.dp(ReaderActivity.this, 20), 0);
                if (now) row.setBackgroundColor(0x1CFFFFFF);
                TextView t = Ui.line(ReaderActivity.this, 15, now ? 600 : 500, now ? Ui.WHITE : read ? Ui.DIM : 0xFFE6E6E6);
                t.setText(e.title.isEmpty() ? e.label() : e.label() + ": " + e.title);
                row.addView(t);
                TextView sub = Ui.line(ReaderActivity.this, 12, 400, Ui.DIM);
                sub.setText(e.turkish() ? "Türkçe" : e.raw() ? "Raw" : "English");
                row.addView(sub);
                row.setLayoutParams(new AbsListView.LayoutParams(-1, Ui.dp(ReaderActivity.this, 60)));
                return row;
            }
        });
        lv.setOnItemClickListener((p, v, i, id) -> {
            closeSheet();
            Finder.Entry e = entries.get(i);
            if (entry == null || !e.key.equals(entry.key)) start(e, 0);
        });
        int at = entry == null ? 0 : Math.max(0, entries.indexOf(entry));
        lv.setSelectionFromTop(at, Ui.dp(this, 120));
        panel.addView(lv, new LinearLayout.LayoutParams(-1, 0, 1));
        int h = (int) (getResources().getDisplayMetrics().heightPixels * 0.62f);
        over.addView(panel, new FrameLayout.LayoutParams(-1, h, Gravity.BOTTOM));
        root.addView(over, new FrameLayout.LayoutParams(-1, -1));
        sheet = over;
        dim.setAlpha(0f);
        dim.animate().alpha(1f).setDuration(200).start();
        panel.setTranslationY(h);
        panel.animate().translationY(0).setDuration(280).setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start();
    }

    private void closeSheet() {
        View s = sheet;
        if (s == null) return;
        sheet = null;
        s.animate().alpha(0f).setDuration(180).withEndAction(() -> root.removeView(s)).start();
    }

    @Override
    public void onBackPressed() {
        if (sheet != null) closeSheet();
        else if (trPanel != null) closeTranslation();
        else super.onBackPressed();
    }

    @Override
    public void update(Finder.Result r) {
        main.post(() -> {
            if (isFinishing()) return;
            result = r;
            if (entry != null) return;
            Finder.Entry e = key == null ? r.first() : r.find(key);
            if (e != null && (r.done || e.preferredLang())) {
                start(e, startPage);
                return;
            }
            if (e != null && !graceSet) {
                graceSet = true;
                main.postDelayed(() -> {
                    if (entry != null || isFinishing() || result == null) return;
                    Finder.Entry late = key == null ? result.first() : result.find(key);
                    if (late != null) start(late, startPage);
                }, TR_GRACE_MS);
            }
            if (r.done) fail(key == null ? com.mancat.app.L.t("No chapters found for this series") : com.mancat.app.L.f("Chapter %s was not found", key));
            else wait("");
        });
    }

    private void wait(String text) {
        spinner.setVisibility(View.VISIBLE);
        status.setText(text);
    }

    private void fail(String text) {
        spinner.setVisibility(View.GONE);
        status.setText(text);
        showBars(true);
    }

    private void start(Finder.Entry e, int page) {
        if (!e.key.equals(startKey) || page != startPage) restorePage = -1;
        entry = e;
        early.set(3);
        Finder.quiet(8000);
        picks = null;
        key = e.key;
        chapterView.setText(e.title.isEmpty() ? e.label() : e.label() + ": " + e.title);
        pages = Collections.emptyList();
        paged = show != null && "JP".equals(show.country);
        list.setVisibility(paged ? View.GONE : View.VISIBLE);
        flip.setVisibility(paged ? View.VISIBLE : View.GONE);
        zoom.paged = paged;
        zoom.reset();
        adapter.notifyDataSetChanged();
        if (paged) flip.reset(0);
        wait("");
        int token = ++loadToken;
        List<Finder.Option> options = new ArrayList<>(e.options);
        Finder.Option first = e.best();
        if (first != null) {
            options.remove(first);
            options.add(0, first);
        }
        List<String> ready = e.key.equals(nextKey) ? nextPages : null;
        Finder.Option readyOption = ready == null ? null : nextOption;
        if (readyOption != null) {
            options.remove(readyOption);
            options.add(0, readyOption);
        }
        Object[] warm = warmList;
        Finder.Option warmOption = null;
        if (warm != null && show != null && (int) warm[0] == show.id && e.key.equals(warm[1]) && System.currentTimeMillis() - (long) warm[5] < WARM_MS) {
            warmList = null;
            Finder.Option was = (Finder.Option) warm[2];
            for (Finder.Option o : options) if (o.source.equals(was.source) && o.chapter.url.equals(was.chapter.url)) warmOption = o;
            if (warmOption != null && warmOption != readyOption) {
                options.remove(warmOption);
                options.add(readyOption == null ? 0 : 1, warmOption);
            }
        }
        @SuppressWarnings("unchecked") java.util.concurrent.Future<List<String>> warmPages = warmOption == null ? null : (java.util.concurrent.Future<List<String>>) warm[3];
        Finder.Option warmPick = warmOption;
        long listAt = android.os.SystemClock.uptimeMillis();
        chapterAt = listAt;
        LOAD.execute(() -> {
            java.util.concurrent.ExecutorCompletionService<Object[]> race = new java.util.concurrent.ExecutorCompletionService<>(FETCH);
            List<Finder.Option> left = new ArrayList<>(options);
            int running = 0;
            while (token == loadToken && !isFinishing()) {
                if (running < 2 && !left.isEmpty()) {
                    Finder.Option next = left.remove(0);
                    MangaSource engine = next.engine();
                    if (engine == null) continue;
                    running++;
                    race.submit(() -> {
                        try {
                            if (next == warmPick && next != readyOption) {
                                try {
                                    return new Object[]{next, warmPages.get()};
                                } catch (java.util.concurrent.ExecutionException ee) {
                                    throw ee.getCause() instanceof Exception ? (Exception) ee.getCause() : ee;
                                }
                            }
                            return new Object[]{next, next == readyOption ? Finder.dropAds(ready) : listPages(engine, next)};
                        } catch (Exception failed) {
                            LoadLog.mark("reader: page list from " + next.source + " failed: " + failed);
                            if (failed instanceof com.mancat.engine.source.SourceException && ((com.mancat.engine.source.SourceException) failed).reason == com.mancat.engine.source.SourceException.Reason.LOGIN_REQUIRED) Finder.lockedChapter(next);
                            else Finder.broken(next.source);
                            return new Object[]{next, null};
                        }
                    });
                }
                if (running == 0) break;
                java.util.concurrent.Future<Object[]> done;
                try {
                    done = race.poll(running < 2 && !left.isEmpty() ? 1500 : 30000, java.util.concurrent.TimeUnit.MILLISECONDS);
                } catch (InterruptedException stop) {
                    return;
                }
                if (done == null) continue;
                running--;
                Object[] res;
                try {
                    res = done.get();
                } catch (Exception failed) {
                    continue;
                }
                Finder.Option o = (Finder.Option) res[0];
                @SuppressWarnings("unchecked") List<String> got = (List<String>) res[1];
                if (got == null || got.isEmpty()) {
                    LoadLog.mark("reader: " + o.source + " gave no pages");
                    continue;
                }
                {
                    LoadLog.mark("reader: chapter " + e.key + ", " + got.size() + " pages from " + o.source + " in " + (android.os.SystemClock.uptimeMillis() - listAt) + " ms");
                    early.set(Math.min(3, got.size()));
                    Finder.quiet(6000);
                    warmProxy(got, token);
                    main.post(() -> {
                        if (token != loadToken || isFinishing()) return;
                        option = o;
                        if (Finder.isRaw(o.lang)) TRANSLATE.execute(() -> com.mancat.reader.BubbleTranslator.warm(o.lang));
                        pages = got;
                        queued.clear();
                        aheadFrom = -1;
                        status.setText("");
                        spinner.setVisibility(View.GONE);
                        trKey = (show == null ? "" : show.id) + "|" + e.key;
                        updateTranslate();
                        adapter.notifyDataSetChanged();
                        int saved = show == null ? 0 : App.prefs().getPage(show.id, e.key);
                        int at = exact && page == startPage && e.key.equals(startKey) ? page : Math.max(page, saved);
                        exact = false;
                        if (at >= got.size()) at = got.size() - 1;
                        if (at < 0) at = 0;
                        leadUrl = got.get(at);
                        leadGate = new java.util.concurrent.CountDownLatch(1);
                        if (paged) flip.reset(at);
                        else list.setSelection(at);
                        showBars(false);
                        upgradedOnce.clear();
                        scanChapter(at);
                    });
                    return;
                }
            }
            main.post(() -> {
                if (token == loadToken) fail(com.mancat.app.L.t("Couldn't open the pages of this chapter"));
            });
        });
    }

    private void jump(int dir) {
        if (result == null || entry == null) return;
        Finder.Entry e = dir > 0 ? result.after(entry.key) : result.before(entry.key);
        if (e == null) {
            android.widget.Toast.makeText(this, dir > 0 ? com.mancat.app.L.t("You're on the last chapter") : com.mancat.app.L.t("You're on the first chapter"), android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        start(e, 0);
    }

    private int lastSaved = -1;

    private String prepKey;
    private int prepToken;
    private volatile List<String> nextPages;
    private volatile Finder.Option nextOption;
    private volatile String nextKey;

    private void prepareNext() {
        if (!fullMode() || entry == null || show == null || result == null || com.mancat.app.Data.saving()) return;
        Finder.Entry next = result.after(entry.key);
        if (next == null || next.key.equals(prepKey)) return;
        prepKey = next.key;
        int token = ++prepToken;
        int chapter = loadToken;
        String lang = target();
        String country = show == null ? null : show.country;
        List<String> names = new ArrayList<>(show.names);
        com.mancat.reader.NameGuard guard = guard();
        List<Finder.Option> options = new ArrayList<>(next.options);
        Finder.Option best = next.best();
        if (best != null) {
            options.remove(best);
            options.add(0, best);
        }
        String nk = next.key;
        PREP.execute(() -> {
            List<String> got = null;
            Finder.Option use = null;
            for (Finder.Option o : options) {
                MangaSource src = o.engine();
                if (src == null) continue;
                try {
                    List<String> p = Finder.dropAds(src.pages(o.manga, o.chapter));
                    if (p != null && !p.isEmpty()) {
                        got = p;
                        use = o;
                        break;
                    }
                } catch (Exception ignored) {
                }
            }
            if (got == null) return;
            nextOption = use;
            nextPages = got;
            nextKey = nk;
            MangaSource src = use.engine();
            List<String> before = new ArrayList<>();
            int cap = Math.min(got.size(), 3);
            for (int gi = 0; gi < cap; gi++) {
                String url = got.get(gi);
                if (!held() || token != prepToken || chapter != loadToken || isFinishing() || !fullMode()) return;
                List<com.mancat.reader.BubbleTranslator.Spot> done = SPOTS.get(url);
                if (done == null) {
                    Tiles t = null;
                    try {
                        Map<String, String> headers = src == null ? Collections.<String, String>emptyMap() : src.imageHeaders(url);
                        t = Tiles.decode(bytes(url, headers), width);
                        com.mancat.reader.BubbleTranslator.BACKGROUND.set(true);
                        try {
                            done = com.mancat.reader.BubbleTranslator.page(url, t, lang, use.lang, names, country, new ArrayList<>(before), guard);
                        } finally {
                            com.mancat.reader.BubbleTranslator.BACKGROUND.remove();
                        }
                        SPOTS.put(url, done);
                    } catch (Throwable e) {
                        continue;
                    } finally {
                        if (t != null) for (android.graphics.Bitmap b : t.parts) b.recycle();
                    }
                }
                before.clear();
                for (com.mancat.reader.BubbleTranslator.Spot sp : done) before.add(sp.source + " => " + sp.text);
                while (before.size() > 10) before.remove(0);
            }
        });
    }

    private void progress(int first, int visible) {
        if (entry == null || pages.isEmpty() || show == null) return;
        int page = Math.min(pages.size() - 1, first);
        boolean end = first + visible >= pages.size();
        if (end) page = pages.size() - 1;
        if (first != aheadFrom) {
            aheadFrom = first;
            prefetchFrom(first);
            decodeAhead(first + visible);
        }
        if (page == lastSaved) return;
        lastSaved = page;
        if (fullMode() && page >= pages.size() - 5) prepareNext();
        Finder.Entry next = result == null ? null : result.after(entry.key);
        if (!App.prefs().history()) return;
        com.mancat.app.History.record(show, entry.key, entry.label(), page, pages.size(), next == null ? null : next.key, next == null ? null : next.label());
        App.prefs().setPage(show.id, entry.key, page, pages.size());
        if (end) Library.markRead(show.id, entry.key, entry.number);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Finder.quiet(0);
        main.removeCallbacks(sleepy);
        synchronized (pause) {
            pause.notifyAll();
        }
        PageView.shown = null;
        if (veilAnim != null) veilAnim.cancel();
        PageView.veil = 1f;
        if (trMenu != null) trMenu.dismiss();
        Finder.forget(this);
        loadToken++;
        if (com.mancat.reader.Gemini.listener == gemini) com.mancat.reader.Gemini.listener = null;
        MEMORY.evictAll();
    }

    private final class PagesAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return pages.isEmpty() ? 0 : pages.size() + 1;
        }

        @Override
        public Object getItem(int i) {
            return i < pages.size() ? pages.get(i) : null;
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int i) {
            return i < pages.size() ? 0 : 1;
        }

        @Override
        public View getView(int i, View old, ViewGroup parent) {
            if (i >= pages.size()) return footer();
            PageView v = old instanceof PageView ? (PageView) old : new PageView(ReaderActivity.this);
            String url = pages.get(i);
            if (!url.equals(v.url()) || !v.hasImage()) {
                v.bind(url, aspect(url));
                Tiles hit = MEMORY.get(url);
                if (hit != null) {
                    v.show(hit);
                    if (fullMode()) {
                        List<com.mancat.reader.BubbleTranslator.Spot> done = SPOTS.get(url);
                        if (done != null) v.setSpots(done);
                        else enqueueSpots(url, hit, false);
                    } else if (translateOn) enqueueSpots(url, hit, false);
                } else fetch(v, url, i);
            }
            v.setOnClickListener(v.failed() ? x -> {
                v.resetAttempts();
                fetch(v, url, i);
            } : null);
            return v;
        }
    }

    private Finder.Entry following() {
        return result == null || entry == null ? null : result.after(entry.key);
    }

    private View footer() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Ui.dp(this, 48), 0, Ui.dp(this, 120));
        int side = Ui.dp(this, 16);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(side, 0, side, 0);
        Finder.Entry next = following();
        TextView t = Ui.text(this, 14, 400, Ui.DIM);
        t.setText(next == null ? com.mancat.app.L.t("This is the latest chapter for now") : com.mancat.app.L.f("%s finished", entry.label()));
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        if (next != null) {
            Ui.Button b = new Ui.Button(this, next.label(), R.drawable.ic_book_open, true, false);
            b.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, Ui.dp(this, 44));
            bl.setMarginStart(Ui.dp(this, 12));
            row.addView(b, bl);
            b.setOnClickListener(v -> start(next, 0));
        }
        View more = paged ? null : suggestions();
        if (paged) {
            if (more != null) box.addView(more, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
            if (more != null) rl.topMargin = Ui.dp(this, 40);
            box.addView(row, rl);
            return box;
        }
        box.addView(row, new LinearLayout.LayoutParams(-1, -2));
        if (more != null) {
            LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-1, -2);
            ml.topMargin = Ui.dp(this, 40);
            box.addView(more, ml);
        }
        return box;
    }

    private List<Show> picks;

    private static void warmPicks(Show s) {
        if (s.info == null || !s.info.later) return;
        SeriesActivity.WARM.execute(() -> {
            try {
                App.api().similar(s);
            } catch (Exception ignored) {
            }
        });
    }

    private List<Show> picks() {
        if (picks != null) return picks;
        if (show != null && show.info != null && show.info.later) return new ArrayList<>();
        picks = new ArrayList<>();
        if (show == null || show.info == null) return picks;
        boolean mature = App.prefs().mature();
        java.util.Set<Integer> skip = new java.util.HashSet<>();
        skip.add(show.id);
        for (com.mancat.app.History.Item h : com.mancat.app.History.all()) skip.add(h.show);
        skip.addAll(Library.followIds());
        java.util.Map<Integer, Integer> shown = App.prefs().endShown();
        java.util.Random r = new java.util.Random();
        List<Show> near = fresh(show.info.similar, skip, mature, shown, r);
        for (Show x : near) skip.add(x.id);
        List<Show> wide = fresh(show.info.more, skip, mature, shown, r);
        int fromNear = Math.min(near.size(), wide.isEmpty() ? 6 : 4);
        for (int i = 0; i < fromNear; i++) picks.add(near.get(i));
        for (Show x : wide) if (picks.size() < 6) picks.add(x);
        for (int i = fromNear; i < near.size() && picks.size() < 6; i++) picks.add(near.get(i));
        Collections.shuffle(picks, r);
        List<Integer> ids = new ArrayList<>();
        for (Show x : picks) ids.add(x.id);
        App.prefs().addEndShown(ids);
        return picks;
    }

    private static List<Show> fresh(List<Show> from, java.util.Set<Integer> skip, boolean mature, java.util.Map<Integer, Integer> shown, java.util.Random r) {
        List<Show> out = new ArrayList<>();
        for (Show x : from) if (!skip.contains(x.id) && (mature || !x.mature)) out.add(x);
        Collections.shuffle(out, r);
        Collections.sort(out, (x, y) -> Integer.compare(count(shown, x.id), count(shown, y.id)));
        return out;
    }

    private static int count(java.util.Map<Integer, Integer> shown, int id) {
        Integer n = shown.get(id);
        return n == null ? 0 : n;
    }

    private View suggestions() {
        List<Show> list = picks();
        if (list.isEmpty()) return null;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView h = Ui.text(this, 17, 600, Ui.WHITE);
        h.setText(com.mancat.app.L.t("You might also like"));
        h.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 12));
        col.addView(h);
        int side = Ui.dp(this, 16);
        int gap = Ui.dp(this, 10);
        int w = (getResources().getDisplayMetrics().widthPixels - side * 2 - gap * 2) / 3;
        android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN && v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        LinearLayout row = new LinearLayout(this);
        row.setPadding(side, 0, side, 0);
        scroll.addView(row, new ViewGroup.LayoutParams(-2, -2));
        col.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        for (int i = 0; i < list.size(); i++) {
            Show x = list.get(i);
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackground(Ui.round(this, 0xFF1A1A1A, 8));
            img.setClipToOutline(true);
            com.mancat.image.Images.load(img, x.art(), w);
            cell.addView(img, new LinearLayout.LayoutParams(w, w * 3 / 2));
            TextView t = Ui.line(this, 13, 500, Ui.WHITE);
            t.setText(x.title);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(w, -2);
            tl.topMargin = Ui.dp(this, 7);
            cell.addView(t, tl);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(w, -2);
            if (i < list.size() - 1) cl.setMarginEnd(gap);
            row.addView(cell, cl);
            cell.setOnClickListener(v -> {
                com.mancat.app.Signals.alike(show != null ? show.id : 0, x.id);
                SeriesActivity.PREVIEW.put(x.id, x);
                SeriesActivity.open(this, x.id);
            });
        }
        return col;
    }

    private volatile java.util.concurrent.CountDownLatch leadGate;
    private volatile String leadUrl;

    private void fetch(PageView v, String url, int index) {
        Finder.Option o = option;
        if (o == null) return;
        MangaSource src = o.engine();
        Map<String, String> headers = src == null ? Collections.emptyMap() : src.imageHeaders(url);
        int attempt = v.nextAttempt();
        long asked = android.os.SystemClock.uptimeMillis();
        boolean watch = index < 6 && attempt == 0;
        boolean light = com.mancat.app.Data.queued();
        java.util.concurrent.CountDownLatch gate = leadGate;
        boolean leader = url.equals(leadUrl);
        Runnable job = () -> {
            if (gate != null && !leader) try {
                gate.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
            try {
                long run = android.os.SystemClock.uptimeMillis();
                byte[] bytes;
                try {
                    bytes = bytes(url, headers);
                } finally {
                    if (leader && gate != null) gate.countDown();
                }
                boolean cached = Boolean.TRUE.equals(CACHED.get());
                Long addr = RESOLVE_MS.get();
                boolean moved = Boolean.TRUE.equals(SWITCHED.get());
                long got = android.os.SystemClock.uptimeMillis();
                if (light) {
                    DECODE.execute(() -> show(v, url, bytes, watch, index, asked, run, got, cached, addr, attempt, moved));
                    return;
                }
                show(v, url, bytes, watch, index, asked, run, got, cached, addr, attempt, moved);
            } catch (Throwable e) {
                LoadLog.mark("reader: page " + (index + 1) + " try " + (attempt + 1) + " failed: " + e);
                retry(v, url, index, attempt);
            }
        };
        if (light) ranked().execute(new Ranked(Math.max(0, Math.abs(index - Math.max(0, aheadFrom))), job));
        else PAGE.execute(job);
    }

    private final java.util.concurrent.atomic.AtomicInteger early = new java.util.concurrent.atomic.AtomicInteger();

    private void show(PageView v, String url, byte[] bytes, boolean watch, int index, long asked, long run, long got, boolean cached, Long addr, int attempt, boolean moved) {
        try {
            measure(url, bytes);
            Tiles t = Tiles.decode(bytes, width);
            MEMORY.put(url, t);
            if (index < 3 && early.decrementAndGet() == 0) Finder.quiet(0);
            long made = android.os.SystemClock.uptimeMillis();
            if (watch) LoadLog.mark("reader: page " + (index + 1) + " " + (bytes.length / 1024) + " KB, queue " + (run - asked) + " ms, "
                    + (cached ? "cache " : "net ") + (got - run) + " ms" + (addr != null && addr >= 0 ? " (page address " + addr + " ms)" : "") + (moved ? " (slow server, switched)" : "") + ", decode " + (made - got) + " ms, shown " + (made - chapterAt) + " ms after chapter open");
            main.post(() -> {
                if (url.equals(v.url())) v.show(t);
                if (!isFinishing() && translateOn) enqueueSpots(url, t, url.equals(v.url()));
            });
        } catch (Throwable e) {
            LoadLog.mark("reader: page " + (index + 1) + " could not be opened: " + e);
            retry(v, url, index, attempt);
        }
    }

    private void retry(PageView v, String url, int index, int attempt) {
        main.post(() -> {
            if (!url.equals(v.url())) return;
            if (attempt < 2) main.postDelayed(() -> {
                if (url.equals(v.url()) && !v.hasImage()) fetch(v, url, index);
            }, 1500L * (attempt + 1));
            else {
                v.fail();
                v.setOnClickListener(x -> {
                    v.resetAttempts();
                    v.bind(url, aspect(url));
                    fetch(v, url, index);
                });
            }
        });
    }

    private byte[] bytes(String url, Map<String, String> headers) throws Exception {
        return shared(this, url, headers);
    }

    private static final Http SHARED = new Http();

    private static final ThreadLocal<Boolean> CACHED = new ThreadLocal<>();
    private static final ThreadLocal<Long> RESOLVE_MS = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> SWITCHED = new ThreadLocal<>();
    private static final ExecutorService RACE = Executors.newCachedThreadPool(low("page-race"));
    private static final long SLOW_SERVER_MS = 6000;

    private static byte[] download(String real, Map<String, String> headers) throws Exception {
        Http.Response r = SHARED.execute(new Http.Request(real).image().headers(headers));
        if (!r.ok() || r.body == null || r.body.length == 0) throw new java.io.IOException("http " + r.code);
        return r.body;
    }

    private static boolean shrinkable(String real) {
        if (real == null || !com.mancat.app.Region.vpn()) return false;
        try {
            String host = new java.net.URL(real).getHost().toLowerCase(java.util.Locale.ROOT);
            return host.endsWith(".hath.network") || host.endsWith("ehgt.org") || host.contains("hentaifox");
        } catch (java.net.MalformedURLException e) {
            return false;
        }
    }

    private static final long PROXY_HEDGE_MS = 4000;
    private static final ExecutorService WARM = Executors.newFixedThreadPool(4, low("page-warm"));

    private static String proxied(String real) throws java.io.UnsupportedEncodingException {
        return "https://wsrv.nl/?url=" + java.net.URLEncoder.encode(real, "UTF-8") + "&w=720&q=60&output=webp";
    }

    private void warmProxy(List<String> list, int token) {
        if (!com.mancat.app.Region.vpn()) return;
        for (String url : list) {
            WARM.execute(() -> {
                if (token != loadToken || isFinishing() || PageCache.get(this, url) != null) return;
                try {
                    String real = com.mancat.engine.source.Pages.resolve(url);
                    if (!shrinkable(real)) return;
                    SHARED.execute(new Http.Request(proxied(real)).header("Range", "bytes=0-0").maxBytes(1));
                } catch (Exception ignored) {
                }
            });
        }
    }

    private static byte[] fetchPage(String real, Map<String, String> headers) throws Exception {
        if (!shrinkable(real)) return download(real, headers);
        String small = proxied(real);
        java.util.concurrent.ExecutorCompletionService<byte[]> cs = new java.util.concurrent.ExecutorCompletionService<>(RACE);
        java.util.concurrent.Future<byte[]> proxy = cs.submit(() -> download(small, Collections.emptyMap()));
        java.util.concurrent.Future<byte[]> direct = null;
        try {
            java.util.concurrent.Future<byte[]> done = cs.poll(PROXY_HEDGE_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (done != null) {
                try {
                    return done.get();
                } catch (java.util.concurrent.ExecutionException proxyFailed) {
                    return download(real, headers);
                }
            }
            direct = cs.submit(() -> download(real, headers));
            Exception last = null;
            for (int i = 0; i < 2; i++) {
                java.util.concurrent.Future<byte[]> f = cs.take();
                try {
                    return f.get();
                } catch (java.util.concurrent.ExecutionException failed) {
                    last = failed.getCause() instanceof Exception ? (Exception) failed.getCause() : failed;
                }
            }
            throw last;
        } finally {
            proxy.cancel(true);
            if (direct != null) direct.cancel(true);
        }
    }

    private static byte[] race(String url, String real, Map<String, String> headers) throws Exception {
        java.util.concurrent.ExecutorCompletionService<byte[]> cs = new java.util.concurrent.ExecutorCompletionService<>(RACE);
        java.util.concurrent.Future<byte[]> first = cs.submit(() -> fetchPage(real, headers));
        java.util.concurrent.Future<byte[]> done = cs.poll(SLOW_SERVER_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        if (done != null) {
            try {
                return done.get();
            } catch (java.util.concurrent.ExecutionException failed) {
                String other = com.mancat.engine.source.Pages.alternate(url);
                if (other == null || other.equals(real)) throw failed.getCause() instanceof Exception ? (Exception) failed.getCause() : failed;
                SWITCHED.set(true);
                return fetchPage(other, headers);
            }
        }
        String other = com.mancat.engine.source.Pages.alternate(url);
        if (other == null || other.equals(real)) {
            try {
                return first.get();
            } catch (java.util.concurrent.ExecutionException failed) {
                throw failed.getCause() instanceof Exception ? (Exception) failed.getCause() : failed;
            }
        }
        java.util.concurrent.Future<byte[]> second = cs.submit(() -> fetchPage(other, headers));
        Exception last = null;
        for (int i = 0; i < 2; i++) {
            java.util.concurrent.Future<byte[]> f = cs.take();
            try {
                byte[] body = f.get();
                SWITCHED.set(f == second);
                (f == second ? first : second).cancel(true);
                return body;
            } catch (java.util.concurrent.ExecutionException failed) {
                last = failed.getCause() instanceof Exception ? (Exception) failed.getCause() : failed;
            }
        }
        throw last;
    }
    private static volatile long chapterAt;

    static byte[] shared(android.content.Context c, String url, Map<String, String> headers) throws Exception {
        byte[] hit = PageCache.get(c, url);
        CACHED.set(hit != null);
        RESOLVE_MS.set(-1L);
        SWITCHED.set(false);
        if (hit != null) return hit;
        java.util.concurrent.FutureTask<byte[]> mine = new java.util.concurrent.FutureTask<>(() -> {
            long r0 = android.os.SystemClock.uptimeMillis();
            String real = com.mancat.engine.source.Pages.resolve(url);
            RESOLVE_MS.set(android.os.SystemClock.uptimeMillis() - r0);
            SWITCHED.set(false);
            byte[] body;
            com.mancat.app.Data.pageStarted();
            try {
                body = race(url, real, headers);
            } finally {
                com.mancat.app.Data.pageEnded();
            }
            PageCache.put(c, url, body);
            return body;
        });
        java.util.concurrent.FutureTask<byte[]> f = FLIGHT.putIfAbsent(url, mine);
        if (f == null) {
            f = mine;
            try {
                mine.run();
            } finally {
                FLIGHT.remove(url);
            }
        }
        try {
            return f.get();
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            throw cause instanceof Exception ? (Exception) cause : e;
        }
    }

    private void prefetchFrom(int from) {
        Finder.Option o = option;
        if (o == null) return;
        MangaSource src = o.engine();
        int token = loadToken;
        int ahead = com.mancat.app.Data.saving() ? 3 : AHEAD_PAGES;
        for (int i = Math.max(0, from); i < Math.min(pages.size(), from + ahead * 2); i++) {
            String url = pages.get(i);
            if (!resolving.add(url)) continue;
            RESOLVE.execute(() -> {
                if (token != loadToken || isFinishing()) {
                    resolving.remove(url);
                    return;
                }
                try {
                    com.mancat.engine.source.Pages.resolve(url);
                } catch (Exception e) {
                    resolving.remove(url);
                }
            });
        }
        java.util.concurrent.CountDownLatch lead = null;
        for (int i = Math.max(0, from); i < Math.min(pages.size(), from + ahead); i++) {
            String url = pages.get(i);
            if (!queued.add(url)) continue;
            Map<String, String> headers = src == null ? Collections.emptyMap() : src.imageHeaders(url);
            int rank = i - Math.max(0, from);
            if (rank == 0) lead = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch first = lead;
            Runnable job = () -> {
                if (token != loadToken || isFinishing()) {
                    queued.remove(url);
                    if (rank == 0) first.countDown();
                    return;
                }
                if (rank > 0 && first != null) try {
                    first.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                try {
                    measure(url, bytes(url, headers));
                    main.post(() -> {
                        if (token == loadToken) sizeRows(url);
                        if (token == loadToken && decodeFrom >= 0) decodeAhead(decodeFrom);
                    });
                } catch (Exception e) {
                    queued.remove(url);
                } finally {
                    if (rank == 0) first.countDown();
                }
            };
            if (com.mancat.app.Data.queued()) ranked().execute(new Ranked(rank, job));
            else AHEAD.execute(job);
        }
    }

    private int decodeFrom = -1;

    private void sizeRows(String url) {
        if (paged || list == null) return;
        float a = aspect(url);
        if (a <= 0) return;
        for (int k = 0; k < list.getChildCount(); k++) {
            View c = list.getChildAt(k);
            if (c instanceof PageView && url.equals(((PageView) c).url()) && !((PageView) c).hasImage()) ((PageView) c).bind(url, a);
        }
    }

    private void decodeAhead(int from) {
        decodeFrom = from;
        Finder.Option o = option;
        if (o == null) return;
        MangaSource src = o.engine();
        int token = loadToken;
        for (int i = from; i < Math.min(pages.size(), from + DECODE_PAGES); i++) {
            String url = pages.get(i);
            Tiles ready = MEMORY.get(url);
            if (ready != null && translateOn) enqueueSpots(url, ready, false);
            if (ready != null || !PageCache.has(this, url) || !decoding.add(url)) continue;
            Map<String, String> headers = src == null ? Collections.emptyMap() : src.imageHeaders(url);
            DECODE.execute(() -> {
                try {
                    if (token != loadToken) return;
                    Tiles t = Tiles.decode(bytes(url, headers), width);
                    MEMORY.put(url, t);
                    main.post(() -> {
                        enqueueSpots(url, t, false);
                        ViewGroup host = paged ? flip : list;
                        for (int k = 0; k < host.getChildCount(); k++) {
                            View c = host.getChildAt(k);
                            if (c instanceof PageView && url.equals(((PageView) c).url()) && !((PageView) c).hasImage()) ((PageView) c).show(t);
                        }
                    });
                } catch (Throwable ignored) {
                } finally {
                    decoding.remove(url);
                }
            });
        }
    }

    private int statusBar() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : Ui.dp(this, 24);
    }

    static final class PageCache {
        private static final long LIMIT = 400L * 1024 * 1024;
        private static long checked;

        private PageCache() {
        }

        private static File dir(Context c) {
            File d = new File(c.getCacheDir(), "pages");
            d.mkdirs();
            return d;
        }

        private static String name(String url) {
            try {
                byte[] h = java.security.MessageDigest.getInstance("SHA-1").digest(url.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                StringBuilder b = new StringBuilder();
                for (byte x : h) b.append(String.format("%02x", x));
                return b.toString();
            } catch (Exception e) {
                return Integer.toHexString(url.hashCode());
            }
        }

        static boolean has(Context c, String url) {
            return new File(dir(c), name(url)).exists();
        }

        static byte[] get(Context c, String url) {
            File f = new File(dir(c), name(url));
            if (!f.exists()) return null;
            try {
                f.setLastModified(System.currentTimeMillis());
                return java.nio.file.Files.readAllBytes(f.toPath());
            } catch (Exception e) {
                return null;
            }
        }

        static void put(Context c, String url, byte[] data) {
            File d = dir(c);
            try {
                File tmp = new File(d, name(url) + ".tmp");
                java.nio.file.Files.write(tmp.toPath(), data);
                tmp.renameTo(new File(d, name(url)));
            } catch (Exception ignored) {
            }
            long now = System.currentTimeMillis();
            if (now - checked < 60000) return;
            checked = now;
            File[] all = d.listFiles();
            if (all == null) return;
            long total = 0;
            for (File f : all) total += f.length();
            if (total <= LIMIT) return;
            java.util.Arrays.sort(all, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
            for (File f : all) {
                if (total <= LIMIT * 3 / 4) break;
                total -= f.length();
                f.delete();
            }
        }
    }
}
