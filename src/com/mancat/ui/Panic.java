package com.mancat.ui;

import android.app.Activity;
import android.view.MotionEvent;

final class Panic {
    private static boolean armed;
    private static float y0;
    private static float y1;
    private static float gap;

    private Panic() {
    }

    static boolean on(Activity a, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_POINTER_DOWN:
                armed = e.getPointerCount() == 2;
                if (armed) {
                    y0 = e.getY(0);
                    y1 = e.getY(1);
                    gap = spread(e);
                }
                return false;
            case MotionEvent.ACTION_MOVE:
                if (!armed) return false;
                if (e.getPointerCount() != 2) {
                    armed = false;
                    return false;
                }
                float need = Ui.dp(a, 120);
                float d0 = e.getY(0) - y0;
                float d1 = e.getY(1) - y1;
                if (d0 < -Ui.dp(a, 24) || d1 < -Ui.dp(a, 24) || Math.abs(spread(e) - gap) > Ui.dp(a, 70)) {
                    armed = false;
                    return false;
                }
                if (d0 > need && d1 > need) {
                    armed = false;
                    close(a);
                    return true;
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                armed = false;
                return false;
            default:
                return false;
        }
    }

    private static float spread(MotionEvent e) {
        float dx = e.getX(0) - e.getX(1);
        float dy = e.getY(0) - e.getY(1);
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static void close(Activity a) {
        a.getWindow().getDecorView().setVisibility(android.view.View.INVISIBLE);
        a.finishAndRemoveTask();
        android.os.Process.killProcess(android.os.Process.myPid());
    }
}
