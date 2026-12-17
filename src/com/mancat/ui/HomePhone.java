package com.mancat.ui;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mancat.R;
import com.mancat.api.Api;
import com.mancat.api.Show;
import com.mancat.app.App;
import com.mancat.image.Images;

import java.util.ArrayList;
import java.util.List;

final class HomePhone {

    private final Activity a;
    private final List<Show> tiles;
    private final List<Show> cards;
    private final List<Show> picks;
    private Page cur;
    private Page other;
    private Ui.Button follow;
    private Ui.Button playButton;
    private Show current;
    private int index = -1;
    private long selectedAt;
    private int width;
    private int top;
    private int pending = -1;
    private ValueAnimator settle;
    private float settleTarget;
    private float carry;
    private Swipe hero;
    private LinearLayout.LayoutParams heroLp;
    private ValueAnimator grow;
    private int base;
    private int full;
    private int poster;
    private boolean open;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private static final java.util.Map<Integer, String> ABOUT = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<Integer> ASKING = java.util.concurrent.ConcurrentHashMap.newKeySet();

    static void clearAbout() {
        ABOUT.clear();
    }

    static void fetchAbout(Show s) {
        if (!about(s).isEmpty() || !ASKING.add(s.id)) return;
        SeriesActivity.WARM.execute(() -> {
            try {
                String o = com.mancat.app.App.api().overview(s.id);
                if (!o.trim().isEmpty()) ABOUT.put(s.id, o.trim());
            } finally {
                ASKING.remove(s.id);
            }
        });
    }

    static String about(Show s) {
        String o = s.overview;
        if (o == null || o.trim().isEmpty()) o = ABOUT.get(s.id);
        if (o == null || o.trim().isEmpty()) {
            Show k = SeriesActivity.known(s.id);
            o = k == null ? null : k.overview;
        }
        return o == null ? "" : o.trim();
    }

    private final String picksTitle;

    private final List<Show> fresh;

    HomePhone(Activity a, List<Show> tiles, List<Show> cards, List<Show> picks, String picksTitle, List<Show> fresh) {
        this.fresh = fresh;
        this.picks = picks;
        this.picksTitle = picksTitle;
        this.a = a;
        this.tiles = tiles;
        this.cards = cards;
    }

    private final class Page {
        final FrameLayout root = new FrameLayout(a);
        final TopCrop image;
        final View scrim = new View(a);
        final View topFade = new View(a);
        final View bottomFade = new View(a);
        final LinearLayout info = new LinearLayout(a);
        final LogoView logo = new LogoView(a, Ui.dp(a, 260), Ui.dp(a, 84));
        final TextView title = Ui.text(a, 36, 700, Ui.WHITE);
        final TextView meta = Ui.line(a, 13, 400, 0xFFB4B4B4);
        final TextView line = Ui.text(a, 14, 400, 0xFFD0D0D0);
        Show show;

