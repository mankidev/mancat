package com.mancat.ui;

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
import com.mancat.image.Images;
import com.mancat.local.Booru;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class CharacterGallery {
    private static final int THUMB = 360;
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(com.mancat.app.Pools.low("character-gallery"));
    private static final ExecutorService TAP = Executors.newSingleThreadExecutor(com.mancat.app.Pools.low("character-tap"));
    private static final java.util.Map<String, Object[]> READY = new java.util.concurrent.ConcurrentHashMap<>();

    private final SeriesActivity a;
    private final FrameLayout root;
    private final Show.Cast who;
    private final List<String> titles;
    private final List<Booru.Pic> pics = new ArrayList<>();
    private FrameLayout sheet;
    private DragSheet panel;
    private FrameLayout viewer;
    private ImageView big;
    private BaseAdapter adapter;
    private Spinner spin;
    private TextView count;
    private TextView empty;
    private String tag;
    private int page;
    private boolean busy;
    private boolean done;
    private int at;

    private CharacterGallery(SeriesActivity a, FrameLayout root, Show.Cast who, List<String> titles) {
        this.a = a;
        this.root = root;
        this.who = who;
        this.titles = titles;
    }

    private static List<String> titles(Show show) {
        List<String> titles = new ArrayList<>();
        for (String t : new String[]{show.title, show.romaji}) if (t != null && !t.isEmpty() && !titles.contains(t)) titles.add(t);
        for (String t : show.names) if (titles.size() < 6 && !titles.contains(t)) titles.add(t);
        return titles;
    }

    private static String key(Show.Cast who, List<String> titles) {
        return who.character + "|" + titles;
    }

    private static Object[] resolve(Show.Cast who, List<String> titles) {
        String k = key(who, titles);
        Object[] hit = READY.get(k);
        if (hit != null) return hit;
        try {
            List<String> names = new java.util.ArrayList<>();
            names.add(who.character);
            names.addAll(who.characterAlt);
            String tag = Booru.tag(names, titles);
            List<Booru.Pic> first = tag == null ? null : Booru.pictures(tag, 0);
            Object[] r = new Object[]{first == null || first.isEmpty() ? null : tag, first};
            READY.put(k, r);
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    interface Opened {
        void on(CharacterGallery g);
    }

    private static int asked;

    boolean shown() {
        return sheet != null;
    }

    static void open(SeriesActivity a, FrameLayout root, Show.Cast who, Show show, Opened done) {
        int mine = ++asked;
        List<String> titles = titles(show);
        Object[] r = READY.get(key(who, titles));
        if (r != null) {
            if (r[0] != null) done.on(start(a, root, who, titles, r));
            return;
        }
        TAP.execute(() -> {
            Object[] got;
            Booru.urgent(true);
            try {
                got = resolve(who, titles);
            } finally {
                Booru.urgent(false);
            }
            if (got == null || got[0] == null) return;
            a.runOnUiThread(() -> {
                if (!a.isFinishing() && mine == asked) done.on(start(a, root, who, titles, got));
            });
        });
    }

    @SuppressWarnings("unchecked")
    private static CharacterGallery start(SeriesActivity a, FrameLayout root, Show.Cast who, List<String> titles, Object[] r) {
        CharacterGallery g = new CharacterGallery(a, root, who, titles);
        g.tag = (String) r[0];
        g.pics.addAll((List<Booru.Pic>) r[1]);
        g.page = 1;
        g.build();
        g.more();
        return g;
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

    private void build() {
        FrameLayout over = new FrameLayout(a);
        View dim = new View(a);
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
        head.setPadding(Ui.dp(a, 20), Ui.dp(a, 12), Ui.dp(a, 20), Ui.dp(a, 14));
        int face = Ui.dp(a, 44);
        ImageView img = new ImageView(a);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable oval = new GradientDrawable();
        oval.setShape(GradientDrawable.OVAL);
        oval.setColor(0xFF262626);
        img.setBackground(oval);
        img.setClipToOutline(true);
        Images.load(img, who.characterImage, face);
        head.addView(img, new LinearLayout.LayoutParams(face, face));
        LinearLayout names = new LinearLayout(a);
        names.setOrientation(LinearLayout.VERTICAL);
        TextView title = Ui.text(a, 18, 600, Ui.WHITE);
        title.setText(who.character);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        names.addView(title);
        count = Ui.text(a, 13, 400, Ui.DIM);
        count.setText(who.characterNative == null ? "" : who.characterNative);
        names.addView(count);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(0, -2, 1);
        nl.setMarginStart(Ui.dp(a, 12));
        head.addView(names, nl);
        spin = new Spinner(a, 3);
        head.addView(spin, new LinearLayout.LayoutParams(Ui.dp(a, 22), Ui.dp(a, 22)));
        p.addView(head);
        int gap = Ui.dp(a, 4);
        int side = Ui.dp(a, 12);
        int cell = (a.getResources().getDisplayMetrics().widthPixels - side * 2 - gap * 2) / 3;
        FrameLayout body = new FrameLayout(a);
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
        adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return pics.size();
            }

            @Override
            public Object getItem(int i) {
                return pics.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View old, ViewGroup parent) {
                ImageView v = old instanceof ImageView ? (ImageView) old : new ImageView(a);
                v.setScaleType(ImageView.ScaleType.CENTER_CROP);
                v.setBackground(Ui.round(a, 0x1FFFFFFF, 6));
                v.setClipToOutline(true);
                v.setLayoutParams(new AbsListView.LayoutParams(-1, cell * 4 / 3));
                v.animate().cancel();
                v.setAlpha(1f);
                Images.load(v, pics.get(i).thumb, THUMB);
                return v;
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
        body.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        empty = Ui.text(a, 14, 400, Ui.DIM);
        empty.setGravity(Gravity.CENTER);
        empty.setText(com.mancat.app.L.t("No pictures found"));
        empty.setVisibility(View.GONE);
        FrameLayout.LayoutParams el = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        el.topMargin = Ui.dp(a, 60);
        body.addView(empty, el);
        p.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        over.addView(p, new FrameLayout.LayoutParams(-1, h, Gravity.BOTTOM));
        root.addView(over, new FrameLayout.LayoutParams(-1, -1));
        sheet = over;
        dim.setAlpha(0f);
        dim.animate().alpha(1f).setDuration(200).start();
        p.setTranslationY(h);
        p.animate().translationY(p.half).setDuration(280).setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start();
    }

    private void more() {
        if (busy || done || sheet == null) return;
        busy = true;
        spin.setVisibility(View.VISIBLE);
        int want = page;
        WORK.execute(() -> {
            List<Booru.Pic> got = null;
            boolean end = false;
            Booru.urgent(true);
            try {
                if (tag == null) tag = Booru.tag(who.character, titles);
                if (tag == null) end = true;
                else {
                    got = Booru.pictures(tag, want);
                    if (got == null) end = true;
                }
            } catch (Exception e) {
                end = pics.isEmpty();
            } finally {
                Booru.urgent(false);
            }
            List<Booru.Pic> add = got;
            boolean last = end;
            a.runOnUiThread(() -> {
                busy = false;
                if (sheet == null) return;
                if (add != null) {
                    pics.addAll(add);
                    page = want + 1;
                    adapter.notifyDataSetChanged();
                }
                done = last;
                spin.setVisibility(View.GONE);
                empty.setVisibility(done && pics.isEmpty() ? View.VISIBLE : View.GONE);
                if (!done && pics.size() < 12) more();
            });
        });
    }

    private void close() {
        FrameLayout s = sheet;
        if (s == null) return;
        sheet = null;
        closeViewer();
        DragSheet p = panel;
        panel = null;
        if (p != null) p.animate().translationY(p.full).setDuration(200).start();
        s.animate().alpha(0f).setDuration(200).withEndAction(() -> root.removeView(s)).start();
    }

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
        if (big == null || index < 0 || index >= pics.size()) return;
        at = index;
        Booru.Pic p = pics.get(index);
        Images.progressive(big, p.thumb, THUMB, p.full, a.getResources().getDisplayMetrics().widthPixels);
        if (index >= pics.size() - 6) more();
    }

    private void closeViewer() {
        View v = viewer;
        if (v == null) return;
        viewer = null;
        big = null;
        v.animate().alpha(0f).setDuration(160).withEndAction(() -> root.removeView(v)).start();
    }
}
