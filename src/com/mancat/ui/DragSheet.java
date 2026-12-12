package com.mancat.ui;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.GridView;
import android.widget.LinearLayout;

final class DragSheet extends LinearLayout {
    final int slop;
    final int full;
    final float half;
    GridView grid;
    float downY;
    float startT;
    float lastY;
    long lastAt;
    float speed;
    boolean dragging;

    private final android.content.Context a;
    private final View dim;
    private final Runnable close;

    DragSheet(android.content.Context a, int full, View dim, Runnable close) {
        super(a);
        this.a = a;
        this.dim = dim;
        this.close = close;
        this.slop = ViewConfiguration.get(a).getScaledTouchSlop();
        this.full = full;
        half = full * 0.35f;
        setOrientation(VERTICAL);
        setClickable(true);
    }

    private void begin(MotionEvent e) {
        downY = e.getRawY();
        lastY = downY;
        lastAt = e.getEventTime();
        startT = getTranslationY();
        speed = 0;
        dragging = false;
    }

    private void track(MotionEvent e) {
        long dt = e.getEventTime() - lastAt;
        if (dt > 0) speed = (e.getRawY() - lastY) * 1000f / dt;
        lastY = e.getRawY();
        lastAt = e.getEventTime();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                begin(e);
                return false;
            case MotionEvent.ACTION_MOVE:
                track(e);
                float dy = e.getRawY() - downY;
                if (Math.abs(dy) < slop) return false;
                boolean top = grid == null || !grid.canScrollVertically(-1);
                if (dy < 0 && getTranslationY() > 0 || dy > 0 && top) {
                    dragging = true;
                    downY = e.getRawY();
                    startT = getTranslationY();
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                begin(e);
                return true;
            case MotionEvent.ACTION_MOVE:
                track(e);
                if (!dragging && Math.abs(e.getRawY() - downY) > slop) {
                    dragging = true;
                    downY = e.getRawY();
                    startT = getTranslationY();
                }
                if (dragging) {
                    float t = Math.max(0, Math.min(full, startT + e.getRawY() - downY));
                    setTranslationY(t);
                    if (dim != null) dim.setAlpha(1f - t / full);
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging) settle();
                dragging = false;
                return true;
            default:
                return true;
        }
    }

    void settle() {
        float t = getTranslationY();
        float fling = Ui.dp(a, 900);
        if (speed > fling && t > half * 0.5f || t > full * 0.7f) {
            close.run();
            return;
        }
        float to = speed < -fling ? 0 : speed > fling ? half : Math.abs(t) < Math.abs(t - half) ? 0 : half;
        animate().translationY(to).setDuration(220).setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start();
        if (dim != null) dim.animate().alpha(1f).setDuration(220).start();
    }
}
