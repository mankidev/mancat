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

public class WebtoonCcSource extends BaseSource {

    private static final Pattern CARD = Pattern.compile("<div class=\"thumb\">\\s*<a href=\"(/webtoon/[^\"]+)\" title=\"([^\"]*)\">.*?<img[^>]*?data-src=\"([^\"]*)\"", Pattern.DOTALL);
    private static final Pattern H1 = Pattern.compile("<div class=\"post-title\">\\s*<h1>(.*?)</h1>", Pattern.DOTALL);
    private static final Pattern COVER = Pattern.compile("class=\"summary_image\">.*?data-src=\"([^\"]+)\"", Pattern.DOTALL);
    private static final Pattern GENRES = Pattern.compile("class=\"genres-content\">(.*?)</div>", Pattern.DOTALL);
    private static final Pattern AUTHOR = Pattern.compile("class=\"author-content\">(.*?)</div>", Pattern.DOTALL);
    private static final Pattern ALT = Pattern.compile("<h5>\\s*Alternative\\s*</h5>\\s*</div>\\s*<div class=\"summary-content\">(.*?)</div>", Pattern.DOTALL);
    private static final Pattern STATUS = Pattern.compile("<h5>\\s*Status\\s*</h5>\\s*</div>\\s*<div class=\"summary-content\">(.*?)</div>", Pattern.DOTALL);
    private static final Pattern SUMMARY = Pattern.compile("<div class=\"dsct\">(.*?)</div>", Pattern.DOTALL);
    private static final Pattern LINK = Pattern.compile("<a [^>]*>([^<]+)</a>");
    private static final Pattern CHAPTER = Pattern.compile("class=\"chapter-name text-nowrap\" href=\"([^\"]+)\"[^>]*>([^<]*)</a>\\s*<span class=\"chapter-time[^>]*>([^<]*)");
    private static final Pattern IMAGE = Pattern.compile("<img[^>]*?data-src=\"([^\"]+)\"");
    private static final Pattern MARKUP = Pattern.compile("<[^>]+>");

    public WebtoonCcSource(SourceInfo info) {
        super(info);
    }

    @Override
    public MangaPage popular(int page) throws IOException {
        return listing(info.baseUrl + "/webtoons" + (page > 1 ? "/" + page : "") + "?orderby=trending");
    }

    @Override
    public MangaPage latest(int page) throws IOException {
        return listing(info.baseUrl + "/webtoons" + (page > 1 ? "/" + page : ""));
    }

    @Override
    public MangaPage search(String query, int page) throws IOException {
        if (query == null || query.trim().isEmpty()) return latest(page);
        return listing(info.baseUrl + "/search?q=" + Http.urlEncode(query.trim()) + (page > 1 ? "&page=" + page : ""));
    }

    private MangaPage listing(String url) throws IOException {
        String html = fetchString(url);
        Map<String, Manga> out = new LinkedHashMap<String, Manga>();
        int count = 0;
        Matcher m = CARD.matcher(html);
        while (m.find()) {
            Manga x = newManga();
            x.url = absolute(m.group(1));
            x.title = clean(m.group(2));
            x.thumbnailUrl = absolute(m.group(3));
            if (x.title.isEmpty() || out.containsKey(x.url)) continue;
            count++;
            if (!x.title.toLowerCase(java.util.Locale.ROOT).endsWith(" raw")) out.put(x.url, x);
        }
        return new MangaPage(new ArrayList<Manga>(out.values()), count >= 24);
    }

    @Override
    public Manga details(Manga manga) throws IOException {
        String html = fetchString(manga.url);
        Matcher m = H1.matcher(html);
        if (m.find()) {
            String t = clean(m.group(1)).replaceFirst("^18\\+\\s*", "");
            if (!t.isEmpty()) manga.title = t;
        }
        m = COVER.matcher(html);
        if (m.find()) manga.thumbnailUrl = absolute(m.group(1));
        m = ALT.matcher(html);
        if (m.find()) manga.altTitle = clean(m.group(1));
        manga.genres.clear();
        m = GENRES.matcher(html);
        if (m.find()) {
            Matcher g = LINK.matcher(m.group(1));
            while (g.find()) manga.genres.add(clean(g.group(1)));
        }
        m = AUTHOR.matcher(html);
        if (m.find()) {
            List<String> names = new ArrayList<String>();
            Matcher g = LINK.matcher(m.group(1));
            while (g.find()) names.add(clean(g.group(1)));
            manga.author = String.join(", ", names);
        }
        m = STATUS.matcher(html);
        if (m.find()) {
            String st = clean(m.group(1)).toLowerCase(java.util.Locale.ROOT);
            manga.status = st.contains("complet") ? Manga.Status.COMPLETED : st.contains("ongo") ? Manga.Status.ONGOING : Manga.Status.UNKNOWN;
        }
        m = SUMMARY.matcher(html);
        if (m.find()) manga.description = clean(m.group(1));
        manga.detailsLoaded = true;
        return manga;
    }

    @Override
    public List<Chapter> chapters(Manga manga) throws IOException {
        String html = fetchString(manga.url);
        List<Chapter> out = new ArrayList<Chapter>();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        Matcher m = CHAPTER.matcher(html);
        while (m.find()) {
            String url = absolute(m.group(1));
            if (!seen.add(url)) continue;
            Chapter c = new Chapter();
            c.url = url;
            c.name = clean(m.group(2));
            c.number = Chapter.parseNumber(c.name, url);
            c.dateUploaded = date(clean(m.group(3)));
            out.add(c);
        }
        return out;
    }

    private static long date(String raw) {
        try {
            return new java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.ENGLISH).parse(raw).getTime();
        } catch (Exception e) {
            return 0;
        }
    }

    @Override
    public List<String> pages(Manga manga, Chapter chapter) throws IOException {
        String html = fetchString(chapter.url);
        int at = html.indexOf("read-content");
        if (at < 0) throw new IOException("no pages");
        String part = html.substring(at);
        int end = part.indexOf("</div>");
        if (end > 0) part = part.substring(0, end);
        List<String> out = new ArrayList<String>();
        Matcher m = IMAGE.matcher(part);
        while (m.find()) {
            String u = absolute(m.group(1).trim());
            if (!out.contains(u)) out.add(u);
        }
        if (out.isEmpty()) throw new IOException("no pages");
        return out;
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
