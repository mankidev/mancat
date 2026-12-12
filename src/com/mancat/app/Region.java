package com.mancat.app;

import android.content.Context;
import android.telephony.TelephonyManager;

public final class Region {
    private static volatile Boolean sim;

    private Region() {
    }

    public static boolean turkey() {
        return home() && !vpn();
    }

    private static volatile boolean vpnWas;
    private static volatile long vpnAt;

    public static boolean vpn() {
        long now = android.os.SystemClock.uptimeMillis();
        if (vpnAt != 0 && now - vpnAt < 5000) return vpnWas;
        vpnWas = vpnNow();
        vpnAt = now;
        return vpnWas;
    }

    private static boolean vpnNow() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) App.get().getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.Network n = cm == null ? null : cm.getActiveNetwork();
            android.net.NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            return nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN);
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean home() {
        Boolean t = sim;
        if (t != null) return t;
        String c = null;
        try {
            TelephonyManager tm = (TelephonyManager) App.get().getSystemService(Context.TELEPHONY_SERVICE);
            if (tm != null) {
                c = tm.getNetworkCountryIso();
                if (c == null || c.isEmpty()) c = tm.getSimCountryIso();
            }
        } catch (Exception ignored) {
        }
        if (c == null || c.isEmpty()) c = java.util.Locale.getDefault().getCountry();
        t = "tr".equalsIgnoreCase(c);
        sim = t;
        return t;
    }
}
