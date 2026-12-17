package com.mancat.engine.theme;

import com.mancat.engine.net.Http;
import com.mancat.engine.net.Json;
import com.mancat.engine.source.Chapter;
import com.mancat.engine.source.Manga;
import com.mancat.engine.source.SourceInfo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class GalleryApiSource extends BaseSource {

    private static final Pattern GALLERY = Pattern.compile("/g/(\\d+)/([0-9a-f]{10})/");
    private static final Pattern NEXT = Pattern.compile("[?&](?:amp;)?next=(\\d+)");
    private static final Pattern VIEW = Pattern.compile("href=\"(https?://[^\"]+/s/[0-9a-f]+/(\\d+)-(\\d+))\"");
    private static final Pattern IMG = Pattern.compile("<img id=\"img\" src=\"([^\"]+)\"");
    private static final Pattern NL = Pattern.compile("nl\\('([^']+)'\\)");
    private static final Map<String, String> ALT = new java.util.concurrent.ConcurrentHashMap<String, String>();
    private static final Pattern TOTAL = Pattern.compile("of ([\\d,]+) images");
    private final Map<String, String> cursors = new ConcurrentHashMap<String, String>();
    private final Map<String, Manga> meta = new ConcurrentHashMap<String, Manga>();

    public GalleryApiSource(SourceInfo info) {
        super(info);
    }

    private String api() {
        return info.cfg("api", "https://api." + info.host() + "/api.php");
    }

    @Override
    public MangaPage popular(int page) throws IOException {
        if (page > 1) return new MangaPage(new ArrayList<Manga>(), false);
        return listing(info.baseUrl + "/popular", "\u0000popular", page);
    }

    @Override
    public MangaPage search(String query, int page) throws IOException {
        String q = query == null ? "" : query.trim();
        StringBuilder url = new StringBuilder(searchUrl(q));
        if (page > 1) {
            String c = page <= 20 ? cursor(q, page) : cursors.get(q + "|" + page);
            if (c == null) return new MangaPage(new ArrayList<Manga>(), false);
            url.append("&next=").append(c);
        }
        return listing(url.toString(), q, page);
    }

    private String searchUrl(String q) {
        return info.baseUrl + "/?f_cats=" + info.cfg("cats", "1017") + (q.isEmpty() ? "" : "&f_search=" + Http.urlEncode(q));
    }

    private String cursor(String q, int page) throws IOException {
        String c = cursors.get(q + "|" + page);
        if (c != null || page <= 1) return c;
        String url = searchUrl(q);
        if (page > 2) {
            String before = cursor(q, page - 1);
            if (before == null) return null;
            url += "&next=" + before;
        }
        Matcher n = NEXT.matcher(fetchString(url));
        if (!n.find()) return null;
        cursors.put(q + "|" + page, n.group(1));
        return n.group(1);
    }

    @Override
    public boolean supportsTags() {
        return true;
    }

    @Override
    public MangaPage tagged(String kind, String value, int page) throws IOException {
        String v = value == null ? "" : value.trim().replace("\"", "");
        if (v.isEmpty()) return new MangaPage(new ArrayList<Manga>(), false);
        String lang = " language:\"" + info.cfg("tagLanguage", "english") + "$\"";
        if (kind.equals("creator")) return search("~artist:\"" + v + "$\" ~group:\"" + v + "$\"" + lang, page);
        String ns = kind.equals("artist") || kind.equals("group") || kind.equals("parody") ? kind + ":" : "";
        return search(ns + "\"" + v + "$\"" + lang, page);
    }

    private MangaPage listing(String url, String key, int page) throws IOException {
        String html = fetchString(url);
        Map<String, String[]> ids = new LinkedHashMap<String, String[]>();
        Matcher g = GALLERY.matcher(html);
        while (g.find()) if (!ids.containsKey(g.group(1))) ids.put(g.group(1), new String[]{g.group(1), g.group(2)});
        Matcher n = NEXT.matcher(html);
        boolean next = n.find();
        if (next) cursors.put(key + "|" + (page + 1), n.group(1));
        List<Manga> out = gdata(new ArrayList<String[]>(ids.values()));
        return new MangaPage(out, next && !out.isEmpty());
    }

    private List<Manga> gdata(List<String[]> ids) throws IOException {
        List<Manga> out = new ArrayList<Manga>();
        for (int from = 0; from < ids.size(); from += 25) {
            StringBuilder b = new StringBuilder("{\"method\":\"gdata\",\"namespace\":1,\"gidlist\":[");
            List<String[]> part = ids.subList(from, Math.min(ids.size(), from + 25));
            for (int i = 0; i < part.size(); i++) {
                if (i > 0) b.append(',');
                b.append('[').append(part.get(i)[0]).append(",\"").append(part.get(i)[1]).append("\"]");
            }
            b.append("]}");
            Http.Request req = new Http.Request(api()).referer(info.baseUrl + "/")
                .body(b.toString().getBytes(StandardCharsets.UTF_8), "application/json");
            Http.Response r = http.execute(req);
            checkResponse(r, api());
            for (Json x : Json.parse(r.string()).get("gmetadata").array()) {
                if (x.get("error").exists()) continue;
                Manga m = newManga();
                m.url = info.baseUrl + "/g/" + x.get("gid").num(0) + "/" + x.get("token").str("") + "/";
                fill(m, x);
                meta.put(m.url, m);
                out.add(m);
            }
        }
        return out;
    }

    private static void fill(Manga m, Json x) {
        m.title = unescape(x.get("title").str(""));
        m.altTitle = unescape(x.get("title_jpn").str(""));
        if (m.title.isEmpty()) m.title = m.altTitle;
        m.thumbnailUrl = x.get("thumb").str("");
        m.genres.clear();
        m.artists.clear();
        m.groups.clear();
        m.parodies.clear();
        List<String> artists = new ArrayList<String>();
        for (Json t : x.get("tags").array()) {
            String tag = t.str("");
            int c = tag.indexOf(':');
            String ns = c > 0 ? tag.substring(0, c) : "";
            String name = c > 0 ? tag.substring(c + 1) : tag;
            if (ns.equals("artist") || ns.equals("group")) {
                artists.add(name);
                (ns.equals("artist") ? m.artists : m.groups).add(name);
            } else if (ns.equals("parody")) m.parodies.add(name);
            else if (!ns.equals("language") && !ns.equals("reclass")) m.genres.add(name);
        }
        m.author = String.join(", ", artists);
        m.artist = m.author;
        m.description = x.get("category").str("") + " · " + x.get("filecount").str("") + " pages";
        m.status = Manga.Status.COMPLETED;
        try {
            m.updatedAt = Long.parseLong(x.get("posted").str("0")) * 1000L;
        } catch (NumberFormatException ignored) {
        }
        m.detailsLoaded = true;
    }

    @Override
    public Manga details(Manga manga) throws IOException {
        Manga known = meta.get(manga.url);
        if (known == null) {
            Matcher g = GALLERY.matcher(manga.url);
            if (!g.find()) return manga;
            List<Manga> got = gdata(Collections.singletonList(new String[]{g.group(1), g.group(2)}));
            if (got.isEmpty()) return manga;
            known = got.get(0);
        }
        if (known == manga) return manga;
        manga.copyDetailsFrom(known);
        manga.title = known.title;
        manga.altTitle = known.altTitle;
        manga.thumbnailUrl = known.thumbnailUrl;
        manga.updatedAt = known.updatedAt;
        manga.detailsLoaded = true;
        return manga;
    }

    @Override
    public List<Chapter> chapters(Manga manga) throws IOException {
        Chapter c = new Chapter();
        c.url = manga.url;
        c.name = "Oneshot";
        c.number = 1f;
        Manga known = meta.get(manga.url);
        if (known != null) c.dateUploaded = known.updatedAt;
        return Collections.singletonList(c);
    }

    @Override
    public List<String> pages(Manga manga, Chapter chapter) throws IOException {
        String base = chapter.url;
        String first = fetchString(base + "?nw=always");
        TreeMap<Integer, String> views = new TreeMap<Integer, String>();
        collect(first, views);
        int perPage = Math.max(1, views.size());
        Matcher t = TOTAL.matcher(first);
        int total = t.find() ? Integer.parseInt(t.group(1).replace(",", "")) : views.size();
        if (views.isEmpty()) throw new IOException("no pages");
        total = Math.min(total, perPage * 100);
        List<String> out = new ArrayList<String>();
        if (total <= views.size() || views.firstKey() != 1 || views.lastKey() != perPage) out.addAll(views.values());
        else for (int n = 1; n <= total; n++) {
            String v = views.get(n);
            out.add(v != null ? v : base + "?p=" + ((n - 1) / perPage) + "&mancat=" + n);
        }
        for (String v : out) com.mancat.engine.source.Pages.lazy(host(v), this);
        return out;
    }

    private static final Map<String, String> RESOLVED = new java.util.concurrent.ConcurrentHashMap<String, String>();

    private static final Pattern SLOT = Pattern.compile("\\?p=(\\d+)&mancat=(\\d+)$");
    private static final Map<String, java.util.concurrent.CompletableFuture<Map<Integer, String>>> LISTINGS = new ConcurrentHashMap<String, java.util.concurrent.CompletableFuture<Map<Integer, String>>>();

    private Map<Integer, String> listing(String url) throws IOException {
        java.util.concurrent.CompletableFuture<Map<Integer, String>> mine = new java.util.concurrent.CompletableFuture<Map<Integer, String>>();
        java.util.concurrent.CompletableFuture<Map<Integer, String>> f = LISTINGS.putIfAbsent(url, mine);
        if (f == null) {
            if (LISTINGS.size() > 300) LISTINGS.clear();
            try {
                TreeMap<Integer, String> got = new TreeMap<Integer, String>();
                collect(fetchString(url), got);
                if (got.isEmpty()) throw new IOException("no pages");
                mine.complete(got);
                return got;
            } catch (IOException e) {
                LISTINGS.remove(url, mine);
                mine.completeExceptionally(e);
                throw e;
            }
        }
        try {
            return f.get(90, java.util.concurrent.TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            throw e.getCause() instanceof IOException ? (IOException) e.getCause() : new IOException(e.getCause());
        } catch (Exception e) {
            throw new IOException(e);
        }
    }

    @Override
    public String alternate(String page) throws IOException {
        String other = page == null ? null : ALT.remove(page);
        if (other == null) return null;
        Matcher m = IMG.matcher(fetchString(other));
        if (!m.find()) return null;
        String img = unescape(m.group(1));
        RESOLVED.put(page, img);
        return img;
    }

    @Override
    public String image(String page) throws IOException {
        if (page == null) return null;
        Matcher slot = SLOT.matcher(page);
        if (slot.find()) {
            String hit = RESOLVED.get(page);
            if (hit != null) return hit;
            String view = listing(page.substring(0, slot.start()) + "?p=" + slot.group(1)).get(Integer.parseInt(slot.group(2)));
            if (view == null) throw new IOException("no page");
            String img = image(view);
            RESOLVED.put(page, img);
            String other = ALT.get(view);
            if (other != null) ALT.put(page, other);
            return img;
        }
        if (!page.contains("/s/")) return page;
        String hit = RESOLVED.get(page);
        if (hit != null) return hit;
        String html = fetchString(page);
        Matcher m = IMG.matcher(html);
        if (!m.find()) throw new IOException("no image");
        String img = unescape(m.group(1));
        Matcher nl = NL.matcher(html);
        if (ALT.size() > 3000) ALT.clear();
        if (nl.find()) ALT.put(page, page + (page.contains("?") ? "&" : "?") + "nl=" + nl.group(1));
        if (RESOLVED.size() > 3000) RESOLVED.clear();
        RESOLVED.put(page, img);
        return img;
    }

    private static String host(String url) {
        try {
            return new java.net.URL(url).getHost();
        } catch (java.net.MalformedURLException e) {
            return null;
        }
    }

    private static void collect(String html, Map<Integer, String> into) {
        Matcher m = VIEW.matcher(html);
        while (m.find()) into.put(Integer.parseInt(m.group(3)), unescape(m.group(1)));
    }

    @Override
    public Map<String, String> imageHeaders(String imageUrl) {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("Referer", info.baseUrl + "/");
        return h;
    }

    private static String unescape(String s) {
        return s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#039;", "'").replace("&#39;", "'")
            .replace("&lt;", "<").replace("&gt;", ">");
    }
}
