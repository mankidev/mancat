package com.mancat.ui;

import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

final class Swipe extends FrameLayout {

    interface Listener {
        void drag(float dx);

        void release(int direction);
    }

    private final int slop;
    private final float distance;
    private final float speed;
    private Listener listener;
    private float downX;
    private float downY;
    private boolean dragging;
    private VelocityTracker tracker;

    Swipe(Context c) {
        super(c);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        distance = Ui.dp(c, 72);
        speed = ViewConfiguration.get(c).getScaledMinimumFlingVelocity() * 4f;
    }

    void setListener(Listener l) {
        this.listener = l;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                dragging = false;
                track(e, true);
                return false;
            case MotionEvent.ACTION_MOVE:
                track(e, false);
                float dx = e.getX() - downX;
                float dy = e.getY() - downY;
                if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.6f) {
                    dragging = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (listener == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                track(e, true);
                return true;
            case MotionEvent.ACTION_MOVE:
                track(e, false);
                float dx = e.getX() - downX;
                if (!dragging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(e.getY() - downY) * 1.6f) {
                    dragging = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (dragging) listener.drag(dx);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                track(e, false);
                float total = e.getX() - downX;
                int dir = 0;
                if (dragging && e.getActionMasked() == MotionEvent.ACTION_UP) {
                    tracker.computeCurrentVelocity(1000);
                    float v = tracker.getXVelocity();
                    if (total < -distance || v < -speed) dir = 1;
                    else if (total > distance || v > speed) dir = -1;
                }
                if (dragging) listener.release(dir);
                dragging = false;
                if (tracker != null) {
                    tracker.recycle();
                    tracker = null;
                }
                return true;
            default:
                return true;
        }
    }

    private void track(MotionEvent e, boolean reset) {
        if (reset || tracker == null) {
            if (tracker != null) tracker.recycle();
            tracker = VelocityTracker.obtain();
        }
        tracker.addMovement(e);
    }
}
