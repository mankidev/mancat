package com.mancat.engine.theme;

import com.mancat.engine.net.Http;
import com.mancat.engine.net.Json;
import com.mancat.engine.source.Chapter;
import com.mancat.engine.source.Manga;
import com.mancat.engine.source.SourceInfo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class LilianaSource extends BaseSource {

    private static final Pattern CARD = Pattern.compile(
        "<a\\s+title=\"([^\"]+)\"\\s+class=\"block[^\"]*\"\\s+href=\"([^\"]+/manga/[^\"/?#]+)\"\\s*>\\s*<img[^>]*?data-src=\"([^\"]*)\"",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern TITLE_LINK = Pattern.compile(
        "<a\\s+title=\"([^\"]+)\"\\s+class=\"clamp[^\"]*\"\\s+href=\"([^\"]+/manga/[^\"/?#]+)\"",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern CHAPTER = Pattern.compile(
        "<li[^>]*class=\"chapter\"[^>]*>\\s*<a\\s+href=\"([^\"]+)\"[^>]*>(.*?)</a>(?:\\s*<time[^>]*datetime=\"(\\d+)\")?",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern CHAPTER_ID = Pattern.compile("CHAPTER_ID\\s*=\\s*(\\d+)");
    private static final Pattern PAGE = Pattern.compile(
        "data-index=\"(\\d+)\".*?<img[^>]*?\\ssrc=\"([^\"]+)\"", Pattern.DOTALL);
    private static final Pattern H1 = Pattern.compile("<h1[^>]*>(.*?)</h1>", Pattern.DOTALL);
    private static final Pattern ALT = Pattern.compile("別名\\s*[:：]\\s*([^<]+)<");
    private static final Pattern NUMBER = Pattern.compile("第\\s*([0-9]+(?:\\.[0-9]+)?)\\s*[話话회화]");
    private static final Pattern TAG = Pattern.compile("<[^>]+>");

    public LilianaSource(SourceInfo info) {
        super(info);
    }

    @Override
    public MangaPage popular(int page) throws IOException {
        return listing(info.baseUrl + "/ranking/week/" + page);
    }

    @Override
    public MangaPage latest(int page) throws IOException {
        return listing(info.baseUrl + "/all-manga/" + page);
    }

    @Override
    public MangaPage search(String query, int page) throws IOException {
        if (query == null || query.trim().isEmpty()) return latest(page);
        return listing(info.baseUrl + "/search?keyword=" + Http.urlEncode(query.trim()) + "&page=" + page);
    }

    private MangaPage listing(String url) throws IOException {
        String html = fetchString(url);
        Map<String, Manga> out = new LinkedHashMap<String, Manga>();
        Matcher m = CARD.matcher(html);
        while (m.find()) {
            Manga x = newManga();
            x.url = absolute(m.group(2));
            x.title = unescape(m.group(1)).trim();
            x.thumbnailUrl = absolute(m.group(3));
            if (!x.title.isEmpty() && !out.containsKey(x.url)) out.put(x.url, x);
        }
        m = TITLE_LINK.matcher(html);
        while (m.find()) {
            String u = absolute(m.group(2));
            if (out.containsKey(u)) continue;
            Manga x = newManga();
            x.url = u;
            x.title = unescape(m.group(1)).trim();
            if (!x.title.isEmpty()) out.put(u, x);
        }
        boolean next = html.contains("page=" + (pageOf(url) + 1)) || html.contains("/" + (pageOf(url) + 1) + "\"");
        return new MangaPage(new ArrayList<Manga>(out.values()), next && !out.isEmpty());
    }

    private static int pageOf(String url) {
        Matcher m = Pattern.compile("(?:page=|/)(\\d+)$").matcher(url);
        return m.find() ? Integer.parseInt(m.group(1)) : 1;
    }

    @Override
    public Manga details(Manga manga) throws IOException {
        String html = fetchString(manga.url);
        Matcher m = H1.matcher(html);
        if (m.find()) {
            String t = clean(m.group(1));
            if (!t.isEmpty()) manga.title = t;
        }
        m = ALT.matcher(html);
        if (m.find()) manga.altTitle = unescape(m.group(1)).trim();
        manga.detailsLoaded = true;
        return manga;
    }

    @Override
    public List<Chapter> chapters(Manga manga) throws IOException {
        String html = fetchString(manga.url);
        List<Chapter> out = new ArrayList<Chapter>();
        Set<String> seen = new LinkedHashSet<String>();
        Matcher m = CHAPTER.matcher(html);
        while (m.find()) {
            String url = absolute(m.group(1));
            if (!seen.add(url)) continue;
            Chapter c = new Chapter();
            c.url = url;
            c.name = clean(m.group(2));
            c.number = number(c.name);
            if (m.group(3) != null) {
                try {
                    c.dateUploaded = Long.parseLong(m.group(3)) * 1000L;
                } catch (NumberFormatException ignored) {
                }
            }
            out.add(c);
        }
        return out;
    }

    static float number(String name) {
        String s = digits(name);
        Matcher m = NUMBER.matcher(s);
        if (m.find()) {
            try {
                return Float.parseFloat(m.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        return Chapter.parseNumber(s, null);
    }

    private static String digits(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '０' && ch <= '９') ch = (char) ('0' + (ch - '０'));
            else if (ch == '．') ch = '.';
            b.append(ch);
        }
        return b.toString();
    }

    @Override
    public List<String> pages(Manga manga, Chapter chapter) throws IOException {
        String html = fetchString(chapter.url);
        Matcher id = CHAPTER_ID.matcher(html);
        if (!id.find()) throw new IOException("chapter id missing");
        Http.Request req = new Http.Request(info.baseUrl + "/ajax/image/list/chap/" + id.group(1))
            .referer(chapter.url)
            .header("X-Requested-With", "XMLHttpRequest")
            .body(new byte[0], "application/x-www-form-urlencoded");
        Http.Response r = http.execute(req);
        checkResponse(r, chapter.url);
        Json j = Json.parse(r.string());
        if (!j.get("status").bool(false)) throw new IOException("no pages");
        String list = j.get("html").str("");
        TreeMap<Integer, String> ordered = new TreeMap<Integer, String>();
        Matcher m = PAGE.matcher(list);
        while (m.find()) {
            String u = m.group(2);
            if (u.contains("/Loading/")) continue;
            ordered.put(Integer.parseInt(m.group(1)), absolute(u));
        }
        if (ordered.isEmpty()) throw new IOException("no pages");
        return new ArrayList<String>(ordered.values());
    }

    @Override
    public Map<String, String> imageHeaders(String imageUrl) {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8");
        return h;
    }

    private static String clean(String html) {
        return unescape(TAG.matcher(html).replaceAll(" ")).replaceAll("\\s+", " ").trim();
    }

    private static String unescape(String s) {
        return s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#039;", "'").replace("&#39;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ");
    }
}
