package com.mancat.engine.theme;

import com.mancat.engine.net.Http;
import com.mancat.engine.source.Chapter;
import com.mancat.engine.source.Manga;
import com.mancat.engine.source.SourceInfo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class GalleryFoxSource extends BaseSource {

    private static final Pattern GALLERY = Pattern.compile("href=\"/gallery/(\\d+)/\"");
    private static final Pattern THUMB = Pattern.compile("data-src=\"([^\"]+)\"");
    private static final Pattern TITLE = Pattern.compile("<h2 class=\"g_title\">\\s*<a [^>]*>(.*?)</a>", Pattern.DOTALL);
    private static final Pattern H1 = Pattern.compile("<h1[^>]*>(.*?)</h1>", Pattern.DOTALL);
    private static final Pattern COVER = Pattern.compile("class=\"cover\">\\s*<img src=\"([^\"]+)\"");
    private static final Pattern TAG = Pattern.compile("href='/tag/[^/']+/'>([^<]+?)\\s*<span");
    private static final Pattern ARTIST = Pattern.compile("href='/artist/[^/']+/'>([^<]+?)\\s*<span");
    private static final Pattern GROUP = Pattern.compile("href='/group/[^/']+/'>([^<]+?)\\s*<span");
    private static final Pattern PARODY = Pattern.compile("href='/parody/[^/']+/'>([^<]+?)\\s*<span");
    private static final Pattern SLUG = Pattern.compile("[^a-z0-9]+");
    private static final Pattern PAGES = Pattern.compile("id=\"load_pages\"[^>]*value=\"(\\d+)\"");
    private static final Pattern FILES = Pattern.compile("g_th\\s*=\\s*\\$\\.parseJSON\\('(\\{.*?\\})'\\)");
    private static final Pattern FILE = Pattern.compile("\"(\\d+)\":\"([a-z]),");
    private static final Pattern HOST = Pattern.compile("(https://i\\d*\\.[a-z0-9.-]+/\\d+/\\d+/)");
    private static final Pattern MARKUP = Pattern.compile("<[^>]+>");

    public GalleryFoxSource(SourceInfo info) {
        super(info);
    }

    @Override
    public MangaPage popular(int page) throws IOException {
        String q = info.cfg("popularQuery", "english");
        return listing(info.baseUrl + "/search/?q=" + Http.urlEncode(q) + "&sort=popular&page=" + page);
    }

    public MangaPage latest(int page) throws IOException {
        return listing(page <= 1 ? info.baseUrl + "/" : info.baseUrl + "/page/" + page + "/");
    }

    @Override
    public MangaPage search(String query, int page) throws IOException {
        if (query == null || query.trim().isEmpty()) return latest(page);
        return listing(info.baseUrl + "/search/?q=" + Http.urlEncode(query.trim()) + "&page=" + page);
    }

    @Override
    public boolean supportsTags() {
        return true;
    }

    @Override
    public MangaPage tagged(String kind, String value, int page) throws IOException {
        String slug = SLUG.matcher(value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT)).replaceAll("-").replaceAll("^-+|-+$", "");
        if (slug.isEmpty() || page > 1) return new MangaPage(new ArrayList<Manga>(), false);
        if (kind.equals("creator")) {
            MangaPage art = listing(info.baseUrl + "/artist/" + slug + "/");
            return art.items.isEmpty() ? listing(info.baseUrl + "/group/" + slug + "/") : art;
        }
        String path = kind.equals("artist") || kind.equals("group") || kind.equals("parody") ? kind : "tag";
        return listing(info.baseUrl + "/" + path + "/" + slug + "/");
    }

    private MangaPage listing(String url) throws IOException {
        String html = fetchString(url);
        Map<String, Manga> out = new LinkedHashMap<String, Manga>();
        String[] cards = html.split("<div class=\"thumb\"");
        for (int i = 1; i < cards.length; i++) {
            String c = cards[i];
            Matcher g = GALLERY.matcher(c);
            if (!g.find()) continue;
            Manga m = newManga();
            m.url = info.baseUrl + "/gallery/" + g.group(1) + "/";
            if (out.containsKey(m.url)) continue;
            Matcher t = TITLE.matcher(c);
            m.title = t.find() ? clean(t.group(1)) : "";
            Matcher th = THUMB.matcher(c);
            if (th.find()) m.thumbnailUrl = absolute(th.group(1));
            if (!m.title.isEmpty()) out.put(m.url, m);
        }
        return new MangaPage(new ArrayList<Manga>(out.values()), out.size() >= 20);
    }

    @Override
    public Manga details(Manga manga) throws IOException {
        String html = fetchString(manga.url);
        Matcher m = H1.matcher(html);
        if (m.find()) {
            String t = clean(m.group(1));
            if (!t.isEmpty()) manga.title = t;
        }
        m = COVER.matcher(html);
        if (m.find()) manga.thumbnailUrl = m.group(1);
        manga.genres.clear();
        m = TAG.matcher(html);
        while (m.find()) manga.genres.add(clean(m.group(1)));
        manga.artists.clear();
        m = ARTIST.matcher(html);
        while (m.find()) manga.artists.add(clean(m.group(1)));
        manga.groups.clear();
        m = GROUP.matcher(html);
        while (m.find()) manga.groups.add(clean(m.group(1)));
        manga.parodies.clear();
        m = PARODY.matcher(html);
        while (m.find()) manga.parodies.add(clean(m.group(1)));
        manga.author = String.join(", ", manga.artists);
        manga.artist = manga.author;
        m = PAGES.matcher(html);
        if (m.find()) manga.description = m.group(1) + " pages";
        manga.status = Manga.Status.COMPLETED;
        manga.detailsLoaded = true;
        return manga;
    }

    @Override
    public List<Chapter> chapters(Manga manga) throws IOException {
        Chapter c = new Chapter();
        c.url = manga.url;
        c.name = "Oneshot";
        c.number = 1f;
        return Collections.singletonList(c);
    }

    @Override
    public List<String> pages(Manga manga, Chapter chapter) throws IOException {
        String html = fetchString(chapter.url);
        Matcher host = HOST.matcher(html);
        Matcher files = FILES.matcher(html);
        if (!host.find() || !files.find()) throw new IOException("no pages");
        Map<Integer, String> ext = new java.util.TreeMap<Integer, String>();
        Matcher f = FILE.matcher(files.group(1));
        while (f.find()) ext.put(Integer.parseInt(f.group(1)), kind(f.group(2)));
        List<String> out = new ArrayList<String>();
        for (Map.Entry<Integer, String> e : ext.entrySet()) out.add(host.group(1) + e.getKey() + "." + e.getValue());
        if (out.isEmpty()) throw new IOException("no pages");
        return out;
    }

    private static final Pattern PAGE_FILE = Pattern.compile("^(https?://[^?#]+/)(\\d+)\\.(jpg|jpeg|png|webp|gif|bmp)$");

    @Override
    public String previewUrl(String pageUrl) {
        Matcher m = pageUrl == null ? null : PAGE_FILE.matcher(pageUrl);
        return m != null && m.matches() ? m.group(1) + m.group(2) + "t." + m.group(3) : pageUrl;
    }

    private static String kind(String code) {
        if ("p".equals(code)) return "png";
        if ("w".equals(code)) return "webp";
        if ("g".equals(code)) return "gif";
        if ("b".equals(code)) return "bmp";
        return "jpg";
    }

    @Override
    public Map<String, String> imageHeaders(String imageUrl) {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("Referer", info.baseUrl + "/");
        return h;
    }

    private static String clean(String html) {
        return MARKUP.matcher(html).replaceAll(" ").replace("&amp;", "&").replace("&quot;", "\"").replace("&#039;", "'")
            .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replaceAll("\\s+", " ").trim();
    }
}
