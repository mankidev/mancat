package com.mancat.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.mancat.api.Api;
import com.mancat.api.Show;
import com.mancat.image.Images;

final class Backdrop extends FrameLayout {

    private static final float SHIFT = 300;
    private final ImageView image;
    private final ImageView old;
    private android.animation.ObjectAnimator slide;
    private int seq;
    private boolean flat;

    void flat() {
        flat = true;
        wide.setBackground(Ui.fade(GradientDrawable.Orientation.LEFT_RIGHT, Ui.BG, 0.5f, 0f));
    }
    private final View solid;
    private final View edge;
    private final View wide;

    Backdrop(Context c) {
        super(c);
        setBackgroundColor(Ui.BG);
        image = new ImageView(c);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        addView(image, new LayoutParams(-1, -1));
        old = new ImageView(c);
        old.setScaleType(ImageView.ScaleType.CENTER_CROP);
        old.setAlpha(0f);
        addView(old, new LayoutParams(-1, -1));
        solid = new View(c);
        solid.setBackgroundColor(Ui.BG);
        addView(solid, new LayoutParams(Ui.dp(c, SHIFT), -1));
        edge = new View(c);
        edge.setBackground(Ui.fade(GradientDrawable.Orientation.LEFT_RIGHT, Ui.BG, 1f, 0f));
        LayoutParams el = new LayoutParams(Ui.dp(c, 380), -1);
        el.leftMargin = Ui.dp(c, SHIFT);
        addView(edge, el);
        wide = new View(c);
        wide.setBackground(Ui.fade(GradientDrawable.Orientation.LEFT_RIGHT, Ui.BG, 0.85f, 0f));
        addView(wide, new LayoutParams(Ui.dp(c, 620), -1));
        View bottom = new View(c);
        bottom.setBackground(Ui.fade(GradientDrawable.Orientation.TOP_BOTTOM, Ui.BG, 0f, 0.96f));
        addView(bottom, new LayoutParams(-1, Ui.dp(c, 230), Gravity.BOTTOM));
    }

    void set(Show s) {
        set(s, 0);
    }

    void set(Show s, int dir) {
        int token = ++seq;
        android.graphics.Bitmap last = bitmap(image.getDrawable());
        float drift = Ui.dp(getContext(), 18) * (dir < 0 ? -1 : 1);
        if (last != null) {
            old.animate().cancel();
            old.setImageBitmap(last);
            old.setScaleX(image.getScaleX());
            old.setScaleY(image.getScaleY());
            old.setTranslationX(image.getTranslationX());
            old.setAlpha(1f);
        }
        boolean shift = !flat && s.brightLeft();
        float base = shift ? Ui.dp(getContext(), SHIFT) : 0;
        if (slide != null) slide.cancel();
        image.animate().cancel();
        image.setAlpha(1f);
        if (last != null) {
            image.setScaleX(1.06f);
            image.setScaleY(1.06f);
            image.setTranslationX(base + drift);
        } else {
            image.setTranslationX(base);
        }
        Runnable masks = () -> {
            solid.setVisibility(shift ? VISIBLE : GONE);
            edge.setVisibility(shift ? VISIBLE : GONE);
            wide.setVisibility(shift ? GONE : VISIBLE);
        };
        int w = getResources().getDisplayMetrics().widthPixels;
        if (s.backdrop != null) Images.progressive(image, Api.img("w780", s.backdrop), 780, Api.img("original", s.backdrop), w);
        else Images.load(image, s.art(), w);
        if (last == null) {
            masks.run();
            return;
        }
        long began = android.os.SystemClock.uptimeMillis();
        Runnable reveal = new Runnable() {
            @Override
            public void run() {
                if (token != seq) return;
                if (image.getDrawable() == null && android.os.SystemClock.uptimeMillis() - began < 4000) {
                    postDelayed(this, 60);
                    return;
                }
                masks.run();
                android.view.animation.Interpolator ease = new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f);
                old.animate().alpha(0f).translationX(old.getTranslationX() - drift).setDuration(650).setInterpolator(ease).start();
                slide = android.animation.ObjectAnimator.ofFloat(image, View.TRANSLATION_X, base + drift, base);
                slide.setDuration(1100);
                slide.setInterpolator(ease);
                slide.start();
            }
        };
        reveal.run();
    }

    private static android.graphics.Bitmap bitmap(android.graphics.drawable.Drawable d) {
        if (d instanceof android.graphics.drawable.TransitionDrawable) {
            android.graphics.drawable.TransitionDrawable t = (android.graphics.drawable.TransitionDrawable) d;
            d = t.getDrawable(t.getNumberOfLayers() - 1);
        }
        return d instanceof android.graphics.drawable.BitmapDrawable ? ((android.graphics.drawable.BitmapDrawable) d).getBitmap() : null;
    }

    static void prefetch(Context c, Show s) {
        if (s.backdrop != null) Images.prefetch(Api.img("w780", s.backdrop), 780);
    }
}
