package com.mancat.engine.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLException;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

public final class Http {
    public static final String DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 13; SM-G991B) AppleWebKit/537.36 (KHTML, like Gecko) "
      + "Chrome/120.0.0.0 Mobile Safari/537.36";

    private static final int MAX_REDIRECTS = 6;
    private static final int MAX_BODY_BYTES = 32 * 1024 * 1024;

    private static final CookieManager COOKIES = new CookieManager(null, CookiePolicy.ACCEPT_ALL);

    static {
        CookieHandler.setDefault(COOKIES);
    }

    private static final ConcurrentHashMap<String, Gate> GATES = new ConcurrentHashMap<String, Gate>();
    private static final Map<String, Long> COOLDOWN = new ConcurrentHashMap<String, Long>();
    private static final ConcurrentHashMap<String, AtomicInteger> COUNTS = new ConcurrentHashMap<String, AtomicInteger>();
    private static final java.util.concurrent.atomic.AtomicLong BYTES = new java.util.concurrent.atomic.AtomicLong();
    private static final int DEFAULT_PERMITS = Integer.getInteger("mancat.permits", 4);
    private static final long DEFAULT_PERIOD_MS = 1000;
    private static final int CONNECTIONS_PER_HOST = Integer.getInteger("mancat.connections", 4);
    private static final int IMAGE_PERMITS = Integer.getInteger("mancat.imagePermits", 16);
    private static final int IMAGE_CONNECTIONS = Integer.getInteger("mancat.imageConnections", 6);
    private static final long MIN_COOLDOWN_MS = 30000;
    private static final ThreadLocal<Boolean> QUIET = new ThreadLocal<Boolean>();
    private static final long MAX_COOLDOWN_MS = 300000;

    public interface Solver {
        boolean solve(String url, boolean interactive);
    }

    private static volatile Solver solver;
    private static final ConcurrentHashMap<String, Long> SOLVED = new ConcurrentHashMap<String, Long>();
    private static final ConcurrentHashMap<String, Long> DECLINED = new ConcurrentHashMap<String, Long>();
    private static final ConcurrentHashMap<String, Object> SOLVING = new ConcurrentHashMap<String, Object>();
    private static final long DECLINE_MS = 10000;

    private static final ConcurrentHashMap<String, String> HOST_AGENTS = new ConcurrentHashMap<String, String>();
    private static volatile String userAgent = DEFAULT_UA;
    private static volatile String acceptLanguage = "tr-TR,tr;q=0.9,en;q=0.8";

    public static void setSolver(Solver s) {
        solver = s;
    }

    public static String userAgent() {
        return userAgent;
    }

    public static void importCookies(String url, String header) {
        if (header == null || header.isEmpty()) return;
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            return;
        }
        String host = uri.getHost();
        if (host == null) return;
        for (String part : header.split(";")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            java.net.HttpCookie cookie = new java.net.HttpCookie(part.substring(0, eq).trim(), part.substring(eq + 1).trim());
            cookie.setDomain(host);
            cookie.setPath("/");
            cookie.setVersion(0);
            COOKIES.getCookieStore().add(URI.create(uri.getScheme() + "://" + host + "/"), cookie);
        }
    }

    public static void forgetDecline(String host) {
        if (host != null) DECLINED.remove(host.toLowerCase());
    }

    public static void setHostUserAgent(String domain, String ua) {
        HOST_AGENTS.put(domain.toLowerCase(), ua);
    }

    private static String agentFor(String host) {
        if (!HOST_AGENTS.isEmpty() && host != null) {
            String h = host.toLowerCase();
            for (Map.Entry<String, String> e : HOST_AGENTS.entrySet()) {
                if (h.equals(e.getKey()) || h.endsWith("." + e.getKey())) return e.getValue();
            }
        }
        return userAgent;
    }

    public static void setDefaultUserAgent(String ua) {
        if (ua != null && !ua.isEmpty()) userAgent = ua;
    }

    public static void setAcceptLanguage(String value) {
        if (value != null && !value.isEmpty()) acceptLanguage = value;
    }

    public static Map<String, Integer> requestCounts() {
        Map<String, Integer> out = new java.util.TreeMap<String, Integer>();
        for (Map.Entry<String, AtomicInteger> e : COUNTS.entrySet()) out.put(e.getKey(), e.getValue().get());
        return out;
    }

    public static long bytesReceived() {
        return BYTES.get();
    }

    public static void resetCounts() {
        COUNTS.clear();
        BYTES.set(0);
    }

    private int connectTimeoutMs = 20000;
    private int readTimeoutMs = 30000;
    private int retries = 2;

    public Http timeouts(int connectMs, int readMs) {
        this.connectTimeoutMs = connectMs;
        this.readTimeoutMs = readMs;
        return this;
    }

    public Http retries(int n) {
        this.retries = n;
        return this;
    }

    public static void clearCookies() {
        COOKIES.getCookieStore().removeAll();
    }

    public static void setRateLimit(String host, int permits, long periodMs) {
        GATES.put(host.toLowerCase(), new Gate(permits, periodMs, CONNECTIONS_PER_HOST));
    }

    public static void setLimits(String host, int permits, long periodMs, int connections) {
        GATES.put(host.toLowerCase(), new Gate(permits, periodMs, connections));
    }

    public Response get(String url, Map<String, String> headers) throws IOException {
        return execute(new Request(url).headers(headers));
    }

    public static final ThreadLocal<Integer> QUICK = new ThreadLocal<>();

    public interface Relocator {
        boolean relocate(String url);
    }

    public static volatile Relocator relocator;
    private static final ConcurrentHashMap<String, String> MOVED = new ConcurrentHashMap<String, String>();

    public static void moved(String oldBase, String newBase) {
        try {
            String from = new java.net.URL(oldBase).getHost().toLowerCase();
            String to = new java.net.URL(newBase).getHost().toLowerCase();
            if (!from.equals(to)) MOVED.put(from, to);
        } catch (IOException ignored) {
        }
    }

    public static String moved(String url) {
        if (MOVED.isEmpty() || url == null) return url;
        int s = url.indexOf("://");
        if (s < 0) return url;
        int e = url.indexOf('/', s + 3);
        String host = (e < 0 ? url.substring(s + 3) : url.substring(s + 3, e)).toLowerCase();
        String to = MOVED.get(host);
        return to == null ? url : url.substring(0, s + 3) + to + (e < 0 ? "" : url.substring(e));
    }

    public static String relocate(String url) {
        Relocator r = relocator;
        if (r == null || url == null) return null;
        try {
            if (!r.relocate(url)) return null;
        } catch (RuntimeException e) {
            return null;
        }
        String next = moved(url);
        return next.equals(url) ? null : next;
    }

    public Response execute(Request req) throws IOException {
        String now = moved(req.url);
        if (!now.equals(req.url)) req = req.at(now);
        try {
            return run(req);
        } catch (UnknownHostException e) {
            String next = relocate(req.url);
            if (next == null) throw e;
            return run(req.at(next));
        }
    }

    private Response run(Request req) throws IOException {
        int allowed = QUICK.get() != null ? 0 : Math.min(retries, 1);
        IOException last = null;
        for (int attempt = 0; attempt <= allowed; attempt++) {
            try {
                long sentAt = System.currentTimeMillis();
                Response r = once(req);
                if (r.isChallenge()) return solveAndRetry(req, r, sentAt);
                if (r.code == 429 || r.code == 503) {
                    coolDown(r);
                    return r;
                }
                if (r.code >= 500 && attempt < allowed) {
                    sleep(2000);
                    continue;
                }
                return r;
            } catch (UnknownHostException e) {
                throw e;
            } catch (SSLException e) {
                throw e;
            } catch (IOException e) {
                last = e;
                if (attempt < allowed) sleep(1500);
            }
        }
        throw last != null ? last : new IOException("request failed: " + req.url);
    }

    private Response solveAndRetry(Request req, Response r, long sentAt) throws IOException {
        Solver s = solver;
        if (s == null || req.background || req.image) return r;
        String host = new URL(r.url).getHost().toLowerCase();
        Object lock = SOLVING.get(host);
        if (lock == null) {
            SOLVING.putIfAbsent(host, new Object());
            lock = SOLVING.get(host);
        }
        synchronized (lock) {
            Long solved = SOLVED.get(host);
            if (solved == null || solved < sentAt) {
                Long declined = DECLINED.get(host);
                if (declined != null && declined > System.currentTimeMillis()) return r;
                if (!s.solve(r.url, !req.quiet && QUIET.get() == null)) {
                    DECLINED.put(host, System.currentTimeMillis() + DECLINE_MS);
                    return r;
                }
                SOLVED.put(host, System.currentTimeMillis());
            }
        }
        Response again = once(req);
        if (again.isChallenge()) DECLINED.put(host, System.currentTimeMillis() + DECLINE_MS);
        return again;
    }

    private static void coolDown(Response r) {
        long wait = MIN_COOLDOWN_MS;
        List<String> header = r.headers.get("Retry-After");
        if (header != null && !header.isEmpty()) {
            try {
                wait = Math.max(wait, Long.parseLong(header.get(0).trim()) * 1000L);
            } catch (NumberFormatException ignored) {
            }
        }
        try {
            String host = new URL(r.url).getHost().toLowerCase();
            COOLDOWN.put(host, System.currentTimeMillis() + Math.min(wait, MAX_COOLDOWN_MS));
        } catch (IOException ignored) {
        }
    }

    public static final class Blocked extends IOException {
        Blocked(String host) {
            super("country blocked: " + host);
        }
    }

    private static final java.util.Set<String> BLOCK_PAGES = new java.util.HashSet<>(java.util.Arrays.asList("195.175.254.2", "193.192.98.41"));

    public interface Router {
        java.net.Proxy route(String host, String referer) throws IOException;
    }

    public static volatile Router ROUTER;

    public static boolean blocked(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof Blocked || t instanceof javax.net.ssl.SSLHandshakeException) return true;
            String m = String.valueOf(t.getMessage()).toLowerCase(java.util.Locale.ROOT);
            if (t instanceof javax.net.ssl.SSLException && (m.contains("reset") || m.contains("closed") || m.contains("eof"))) return true;
            if (t instanceof java.net.SocketException && m.contains("reset")) return true;
            if (t.getCause() == t) break;
        }
        return false;
    }

    public static boolean blockPage(InetAddress a) {
        return BLOCK_PAGES.contains(a.getHostAddress());
    }

    private static void requirePublicHost(String host) throws IOException {
        for (InetAddress a : InetAddress.getAllByName(host)) {
            if (BLOCK_PAGES.contains(a.getHostAddress())) throw new Blocked(host);
            if (a.isLoopbackAddress() || a.isAnyLocalAddress() || a.isLinkLocalAddress()
                || a.isSiteLocalAddress() || a.isMulticastAddress()) {
                throw new IOException("local address blocked: " + host);
            }
        }
    }

    public static void quietThread(boolean on) {
        if (on) QUIET.set(Boolean.TRUE);
        else QUIET.remove();
    }

    private static Gate gate(String host, boolean image) {
        String key = image ? host + "#img" : host;
        Gate existing = GATES.get(key);
        if (existing != null) return existing;
        Gate made = image ? new Gate(IMAGE_PERMITS, DEFAULT_PERIOD_MS, IMAGE_CONNECTIONS)
            : new Gate(DEFAULT_PERMITS, DEFAULT_PERIOD_MS, CONNECTIONS_PER_HOST);
        existing = GATES.putIfAbsent(key, made);
        return existing != null ? existing : made;
    }

    private Response once(Request req) throws IOException {
        String url = req.url;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            URL u = new URL(url);
            String protocol = u.getProtocol().toLowerCase();
            if (!protocol.equals("https") && !protocol.equals("http")) throw new IOException("unsupported url");
            String host = u.getHost().toLowerCase();
            Long until = COOLDOWN.get(host);
            if (until != null && until > System.currentTimeMillis()) throw new IOException("cooling down: " + host);
            Router router = ROUTER;
            long asked = android.os.SystemClock.uptimeMillis();
            java.net.Proxy proxy;
            try {
                proxy = router == null ? null : router.route(host, req.headers.get("Referer"));
            } catch (IOException e) {
                com.mancat.app.AppLog.netFail(req.body == null ? req.method : "POST", u.toString(), android.os.SystemClock.uptimeMillis() - asked, null, android.os.SystemClock.uptimeMillis() - asked, e);
                throw e;
            }
            long waited = android.os.SystemClock.uptimeMillis() - asked;
            if (proxy == null) requirePublicHost(host);
            Gate gate = gate(host, req.image);
            if (!gate.enter(req.background)) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            }
            try {
                COUNTS.putIfAbsent(host, new AtomicInteger());
                COUNTS.get(host).incrementAndGet();

                long started = android.os.SystemClock.uptimeMillis();
                HttpURLConnection c = (HttpURLConnection) (proxy == null ? u.openConnection() : u.openConnection(proxy));
                try {
                    c.setInstanceFollowRedirects(false);
                    Integer quick = QUICK.get();
                    c.setConnectTimeout(quick == null ? connectTimeoutMs : Math.min(connectTimeoutMs, quick));
                    c.setReadTimeout(quick == null ? readTimeoutMs : Math.min(readTimeoutMs, quick));
                    c.setRequestMethod(req.body == null ? req.method : "POST");
                    c.setRequestProperty("User-Agent", req.userAgent != null ? req.userAgent : agentFor(host));
                    c.setRequestProperty("Accept-Encoding", "gzip, deflate");
                    c.setRequestProperty("Accept-Language", acceptLanguage);
                    if (!req.headers.containsKey("Accept")) {
                        c.setRequestProperty("Accept",
                            "text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,*/*;q=0.8");
                    }
                    for (Map.Entry<String, String> e : req.headers.entrySet()) {
                        c.setRequestProperty(e.getKey(), e.getValue());
                    }

                    if (req.body != null) {
                        c.setDoOutput(true);
                        if (!req.headers.containsKey("Content-Type")) {
                            c.setRequestProperty("Content-Type", req.contentType);
                        }
                        OutputStream os = c.getOutputStream();
                        try {
                            os.write(req.body);
                        } finally {
                            os.close();
                        }
                    }

                    int code = c.getResponseCode();
                    com.mancat.app.AppLog.net(c.getRequestMethod(), u.toString(), code, android.os.SystemClock.uptimeMillis() - started, proxy, waited);
                    if (code >= 300 && code < 400) {
                        String location = c.getHeaderField("Location");
                        c.disconnect();
                        if (location == null) return new Response(code, url, emptyHeaders(), new byte[0]);
                        url = URI.create(url).resolve(location).toString();

                        if (code == 303 || (req.body != null && (code == 301 || code == 302))) {
                            Request next = new Request(url).headers(req.headers).userAgent(req.userAgent);
                            next.background = req.background;
                            next.quiet = req.quiet;
                            next.image = req.image;
                            req = next;
                        }
                        continue;
                    }

                    Map<String, List<String>> headers = c.getHeaderFields();
                    byte[] body = readBody(c, code, req.maxBytes);
                    BYTES.addAndGet(body.length);
                    c.disconnect();
                    return new Response(code, url, headers, body);
                } catch (IOException e) {
                    com.mancat.app.AppLog.netFail(req.body == null ? req.method : "POST", u.toString(), android.os.SystemClock.uptimeMillis() - started, proxy, waited, e);
                    throw e;
                }
            } finally {
                gate.leave();
            }
        }
        throw new IOException("too many redirects: " + req.url);
    }

    private static byte[] readBody(HttpURLConnection c, int code, int limit) throws IOException {
        InputStream raw = code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (raw == null) return new byte[0];
        String enc = c.getContentEncoding();
        InputStream in = raw;
        try {
            if ("gzip".equalsIgnoreCase(enc)) in = new GZIPInputStream(raw);
            else if ("deflate".equalsIgnoreCase(enc)) in = new InflaterInputStream(raw);
            int expected = c.getContentLength();
            if (limit > 0 && expected > limit) expected = limit;
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(8192, expected));
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (limit > 0 && out.size() >= limit) break;
                if (out.size() > MAX_BODY_BYTES) throw new IOException("response body too large");
            }
            return out.toByteArray();
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static Map<String, List<String>> emptyHeaders() {
        return new LinkedHashMap<String, List<String>>();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    public static final class Request {
        final String url;
        String method = "GET";
        String userAgent;
        String contentType = "application/x-www-form-urlencoded";
        byte[] body;
        boolean background;
        boolean quiet;
        boolean image;
        int maxBytes;
        final Map<String, String> headers = new LinkedHashMap<String, String>();

        public Request(String url) {
            this.url = url;
        }

        Request at(String other) {
            Request r = new Request(other);
            r.method = method;
            r.userAgent = userAgent;
            r.contentType = contentType;
            r.body = body;
            r.background = background;
            r.quiet = quiet;
            r.image = image;
            r.maxBytes = maxBytes;
            r.headers.putAll(headers);
            return r;
        }

        public Request header(String name, String value) {
            headers.put(name, value);
            return this;
        }

        public Request headers(Map<String, String> h) {
            if (h != null) headers.putAll(h);
            return this;
        }

        public Request maxBytes(int limit) {
            this.maxBytes = limit;
            return this;
        }

        public Request quiet() {
            this.quiet = true;
            return this;
        }

        public Request background() {
            this.background = true;
            return this;
        }

        public Request image() {
            this.image = true;
            return this;
        }

        public Request userAgent(String ua) {
            this.userAgent = ua;
            return this;
        }

        public Request referer(String url) {
            return header("Referer", url);
        }

        public Request form(Map<String, String> fields) {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : fields.entrySet()) {
                if (sb.length() > 0) sb.append('&');
                sb.append(urlEncode(e.getKey())).append('=').append(urlEncode(e.getValue()));
            }
            return body(sb.toString().getBytes(Charsets.UTF_8), "application/x-www-form-urlencoded");
        }

        public Request json(String body) {
            return body(body.getBytes(Charsets.UTF_8), "application/json");
        }

        public Request body(byte[] data, String type) {
            this.body = data;
            this.contentType = type;
            this.method = "POST";
            return this;
        }
    }

    public static final class Response {
        public final int code;
        public final String url;
        public final Map<String, List<String>> headers;
        public final byte[] body;

        Response(int code, String url, Map<String, List<String>> headers, byte[] body) {
            this.code = code;
            this.url = url;
            this.headers = headers;
            this.body = body;
        }

        public boolean ok() {
            return code >= 200 && code < 300;
        }

        public String header(String name) {
            for (Map.Entry<String, List<String>> e : headers.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) {
                    List<String> v = e.getValue();
                    return v.isEmpty() ? null : v.get(0);
                }
            }
            return null;
        }

        public String string() {
            return Charsets.decode(body, header("Content-Type"));
        }

        public boolean isChallenge() {
            if (code != 403 && code != 503) return false;
            String s = new String(body, 0, Math.min(body.length, 4096), Charsets.UTF_8);
            return s.contains("cf-browser-verification") || s.contains("Just a moment")
                || s.contains("challenge-platform") || s.contains("cf_chl");
        }
    }

    private static final class Gate {
        private final int permits;
        private final long periodMs;
        private final List<Long> stamps = new ArrayList<Long>();
        private final int connections;
        private int active;
        private int foregroundWaiting;

        Gate(int permits, long periodMs, int connections) {
            this.permits = permits;
            this.periodMs = periodMs;
            this.connections = connections;
        }

        synchronized boolean enter(boolean background) {
            if (!background) foregroundWaiting++;
            try {
                while (true) {
                    long now = System.currentTimeMillis();
                    while (!stamps.isEmpty() && now - stamps.get(0) >= periodMs) stamps.remove(0);
                    boolean yield = background && foregroundWaiting > 0;
                    if (!yield && active < connections && stamps.size() < permits) {
                        stamps.add(now);
                        active++;
                        return true;
                    }
                    try {
                        if (stamps.size() < permits) wait();
                        else wait(Math.max(1, periodMs - (now - stamps.get(0))));
                    } catch (InterruptedException e) {
                        return false;
                    }
                }
            } finally {
                if (!background && --foregroundWaiting == 0) notifyAll();
            }
        }

        synchronized void leave() {
            active--;
            notifyAll();
        }
    }
}
