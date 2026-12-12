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
        return s == null ? url : s.image(url);
    }
}
