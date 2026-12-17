package com.mancat.ui;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mancat.R;
import com.mancat.api.Api;
import com.mancat.api.Show;
import com.mancat.app.App;
import com.mancat.app.Library;
import com.mancat.image.Images;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {

    static final ExecutorService IO = Executors.newFixedThreadPool(3, com.mancat.app.Pools.low("home-io"));
    private static final ExecutorService FIRST = Executors.newFixedThreadPool(2, com.mancat.app.Pools.low("home-first"));
    private static final ExecutorService DISCOVER = Executors.newSingleThreadExecutor(com.mancat.app.Pools.low("discover"));
    private static final ExecutorService DISCOVER_REST = Executors.newCachedThreadPool(com.mancat.app.Pools.low("discover-rest"));
    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private FrameLayout page;
    private List<Show> shows;
    private List<Show> all;
    private List<Show> watching = new ArrayList<>();
    private List<Show> recs = new ArrayList<>();
    private List<Show> liked;
    private List<Show> hidden;
    private List<Show> hiddenAlike;
    private boolean secretOpen;
    private boolean tv;
    private int tab;
    private final List<ImageView> navIcons = new ArrayList<>();
    private View navBar;
    private boolean navHidden;
    private int navLastY;
    private int navTravel;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        restored = state != null;
        if (restored) introSound = false;
        tv = false;
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        page = new FrameLayout(this);
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
        if (!tv) {
            navBar = nav();
            root.addView(navBar, new FrameLayout.LayoutParams(-1, Ui.dp(this, 64), Gravity.BOTTOM));
        }
        setContentView(root);
        load();
        askUpdate();
    }

    private void askUpdate() {
        if (restored) return;
        IO.execute(() -> {
            com.mancat.app.Updates.Release r = com.mancat.app.Updates.pending(this);
            if (r != null) main.post(() -> {
                if (!isFinishing() && !isDestroyed()) updateDialog(r);
            });
        });
    }

    private void updateDialog(com.mancat.app.Updates.Release r) {
        android.app.Dialog d = new android.app.Dialog(this);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.round(this, 0xFF1C1C1C, 14));
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 18), Ui.dp(this, 20), Ui.dp(this, 12));
        TextView h = Ui.text(this, 18, 700, Ui.WHITE);
        h.setText(com.mancat.app.L.f("Mancat %s is out", r.version));
        box.addView(h);
        if (!r.notes.isEmpty()) {
            ScrollView sv = new ScrollView(this);
            TextView body = Ui.text(this, 14, 400, 0xFFD0D0D0);
            body.setText(r.notes);
            body.setLineSpacing(Ui.dp(this, 3), 1f);
            sv.addView(body);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
            bl.topMargin = Ui.dp(this, 12);
            box.addView(sv, bl);
            int max = (int) (getResources().getDisplayMetrics().heightPixels * 0.5f);
            sv.post(() -> {
                if (sv.getHeight() > max) sv.setLayoutParams(new LinearLayout.LayoutParams(-1, max) {{ topMargin = Ui.dp(MainActivity.this, 12); }});
            });
        }
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView later = Ui.text(this, 15, 600, Ui.DIM);
        later.setText(com.mancat.app.L.t("Close"));
        later.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        later.setOnClickListener(v -> d.dismiss());
        TextView get = Ui.text(this, 15, 700, 0xFF4CC2FF);
        get.setText(com.mancat.app.L.t("Update"));
        get.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12));
        get.setOnClickListener(v -> {
            d.dismiss();
            try {
                startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(r.url)));
            } catch (Exception ignored) {
            }
        });
        row.addView(later);
        row.addView(get);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
        rl.topMargin = Ui.dp(this, 8);
        box.addView(row, rl);
        d.setContentView(box);
        d.setCancelable(false);
        d.setCanceledOnTouchOutside(false);
        d.setOnDismissListener(x -> com.mancat.app.Updates.later(this, r));
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            w.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.9f), android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        d.show();
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        String q = intent.getStringExtra("query");
        String g = intent.getStringExtra("genre");
        if ((g == null || g.isEmpty()) && (q == null || q.isEmpty())) return;
        backSeries = intent.getIntExtra("from", 0);
        backTab = tab;
        discoverGenre = q != null && !q.isEmpty() ? "" : g;
        discoverSort = "";
        discoverQuery = q != null && !q.isEmpty() ? q : "";
        discoverCommit = discoverQuery;
        tabKeys.remove(1);
        tabViews.remove(1);
        tab = 1;
        showNav(true);
        for (int k = 0; k < navIcons.size(); k++) {
            navIcons.get(k).setImageTintList(android.content.res.ColorStateList.valueOf(k == tab ? Ui.WHITE : 0xFF8C8C8C));
            navIcons.get(k).setBackground(k == tab ? Ui.round(this, 0x1CFFFFFF, 8) : null);
        }
        if (shows != null) render();
    }

    @Override
    protected void onDestroy() {
        if (netBack != null) {
            try {
                getSystemService(android.net.ConnectivityManager.class).unregisterNetworkCallback(netBack);
            } catch (RuntimeException ignored) {
            }
            netBack = null;
        }
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        super.onPause();
        com.mancat.local.Catalog.away(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        com.mancat.local.Catalog.away(false);
        launching = false;
        com.mancat.app.Sources.refreshIfStale();
        if (!listWarm) {
            listWarm = true;
            getWindow().getDecorView().postDelayed(() -> android.os.Looper.myQueue().addIdleHandler(() -> {
                if (!isFinishing()) new android.widget.ListView(this);
                return false;
            }), 2500);
        }
    }

    private static boolean listWarm;

    private boolean launching;

    @Override
    public void startActivityForResult(android.content.Intent intent, int requestCode, android.os.Bundle options) {
        launching = true;
        super.startActivityForResult(intent, requestCode, options);
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        boolean own = launching;
        launching = false;
        if (own || !secretOpen) return;
        secretOpen = false;
        tabKeys.remove(2);
        if (tab == 2 && shows != null) render();
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        if (SettingsActivity.takeRefilter()) {
            syncHistory();
            if (all != null) shows = visible(all);
        }
        loadLocal();
        if (shows != null) render();
        if (moreKey != null) loadMore();
    }

    private Intro intro;
    private boolean introSound = true;
    private boolean restored;

    private void showIntro() {
        if (intro != null) return;
        page.removeAllViews();
        intro = new Intro(this, introSound);
        introSound = false;
        root.addView(intro, new FrameLayout.LayoutParams(-1, -1));
    }

    private void hideIntro() {
        if (intro == null) return;
        Intro i = intro;
        intro = null;
        i.leave(() -> root.removeView(i));
    }

    private boolean offlineShown;
    private android.net.ConnectivityManager.NetworkCallback netBack;

    private boolean online() {
        android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
        android.net.NetworkCapabilities caps = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
        return caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    private boolean hasDownloads() {
        return false;
    }

    private void failed() {
        if (hasDownloads()) offline();
        else message(com.mancat.app.L.t("Can't connect"), true);
    }

    private void offline() {
        hideIntro();
        offlineShown = true;
        page.removeAllViews();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(Ui.dp(this, 32), 0, Ui.dp(this, 32), 0);
        android.widget.ImageView icon = Ui.icon(this, R.drawable.ic_download, 56, 0x80FFFFFF);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(this, 72), Ui.dp(this, 72));
        il.bottomMargin = Ui.dp(this, 18);
        box.addView(icon, il);
        TextView t = Ui.text(this, 18, 600, Ui.WHITE);
        t.setText(com.mancat.app.L.t("Offline mode"));
        t.setGravity(Gravity.CENTER);
        box.addView(t, new LinearLayout.LayoutParams(-2, -2));
        TextView hint = Ui.text(this, 14, 400, Ui.DIM);
        hint.setText(com.mancat.app.L.t("No internet. You can only read chapters you downloaded."));
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-2, -2);
        hl.topMargin = Ui.dp(this, 6);
        box.addView(hint, hl);
        Ui.Button open = new Ui.Button(this, com.mancat.app.L.t("Downloads"), R.drawable.ic_download, true, tv);
        open.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0);
        LinearLayout.LayoutParams ol = new LinearLayout.LayoutParams(-2, Ui.dp(this, 44));
        ol.topMargin = Ui.dp(this, 22);
        box.addView(open, ol);
        Ui.Button retry = new Ui.Button(this, com.mancat.app.L.t("Try again"), R.drawable.ic_rotate_cw, false, tv);
        retry.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-2, Ui.dp(this, 44));
        rl.topMargin = Ui.dp(this, 10);
        box.addView(retry, rl);
        retry.setOnClickListener(v -> load());
        open.post(open::requestFocus);
        page.addView(box, new FrameLayout.LayoutParams(-1, -1));
        watchNetwork();
    }

    private void watchNetwork() {
        if (netBack != null) return;
        android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
        if (cm == null) return;
        netBack = new android.net.ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(android.net.Network n) {
                main.post(() -> {
                    if (offlineShown && !isFinishing()) load();
                });
            }
        };
        try {
            cm.registerDefaultNetworkCallback(netBack);
        } catch (RuntimeException e) {
            netBack = null;
        }
    }

    private void load() {
        offlineShown = false;
        if (!online() && hasDownloads()) {
            offline();
            return;
        }
        if (!restored) showIntro();
        restored = false;
        main.postDelayed(() -> {
            if (intro != null && !isFinishing()) failed();
        }, 20000);
        FIRST.execute(() -> {
            try {
                List<Show> list = App.api().home();
                for (Show s : list) SeriesActivity.PREVIEW.put(s.id, s);
                List<Show> hid = App.api().hidden();
                for (Show s : hid) SeriesActivity.PREVIEW.putIfAbsent(s.id, s);
                hiddenShows = hid;
                if (hid.isEmpty() || !App.api().hiddenReal()) main.postDelayed(this::retryHidden, 3000);
                if (App.api().homePartial) App.api().whenHomeReady(this::refreshHome);
                main.post(() -> {
                    all = list;
                    shows = visible(list);
                    render();
                    loadLocal();
                });
            } catch (Exception e) {
                main.post(this::failed);
            }
        });
    }

    private void refreshHome() {
        try {
            List<Show> list = App.api().home();
            for (Show s : list) SeriesActivity.PREVIEW.put(s.id, s);
            main.post(() -> {
                if (isFinishing()) return;
                if (sameShows(all, list)) {
                    com.mancat.app.AppLog.add("home: same list, not redrawn");
                    return;
                }
                all = list;
                shows = visible(list);
                render();
            });
        } catch (Exception ignored) {
        }
    }

    private static boolean sameShows(List<Show> x, List<Show> y) {
        if (x == null || y == null || x.size() != y.size()) return false;
        for (int i = 0; i < x.size(); i++) {
            Show p = x.get(i);
            Show q = y.get(i);
            if (p.id != q.id || !java.util.Objects.equals(p.art(), q.art()) || !java.util.Objects.equals(p.title, q.title)) return false;
        }
        return true;
    }

    private int localVersion = -1;

    private volatile List<Show> hiddenShows = new ArrayList<>();
    private List<Object[]> moreRows;
    private int hiddenTries;

    private void retryHidden() {
        if (isFinishing() || hiddenTries++ > 26) return;
        IO.execute(() -> {
            List<Show> hid = App.api().hidden();
            main.post(() -> {
                if (isFinishing()) return;
                if (hid.isEmpty() || !App.api().hiddenReal()) {
                    if (hiddenShows.isEmpty() && !hid.isEmpty()) {
                        hiddenShows = hid;
                        tabKeys.remove(0);
                        tabViews.remove(0);
                        if (tab == 0) render();
                    }
                    main.postDelayed(this::retryHidden, hiddenTries < 20 ? 3000 : 15000);
                    return;
                }
                for (Show s : hid) SeriesActivity.PREVIEW.putIfAbsent(s.id, s);
                List<Show> merged = new ArrayList<>(hiddenShows);
                java.util.Set<Integer> had = new java.util.HashSet<>();
                for (Show s : merged) had.add(s.id);
                for (Show s : hid) if (had.add(s.id)) merged.add(s);
                hiddenShows = merged;
                tabKeys.remove(0);
                tabViews.remove(0);
                if (tab == 0) render();
            });
        });
    }
    private String moreKey;

    private int moreTries;


    private static List<Show> mix(List<Show> r, String key, java.util.Set<String> leads) {
        List<Show> out = new ArrayList<>(r);
        java.util.Collections.shuffle(out, new java.util.Random(slot() * 31 + key.hashCode()));
        for (int i = 0; i < out.size(); i++) {
            String id = String.valueOf(out.get(i).id);
            if (leads.contains(id)) continue;
            if (i > 0) out.add(0, out.remove(i));
            break;
        }
        for (int i = 0; i < Math.min(3, out.size()); i++) leads.add(String.valueOf(out.get(i).id));
        return out;
    }

    private static List<Integer> idList(String s) {
        List<Integer> out = new ArrayList<>();
        for (String p : s.split(",")) {
            try {
                if (!p.isEmpty()) out.add(Integer.parseInt(p));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    private static String idText(List<Integer> ids) {
        StringBuilder b = new StringBuilder();
        for (int id : ids) {
            if (b.length() > 0) b.append(',');
            b.append(id);
        }
        return b.toString();
    }

    private static List<Show> dailyHeroes(List<Show> pool) {
        java.util.Map<Integer, Show> byId = new java.util.LinkedHashMap<>();
        for (Show s : pool) if (s.logo != null) byId.putIfAbsent(s.id, s);
        long today = java.time.LocalDate.now().toEpochDay();
        String[] saved = App.prefs().heroPick().split("\\|", -1);
        long day = -1;
        try {
            day = Long.parseLong(saved[0]);
        } catch (NumberFormatException ignored) {
        }
        List<Integer> kept = saved.length > 1 ? idList(saved[1]) : new ArrayList<>();
        List<Integer> prev = saved.length > 2 ? idList(saved[2]) : new ArrayList<>();
        if (day != today) {
            prev = kept;
            kept = new ArrayList<>();
        }
        List<Integer> pick = new ArrayList<>();
        for (int id : kept) if (byId.containsKey(id) && pick.size() < 7) pick.add(id);
        List<Integer> rest = new ArrayList<>(byId.keySet());
        java.util.Collections.shuffle(rest, new java.util.Random(today));
        for (int id : rest) if (pick.size() < 7 && !prev.contains(id) && !pick.contains(id)) pick.add(id);
        for (int id : rest) if (pick.size() < 7 && !pick.contains(id)) pick.add(id);
        if (App.api().hiddenReal() && !pick.equals(kept)) App.prefs().setHeroPick(today + "|" + idText(pick) + "|" + idText(prev));
        List<Show> out = new ArrayList<>();
        for (int id : pick) out.add(byId.get(id));
        return out;
    }

    private static long slot() {
        return System.currentTimeMillis() / (3 * 3600000L);
    }

    private static java.util.function.Function<java.util.Set<Integer>, List<Show>> pages(String genre, String sort, List<Integer> seeds) {
        int[] page = {1};
        return skip -> {
            try {
                page[0]++;
                com.mancat.api.Api.Page p = App.api().browse(page[0], "", genre, sort);
                List<Show> got = fresh(visible(p.shows), seeds);
                got.removeIf(x -> skip.contains(x.id));
                return p.next || !got.isEmpty() ? got : null;
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        };
    }

    private static List<Show> pool(String genre, String sort) throws Exception {
        return App.api().browse(1, "", genre, sort).shows;
    }

    private static final String[][] GENERAL = {{"Trending this week", "", ""}, {"New releases", "", "new"}, {"Popular manhwa", "Manhwa", "popular"}, {"Popular manga", "Manga", "popular"}};

    private static final String[] CATEGORIES = {"Action", "Romance", "Fantasy", "Comedy", "Isekai", "Ecchi", "Drama", "Mystery", "Horror", "Slice of Life"};

    void refreshForYou() {
        moreKey = null;
        loadMore();
    }

    private void loadMore() {
        List<Integer> seeds = new ArrayList<>();
        for (com.mancat.app.History.Item h : com.mancat.app.History.all()) if (!seeds.contains(h.show) && seeds.size() < 10) seeds.add(h.show);
        for (int f : com.mancat.app.Signals.top(8)) if (!seeds.contains(f) && seeds.size() < 16) seeds.add(f);
        for (int f : Library.followIds()) if (!seeds.contains(f) && seeds.size() < 21) seeds.add(f);
        List<Integer> sortedSeeds = new ArrayList<>(seeds);
        java.util.Collections.sort(sortedSeeds);
        String k = sortedSeeds + "|" + App.prefs().mature() + "|" + slot() + "|" + App.prefs().tasteList(true) + App.prefs().tasteList(false);
        if (k.equals(moreKey)) return;
        moreKey = k;
        List<Object[]> personal = new ArrayList<>();
        List<Object[]> general = new ArrayList<>();
        java.util.Set<String> topGenres = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
        List<Object[]> before = moreRows != null ? new ArrayList<>(moreRows) : new ArrayList<>();
        java.util.concurrent.atomic.AtomicInteger left = new java.util.concurrent.atomic.AtomicInteger(2);
        Runnable push = () -> {
            List<Object[]> all = new ArrayList<>();
            synchronized (personal) {
                all.addAll(personal);
            }
            synchronized (general) {
                for (Object[] r : general) if (r.length < 4 || !topGenres.contains((String) r[3])) all.add(r);
            }
            if (left.get() > 0) {
                java.util.Set<Object> titles = new java.util.HashSet<>();
                for (Object[] r : all) titles.add(r[0]);
                for (int i = 0; i < before.size(); i++) {
                    Object[] r = before.get(i);
                    if (titles.add(r[0])) all.add(Math.min(i, all.size()), r);
                }
            }
            pushMore(all);
        };
        Runnable finish = () -> {
            if (left.decrementAndGet() > 0) return;
            push.run();
            int n;
            synchronized (personal) {
                n = personal.size();
            }
            synchronized (general) {
                n += general.size();
            }
            if (n == 0) main.post(() -> {
                if (isFinishing()) return;
                moreKey = null;
                if (moreTries++ < 5) main.postDelayed(this::loadMore, 20000);
            });
        };
        java.util.function.BiConsumer<List<Object[]>, Object[]> add = (list, row) -> {
            if (((List<?>) row[1]).isEmpty()) return;
            synchronized (list) {
                list.add(row);
            }
            push.run();
        };
        java.util.Set<String> leads = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
        IO.execute(() -> {
            try {
                List<String[]> warm = new ArrayList<>();
                for (String[] g : GENERAL) warm.add(new String[]{g[1], g[2]});
                for (String g : CATEGORIES) warm.add(new String[]{g, ""});
                App.api().warmBrowse(warm);
                for (String[] g : GENERAL) {
                    try {
                        List<Show> r = fresh(visible(App.api().browse(1, "", g[1], g[2]).shows), seeds);
                        add.accept(general, new Object[]{com.mancat.app.L.t(g[0]), head(r, 20), true, null, r, pages(g[1], g[2], seeds)});
                    } catch (Exception ignored) {
                    }
                }
                try {
                    List<Show> r = fresh(visible(pool("", "mdnew")), seeds);
                    List<Show> m = mix(r, "mdnew", leads);
                    add.accept(general, new Object[]{com.mancat.app.L.t("Fresh finds"), head(m, 20), true, null, m, pages("", "mdnew", seeds)});
                } catch (Exception ignored) {
                }
                for (String g : CATEGORIES) {
                    try {
                        List<Show> r = fresh(visible(pool(g, "")), seeds);
                        List<Show> m = mix(r, g, leads);
                        add.accept(general, new Object[]{com.mancat.api.Genres.tr(g), head(m, 20), true, g, m, pages(g, "", seeds)});
                    } catch (Exception ignored) {
                    }
                }
            } finally {
                finish.run();
            }
        });
        IO.execute(() -> {
            try {
                Object[] quick = null;
                List<String> knownTaste = App.api().taste();
                main.post(() -> {
                    if (phone != null) phone.setTaste(knownTaste);
                });
                try {
                    List<Show> last = fresh(visible(App.api().recommendLast()), seeds);
                    if (!last.isEmpty()) {
                        quick = new Object[]{com.mancat.app.L.t("For you"), head(last, 20), false, null, new ArrayList<>(last), null, true};
                        add.accept(personal, quick);
                    }
                } catch (Exception ignored) {
                }
                Object[] stale = quick;
                try {
                    List<Integer> start = new ArrayList<>(seeds);
                    if (start.isEmpty()) for (Show s : visible(pool("", ""))) if (start.size() < 12) start.add(s.id);
                    java.util.Set<Integer> cold = com.mancat.app.Signals.cold();
                    List<Show> forYou = fresh(visible(App.api().recommend(start)), seeds);
                    forYou.removeIf(x -> cold.contains(x.id));
                    java.util.function.Function<java.util.Set<Integer>, List<Show>> pager = skip -> {
                        try {
                            boolean[] more = {false};
                            java.util.Set<Integer> avoid = new java.util.HashSet<>(skip);
                            avoid.addAll(cold);
                            List<Show> got = fresh(visible(App.api().recommendPage(start, avoid, more)), seeds);
                            got.removeIf(x -> cold.contains(x.id));
                            return more[0] || !got.isEmpty() ? got : null;
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    };
                    List<String> taste = App.api().taste();
                    main.post(() -> {
                        if (phone != null) phone.setTaste(taste);
                    });
                    synchronized (personal) {
                        if (stale != null) personal.remove(stale);
                    }
                    add.accept(personal, new Object[]{com.mancat.app.L.t("For you"), head(forYou, 20), false, null, new ArrayList<>(forYou), pager, true});
                } catch (Exception ignored) {
                }
                List<Show> mine = new ArrayList<>();
                if (!seeds.isEmpty()) try {
                    mine = App.api().shows(seeds);
                } catch (Exception ignored) {
                }
                java.util.Map<String, Integer> count = new java.util.HashMap<>();
                for (Show s : mine) for (String g : s.genres) count.merge(g, 1, Integer::sum);
                List<String> top = new ArrayList<>(count.keySet());
                java.util.Collections.sort(top, (x, y) -> count.get(y) - count.get(x));
                for (String g : top.subList(0, Math.min(3, top.size()))) {
                    if (count.get(g) < 2) break;
                    try {
                        List<Show> r = fresh(visible(App.api().browse(1, "", g, "").shows), seeds);
                        topGenres.add(g);
                        List<Show> m = mix(r, g, leads);
                        add.accept(personal, new Object[]{com.mancat.api.Genres.tr(g), head(m, 20), false, null, m, pages(g, "", seeds)});
                    } catch (Exception ignored) {
                    }
                }
            } finally {
                finish.run();
            }
        });
    }

    private volatile List<Object[]> nextMore;
    private final Runnable flushMore = this::flushMore;

    private void flushMore() {
        List<Object[]> snap = nextMore;
        if (snap == null || isFinishing()) return;
        nextMore = null;
        moreRows = snap;
        if (phone != null) phone.updateMore(snap);
    }

    private void pushMore(List<Object[]> rows) {
        List<Object[]> snap = new ArrayList<>();
        for (Object[] r : rows) if (!((List<?>) r[1]).isEmpty()) snap.add(r);
        if (snap.isEmpty()) return;
        nextMore = snap;
        main.post(() -> {
            main.removeCallbacks(flushMore);
            main.postDelayed(flushMore, moreRows == null ? 600 : 300);
        });
    }

    private static List<Show> fresh(List<Show> list, List<Integer> seen) {
        List<Show> out = new ArrayList<>();
        for (Show s : list) if (!seen.contains(s.id)) {
            SeriesActivity.PREVIEW.putIfAbsent(s.id, s);
            out.add(s);
        }
        return out;
    }

    private void loadLocal() {
        int ver = ((Library.version() * 31 + com.mancat.app.History.all().size()) * 31 + App.prefs().watched().size() * 7 + App.prefs().follows().hashCode()) * 31 + App.prefs().secrets().hashCode() + (App.prefs().mature() ? 7919 : 0);
        if (localVersion == ver) return;
        localVersion = ver;
        List<Integer> watched = App.prefs().watched();
        IO.execute(() -> {
            try {
                List<Show> rs = App.api().popular();
                for (Show s : rs) SeriesActivity.PREVIEW.putIfAbsent(s.id, s);
                main.post(() -> {
                    if (isFinishing()) return;
                    recs = rs;
                    if (shows != null) render();
                });
            } catch (Exception ignored) {
            }
        });
        IO.execute(() -> {
            try {
                List<Show> mine = new ArrayList<>();
                if (!watched.isEmpty()) {
                    for (Show s : App.api().shows(watched.size() > 20 ? watched.subList(0, 20) : watched)) {
                        SeriesActivity.PREVIEW.put(s.id, s);
                        int p = App.prefs().progress(s.id);
                        int count = s.total > 0 ? s.total : s.aired;
                        if (count <= 0 || p < count) mine.add(s);
                    }
                }
                List<Show> fav = ordered(Library.followIds());
                List<Show> sec = ordered(Library.secretIds());
                main.post(() -> {
                    if (isFinishing()) return;
                    liked = fav;
                    hidden = sec;
                    watching = mine;
                    if (shows != null) render();
                    main.removeCallbacks(lateAlike);
                    main.postDelayed(lateAlike, 90000);
                });
            } catch (Exception ignored) {
                localVersion = -1;
            }
        });
    }

    private final Runnable lateAlike = this::loadSecretAlike;
    private String alikeKey;
    private boolean alikeBusy;

    private void loadSecretAlike() {
        List<Integer> secretIds = new ArrayList<>(Library.secretIds());
        String key = secretIds + "|" + Library.version() + "|" + App.prefs().mature();
        if (alikeBusy || key.equals(alikeKey)) return;
        main.removeCallbacks(lateAlike);
        if (secretIds.isEmpty()) {
            alikeKey = key;
            hiddenAlike = new ArrayList<>();
            return;
        }
        alikeBusy = true;
        IO.execute(() -> {
            List<Show> alike = new ArrayList<>();
            boolean ok = false;
            try {
                java.util.Map<Integer, Integer> reads = new java.util.HashMap<>();
                for (com.mancat.app.History.Item h : com.mancat.app.History.all()) {
                    int n = Library.readCount(h.show);
                    if (n > 0) reads.put(h.show, n);
                }
                for (int id : secretIds) {
                    int n = Library.readCount(id);
                    if (n > 0) reads.put(id, n);
                }
                for (Show s : App.api().secretAlike(secretIds, reads)) {
                    if (Library.secret(s.id) || Library.follows(s.id)) continue;
                    SeriesActivity.PREVIEW.put(s.id, s);
                    alike.add(s);
                    if (alike.size() >= 42) break;
                }
                ok = true;
            } catch (Exception ignored) {
            }
            boolean done = ok;
            main.post(() -> {
                alikeBusy = false;
                if (isFinishing() || !done) return;
                alikeKey = key;
                hiddenAlike = alike;
                if (secretOpen && tab == 2) {
                    tabKeys.remove(2);
                    render();
                }
            });
        });
    }

    private List<Show> ordered(List<Integer> ids) throws java.io.IOException {
        List<Show> out = new ArrayList<>();
        if (ids.isEmpty()) return out;
        List<Integer> recent = new ArrayList<>(ids);
        java.util.Collections.reverse(recent);
        List<Show> got = App.api().shows(recent);
        for (int id : recent) for (Show s : got) if (s.id == id) {
            SeriesActivity.PREVIEW.put(s.id, s);
            out.add(s);
            break;
        }
        return out;
    }

    private void message(String text, boolean retry) {
        if (retry) hideIntro();
        page.removeAllViews();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(Ui.dp(this, 32), 0, Ui.dp(this, 32), 0);
        if (retry) {
            android.widget.ImageView cat = new android.widget.ImageView(this);
            cat.setImageResource(R.drawable.ic_cat_loader);
            cat.setAlpha(0.5f);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(Ui.dp(this, 72), Ui.dp(this, 72));
            cl.bottomMargin = Ui.dp(this, 18);
            box.addView(cat, cl);
        }
        TextView t = Ui.text(this, retry ? 18 : 15, retry ? 600 : 400, retry ? Ui.WHITE : Ui.DIM);
        t.setText(text);
        t.setGravity(Gravity.CENTER);
        box.addView(t, new LinearLayout.LayoutParams(-2, -2));
        if (retry) {
            TextView hint = Ui.text(this, 14, 400, Ui.DIM);
            hint.setText(com.mancat.app.L.t("Check your internet connection and try again."));
            hint.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-2, -2);
            hl.topMargin = Ui.dp(this, 6);
            box.addView(hint, hl);
        }
        if (retry) {
            Ui.Button b = new Ui.Button(this, com.mancat.app.L.t("Try again"), R.drawable.ic_rotate_cw, true, tv);
            b.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 44));
            lp.topMargin = Ui.dp(this, 22);
            box.addView(b, lp);
            b.setOnClickListener(v -> load());
            b.post(b::requestFocus);
        }
        page.addView(box, new FrameLayout.LayoutParams(-1, -1));
    }

    private static List<Show> visible(List<Show> list) {
        if (App.prefs().mature()) return list;
        List<Show> out = new ArrayList<>();
        for (Show s : list) if (!s.mature) out.add(s);
        return out;
    }

    private final java.util.Map<Integer, View> tabViews = new java.util.HashMap<>();
    private final java.util.Map<Integer, String> tabKeys = new java.util.HashMap<>();

    private void render() {
        com.mancat.local.Catalog.homeFirst = tab == 0;
        String key = tab + "|" + com.mancat.app.Prefs.coverVersion() + "|" + App.prefs().mature() + (tab == 1 ? "" : "|" + ids(shows));
        String soft = Library.version() + "|" + ids(watching) + "|" + ids(recs) + "|" + com.mancat.app.History.version() + "|" + ids(liked) + "|" + ids(hidden) + "|" + ids(hiddenAlike) + "|" + secretOpen;
        if (tab != 0 && tab != 1 || tv && tab != 1) key += "|" + soft;
        View v = tabViews.get(tab);
        if (tab == 0 && phone != null && v != null && key.equals(tabKeys.get(tab))) {
            if (!soft.equals(softKey)) {
                softKey = soft;
                List<Show> picks = new ArrayList<>(visible(recs));
                String title = com.mancat.app.L.t("Popular");
                if (picks.isEmpty()) for (Show s : shows) if (picks.size() < 12) picks.add(s);
                String pk = title + "|" + ids(picks);
                if (!pk.equals(picksKey)) {
                    picksKey = pk;
                    phone.updatePicks(picks, title);
                }
                String ck = Library.version() + "|" + com.mancat.app.History.version();
                if (!ck.equals(contKey)) {
                    contKey = ck;
                    phone.updateContinue();
                }
            }
            if (page.getChildCount() == 1 && page.getChildAt(0) == v) return;
        }
        if (tab == 0) softKey = soft;
        if (tab == 0 && v != null && !key.equals(tabKeys.get(tab)) && phone != null) phone = null;
        if (v == null || !key.equals(tabKeys.get(tab))) {
            int y = scrollOf(v);
            v = buildTab();
            tabViews.put(tab, v);
            tabKeys.put(tab, key);
            if (y > 0) restoreScroll(findScroll(v), y);
        }
        if (tab != 1) showNav(true);
        if (page.getChildCount() == 1 && page.getChildAt(0) == v) return;
        page.removeAllViews();
        if (v.getParent() != null) ((android.view.ViewGroup) v.getParent()).removeView(v);
        page.addView(v, new FrameLayout.LayoutParams(-1, -1));
        hideIntro();
    }

    private static String ids(List<Show> list) {
        if (list == null) return "-";
        StringBuilder b = new StringBuilder();
        for (Show s : list) b.append(s.id).append(',');
        return Integer.toHexString(b.toString().hashCode()) + ":" + list.size();
    }

    private static void restoreScroll(ScrollView sv, int y) {
        if (sv == null || sv.getChildCount() == 0) return;
        View child = sv.getChildAt(0);
        long until = android.os.SystemClock.uptimeMillis() + 4000;
        boolean[] done = {false};
        View.OnLayoutChangeListener[] hold = new View.OnLayoutChangeListener[1];
        hold[0] = (c, l, t, r, b, ol, ot, or, ob) -> {
            if (done[0]) return;
            if (child.getHeight() - sv.getHeight() >= y) {
                done[0] = true;
                sv.scrollTo(0, y);
                child.removeOnLayoutChangeListener(hold[0]);
            } else if (android.os.SystemClock.uptimeMillis() > until || sv.getScrollY() > 0) {
                done[0] = true;
                child.removeOnLayoutChangeListener(hold[0]);
            }
        };
        child.addOnLayoutChangeListener(hold[0]);
    }

    private static int scrollOf(View v) {
        ScrollView sv = findScroll(v);
        return sv != null ? sv.getScrollY() : 0;
    }

    private static ScrollView findScroll(View v) {
        if (v == null) return null;
        if (v instanceof ScrollView) return (ScrollView) v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                ScrollView r = findScroll(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    private HomePhone phone;

    View tvTabs() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        String[] names = {com.mancat.app.L.t("Home"), com.mancat.app.L.t("Discover"), com.mancat.app.L.t("Library"), com.mancat.app.L.t("History")};
        for (int i = 0; i < names.length; i++) {
            int index = i;
            TextView t = Ui.text(this, 15, 500, i == tab ? Ui.WHITE : 0x8CFFFFFF);
            t.setText(names[i]);
            t.setTag("tab" + i);
            t.setGravity(Gravity.CENTER);
            t.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
            t.setFocusable(true);
            t.setClickable(true);
            t.setOnFocusChangeListener((v, f) -> {
                v.setBackground(f ? Ui.round(this, Ui.WHITE, 17) : null);
                ((TextView) v).setTextColor(f ? Ui.BG : index == tab ? Ui.WHITE : 0x8CFFFFFF);
            });
            t.setOnClickListener(v -> selectTab(index));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Ui.dp(this, 34));
            if (i == 0) lp.setMarginStart(-Ui.dp(this, 14));
            lp.setMarginEnd(Ui.dp(this, 4));
            bar.addView(t, lp);
        }
        return bar;
    }

    private void selectTab(int index) {
        backSeries = 0;
        if (index == tab) return;
        tab = index;
        if (secretOpen) {
            secretOpen = false;
            tabKeys.remove(2);
        }
        if (shows != null) render();
        View t = page.findViewWithTag("tab" + tab);
        if (t != null) t.post(t::requestFocus);
    }

    private int backSeries;
    private int backTab;

    @Override
    public void onBackPressed() {
        if (phone != null && phone.closeSheet()) return;
        if (filterSheet != null && filterSheet.open()) {
            filterSheet.close();
            return;
        }
        if (backSeries != 0 && tab == 1) {
            int id = backSeries;
            int to = backTab;
            backSeries = 0;
            selectTab(to);
            SeriesActivity.open(this, id);
            return;
        }
        if (secretOpen && tab == 2) {
            View v = tabViews.get(2);
            if (v instanceof Pinch) ((Pinch) v).swap();
            else {
                secretOpen = false;
                tabKeys.remove(2);
                render();
            }
            return;
        }
        if (tv && tab != 0) {
            selectTab(0);
            return;
        }
        super.onBackPressed();
    }
    private String softKey;
    private String picksKey;
    private String contKey;

    private View buildTab() {
        if (tab == 0) {
            List<Show> followed = new ArrayList<>();
            for (int id : Library.followIds()) {
                for (Show s : shows) if (s.id == id) followed.add(s);
            }
            List<Show> suggested = visible(recs);
            List<Show> tiles = new ArrayList<>();
            java.util.Set<Integer> tileIds = new java.util.HashSet<>();
            for (Show s : dailyHeroes(visible(hiddenShows))) if (tiles.size() < 7 && tileIds.add(s.id)) tiles.add(s);
            for (Show s : shows) if (s.logo != null && s.hero != null && tiles.size() < 7 && tileIds.add(s.id)) tiles.add(s);
            for (Show s : visible(recs)) if (s.logo != null && s.hero != null && tiles.size() < 7 && tileIds.add(s.id)) tiles.add(s);
            List<Show> cards = new ArrayList<>();
            for (Show s : followed.isEmpty() ? shows : followed) if (s.latest != null) cards.add(s);
            cards = head(cards, 16);
            List<Show> picks = new ArrayList<>(suggested);
            String picksTitle = com.mancat.app.L.t("Popular");
            if (picks.isEmpty()) for (Show s : shows) if (!tiles.contains(s) && picks.size() < 12) picks.add(s);
            List<String> heroUrls = new ArrayList<>();
            for (Show s : tiles) {
                String art = tv ? (s.backdrop == null ? null : Api.img("original", s.backdrop)) : s.hero != null ? s.hero : s.poster == null ? null : Api.img("original", s.poster);
                heroUrls.add(art != null && !s.custom() ? art : s.art());
            }
            com.mancat.image.Images.heroes(heroUrls, getResources().getDisplayMetrics().widthPixels);
            List<Show> fresh = new ArrayList<>();
            for (Show s : shows) if (s.latest != null && !s.latest.upcoming && s.latest.air != null) fresh.add(s);
            java.util.Collections.sort(fresh, (x, y) -> y.latest.air.compareTo(x.latest.air));
            fresh = head(fresh, 16);
            List<Show> softPicks = new ArrayList<>(visible(recs));
            if (softPicks.isEmpty()) for (Show s : shows) if (softPicks.size() < 12) softPicks.add(s);
            picksKey = com.mancat.app.L.t("Popular") + "|" + ids(softPicks);
            contKey = Library.version() + "|" + com.mancat.app.History.version();
            phone = new HomePhone(this, tiles, cards, picks, picksTitle, fresh);
            View built = phone.build(statusBar());
            if (moreRows != null) phone.updateMore(moreRows);
            loadMore();
            return built;
        } else if (tab == 1) {
            return discover();
        } else if (tab == 2) {
            Pinch p = new Pinch(this);
            p.addView(library(), new FrameLayout.LayoutParams(-1, -1));
            return p;
        }
        List<com.mancat.app.History.Item> hist = com.mancat.app.History.all();
        return hist.isEmpty() ? empty(com.mancat.app.L.t("History"), com.mancat.app.L.t("Chapters you read show up here.")) : history(hist);
    }

    private List<Show> current(List<Show> loaded, List<Integer> ids) {
        List<Show> out = new ArrayList<>();
        for (int id : ids) {
            Show hit = null;
            if (loaded != null) for (Show s : loaded) if (s.id == id) hit = s;
            if (hit == null && shows != null) for (Show s : shows) if (s.id == id) hit = s;
            if (hit == null) hit = SeriesActivity.PREVIEW.get(id);
            if (hit != null) out.add(hit);
        }
        java.util.Collections.reverse(out);
        return out;
    }

    private View library() {
        if (secretOpen) {
            List<Show> sec = current(hidden, Library.secretIds());
            String title = com.mancat.app.L.t("Secret likes");
            if (sec.isEmpty() && Library.users(true).isEmpty()) return empty(title, com.mancat.app.L.t("Series you like in secret by holding the heart button show up here."));
            View g = grid(title, sec);
            LinearLayout col = (LinearLayout) ((ScrollView) g).getChildAt(0);
            View people = userRow(true);
            if (people != null) col.addView(people, 1);
            java.util.Set<String> names = new java.util.HashSet<>();
            for (Show s : sec) if (s.title != null) names.add(s.title.trim().toLowerCase(java.util.Locale.ROOT));
            List<Show> alike = new ArrayList<>();
            if (hiddenAlike != null) for (Show s : hiddenAlike) {
                if (Library.secret(s.id) || Library.follows(s.id)) continue;
                if (s.title != null && names.contains(s.title.trim().toLowerCase(java.util.Locale.ROOT))) continue;
                alike.add(s);
            }
            if (!alike.isEmpty()) {
                TextView more = Ui.text(this, 20, 700, Ui.WHITE);
                more.setText(com.mancat.app.L.t("Similar"));
                LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-1, -2);
                ml.topMargin = Ui.dp(this, 14);
                ml.bottomMargin = Ui.dp(this, 16);
                col.addView(more, ml);
                addGrid(col, alike);
            }
            return g;
        }
        List<Show> followed = current(liked, Library.followIds());
        if (followed.isEmpty() && Library.users(false).isEmpty()) return empty(com.mancat.app.L.t("Liked"), null);
        View g = grid(com.mancat.app.L.t("Liked"), followed);
        View people = userRow(false);
        if (people != null) ((LinearLayout) ((ScrollView) g).getChildAt(0)).addView(people, 1);
        return g;
    }

    private View userRow(boolean secret) {
        List<String> users = new ArrayList<>(Library.users(secret));
        if (users.isEmpty()) return null;
        java.util.Collections.reverse(users);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView h = Ui.text(this, 18, 600, Ui.WHITE);
        h.setText(com.mancat.app.L.t("Users"));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.bottomMargin = Ui.dp(this, 10);
        box.addView(h, tl);
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        hs.addView(row);
        int size = Ui.dp(this, 64);
        for (String u : users) {
            LinearLayout chip = new LinearLayout(this);
            chip.setOrientation(LinearLayout.VERTICAL);
            chip.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            android.widget.ImageView av = new android.widget.ImageView(this);
            av.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            av.setBackground(Ui.round(this, 0x1FFFFFFF, 32));
            av.setClipToOutline(true);
            String url = Library.avatar(u);
            if (url != null) com.mancat.image.Images.load(av, url, size);
            chip.addView(av, new LinearLayout.LayoutParams(size, size));
            TextView n = Ui.text(this, 12, 500, Ui.WHITE);
            n.setText(u.substring(u.indexOf(':') + 1));
            n.setSingleLine(true);
            n.setEllipsize(android.text.TextUtils.TruncateAt.END);
            n.setGravity(android.view.Gravity.CENTER);
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
            nl.topMargin = Ui.dp(this, 6);
            chip.addView(n, nl);
            chip.setOnClickListener(v -> ProfileActivity.open(this, u));
            chip.setOnLongClickListener(v -> {
                if (secret) Library.setSecretUser(u, false);
                else Library.setUser(u, false);
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                chip.setVisibility(View.GONE);
                return true;
            });
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(Ui.dp(this, 76), -2);
            cl.setMarginEnd(Ui.dp(this, 12));
            row.addView(chip, cl);
        }
        box.addView(hs);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
        bl.bottomMargin = Ui.dp(this, 22);
        box.setLayoutParams(bl);
        return box;
    }

    private final class Pinch extends FrameLayout {
        float total = 1f;
        float start;
        boolean active;

        Pinch(android.content.Context c) {
            super(c);
        }

        float span(android.view.MotionEvent e) {
            if (e.getPointerCount() < 2) return 0f;
            return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
        }

        void stretch(float value) {
            total = Math.max(0.6f, Math.min(1.8f, value));
            View v = getChildAt(getChildCount() - 1);
            if (v != null) {
                float k = 1f + (total - 1f) * 0.12f;
                v.setScaleX(k);
                v.setScaleY(k);
            }
        }

        void finish() {
            boolean flip = !secretOpen && total > 1.22f || secretOpen && total < 0.84f;
            total = 1f;
            View old = getChildAt(getChildCount() - 1);
            if (!flip) {
                if (old != null) old.animate().scaleX(1f).scaleY(1f).setDuration(200).start();
                return;
            }
            swap();
        }

        void swap() {
            View old = getChildAt(getChildCount() - 1);
            secretOpen = !secretOpen;
            tabKeys.remove(2);
            if (secretOpen) {
                performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK);
                loadSecretAlike();
            }
            View next = library();
            next.setAlpha(0f);
            float from = secretOpen ? 0.94f : 1.06f;
            next.setScaleX(from);
            next.setScaleY(from);
            addView(next, new FrameLayout.LayoutParams(-1, -1));
            android.view.animation.PathInterpolator ease = new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f);
            next.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(ease).start();
            if (old != null) {
                float to = secretOpen ? 1.06f : 0.94f;
                old.animate().alpha(0f).scaleX(to).scaleY(to).setDuration(220).setInterpolator(ease).withEndAction(() -> removeView(old)).start();
            }
        }

        @Override
        public boolean dispatchTouchEvent(android.view.MotionEvent e) {
            int act = e.getActionMasked();
            if (e.getPointerCount() > 1 && !active) {
                active = true;
                start = Math.max(1f, span(e));
                total = 1f;
                android.view.MotionEvent cancel = android.view.MotionEvent.obtain(e);
                cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                return true;
            }
            if (active) {
                if (act == android.view.MotionEvent.ACTION_MOVE && e.getPointerCount() > 1) stretch(span(e) / start);
                else if (act == android.view.MotionEvent.ACTION_POINTER_UP && e.getPointerCount() == 2) finish();
                else if (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL) {
                    if (total != 1f) finish();
                    active = false;
                }
                return true;
            }
            boolean handled = super.dispatchTouchEvent(e);
            return act == android.view.MotionEvent.ACTION_DOWN || handled;
        }
    }

    private View history(List<com.mancat.app.History.Item> list) {
        return history(list, com.mancat.app.L.t("History"));
    }

    private View history(List<com.mancat.app.History.Item> list, String title) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 16), statusBar() + Ui.dp(this, 24), Ui.dp(this, 16), Ui.dp(this, 96));
        scroll.addView(col);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.bottomMargin = Ui.dp(this, 12);
        col.addView(header(title), hl);
        for (com.mancat.app.History.Item h : list) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            row.setFocusable(true);
            row.setOnFocusChangeListener((v, fo) -> v.setBackground(fo ? Ui.round(this, 0x33FFFFFF, 8) : null));
            FrameLayout frame = new FrameLayout(this);
            frame.setBackground(Ui.round(this, 0xFF1A1A1A, 6));
            frame.setClipToOutline(true);
            android.widget.ImageView img = new android.widget.ImageView(this);
            img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            com.mancat.image.Images.load(img, h.image, Ui.dp(this, 128));
            frame.addView(img, new FrameLayout.LayoutParams(-1, -1));
            float f = h.done ? 1f : h.fraction();
            if (f > 0) {
                View fill = new View(this);
                fill.setBackgroundColor(Ui.WHITE);
                frame.addView(fill, new FrameLayout.LayoutParams(Math.max(Ui.dp(this, 4), (int) (Ui.dp(this, 128) * f)), Ui.dp(this, 3), android.view.Gravity.BOTTOM));
            }
            row.addView(frame, new LinearLayout.LayoutParams(Ui.dp(this, 128), Ui.dp(this, 72)));
            LinearLayout text = new LinearLayout(this);
            text.setOrientation(LinearLayout.VERTICAL);
            text.setPadding(Ui.dp(this, 14), 0, 0, 0);
            TextView t = Ui.line(this, 15, 500, Ui.WHITE);
            t.setText(h.title);
            text.addView(t);
            TextView l = Ui.line(this, 13, 400, Ui.DIM);
            l.setText(h.label + (h.done ? com.mancat.app.L.t(", read") : ", " + h.remaining().toLowerCase(com.mancat.app.L.locale())));
            text.addView(l);
            TextView w = Ui.line(this, 12, 400, Ui.DIM);
            w.setText(when(h.at));
            text.addView(w);
            row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
            row.setOnClickListener(v -> SeriesActivity.resume(this, h));
            row.setOnLongClickListener(v -> {
                com.mancat.app.History.remove(h.show);
                col.removeView(row);
                android.widget.Toast.makeText(this, com.mancat.app.L.f("%s removed from history", h.title), android.widget.Toast.LENGTH_SHORT).show();
                return true;
            });
            col.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        return scroll;
    }

    private static String when(long at) {
        long m = Math.max(0, (System.currentTimeMillis() - at) / 60000);
        if (m < 1) return com.mancat.app.L.t("Just now");
        if (m < 60) return com.mancat.app.L.f("%s min ago", m);
        if (m < 1440) return com.mancat.app.L.f("%s h ago", m / 60);
        if (m < 2880) return com.mancat.app.L.t("Yesterday");
        return com.mancat.app.L.f("%s days ago", m / 1440);
    }

    private View empty(String title, String text) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 16), statusBar() + Ui.dp(this, 24), Ui.dp(this, 16), 0);
        col.addView(header(title));
        if (text == null) return col;
        TextView t = Ui.text(this, 14, 400, Ui.DIM);
        t.setText(text);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = Ui.dp(this, 16);
        col.addView(t, lp);
        return col;
    }

    private int discoverPage;
    private boolean discoverBusy;
    private boolean discoverNext;
    private String discoverQuery = "";
    private String discoverGenre = "";
    private String discoverSort = "";
    private FilterSheet filterSheet;
    private LinearLayout discoverGrid;
    private View focusSink;

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (Panic.on(this, e)) return true;
        View f = getCurrentFocus();
        if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN && f instanceof android.widget.EditText && focusSink != null) {
            android.graphics.Rect r = new android.graphics.Rect();
            f.getGlobalVisibleRect(r);
            if (!r.contains((int) e.getRawX(), (int) e.getRawY())) {
                android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (im != null) im.hideSoftInputFromWindow(f.getWindowToken(), 0);
                focusSink.requestFocus();
            }
        }
        return super.dispatchTouchEvent(e);
    }
    private TextView discoverNote;
    private Spinner discoverSpin;
    private Runnable searchWarm = () -> {
    };
    private boolean discoverHold;
    private int discoverRetries;
    private volatile String typedNow = "";
    private final List<Show> browseCache = new ArrayList<>();
    private int browseCachePage;
    private boolean browseCacheNext;
    private static final java.util.Map<String, List<Show>> GUESSES = java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<String, List<Show>>(64, 0.75f, true) {
        protected boolean removeEldestEntry(java.util.Map.Entry<String, List<Show>> e) {
            return size() > 80;
        }
    });

    private View discover() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        Ui.fadeIn(col);
        col.setPadding(Ui.dp(this, 16), statusBar() + Ui.dp(this, 24), Ui.dp(this, 16), Ui.dp(this, 96));
        scroll.addView(col);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.bottomMargin = Ui.dp(this, 14);
        col.addView(header(com.mancat.app.L.t("Discover")), hl);
        focusSink = null;
        if (!Ui.isTv(this)) {
            View sink = new View(this);
            sink.setFocusable(true);
            sink.setFocusableInTouchMode(true);
            col.addView(sink, new LinearLayout.LayoutParams(0, 0));
            focusSink = sink;
        }
        android.widget.EditText search = new android.widget.EditText(this);
        search.setHint(com.mancat.app.L.t("Search manga"));
        search.setHintTextColor(0xFF8C8C8C);
        search.setTextColor(Ui.WHITE);
        search.setTextSize(15);
        search.setSingleLine(true);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
        search.setBackground(Ui.round(this, 0xFF1A1A1A, 10));
        search.setText(discoverQuery);
        Runnable[] typed = new Runnable[1];
        Runnable[] guess = new Runnable[1];
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) {
            }

            public void onTextChanged(CharSequence c, int a, int b, int d) {
            }

            public void afterTextChanged(android.text.Editable e) {
                if (typed[0] != null) main.removeCallbacks(typed[0]);
                if (guess[0] != null) main.removeCallbacks(guess[0]);
                String q = e.toString().trim();
                typedNow = q;
                if (q.equals(discoverQuery) && !discoverHold) return;
                if (q.isEmpty()) {
                    discoverHold = false;
                    restartDiscover(scroll, q);
                    return;
                }
                discoverHold = true;
                String k = q.toLowerCase(java.util.Locale.ROOT);
                List<Show> known = GUESSES.get(k);
                if (known != null) {
                    showGuess(scroll, q, known);
                } else {
                    guess[0] = () -> IO.execute(() -> {
                        try {
                            if (!q.equals(typedNow)) return;
                            List<Show> got = App.api().suggest(q);
                            for (Show s : got) if (!SeriesActivity.PREVIEW.containsKey(s.id)) SeriesActivity.PREVIEW.put(s.id, s);
                            GUESSES.put(k, got);
                            main.post(() -> {
                                if (discoverHold && q.equals(search.getText().toString().trim())) showGuess(scroll, q, got);
                            });
                        } catch (Exception ignored) {
                        }
                    });
                    main.postDelayed(guess[0], 300);
                }
                typed[0] = () -> {
                    discoverHold = false;
                    if (q.equals(discoverQuery)) loadDiscover(scroll);
                    else restartDiscover(scroll, q);
                };
                main.postDelayed(typed[0], 1000);
            }
        });
        search.setOnEditorActionListener((v, action, ev) -> {
            if (typed[0] != null) main.removeCallbacks(typed[0]);
            if (guess[0] != null) main.removeCallbacks(guess[0]);
            discoverHold = false;
            String q = v.getText().toString().trim();
            discoverCommit = q;
            com.mancat.app.Signals.searched(q, 0);
            if (q.equals(discoverQuery) && discoverGrid.getChildCount() > 0) {
                View first = discoverGrid.getChildAt(0);
                Object id = first instanceof LinearLayout && ((LinearLayout) first).getChildCount() > 0 ? ((LinearLayout) first).getChildAt(0).getTag() : null;
                if (id instanceof Integer) App.prefs().addInterest((Integer) id);
            }
            if (!q.equals(discoverQuery)) restartDiscover(scroll, q);
            else if (discoverPage == 0) loadDiscover(scroll);
            android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(v.getWindowToken(), 0);
            return true;
        });
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.addView(search, new LinearLayout.LayoutParams(0, -1, 1));
        boolean filtered = !discoverGenre.isEmpty() || !discoverSort.isEmpty();
        ImageView filter = Ui.icon(this, R.drawable.ic_sliders, 20, filtered ? 0xFF0F0F0F : Ui.WHITE);
        filter.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        filter.setBackground(Ui.round(this, filtered ? Ui.WHITE : 0xFF1A1A1A, 10));
        filter.setFocusable(true);
        filter.setContentDescription(com.mancat.app.L.t("Filters"));
        filter.setOnClickListener(v -> {
            android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(v.getWindowToken(), 0);
            if (filterSheet != null && filterSheet.open()) return;
            filterSheet = FilterSheet.open(this, root, discoverGenre, discoverSort, this::refilter);
        });
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(Ui.dp(this, 44), -1);
        fl.setMarginStart(Ui.dp(this, 8));
        searchRow.addView(filter, fl);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 44));
        sl.bottomMargin = Ui.dp(this, 18);
        col.addView(searchRow, sl);
        if (filtered) {
            LinearLayout chip = new LinearLayout(this);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
            chip.setBackground(Ui.round(this, Ui.WHITE, 8));
            TextView ct = Ui.line(this, 13, 500, 0xFF0F0F0F);
            ct.setText(filterText());
            chip.addView(ct);
            ImageView x = Ui.icon(this, R.drawable.ic_x, 16, 0xFF0F0F0F);
            LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(Ui.dp(this, 16), Ui.dp(this, 16));
            xl.setMarginStart(Ui.dp(this, 6));
            chip.addView(x, xl);
            chip.setOnClickListener(v -> refilter("", ""));
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, Ui.dp(this, 32));
            cl.bottomMargin = Ui.dp(this, 18);
            col.addView(chip, cl);
        }
        discoverLists = new Stacks(this);
        discoverLists.bare = true;
        View listHead = discoverLists.box.getChildAt(0);
        if (listHead.getLayoutParams() instanceof LinearLayout.LayoutParams) ((LinearLayout.LayoutParams) listHead.getLayoutParams()).topMargin = Ui.dp(this, 2);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
        dl.bottomMargin = Ui.dp(this, 26);
        col.addView(discoverLists.box, dl);
        listsFor(discoverQuery);
        discoverGrid = new LinearLayout(this);
        Ui.fadeIn(discoverGrid);
        discoverGrid.setOrientation(LinearLayout.VERTICAL);
        col.addView(discoverGrid, new LinearLayout.LayoutParams(-1, -2));
        discoverNote = Ui.line(this, 13, 400, Ui.DIM);
        discoverNote.setGravity(Gravity.CENTER);
        FrameLayout noteBox = new FrameLayout(this);
        noteBox.addView(discoverNote, new FrameLayout.LayoutParams(-1, -1));
        discoverSpin = new Spinner(this, 3);
        discoverSpin.setVisibility(View.GONE);
        noteBox.addView(discoverSpin, new FrameLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40), Gravity.CENTER));
        col.addView(noteBox, new LinearLayout.LayoutParams(-1, Ui.dp(this, 64)));
        discoverPage = 0;
        discoverNext = true;
        discoverBusy = false;
        navLastY = 0;
        navTravel = 0;
        scroll.getViewTreeObserver().addOnScrollChangedListener(() -> {
            View last = scroll.getChildAt(0);
            if (tab != 1 || !scroll.isShown()) return;
            trackNav(scroll.getScrollY());
            if (last != null && last.getBottom() - (scroll.getHeight() + scroll.getScrollY()) < Ui.dp(this, 1800)) loadDiscover(scroll);
        });
        scroll.post(() -> {
            if (discoverQuery.isEmpty() && discoverGenre.isEmpty() && discoverSort.isEmpty() && browseCachePage > 0) restartDiscover(scroll, "");
            else loadDiscover(scroll);
        });
        return scroll;
    }

    private String discoverCommit = "";

    private Stacks discoverLists;

    private String listQuery(String q) {
        String t = q == null ? "" : q.trim();
        if (t.length() < 2 && !discoverGenre.isEmpty()) t = discoverGenre;
        return t;
    }

    private void listsFor(String q) {
        Stacks target = discoverLists;
        if (target == null) return;
        String want = listQuery(q);
        if (want.length() < 2) {
            target.show(new ArrayList<>());
            return;
        }
        IO.execute(() -> {
            List<Api.Stack> got;
            try {
                got = App.api().searchStacks(want);
            } catch (Exception e) {
                return;
            }
            runOnUiThread(() -> {
                if (isFinishing() || target != discoverLists || !want.equals(listQuery(discoverQuery))) return;
                target.show(got);
            });
        });
    }

    private void restartDiscover(ScrollView scroll, String q) {
        discoverQuery = q;
        listsFor(q);
        discoverRetries = 0;
        discoverGrid.removeAllViews();
        discoverGrid.setTag(null);
        if (q.isEmpty() && discoverGenre.isEmpty() && discoverSort.isEmpty() && browseCachePage > 0) {
            main.removeCallbacks(searchWarm);
            discoverPage = browseCachePage;
            discoverNext = browseCacheNext;
            discoverBusy = false;
            scroll.scrollTo(0, 0);
            addGrid(discoverGrid, visible(browseCache));
            discoverSpin.setVisibility(View.GONE);
            discoverNote.setText("");
            return;
        }
        discoverPage = 0;
        discoverNext = true;
        discoverBusy = false;
        scroll.scrollTo(0, 0);
        loadDiscover(scroll);
    }

    private void showGuess(ScrollView scroll, String q, List<Show> found) {
        List<Show> list = visible(found);
        if (list.isEmpty()) return;
        discoverQuery = q;
        discoverGrid.removeAllViews();
        discoverGrid.setTag(null);
        discoverPage = 0;
        discoverNext = true;
        discoverBusy = false;
        scroll.scrollTo(0, 0);
        addGrid(discoverGrid, list);
        discoverSpin.setVisibility(View.GONE);
        discoverNote.setText("");
    }

    private void loadDiscover(ScrollView scroll) {
        if (discoverBusy || !discoverNext || discoverHold) return;
        discoverBusy = true;
        int page = discoverPage + 1;
        String q = discoverQuery;
        String genre = discoverGenre;
        String sort = discoverSort;
        LinearLayout target = discoverGrid;
        discoverNote.setText("");
        discoverSpin.setVisibility(View.VISIBLE);
        DISCOVER.execute(() -> {
            try {
                com.mancat.api.Api.Page got = App.api().browse(page, q, genre, sort, true);
                for (Show s : got.shows) SeriesActivity.PREVIEW.put(s.id, s);
                main.post(() -> {
                    if (isFinishing() || target != discoverGrid || !q.equals(discoverQuery) || !genre.equals(discoverGenre) || !sort.equals(discoverSort)) return;
                    discoverPage = page;
                    discoverNext = got.next;
                    discoverRetries = 0;
                    if (q.isEmpty() && genre.isEmpty() && sort.isEmpty() && page == browseCachePage + 1) {
                        browseCache.addAll(got.shows);
                        browseCachePage = page;
                        browseCacheNext = got.next;
                    }
                    List<Show> list = visible(got.shows);
                    if (page == 1 && !q.isEmpty() && q.equals(discoverCommit) && !list.isEmpty()) App.prefs().addInterest(list.get(0).id);
                    if (page == 1 && !q.isEmpty() && !list.isEmpty()) {
                        main.removeCallbacks(searchWarm);
                        searchWarm = () -> {
                            if (!q.equals(discoverQuery) || com.mancat.local.Catalog.busy()) return;
                            SeriesActivity.warmDeep(list.get(0).id);
                        };
                        main.postDelayed(searchWarm, 500);
                    }
                    addGrid(discoverGrid, list);
                    if (got.later) {
                        discoverNote.setText("");
                        siteRest(scroll, target, page, q, genre, sort, got.next);
                        return;
                    }
                    discoverSpin.setVisibility(View.GONE);
                    discoverNote.setText(discoverGrid.getChildCount() == 0 ? com.mancat.app.L.t("No results") : "");
                    discoverBusy = false;
                    if (page < 4) scroll.postDelayed(() -> {
                        View c = scroll.getChildAt(0);
                        if (c == null || !scroll.isShown() || scroll.getHeight() == 0 || tab != 1) return;
                        if (c.getBottom() < scroll.getHeight() + Ui.dp(this, 1800)) loadDiscover(scroll);
                    }, 300);
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (target != discoverGrid || !q.equals(discoverQuery)) return;
                    discoverBusy = false;
                    if (discoverRetries++ < 40) {
                        main.postDelayed(() -> {
                            if (target == discoverGrid && q.equals(discoverQuery) && !isFinishing()) loadDiscover(scroll);
                        }, 3000);
                        return;
                    }
                    discoverSpin.setVisibility(View.GONE);
                    discoverNote.setText(com.mancat.app.L.t("Could not load, scroll again"));
                });
            }
        });
    }

    private void refilter(String genre, String sort) {
        discoverGenre = genre;
        discoverSort = sort;
        tabKeys.remove(1);
        tabViews.remove(1);
        render();
    }

    private String filterText() {
        List<String> parts = new java.util.ArrayList<>();
        for (String p : discoverGenre.split("\\|")) if (!p.isEmpty()) parts.add(FilterSheet.label(p));
        if (!discoverSort.isEmpty()) parts.add(FilterSheet.sortLabel(discoverSort));
        return String.join(", ", parts);
    }

    private void siteRest(ScrollView scroll, LinearLayout target, int page, String q, String genre, String sort, boolean aniNext) {
        DISCOVER_REST.execute(() -> {
            com.mancat.api.Api.Page rest;
            try {
                rest = App.api().browseRest(page, q, genre, sort);
            } catch (Exception e) {
                rest = null;
            }
            com.mancat.api.Api.Page got = rest;
            if (got != null) for (Show s : got.shows) SeriesActivity.PREVIEW.put(s.id, s);
            main.post(() -> {
                if (isFinishing() || target != discoverGrid || !q.equals(discoverQuery) || !genre.equals(discoverGenre)) return;
                if (got != null) {
                    discoverNext = aniNext || got.next;
                    addGrid(discoverGrid, visible(got.shows));
                }
                discoverSpin.setVisibility(View.GONE);
                discoverNote.setText(discoverGrid.getChildCount() == 0 ? com.mancat.app.L.t("No results") : "");
                discoverBusy = false;
                if (page < 4) scroll.postDelayed(() -> {
                    View c = scroll.getChildAt(0);
                    if (c == null || !scroll.isShown() || scroll.getHeight() == 0 || tab != 1) return;
                    if (c.getBottom() < scroll.getHeight() + Ui.dp(this, 1800)) loadDiscover(scroll);
                }, 300);
            });
        });
    }

    private View grid(String title, List<Show> list) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 16), statusBar() + Ui.dp(this, 24), Ui.dp(this, 16), Ui.dp(this, 96));
        scroll.addView(col);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.bottomMargin = Ui.dp(this, 20);
        col.addView(header(title), hl);
        addGrid(col, list);
        return scroll;
    }

    private static final class GridFeed {
        final java.util.ArrayDeque<Show> queue = new java.util.ArrayDeque<>();
        Object tag;
        boolean running;
    }

    private final java.util.Map<LinearLayout, GridFeed> gridFeeds = new java.util.WeakHashMap<>();

    private void addGrid(LinearLayout col, List<Show> list) {
        GridFeed feed = gridFeeds.get(col);
        if (feed == null || feed.tag != col.getTag()) {
            feed = new GridFeed();
            feed.tag = col.getTag();
            gridFeeds.put(col, feed);
        }
        feed.queue.addAll(list);
        if (feed.running) return;
        feed.running = true;
        drainGrid(col, feed, 6);
    }

    private void drainGrid(LinearLayout col, GridFeed feed, int count) {
        if (isFinishing() || gridFeeds.get(col) != feed) return;
        List<Show> part = new ArrayList<>();
        while (part.size() < count && !feed.queue.isEmpty()) part.add(feed.queue.poll());
        addCells(col, part);
        feed.tag = col.getTag();
        if (feed.queue.isEmpty()) {
            feed.running = false;
            return;
        }
        main.post(() -> drainGrid(col, feed, 3));
    }

    private void addCells(LinearLayout col, List<Show> list) {
        int per = 3;
        @SuppressWarnings("unchecked")
        java.util.Set<Integer> seen = col.getTag() instanceof java.util.Set ? (java.util.Set<Integer>) col.getTag() : new java.util.HashSet<>();
        col.setTag(seen);
        LinearLayout row = null;
        View last = col.getChildCount() > 0 ? col.getChildAt(col.getChildCount() - 1) : null;
        if (last instanceof LinearLayout && "grid".equals(last.getTag()) && ((LinearLayout) last).getChildCount() < per) row = (LinearLayout) last;
        int w = (getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 32) - Ui.dp(this, 24)) / per;
        for (int i = 0; i < list.size(); i++) {
            Show s = list.get(i);
            if (!seen.add(s.id)) continue;
            if (row == null || row.getChildCount() >= per) {
                row = new LinearLayout(this);
                row.setTag("grid");
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
                rl.bottomMargin = Ui.dp(this, 18);
                col.addView(row, rl);
            }
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackground(Ui.round(this, 0xFF1A1A1A, 8));
            img.setClipToOutline(true);
            img.setAdjustViewBounds(false);
            Images.load(img, s.art(), 342);
            cell.addView(img, new LinearLayout.LayoutParams(w, w * 3 / 2));
            TextView t = Ui.line(this, 13, 500, Ui.WHITE);
            t.setText(s.title);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(w, -2);
            tl.topMargin = Ui.dp(this, 8);
            cell.addView(t, tl);
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(w, -2);
            if (row.getChildCount() != per - 1) cl.setMarginEnd(Ui.dp(this, 12));
            row.addView(cell, cl);
            cell.setTag(s.id);
            cell.setOnClickListener(v -> {
                if (col == discoverGrid && !discoverQuery.isEmpty()) com.mancat.app.Signals.searched(discoverQuery, s.id);
                SeriesActivity.PREVIEW.putIfAbsent(s.id, s);
                SeriesActivity.open(this, s.id);
            });
            if (secretOpen && tab == 2 && Library.secret(s.id)) cell.setOnLongClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                Library.setSecret(s.id, false);
                if (hidden != null) hidden.remove(s);
                v.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f).setDuration(220).withEndAction(() -> {
                    tabKeys.remove(2);
                    render();
                }).start();
                return true;
            });
            SeriesActivity.warmOn(cell, s.id);
        }
    }

    private View header(String title) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (tv) {
            row.addView(tvTabs(), new LinearLayout.LayoutParams(0, -2, 1));
        } else {
            TextView h = Ui.text(this, 26, 700, Ui.WHITE);
            h.setText(title);
            row.addView(h, new LinearLayout.LayoutParams(0, -2, 1));
        }
        ImageView gear = Ui.icon(this, R.drawable.ic_settings, 22, Ui.WHITE);
        gear.setScaleType(ImageView.ScaleType.CENTER);
        gear.setOnClickListener(v -> SettingsActivity.open(this));
        row.addView(gear, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        return row;
    }

    private View historyCell;

    private void syncHistory() {
        boolean on = App.prefs().history();
        if (historyCell != null) historyCell.setVisibility(on ? View.VISIBLE : View.GONE);
        if (!on && tab == 3) {
            tab = 0;
            for (int k = 0; k < navIcons.size(); k++) {
                navIcons.get(k).setImageTintList(android.content.res.ColorStateList.valueOf(k == tab ? Ui.WHITE : 0xFF8C8C8C));
                navIcons.get(k).setBackground(k == tab ? Ui.round(this, 0x1CFFFFFF, 8) : null);
            }
        }
        tabKeys.remove(0);
        tabKeys.remove(3);
    }

    private View nav() {
        LinearLayout bar = new LinearLayout(this);
        bar.setBackgroundColor(0xF50A0A0A);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int[] icons = {R.drawable.ic_house, R.drawable.ic_compass, R.drawable.ic_library, R.drawable.ic_history};
        for (int i = 0; i < icons.length; i++) {
            FrameLayout cell = new FrameLayout(this);
            ImageView ic = Ui.icon(this, icons[i], 24, i == tab ? Ui.WHITE : 0xFF8C8C8C);
            FrameLayout.LayoutParams il = new FrameLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 32), Gravity.CENTER);
            ic.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            ic.setBackground(i == tab ? Ui.round(this, 0x1CFFFFFF, 8) : null);
            cell.addView(ic, il);
            navIcons.add(ic);
            if (i == 3) {
                historyCell = cell;
                cell.setVisibility(App.prefs().history() ? View.VISIBLE : View.GONE);
            }
            int index = i;
            cell.setOnClickListener(v -> {
                if (index != tab && secretOpen) {
                    secretOpen = false;
                    tabKeys.remove(2);
                }
                tab = index;
                showNav(true);
                for (int k = 0; k < navIcons.size(); k++) {
                    navIcons.get(k).setImageTintList(android.content.res.ColorStateList.valueOf(k == tab ? Ui.WHITE : 0xFF8C8C8C));
                    navIcons.get(k).setBackground(k == tab ? Ui.round(this, 0x1CFFFFFF, 8) : null);
                }
                if (shows != null) render();
            });
            bar.addView(cell, new LinearLayout.LayoutParams(0, -1, 1));
        }
        return bar;
    }

    private void trackNav(int y) {
        int dy = y - navLastY;
        navLastY = y;
        if (dy == 0) return;
        if (y <= Ui.dp(this, 24)) {
            navTravel = 0;
            showNav(true);
            return;
        }
        navTravel = (navTravel > 0) == (dy > 0) ? navTravel + dy : dy;
        if (navTravel > Ui.dp(this, 12)) showNav(false);
        else if (navTravel < -Ui.dp(this, 12)) showNav(true);
    }

    private void showNav(boolean show) {
        if (navBar == null || navHidden == !show) return;
        navHidden = !show;
        navBar.animate().cancel();
        navBar.animate().translationY(show ? 0 : navBar.getHeight() + Ui.dp(this, 8))
                .setDuration(show ? 240 : 200)
                .setInterpolator(new android.view.animation.PathInterpolator(show ? 0.2f : 0.4f, 0f, show ? 0f : 1f, 1f))
                .start();
    }

    int statusBar() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : Ui.dp(this, 24);
    }

    private static List<Show> head(List<Show> list, int n) {
        return new ArrayList<>(list.subList(0, Math.min(n, list.size())));
    }
}
