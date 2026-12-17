package com.mancat.engine.source;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class Pages {
    private static final Map<String, MangaSource> LAZY = new ConcurrentHashMap<>();

    private Pages() {
    }

    public static void lazy(String host, MangaSource source) {
        if (host != null && source != null) LAZY.put(host.toLowerCase(Locale.ROOT), source);
    }

    public static String resolve(String url) throws IOException {
        if (url == null || LAZY.isEmpty()) return url;
        String host;
        try {
            host = new java.net.URL(url).getHost().toLowerCase(Locale.ROOT);
        } catch (java.net.MalformedURLException e) {
            return url;
        }
        MangaSource s = LAZY.get(host);
        if (s == null) return url;
        java.util.concurrent.CompletableFuture<String> mine = new java.util.concurrent.CompletableFuture<>();
        java.util.concurrent.CompletableFuture<String> other = FLIGHT.putIfAbsent(url, mine);
        if (other != null) {
            try {
                return other.get(30, java.util.concurrent.TimeUnit.SECONDS);
            } catch (java.util.concurrent.ExecutionException e) {
                if (e.getCause() instanceof IOException) throw (IOException) e.getCause();
                throw new IOException(e.getCause());
            } catch (Exception e) {
                throw new IOException(e);
            }
        }
        try {
            String got = s.image(url);
            mine.complete(got);
            return got;
        } catch (IOException | RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            FLIGHT.remove(url, mine);
        }
    }

    public static String alternate(String url) {
        if (url == null || LAZY.isEmpty()) return null;
        try {
            MangaSource s = LAZY.get(new java.net.URL(url).getHost().toLowerCase(Locale.ROOT));
            return s == null ? null : s.alternate(url);
        } catch (Exception e) {
            return null;
        }
    }

    private static final Map<String, java.util.concurrent.CompletableFuture<String>> FLIGHT = new ConcurrentHashMap<>();
}
