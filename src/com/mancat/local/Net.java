package com.mancat.local;

import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonWriter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

final class Net {

    static final String UA = "Mancat/1.0 (Android)";
    static final long URGENT_WAIT = 5000;
    private static final int BURST = 4;
    private static final int RESERVE = 6;
    private static final Map<String, Gate> GATES = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<String> PER_MINUTE = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final ThreadLocal<Boolean> URGENT = new ThreadLocal<>();
    private static final ThreadLocal<java.util.function.BooleanSupplier> WANT = new ThreadLocal<>();

    static final class Skipped extends Status {
        Skipped() {
            super(0);
        }
    }

    static void want(java.util.function.BooleanSupplier still) {
        if (still == null) WANT.remove();
        else WANT.set(still);
    }
    private static final java.util.concurrent.atomic.AtomicInteger FRONT = new java.util.concurrent.atomic.AtomicInteger();

    static void front(boolean on) {
        if (on) FRONT.incrementAndGet();
        else FRONT.decrementAndGet();
    }

    private static void yieldToFront() {
        if (urgent()) return;
        long until = System.currentTimeMillis() + 15000;
        while (FRONT.get() > 0 && System.currentTimeMillis() < until) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    static boolean urgent() {
        return Boolean.TRUE.equals(URGENT.get());
    }

    static void urgent(boolean on) {
        if (on) URGENT.set(true);
        else URGENT.remove();
    }

    static <T> java.util.concurrent.Callable<T> carry(java.util.concurrent.Callable<T> job) {
        if (!urgent()) return job;
        return () -> {
            boolean was = urgent();
            URGENT.set(true);
            try {
                return job.call();
            } finally {
                if (!was) URGENT.remove();
            }
        };
    }

    private Net() {
    }

    static class Status extends IOException {
        final int code;

        Status(int code) {
            super("HTTP " + code);
            this.code = code;
        }
    }

    static String query(Map<String, ?> params) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, ?> e : params.entrySet()) {
            if (e.getValue() == null) continue;
            b.append(b.length() == 0 ? '?' : '&');
            try {
                b.append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=').append(URLEncoder.encode(String.valueOf(e.getValue()), "UTF-8"));
            } catch (java.io.UnsupportedEncodingException ignored) {
            }
        }
        return b.toString();
    }

    private static String limits(String host, HttpURLConnection c) {
        if (!PER_MINUTE.contains(host)) return "";
        String left = c.getHeaderField("X-RateLimit-Remaining");
        String limit = c.getHeaderField("X-RateLimit-Limit");
        String after = c.getHeaderField("Retry-After");
        return " [kalan " + left + "/" + limit + (after == null ? "" : ", bekle " + after + " sn") + "]";
    }

    private static String query(Object body) {
        if (!(body instanceof com.grack.nanojson.JsonObject)) return "";
        Object q = ((com.grack.nanojson.JsonObject) body).get("query");
        if (!(q instanceof String)) return "";
        String t = ((String) q).replaceAll("\\s+", " ");
        int at = t.indexOf('{');
        t = at < 0 ? t : t.substring(at + 1).trim();
        int cut = t.indexOf('{');
        if (cut > 0) t = t.substring(0, cut);
        if (t.length() > 60) t = t.substring(0, 60);
        Object v = ((com.grack.nanojson.JsonObject) body).get("variables");
        String vs = v == null ? "" : String.valueOf(v);
        if (vs.length() > 80) vs = vs.substring(0, 80) + "…";
        return " [" + t.trim() + (vs.isEmpty() ? "" : " " + vs) + "]";
    }

    static void perMinuteLimit(String host) {
        PER_MINUTE.add(host);
    }

    private static final class Gate {
        long next;
        long nextLow;
        long blocked;
        int limit;
        int left = -1;
        long learned;
        int sent;
        int inflight;
        int urgentWaiting;

        long gap(double perSecond, boolean urgent) {
            double rate = perSecond;
            if (limit > BURST + 1) rate = Math.min(rate, (urgent ? limit - BURST - 1 : limit / 3) / 60.0);
            return (long) Math.ceil(1000 / rate);
        }

        int keep(boolean urgent) {
            return urgent ? 2 : Math.max(RESERVE, limit / 2);
        }
    }

    private static Gate gate(String host) {
        return GATES.computeIfAbsent(host, h -> new Gate());
    }

    private static void pace(String host, double perSecond) throws Status {
        if (perSecond <= 0) return;
        Gate g = gate(host);
        boolean u = urgent();
        synchronized (g) {
            if (u) g.urgentWaiting++;
            try {
                while (true) {
                    long now = System.currentTimeMillis();
                    if (u && g.blocked - now > URGENT_WAIT) throw new Status(429);
                    boolean turn = u || g.urgentWaiting == 0;
                    boolean per = PER_MINUTE.contains(host);
                    if (!per && turn && g.left - g.sent > g.keep(u) && g.blocked <= now) {
                        g.next = Math.max(g.next, now);
                        take(host, g);
                        return;
                    }
                    long gap = g.gap(perSecond, u);
                    if (per) {
                        boolean fresh = g.left >= 0 && now - g.learned < 61000;
                        if (u && g.blocked <= now && fresh && g.left - g.sent > 10) {
                            g.next = Math.max(g.next, now);
                            take(host, g);
                            return;
                        }
                        long at = Math.max(Math.max(u ? g.next : Math.max(g.next, g.nextLow), now - (u ? gap : 0)), g.blocked);
                        if (at <= now && turn && (u || !fresh || g.left - g.sent > g.keep(false))) {
                            g.next = Math.max(g.next, at + g.gap(perSecond, true));
                            if (!u) g.nextLow = at + gap;
                            take(host, g);
                            return;
                        }
                        g.wait(at > now ? at - now : 1000);
                        continue;
                    }
                    long at = Math.max(Math.max(g.next, now - gap * BURST), g.blocked);
                    if (at <= now && turn && (u || g.left < 0 || g.left - g.sent > 1 || now - g.learned > 61000)) {
                        g.next = at + gap;
                        take(host, g);
                        return;
                    }
                    g.wait(at > now ? at - now : 1000);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                if (u) g.urgentWaiting--;
                g.notifyAll();
            }
        }
    }

    static boolean low(String host) {
        Gate g = GATES.get(host);
        if (g == null) return false;
        synchronized (g) {
            long now = System.currentTimeMillis();
            return g.blocked > now || g.left >= 0 && now - g.learned < 61000 && g.left - g.sent <= Math.max(RESERVE * 2, g.limit * 2 / 3);
        }
    }

    private static void take(String host, Gate g) {
        if (!PER_MINUTE.contains(host)) return;
        g.sent++;
        g.inflight++;
    }

    private static void release(String host) {
        if (!PER_MINUTE.contains(host)) return;
        Gate g = gate(host);
        synchronized (g) {
            if (g.inflight > 0) g.inflight--;
            g.notifyAll();
        }
    }

    private static long number(String v, long fallback) {
        try {
            return v == null ? fallback : Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static void learn(String host, HttpURLConnection c) {
        if (!PER_MINUTE.contains(host)) return;
        long limit = number(c.getHeaderField("X-RateLimit-Limit"), 0);
        long left = number(c.getHeaderField("X-RateLimit-Remaining"), -1);
        Gate g = gate(host);
        synchronized (g) {
            if (limit > 0) g.limit = (int) limit;
            if (left >= 0) {
                g.left = (int) left;
                g.learned = System.currentTimeMillis();
                g.sent = Math.max(0, g.inflight - 1);
            }
            long now = System.currentTimeMillis();
            if (left >= 0 && left <= 2) g.next = Math.max(g.next, now);
            if (left == 0) g.blocked = Math.max(g.blocked, now + 2 * g.gap(1, true));
            g.notifyAll();
        }
    }

    private static void block(String host, long until) {
        Gate g = gate(host);
        synchronized (g) {
            g.blocked = Math.max(g.blocked, until);
            g.notifyAll();
        }
    }

    static byte[] raw(String url, Object body, Map<String, String> headers, double perSecond, int tries) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < tries; attempt++) {
            URL u = new URL(url);
            yieldToFront();
            pace(u.getHost(), perSecond);
            try {
                java.util.function.BooleanSupplier still = WANT.get();
                if (still != null && !still.getAsBoolean()) throw new Skipped();
                long started = android.os.SystemClock.uptimeMillis();
                if (com.mancat.app.Sources.lewdHost(u.getHost())) throw new IOException("blocked in region");
                long waited = android.os.SystemClock.uptimeMillis() - started;
                HttpURLConnection c = (HttpURLConnection) u.openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", UA);
                c.setRequestProperty("Accept", "application/json, */*");
                if (headers != null) for (Map.Entry<String, String> h : headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
                try {
                    if (body != null) {
                        byte[] data = (body instanceof byte[] ? (byte[]) body : JsonWriter.string(body).getBytes(StandardCharsets.UTF_8));
                        c.setDoOutput(true);
                        c.setRequestMethod("POST");
                        if (headers == null || !headers.containsKey("Content-Type")) c.setRequestProperty("Content-Type", "application/json");
                        c.setFixedLengthStreamingMode(data.length);
                        try (OutputStream out = c.getOutputStream()) {
                            out.write(data);
                        }
                    }
                    int code = c.getResponseCode();
                    com.mancat.app.AppLog.net(c.getRequestMethod(), u.toString() + query(body) + limits(u.getHost(), c), code, android.os.SystemClock.uptimeMillis() - started, null, waited);
                    learn(u.getHost(), c);
                    if (code == 429 || code >= 500) {
                        long after = Math.max(1, number(c.getHeaderField("Retry-After"), 2));
                        long until = System.currentTimeMillis() + after * 1000;
                        if (code == 429) {
                            long reset = number(c.getHeaderField("X-RateLimit-Reset"), 0) * 1000;
                            if (c.getHeaderField("Retry-After") == null && reset > System.currentTimeMillis()) until = reset;
                            block(u.getHost(), until);
                        }
                        last = new Status(code);
                        long wait = until - System.currentTimeMillis();
                        if (wait > 120000 || attempt + 1 >= tries || (urgent() && wait > URGENT_WAIT)) throw last;
                        if (code != 429 || perSecond <= 0) sleep(wait);
                        continue;
                    }
                    if (code >= 400) throw new Status(code);
                    try (InputStream in = c.getInputStream()) {
                        ByteArrayOutputStream buf = new ByteArrayOutputStream();
                        byte[] chunk = new byte[16384];
                        int n;
                        while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
                        return buf.toByteArray();
                    }
                } catch (Status s) {
                    throw s;
                } catch (IOException e) {
                    com.mancat.app.AppLog.netFail(body == null ? "GET" : "POST", u.toString(), android.os.SystemClock.uptimeMillis() - started, null, waited, e);
                    last = e;
                    if (attempt + 1 >= tries) throw e;
                    sleep(1000L * (attempt + 1));
                }
            } finally {
                release(u.getHost());
            }
        }
        throw last != null ? last : new IOException("request failed");
    }

    static Object json(String url, Object body, double perSecond) throws IOException {
        try {
            return JsonParser.any().from(new String(raw(url, body, null, perSecond, 3), StandardCharsets.UTF_8));
        } catch (com.grack.nanojson.JsonParserException e) {
            throw new IOException("bad json", e);
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
