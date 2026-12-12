package com.mancat.ui;

import android.content.Context;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.ScrollView;

final class PullScroll extends ScrollView {

    interface Listener {
        void pull(float dy);

        void release(float dy);

        boolean expanded();

        void collapse();
    }

    private final int slop;
    private Listener listener;
    private float downY;
    private float downX;
    private boolean pulling;

    PullScroll(Context c) {
        super(c);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
    }

    void setListener(Listener l) {
        listener = l;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        if (listener != null && e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downY = e.getY();
            downX = e.getX();
            pulling = false;
        }
        if (listener != null && e.getActionMasked() == MotionEvent.ACTION_MOVE && getScrollY() == 0) {
            float dy = e.getY() - downY;
            if (Math.abs(dy) > slop && Math.abs(dy) > Math.abs(e.getX() - downX)) {
                if (dy > 0 && !listener.expanded()) {
                    pulling = true;
                    return true;
                }
                if (dy < 0 && listener.expanded()) {
                    listener.collapse();
                }
            }
        }
        return super.onInterceptTouchEvent(e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (listener == null) return super.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downY = e.getY();
                downX = e.getX();
                pulling = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (getScrollY() == 0) {
                    float dy = e.getY() - downY;
                    if (dy > slop && !listener.expanded()) pulling = true;
                    if (dy < -slop && listener.expanded()) listener.collapse();
                    if (pulling) {
                        listener.pull(Math.max(0, dy));
                        return true;
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (pulling) {
                    pulling = false;
                    listener.release(Math.max(0, e.getY() - downY));
                    return true;
                }
                break;
            default:
                break;
        }
        return super.onTouchEvent(e);
    }
}
