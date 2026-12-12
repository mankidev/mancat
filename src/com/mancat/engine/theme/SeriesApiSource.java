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
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

public class SeriesApiSource extends BaseSource {

    public SeriesApiSource(SourceInfo info) {
        super(info);
    }

    private String api(String path) {
        return info.baseUrl + "/api/v1/" + path;
    }

    private Json json(String url) throws IOException {
        return Json.parse(fetchString(url));
    }

    @Override
    public MangaPage popular(int page) throws IOException {
        return list("sort=popular&period=all_time", page);
    }

    @Override
    public MangaPage featured() throws IOException {
        return list("sort=popular&period=weekly", 1);
    }

    @Override
    public MangaPage latest(int page) throws IOException {
        return list("sort=updated", page);
    }

    @Override
    public MangaPage search(String query, int page) throws IOException {
        return list("query=" + Http.urlEncode(query), page);
    }

    private MangaPage list(String query, int page) throws IOException {
        Json root = json(api("series?" + query + "&page=" + page));
        List<Manga> out = new ArrayList<Manga>();
        for (Json item : root.get("data").array()) {
            Manga m = series(item);
            if (m != null) out.add(m);
        }
        Json meta = root.get("meta");
        boolean more = meta.get("page").num(page) < meta.get("total_pages").num(0);
        return new MangaPage(out, more);
    }

    private Manga series(Json item) {
        String slug = item.get("slug").str("");
        String title = item.get("title").str("");
        if (slug.isEmpty() || title.isEmpty()) return null;
        Manga m = newManga();
        m.url = "/" + slug;
        m.title = title;
        m.altTitle = firstAlt(item.get("alt_title").str(""));
        m.thumbnailUrl = item.get("cover_url").str("");
        m.author = item.get("author").str("");
        m.status = status(item.get("status").str(""));
        for (Json c : item.get("categories").array()) {
            String name = c.get("name").str("");
            if (!name.isEmpty()) m.genres.add(name);
        }
        Json latest = item.get("latest_chapter");
        if (latest.exists()) {
            m.latestChapter = latest.get("title").str("");
            m.updatedAt = date(latest.get("created_at").str(""));
        }
        return m;
    }

    private static String firstAlt(String alt) {
        int comma = alt.indexOf(',');
        return (comma > 0 ? alt.substring(0, comma) : alt).trim();
    }

    private static Manga.Status status(String raw) {
        if (raw.equals("ongoing")) return Manga.Status.ONGOING;
        if (raw.equals("completed")) return Manga.Status.COMPLETED;
        if (raw.equals("hiatus")) return Manga.Status.HIATUS;
        if (raw.equals("cancelled") || raw.equals("dropped")) return Manga.Status.CANCELLED;
        return Manga.Status.fromTurkish(raw);
    }

    private static String slugOf(String url) {
        String s = url.startsWith("http") ? url.replaceFirst("^https?://[^/]+", "") : url;
        while (s.startsWith("/")) s = s.substring(1);
        int slash = s.indexOf('/');
        return slash >= 0 ? s.substring(0, slash) : s;
    }

    private Json detail(Manga manga) throws IOException {
        return json(api("series/" + slugOf(manga.url))).get("data");
    }

    @Override
    public Manga details(Manga manga) throws IOException {
        Json d = detail(manga);
        Manga m = series(d);
        if (m == null) throw new IOException("series not found: " + manga.url);
        m.description = d.get("description_text").str("");
        m.detailsLoaded = true;
        return m;
    }

    @Override
    public List<Chapter> chapters(Manga manga) throws IOException {
        Json d = detail(manga);
        String slug = slugOf(manga.url);
        List<Chapter> out = new ArrayList<Chapter>();
        for (Json c : d.get("chapters").array()) {
            String chapterSlug = c.get("slug").str("");
            if (chapterSlug.isEmpty()) continue;
            Chapter ch = new Chapter();
            ch.url = "/" + slug + "/" + chapterSlug;
            ch.name = c.get("title").str("Bölüm " + c.get("display_number").str(""));
            ch.number = (float) c.get("sort_number").dbl(-1);
            ch.dateUploaded = date(c.get("created_at").str(""));
            out.add(ch);
        }
        Collections.sort(out, new java.util.Comparator<Chapter>() {
            @Override
            public int compare(Chapter a, Chapter b) {
                return Float.compare(b.number, a.number);
            }
        });
        return out;
    }

    @Override
    public List<String> pages(Manga manga, Chapter chapter) throws IOException {
        String path = chapter.url.startsWith("http") ? chapter.url.replaceFirst("^https?://[^/]+", "") : chapter.url;
        while (path.startsWith("/")) path = path.substring(1);
        int slash = path.indexOf('/');
        if (slash <= 0) throw new IOException("bad chapter url: " + chapter.url);
        String series = path.substring(0, slash);
        String slug = path.substring(slash + 1);
        Json d = json(api("series/" + series + "/chapters/" + slug)).get("data");
        List<Json> pages = new ArrayList<Json>(d.get("pages").array());
        Collections.sort(pages, new java.util.Comparator<Json>() {
            @Override
            public int compare(Json a, Json b) {
                return Long.compare(a.get("page_number").num(0), b.get("page_number").num(0));
            }
        });
        List<String> out = new ArrayList<String>();
        for (Json p : pages) {
            String url = p.get("image_url").str("");
            if (!url.isEmpty()) out.add(url);
        }
        return out;
    }

    @Override
    public List<Manga> related(Manga manga) throws IOException {
        Json d = detail(manga);
        List<Json> categories = d.get("categories").array();
        if (categories.isEmpty()) return new ArrayList<Manga>();
        String category = categories.get(0).get("slug").str("");
        if (category.isEmpty()) return new ArrayList<Manga>();
        Json root = json(api("series?sort=popular&period=all_time&categories=" + Http.urlEncode(category)));
        List<Manga> out = new ArrayList<Manga>();
        for (Json item : root.get("data").array()) {
            Manga m = series(item);
            if (m != null) out.add(m);
        }
        return excluding(out, manga.url, 12);
    }

    @Override
    public Map<String, String> imageHeaders(String imageUrl) {
        Map<String, String> h = new HashMap<String, String>(super.imageHeaders(imageUrl));
        h.put("Referer", info.baseUrl + "/");
        return h;
    }

    private static long date(String raw) {
        if (raw == null || raw.isEmpty()) return 0;
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("Europe/Istanbul"));
        try {
            return f.parse(raw).getTime();
        } catch (ParseException e) {
            return 0;
        }
    }
}
