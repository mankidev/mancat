package com.mancat.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mancat.R;
import com.mancat.api.Api;
import com.mancat.app.App;
import com.mancat.app.L;
import com.mancat.image.Images;

public final class ProfileActivity extends Activity {
    private LinearLayout col;

    static void open(Context c, String user) {
        c.startActivity(new Intent(c, ProfileActivity.class).putExtra("user", user));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!Ui.isTv(this)) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        String user = getIntent().getStringExtra("user");
        if (user == null) user = "";
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setVerticalScrollBarEnabled(false);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 16), statusBar() + Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 48));
        scroll.addView(col);
        ImageView back = Ui.icon(this, R.drawable.ic_arrow_left, 24, Ui.WHITE);
        back.setScaleType(ImageView.ScaleType.CENTER);
        back.setOnClickListener(v -> finish());
        col.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView avatar = new ImageView(this);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatar.setBackground(Ui.round(this, 0x1FFFFFFF, 40));
        avatar.setClipToOutline(true);
        head.addView(avatar, new LinearLayout.LayoutParams(Ui.dp(this, 72), Ui.dp(this, 72)));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        TextView name = Ui.text(this, 22, 700, Ui.WHITE);
        name.setText(user.substring(user.indexOf(':') + 1));
        names.addView(name);
        TextView source = Ui.text(this, 13, 500, 0x99FFFFFF);
        source.setText(user.startsWith("shiki:") ? "Shikimori" : user.startsWith("bgm:") ? "Bangumi" : "MyAnimeList");
        names.addView(source);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(0, -2, 1);
        nl.setMarginStart(Ui.dp(this, 14));
        head.addView(names, nl);
        if (!user.isEmpty()) {
            Ui.Button heart = new Ui.Button(this, null, R.drawable.ic_heart, false, false);
            heart.beat();
            Ui.likeUserState(heart, user);
            Ui.likeUser(heart, user);
            head.addView(heart, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        }
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.topMargin = Ui.dp(this, 8);
        col.addView(head, hl);
        TextView h = Ui.text(this, 18, 600, Ui.WHITE);
        h.setText(L.t("Lists"));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.setMargins(0, Ui.dp(this, 26), 0, Ui.dp(this, 12));
        col.addView(h, tl);
        LinearLayout bones = new LinearLayout(this);
        bones.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < 4; i++) {
            View b = new View(this);
            b.setBackground(Ui.round(this, 0x1FFFFFFF, 8));
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 96));
            bl.bottomMargin = Ui.dp(this, 14);
            bones.addView(b, bl);
        }
        col.addView(bones);
        setContentView(scroll);
        String who = user;
        SeriesActivity.FRONT.execute(() -> {
            Api.Profile p;
            try {
                p = App.api().profile(who);
            } catch (Exception e) {
                p = null;
            }
            Api.Profile got = p;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                col.removeView(bones);
                if (got != null && got.avatar != null) {
                    Images.load(avatar, got.avatar, Ui.dp(this, 72));
                    com.mancat.app.Library.setAvatar(who, got.avatar);
                }
                if (got != null) for (Api.Stack s : got.stacks) add(s);
                if (got == null || got.stacks.isEmpty()) {
                    TextView e = Ui.text(this, 14, 400, 0x99FFFFFF);
                    e.setText(L.t("This user has no manga lists"));
                    col.addView(e);
                }
            });
        });
    }

    private void add(Api.Stack s) {
        int cw = Ui.dp(this, 56);
        int ch = cw * 3 / 2;
        int step = Ui.dp(this, 26);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout fan = new FrameLayout(this);
        for (int i = Math.min(3, s.covers.size()) - 1; i >= 0; i--) {
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackground(Ui.round(this, 0xFF1A1A1A, 6));
            img.setClipToOutline(true);
            img.setElevation(Ui.dp(this, 3 - i));
            Images.load(img, s.covers.get(i), cw);
            FrameLayout.LayoutParams fl = new FrameLayout.LayoutParams(cw, ch - Ui.dp(this, 6) * i);
            fl.leftMargin = step * i;
            fl.topMargin = Ui.dp(this, 3) * i;
            fan.addView(img, fl);
        }
        row.addView(fan, new LinearLayout.LayoutParams(cw + step * 2, ch + Ui.dp(this, 3)));
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView t = Ui.text(this, 15, 600, Ui.WHITE);
        t.setMaxLines(2);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setText(s.title);
        text.addView(t);
        TextView sub = Ui.line(this, 12, 400, 0x99FFFFFF);
        sub.setText(L.f("%s series", s.count));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
        sl.topMargin = Ui.dp(this, 4);
        text.addView(sub, sl);
        LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(0, -2, 1);
        xl.setMarginStart(Ui.dp(this, 14));
        row.addView(text, xl);
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
        rl.bottomMargin = Ui.dp(this, 16);
        col.addView(row, rl);
        row.setOnClickListener(v -> StackActivity.open(this, s));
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
