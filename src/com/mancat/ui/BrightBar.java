package com.mancat.ui;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import com.mancat.R;

final class BrightBar extends View {

    private static float saved = -1f;

    private final Activity activity;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Drawable sun;
    private final Runnable fade = this::fadeOut;
    private float level;
    private float start;

    BrightBar(Activity a) {
        super(a);
        activity = a;
        sun = a.getDrawable(R.drawable.ic_sun).mutate();
        setAlpha(0f);
        setVisibility(INVISIBLE);
        level = saved >= 0f ? saved : system();
        if (saved >= 0f) apply();
    }

    private float system() {
        float w = activity.getWindow().getAttributes().screenBrightness;
        if (w >= 0f) return (float) Math.sqrt(w);
        try {
            int v = Settings.System.getInt(activity.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS);
            return (float) Math.sqrt(Math.max(0, Math.min(255, v)) / 255f);
        } catch (Settings.SettingNotFoundException e) {
            return 0.5f;
        }
    }

    void begin() {
        start = level;
        removeCallbacks(fade);
        setVisibility(VISIBLE);
        animate().cancel();
        animate().alpha(1f).setDuration(150).start();
    }

    void dragBy(float delta) {
        set(start + delta);
    }

    void release() {
        removeCallbacks(fade);
        postDelayed(fade, 1200);
    }

    private void fadeOut() {
        animate().cancel();
        animate().alpha(0f).setDuration(280).withEndAction(() -> {
            if (getAlpha() == 0f) setVisibility(INVISIBLE);
        }).start();
    }

    private void set(float v) {
        level = Math.max(0f, Math.min(1f, v));
        saved = level;
        apply();
        invalidate();
    }

    private void apply() {
        WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
        lp.screenBrightness = Math.max(0.01f, level * level);
        activity.getWindow().setAttributes(lp);
    }

    private float pad() {
        return getWidth() * 0.5f;
    }

    private float trackTop() {
        return getWidth() + pad() * 0.4f;
    }

    private float trackBottom() {
        return getHeight() - pad() * 0.3f;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (getVisibility() != VISIBLE) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                begin();
                getParent().requestDisallowInterceptTouchEvent(true);
            case MotionEvent.ACTION_MOVE:
                float t = trackTop(), b = trackBottom();
                set((b - e.getY()) / (b - t));
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                release();
                return true;
        }
        return true;
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        float tw = w * 0.14f;
        float cx = w / 2f;
        float t = trackTop(), b = trackBottom();
        paint.setColor(0x4DFFFFFF);
        rect.set(cx - tw / 2, t, cx + tw / 2, b);
        c.drawRoundRect(rect, tw / 2, tw / 2, paint);
        float y = b - (b - t) * level;
        paint.setColor(0xFFFFFFFF);
        rect.set(cx - tw / 2, y, cx + tw / 2, b);
        c.drawRoundRect(rect, tw / 2, tw / 2, paint);
        int s = (int) (w * 0.5f);
        int iy = (int) (w / 2f - s / 2f);
        sun.setBounds((int) (cx - s / 2f), iy, (int) (cx + s / 2f), iy + s);
        sun.setAlpha(230);
        sun.draw(c);
    }
}
