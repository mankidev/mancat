package com.mancat.app;

import android.content.Context;

public final class Data {
    private static volatile long checked;
    private static volatile boolean metered;
    private static final java.util.concurrent.atomic.AtomicInteger pageLoads = new java.util.concurrent.atomic.AtomicInteger();
    private static volatile long pagesQuietAt;

    private Data() {
    }

    public static boolean light() {
        return saving() || App.prefs().saver() && Region.vpn();
    }

    public static void pageStarted() {
        pageLoads.incrementAndGet();
    }

    public static void pageEnded() {
        if (pageLoads.decrementAndGet() <= 0) pagesQuietAt = android.os.SystemClock.uptimeMillis();
    }

    public static void waitForPages() {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return;
        long cap = android.os.SystemClock.uptimeMillis() + 60000;
        while (true) {
            long now = android.os.SystemClock.uptimeMillis();
            boolean busy = pageLoads.get() > 0 || pagesQuietAt > 0 && now - pagesQuietAt < 1500;
            if (!busy || now > cap) return;
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    public static boolean queued() {
        return light() || Region.vpn();
    }

    public static boolean saving() {
        if (!App.prefs().saver()) return false;
        long now = android.os.SystemClock.uptimeMillis();
        if (now - checked > 3000) {
            boolean m = false;
            try {
                android.net.ConnectivityManager cm = (android.net.ConnectivityManager) App.get().getSystemService(Context.CONNECTIVITY_SERVICE);
                m = cm != null && cm.isActiveNetworkMetered();
            } catch (Exception ignored) {
            }
            metered = m;
            checked = now;
        }
        return metered;
    }
}
