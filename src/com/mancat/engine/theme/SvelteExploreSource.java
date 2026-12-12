package com.mancat.engine.theme;

import com.mancat.engine.net.Http;
import com.mancat.engine.net.Json;
import com.mancat.engine.source.Chapter;
import com.mancat.engine.source.Manga;
import com.mancat.engine.source.SourceInfo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class SvelteExploreSource extends BaseSource {
    public SvelteExploreSource(SourceInfo info) {
        super(info);
    }

    private String cdn() {
        return info.cfg("cdnUrl", info.baseUrl + "/");
    }

    private String imageUrl(String path) {
        if (path == null || path.isEmpty()) return "";
        if (path.startsWith("http")) return path;
        return cdn() + (path.startsWith("/") ? path.substring(1) : path);
    }

    private String dataUrl(String path, String query) {
        String p = path.startsWith("http") ? path.substring(info.baseUrl.length()) : path;
        return info.baseUrl + p + "/__data.json" + query;
    }

    @Override
    public MangaPage popular(int page) throws IOException {
        return ranked(info.cfg("popularPeriod", "tumzamanlar"), page);
    }

    @Override
    public MangaPage featured() throws IOException {
        return ranked(info.cfg("featuredPeriod", "gun"), 1);
    }

    private MangaPage ranked(String period, int page) throws IOException {
        String url = info.baseUrl + "/populer/__data.json?zaman=" + period + "&sayfa=" + page;
        Svelte s = Svelte.of(fetchString(url));
        Json root = s.object(0);
        return new MangaPage(seriesFrom(s, s.arrayOf(root, "mangas")), hasNext(s, root));
    }

    @Override
    public MangaPage latest(int page) throws IOException {
        return discover(page, "", Collections.<String>emptyList());
    }

    @Override
    public MangaPage search(String query, int page) throws IOException {
        return discover(page, query, Collections.<String>emptyList());
    }

    @Override
    public List<String> categories() {
        String raw = info.cfg("categories", "");
        return raw.isEmpty() ? Collections.<String>emptyList() : Arrays.asList(raw.split(","));
    }

    @Override
    public MangaPage browse(String query, List<String> categories, int page) throws IOException {
        return discover(page, query, categories);
    }

    private MangaPage discover(int page, String query, List<String> categories) throws IOException {
        StringBuilder url = new StringBuilder(info.baseUrl)
            .append("/kesfet/__data.json?sayfa=").append(page);
        if (!query.isEmpty()) url.append("&ara=").append(Http.urlEncode(query));

        if (!categories.isEmpty()) {
            url.append("&kategori=").append(Http.urlEncode(String.join(",", categories)));
        }
        Svelte s = Svelte.of(fetchString(url.toString()));
        Json root = s.object(0);

        List<Manga> series = new ArrayList<Manga>();
        for (Manga m : seriesFrom(s, s.arrayOf(root, "chapters"))) {
            if (!m.latestChapter.isEmpty()) series.add(m);
        }
        return new MangaPage(series, hasNext(s, root));
    }

    private boolean hasNext(Svelte s, Json root) {
        Json p = s.objectOf(root, "pagination");
        if (!p.exists()) return false;
        return s.flag(p, "hasNext");
    }

    private List<Manga> seriesFrom(Svelte s, List<Json> refs) {
        List<Manga> out = new ArrayList<Manga>();
        for (Json ref : refs) {
            Manga m = seriesFrom(s, s.item(ref));
            if (m != null) out.add(m);
        }
        return out;
    }

    private Manga seriesFrom(Svelte s, Json entry) {
        String title = s.string(entry, "title");
        String slug = s.string(entry, "slug");
        String uploadId = s.string(entry, "uploadId");
        if (title.isEmpty() || slug.isEmpty() || uploadId.isEmpty()) return null;

        Manga m = newManga();
        m.title = title;
        m.url = "/manga/" + uploadId + "-" + slug;
        m.thumbnailUrl = imageUrl(s.string(entry, "coverUrl"));
        m.author = s.string(entry, "writerIllustrator");
        m.genres.addAll(s.strings(entry, "categories"));
        List<String> alt = s.strings(entry, "altNames");
        if (!alt.isEmpty()) m.altTitle = alt.get(0);

        Json chapter = s.objectOf(entry, "chapter");
        if (chapter.exists()) {
            String no = s.string(chapter, "chapterNumber");
            if (!no.isEmpty()) m.latestChapter = "Bölüm " + no;
            m.updatedAt = s.date(chapter, "createdAt");
        }
        return m;
    }

    @Override
    public List<Manga> related(Manga manga) throws IOException {
        List<String> genres = details(manga).genres;
        if (genres.isEmpty()) return new ArrayList<Manga>();
        List<String> kaynak = genres.subList(0, Math.min(2, genres.size()));
        return excluding(browse("", kaynak, 1).items, manga.url, 12);
    }

    @Override
    public Manga details(Manga manga) throws IOException {
        Svelte s = Svelte.of(seriesBody(manga.url));
        Json root = s.object(0);
        Json entry = s.objectOf(root, "manga");

        Manga m = newManga();
        m.url = manga.url;
        m.views = s.integer(entry, "totalViews", 0);
        m.comments = s.integer(root, "totalCommentsCount", 0);
        m.title = s.string(entry, "title");
        m.thumbnailUrl = imageUrl(s.string(entry, "coverUrl"));
        m.author = s.string(entry, "writerIllustrator");
        m.status = status(s.string(entry, "uploadstatus"));
        m.genres.addAll(s.strings(entry, "categories"));

        StringBuilder desc = new StringBuilder(s.string(entry, "description"));
        List<String> alt = s.strings(entry, "altNames");
        if (!alt.isEmpty()) m.altTitle = String.join(", ", alt);
        m.description = desc.toString();
        return m;
    }

    private static Manga.Status status(String raw) {
        String s = raw.toLowerCase();
        if (s.equals("ongoing")) return Manga.Status.ONGOING;
        if (s.equals("completed") || s.equals("finished")) return Manga.Status.COMPLETED;
        if (s.equals("hiatus") || s.equals("paused")) return Manga.Status.HIATUS;
        if (s.equals("dropped") || s.equals("cancelled")) return Manga.Status.CANCELLED;
        return Manga.Status.fromTurkish(raw);
    }

    @Override
    public List<Chapter> chapters(Manga manga) throws IOException {
        Svelte s = Svelte.of(seriesBody(manga.url));
        Svelte list = s.promise(s.objectOf(s.object(0), "lazy"), "chapters");

        List<Chapter> out = new ArrayList<Chapter>();
        for (Json ref : list.raw(0).array()) {
            Json e = list.item(ref);
            String slug = list.string(e, "chapterSlug");
            String number = list.string(e, "chapterNumber");
            if (slug.isEmpty() || number.isEmpty()) continue;

            String title = list.string(e, "chapterTitle");
            Chapter c = new Chapter();
            c.url = manga.url + "/" + number + "-" + slug;
            c.name = title.isEmpty() ? "Bölüm " + number : "Bölüm " + number + " - " + title;
            c.dateUploaded = list.date(e, "createdAt");
            c.number = Chapter.parseNumber(number, c.url);
            out.add(c);
        }
        return out;
    }

    private String lastSeriesUrl = "";
    private String lastSeriesBody = "";

    private synchronized String seriesBody(String seriesUrl) throws IOException {
        if (!seriesUrl.equals(lastSeriesUrl)) {
            lastSeriesBody = fetchString(dataUrl(seriesUrl, ""));
            lastSeriesUrl = seriesUrl;
        }
        return lastSeriesBody;
    }

    @Override
    public List<com.mancat.engine.comments.Comments.Comment> comments(Chapter chapter) throws IOException {
        Svelte s = Svelte.of(fetchString(dataUrl(chapter.url, "")));
        Json entry = s.objectOf(s.object(0), "chapter");
        List<Json> versions = s.arrayOf(entry, "versions");
        List<com.mancat.engine.comments.Comments.Comment> out = new ArrayList<com.mancat.engine.comments.Comments.Comment>();
        String chapterId = s.string(entry, "_id");
        if (versions.isEmpty() || chapterId.isEmpty()) return out;
        String versionId = s.string(s.item(versions.get(0)), "_id");
        String url = info.baseUrl + "/api/getChapterComments?chapterId=" + Http.urlEncode(chapterId)
            + "&versionId=" + Http.urlEncode(versionId) + "&sort=newest";
        Json root = Json.parse(fetchString(url));
        for (Json j : root.get("comments").array()) {
            com.mancat.engine.comments.Comments.Comment c = new com.mancat.engine.comments.Comments.Comment();
            c.author = j.path("user", "username").str("");
            c.date = com.mancat.engine.comments.Comments.isoDate(j.get("createdAt").str(""));
            c.text = j.get("text").str("").trim();
            if (!c.text.isEmpty()) out.add(c);
        }
        return out;
    }

    @Override
    public List<String> pages(Manga manga, Chapter chapter) throws IOException {
        Svelte s = Svelte.of(fetchString(dataUrl(chapter.url, "")));
        Json entry = s.objectOf(s.object(0), "chapter");
        List<Json> versions = s.arrayOf(entry, "versions");
        List<String> out = new ArrayList<String>();
        if (versions.isEmpty()) return out;

        for (String path : s.strings(s.item(versions.get(0)), "imageUrls")) {
            String u = imageUrl(path);
            if (!u.isEmpty()) out.add(u);
        }
        return out;
    }
}
