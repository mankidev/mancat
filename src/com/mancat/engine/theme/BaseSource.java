package com.mancat.engine.theme;

import com.mancat.engine.html.Element;
import com.mancat.engine.html.HtmlParser;
import com.mancat.engine.net.Http;
import com.mancat.engine.source.Manga;
import com.mancat.engine.source.MangaSource;
import com.mancat.engine.source.SourceException;
import com.mancat.engine.source.SourceInfo;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

public abstract class BaseSource implements MangaSource {
    private static final long CACHE_TTL_MS = 5 * 60 * 1000L;
    private static final long CACHE_BUDGET_CHARS = 6L * 1024 * 1024;
    private static final int CACHE_MAX_CHARS = 512 * 1024;
    private static final java.util.concurrent.Semaphore PARSE = new java.util.concurrent.Semaphore(3);

    protected final SourceInfo info;
    protected final Http http = new Http();

    private static final LinkedHashMap<String, Cached> cache = new LinkedHashMap<String, Cached>(64, 0.75f, true);
    private static long cachedChars;

    private final java.util.concurrent.ConcurrentHashMap<String, Object> locks =
        new java.util.concurrent.ConcurrentHashMap<String, Object>();

    private static final int RATE_SCALE = Integer.getInteger("mancat.rateScale", 3);

    protected BaseSource(SourceInfo info) {
        this.info = info;
        if (info.rateLimitPermits > 0 && info.rateLimitPeriodMs > 0) {
            Http.setRateLimit(info.host(), info.rateLimitPermits * RATE_SCALE, info.rateLimitPeriodMs);
        }
    }

    @Override
    public SourceInfo info() {
        return info;
    }

    @Override
    public boolean supportsLatest() {
        return true;
    }

    @Override
    public boolean supportsSearch() {
        return true;
    }

    @Override
    public Map<String, String> imageHeaders(String imageUrl) {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("Referer", info.baseUrl + "/");
        h.put("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8");
        return h;
    }

    protected Element fetchDoc(String url) throws IOException {
        return fetchDoc(url, null);
    }

    protected Element fetchDoc(String url, Map<String, String> headers) throws IOException {
        Cached c = fetchCached(url, headers);
        return parse(c.body, c.url);
    }

    protected Element postDoc(String url, Map<String, String> form, Map<String, String> headers) throws IOException {
        String key = url + '\u0000' + form;
        Cached hit = fresh(key);
        if (hit != null) return parse(hit.body, hit.url);

        Object lock = lockFor(key);
        synchronized (lock) {
            try {
                hit = fresh(key);
                if (hit != null) return parse(hit.body, hit.url);

                Http.Request req = new Http.Request(url).referer(info.baseUrl + "/").form(form);
                req.header("X-Requested-With", "XMLHttpRequest");
                if (headers != null) req.headers(headers);
                Http.Response r = http.execute(req);
                checkResponse(r, url);
                hit = store(key, new Cached(r.string(), r.url));
                return parse(hit.body, hit.url);
            } finally {
                locks.remove(key, lock);
            }
        }
    }

    protected String fetchString(String url) throws IOException {
        return fetchCached(url, null).body;
    }

    protected String fetchString(String url, Map<String, String> headers) throws IOException {
        return fetchCached(url, headers).body;
    }

    private Cached fetchCached(String url, Map<String, String> headers) throws IOException {
        Cached hit = fresh(url);
        if (hit != null) return hit;

        Object lock = lockFor(url);
        synchronized (lock) {
            try {
                hit = fresh(url);
                if (hit != null) return hit;

                Http.Request req = new Http.Request(url).referer(info.baseUrl + "/");
                if (headers != null) req.headers(headers);
                Http.Response r = http.execute(req);
                checkResponse(r, url);
                return store(url, new Cached(r.string(), r.url));
            } finally {
                locks.remove(url, lock);
            }
        }
    }

    private Object lockFor(String key) {
        Object made = new Object();
        Object existing = locks.putIfAbsent(key, made);
        return existing != null ? existing : made;
    }

    protected static Element parse(String body, String url) {
        PARSE.acquireUninterruptibly();
        try {
            return HtmlParser.parse(body, url);
        } finally {
            PARSE.release();
        }
    }

