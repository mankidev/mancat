package com.mancat.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mancat.R;
import com.mancat.api.Api;
import com.mancat.api.Show;
import com.mancat.app.App;
import com.mancat.image.Images;

import java.util.ArrayList;
import java.util.List;

public final class StackActivity extends Activity {
    private LinearLayout col;
    private LinearLayout row;
    private int count;
    private int page;
    private boolean more = true;
    private boolean busy;

    static void genre(Context c, String g) {
        Intent i = new Intent(c, StackActivity.class);
        i.putExtra("genre", g);
        i.putExtra("title", com.mancat.api.Genres.tr(g));
        c.startActivity(i);
    }

    static void staff(Context c, com.mancat.api.Show.Staff st) {
        Intent i = new Intent(c, StackActivity.class);
        i.putExtra("genre", "staff:" + (st.aid > 0 ? "id:" + st.aid : st.name));
        i.putExtra("title", st.name);
        c.startActivity(i);
    }

    static void open(Context c, Api.Stack s) {
        Intent i = new Intent(c, StackActivity.class);
        i.putExtra("id", s.id);
        i.putExtra("title", s.title);
        i.putExtra("by", s.by);
        i.putExtra("about", s.about);
        i.putExtra("user", s.user);
        c.startActivity(i);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!Ui.isTv(this)) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        Intent in = getIntent();
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setVerticalScrollBarEnabled(false);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 16), statusBar() + Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 48));
        scroll.addView(col);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = Ui.icon(this, R.drawable.ic_arrow_left, 24, Ui.WHITE);
        back.setScaleType(ImageView.ScaleType.CENTER);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        TextView h = Ui.text(this, 22, 700, Ui.WHITE);
        String heading = in.getStringExtra("title");
        h.setText(heading);
        if (heading != null) {
            Stacks.warmTitles(java.util.Collections.singletonList(heading));
            Stacks.toggleTitle(h, heading);
        }
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(0, -2, 1);
        hl.setMarginStart(Ui.dp(this, 6));
        head.addView(h, hl);
        col.addView(head);
        String by = in.getStringExtra("by");
        if (by != null && !by.isEmpty()) {
            String user = in.getStringExtra("user");
            boolean link = user != null && !user.isEmpty();
            LinearLayout who = new LinearLayout(this);
            who.setGravity(Gravity.CENTER_VERTICAL);
            who.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 14), Ui.dp(this, 6));
            ImageView face = new ImageView(this);
            face.setScaleType(ImageView.ScaleType.CENTER_CROP);
            face.setBackground(Ui.round(this, 0x1FFFFFFF, 18));
            face.setClipToOutline(true);
            if (link) who.addView(face, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
            LinearLayout names = new LinearLayout(this);
            names.setOrientation(LinearLayout.VERTICAL);
            TextView b = Ui.text(this, 14, 600, link ? Ui.WHITE : 0x99FFFFFF);
            b.setText(link ? user.substring(user.indexOf(':') + 1) : by);
            b.setSingleLine(true);
            names.addView(b);
            if (link) {
                TextView src = Ui.text(this, 12, 400, 0x99FFFFFF);
                src.setText(user.startsWith("shiki:") ? "Shikimori" : user.startsWith("bgm:") ? "Bangumi" : "MyAnimeList");
                names.addView(src);
            }
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, -2);
            nl.setMarginStart(link ? Ui.dp(this, 10) : 0);
            who.addView(names, nl);
            if (link) {
                who.setBackground(Ui.round(this, 0x14FFFFFF, 24));
                who.setOnClickListener(v -> ProfileActivity.open(this, user));
                String known = com.mancat.app.Library.avatar(user);
                if (known != null) Images.load(face, known, Ui.dp(this, 36));
                else SeriesActivity.FRONT.execute(() -> {
                    try {
                        Api.Profile p = App.api().profile(user);
                        if (p.avatar == null) return;
                        com.mancat.app.Library.setAvatar(user, p.avatar);
                        runOnUiThread(() -> {
                            if (!isFinishing()) Images.load(face, p.avatar, Ui.dp(this, 36));
                        });
                    } catch (Exception ignored) {
                    }
                });
            }
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
            if (!link) who.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            bl.topMargin = Ui.dp(this, 6);
            col.addView(who, bl);
        }
        String about = in.getStringExtra("about");
        if (about != null && !about.isEmpty()) {
            TextView ab = Ui.text(this, 14, 400, 0xCCFFFFFF);
            ab.setText(about);
            ab.setMaxLines(4);
            ab.setEllipsize(android.text.TextUtils.TruncateAt.END);
            ab.setOnClickListener(v -> ab.setMaxLines(ab.getMaxLines() == 4 ? 200 : 4));
            LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, -2);
            al.topMargin = Ui.dp(this, 12);
            col.addView(ab, al);
        }
        View gapView = new View(this);
        col.addView(gapView, new LinearLayout.LayoutParams(-1, Ui.dp(this, 18)));
        LinearLayout bones = skeleton();
        col.addView(bones);
        setContentView(scroll);
        boolean mature = App.prefs().mature();
        String genre = in.getStringExtra("genre");
        if (genre != null) {
            more(genre, bones, mature);
            scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
                if (!busy && more && y + v.getHeight() > col.getHeight() - Ui.dp(this, 900)) more(genre, null, mature);
            });
            return;
        }
        int id = in.getIntExtra("id", 0);
        SeriesActivity.FRONT.execute(() -> {
            List<Show> got;
            try {
                got = App.api().stack(id);
            } catch (Exception e) {
                got = java.util.Collections.emptyList();
            }
            List<Show> shows = got;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                col.removeView(bones);
                List<Show> seeds = new ArrayList<>();
                for (Show x : shows) if (!x.mature || mature) {
                    add(x);
                    if (seeds.size() < 3) seeds.add(x);
                }
                if (count == 0) empty();
                else similar(id, seeds);
            });
        });
    }

    private void similar(int self, List<Show> seeds) {
        Stacks row = new Stacks(this, com.mancat.app.L.t("Similar lists"));
        col.addView(row.box, new LinearLayout.LayoutParams(-1, -2));
        java.util.Map<Integer, Api.Stack> found = new java.util.LinkedHashMap<>();
        java.util.Map<Integer, Integer> hits = new java.util.HashMap<>();
        for (Show s : seeds) {
            SIMILAR.execute(() -> {
                List<Api.Stack> got;
                try {
                    got = App.api().stacks(s.id);
                } catch (Exception e) {
                    return;
                }
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    for (Api.Stack k : got) {
                        if (k.id == self) continue;
                        found.putIfAbsent(k.id, k);
                        hits.merge(k.id, 1, Integer::sum);
                    }
                    List<Api.Stack> out = new ArrayList<>(found.values());
                    out.sort((x, y) -> Integer.compare(hits.get(y.id), hits.get(x.id)));
                    row.show(out);
                });
            });
        }
    }

    private static final java.util.concurrent.ExecutorService SIMILAR = java.util.concurrent.Executors.newFixedThreadPool(3);

    private void more(String genre, View bones, boolean mature) {
        busy = true;
        int p = page + 1;
        SeriesActivity.FRONT.execute(() -> {
            Api.Page got;
            try {
                got = App.api().browse(p, "", genre, "");
            } catch (Exception e) {
                got = null;
            }
            Api.Page res = got;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (bones != null) col.removeView(bones);
                busy = false;
                if (res == null) {
                    more = false;
                    if (count == 0) empty();
                    return;
                }
                page = p;
                more = res.next;
                for (Show x : res.shows) if (!x.mature || mature) add(x);
                if (count == 0 && !more) empty();
            });
        });
    }

    private void empty() {
        TextView e = Ui.text(this, 14, 400, 0x99FFFFFF);
        e.setText(com.mancat.app.L.t("No series to show in this list"));
        col.addView(e);
    }

    private int cell() {
        int gap = Ui.dp(this, 10);
        return (getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 32) - gap * 2) / 3;
    }

    private LinearLayout skeleton() {
        int gap = Ui.dp(this, 10);
        int w = cell();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        for (int r = 0; r < 3; r++) {
            LinearLayout line = new LinearLayout(this);
            for (int c = 0; c < 3; c++) {
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                View poster = new View(this);
                poster.setBackground(Ui.round(this, 0x1FFFFFFF, 8));
                cell.addView(poster, new LinearLayout.LayoutParams(w, w * 3 / 2));
                View title = new View(this);
                title.setBackground(Ui.round(this, 0x1FFFFFFF, 4));
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(w * (c == 1 ? 3 : 4) / 5, Ui.dp(this, 13));
                tl.topMargin = Ui.dp(this, 9);
                cell.addView(title, tl);
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(w, -2);
                if (c < 2) cl.setMarginEnd(gap);
                line.addView(cell, cl);
            }
            LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, -2);
            ll.bottomMargin = Ui.dp(this, 16);
            box.addView(line, ll);
        }
        return box;
    }

    private void add(Show x) {
        int gap = Ui.dp(this, 10);
        int w = cell();
        if (count % 3 == 0) {
            row = new LinearLayout(this);
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
            rl.bottomMargin = Ui.dp(this, 16);
            col.addView(row, rl);
        }
        int i = count++;
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setBackground(Ui.round(this, 0xFF1A1A1A, 8));
        img.setClipToOutline(true);
        Images.near(img, x.art(), w);
        cell.addView(img, new LinearLayout.LayoutParams(w, w * 3 / 2));
        TextView t = Ui.line(this, 13, 500, Ui.WHITE);
        t.setText(x.title);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(w, -2);
        tl.topMargin = Ui.dp(this, 7);
        cell.addView(t, tl);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(w, -2);
        if (i % 3 != 2) cl.setMarginEnd(gap);
        row.addView(cell, cl);
        cell.setOnClickListener(v -> {
            SeriesActivity.PREVIEW.put(x.id, x);
            SeriesActivity.open(this, x.id);
        });
        HoldCard.attach(this, cell, img, x);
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
