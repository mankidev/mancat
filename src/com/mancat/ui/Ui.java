package com.mancat.ui;

import android.app.UiModeManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class Ui {

    public static final int BG = 0xFF0A0A0A;
    public static final int WHITE = 0xFFFFFFFF;
    public static final int DIM = 0xFFA0A0A0;
    public static final int FAINT = 0x24FFFFFF;

    private Ui() {
    }

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    public static boolean isTv(Context c) {
        UiModeManager m = (UiModeManager) c.getSystemService(Context.UI_MODE_SERVICE);
        if (m != null && m.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION) return true;
        return !c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
    }

    public static TextView text(Context c, float sp, int weight, int color) {
        TextView t = new TextView(c);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (weight >= 700) t.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        else if (weight >= 500) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        else t.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        return t;
    }

    public static TextView line(Context c, float sp, int weight, int color) {
        TextView t = text(c, sp, weight, color);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    public static GradientDrawable round(Context c, int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radius));
        return g;
    }

    public static GradientDrawable outline(Context c, int color, float stroke, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.TRANSPARENT);
        g.setStroke(dp(c, stroke), color);
        g.setCornerRadius(dp(c, radius));
        return g;
    }

    public static void fadeIn(android.view.ViewGroup g) {
        android.animation.LayoutTransition t = new android.animation.LayoutTransition();
        t.disableTransitionType(android.animation.LayoutTransition.CHANGE_APPEARING);
        t.disableTransitionType(android.animation.LayoutTransition.CHANGE_DISAPPEARING);
        t.disableTransitionType(android.animation.LayoutTransition.DISAPPEARING);
        t.disableTransitionType(android.animation.LayoutTransition.CHANGING);
        t.setStartDelay(android.animation.LayoutTransition.APPEARING, 0);
        t.setDuration(android.animation.LayoutTransition.APPEARING, 280);
        g.setLayoutTransition(t);
    }

    public static GradientDrawable fade(GradientDrawable.Orientation o, int color, float from, float to) {
        int[] colors = new int[7];
        for (int i = 0; i < colors.length; i++) {
            float t = i / (float) (colors.length - 1);
            t = t * t * (3 - 2 * t);
            float a = from + (to - from) * t;
            colors[i] = (Math.round(a * 255) << 24) | (color & 0xFFFFFF);
        }
        return new GradientDrawable(o, colors);
    }

    public static ImageView icon(Context c, int res, int sizeDp, int color) {
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        v.setImageTintList(ColorStateList.valueOf(color));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return v;
    }

    public static LinearLayout chip(Context c, String label, int iconRes) {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(c, 8), 0, dp(c, 8), 0);
        l.setBackground(iconRes != 0 ? outline(c, 0x70FFFFFF, 1, 6) : round(c, 0x1EFFFFFF, 6));
        if (iconRes != 0) {
            ImageView i = icon(c, iconRes, 16, 0xE6FFFFFF);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) i.getLayoutParams();
            lp.setMarginEnd(dp(c, 6));
            l.addView(i);
        }
        l.addView(text(c, 12, 500, 0xF0FFFFFF));
        ((TextView) l.getChildAt(l.getChildCount() - 1)).setText(label);
        l.setMinimumHeight(dp(c, 24));
        return l;
    }

    public static void like(Button b, java.util.function.IntSupplier id) {
        b.setOnClickListener(v -> {
            int i = id.getAsInt();
            b.removeCallbacks((Runnable) b.getTag(com.mancat.R.id.hat_reset));
            boolean on = !com.mancat.app.Library.follows(i);
            com.mancat.app.Library.setFollow(i, on);
            if (on) b.playIcon(com.mancat.R.drawable.avd_heart_on);
            else b.setIcon(com.mancat.R.drawable.ic_heart);
            b.setLit(on, true);
        });
        b.setOnLongClickListener(v -> {
            int i = id.getAsInt();
            com.mancat.app.Library.setSecret(i, true);
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            b.playIcon(com.mancat.R.drawable.avd_hat_on);
            b.setLit(true, true, false);
            Runnable reset = () -> {
                if (id.getAsInt() != i || !com.mancat.app.Library.secret(i)) return;
                b.setIcon(com.mancat.R.drawable.ic_heart);
                b.setLit(false, true, false);
            };
            b.removeCallbacks((Runnable) b.getTag(com.mancat.R.id.hat_reset));
            b.setTag(com.mancat.R.id.hat_reset, reset);
            b.postDelayed(reset, 1300);
            return true;
        });
    }

    public static void likeUser(Button b, String user) {
        b.setOnClickListener(v -> {
            b.removeCallbacks((Runnable) b.getTag(com.mancat.R.id.hat_reset));
            boolean on = !com.mancat.app.Library.likesUser(user);
            com.mancat.app.Library.setUser(user, on);
            if (on) b.playIcon(com.mancat.R.drawable.avd_heart_on);
            else b.setIcon(com.mancat.R.drawable.ic_heart);
            b.setLit(on, true);
        });
        b.setOnLongClickListener(v -> {
            com.mancat.app.Library.setSecretUser(user, true);
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            b.playIcon(com.mancat.R.drawable.avd_hat_on);
            b.setLit(true, true, false);
            Runnable reset = () -> {
                if (!com.mancat.app.Library.secretUser(user)) return;
                b.setIcon(com.mancat.R.drawable.ic_heart);
                b.setLit(false, true, false);
            };
            b.removeCallbacks((Runnable) b.getTag(com.mancat.R.id.hat_reset));
            b.setTag(com.mancat.R.id.hat_reset, reset);
            b.postDelayed(reset, 1300);
            return true;
        });
    }

    public static void likeUserState(Button b, String user) {
        boolean on = com.mancat.app.Library.likesUser(user);
        b.setIcon(on ? com.mancat.R.drawable.ic_heart_fill : com.mancat.R.drawable.ic_heart);
        b.setLit(on, false);
    }

    public static void likeState(Button b, int id) {
        boolean on = com.mancat.app.Library.follows(id);
        b.setIcon(on ? com.mancat.R.drawable.ic_heart_fill : com.mancat.R.drawable.ic_heart);
        b.setLit(on, false);
    }

    public static final class Button extends LinearLayout {
        private final ImageView icon;
        private final TextView label;
        private final boolean primary;
        private final boolean tv;
        private boolean lit;
        private boolean bare;
        private android.animation.Animator fade;
        private boolean beat;

        public void beat() {
            beat = true;
        }

        public void bare() {
            bare = true;
            setPadding(dp(getContext(), 6), 0, dp(getContext(), 6), 0);
            label.setPadding(0, 0, dp(getContext(), 2), 0);
            paint(hasFocus());
        }

        public Button(Context c, String text, int iconRes, boolean primary, boolean tv) {
            super(c);
            this.primary = primary;
            this.tv = tv;
            setGravity(Gravity.CENTER);
            setFocusable(true);
            setClickable(true);
            icon = icon(c, iconRes, text == null ? 24 : 22, WHITE);
            addView(icon);
            label = text(c, tv ? 15 : 16, 500, WHITE);
            if (text != null) {
                label.setText(text);
                LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
                lp.setMarginStart(dp(c, 8));
                addView(label, lp);
            }
            setOnFocusChangeListener((v, f) -> paint(f));
            paint(false);
        }

        public void setText(String text) {
            label.setText(text);
        }

        public void setIcon(int res) {
            icon.setImageResource(res);
        }

        public void playIcon(int res) {
            icon.setImageResource(res);
            if (icon.getDrawable() instanceof android.graphics.drawable.Animatable) ((android.graphics.drawable.Animatable) icon.getDrawable()).start();
        }

        public void setLit(boolean on, boolean animate) {
            setLit(on, animate, true);
        }

        public void setLit(boolean on, boolean animate, boolean motion) {
            if (lit == on && animate) return;
            lit = on;
            if (fade != null) fade.cancel();
            if (!animate) {
                paint(hasFocus());
                return;
            }
            GradientDrawable bg = round(getContext(), on ? FAINT : WHITE, 8);
            setBackground(bg);
            android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(0f, 1f);
            a.setDuration(on ? 220 : 180);
            a.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
            android.animation.ArgbEvaluator ev = new android.animation.ArgbEvaluator();
            int bgFrom = on ? FAINT : WHITE, bgTo = on ? WHITE : FAINT;
            int fgFrom = on ? WHITE : BG, fgTo = on ? BG : WHITE;
            a.addUpdateListener(x -> {
                float t = (float) x.getAnimatedValue();
                bg.setColor((int) ev.evaluate(t, bgFrom, bgTo));
                int fg = (int) ev.evaluate(t, fgFrom, fgTo);
                icon.setImageTintList(ColorStateList.valueOf(fg));
                label.setTextColor(fg);
            });
            fade = a;
            a.start();
            if (!motion) return;
            if (on && beat) heartbeat();
            else if (on) ring();
            else pop();
        }

        private void ring() {
            icon.setPivotX(icon.getWidth() / 2f);
            icon.setPivotY(icon.getHeight() * 0.12f);
            android.view.animation.Interpolator ease = new android.view.animation.AccelerateDecelerateInterpolator();
            float[][] keys = {{0f, 0f}, {0.12f, -24f}, {0.28f, 20f}, {0.43f, -15f}, {0.57f, 10f}, {0.7f, -6f}, {0.82f, 3f}, {1f, 0f}};
            android.animation.Keyframe[] rot = new android.animation.Keyframe[keys.length];
            for (int i = 0; i < keys.length; i++) {
                rot[i] = android.animation.Keyframe.ofFloat(keys[i][0], keys[i][1]);
                if (i > 0) rot[i].setInterpolator(ease);
            }
            android.animation.Keyframe s0 = android.animation.Keyframe.ofFloat(0f, 1f);
            android.animation.Keyframe s1 = android.animation.Keyframe.ofFloat(0.18f, 1.14f);
            s1.setInterpolator(new android.view.animation.DecelerateInterpolator(2f));
            android.animation.Keyframe s2 = android.animation.Keyframe.ofFloat(1f, 1f);
            s2.setInterpolator(ease);
            android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofPropertyValuesHolder(icon,
                    android.animation.PropertyValuesHolder.ofKeyframe(View.ROTATION, rot),
                    android.animation.PropertyValuesHolder.ofKeyframe(View.SCALE_X, s0, s1, s2),
                    android.animation.PropertyValuesHolder.ofKeyframe(View.SCALE_Y, s0.clone(), s1.clone(), s2.clone()));
            a.setDuration(820);
            a.start();
        }

        private void heartbeat() {
            icon.setRotation(0f);
            icon.setPivotX(icon.getWidth() / 2f);
            icon.setPivotY(icon.getHeight() / 2f);
            android.view.animation.Interpolator ease = new android.view.animation.AccelerateDecelerateInterpolator();
            float[][] keys = {{0f, 1f}, {0.18f, 1.28f}, {0.36f, 0.92f}, {0.56f, 1.12f}, {0.76f, 0.97f}, {1f, 1f}};
            android.animation.Keyframe[] sx = new android.animation.Keyframe[keys.length];
            android.animation.Keyframe[] sy = new android.animation.Keyframe[keys.length];
            for (int i = 0; i < keys.length; i++) {
                sx[i] = android.animation.Keyframe.ofFloat(keys[i][0], keys[i][1]);
                sy[i] = android.animation.Keyframe.ofFloat(keys[i][0], keys[i][1]);
                if (i > 0) {
                    sx[i].setInterpolator(ease);
                    sy[i].setInterpolator(ease);
                }
            }
            android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofPropertyValuesHolder(icon,
                    android.animation.PropertyValuesHolder.ofKeyframe(View.SCALE_X, sx),
                    android.animation.PropertyValuesHolder.ofKeyframe(View.SCALE_Y, sy));
            a.setDuration(640);
            a.start();
        }

        private void pop() {
            icon.animate().cancel();
            icon.setRotation(0f);
            icon.setScaleX(0.86f);
            icon.setScaleY(0.86f);
            icon.animate().scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(new android.view.animation.OvershootInterpolator(2.2f)).start();
        }

        private void paint(boolean focused) {
            boolean light = tv ? focused : !bare && (primary || lit);
            int fg = light ? BG : WHITE;
            setBackground(bare && !light ? null : round(getContext(), light ? WHITE : FAINT, 8));
            icon.setImageTintList(ColorStateList.valueOf(fg));
            label.setTextColor(fg);
            if (tv) animate().scaleX(focused ? 1.06f : 1f).scaleY(focused ? 1.06f : 1f).setDuration(140).start();
        }
    }

    public static final class Ring extends FrameLayout {
        private final float scale;
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF box = new android.graphics.RectF();
        private final float radius;
        private boolean on;
        private boolean bare;

        public void bare() {
            bare = true;
            invalidate();
        }

        public Ring(Context c, View content, float radius, float scale) {
            super(c);
            this.scale = scale;
            setFocusable(true);
            setClickable(true);
            setClipChildren(false);
            setClipToPadding(false);
            setWillNotDraw(false);
            int pad = dp(c, 5);
            this.radius = dp(c, radius + 5);
            setPadding(pad, pad, pad, pad);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(dp(c, 2.5f));
            paint.setColor(WHITE);
            addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }

        @Override
        protected void dispatchDraw(android.graphics.Canvas canvas) {
            super.dispatchDraw(canvas);
            if (!on || bare) return;
            float h = paint.getStrokeWidth() / 2f;
            box.set(h, h, getWidth() - h, getHeight() - h);
            canvas.drawRoundRect(box, radius - h, radius - h, paint);
        }

        public void setSelectedRing(boolean on) {
            this.on = on;
            invalidate();
            animate().scaleX(on ? scale : 1f).scaleY(on ? scale : 1f).setDuration(bare ? 260 : 160)
                    .setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start();
        }
    }

}
