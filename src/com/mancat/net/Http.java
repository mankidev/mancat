package com.mancat.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class Http {

    public static final String UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36";

    private Http() {
    }

    public static byte[] get(String url) throws IOException {
        if (url.startsWith("file:")) return java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(url.substring(5)));
        String now = com.mancat.engine.net.Http.moved(url);
        try {
            return send(now, null, null, siteHeaders(now));
        } catch (java.net.UnknownHostException e) {
            String next = com.mancat.engine.net.Http.relocate(now);
            if (next == null) throw e;
            return send(next, null, null, siteHeaders(next));
        }
    }

    private static java.util.Map<String, String> siteHeaders(String url) {
        try {
            String h = new URL(url).getHost().toLowerCase(java.util.Locale.ROOT);
            for (com.mancat.engine.source.SourceInfo s : com.mancat.app.Sources.all()) {
                String own = s.host();
                if (own == null || own.isEmpty()) continue;
                own = own.toLowerCase(java.util.Locale.ROOT);
                if (own.startsWith("www.")) own = own.substring(4);
                if (!h.equals(own) && !h.endsWith("." + own) && !h.equals(cdnHost(s))) continue;
                com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(s.id);
                return src == null ? null : src.imageHeaders(url);
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String cdnHost(com.mancat.engine.source.SourceInfo s) {
        String c = s.cfg("cdnUrl", "");
        if (c.isEmpty()) return "";
        try {
            return new URL(com.mancat.engine.net.Http.moved(c)).getHost().toLowerCase(java.util.Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    public static String getText(String url) throws IOException {
        return new String(get(url), StandardCharsets.UTF_8);
    }

    public static String getText(String url, java.util.Map<String, String> headers) throws IOException {
        return new String(send(url, null, null, headers), StandardCharsets.UTF_8);
    }

    public static String post(String url, String json) throws IOException {
        return new String(send(url, json.getBytes(StandardCharsets.UTF_8), "application/json", null), StandardCharsets.UTF_8);
    }

    private static byte[] send(String url, byte[] body, String type, java.util.Map<String, String> headers) throws IOException {
        long started = android.os.SystemClock.uptimeMillis();
        URL target = new URL(url);
        if (com.mancat.app.Sources.lewdHost(target.getHost())) throw new IOException("blocked in region");
        long waited = android.os.SystemClock.uptimeMillis() - started;
        HttpURLConnection c = (HttpURLConnection) target.openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(body == null ? 30000 : 300000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", url.contains("mangadex.org") ? "Mancat/1.0" : UA);
        if (headers != null) for (java.util.Map.Entry<String, String> h : headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
        try {
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", type);
                c.setFixedLengthStreamingMode(body.length);
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body);
                }
            }
            int code;
            try {
                code = c.getResponseCode();
            } catch (IOException e) {
                com.mancat.app.AppLog.netFail(body == null ? "GET" : "POST", url, android.os.SystemClock.uptimeMillis() - started, null, waited, e);
                throw e;
            }
            com.mancat.app.AppLog.net(c.getRequestMethod(), url, code, android.os.SystemClock.uptimeMillis() - started, null, waited);
            if (code >= 400) throw new IOException("HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] chunk = new byte[16384];
                int n;
                while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
                return buf.toByteArray();
            }
        } finally {
            c.disconnect();
        }
    }
}
