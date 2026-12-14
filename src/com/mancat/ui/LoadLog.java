package com.mancat.ui;

import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;

final class LoadLog {

    private static final long WATCH_MS = 20000;

    private static final StringBuilder LOG = new StringBuilder();
    private static long t0;
    private static long lastFrame;
    private static boolean on;
    private static int slow;
    private static long slowTotal;
    private static int frames;
    private static int janks;

    private LoadLog() {
    }

    static synchronized void start(String what) {
        on = com.mancat.app.App.prefs().dev();
        LOG.setLength(0);
        slow = 0;
        slowTotal = 0;
        frames = 0;
        janks = 0;
        if (!on) return;
        t0 = SystemClock.uptimeMillis();
        LOG.append("0 ms  started: ").append(what).append('\n');
        com.mancat.app.AppLog.watch((job, at, d) -> {
            if (!on) return;
            slow++;
            slowTotal += d;
            add("main thread " + d + " ms: " + job, at);
        });
        lastFrame = 0;
        Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long nanos) {
                long ms = nanos / 1000000L;
                if (lastFrame > 0) {
                    long gap = ms - lastFrame;
                    frames++;
                    if (gap >= 50) {
                        janks++;
                        add("frame stalled " + gap + " ms", lastFrame);
                    }
                }
                lastFrame = ms;
                if (on && SystemClock.uptimeMillis() - t0 < WATCH_MS) Choreographer.getInstance().postFrameCallback(this);
            }
        });
    }

    private static synchronized void add(String text, long at) {
        LOG.append(at - t0).append(" ms  ").append(text).append('\n');
    }

    static void mark(String text) {
        com.mancat.app.AppLog.add("series page: " + text);
        if (!on) return;
        String where = Looper.myLooper() == Looper.getMainLooper() ? "" : " (background)";
        int cut = text.indexOf('\n');
        add(cut < 0 ? text + where : text.substring(0, cut) + where + text.substring(cut), SystemClock.uptimeMillis());
    }

    private static long lapAt;
    private static final StringBuilder LAPS = new StringBuilder();

    static void lap(String what) {
        if (!com.mancat.app.AppLog.on()) return;
        long now = SystemClock.uptimeMillis();
        if (what == null) LAPS.setLength(0);
        else LAPS.append(LAPS.length() == 0 ? "" : ", ").append(what).append(' ').append(now - lapAt).append(" ms");
        lapAt = now;
    }

    static void laps() {
        if (LAPS.length() > 0) mark("parts: " + LAPS);
    }

    static void measureNextFrame(android.view.View v, String what) {
        if (!com.mancat.app.AppLog.on()) return;
        long[] at = new long[3];
        Choreographer.getInstance().postFrameCallback(n -> at[0] = SystemClock.uptimeMillis());
        android.view.ViewTreeObserver.OnGlobalLayoutListener[] lay = new android.view.ViewTreeObserver.OnGlobalLayoutListener[1];
        lay[0] = () -> {
            v.getViewTreeObserver().removeOnGlobalLayoutListener(lay[0]);
            at[1] = SystemClock.uptimeMillis();
        };
        v.getViewTreeObserver().addOnGlobalLayoutListener(lay[0]);
        android.view.ViewTreeObserver.OnPreDrawListener[] hold = new android.view.ViewTreeObserver.OnPreDrawListener[1];
        hold[0] = () -> {
            v.getViewTreeObserver().removeOnPreDrawListener(hold[0]);
            at[2] = SystemClock.uptimeMillis();
            v.post(() -> {
                long end = SystemClock.uptimeMillis();
                long start = at[0] > 0 ? at[0] : at[2];
                long laid = at[1] > 0 ? at[1] : at[2];
                mark(what + " first frame " + (end - start) + " ms (layout " + (laid - start) + ", pre-draw " + (at[2] - laid) + ", draw+queue " + (end - at[2]) + ")");
            });
            return true;
        };
        v.getViewTreeObserver().addOnPreDrawListener(hold[0]);
    }

    static synchronized String text() {
        StringBuilder b = new StringBuilder("MANCAT SERIES PAGE LOG\n");
        b.append("main thread over 16 ms: ").append(slow).append(" times, total ").append(slowTotal).append(" ms\n");
        b.append("frames: ").append(frames).append(", stalls over 50 ms: ").append(janks).append("\n\n");
        b.append(LOG);
        return b.toString();
    }

    static void stop() {
        if (!on) return;
        on = false;
        com.mancat.app.AppLog.watch(null);
    }
}
