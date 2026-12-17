package com.mancat.local;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class Trace {

    public static final class Entry {
        public final String area;
        public final String source;
        public final String text;
        public final long ms;
        public final long at;
        public String cover;
        public String title;
        public List<String[]> reasons;
        public int show;
        public double score;
        public boolean picked;
        public boolean mature;

        public Entry(String area, String source, String text, long ms) {
            this.area = area;
            this.source = source;
            this.text = text;
            this.ms = ms;
            this.at = System.currentTimeMillis();
        }
    }

    private static final Map<Integer, List<Entry>> LOG = new ConcurrentHashMap<>();
    private static final ThreadLocal<Object[]> SCOPE = new ThreadLocal<>();
    private static volatile boolean on;

    private Trace() {
    }

    public static void enable(boolean value) {
        on = value;
    }

    static boolean on() {
        return on;
    }

    public static void add(int id, String area, String source, String text) {
        add(id, area, source, text, -1);
    }

    static void add(int id, String area, String source, String text, long ms) {
        put(id, new Entry(area, source, text, ms));
    }

    static void card(int id, String source, String text, int show, String title, String cover, List<String[]> reasons) {
        Entry e = new Entry("Similar series", source, text, -1);
        e.show = show;
        e.title = title;
        e.cover = cover;
        e.reasons = reasons;
        put(id, e);
    }

    private static void put(int id, Entry e) {
        if (!on || id == 0) return;
        List<Entry> l = LOG.computeIfAbsent(id, k -> new ArrayList<>());
        synchronized (l) {
            if (!"Requests".equals(e.area)) for (int i = l.size() - 1; i >= 0; i--) {
                Entry o = l.get(i);
                if (o.area.equals(e.area) && o.source.equals(e.source) && o.text.equals(e.text)) {
                    l.remove(i);
                    break;
                }
            }
            if (l.size() > 400) l.remove(0);
            l.add(e);
        }
    }

    public static List<Entry> of(int id) {
        List<Entry> l = LOG.get(id);
        if (l == null) return new ArrayList<>();
        synchronized (l) {
            return new ArrayList<>(l);
        }
    }

    static void forget(int id, String area, String text) {
        forget(id, area, null, text);
    }

    static void forget(int id, String area, String source, String text) {
        List<Entry> l = LOG.get(id);
        if (l == null) return;
        synchronized (l) {
            l.removeIf(e -> e.area.equals(area) && (source == null || e.source.equals(source)) && e.text.equals(text));
        }
    }

    static void drop(int id, String area) {
        List<Entry> l = LOG.get(id);
        if (l == null) return;
        String asked = area + ":";
        synchronized (l) {
            l.removeIf(e -> e.area.equals(area) || "Requests".equals(e.area) && e.text.startsWith(asked));
        }
    }

    static Object[] scope(int id, String area) {
        Object[] was = SCOPE.get();
        if (on) SCOPE.set(new Object[]{id, area});
        return was;
    }

    static void end(Object[] was) {
        if (was == null) SCOPE.remove();
        else SCOPE.set(was);
    }

    static void request(String host, String path, int code, long ms) {
        Object[] s = SCOPE.get();
        if (s == null || !on) return;
        add((Integer) s[0], "Requests", source(host), s[1] + ": " + (code > 0 ? code + " " : "failed ") + host + shorten(path), ms);
    }

    private static String shorten(String path) {
        if (path == null) return "";
        int q = path.indexOf('?');
        String p = q >= 0 ? path.substring(0, q) : path;
        return p.length() > 60 ? p.substring(0, 60) + "..." : p;
    }

    public static String source(String host) {
        if (host == null) return "?";
        String h = host.toLowerCase(java.util.Locale.ROOT);
        if (h.contains("anilist")) return "AniList";
        if (h.contains("mangadex")) return "MangaDex";
        if (h.contains("mangaupdates")) return "MangaUpdates";
        if (h.contains("jikan")) return "Jikan";
        if (h.contains("myanimelist")) return "MyAnimeList";
        if (h.contains("themoviedb") || h.contains("tmdb")) return "TMDB";
        if (h.contains("translate.google") || h.contains("googleapis")) return "Google Translate";
        if (h.contains("wikipedia") || h.contains("wikidata")) return "Wikipedia";
        if (h.contains("shikimori")) return "Shikimori";
        if (h.contains("goodreads")) return "Goodreads";
        if (h.contains("bgm.tv") || h.contains("bangumi")) return "Bangumi";
        if (h.contains("kitsu")) return "Kitsu";
        return host;
    }

    public static String domain(String source) {
        switch (source) {
            case "AniList":
                return "anilist.co";
            case "MangaDex":
                return "mangadex.org";
            case "MangaUpdates":
                return "mangaupdates.com";
            case "Jikan":
                return "jikan.moe";
            case "MyAnimeList":
                return "myanimelist.net";
            case "TMDB":
                return "themoviedb.org";
            case "Google Translate":
                return "translate.google.com";
            case "Wikipedia":
                return "wikipedia.org";
            case "Shikimori":
                return "shikimori.one";
            case "Goodreads":
                return "goodreads.com";
            case "Bangumi":
                return "bgm.tv";
            case "Kitsu":
                return "kitsu.io";
            default:
                return source.contains(".") ? source : null;
        }
    }

    static <T> java.util.concurrent.Callable<T> carry(java.util.concurrent.Callable<T> job) {
        Object[] s = SCOPE.get();
        if (s == null) return job;
        return () -> {
            Object[] was = SCOPE.get();
            SCOPE.set(s);
            try {
                return job.call();
            } finally {
                if (was == null) SCOPE.remove();
                else SCOPE.set(was);
            }
        };
    }
}
