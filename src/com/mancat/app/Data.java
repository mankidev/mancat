package com.mancat.app;

import android.content.Context;

public final class Data {
    private static volatile long checked;
    private static volatile boolean metered;

    private Data() {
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
