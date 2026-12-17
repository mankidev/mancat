package com.mancat.app;

import android.app.Application;

import com.mancat.api.Api;
import com.mancat.image.Images;

public final class App extends Application {

    private static App instance;
    private Prefs prefs;
    private Api api;

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            getSystemService(android.net.ConnectivityManager.class).registerDefaultNetworkCallback(new android.net.ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(android.net.Network n) {
                    com.mancat.local.Catalog.networkChanged();
                }

                @Override
                public void onLost(android.net.Network n) {
                    com.mancat.local.Catalog.networkChanged();
                }
            });
        } catch (RuntimeException ignored) {
        }
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            crash(t, e);
            if (previous != null) previous.uncaughtException(t, e);
        });
        instance = this;
        prefs = new Prefs(this);
        AppLog.install(this);
        com.mancat.reader.Trace.on = prefs.dev() && prefs.logRec();
        com.mancat.local.Trace.enable(prefs.dev() && prefs.logRec());
        api = new Api(prefs);
        L.init(this);
        Library.init(this, prefs);
        History.init(this);
        Images.init(this);
        Sources.init(this);
        com.mancat.source.Finder.init(this);
        com.mancat.engine.net.Http.ROUTER = Split::route;
        Alerts.schedule(this);
        new Thread(this::exits, "exit-report").start();
    }

    private void exits() {
        if (android.os.Build.VERSION.SDK_INT < 30) return;
        try {
            android.app.ActivityManager am = getSystemService(android.app.ActivityManager.class);
            android.content.SharedPreferences sp = getSharedPreferences("exit", MODE_PRIVATE);
            long seen = sp.getLong("seen", 0);
            long newest = seen;
            for (android.app.ApplicationExitInfo x : am.getHistoricalProcessExitReasons(getPackageName(), 0, 16)) {
                long at = x.getTimestamp();
                if (at <= seen) continue;
                newest = Math.max(newest, at);
                String why = reason(x.getReason());
                if (why == null) continue;
                StringBuilder b = new StringBuilder();
                b.append(new java.util.Date(at)).append('\n')
                        .append("reason ").append(why).append('\n')
                        .append("status ").append(x.getStatus()).append('\n')
                        .append("importance ").append(x.getImportance()).append('\n')
                        .append("pss ").append(x.getPss() / 1024).append(" MB, rss ").append(x.getRss() / 1024).append(" MB\n")
                        .append("process ").append(x.getProcessName()).append('\n')
                        .append("description ").append(x.getDescription()).append('\n');
                save("mancat-exit-" + at + ".txt", "text/plain", b.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                try (java.io.InputStream in = x.getTraceInputStream()) {
                    if (in == null) continue;
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0 && out.size() < 4 << 20) out.write(buf, 0, n);
                    boolean nat = x.getReason() == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE;
                    save("mancat-exit-" + at + (nat ? "-tombstone.bin" : "-trace.txt"), nat ? "application/octet-stream" : "text/plain", out.toByteArray());
                }
            }
            if (newest > seen) sp.edit().putLong("seen", newest).apply();
        } catch (Throwable ignored) {
        }
    }

    private static String reason(int r) {
        switch (r) {
            case android.app.ApplicationExitInfo.REASON_CRASH: return "crash";
            case android.app.ApplicationExitInfo.REASON_CRASH_NATIVE: return "native crash";
            case android.app.ApplicationExitInfo.REASON_ANR: return "anr";
            case android.app.ApplicationExitInfo.REASON_LOW_MEMORY: return "low memory";
            case android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "excessive resource usage";
            case android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "initialization failure";
            case android.app.ApplicationExitInfo.REASON_SIGNALED: return "signaled";
            case android.app.ApplicationExitInfo.REASON_OTHER: return "other";
            default: return null;
        }
    }

    public void save(String name, String mime, byte[] data) throws java.io.IOException {
        android.content.ContentValues v = new android.content.ContentValues();
        v.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name);
        v.put(android.provider.MediaStore.Downloads.MIME_TYPE, mime);
        android.net.Uri uri = getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) return;
        try (java.io.OutputStream out = getContentResolver().openOutputStream(uri)) {
            if (out != null) out.write(data);
        }
    }

    public static void report(String name, String text) {
        App a = instance;
        if (a == null) return;
        try {
            a.save(name, "text/plain", text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    public static App get() {
        return instance;
    }

    public static Prefs prefs() {
        return instance.prefs;
    }

    public static Api api() {
        return instance.api;
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_BACKGROUND && !visible()) com.mancat.image.Images.trim(0);
        new Thread(() -> AppLog.add("memory warning " + level + " | " + AppLog.memory()), "mem-log").start();
        if (level >= TRIM_MEMORY_UI_HIDDEN) com.mancat.ui.ReaderActivity.trimMemory();
    }

    private static boolean visible() {
        android.app.ActivityManager.RunningAppProcessInfo me = new android.app.ActivityManager.RunningAppProcessInfo();
        android.app.ActivityManager.getMyMemoryState(me);
        return me.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE;
    }

    private void crash(Thread t, Throwable e) {
        if (android.os.Build.VERSION.SDK_INT < 29) return;
        try {
            java.io.StringWriter w = new java.io.StringWriter();
            e.printStackTrace(new java.io.PrintWriter(w));
            Runtime r = Runtime.getRuntime();
            String text = new java.util.Date() + "\nthread " + t.getName() + "\nheap " + (r.totalMemory() - r.freeMemory()) / 1048576 + "/" + r.maxMemory() / 1048576 + " MB\n" + w;
            save("mancat-crash-" + System.currentTimeMillis() + ".txt", "text/plain", text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }
}