        Page() {
            image = new TopCrop(a, 0f, 0);
            root.addView(image, new FrameLayout.LayoutParams(-1, base));
            scrim.setBackground(Ui.fade(GradientDrawable.Orientation.TOP_BOTTOM, 0, 0.35f, 0f));
            root.addView(scrim, new FrameLayout.LayoutParams(-1, top + Ui.dp(a, 48)));
            topFade.setBackground(Ui.fade(GradientDrawable.Orientation.TOP_BOTTOM, 0, 0.6f, 0f));
            root.addView(topFade, new FrameLayout.LayoutParams(-1, top + Ui.dp(a, 110)));
            bottomFade.setBackground(Ui.fade(GradientDrawable.Orientation.TOP_BOTTOM, Ui.BG, 0f, 1f));
            root.addView(bottomFade, new FrameLayout.LayoutParams(-1, Ui.dp(a, 360)));
            info.setOrientation(LinearLayout.VERTICAL);
            info.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), Ui.dp(a, 86));
            root.addView(info, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            info.addView(logo, new LinearLayout.LayoutParams(-2, -2));
            title.setMaxLines(2);
            info.addView(title);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
            mlp.topMargin = Ui.dp(a, 12);
            info.addView(meta, mlp);
            line.setMaxLines(3);
            line.setMinLines(3);
            line.setEllipsize(android.text.TextUtils.TruncateAt.END);
            line.setLineSpacing(0, 1.25f);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, -2);
            llp.topMargin = Ui.dp(a, 14);
            info.addView(line, llp);
            fit(base, 0f);
        }

        void bind(Show s) {
            if (s == show) return;
            show = s;
            int w = a.getResources().getDisplayMetrics().widthPixels;
            if (s.hero != null) Images.progressive(image, s.heroLow != null ? s.heroLow : s.art(), 342, s.hero, w);
            else if (s.poster != null && !s.custom()) Images.progressive(image, Api.img("w342", s.poster), 342, Api.img("original", s.poster), w);
            else Images.load(image, s.art(), w);
            if (s.logo != null) {
                title.setVisibility(View.GONE);
                logo.setVisibility(View.VISIBLE);
                int lw = Ui.dp(a, 260);
                if (s.logoSrc != null) Images.load(logo, s.logoUrl("original"), lw);
                else Images.progressive(logo, s.logoUrl("w500"), lw, s.logoUrl("original"), lw);
            } else {
                logo.setVisibility(View.GONE);
                title.setVisibility(View.VISIBLE);
                title.setText(s.title);
            }
            String m = s.meta();
            if (s.seasonLabel != null) m = s.seasonLabel + (m.isEmpty() ? "" : ", " + m);
            meta.setText(m);
            line.setText(about(s));
            if (about(s).isEmpty()) {
                fetchAbout(s);
                waitAbout(s, 0);
            }
        }

        int textHeight() {
            line.measure(View.MeasureSpec.makeMeasureSpec(width - Ui.dp(a, 32), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            return line.getMeasuredHeight();
        }

        void fit(int h, float p) {
            int img = Math.round(base + (poster - base) * p);
            if (p <= 0f) img = h;
            FrameLayout.LayoutParams il = (FrameLayout.LayoutParams) image.getLayoutParams();
            il.height = img;
            image.setLayoutParams(il);
            FrameLayout.LayoutParams fl = (FrameLayout.LayoutParams) bottomFade.getLayoutParams();
            fl.height = Math.round(Ui.dp(a, 360) + (Ui.dp(a, 280) - Ui.dp(a, 360)) * p);
            fl.topMargin = img - fl.height;
            bottomFade.setLayoutParams(fl);
            scrim.setAlpha(1f - p);
            topFade.setAlpha(p);
        }

        void waitAbout(Show s, int tries) {
            handler.postDelayed(() -> {
                if (show != s) return;
                if (about(s).isEmpty()) {
                    if (tries % 20 == 19) fetchAbout(s);
                    if (tries < 200) waitAbout(s, tries + 1);
                    return;
                }
                line.setAlpha(0f);
                line.setText(about(s));
                line.animate().alpha(1f).setDuration(260).start();
                if (open && this == cur) growTo(expandedHeight());
            }, 300);
        }

        void offset(float x) {
            image.setTranslationX(x);
            scrim.setTranslationX(x);
            topFade.setTranslationX(x);
            bottomFade.setTranslationX(x);
            info.setTranslationX(x * 1.15f);
            float p = Math.min(1f, Math.abs(x) / Math.max(1, width));
            info.setAlpha(1f - Math.min(1f, p * 1.6f));
        }
    }

    View build(int top) {
        this.top = top;
        width = a.getResources().getDisplayMetrics().widthPixels;
        base = Ui.dp(a, 600) + top;
        poster = Math.max(Ui.dp(a, 430) + top, width * 3 / 2);
        full = base;
        PullScroll scroll = new PullScroll(a);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(col);

        hero = new Swipe(a);
        hero.setBackgroundColor(Ui.BG);
        heroLp = new LinearLayout.LayoutParams(-1, base);
        col.addView(hero, heroLp);
        scroll.setListener(new PullScroll.Listener() {
            @Override
            public void pull(float dy) {
                if (grow != null) grow.cancel();
                height(Math.min(expandedHeight(), base + (int) (dy * 0.6f)));
            }

            @Override
            public void release(float dy) {
                boolean expand = dy * 0.6f > Ui.dp(a, 70);
                open = expand;
                growTo(expand ? expandedHeight() : base);
            }

            @Override
            public boolean expanded() {
                return open;
            }

            @Override
            public void collapse() {
                if (!open) return;
                open = false;
                growTo(base);
            }
        });
        other = new Page();
        cur = new Page();
        for (Page pg : new Page[]{cur, other}) {
            pg.root.setOnClickListener(v -> {
                if (pending >= 0 || (settle != null && settle.isRunning())) return;
                if (SystemClock.uptimeMillis() - selectedAt < 350) return;
                Show s = current;
                if (s == null) return;
                String art = s.hero != null ? s.hero.replace("/original/", "/w500/") : s.poster != null && !s.custom() ? Api.img("w500", s.poster) : null;
                SeriesActivity.PREVIEW.putIfAbsent(s.id, s);
                SeriesActivity.open(a, s.id, false, art);
            });
        }
        hero.addView(other.root, new FrameLayout.LayoutParams(-1, -1));
        hero.addView(cur.root, new FrameLayout.LayoutParams(-1, -1));
        other.root.setVisibility(View.INVISIBLE);

        LinearLayout buttons = new LinearLayout(a);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-1, Ui.dp(a, 48), Gravity.BOTTOM);
        blp.setMargins(Ui.dp(a, 16), 0, Ui.dp(a, 16), Ui.dp(a, 20));
        hero.addView(buttons, blp);
        Ui.Button play = new Ui.Button(a, com.mancat.app.L.t("Read"), R.drawable.ic_book_open, true, false);
        playButton = play;
        buttons.addView(play, new LinearLayout.LayoutParams(0, -1, 1));
        follow = new Ui.Button(a, null, R.drawable.ic_heart, false, false);
        follow.beat();
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(Ui.dp(a, 48), -1);
        flp.setMarginStart(Ui.dp(a, 12));
        buttons.addView(follow, flp);
        play.setOnClickListener(v -> SeriesActivity.playShow(a, current));
        Ui.like(follow, () -> current.id);

        hero.setListener(new Swipe.Listener() {
            @Override
            public void drag(float dx) {
                if (settle != null && settle.isRunning()) {
                    float x = cur.image.getTranslationX();
                    float t = settleTarget;
                    settle.end();
                    carry = x - t;
                }
                dx += carry;
                int dir = dx < 0 ? 1 : -1;
                int n = index + dir;
                if (n < 0 || n >= tiles.size()) {
                    pending = -1;
                    other.root.setVisibility(View.INVISIBLE);
                    cur.offset(dx * 0.25f);
                    return;
                }
                if (pending != n) {
                    pending = n;
                    other.bind(tiles.get(n));
                    other.root.setVisibility(View.VISIBLE);
                }
                cur.offset(dx);
                other.offset(dx + dir * width);
            }

            @Override
            public void release(int direction) {
                if (settle != null && settle.isRunning()) {
                    float x0 = cur.image.getTranslationX();
                    float t = settleTarget;
                    settle.end();
                    if (direction != 0) cur.offset(x0 - t);
                }
                carry = 0f;
                float x = cur.image.getTranslationX();
                int want = index + direction;
                if (direction != 0 && pending != want && want >= 0 && want < tiles.size()) {
                    pending = want;
                    other.bind(tiles.get(want));
                    other.root.setVisibility(View.VISIBLE);
                    other.offset(x + direction * width);
                }
                boolean commit = pending >= 0 && direction != 0 && (pending - index) == direction;
                int dir = pending >= 0 ? pending - index : 0;
                float target = commit ? -direction * width : 0;
                settleTarget = target;
                settle = ValueAnimator.ofFloat(x, target);
                long ms = (long) (160 + 220 * Math.abs(target - x) / Math.max(1, width));
                settle.setDuration(ms);
                settle.setInterpolator(new DecelerateInterpolator(1.6f));
                settle.addUpdateListener(v -> {
                    float f = (float) v.getAnimatedValue();
                    cur.offset(f);
                    if (dir != 0) other.offset(f + dir * width);
                });
                int next = pending;
                settle.addListener(new android.animation.AnimatorListenerAdapter() {
                    boolean cancelled;

                    @Override
                    public void onAnimationCancel(android.animation.Animator an) {
                        cancelled = true;
                    }

                    @Override
                    public void onAnimationEnd(android.animation.Animator an) {
                        if (cancelled) return;
                        if (commit) {
                            Page t = cur;
                            cur = other;
                            other = t;
                            cur.root.bringToFront();
                            buttons.bringToFront();
                            selected(next);
                        }
                        other.root.setVisibility(View.INVISIBLE);
                        other.offset(0);
                        cur.offset(0);
                        pending = -1;
                    }
                });
                settle.start();
            }
        });

        picksBox = new LinearLayout(a);
        picksBox.setOrientation(LinearLayout.VERTICAL);
        Ui.fadeIn(picksBox);
        col.addView(picksBox, new LinearLayout.LayoutParams(-1, -2));
        moreBox = new LinearLayout(a);
        moreWatch = false;
        pendingMore = null;
        moreBox.setOrientation(LinearLayout.VERTICAL);
        Ui.fadeIn(moreBox);
        col.addView(moreBox, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout freshBox = new LinearLayout(a);
        freshBox.setOrientation(LinearLayout.VERTICAL);
        Ui.fadeIn(freshBox);
        col.addView(freshBox, new LinearLayout.LayoutParams(-1, -2));
        shown = false;
        later.clear();
        heldMore = null;
        if (!fresh.isEmpty()) later.add(() -> freshRow(freshBox, fresh));
        contBox = new LinearLayout(a);
        contBox.setOrientation(LinearLayout.VERTICAL);
        Ui.fadeIn(contBox);
        col.addView(contBox, new LinearLayout.LayoutParams(-1, -2));
        updatePicks(picks, picksTitle);
        later.add(cont);
        View pad = new View(a);
        col.addView(pad, new LinearLayout.LayoutParams(-1, Ui.dp(a, 96)));

        if (!tiles.isEmpty()) {
            cur.bind(tiles.get(0));
            selected(0);
        }
        scroll.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                scroll.getViewTreeObserver().removeOnPreDrawListener(this);
                scroll.postOnAnimation(() -> flush());
                return true;
            }
        });
        return scroll;
    }

    private final List<Runnable> later = new java.util.ArrayList<>();
    private boolean shown;
    private List<Object[]> heldMore;

    private final Runnable cont = () -> {
        boolean was = shown;
        shown = true;
        updateContinue();
        shown = was;
    };

    private void flush() {
        if (a.isFinishing() || shown) return;
        if (heldMore != null) {
            List<Object[]> rows = heldMore;
            heldMore = null;
            shown = true;
            updateMore(rows);
            shown = false;
        } else if (!later.isEmpty()) {
            later.remove(0).run();
        } else {
            shown = true;
            return;
        }
        moreBox.postOnAnimation(this::flush);
    }

    private void height(int h) {
        heroLp.height = h;
        hero.setLayoutParams(heroLp);
        float p = full > base ? Math.max(0f, Math.min(1f, (h - base) / (float) (full - base))) : 0f;
        cur.fit(h, p);
        other.fit(h, p);
    }

    private int expandedHeight() {
        full = Math.max(base + 1, poster + Ui.dp(a, 100) + cur.textHeight());
        return full;
    }

    private void growTo(int target) {
        if (grow != null) grow.cancel();
        grow = ValueAnimator.ofInt(heroLp.height, target);
        grow.setDuration(320);
        grow.setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f));
        grow.addUpdateListener(v -> height((int) v.getAnimatedValue()));
        grow.start();
    }

    private void selected(int n) {
        index = n;
        Show s = tiles.get(n);
        current = s;
        selectedAt = SystemClock.uptimeMillis();
        Ui.likeState(follow, s.id);
        playButton.setText(SeriesActivity.playLabel(s));
        SeriesActivity.prefetch(s.id);
        if (open) growTo(expandedHeight());
        for (int k : new int[]{n - 1, n + 1}) {
            if (k < 0 || k >= tiles.size()) continue;
            Show o = tiles.get(k);
            if (about(o).isEmpty()) {
                fetchAbout(o);
                SeriesActivity.prefetchQuiet(o.id);
            }
            if (o.hero != null) Images.prefetchFirst(o.hero, width);
            else if (o.poster != null) {
                Images.prefetch(Api.img("w342", o.poster), 342);
                Images.prefetchFirst(Api.img("original", o.poster), width);
            }
            if (o.logo != null) Images.prefetch(o.logoUrl("w500"), Ui.dp(a, 260));
        }
    }

    private LinearLayout picksBox;
    private LinearLayout contBox;
    private LinearLayout moreBox;

    @SuppressWarnings("unchecked")
    private int moreGen;

    private List<Object[]> moreList;
    private int moreNext;
    private boolean moreBusy;

    void updateMore(List<Object[]> rows) {
        if (moreBox == null) return;
        if (!shown) {
            heldMore = rows;
            return;
        }
        if (moreList != null && rows.size() >= moreList.size() && rows.subList(0, moreList.size()).equals(moreList)) {
            moreList = rows;
            if (!moreBusy) moreRow(moreNext, moreGen);
            return;
        }
        moreBox.removeAllViews();
        moreList = rows;
        moreBusy = false;
        pendingMore = null;
        moreRow(0, ++moreGen);
    }

    private Runnable pendingMore;
    private boolean moreWatch;

    private boolean moreNear() {
        if (!moreBox.isAttachedToWindow()) return false;
        int[] at = new int[2];
        moreBox.getLocationOnScreen(at);
        int h = a.getResources().getDisplayMetrics().heightPixels;
        return at[1] + moreBox.getHeight() < h * 2;
    }

    private void moreRow(int i, int gen) {
        if (gen != moreGen || a.isFinishing()) return;
        pendingMore = null;
        moreBusy = false;
        moreNext = i;
        if (i >= moreList.size()) return;
        if (i >= 2 && !moreNear()) {
            moreBusy = true;
            pendingMore = () -> moreRow(i, gen);
            if (!moreWatch) {
                moreWatch = true;
                moreBox.getViewTreeObserver().addOnScrollChangedListener(() -> {
                    Runnable r = pendingMore;
                    if (r != null && moreNear()) {
                        pendingMore = null;
                        moreBox.postOnAnimation(r);
                    }
                });
            }
            return;
        }
        addMoreRow(moreList.get(i));
        moreBusy = true;
        moreBox.postOnAnimation(() -> moreRow(i + 1, gen));
    }

    private void addMoreRow(Object[] r) {
        List<?> list = (List<?>) r[1];
        if (list.isEmpty()) return;
        if (list.get(0) instanceof Show) {
            List<Show> shows = (List<Show>) list;
            boolean tall = r.length > 2 && Boolean.TRUE.equals(r[2]);
            if (!tall) {
                List<Show> wide = new java.util.ArrayList<>();
                for (Show s : shows) if (s.backdrop != null || s.latest != null && s.latest.still != null) wide.add(s);
                if (wide.size() >= 4) shows = wide;
                else tall = true;
            }
            List<Show> all = r.length > 4 && r[4] instanceof List ? (List<Show>) r[4] : null;
            java.util.function.Function<java.util.Set<Integer>, List<Show>> pager = r.length > 5 && r[5] instanceof java.util.function.Function ? (java.util.function.Function<java.util.Set<Integer>, List<Show>>) r[5] : null;
            boolean tags = r.length > 6 && Boolean.TRUE.equals(r[6]);
            cardRow(moreBox, (String) r[0], shows, tall, all, pager, tags);
            return;
        }
        Stacks st = new Stacks(a, (String) r[0]);
        st.show((List<com.mancat.api.Api.Stack>) list);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
        sl.setMargins(Ui.dp(a, 16), 0, Ui.dp(a, 16), 0);
        moreBox.addView(st.box, sl);
    }

    void updatePicks(List<Show> list, String title) {
        picksBox.removeAllViews();
        if (!list.isEmpty()) cardRow(picksBox, title, list, true);
        warmPicks(list);
    }

    private void warmPicks(List<Show> list) {
        for (int i = 0; i < Math.min(3, list.size()); i++) SeriesActivity.prefetchQuiet(list.get(i).id);
    }

    void updateContinue() {
        if (!shown && !later.contains(cont)) {
            later.add(cont);
            return;
        }
        contBox.removeAllViews();
        List<com.mancat.app.History.Item> cont = com.mancat.app.History.resumable();
        if (!cont.isEmpty()) {
            continueRow(contBox, cont);
            SeriesActivity.warmResume(cont.get(0));
        }
    }

    private int rowTop(LinearLayout col) {
        return col == picksBox ? 8 : 24;
    }

    private void cardRow(LinearLayout col, String title, List<Show> list, boolean pick) {
        cardRow(col, title, list, pick, null, null, false);
    }

    private boolean labelled;
    private volatile List<String> taste = new ArrayList<>();

    void setTaste(List<String> t) {
        taste = t == null ? new ArrayList<>() : new ArrayList<>(t);
    }

    private View overlay(View img) {
        FrameLayout f = new FrameLayout(a);
        f.setClipToOutline(true);
        f.setBackground(Ui.round(a, 0xFF1A1A1A, 8));
        android.view.ViewGroup.LayoutParams ip = img.getLayoutParams();
        if (img.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) img.getParent()).removeView(img);
        f.addView(img, new FrameLayout.LayoutParams(-1, -1));
        f.setLayoutParams(ip);
        return f;
    }

    private View likes() {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, 0, 0, Ui.dp(a, 12));
        TextView h = Ui.text(a, 13, 500, Ui.DIM);
        h.setText(com.mancat.app.L.t("You like these"));
        h.setPadding(Ui.dp(a, 20), 0, Ui.dp(a, 20), Ui.dp(a, 8));
        box.addView(h);
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        hs.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 16), 0);
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        hs.addView(row);
        box.addView(hs);
        Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            row.removeAllViews();
            for (String t : effectiveTaste()) {
                LinearLayout chip = new LinearLayout(a);
                chip.setGravity(Gravity.CENTER_VERTICAL);
                chip.setBackground(Ui.round(a, 0x26FFFFFF, 16));
                chip.setPadding(Ui.dp(a, 12), 0, Ui.dp(a, 6), 0);
                TextView name = Ui.text(a, 13, 600, Ui.WHITE);
                name.setText(com.mancat.api.Genres.tr(t));
                chip.addView(name);
                ImageView x = Ui.icon(a, R.drawable.ic_x, 14, 0xB3FFFFFF);
                x.setScaleType(ImageView.ScaleType.CENTER);
                LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(Ui.dp(a, 24), Ui.dp(a, 24));
                xl.setMarginStart(Ui.dp(a, 2));
                chip.addView(x, xl);
                chip.setClickable(true);
                chip.setFocusable(true);
                chip.setOnClickListener(v -> {
                    List<String> add = App.prefs().tasteList(true);
                    List<String> drop = App.prefs().tasteList(false);
                    add.remove(t);
                    if (!drop.contains(t)) drop.add(t);
                    App.prefs().setTasteList(true, add);
                    App.prefs().setTasteList(false, drop);
                    List<String> now = new ArrayList<>(taste);
                    now.remove(t);
                    taste = now;
                    fill[0].run();
                    tasteChanged();
                });
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, Ui.dp(a, 32));
                cl.setMarginEnd(Ui.dp(a, 8));
                row.addView(chip, cl);
            }
            TextView plus = Ui.text(a, 18, 600, Ui.WHITE);
            plus.setText("+");
            plus.setGravity(Gravity.CENTER);
            plus.setBackground(Ui.round(a, 0x26FFFFFF, 16));
            plus.setClickable(true);
            plus.setFocusable(true);
            plus.setOnClickListener(v -> pickTag(fill[0]));
            row.addView(plus, new LinearLayout.LayoutParams(Ui.dp(a, 40), Ui.dp(a, 32)));
        };
        fill[0].run();
        return box;
    }

    private List<String> effectiveTaste() {
        List<String> out = new ArrayList<>();
        List<String> drop = App.prefs().tasteList(false);
        for (String t : taste) if (!drop.contains(t) && !out.contains(t)) out.add(t);
        for (String t : App.prefs().tasteList(true)) if (!drop.contains(t) && !out.contains(t)) out.add(t);
        return out;
    }

    private void tasteChanged() {
        if (a instanceof MainActivity) ((MainActivity) a).refreshForYou();
    }

    private void pickTag(Runnable done) {
        SeriesActivity.FRONT.execute(() -> {
            List<String> all = App.api().allTags();
            a.runOnUiThread(() -> {
                if (a.isFinishing()) return;
                List<String> have = effectiveTaste();
                List<String> options = new ArrayList<>();
                for (String t : all) if (!have.contains(t)) options.add(t);
                android.app.Dialog d = new android.app.Dialog(a);
                d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
                LinearLayout box = new LinearLayout(a);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setBackground(Ui.round(a, 0xFF141414, 16));
                box.setPadding(Ui.dp(a, 16), Ui.dp(a, 18), Ui.dp(a, 16), Ui.dp(a, 8));
                LinearLayout top = new LinearLayout(a);
                top.setGravity(Gravity.CENTER_VERTICAL);
                TextView title = Ui.text(a, 18, 600, Ui.WHITE);
                title.setText(com.mancat.app.L.t("Add a category"));
                top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
                ImageView close = Ui.icon(a, R.drawable.ic_x, 20, Ui.WHITE);
                close.setScaleType(ImageView.ScaleType.CENTER);
                close.setOnClickListener(v -> d.dismiss());
                top.addView(close, new LinearLayout.LayoutParams(Ui.dp(a, 36), Ui.dp(a, 36)));
                box.addView(top);
                android.widget.EditText find = new android.widget.EditText(a);
                find.setSingleLine(true);
                find.setTextColor(Ui.WHITE);
                find.setHintTextColor(0x66FFFFFF);
                find.setTextSize(15);
                find.setHint(com.mancat.app.L.t("Search"));
                find.setBackground(Ui.round(a, 0x1AFFFFFF, 10));
                find.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 10));
                LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, -2);
                fl.topMargin = Ui.dp(a, 12);
                fl.bottomMargin = Ui.dp(a, 8);
                box.addView(find, fl);
                List<String> shown = new ArrayList<>(options);
                android.widget.ListView lv = new android.widget.ListView(a);
                lv.setDivider(null);
                lv.setSelector(new android.graphics.drawable.ColorDrawable(0x14FFFFFF));
                lv.setVerticalScrollBarEnabled(false);
                android.widget.BaseAdapter ad = new android.widget.BaseAdapter() {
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
                    public View getView(int i, View old, android.view.ViewGroup parent) {
                        LinearLayout row = old instanceof LinearLayout ? (LinearLayout) old : null;
                        if (row == null) {
                            row = new LinearLayout(a);
                            row.setOrientation(LinearLayout.VERTICAL);
                            row.setPadding(Ui.dp(a, 6), Ui.dp(a, 11), Ui.dp(a, 6), Ui.dp(a, 11));
                            row.addView(Ui.text(a, 15, 500, Ui.WHITE));
                            row.addView(Ui.text(a, 12, 400, Ui.DIM));
                        }
                        String t = shown.get(i);
                        String tr = com.mancat.api.Genres.tr(t);
                        ((TextView) row.getChildAt(0)).setText(tr);
                        TextView en = (TextView) row.getChildAt(1);
                        en.setText(t);
                        en.setVisibility(tr.equals(t) ? View.GONE : View.VISIBLE);
                        return row;
                    }
                };
                Runnable refill = () -> {
                    String q = find.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
                    shown.clear();
                    for (String t : options) {
                        String tr = com.mancat.api.Genres.tr(t);
                        if (q.isEmpty() || t.toLowerCase(java.util.Locale.ROOT).contains(q) || tr.toLowerCase(java.util.Locale.forLanguageTag("tr")).contains(q)) shown.add(t);
                    }
                    ad.notifyDataSetChanged();
                };
                lv.setAdapter(ad);
                box.addView(lv, new LinearLayout.LayoutParams(-1, (int) (a.getResources().getDisplayMetrics().heightPixels * 0.5f)));
                find.addTextChangedListener(new android.text.TextWatcher() {
                    @Override
                    public void beforeTextChanged(CharSequence s, int st, int c, int af) {
                    }

                    @Override
                    public void onTextChanged(CharSequence s, int st, int b, int c) {
                        refill.run();
                    }

                    @Override
                    public void afterTextChanged(android.text.Editable s) {
                    }
                });
                lv.setOnItemClickListener((pa, v, i, id) -> {
                    String t = shown.get(i);
                    List<String> add = App.prefs().tasteList(true);
                    List<String> drop = App.prefs().tasteList(false);
                    drop.remove(t);
                    add.remove(t);
                    add.add(0, t);
                    App.prefs().setTasteList(true, add);
                    App.prefs().setTasteList(false, drop);
                    d.dismiss();
                    done.run();
                    tasteChanged();
                });
                d.setContentView(box);
                android.view.Window w = d.getWindow();
                if (w != null) {
                    w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
                    w.setLayout((int) (a.getResources().getDisplayMetrics().widthPixels * 0.92f), android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
                    w.setDimAmount(0.6f);
                }
                d.show();
            });
        });
    }

    private View tagged(View card) {
        if (!(card instanceof LinearLayout) || ((LinearLayout) card).getChildCount() == 0) return card;
        LinearLayout col = (LinearLayout) card;
        View img = col.getChildAt(0);
        android.view.ViewGroup.LayoutParams ip = img.getLayoutParams();
        col.removeViewAt(0);
        img.setLayoutParams(ip);
        View o = overlay(img);
        col.addView(o, 0);
        return col;
    }

    private final class Feed {
        final List<Show> items = new ArrayList<>();
        final java.util.Set<Integer> have = new java.util.HashSet<>();
        final java.util.function.Function<java.util.Set<Integer>, List<Show>> pager;
        final List<Runnable> watch = new ArrayList<>();
        List<Show> ahead = new ArrayList<>();
        boolean busy;
        boolean end;
        boolean want;

        Feed(List<Show> first, java.util.function.Function<java.util.Set<Integer>, List<Show>> pager, boolean eager) {
            for (Show s : first) if (have.add(s.id)) items.add(s);
            this.pager = pager;
            end = pager == null;
            if (eager) fetch();
        }

        void more() {
            if (!ahead.isEmpty()) {
                for (Show s : ahead) if (have.add(s.id)) items.add(s);
                ahead = new ArrayList<>();
                for (Runnable r : new ArrayList<>(watch)) r.run();
                fetch();
                return;
            }
            want = true;
            fetch();
        }

        private void fetch() {
            if (busy || end || !ahead.isEmpty()) return;
            busy = true;
            SeriesActivity.FRONT.execute(() -> {
                List<Show> fresh = new ArrayList<>();
                boolean stop = false;
                boolean failed = false;
                java.util.Set<Integer> known = new java.util.HashSet<>(have);
                for (int tries = 0; tries < 4 && fresh.size() < 18; tries++) {
                    List<Show> got;
                    try {
                        got = pager.apply(new java.util.HashSet<>(known));
                    } catch (RuntimeException e) {
                        failed = true;
                        break;
                    }
                    if (got == null) {
                        stop = true;
                        break;
                    }
                    for (Show s : got) if (known.add(s.id)) fresh.add(s);
                }
                boolean done = stop;
                boolean retry = failed;
                a.runOnUiThread(() -> {
                    busy = false;
                    end = done && fresh.isEmpty();
                    ahead = fresh;
                    if (retry) {
                        new Handler(Looper.getMainLooper()).postDelayed(this::fetch, 3000);
                        return;
                    }
                    if (want && !ahead.isEmpty()) {
                        want = false;
                        more();
                    } else if (done && !fresh.isEmpty()) {
                        end = false;
                    }
                });
            });
        }
    }

    private void cardRow(LinearLayout col, String title, List<Show> list, boolean pick, List<Show> all, java.util.function.Function<java.util.Set<Integer>, List<Show>> pager, boolean tags) {
        Feed[] feedRef = new Feed[1];
        TextView head = Ui.text(a, 18, 500, Ui.WHITE);
        head.setText(title);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
        hlp.setMargins(Ui.dp(a, 16), Ui.dp(a, rowTop(col)), 0, Ui.dp(a, 12));
        if (all != null && !all.isEmpty()) {
            LinearLayout bar = new LinearLayout(a);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setClickable(true);
            bar.setFocusable(true);
            bar.addView(head, new LinearLayout.LayoutParams(0, -2, 1));
            ImageView arrow = Ui.icon(a, R.drawable.ic_arrow_left, 22, Ui.WHITE);
            arrow.setScaleType(ImageView.ScaleType.CENTER);
            arrow.setRotation(180);
            bar.addView(arrow, new LinearLayout.LayoutParams(Ui.dp(a, 36), Ui.dp(a, 28)));
            Feed feed = new Feed(all, pager, tags);
            list = feed.items;
            labelled = tags;
            bar.setOnClickListener(v -> openSheet(title, feed, tags));
            feedRef[0] = feed;
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
            bl.setMargins(Ui.dp(a, 16), hlp.topMargin, Ui.dp(a, 8), hlp.bottomMargin);
            col.addView(bar, bl);
        } else {
            col.addView(head, hlp);
        }
        HorizontalScrollView cs = new HorizontalScrollView(a);
        cs.setHorizontalScrollBarEnabled(false);
        cs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        cs.setClipToPadding(false);
        cs.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 4), 0);
        LinearLayout cr = new LinearLayout(a);
        cs.addView(cr);
        int first = Math.min(list.size(), 4);
        boolean tagged = labelled;
        labelled = false;
        for (int i = 0; i < first; i++) cr.addView(tagged ? tagged(card(list.get(i), pick)) : card(list.get(i), pick));
        Feed feed = feedRef[0];
        if (feed != null) {
            List<Show> shown = list;
            Runnable fill = () -> {
                int upto = Math.min(shown.size(), cr.getChildCount() + 12);
                for (int i = cr.getChildCount(); i < upto; i++) cr.addView(tagged ? tagged(card(shown.get(i), pick)) : card(shown.get(i), pick));
            };
            feed.watch.add(() -> {
                if (cr.isAttachedToWindow() && cs.getScrollX() + cs.getWidth() >= cr.getWidth() - Ui.dp(a, 600)) fill.run();
            });
            cs.setOnScrollChangeListener((v, x, y, ox, oy) -> {
                if (x > 0) feed.fetch();
                if (x <= 0 || x + cs.getWidth() < cr.getWidth() - Ui.dp(a, 600)) return;
                if (cr.getChildCount() < shown.size()) fill.run();
                else feed.more();
            });
        } else if (first < list.size()) {
            boolean[] added = new boolean[1];
            List<Show> rest = list;
            cs.setOnScrollChangeListener((v, x, y, ox, oy) -> {
                if (added[0] || x <= 0) return;
                added[0] = true;
                for (int i = first; i < rest.size(); i++) cr.addView(card(rest.get(i), pick));
            });
        }
        col.addView(cs);
    }

    private void continueRow(LinearLayout col, List<com.mancat.app.History.Item> list) {
        TextView head = Ui.text(a, 18, 500, Ui.WHITE);
        head.setText(com.mancat.app.L.t("Continue reading"));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
        hlp.setMargins(Ui.dp(a, 16), Ui.dp(a, rowTop(col)), 0, Ui.dp(a, 12));
        col.addView(head, hlp);
        HorizontalScrollView cs = new HorizontalScrollView(a);
        cs.setHorizontalScrollBarEnabled(false);
        cs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        cs.setClipToPadding(false);
        cs.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 4), 0);
        LinearLayout cr = new LinearLayout(a);
        cs.addView(cr);
        int first = Math.min(list.size(), 4);
        for (int i = 0; i < list.size(); i++) {
            com.mancat.app.History.Item h = list.get(i);
            if (i < first) cr.addView(resumeCard(h, cr, head, cs));
            SeriesActivity.prefetchQuiet(h.show);
            if (h.owner != h.show) SeriesActivity.prefetchQuiet(h.owner);
        }
        if (first < list.size()) {
            Runnable rest = () -> {
                cr.setTag(null);
                for (int i = first; i < list.size(); i++) cr.addView(resumeCard(list.get(i), cr, head, cs));
            };
            cr.setTag(rest);
            cs.setOnScrollChangeListener((v, x, y, ox, oy) -> {
                if (x > 0 && cr.getTag() == rest) rest.run();
            });
        }
        col.addView(cs);
    }

    private void freshRow(LinearLayout col, List<Show> list) {
        TextView head = Ui.text(a, 18, 500, Ui.WHITE);
        head.setText(com.mancat.app.L.t("Latest chapters"));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
        hlp.setMargins(Ui.dp(a, 16), Ui.dp(a, 24), 0, Ui.dp(a, 12));
        col.addView(head, hlp);
        HorizontalScrollView cs = new HorizontalScrollView(a);
        cs.setHorizontalScrollBarEnabled(false);
        cs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        cs.setClipToPadding(false);
        cs.setPadding(Ui.dp(a, 16), 0, Ui.dp(a, 4), 0);
        LinearLayout cr = new LinearLayout(a);
        cs.addView(cr);
        int first = Math.min(list.size(), 4);
        for (int i = 0; i < first; i++) cr.addView(freshCard(list.get(i)));
        if (first < list.size()) {
            boolean[] added = new boolean[1];
            cs.setOnScrollChangeListener((v, x, y, ox, oy) -> {
                if (added[0] || x <= 0) return;
                added[0] = true;
                for (int i = first; i < list.size(); i++) cr.addView(freshCard(list.get(i)));
            });
        }
        col.addView(cs);
    }

    private View freshCard(Show s) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        FrameLayout frame = new FrameLayout(a);
        frame.setBackground(Ui.round(a, 0xFF1A1A1A, 8));
        frame.setClipToOutline(true);
        ImageView img = new ImageView(a);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        String still = s.latest.still != null ? Api.img("w780", s.latest.still) : s.backdrop != null ? Api.img("w780", s.backdrop) : s.cover;
        Images.load(img, still, Ui.dp(a, 208));
        frame.addView(img, new FrameLayout.LayoutParams(-1, -1));
        ImageView play = new ImageView(a);
        play.setImageResource(R.drawable.ic_play);
        play.setColorFilter(Ui.WHITE);
        play.setPadding(Ui.dp(a, 9), Ui.dp(a, 9), Ui.dp(a, 9), Ui.dp(a, 9));
        play.setBackground(Ui.round(a, 0x99000000, 20));
        frame.addView(play, new FrameLayout.LayoutParams(Ui.dp(a, 40), Ui.dp(a, 40), Gravity.CENTER));
        col.addView(frame, new LinearLayout.LayoutParams(Ui.dp(a, 208), Ui.dp(a, 117)));
        TextView t = Ui.line(a, 14, 500, Ui.WHITE);
        t.setText(s.title);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(Ui.dp(a, 208), -2);
        tlp.topMargin = Ui.dp(a, 9);
        col.addView(t, tlp);
        TextView sub = Ui.line(a, 12, 400, Ui.DIM);
        sub.setText(s.latest.label());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(Ui.dp(a, 208), -2);
        slp.topMargin = Ui.dp(a, 5);
        col.addView(sub, slp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginEnd(Ui.dp(a, 12));
        col.setLayoutParams(lp);
        col.setOnClickListener(v -> SeriesActivity.playLatest(a, s));
        col.setOnLongClickListener(v -> {
            open(s);
            return true;
        });
        SeriesActivity.warmOn(col, s.id);
        return col;
    }

    private View resumeCard(com.mancat.app.History.Item h, LinearLayout row, View head, View scroll) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        FrameLayout frame = new FrameLayout(a);
        frame.setBackground(Ui.round(a, 0xFF1A1A1A, 8));
        frame.setClipToOutline(true);
        ImageView img = new ImageView(a);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        int w = Ui.dp(a, 118);
        String own = App.prefs().cover(h.show);
        Images.load(img, own != null ? own : h.poster != null ? h.poster : h.playImage(), w);
        frame.addView(img, new FrameLayout.LayoutParams(-1, -1));
        float f = h.fraction();
        if (f > 0) {
            View track = new View(a);
            track.setBackgroundColor(0x4DFFFFFF);
            frame.addView(track, new FrameLayout.LayoutParams(-1, Ui.dp(a, 3), Gravity.BOTTOM));
            View fill = new View(a);
            fill.setBackgroundColor(Ui.WHITE);
            frame.addView(fill, new FrameLayout.LayoutParams(Math.max(Ui.dp(a, 4), (int) (w * f)), Ui.dp(a, 3), Gravity.BOTTOM));
        }
        col.addView(frame, new LinearLayout.LayoutParams(w, Ui.dp(a, 177)));
        TextView t = Ui.line(a, 14, 500, Ui.WHITE);
        t.setText(h.title);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(w, -2);
        tlp.topMargin = Ui.dp(a, 9);
        col.addView(t, tlp);
        TextView sub = Ui.line(a, 12, 400, Ui.DIM);
        sub.setText(h.playLabel());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(w, -2);
        slp.topMargin = Ui.dp(a, 5);
        col.addView(sub, slp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginEnd(Ui.dp(a, 12));
        col.setLayoutParams(lp);
        col.setOnClickListener(v -> SeriesActivity.resume(a, h));
        col.setOnLongClickListener(v -> {
            com.mancat.app.History.remove(h.show);
            row.removeView(col);
            if (row.getChildCount() == 0 && row.getTag() instanceof Runnable) ((Runnable) row.getTag()).run();
            if (row.getChildCount() == 0) {
                head.setVisibility(View.GONE);
                scroll.setVisibility(View.GONE);
            }
            android.widget.Toast.makeText(a, com.mancat.app.L.f("%s removed from the list", h.title), android.widget.Toast.LENGTH_SHORT).show();
            return true;
        });
        return col;
    }

    private View card(Show s, boolean pick) {
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        ImageView img = new ImageView(a);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setBackground(Ui.round(a, 0xFF1A1A1A, 8));
        img.setClipToOutline(true);
        int w = Ui.dp(a, pick ? 118 : 208);
        String still = pick ? s.art()
                : s.latest != null && s.latest.still != null ? Api.img("w780", s.latest.still) : s.backdrop != null ? Api.img("w780", s.backdrop) : s.cover;
        Images.load(img, still, w);
        col.addView(img, new LinearLayout.LayoutParams(w, pick ? Ui.dp(a, 177) : Ui.dp(a, 117)));
        TextView t = Ui.line(a, 14, 500, Ui.WHITE);
        t.setText(s.title);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(w, -2);
        tlp.topMargin = Ui.dp(a, 9);
        col.addView(t, tlp);
        TextView sub = Ui.line(a, 12, 400, Ui.DIM);
        sub.setText(pick ? s.pickMeta() : s.latest != null ? s.latest.label() : "");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(w, -2);
        slp.topMargin = Ui.dp(a, 5);
        col.addView(sub, slp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginEnd(Ui.dp(a, 12));
        col.setLayoutParams(lp);
        col.setOnClickListener(v -> open(s));
        SeriesActivity.warmOn(col, s.id);
        return col;
    }

    private void open(Show s) {
        if (s == null) return;
        SeriesActivity.PREVIEW.putIfAbsent(s.id, s);
        SeriesActivity.open(a, s.id);
    }

    private FrameLayout sheet;
    private DragSheet sheetPanel;

    boolean closeSheet() {
        FrameLayout s = sheet;
        DragSheet p = sheetPanel;
        if (s == null) return false;
        sheet = null;
        sheetPanel = null;
        if (p != null) p.animate().translationY(p.full).setDuration(200).start();
        s.animate().alpha(0f).setDuration(200).withEndAction(() -> {
            if (s.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) s.getParent()).removeView(s);
        }).start();
        return true;
    }

    private void openSheet(String title, Feed feed, boolean personal) {
        List<Show> list = feed.items;
        if (sheet != null) return;
        feed.fetch();
        FrameLayout root = a.findViewById(android.R.id.content);
        if (root == null) return;
        FrameLayout over = new FrameLayout(a);
        View dim = new View(a);
        dim.setBackgroundColor(0x99000000);
        dim.setOnClickListener(v -> closeSheet());
        over.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        int h = (int) (a.getResources().getDisplayMetrics().heightPixels * 0.94f);
        DragSheet p = new DragSheet(a, h, dim, this::closeSheet);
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
        TextView t = Ui.text(a, 18, 600, Ui.WHITE);
        t.setText(title);
        head.addView(t, new LinearLayout.LayoutParams(-2, -2));
        TextView count = Ui.text(a, 14, 400, Ui.DIM);
        count.setText(String.valueOf(list.size()));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -2, 1);
        cl.setMarginStart(Ui.dp(a, 10));
        head.addView(count, cl);
        p.addView(head);
        View likes = personal ? likes() : new View(a);
        likes.setBackgroundColor(0xFF141414);
        int gap = Ui.dp(a, 8);
        int side = Ui.dp(a, 12);
        int cell = (a.getResources().getDisplayMetrics().widthPixels - side * 2 - gap * 2) / 3;
        android.widget.GridView grid = new android.widget.GridView(a);
        p.grid = grid;
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(gap);
        grid.setVerticalSpacing(Ui.dp(a, 14));
        grid.setStretchMode(android.widget.GridView.STRETCH_COLUMN_WIDTH);
        grid.setPadding(side, 0, side, Ui.dp(a, 24) + (int) (h * 0.35f));
        grid.setClipToPadding(false);
        grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grid.setVerticalScrollBarEnabled(false);
        grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        grid.setAdapter(new android.widget.BaseAdapter() {
            @Override
            public int getCount() {
                return list.size();
            }

            @Override
            public Object getItem(int i) {
                return list.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View old, android.view.ViewGroup parent) {
                LinearLayout c = old instanceof LinearLayout ? (LinearLayout) old : null;
                if (c == null) {
                    c = new LinearLayout(a);
                    c.setOrientation(LinearLayout.VERTICAL);
                    ImageView img = new ImageView(a);
                    img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    img.setBackground(Ui.round(a, 0xFF1A1A1A, 8));
                    img.setClipToOutline(true);
                    img.setLayoutParams(new LinearLayout.LayoutParams(-1, cell * 3 / 2));
                    c.addView(new FrameLayout(a), new LinearLayout.LayoutParams(-1, cell * 3 / 2));
                    ((FrameLayout) c.getChildAt(0)).addView(img);
                    TextView name = Ui.line(a, 13, 500, Ui.WHITE);
                    LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
                    nl.topMargin = Ui.dp(a, 6);
                    c.addView(name, nl);
                }
                Show s = list.get(i);
                FrameLayout frame = (FrameLayout) c.getChildAt(0);
                ImageView img = (ImageView) frame.getChildAt(0);
                Images.load(img, s.art(), cell);
                c.removeViewAt(0);
                img.setLayoutParams(new LinearLayout.LayoutParams(-1, cell * 3 / 2));
                frame.removeView(img);
                c.addView(overlay(img), 0);
                ((TextView) c.getChildAt(1)).setText(s.title);
                return c;
            }
        });
        grid.setOnItemClickListener((pa, v, i, idx) -> open(list.get(i)));
        int bottomPad = grid.getPaddingBottom();
        likes.addOnLayoutChangeListener((v, l, t2, r2, b, ol, ot, or, ob) -> {
            int hh = v.getHeight();
            if (grid.getPaddingTop() != hh) grid.setPadding(side, hh, side, bottomPad);
        });
        Runnable[] slide = new Runnable[1];
        slide[0] = () -> {
            int hh = likes.getHeight();
            int off = hh;
            if (grid.getChildCount() > 0 && grid.getFirstVisiblePosition() == 0) off = Math.max(0, grid.getPaddingTop() - grid.getChildAt(0).getTop());
            likes.setTranslationY(-Math.min(hh, off));
        };
        Runnable grew = () -> {
            if (sheetPanel != p) return;
            ((android.widget.BaseAdapter) grid.getAdapter()).notifyDataSetChanged();
            count.setText(String.valueOf(list.size()));
        };
        feed.watch.add(grew);
        grid.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(android.widget.AbsListView v, int st) {
            }

            @Override
            public void onScroll(android.widget.AbsListView v, int first, int visible, int total) {
                slide[0].run();
                if (total > 0 && first + visible >= total - 18) feed.more();
            }
        });
        FrameLayout area = new FrameLayout(a);
        area.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        area.addView(likes, new FrameLayout.LayoutParams(-1, personal ? -2 : 0, Gravity.TOP));
        p.addView(area, new LinearLayout.LayoutParams(-1, 0, 1));
        over.addView(p, new FrameLayout.LayoutParams(-1, h, Gravity.BOTTOM));
        root.addView(over, new FrameLayout.LayoutParams(-1, -1));
        sheet = over;
        sheetPanel = p;
        dim.setAlpha(0f);
        dim.animate().alpha(1f).setDuration(200).start();
        p.setTranslationY(h);
        p.animate().translationY(p.half).setDuration(280).setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start();
        for (int i = 0; i < Math.min(3, list.size()); i++) SeriesActivity.prefetchQuiet(list.get(i).id);
    }
}
