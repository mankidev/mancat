package com.mancat.ui;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

final class TagSheet {
    private final Activity a;
    private final FrameLayout host;
    private final FrameLayout over;
    private final View dim;
    private final LinearLayout panel;
    private boolean closing;

    private TagSheet(Activity a, FrameLayout host, String tag, Runnable browse) {
        this.a = a;
        this.host = host;
        over = new FrameLayout(a);
        dim = new View(a);
        dim.setBackgroundColor(0x99000000);
        dim.setAlpha(0f);
        dim.setOnClickListener(v -> close());
        over.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClickable(true);
        GradientDrawable bg = new GradientDrawable();
        float r = Ui.dp(a, 16);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        bg.setColor(0xFF141414);
        panel.setBackground(bg);
        panel.setPadding(Ui.dp(a, 20), 0, Ui.dp(a, 20), Ui.dp(a, 20) + navInset());
        View grip = new View(a);
        grip.setBackground(Ui.round(a, 0x40FFFFFF, 2));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(Ui.dp(a, 36), Ui.dp(a, 4));
        gl.gravity = Gravity.CENTER_HORIZONTAL;
        gl.topMargin = Ui.dp(a, 10);
        gl.bottomMargin = Ui.dp(a, 16);
        panel.addView(grip, gl);
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        int side = Ui.dp(a, 48);
        ImageView face = new ImageView(a);
        face.setClipToOutline(true);
        GradientDrawable oval = new GradientDrawable();
        oval.setShape(GradientDrawable.OVAL);
        oval.setColor(0xFF262626);
        face.setBackground(oval);
        int pad = Ui.dp(a, 12);
        face.setPadding(pad, pad, pad, pad);
        face.setImageResource(iconRes(com.mancat.local.TagInfo.icon(tag, null)));
        face.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.WHITE));
        head.addView(face, new LinearLayout.LayoutParams(side, side));
        TextView title = Ui.text(a, 20, 600, Ui.WHITE);
        title.setText(com.mancat.api.Genres.tr(tag));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, -2, 1);
        tl.setMarginStart(Ui.dp(a, 14));
        head.addView(title, tl);
        panel.addView(head);
        TextView about = Ui.text(a, 14, 400, Ui.DIM);
        about.setLineSpacing(0, 1.2f);
        about.setText("…");
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, -2);
        al.topMargin = Ui.dp(a, 14);
        panel.addView(about, al);
        TextView go = Ui.text(a, 14, 500, Ui.WHITE);
        go.setText(com.mancat.app.L.t("Show series"));
        go.setGravity(Gravity.CENTER);
        go.setBackground(Ui.round(a, 0x2EFFFFFF, 10));
        go.setOnClickListener(v -> {
            close();
            browse.run();
        });
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, Ui.dp(a, 44));
        bl.topMargin = Ui.dp(a, 18);
        panel.addView(go, bl);
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        over.addView(panel, pl);
        drag();
        host.addView(over, new FrameLayout.LayoutParams(-1, -1));
        panel.setVisibility(View.INVISIBLE);
        panel.post(() -> {
            panel.setTranslationY(panel.getHeight());
            panel.setVisibility(View.VISIBLE);
            panel.animate().translationY(0).setDuration(260).setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f)).start();
            dim.animate().alpha(1f).setDuration(260).start();
        });
        SeriesActivity.FRONT.execute(() -> {
            String[] got;
            try {
                got = com.mancat.app.App.api().tagInfo(tag);
            } catch (Exception e) {
                got = null;
            }
            String[] info = got;
            a.runOnUiThread(() -> {
                if (closing) return;
                String text = info == null || info[0].isEmpty() ? com.mancat.app.L.t("No description yet.") : info[0];
                about.setText(text);
                if (info != null) face.setImageResource(iconRes(info[1]));
            });
        });
    }

    static TagSheet open(Activity a, FrameLayout host, String tag, Runnable browse) {
        return new TagSheet(a, host, tag, browse);
    }

    private int navInset() {
        int id = a.getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        return id > 0 ? a.getResources().getDimensionPixelSize(id) : 0;
    }

    private int iconRes(String icon) {
        int id = a.getResources().getIdentifier("ic_tag_" + icon, "drawable", a.getPackageName());
        return id != 0 ? id : a.getResources().getIdentifier("ic_tag_tag", "drawable", a.getPackageName());
    }

    private void drag() {
        float[] start = new float[1];
        boolean[] moving = new boolean[1];
        VelocityTracker[] vt = new VelocityTracker[1];
        int slop = android.view.ViewConfiguration.get(a).getScaledTouchSlop();
        panel.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    start[0] = e.getRawY();
                    moving[0] = false;
                    vt[0] = VelocityTracker.obtain();
                    vt[0].addMovement(e);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (vt[0] != null) vt[0].addMovement(e);
                    float dy = e.getRawY() - start[0];
                    if (!moving[0] && Math.abs(dy) > slop) moving[0] = true;
                    if (moving[0]) {
                        float t = dy > 0 ? dy : dy / 4f;
                        panel.setTranslationY(t);
                        dim.setAlpha(Math.max(0f, 1f - Math.max(0f, t) / Math.max(1, panel.getHeight())));
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    float speed = 0;
                    if (vt[0] != null) {
                        vt[0].addMovement(e);
                        vt[0].computeCurrentVelocity(1000);
                        speed = vt[0].getYVelocity();
                        vt[0].recycle();
                        vt[0] = null;
                    }
                    if (!moving[0]) return true;
                    float t = panel.getTranslationY();
                    if (t > panel.getHeight() * 0.3f || speed > Ui.dp(a, 900)) close();
                    else {
                        panel.animate().translationY(0).setDuration(200).setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f)).start();
                        dim.animate().alpha(1f).setDuration(200).start();
                    }
                    return true;
                }
                default:
                    return true;
            }
        });
    }

    boolean close() {
        if (closing) return false;
        closing = true;
        panel.animate().translationY(Math.max(panel.getHeight(), 1)).setDuration(200).setInterpolator(new PathInterpolator(0.4f, 0f, 1f, 1f)).start();
        dim.animate().alpha(0f).setDuration(200).withEndAction(() -> {
            ViewGroup p = (ViewGroup) over.getParent();
            if (p != null) p.removeView(over);
        }).start();
        return true;
    }
}
