package com.mancat.engine.theme;

import com.mancat.engine.net.Http;
import com.mancat.engine.net.Json;
import com.mancat.engine.source.Chapter;
import com.mancat.engine.source.Manga;
import com.mancat.engine.source.SourceInfo;

import java.io.IOException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

public class FeedApiSource extends BaseSource {

    private static final int FEED = 500;

    public FeedApiSource(SourceInfo info) {
        super(info);
    }

    private String api() {
        return info.cfg("api", info.baseUrl);
    }

    private String ratings() {
        StringBuilder b = new StringBuilder();
        for (String r : info.cfg("ratings", "safe,suggestive,erotica").split(",")) {
            if (!r.trim().isEmpty()) b.append("&contentRating[]=").append(r.trim());
        }
        return b.toString();
    }

    private String excluded() {
        StringBuilder b = new StringBuilder();
        for (String t : info.cfg("excludedTags", "").split(",")) {
            if (!t.trim().isEmpty()) b.append("&excludedTags[]=").append(t.trim());
        }
        return b.toString();
    }

    private Map<String, String> agent() {
        Map<String, String> h = new java.util.HashMap<String, String>();
        h.put("User-Agent", info.cfg("agent", "Mancat/1.0"));
        h.put("Accept", "application/json");
        return h;
    }

    private Json json(String url) throws IOException {
        return Json.parse(fetchString(url, agent()));
    }

    @Override
    public MangaPage popular(int page) throws IOException {
        return list("order[followedCount]=desc", page);
    }

    @Override
    public MangaPage search(String query, int page) throws IOException {
        return list("title=" + Http.urlEncode(query) + "&order[relevance]=desc", page);
    }

    private MangaPage list(String query, int page) throws IOException {
        int limit = 20;
        String url = api() + "/manga?" + query + "&limit=" + limit + "&offset=" + (page - 1) * limit
                + "&includes[]=cover_art&availableTranslatedLanguage[]=" + info.lang + ratings() + excluded();
        Json root = json(url);
        List<Manga> out = new ArrayList<Manga>();
        for (Json item : root.get("data").array()) {
            Manga m = series(item);
            if (m != null) out.add(m);
        }
        return new MangaPage(out, root.get("offset").num(0) + limit < root.get("total").num(0));
    }

    private Manga series(Json item) {
        String id = item.get("id").str("");
        Json a = item.get("attributes");
        if (id.isEmpty() || !a.exists() || blocked(a)) return null;
        Manga m = newManga();
        m.url = "/manga/" + id;
        m.title = pick(a.get("title"));
        if (m.title.isEmpty()) return null;
        StringBuilder alt = new StringBuilder();
        Set<String> seen = new HashSet<String>();
        for (Json t : a.get("altTitles").array()) {
            for (String k : t.keys()) {
                String v = t.get(k).str("").replace('|', ' ').trim();
                if (v.isEmpty() || !seen.add(v) || seen.size() > 14) continue;
                if (alt.length() > 0) alt.append(" | ");
                alt.append(v);
            }
        }
        m.altTitle = alt.toString();
        m.description = pick(a.get("description"));
        m.status = status(a.get("status").str(""));
        for (Json tag : a.get("tags").array()) {
            String name = pick(tag.path("attributes", "name"));
            if (!name.isEmpty()) m.genres.add(name);
        }
        for (Json rel : item.get("relationships").array()) {
            String type = rel.get("type").str("");
            if (type.equals("cover_art")) {
                String file = rel.path("attributes", "fileName").str("");
                if (!file.isEmpty()) m.thumbnailUrl = info.cfg("covers", "") + id + "/" + file + ".256.jpg";
            }
        }
        return m;
    }

    private boolean blocked(Json a) {
        String ids = info.cfg("excludedTags", "");
        if (ids.isEmpty()) return false;
        for (Json tag : a.get("tags").array()) {
            if (ids.contains(tag.get("id").str("~"))) return true;
        }
        return false;
    }

    private String pick(Json names) {
        if (!names.exists()) return "";
        String en = names.get("en").str("");
        if (!en.isEmpty()) return en;
        for (String k : names.keys()) {
            String v = names.get(k).str("");
            if (!v.isEmpty()) return v;
        }
        return "";
    }

    private static Manga.Status status(String raw) {
        if (raw.equals("ongoing")) return Manga.Status.ONGOING;
        if (raw.equals("completed")) return Manga.Status.COMPLETED;
        if (raw.equals("hiatus")) return Manga.Status.HIATUS;
        if (raw.equals("cancelled")) return Manga.Status.CANCELLED;
        return Manga.Status.UNKNOWN;
    }

