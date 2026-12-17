package com.mancat.ui;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class FilterSheet {
    interface Done {
        void apply(String genre, String sort);
    }

    static final String[] SORTS = {"", "popular", "score", "new", "title"};
    private static final String[] SORT_NAMES = {"Trending", "Popular", "Top rated", "Newest", "A-Z"};
    private static final String[] KINDS = {"Manga", "Manhwa", "Manhua"};
    private static final String ONE_SHOT = "One-Shot";
    static final String RELEASING = "status:RELEASING";
    static final String FINISHED = "status:FINISHED";
    private static final String[] GENRES = {"Action", "Adventure", "Comedy", "Drama", "Ecchi", "Fantasy", "Horror", "Mahou Shoujo",
            "Mecha", "Music", "Mystery", "Psychological", "Romance", "Sci-Fi", "Slice of Life", "Sports", "Supernatural", "Thriller"};
    private static List<String> tags;
    private static List<String> adultTags;

    private static synchronized void load(Activity a) {
        if (tags != null) return;
        List<String> plain = new ArrayList<>();
        List<String> adult = new ArrayList<>();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(a.getAssets().open("tags.txt"), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) {
                int at = line.lastIndexOf('\t');
                if (at <= 0) continue;
                String name = line.substring(0, at);
                if (line.charAt(at + 1) != '0') adult.add(name);
                else plain.add(name);
            }
        } catch (java.io.IOException ignored) {
        }
        for (String g : GENRES) plain.remove(g);
        adult.sort(String.CASE_INSENSITIVE_ORDER);
        tags = plain;
        adultTags = adult;
    }

    private final Activity a;
    private final FrameLayout host;
    private final Done done;
    private final String was;
    private final String wasSort;
    private final List<String> picks = new ArrayList<>();
    private String sort;
    private FrameLayout over;
    private DragSheet panel;
    private LinearLayout body;
    private TextView reset;
    private String needle = "";
    private static final java.util.regex.Pattern NON_WORD = java.util.regex.Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final java.util.regex.Pattern SPACES = java.util.regex.Pattern.compile("\\s+");
    private static final int SEARCH_CAP = 60;
    private static final java.util.Map<String, String[]> WORDS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, String> LABELS = new java.util.concurrent.ConcurrentHashMap<>();
    private final android.os.Handler typing = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable refill = this::fill;
    private String[] needleWords = new String[0];
    private static final java.util.Map<String, String> SAME = new java.util.HashMap<>();

    static {
        for (String w : new String[]{"girl", "girls", "woman", "women", "female", "females", "heroine", "lady", "ladies"}) SAME.put(w, "~f");
        for (String w : new String[]{"boy", "boys", "man", "men", "male", "males", "guy", "guys"}) SAME.put(w, "~m");
        for (String w : new String[]{"muscle", "muscles", "muscular", "muscly", "buff"}) SAME.put(w, "~muscle");
    }

    private static boolean wordHit(String w, String x) {
        if (x.startsWith(w) || w.startsWith(x) && x.length() >= 4) return true;
        String a = SAME.get(w);
        if (a != null && a.equals(SAME.get(x))) return true;
        int n = Math.min(w.length(), x.length());
        int k = 0;
        while (k < n && w.charAt(k) == x.charAt(k)) k++;
        return k >= 5;
    }
    private final List<Runnable> styles = new ArrayList<>();

    private FilterSheet(Activity a, FrameLayout host, String genre, String sort, Done done) {
        this.a = a;
        this.host = host;
        this.done = done;
        this.was = genre;
        this.wasSort = sort;
        this.sort = sort;
        for (String p : genre.split("\\|")) if (!p.isEmpty() && !picks.contains(p)) picks.add(p);
        load(a);
        build();
    }

    static FilterSheet open(Activity a, FrameLayout host, String genre, String sort, Done done) {
        return new FilterSheet(a, host, genre, sort, done);
    }

    static String join(List<String> picks) {
        List<String> out = new ArrayList<>();
        for (String k : KINDS) if (picks.contains(k)) out.add(k);
        if (picks.contains(ONE_SHOT)) out.add(ONE_SHOT);
        for (String s : new String[]{RELEASING, FINISHED}) if (picks.contains(s)) out.add(s);
        for (String p : picks) if (!out.contains(p)) out.add(p);
        return String.join("|", out);
    }

    static String label(String pick) {
        if (RELEASING.equals(pick)) return com.mancat.app.L.t("Ongoing");
        if (FINISHED.equals(pick)) return com.mancat.app.L.t("Finished");
        if (ONE_SHOT.equals(pick)) return com.mancat.app.L.t("One-shot");
        if (com.mancat.local.SiteTags.only(pick)) return pick;
        return com.mancat.api.Genres.tr(pick);
    }

    static String sortLabel(String sort) {
        for (int i = 0; i < SORTS.length; i++) if (SORTS[i].equals(sort)) return com.mancat.app.L.t(SORT_NAMES[i]);
        return "";
    }

    private void build() {
        over = new FrameLayout(a);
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
        head.setPadding(Ui.dp(a, 20), Ui.dp(a, 10), Ui.dp(a, 12), Ui.dp(a, 8));
        TextView title = Ui.text(a, 18, 600, Ui.WHITE);
        title.setText(com.mancat.app.L.t("Filters"));
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        reset = Ui.text(a, 14, 500, Ui.DIM);
        reset.setText(com.mancat.app.L.t("Reset"));
        reset.setPadding(Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 8));
        reset.setOnClickListener(v -> {
            picks.clear();
            sort = "";
            fill();
        });
        head.addView(reset);
        TextView show = Ui.text(a, 14, 600, 0xFF0F0F0F);
        show.setText(com.mancat.app.L.t("Show results"));
        show.setGravity(Gravity.CENTER);
        show.setPadding(Ui.dp(a, 14), 0, Ui.dp(a, 14), 0);
        show.setBackground(Ui.round(a, Ui.WHITE, 8));
        show.setOnClickListener(v -> close());
        LinearLayout.LayoutParams shl = new LinearLayout.LayoutParams(-2, Ui.dp(a, 34));
        shl.setMarginStart(Ui.dp(a, 6));
        head.addView(show, shl);
        p.addView(head);
        android.widget.EditText find = new android.widget.EditText(a);
        find.setHint(com.mancat.app.L.t("Search categories"));
        find.setHintTextColor(0xFF8C8C8C);
        find.setTextColor(Ui.WHITE);
        find.setTextSize(14);
        find.setSingleLine(true);
        find.setPadding(Ui.dp(a, 12), 0, Ui.dp(a, 12), 0);
        find.setBackground(Ui.round(a, 0xFF1F1F1F, 8));
        find.setOnFocusChangeListener((v, has) -> {
            if (has && panel != null) panel.animate().translationY(0).setDuration(200).start();
        });
        find.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int s, int b, int n) {
            }

            public void onTextChanged(CharSequence c, int s, int b, int n) {
            }

            public void afterTextChanged(android.text.Editable e) {
                needle = e.toString().trim().toLowerCase(java.util.Locale.ROOT);
                needleWords = SPACES.split(needle.replace('-', ' '));
                typing.removeCallbacks(refill);
                typing.postDelayed(refill, 180);
            }
        });
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, Ui.dp(a, 40));
        fl.setMargins(Ui.dp(a, 20), 0, Ui.dp(a, 20), Ui.dp(a, 6));
        p.addView(find, fl);
        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipToPadding(false);
        p.grid = scroll;
        body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Ui.dp(a, 20), Ui.dp(a, 4), Ui.dp(a, 20), Ui.dp(a, 24) + (int) (h * 0.35f));
        scroll.addView(body, new FrameLayout.LayoutParams(-1, -2));
        p.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        fill();
        over.addView(p, new FrameLayout.LayoutParams(-1, h, Gravity.BOTTOM));
        host.addView(over, new FrameLayout.LayoutParams(-1, -1));
        dim.setAlpha(0f);
        dim.animate().alpha(1f).setDuration(200).start();
        p.setTranslationY(h);
        p.animate().translationY(p.half).setDuration(280).setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start();
    }

    private void fill() {
        body.removeAllViews();
        styles.clear();
        reset.setAlpha(picks.isEmpty() && sort.isEmpty() ? 0.4f : 1f);
        if (needle.isEmpty()) {
            Flow sorts = section("Sort by");
            for (int i = 0; i < SORTS.length; i++) {
                String s = SORTS[i];
                sorts.addView(chip(com.mancat.app.L.t(SORT_NAMES[i]), () -> sort.equals(s), () -> sort = s));
            }
            Flow kinds = section("Type");
            for (String k : KINDS) kinds.addView(chip(label(k), () -> picks.contains(k), () -> only(k, KINDS)));
            kinds.addView(chip(label(ONE_SHOT), () -> picks.contains(ONE_SHOT), () -> toggle(ONE_SHOT)));
            Flow states = section("Status");
            for (String s : new String[]{RELEASING, FINISHED}) states.addView(chip(label(s), () -> picks.contains(s), () -> only(s, new String[]{RELEASING, FINISHED})));
        }
        List<String> genres = new ArrayList<>(Arrays.asList(GENRES));
        boolean mature = com.mancat.app.App.prefs().mature();
        if (mature) genres.add("Hentai");
        group("Genres", genres);
        group("Tags", tags);
        List<String> more = new ArrayList<>(com.mancat.local.MuTags.labels(mature));
        if (needle.isEmpty() && more.size() > 120) {
            List<String> keep = new ArrayList<>();
            for (String p : picks) if (more.contains(p)) keep.add(p);
            for (String m : more) if (keep.size() < 120 && !keep.contains(m)) keep.add(m);
            more = keep;
        }
        more.sort(String.CASE_INSENSITIVE_ORDER);
        group("More tags", more);
        if (mature) group("18+ tags", adultTags);
    }

    private void group(String name, List<String> names) {
        List<String> shown = new ArrayList<>();
        for (String n : names) {
            if (!needle.isEmpty() && shown.size() >= SEARCH_CAP) break;
            if (needle.isEmpty() || picks.contains(n) || hits(n) || hits(cachedLabel(n))) shown.add(n);
        }
        if (shown.isEmpty()) return;
        Flow f = section(name);
        for (String n : shown) f.addView(chip(label(n), () -> picks.contains(n), () -> toggle(n)));
    }

    private static String cachedLabel(String name) {
        String l = LABELS.get(name);
        if (l == null) {
            l = label(name);
            LABELS.put(name, l);
        }
        return l;
    }

    private boolean hits(String name) {
        String[] words = WORDS.get(name);
        if (words == null) {
            String low = name.toLowerCase(java.util.Locale.ROOT).replace('-', ' ');
            String[] split = NON_WORD.split(low);
            words = new String[split.length + 1];
            words[0] = low;
            System.arraycopy(split, 0, words, 1, split.length);
            WORDS.put(name, words);
        }
        if (words[0].contains(needle)) return true;
        for (String w : needleWords) {
            if (w.isEmpty()) continue;
            boolean any = false;
            for (int i = 1; i < words.length && !any; i++) {
                String x = words[i];
                if (wordHit(w, x)) any = true;
            }
            if (!any) return false;
        }
        return true;
    }

    private void only(String pick, String[] group) {
        boolean had = picks.contains(pick);
        picks.removeAll(Arrays.asList(group));
        if (!had) picks.add(pick);
    }

    private void toggle(String pick) {
        if (!picks.remove(pick)) picks.add(pick);
    }

    private Flow section(String name) {
        TextView t = Ui.text(a, 13, 600, Ui.DIM);
        t.setText(com.mancat.app.L.t(name));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.topMargin = Ui.dp(a, body.getChildCount() == 0 ? 6 : 20);
        tl.bottomMargin = Ui.dp(a, 10);
        body.addView(t, tl);
        Flow f = new Flow(a, Ui.dp(a, 8));
        body.addView(f, new LinearLayout.LayoutParams(-1, -2));
        return f;
    }

    private View chip(String text, java.util.function.BooleanSupplier state, Runnable tap) {
        TextView c = Ui.line(a, 14, 400, Ui.WHITE);
        c.setText(text);
        c.setGravity(Gravity.CENTER);
        c.setPadding(Ui.dp(a, 14), 0, Ui.dp(a, 14), 0);
        c.setLayoutParams(new ViewGroup.LayoutParams(-2, Ui.dp(a, 36)));
        c.setFocusable(true);
        Runnable paint = () -> {
            boolean on = state.getAsBoolean();
            if (Boolean.valueOf(on).equals(c.getTag())) return;
            c.setTag(on);
            c.setTextColor(on ? 0xFF0F0F0F : Ui.WHITE);
            c.setTypeface(android.graphics.Typeface.create(on ? "sans-serif-medium" : "sans-serif", android.graphics.Typeface.NORMAL));
            c.setBackground(on ? Ui.round(a, Ui.WHITE, 8) : Ui.round(a, 0x1EFFFFFF, 8));
        };
        paint.run();
        styles.add(paint);
        c.setOnClickListener(v -> {
            tap.run();
            for (Runnable s : styles) s.run();
            reset.setAlpha(picks.isEmpty() && sort.isEmpty() ? 0.4f : 1f);
        });
        return c;
    }

    boolean open() {
        return over != null;
    }

    void close() {
        FrameLayout s = over;
        DragSheet p = panel;
        if (s == null) return;
        over = null;
        panel = null;
        if (p != null) p.animate().translationY(p.full).setDuration(200).start();
        s.animate().alpha(0f).setDuration(200).withEndAction(() -> host.removeView(s)).start();
        String genre = join(picks);
        if (!genre.equals(was) || !sort.equals(wasSort)) done.apply(genre, sort);
    }

    static final class Flow extends ViewGroup {
        private final int gap;

        Flow(android.content.Context c, int gap) {
            super(c);
            this.gap = gap;
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            int width = MeasureSpec.getSize(ws);
            int x = 0;
            int y = 0;
            int row = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                LayoutParams lp = v.getLayoutParams();
                v.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST),
                        lp.height > 0 ? MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY) : MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                if (x > 0 && x + v.getMeasuredWidth() > width) {
                    x = 0;
                    y += row + gap;
                    row = 0;
                }
                x += v.getMeasuredWidth() + gap;
                row = Math.max(row, v.getMeasuredHeight());
            }
            setMeasuredDimension(width, y + row);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int width = r - l;
            int x = 0;
            int y = 0;
            int row = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                int w = v.getMeasuredWidth();
                if (x > 0 && x + w > width) {
                    x = 0;
                    y += row + gap;
                    row = 0;
                }
                v.layout(x, y, x + w, y + v.getMeasuredHeight());
                x += w + gap;
                row = Math.max(row, v.getMeasuredHeight());
            }
        }
    }
}
