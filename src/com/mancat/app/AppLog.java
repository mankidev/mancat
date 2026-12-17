package com.mancat.app;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

public final class AppLog {

    static volatile int front;


    public interface Watcher {
        void dispatched(String what, long at, long ms);
    }

    private static final int MAX = 6000;
    private static final ArrayDeque<String> LINES = new ArrayDeque<>();
    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT);
    private static volatile Watcher watcher;
    private static long dispatchAt;
    private static String dispatchWhat;
    private static volatile long busySince;
    private static volatile int busySeq;
    private static volatile Thread sampler;
    private static final Object SAMPLE_LOCK = new Object();
    private static final java.util.Map<String, Integer> OWN = new java.util.HashMap<>();
    private static final java.util.Map<String, Integer> LEAF = new java.util.HashMap<>();
    private static int sampleSeq = -1;
    private static int sampleCount;

    private static void sample() {
        Thread main = Looper.getMainLooper().getThread();
        while (sampler == Thread.currentThread()) {
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                return;
            }
            long since = busySince;
            int seq = busySeq;
            if (since == 0 || SystemClock.uptimeMillis() - since < 40) continue;
            StackTraceElement[] st = main.getStackTrace();
            if (st.length == 0 || busySeq != seq || busySince == 0) continue;
            String own = null;
            for (StackTraceElement e : st) {
                if (e.getClassName().startsWith("com.mancat.") && !e.getClassName().startsWith("com.mancat.app.AppLog")) {
                    own = frame(e);
                    break;
                }
            }
            String leaf = frame(st[0]);
            synchronized (SAMPLE_LOCK) {
                if (sampleSeq != seq) {
                    sampleSeq = seq;
                    sampleCount = 0;
                    OWN.clear();
                    LEAF.clear();
                }
                sampleCount++;
                if (own != null) OWN.merge(own, 1, Integer::sum);
                LEAF.merge(leaf, 1, Integer::sum);
            }
        }
    }

    private static String frame(StackTraceElement e) {
        String c = e.getClassName();
        int dot = c.lastIndexOf('.');
        return (dot < 0 ? c : c.substring(dot + 1)) + "." + e.getMethodName() + ":" + e.getLineNumber();
    }

    private static String top(java.util.Map<String, Integer> m, int n) {
        java.util.List<java.util.Map.Entry<String, Integer>> l = new java.util.ArrayList<>(m.entrySet());
        l.sort((a, b) -> b.getValue() - a.getValue());
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(n, l.size()); i++) {
            if (b.length() > 0) b.append(", ");
            b.append(l.get(i).getKey()).append(" ×").append(l.get(i).getValue());
        }
        return b.toString();
    }

    private static String samples(int seq) {
        synchronized (SAMPLE_LOCK) {
            if (sampleSeq != seq || sampleCount == 0) return "";
            String own = top(OWN, 3);
            String leaf = top(LEAF, 2);
            return " | " + sampleCount + " samples" + (own.isEmpty() ? "" : ", code: " + own) + ", leaf: " + leaf;
        }
    }
    private static float downX;
    private static float downY;
    private static long downAt;

    private AppLog() {
    }

    public static boolean on() {
        App a = App.get();
        return a != null && App.prefs() != null && App.prefs().dev() && App.prefs().logRec();
    }

    public static void clear() {
        synchronized (LINES) {
            LINES.clear();
        }
    }

    public static void add(String text) {
        if (!on()) return;
        String thread = Looper.myLooper() == Looper.getMainLooper() ? "main" : Thread.currentThread().getName();
        String line;
        synchronized (TIME) {
            line = TIME.format(new Date()) + " [" + thread + "] " + text;
        }
        android.util.Log.i("Mancat", line);
        synchronized (LINES) {
            LINES.addLast(line);
            while (LINES.size() > MAX) LINES.removeFirst();
        }
    }

    public static void net(String method, String url, int code, long ms, java.net.Proxy proxy, long waited) {
        if (!on()) return;
        add("net " + method + " " + code + " " + ms + " ms" + via(proxy, waited) + " " + cut(url));
    }

    public static void netFail(String method, String url, long ms, java.net.Proxy proxy, long waited, Throwable e) {
        if (!on()) return;
        String why = e instanceof java.io.InterruptedIOException && !(e instanceof java.net.SocketTimeoutException) ? "iptal"
                : e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        if (why.length() > 120) why = why.substring(0, 120) + "…";
        add("net " + method + " ERROR " + ms + " ms" + via(proxy, waited) + " " + why + " " + cut(url));
    }

    private static String cut(String url) {
        return url == null ? "" : url.length() > 200 ? url.substring(0, 200) + "…" : url;
    }

    private static String via(java.net.Proxy proxy, long waited) {
        String w = waited >= 200 ? " waited " + waited + " ms" : "";
        if (proxy == null || proxy.type() == java.net.Proxy.Type.DIRECT) return w.isEmpty() ? "" : " [direct" + w + "]";
        return " [" + (proxy.type() == java.net.Proxy.Type.SOCKS ? "tor" : "split") + w + "]";
    }

    public static void watch(Watcher w) {
        watcher = w;
    }

    public static String memory() {
        StringBuilder b = new StringBuilder();
        try {
            android.os.Debug.MemoryInfo mine = new android.os.Debug.MemoryInfo();
            android.os.Debug.getMemoryInfo(mine);
            Runtime rt = Runtime.getRuntime();
            b.append("uygulama ").append(mine.getTotalPss() / 1024).append(" MB (java ")
                    .append((rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)).append('/').append(rt.maxMemory() / (1024 * 1024))
                    .append(", native ").append(android.os.Debug.getNativeHeapAllocatedSize() / (1024 * 1024))
                    .append(", grafik ").append(stat(mine, "summary.graphics"))
                    .append(", cover cache ").append(com.mancat.image.Images.cacheMb()).append('/').append(com.mancat.image.Images.cacheMaxMb())
                    .append(" MB)");
            android.app.ActivityManager am = App.get().getSystemService(android.app.ActivityManager.class);
            if (am != null) {
                android.app.ActivityManager.MemoryInfo sys = new android.app.ActivityManager.MemoryInfo();
                am.getMemoryInfo(sys);
                b.append(", system free ").append(sys.availMem / (1024 * 1024)).append('/').append(sys.totalMem / (1024 * 1024)).append(" MB");
                if (sys.lowMemory) b.append(" (low)");
            }
        } catch (RuntimeException e) {
            b.append("unreadable");
        }
        return b.toString();
    }

    private static String stat(android.os.Debug.MemoryInfo m, String key) {
        String v = m.getMemoryStat(key);
        if (v == null) return "?";
        try {
            return (Integer.parseInt(v.trim()) / 1024) + "";
        } catch (NumberFormatException e) {
            return "?";
        }
    }

    public static String text() {
        StringBuilder b = new StringBuilder("MANCAT UYGULAMA KAYDI\n");
        try {
            b.append("uygulama: ").append(App.get().getPackageManager().getPackageInfo(App.get().getPackageName(), 0).versionName);
        } catch (Exception ignored) {
        }
        b.append(", cihaz: ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL)
                .append(", Android ").append(android.os.Build.VERSION.RELEASE).append('\n');
        b.append("bellek: ").append(memory()).append('\n');
        synchronized (LINES) {
            for (String l : LINES) b.append(l).append('\n');
        }
        return b.toString();
    }

    public static void printer(boolean enable) {
        if (!enable) {
            Looper.getMainLooper().setMessageLogging(null);
            sampler = null;
            busySince = 0;
            return;
        }
        if (sampler == null) {
            Thread t = new Thread(AppLog::sample, "stall-sampler");
            t.setDaemon(true);
            sampler = t;
            t.start();
        }
        Looper.getMainLooper().setMessageLogging(s -> {
            long now = SystemClock.uptimeMillis();
            if (s.startsWith(">>>>>")) {
                dispatchAt = now;
                dispatchWhat = s;
                busySeq++;
                busySince = now;
            } else if (s.startsWith("<<<<<") && dispatchWhat != null) {
                busySince = 0;
                long d = now - dispatchAt;
                String what = clean(dispatchWhat);
                dispatchWhat = null;
                Watcher w = watcher;
                if (w != null && d >= 16) w.dispatched(what, dispatchAt, d);
                if (d >= 50) add("main thread " + d + " ms: " + what + (d >= 80 ? samples(busySeq) : ""));
            }
        });
    }

    static void install(Application app) {
        printer(on());
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(Activity a, Bundle state) {
                add("screen opened: " + a.getClass().getSimpleName() + extras(a));
                hook(a);
            }

            @Override
            public void onActivityStarted(Activity a) {
            }

            @Override
            public void onActivityResumed(Activity a) {
                front++;
                add("screen in front: " + a.getClass().getSimpleName());
            }

            @Override
            public void onActivityPaused(Activity a) {
                front--;
                add("screen in back: " + a.getClass().getSimpleName());
            }

            @Override
            public void onActivityStopped(Activity a) {
            }

            @Override
            public void onActivitySaveInstanceState(Activity a, Bundle out) {
            }

            @Override
            public void onActivityDestroyed(Activity a) {
                add("screen closed: " + a.getClass().getSimpleName());
            }
        });
    }

    static String clean(String s) {
        int h = s.indexOf('{');
        String rest = s.substring(Math.min(s.length(), s.indexOf("to ") + 3));
        if (h > 0) {
            int sp = s.indexOf("} ", h);
            if (sp > 0) rest = s.substring(sp + 2);
        }
        return rest.length() > 140 ? rest.substring(0, 140) : rest;
    }

    private static String extras(Activity a) {
        Bundle b = a.getIntent() == null ? null : a.getIntent().getExtras();
        if (b == null || b.isEmpty()) return "";
        StringBuilder s = new StringBuilder(" (");
        for (String k : b.keySet()) {
            if (s.length() > 2) s.append(", ");
            Object v = b.get(k);
            String t = String.valueOf(v);
            s.append(k).append('=').append(t.length() > 60 ? t.substring(0, 60) : t);
        }
        return s.append(')').toString();
    }

    private static volatile android.os.Handler frameHandler;

    private static void frames(Activity a) {
        if (android.os.Build.VERSION.SDK_INT < 24) return;
        android.os.Handler h = frameHandler;
        if (h == null) {
            android.os.HandlerThread t = new android.os.HandlerThread("frame-metrics");
            t.start();
            h = new android.os.Handler(t.getLooper());
            frameHandler = h;
        }
        String name = a.getClass().getSimpleName();
        a.getWindow().addOnFrameMetricsAvailableListener((win, fm, dropped) -> {
            if (!on()) return;
            long total = fm.getMetric(android.view.FrameMetrics.TOTAL_DURATION) / 1000000;
            if (total < 60) return;
            StringBuilder b = new StringBuilder("frame ").append(total).append(" ms ").append(name).append(": ");
            b.append("input ").append(ms(fm, android.view.FrameMetrics.INPUT_HANDLING_DURATION));
            b.append(", anim ").append(ms(fm, android.view.FrameMetrics.ANIMATION_DURATION));
            b.append(", measure ").append(ms(fm, android.view.FrameMetrics.LAYOUT_MEASURE_DURATION));
            b.append(", record ").append(ms(fm, android.view.FrameMetrics.DRAW_DURATION));
            b.append(", sync ").append(ms(fm, android.view.FrameMetrics.SYNC_DURATION));
            b.append(", komut ").append(ms(fm, android.view.FrameMetrics.COMMAND_ISSUE_DURATION));
            b.append(", takas ").append(ms(fm, android.view.FrameMetrics.SWAP_BUFFERS_DURATION));
            if (android.os.Build.VERSION.SDK_INT >= 31) b.append(", gpu ").append(ms(fm, android.view.FrameMetrics.GPU_DURATION));
            if (fm.getMetric(android.view.FrameMetrics.FIRST_DRAW_FRAME) == 1) b.append(", first frame");
            add(b.toString());
        }, h);
    }

    private static long ms(android.view.FrameMetrics fm, int id) {
        return fm.getMetric(id) / 1000000;
    }

    private static void hook(Activity a) {
        try {
            frames(a);
        } catch (Exception ignored) {
        }
        Window w = a.getWindow();
        Window.Callback orig = w.getCallback();
        if (orig == null) return;
        Object proxy = java.lang.reflect.Proxy.newProxyInstance(Window.Callback.class.getClassLoader(), new Class<?>[]{Window.Callback.class}, (p, m, args) -> {
            if ("dispatchTouchEvent".equals(m.getName()) && args != null && args.length == 1 && args[0] instanceof MotionEvent) {
                MotionEvent e = (MotionEvent) args[0];
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    downX = e.getRawX();
                    downY = e.getRawY();
                    downAt = e.getEventTime();
                }
                if (e.getActionMasked() == MotionEvent.ACTION_UP && on()) {
                    int moved = (int) Math.hypot(e.getRawX() - downX, e.getRawY() - downY);
                    long held = e.getEventTime() - downAt;
                    String kind = moved > 40 ? "scroll " + moved + " px" : held > 500 ? "long press " + held + " ms" : "tap";
                    View hit = find(w.getDecorView(), (int) e.getRawX(), (int) e.getRawY());
                    add(kind + " " + a.getClass().getSimpleName() + " x=" + (int) e.getRawX() + " y=" + (int) e.getRawY() + ": " + describe(hit));
                }
            }
            try {
                return m.invoke(orig, args);
            } catch (java.lang.reflect.InvocationTargetException ex) {
                throw ex.getCause();
            }
        });
        w.setCallback((Window.Callback) proxy);
    }

    private static View find(View v, int x, int y) {
        if (v == null || v.getVisibility() != View.VISIBLE) return null;
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        if (x < at[0] || y < at[1] || x >= at[0] + v.getWidth() || y >= at[1] + v.getHeight()) return null;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                View c = find(g.getChildAt(i), x, y);
                if (c != null && (c.isClickable() || c.isLongClickable() || c instanceof TextView)) return c;
                if (c != null) {
                    View p = clickableParent(c, v);
                    if (p != null) return p;
                }
            }
        }
        return v;
    }

    private static View clickableParent(View c, View stop) {
        View v = c;
        while (v != null && v != stop) {
            if (v.isClickable()) return v;
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        return null;
    }

    private static String describe(View v) {
        if (v == null) return "-";
        StringBuilder b = new StringBuilder(v.getClass().getSimpleName());
        CharSequence cd = v.getContentDescription();
        if (cd != null && cd.length() > 0) b.append(" \"").append(cd).append('"');
        String t = firstText(v, 0);
        if (t != null) b.append(" \"").append(t.length() > 60 ? t.substring(0, 60) : t).append('"');
        Object tag = v.getTag();
        if (tag != null) b.append(" tag=").append(String.valueOf(tag).length() > 40 ? String.valueOf(tag).substring(0, 40) : tag);
        return b.toString();
    }

    private static String firstText(View v, int depth) {
        if (v instanceof TextView) {
            CharSequence s = ((TextView) v).getText();
            if (s != null && s.length() > 0) return s.toString().replace('\n', ' ');
        }
        if (v instanceof ViewGroup && depth < 4) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                String t = firstText(g.getChildAt(i), depth + 1);
                if (t != null) return t;
            }
        }
        return null;
    }
}