    private static String idOf(String url) {
        String s = url.replaceFirst("^https?://[^/]+", "");
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s.substring(s.lastIndexOf('/') + 1);
    }

    @Override
    public Manga details(Manga manga) throws IOException {
        Json d = json(api() + "/manga/" + idOf(manga.url) + "?includes[]=cover_art").get("data");
        Manga m = series(d);
        if (m == null) throw new IOException("series not found: " + manga.url);
        m.detailsLoaded = true;
        return m;
    }

    @Override
    public List<Chapter> chapters(Manga manga) throws IOException {
        String id = idOf(manga.url);
        List<Chapter> out = new ArrayList<Chapter>();
        Set<String> numbers = new HashSet<String>();
        int offset = 0;
        while (true) {
            Json root = json(api() + "/manga/" + id + "/feed?translatedLanguage[]=" + info.lang + "&limit=" + FEED + "&offset=" + offset
                    + "&order[chapter]=desc&order[publishAt]=desc&includeExternalUrl=0&includeFuturePublishAt=0&includeEmptyPages=0" + ratings());
            List<Json> data = root.get("data").array();
            for (Json c : data) {
                Json a = c.get("attributes");
                String cid = c.get("id").str("");
                if (cid.isEmpty() || a.get("pages").num(0) <= 0) continue;
                if (!a.get("externalUrl").str("").isEmpty()) continue;
                String num = a.get("chapter").str("");
                String title = a.get("title").str("");
                if (!num.isEmpty() && !numbers.add(num)) continue;
                Chapter ch = new Chapter();
                ch.url = "/chapter/" + cid;
                if (num.isEmpty()) ch.name = title.isEmpty() ? "Oneshot" : title;
                else ch.name = "Ch. " + num + (title.isEmpty() ? "" : " - " + title);
                ch.dateUploaded = date(a.get("publishAt").str(""));
                ch.number = num.isEmpty() ? 0f : Math.max(0f, Chapter.parseNumber("Ch. " + num, ""));
                out.add(ch);
            }
            offset += data.size();
            if (data.isEmpty() || offset >= root.get("total").num(0) || offset >= 5000) break;
        }
        return out;
    }

    @Override
    public List<String> pages(Manga manga, Chapter chapter) throws IOException {
        Json root = json(api() + "/at-home/server/" + idOf(chapter.url));
        String base = root.get("baseUrl").str("");
        String hash = root.path("chapter", "hash").str("");
        if (base.isEmpty() || hash.isEmpty()) throw new IOException("no pages for " + chapter.url);
        List<String> out = new ArrayList<String>();
        if (com.mancat.app.Data.light()) {
            for (Json f : root.path("chapter", "dataSaver").array()) {
                String file = f.str("");
                if (!file.isEmpty()) out.add(base + "/data-saver/" + hash + "/" + file);
            }
            if (!out.isEmpty()) return out;
        }
        List<Json> small = root.path("chapter", "dataSaver").array();
        List<Json> full = root.path("chapter", "data").array();
        for (int i = 0; i < full.size(); i++) {
            String file = full.get(i).str("");
            if (file.isEmpty()) continue;
            String url = base + "/data/" + hash + "/" + file;
            out.add(url);
            String lite = i < small.size() ? small.get(i).str("") : "";
            if (!lite.isEmpty()) {
                if (PREVIEW.size() > 2000) PREVIEW.clear();
                PREVIEW.put(url, base + "/data-saver/" + hash + "/" + lite);
            }
        }
        return out;
    }

    private static final Map<String, String> PREVIEW = new java.util.concurrent.ConcurrentHashMap<String, String>();

    @Override
    public String previewUrl(String pageUrl) {
        String s = pageUrl == null ? null : PREVIEW.get(pageUrl);
        return s != null ? s : pageUrl;
    }

    @Override
    public Map<String, String> imageHeaders(String imageUrl) {
        Map<String, String> h = new java.util.HashMap<String, String>();
        h.put("User-Agent", info.cfg("agent", "Mancat/1.0"));
        return h;
    }

    private static long date(String raw) {
        if (raw == null || raw.length() < 19) return 0;
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        try {
            return f.parse(raw.substring(0, 19)).getTime();
        } catch (ParseException e) {
            return 0;
        }
    }
}
