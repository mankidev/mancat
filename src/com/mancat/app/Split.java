package com.mancat.app;

import com.mancat.source.Finder;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class Split {
    private static final long FAIL_MS = 30L * 60 * 1000;
    private static final Map<String, Long> FAILED = new ConcurrentHashMap<>();
    private static final Map<String, Integer> STRIKES = new ConcurrentHashMap<>();
    private static final Map<String, Integer> STYLE = new ConcurrentHashMap<>();
    private static final java.util.Set<String> DNS_BLOCKED = ConcurrentHashMap.newKeySet();
    private static final java.util.Set<String> LEARNED = ConcurrentHashMap.newKeySet();
    private static final int STYLES = 3;
    private static final Object LOCK = new Object();
    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "split");
        t.setDaemon(true);
        return t;
    });
    private static volatile int port;

    private Split() {
    }

    public static Proxy route(String host, String referer) throws IOException {
        if (Sources.lewdHost(host)) throw new IOException("blocked in region");
        if (host == null || !allowed(host)) return null;
        if (!failed(host)) return proxy();
        if (learned(host)) throw new IOException("split cooling down: " + host);
        return null;
    }

    public static Proxy via(String host) throws IOException {
        if (host == null || !learned(host)) return null;
        if (failed(host)) throw new IOException("split cooling down: " + host);
        return proxy();
    }

    public static boolean learn(String host, Throwable e) {
        if (host == null || failed(host) || !com.mancat.engine.net.Http.blocked(e)) return false;
        loadLearned();
        if (!LEARNED.add(key(host))) return false;
        saveLearned();
        AppLog.add("split: direct connection reset, routing through split: " + host);
        return true;
    }

    private static boolean learned(String host) {
        loadLearned();
        return LEARNED.contains(key(host));
    }

    private static boolean allowed(String host) {
        return Finder.barredHost(host) || learned(host);
    }

    private static volatile boolean loaded;

    private static android.content.SharedPreferences store() {
        return App.get().getSharedPreferences("split", android.content.Context.MODE_PRIVATE);
    }

    private static void loadLearned() {
        if (loaded) return;
        synchronized (LEARNED) {
            if (loaded) return;
            try {
                LEARNED.addAll(store().getStringSet("learned", java.util.Collections.emptySet()));
            } catch (RuntimeException ignored) {
            }
            loaded = true;
        }
    }

    private static void saveLearned() {
        try {
            store().edit().putStringSet("learned", new java.util.HashSet<>(LEARNED)).apply();
        } catch (RuntimeException ignored) {
        }
    }

    public static boolean failed(String host) {
        Long t = FAILED.get(key(host));
        return t != null && t > System.currentTimeMillis();
    }

    private static String key(String host) {
        String h = host == null ? "" : host.toLowerCase(Locale.ROOT);
        if (h.startsWith("www.")) h = h.substring(4);
        return Finder.network() + ":" + h;
    }

    private static void fail(String host, String why) {
        if (failed(host)) return;
        int n = STRIKES.merge(key(host), 1, Integer::sum);
        if (n < STYLES) {
            int next = (STYLE.getOrDefault(key(host), 0) + 1) % STYLES;
            STYLE.put(key(host), next);
            Finder.note("split failed (" + host + ", " + why + "), " + (next + 1) + ". method next");
            return;
        }
        STRIKES.remove(key(host));
        FAILED.put(key(host), System.currentTimeMillis() + FAIL_MS);
        Finder.note("split did not help (" + host + ", " + why + ")");
    }

    private static Proxy proxy() throws IOException {
        int p = port;
        if (p == 0) {
            synchronized (LOCK) {
                if (port == 0) {
                    ServerSocket ss = new ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"));
                    port = ss.getLocalPort();
                    Thread t = new Thread(() -> accept(ss), "split-accept");
                    t.setDaemon(true);
                    t.start();
                }
                p = port;
            }
        }
        return new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", p));
    }

    private static void accept(ServerSocket ss) {
        while (true) {
            try {
                Socket c = ss.accept();
                POOL.execute(() -> serve(c));
            } catch (IOException e) {
                port = 0;
                try {
                    ss.close();
                } catch (IOException ignored) {
                }
                return;
            }
        }
    }

    private static void serve(Socket c) {
        try (Socket client = c) {
            client.setSoTimeout(30000);
            InputStream in = client.getInputStream();
            OutputStream out = client.getOutputStream();
            String head = readHead(in);
            if (head == null) return;
            int eol = head.indexOf("\r\n");
            String[] first = head.substring(0, eol).split(" ");
            if (first.length < 3) return;
            boolean tunnel = "CONNECT".equalsIgnoreCase(first[0]);
            String host;
            int port;
            byte[] plain = null;
            if (tunnel) {
                int colon = first[1].lastIndexOf(':');
                host = colon < 0 ? first[1] : first[1].substring(0, colon);
                port = colon < 0 ? 443 : Integer.parseInt(first[1].substring(colon + 1));
            } else {
                java.net.URL u = new java.net.URL(first[1]);
                host = u.getHost();
                port = u.getPort() < 0 ? 80 : u.getPort();
                String path = u.getFile().isEmpty() ? "/" : u.getFile();
                StringBuilder b = new StringBuilder(first[0]).append(' ').append(path).append(' ').append(first[2]).append("\r\n");
                for (String line : head.substring(eol + 2).split("\r\n")) {
                    if (line.isEmpty() || line.toLowerCase(Locale.ROOT).startsWith("proxy-")) continue;
                    b.append(line).append("\r\n");
                }
                plain = b.append("\r\n").toString().getBytes(StandardCharsets.ISO_8859_1);
            }
            host = host.toLowerCase(Locale.ROOT);
            if (!allowed(host)) {
                out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                return;
            }
            InetAddress addr = open(host);
            if (addr == null) {
                fail(host, "DNS");
                out.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                return;
            }
            try (Socket server = new Socket()) {
                server.setTcpNoDelay(true);
                server.connect(new InetSocketAddress(addr, port), 15000);
                server.setSoTimeout(30000);
                OutputStream so = server.getOutputStream();
                if (tunnel) {
                    out.write("HTTP/1.1 200 Connection established\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                    byte[] hello = readRecord(in);
                    if (hello == null) return;
                    try {
                        send(so, hello, host, STYLE.getOrDefault(key(host), 0));
                    } catch (IOException e) {
                        fail(host, "while sending " + e.getClass().getSimpleName());
                        return;
                    }
                } else {
                    send(so, plain, host, 0);
                }
                java.util.concurrent.atomic.AtomicBoolean gone = new java.util.concurrent.atomic.AtomicBoolean();
                java.util.concurrent.atomic.AtomicLong sent = new java.util.concurrent.atomic.AtomicLong();
                POOL.execute(() -> {
                    byte[] buf = new byte[16384];
                    try {
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            so.write(buf, 0, n);
                            sent.addAndGet(n);
                        }
                        gone.set(true);
                        server.shutdownOutput();
                    } catch (IOException e) {
                        gone.set(true);
                        try {
                            server.close();
                        } catch (IOException ignored) {
                        }
                    }
                });
                InputStream si = server.getInputStream();
                byte[] buf = new byte[16384];
                long got = 0;
                boolean ok = false;
                String why = "connection closed";
                try {
                    int n;
                    while ((n = si.read(buf)) > 0) {
                        got += n;
                        out.write(buf, 0, n);
                        out.flush();
                        if (!ok && tunnel && sent.get() > 0) {
                            ok = true;
                            STRIKES.remove(key(host));
                        }
                    }
                } catch (IOException e) {
                    why = e.getClass().getSimpleName();
                }
                if (tunnel && !ok && !gone.get() && sent.get() == 0) fail(host, why + ", " + got + " bayt");
            }
        } catch (Exception ignored) {
        }
    }

    private static final Map<String, Object[]> RESOLVED = new ConcurrentHashMap<>();
    private static final java.util.regex.Pattern IPV4 = java.util.regex.Pattern.compile("\"data\"\\s*:\\s*\"(\\d{1,3}(?:\\.\\d{1,3}){3})\"");

    private static boolean usable(InetAddress a) {
        return !(a.isLoopbackAddress() || a.isAnyLocalAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress()
                || com.mancat.engine.net.Http.blockPage(a));
    }

    private static InetAddress system(String host) {
        try {
            for (InetAddress a : InetAddress.getAllByName(host)) if (usable(a)) return a;
        } catch (IOException ignored) {
        }
        return null;
    }

    private static InetAddress within(java.util.concurrent.Future<InetAddress> f, long ms) {
        try {
            return f.get(ms, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            return null;
        }
    }

    private static InetAddress open(String host) {
        Object[] hit = RESOLVED.get(host);
        if (hit != null && System.currentTimeMillis() - (Long) hit[0] < 600000) return (InetAddress) hit[1];
        java.util.concurrent.Future<InetAddress> doh = POOL.submit(() -> doh("https://8.8.8.8/resolve?type=A&name=", host));
        InetAddress got = null;
        if (!DNS_BLOCKED.contains(host)) {
            java.util.concurrent.Future<InetAddress> sys = POOL.submit(() -> system(host));
            got = within(sys, 1500);
        }
        if (got == null) {
            got = within(doh, 4000);
            if (got == null) got = doh("https://1.1.1.1/dns-query?type=A&name=", host);
            if (got != null && DNS_BLOCKED.add(host)) Finder.note("DNS blocked, resolved over encrypted DNS: " + host);
        } else {
            doh.cancel(true);
        }
        if (got != null) RESOLVED.put(host, new Object[]{System.currentTimeMillis(), got});
        return got;
    }

    private static InetAddress doh(String base, String host) {
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(base + java.net.URLEncoder.encode(host, "UTF-8")).openConnection(Proxy.NO_PROXY);
            c.setConnectTimeout(3000);
            c.setReadTimeout(3000);
            c.setRequestProperty("Accept", "application/dns-json");
            String body;
            try (InputStream in = c.getInputStream()) {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] b = new byte[4096];
                int n;
                while ((n = in.read(b)) > 0 && bo.size() < 65536) bo.write(b, 0, n);
                body = bo.toString("UTF-8");
            } finally {
                c.disconnect();
            }
            java.util.regex.Matcher m = IPV4.matcher(body);
            while (m.find()) {
                InetAddress a = InetAddress.getByName(m.group(1));
                if (usable(a)) return a;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String readHead(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0) {
            b.append((char) c);
            int n = b.length();
            if (n >= 4 && b.charAt(n - 4) == '\r' && b.charAt(n - 3) == '\n' && b.charAt(n - 2) == '\r' && b.charAt(n - 1) == '\n') return b.toString();
            if (n > 16384) return null;
        }
        return null;
    }

    private static byte[] readRecord(InputStream in) throws IOException {
        byte[] h = new byte[5];
        if (!fill(in, h, 0, 5)) return null;
        int len = (h[3] & 0xff) << 8 | (h[4] & 0xff);
        if (h[0] != 0x16 || len > 18432) return h;
        byte[] r = new byte[5 + len];
        System.arraycopy(h, 0, r, 0, 5);
        return fill(in, r, 5, len) ? r : null;
    }

    private static boolean fill(InputStream in, byte[] b, int off, int len) throws IOException {
        while (len > 0) {
            int n = in.read(b, off, len);
            if (n < 0) return false;
            off += n;
            len -= n;
        }
        return true;
    }

    private static void send(OutputStream so, byte[] data, String host, int style) throws IOException {
        byte[] name = host.getBytes(StandardCharsets.US_ASCII);
        int at = indexOf(data, name);
        long pause = style == 1 ? 60 : style == 2 ? 20 : 3;
        if (data.length > 6 && data[0] == 0x16) {
            int len = data.length - 5;
            int inside = style == 2 ? 1 : Math.max(1, name.length / 2);
            int cut = at > 5 ? at - 5 + inside : len / 2;
            cut = Math.max(1, Math.min(len - 1, cut));
            byte[] a = record(data, 5, cut);
            byte[] b = record(data, 5 + cut, len - cut);
            if (style == 2) {
                piece(so, a, 0, a.length, pause);
                int half = Math.max(1, Math.min(b.length - 1, 5 + name.length / 2));
                piece(so, b, 0, half, pause);
                piece(so, b, half, b.length - half, pause);
                return;
            }
            piece(so, a, 0, 1, pause);
            piece(so, a, 1, a.length - 1, pause);
            piece(so, b, 0, b.length, pause);
            return;
        }
        int cut = at > 0 ? at + Math.max(1, name.length / 2) : Math.min(data.length, 2);
        piece(so, data, 0, cut, pause);
        piece(so, data, cut, data.length - cut, pause);
    }

    private static void piece(OutputStream so, byte[] b, int off, int len, long pause) throws IOException {
        if (len <= 0) return;
        so.write(b, off, len);
        so.flush();
        try {
            Thread.sleep(pause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static byte[] record(byte[] src, int off, int len) {
        byte[] r = new byte[5 + len];
        r[0] = 0x16;
        r[1] = src[1];
        r[2] = src[2];
        r[3] = (byte) (len >> 8);
        r[4] = (byte) len;
        System.arraycopy(src, off, r, 5, len);
        return r;
    }

    private static int indexOf(byte[] data, byte[] name) {
        if (name.length == 0) return -1;
        outer:
        for (int i = 0; i + name.length <= data.length; i++) {
            for (int k = 0; k < name.length; k++) if (data[i + k] != name[k]) continue outer;
            return i;
        }
        return -1;
    }
}
