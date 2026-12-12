package com.mancat.ui;

import android.content.Context;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

final class ZoomFrame extends FrameLayout {
    static final float MAX = 4f;

    final FrameLayout stage;
    private final ScaleGestureDetector detector;
    private final int slop;
    private float scale = 1f;
    private float tx;
    private float ty;
    private boolean stolen;
    private boolean panning;
    private boolean passed;
    private float downX;
    private float downY;
    private float lastX;
    private float lastY;
    private long downAt;
    boolean paged;
    Runnable onPinch;

    ZoomFrame(Context c) {
        super(c);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        stage = new FrameLayout(c);
        stage.setPivotX(0);
        stage.setPivotY(0);
        addView(stage, new LayoutParams(-1, -1));
        detector = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float next = Math.max(1f, Math.min(MAX, scale * d.getScaleFactor()));
                float f = next / scale;
                tx = d.getFocusX() - (d.getFocusX() - tx) * f;
                ty = d.getFocusY() - (d.getFocusY() - ty) * f;
                scale = next;
                apply();
                return true;
            }
        });
        detector.setQuickScaleEnabled(false);
    }

    boolean zoomed() {
        return scale > 1.01f;
    }

    void reset() {
        scale = 1f;
        tx = 0;
        ty = 0;
        apply();
    }

    private void apply() {
        if (scale <= 1.01f) {
            scale = 1f;
            tx = 0;
            ty = 0;
        }
        tx = Math.max(getWidth() * (1 - scale), Math.min(0, tx));
        ty = Math.max(getHeight() * (1 - scale), Math.min(0, ty));
        stage.setScaleX(scale);
        stage.setScaleY(scale);
        stage.setTranslationX(tx);
        stage.setTranslationY(ty);
    }

    private void cancelChildren(MotionEvent e) {
        MotionEvent c = MotionEvent.obtain(e);
        c.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(c);
        c.recycle();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        detector.onTouchEvent(e);
        int a = e.getActionMasked();
        boolean end = a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL;
        if (e.getPointerCount() >= 2 || detector.isInProgress()) {
            if (!stolen) {
                stolen = true;
                if (passed) cancelChildren(e);
                passed = false;
                if (onPinch != null) onPinch.run();
            }
            return true;
        }
        if (stolen) {
            if (end) stolen = false;
            return true;
        }
        if (a == MotionEvent.ACTION_DOWN) {
            downX = lastX = e.getX();
            downY = lastY = e.getY();
            downAt = e.getEventTime();
            panning = false;
            passed = !(zoomed() && paged);
            return !passed || super.dispatchTouchEvent(e);
        }
        if (zoomed()) {
            float dx = e.getX() - lastX;
            float dy = e.getY() - lastY;
            lastX = e.getX();
            lastY = e.getY();
            if (!panning && (Math.abs(e.getX() - downX) > slop || Math.abs(e.getY() - downY) > slop)) panning = true;
            if (paged) {
                if (panning) {
                    tx += dx;
                    ty += dy;
                    apply();
                } else if (a == MotionEvent.ACTION_UP && e.getEventTime() - downAt < 300) {
                    float w = getWidth();
                    if (downX > w / 3f && downX < w * 2f / 3f) tapChild(e);
                }
                return true;
            }
            if (panning) {
                tx += dx;
                apply();
            }
        }
        boolean r = passed && super.dispatchTouchEvent(e);
        if (end) passed = false;
        return r;
    }

    private void tapChild(MotionEvent up) {
        MotionEvent d = MotionEvent.obtain(downAt, downAt, MotionEvent.ACTION_DOWN, downX, downY, 0);
        super.dispatchTouchEvent(d);
        d.recycle();
        MotionEvent u = MotionEvent.obtain(downAt, up.getEventTime(), MotionEvent.ACTION_UP, downX, downY, 0);
        super.dispatchTouchEvent(u);
        u.recycle();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        apply();
    }
}
