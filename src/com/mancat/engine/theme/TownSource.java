package com.mancat.engine.theme;

import com.mancat.engine.net.Http;
import com.mancat.engine.source.Chapter;
import com.mancat.engine.source.Manga;
import com.mancat.engine.source.SourceInfo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TownSource extends BaseSource {

    private static final Pattern CARD = Pattern.compile("class=\"manga_cover\" href=\"(/manga/[^\"]+/)\" title=\"([^\"]*)\">\\s*<img src=\"([^\"]*)\"");
    private static final Pattern H1 = Pattern.compile("<h1 class=\"title-top\">(.*?)</h1>", Pattern.DOTALL);
    private static final Pattern COVER = Pattern.compile("class=\"detail_info clearfix\">\\s*<img src=\"([^\"]+)\"");
    private static final Pattern ALT = Pattern.compile("<b>Alternative Name:</b>([^<]*)<");
    private static final Pattern GENRES = Pattern.compile("<b>(?:Genre\\(s\\)|Demographic):</b>(.*?)</li>", Pattern.DOTALL);
    private static final Pattern LINK_TEXT = Pattern.compile("title=\"([^\"]+)\"");
    private static final Pattern AUTHOR = Pattern.compile("<b>Author\\(s\\):</b>(.*?)</li>", Pattern.DOTALL);
    private static final Pattern ARTIST = Pattern.compile("<b>Artist\\(s\\):</b>(.*?)</li>", Pattern.DOTALL);
    private static final Pattern STATUS = Pattern.compile("<b>Status\\(s\\):</b>\\s*([A-Za-z]+)");
    private static final Pattern SUMMARY = Pattern.compile("<span id=\"show\"[^>]*>(.*?)</span>", Pattern.DOTALL);
    private static final Pattern CHAPTER = Pattern.compile("<li>\\s*<a href=\"((?:https?:)?(?://[^\"/]+)?/manga/[^\"]+/c[^\"]+/)\"[^>]*>(.*?)</a>(.*?)</li>", Pattern.DOTALL);
    private static final Pattern TIME = Pattern.compile("<span class=\"time\">([^<]+)</span>");
    private static final Pattern IMAGE = Pattern.compile("<img src=\"([^\"]+)\" id=\"image\"");
    private static final Pattern STRIP = Pattern.compile("<img src=\"([^\"]+)\" class=\"image\"");
    private static final Pattern TOTAL = Pattern.compile("var total_pages\\s*=\\s*(\\d+)");
    private static final Pattern MARKUP = Pattern.compile("<[^>]+>");

    public TownSource(SourceInfo info) {
        super(info);
    }

    @Override
    public MangaPage popular(int page) throws IOException {
        return listing(info.baseUrl + "/hot/" + (page > 1 ? page + ".htm" : ""), 30);
    }

    public MangaPage latest(int page) throws IOException {
        return listing(info.baseUrl + "/latest/" + (page > 1 ? page + ".htm" : ""), 30);
    }

    @Override
    public MangaPage search(String query, int page) throws IOException {
        if (query == null || query.trim().isEmpty()) return latest(page);
        return listing(info.baseUrl + "/search?name=" + Http.urlEncode(query.trim()) + (page > 1 ? "&page=" + page : ""), 20);
    }

    private MangaPage listing(String url, int full) throws IOException {
        String html = fetchString(url);
        Map<String, Manga> out = new LinkedHashMap<String, Manga>();
        Matcher m = CARD.matcher(html);
        while (m.find()) {
            Manga x = newManga();
            x.url = absolute(m.group(1));
            x.title = clean(m.group(2));
            x.thumbnailUrl = absolute(m.group(3));
            if (!x.title.isEmpty() && !out.containsKey(x.url)) out.put(x.url, x);
        }
        return new MangaPage(new ArrayList<Manga>(out.values()), out.size() >= full);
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
        if (m.find()) manga.thumbnailUrl = absolute(m.group(1));
        m = ALT.matcher(html);
        if (m.find()) manga.altTitle = clean(m.group(1));
        manga.genres.clear();
        m = GENRES.matcher(html);
        while (m.find()) {
            Matcher g = LINK_TEXT.matcher(m.group(1));
            while (g.find()) manga.genres.add(clean(g.group(1)));
        }
        m = AUTHOR.matcher(html);
        if (m.find()) manga.author = clean(m.group(1));
        m = ARTIST.matcher(html);
        if (m.find()) manga.artist = clean(m.group(1));
        m = STATUS.matcher(html);
        if (m.find()) {
            String st = m.group(1).toLowerCase(java.util.Locale.ROOT);
            manga.status = st.startsWith("complet") ? Manga.Status.COMPLETED : st.startsWith("ongo") ? Manga.Status.ONGOING : Manga.Status.UNKNOWN;
        }
        m = SUMMARY.matcher(html);
        if (m.find()) manga.description = clean(m.group(1)).replaceAll("\\s*HIDE\\s*$", "");
        manga.detailsLoaded = true;
        return manga;
    }

    @Override
    public List<Chapter> chapters(Manga manga) throws IOException {
        String html = fetchString(manga.url);
        int list = html.indexOf("class=\"chapter_list\"");
        if (list < 0) return new ArrayList<Chapter>();
        String part = html.substring(list);
        int end = part.indexOf("</ul>");
        if (end > 0) part = part.substring(0, end);
        List<Chapter> out = new ArrayList<Chapter>();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        Matcher m = CHAPTER.matcher(part);
        while (m.find()) {
            String url = absolute(m.group(1));
            if (!seen.add(url)) continue;
            Chapter c = new Chapter();
            c.url = url;
            c.name = clean(m.group(2));
            c.number = Chapter.parseNumber(c.name, url);
            Matcher t = TIME.matcher(m.group(3));
            if (t.find()) c.dateUploaded = date(t.group(1).trim());
            out.add(c);
        }
        return out;
    }

    private static long date(String raw) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("MMM d,yyyy", java.util.Locale.ENGLISH);
            return f.parse(raw).getTime();
        } catch (Exception e) {
            return 0;
        }
    }

    @Override
    public List<String> pages(Manga manga, Chapter chapter) throws IOException {
        String html = fetchString(chapter.url);
        List<String> strip = new ArrayList<String>();
        Matcher all = STRIP.matcher(html);
        while (all.find()) strip.add(absolute(all.group(1)));
        if (!strip.isEmpty()) return strip;
        Matcher img = IMAGE.matcher(html);
        if (!img.find()) throw new IOException("no pages");
        String first = absolute(img.group(1));
        Matcher t = TOTAL.matcher(html);
        int total = t.find() ? Integer.parseInt(t.group(1)) : 1;
        List<String> out = new ArrayList<String>();
        if (RESOLVED.size() > 2000) RESOLVED.clear();
        RESOLVED.put(chapter.url + "1.html", first);
        for (int i = 1; i <= total; i++) out.add(chapter.url + i + ".html");
        com.mancat.engine.source.Pages.lazy(new java.net.URL(chapter.url).getHost(), this);
        return out;
    }

    private static final Map<String, String> RESOLVED = new java.util.concurrent.ConcurrentHashMap<String, String>();

    @Override
    public String image(String page) throws IOException {
        if (page == null || !page.endsWith(".html")) return page;
        String hit = RESOLVED.get(page);
        if (hit != null) return hit;
        Matcher m = IMAGE.matcher(fetchString(page));
        if (!m.find()) throw new IOException("no page");
        String img = absolute(m.group(1));
        if (RESOLVED.size() > 2000) RESOLVED.clear();
        RESOLVED.put(page, img);
        return img;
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