    private Cached fresh(String key) {
        synchronized (cache) {
            Cached hit = cache.get(key);
            if (hit == null) return null;
            if (System.currentTimeMillis() - hit.at < CACHE_TTL_MS) return hit;
            cache.remove(key);
            cachedChars -= hit.body.length();
            return null;
        }
    }

    private Cached store(String key, Cached fresh) {
        if (fresh.body.length() > CACHE_MAX_CHARS) return fresh;
        synchronized (cache) {
            Cached old = cache.put(key, fresh);
            if (old != null) cachedChars -= old.body.length();
            cachedChars += fresh.body.length();
            java.util.Iterator<Cached> it = cache.values().iterator();
            while (cachedChars > CACHE_BUDGET_CHARS && it.hasNext()) {
                cachedChars -= it.next().body.length();
                it.remove();
            }
        }
        return fresh;
    }

    private static final class Cached {
        final String body;
        final String url;
        final long at = System.currentTimeMillis();

        Cached(String body, String url) {
            this.body = body;
            this.url = url;
        }
    }

    protected void checkResponse(Http.Response r, String url) throws IOException {
        if (r.isChallenge()) {
            throw SourceException.botProtection(url);
        }
        if (!r.ok()) {
            throw SourceException.httpStatus(r.code, url);
        }
    }

    @Override
    public java.util.List<com.mancat.engine.comments.Comments.Comment> comments(com.mancat.engine.source.Chapter chapter) throws IOException {
        String url = absolute(chapter.url);
        return com.mancat.engine.comments.Comments.fetch(url, imageHeaders(url));
    }

    public static String imageFrom(Element img) {
        if (img == null) return "";
        String[] attrs = {"data-src", "data-lazy-src", "data-cfsrc", "data-manga-src",
            "data-original", "data-original-src"};
        for (String a : attrs) {
            if (img.hasAttr(a) && !img.attr(a).trim().isEmpty()) return img.absUrl(a);
        }
        if (img.hasAttr("srcset")) {
            String best = bestFromSrcSet(img.attr("srcset"), img);
            if (!best.isEmpty()) return best;
        }

        String src = img.attr("src").trim();
        return src.startsWith("data:") ? "" : img.absUrl("src");
    }

    private static String bestFromSrcSet(String srcset, Element context) {
        String bestUrl = "";
        float bestScore = -1f;
        for (String candidate : srcset.split(",")) {
            String c = candidate.trim();
            if (c.isEmpty()) continue;
            String[] parts = c.split("\\s+", 2);
            float score = 0f;
            if (parts.length == 2) {
                String d = parts[1].trim().replaceAll("[^0-9.]", "");
                try {
                    score = Float.parseFloat(d);
                } catch (NumberFormatException e) {
                    score = 0f;
                }
            }
            if (score > bestScore) {
                bestScore = score;
                bestUrl = parts[0];
            }
        }
        if (bestUrl.isEmpty()) return "";
        Element tmp = new Element("a");
        tmp.setBaseUri(context.baseUri());
        tmp.setAttr("href", bestUrl);
        context.appendChild(tmp);
        String abs = tmp.absUrl("href");
        context.childNodes().remove(tmp);
        return abs;
    }

    protected String absolute(String url) {
        if (url == null || url.isEmpty()) return "";
        if (url.startsWith("http")) return url;
        if (url.startsWith("//")) return "https:" + url;
        if (url.startsWith("/")) return info.baseUrl + url;
        return info.baseUrl + "/" + url;
    }

    protected Manga newManga() {
        Manga m = new Manga();
        m.sourceId = info.id;
        return m;
    }

    protected static java.util.List<Manga> excluding(java.util.List<Manga> items, String url,
            int limit) {
        java.util.List<Manga> out = new java.util.ArrayList<Manga>();
        for (Manga m : items) {
            if (m.url.equals(url) || out.size() >= limit) continue;
            out.add(m);
        }
        return out;
    }

    protected static String textOf(Element e) {
        return e == null ? "" : e.text();
    }

    protected static String ownTextOf(Element e) {
        return e == null ? "" : e.ownText();
    }
}
