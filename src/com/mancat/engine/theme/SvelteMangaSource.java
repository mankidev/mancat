package com.mancat.engine.theme;

import com.mancat.engine.net.Http;
import com.mancat.engine.net.Json;
import com.mancat.engine.source.Chapter;
import com.mancat.engine.source.Manga;
import com.mancat.engine.source.SourceInfo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class SvelteMangaSource extends BaseSource {
    public SvelteMangaSource(SourceInfo info) {
        super(info);
    }

    private String cdn() {
        String c = info.cfg("cdnUrl", "");
        String base = c.isEmpty() ? info.baseUrl : c;
        return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
    }

    private static final java.util.regex.Pattern CDN = java.util.regex.Pattern.compile("https://(cdn-[a-z0-9]+)\\.[a-z0-9.-]*[a-z]");
    private long looked;

    @Override
    public synchronized boolean relocate(String url) {
        String old = cdn();
        if (old.equals(info.baseUrl) || !url.startsWith(old + "/")) return false;
        if (!Http.moved(url).equals(url)) return true;
        long now = System.currentTimeMillis();
        if (now - looked < 600000) return false;
        looked = now;
        String label = old.substring(old.indexOf("://") + 3);
        label = label.contains(".") ? label.substring(0, label.indexOf('.')) : label;
        try {
            java.util.regex.Matcher m = CDN.matcher(fetchString(info.baseUrl + "/"));
            String pick = null;
            while (m.find()) {
                if (m.group(1).equals(label)) {
                    pick = m.group();
                    break;
                }
                if (pick == null) pick = m.group();
            }
            if (pick == null || pick.equals(old)) return false;
            Http.moved(old, pick);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private String imageUrl(String path) {
        if (path == null || path.isEmpty()) return "";
        if (path.startsWith("http")) return path;
        return cdn() + "/" + (path.startsWith("/") ? path.substring(1) : path);
    }

    @Override
    public MangaPage popular(int page) throws IOException {
        return listing(listUrl(page, "", "popular"));
    }

    @Override
    public MangaPage latest(int page) throws IOException {
        Svelte s = Svelte.of(fetchString(info.baseUrl + "/__data.json?page=" + page));
        Json feed = s.objectOf(s.object(0), "lastEpisodes");

        List<Manga> out = new ArrayList<Manga>();
        for (Json ref : s.arrayOf(feed, "data")) {
            Json entry = s.item(ref);
            String title = s.string(entry, "name");
            String slug = s.string(entry, "slug");
            if (title.isEmpty() || slug.isEmpty()) continue;

            Manga m = newManga();
            m.title = title;
            m.url = "/manga/" + slug;
            m.thumbnailUrl = imageUrl(s.string(entry, "image"));

            List<Json> episodes = s.arrayOf(entry, "series_episodes");
            if (!episodes.isEmpty()) {
                Json newest = s.item(episodes.get(0));
                m.latestChapter = s.integer(newest, "order", 0) + ". Bölüm";
                m.updatedAt = s.date(newest, "createdDate");
            }
            out.add(m);
        }
        return new MangaPage(out, s.integer(feed, "currentPage", 1) < s.integer(feed, "totalPage", 1));
    }

    @Override
    public MangaPage search(String query, int page) throws IOException {
        return listing(listUrl(page, query, query.isEmpty() ? "new" : ""));
    }

    private String listUrl(int page, String query, String sort) {
        return listUrl(page, query, sort, "");
    }

    private String listUrl(int page, String query, String sort, String category) {
        StringBuilder sb = new StringBuilder(info.baseUrl).append("/manga/__data.json?page=").append(page);
        if (!query.isEmpty()) sb.append("&search=").append(Http.urlEncode(query));
        if (!sort.isEmpty()) sb.append("&sort=").append(sort);
        if (!category.isEmpty()) sb.append("&category=").append(Http.urlEncode(category));
        sb.append("&x-sveltekit-invalidated=001");
        return sb.toString();
    }

    private MangaPage listing(String url) throws IOException {
        Svelte s = Svelte.of(fetchString(url));
        Json root = s.object(0);
        List<Manga> out = new ArrayList<Manga>();
        for (Json ref : s.arrayOf(root, "series")) {
            Json entry = s.object((int) ref.num(-1));
            String title = s.string(entry, "name");
            String slug = s.string(entry, "slug");
            if (title.isEmpty() || slug.isEmpty()) continue;
            Manga m = newManga();
            m.title = title;
            m.url = "/manga/" + slug;
            m.thumbnailUrl = imageUrl(s.string(entry, "image"));
            out.add(m);
        }
        return new MangaPage(out, s.integer(root, "currentPage", 1) < s.integer(root, "totalPages", 1));
    }

    private String dataUrl(String path) {
        String p = path.startsWith("http") ? path.substring(info.baseUrl.length()) : path;
        return info.baseUrl + p + "/__data.json?x-sveltekit-invalidated=001";
    }

    @Override
    public Manga details(Manga manga) throws IOException {
        Svelte s = Svelte.of(fetchString(dataUrl(manga.url)));
        Json series = s.objectOf(s.object(0), "series");

        Manga m = newManga();
        m.url = manga.url;
        m.title = s.string(series, "name");
        m.thumbnailUrl = imageUrl(s.string(series, "image"));
        m.description = s.string(series, "description");
        switch (s.integer(series, "status", 0)) {
            case 1: m.status = Manga.Status.ONGOING; break;
            case 2: m.status = Manga.Status.COMPLETED; break;
            case 3: m.status = Manga.Status.HIATUS; break;
            default: m.status = Manga.Status.UNKNOWN;
        }
        for (Json ref : s.arrayOf(series, "resolvedCategories")) {
            String g = s.string(s.object((int) ref.num(-1)), "title");
            if (!g.isEmpty() && !m.genres.contains(g)) m.genres.add(g);
        }
        return m;
    }

    @Override
    public List<Manga> related(Manga manga) throws IOException {
        Svelte s = Svelte.of(fetchString(dataUrl(manga.url)));
        List<Json> categories = s.arrayOf(s.objectOf(s.object(0), "series"), "resolvedCategories");
        if (categories.isEmpty()) return new ArrayList<Manga>();
        String slug = s.string(s.item(categories.get(0)), "slug");
        if (slug.isEmpty()) return new ArrayList<Manga>();
        return excluding(listing(listUrl(1, "", "popular", slug)).items, manga.url, 12);
    }

    @Override
    public List<Chapter> chapters(Manga manga) throws IOException {
        Svelte s = Svelte.of(fetchString(dataUrl(manga.url)));
        Json series = s.objectOf(s.object(0), "series");
        String seriesSlug = s.string(series, "slug");

        List<Chapter> out = new ArrayList<Chapter>();
        for (Json ref : s.arrayOf(series, "SeriesEpisode")) {
            Json e = s.object((int) ref.num(-1));
            String slug = s.string(e, "slug");
            if (slug.isEmpty()) continue;

            String order = s.string(e, "order");
            if (order.endsWith(".0")) order = order.substring(0, order.length() - 2);
            String name = s.string(e, "name");
            StringBuilder label = new StringBuilder();
            if (!order.isEmpty()) label.append("Bölüm ").append(order);
            if (!name.isEmpty() && !name.equals(order)) {
                if (label.length() > 0) label.append(" - ");
                label.append(name);
            }
            if (label.length() == 0) label.append("Bölüm");

            Chapter c = new Chapter();
            c.url = "/manga/" + seriesSlug + "/" + slug;
            c.name = label.toString();
            c.dateUploaded = s.date(e, "createdDate");
            c.number = order.isEmpty() ? Chapter.parseNumber(c.name, c.url)
                : Chapter.parseNumber(order, c.url);
            out.add(c);
        }
        return out;
    }

    @Override
    public List<com.mancat.engine.comments.Comments.Comment> comments(Chapter chapter) throws IOException {
        Svelte s = Svelte.of(fetchString(dataUrl(chapter.url)));
        List<com.mancat.engine.comments.Comments.Comment> out = new ArrayList<com.mancat.engine.comments.Comments.Comment>();
        Json data = s.objectOf(s.object(0), "commentsData");
        for (Json ref : s.arrayOf(data, "comments")) addComment(s, s.item(ref), 0, out);
        return out;
    }

    private static void addComment(Svelte s, Json node, int depth, List<com.mancat.engine.comments.Comments.Comment> out) {
        if (s.flag(node, "isSpoiler")) return;
        com.mancat.engine.comments.Comments.Comment c = new com.mancat.engine.comments.Comments.Comment();
        c.author = s.string(s.objectOf(node, "user"), "name");
        long at = s.date(node, "createdAt");
        c.date = at > 0 ? new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT).format(new java.util.Date(at)) : "";
        c.text = s.string(node, "content").trim();
        c.depth = depth;
        if (!c.text.isEmpty()) out.add(c);
        for (Json ref : s.arrayOf(node, "replies")) addComment(s, s.item(ref), depth + 1, out);
    }

    @Override
    public List<String> pages(Manga manga, Chapter chapter) throws IOException {
        Svelte s = Svelte.of(fetchString(dataUrl(chapter.url)));
        Json episode = s.objectOf(s.object(0), "episode");
        List<String> out = new ArrayList<String>();
        for (Json ref : s.arrayOf(episode, "images")) {
            String u = imageUrl(s.raw((int) ref.num(-1)).str());
            if (!u.isEmpty()) out.add(u);
        }
        return out;
    }
}
