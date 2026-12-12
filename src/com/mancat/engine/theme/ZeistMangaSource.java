package com.mancat.engine.theme;

import com.mancat.engine.html.Element;
import com.mancat.engine.html.HtmlParser;
import com.mancat.engine.net.Http;
import com.mancat.engine.net.Json;
import com.mancat.engine.source.Chapter;
import com.mancat.engine.source.Manga;
import com.mancat.engine.source.SourceInfo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ZeistMangaSource extends BaseSource {
    private static final int MANGA_PER_PAGE = 20;
    private static final int CHAPTERS_PER_REQUEST = 150;

    private static final Pattern FEED_CALL = Pattern.compile("clwd\\.run\\([\"'](.*?)[\"']\\)");
    private static final Pattern FEED_LABEL = Pattern.compile("label\\s*=\\s*'([^']+)'");
    private static final Pattern OLD_FEED_PATH = Pattern.compile("([^']+)\\?");

    private static final Pattern THUMB_SIZE_PATH = Pattern.compile("/s.+?-c/");
    private static final Pattern THUMB_SIZE_SUFFIX = Pattern.compile("=s(?!.*=s).+?-c$");

    private static final List<String> STATUS_LABELS = Arrays.asList("Durum", "Status", "Estado");
    private static final List<String> AUTHOR_LABELS = Arrays.asList("Yazar", "Author", "Autor");
    private static final List<String> ARTIST_LABELS = Arrays.asList("Çizer", "Artist", "Artista");

    public ZeistMangaSource(SourceInfo info) {
        super(info);
    }

    private String mangaCategory() {
        return info.cfg("mangaCategory", "Series");
    }

    private String chapterCategory() {
        return info.cfg("chapterCategory", "Chapter");
    }

    private String feedUrl(String label) {
        return info.baseUrl + "/feeds/posts/default/-/" + pathSegment(label) + "?alt=json";
    }

    @Override
    public MangaPage popular(int page) throws IOException {
        Element doc = fetchDoc(info.baseUrl);
        List<Manga> out = new ArrayList<Manga>();
        Set<String> seen = new LinkedHashSet<String>();
        for (Element el : doc.select(info.cfg("popularMangaSelector",
                "div.PopularPosts div.grid > figure, div.PopularPosts article"))) {
            Element a = el.selectFirst(info.cfg("popularMangaSelectorUrl",
                "figcaption > a, h3.post-title a, .post-title a, a"));
            if (a == null) continue;
            Manga m = newManga();
            m.url = a.absUrl("href");
            Element titleEl = el.selectFirst(info.cfg("popularMangaSelectorTitle", "h3"));
            m.title = titleEl != null ? titleEl.text() : a.text();
            if (m.url.isEmpty() || m.title.isEmpty() || !seen.add(m.url)) continue;
            m.thumbnailUrl = thumbnailFrom(el);
            out.add(m);
        }
        return new MangaPage(out, false);
    }

    @Override
    public MangaPage latest(int page) throws IOException {
        return feedListing(feedUrl(mangaCategory()) + "&orderby=published", page);
    }

    @Override
    public MangaPage search(String query, int page) throws IOException {
        String url = feedUrl(mangaCategory());
        if (!query.isEmpty()) {
            url += "&q=" + Http.urlEncode("label:" + mangaCategory() + " " + query);
        }
        return feedListing(url, page);
    }

    private MangaPage feedListing(String url, int page) throws IOException {
        String full = url + "&max-results=" + (MANGA_PER_PAGE + 1)
            + "&start-index=" + (MANGA_PER_PAGE * (page - 1) + 1);
        List<Json> entries = Json.parse(fetchString(full)).path("feed", "entry").array();

        List<Manga> out = new ArrayList<Manga>();
        for (Json e : entries) {
            if (!hasCategory(e, mangaCategory()) || hasCategory(e, "Anime")) continue;
            Manga m = newManga();
            m.title = e.path("title", "$t").str();
            m.url = alternateLink(e);
            if (m.title.isEmpty() || m.url.isEmpty()) continue;
            m.thumbnailUrl = thumbnailOf(e);
            out.add(m);
        }

        boolean hasNext = out.size() == MANGA_PER_PAGE + 1;
        if (hasNext) out.remove(out.size() - 1);
        return new MangaPage(out, hasNext);
    }

    private static boolean hasCategory(Json entry, String term) {
        for (Json c : entry.get("category").array()) {
            if (term.equals(c.get("term").str())) return true;
        }
        return false;
    }

    private static String alternateLink(Json entry) {
        for (Json l : entry.get("link").array()) {
            if ("alternate".equals(l.get("rel").str())) return l.get("href").str();
        }
        return "";
    }

    private static String thumbnailOf(Json entry) {
        String url = entry.path("media$thumbnail", "url").str();
        if (!url.isEmpty()) {
            url = THUMB_SIZE_PATH.matcher(url).replaceAll("/w600/");
            return THUMB_SIZE_SUFFIX.matcher(url).replaceAll("=w600");
        }
        String content = entry.path("content", "$t").str();
        if (content.isEmpty()) return "";
        Element img = HtmlParser.parse(content).selectFirst("img");
        return img == null ? "" : img.attr("src");
    }

    private static String thumbnailFrom(Element el) {
        Element img = el.selectFirst("img");
        if (img != null) {
            String u = imageFrom(img);
            if (!u.isEmpty()) return u;
        }
        String style = el.attr("style");
        int open = style.indexOf('(');
        int close = style.indexOf(')', open + 1);
        if (open < 0 || close < 0) return "";
        String url = style.substring(open + 1, close).trim();
        if (url.length() >= 2 && (url.charAt(0) == '"' || url.charAt(0) == '\'')) {
            url = url.substring(1, url.length() - 1);
        }
        return url;
    }

    @Override
    public Manga details(Manga manga) throws IOException {
        Element doc = fetchDoc(manga.url);
        Element box = doc.selectFirst(info.cfg("seriesDetailsSelector", ".grid.gtc-235fr"));
        if (box == null) box = doc;

        Manga m = newManga();
        m.url = manga.url;
        m.title = manga.title;
        m.thumbnailUrl = imageFrom(box.selectFirst("img"));

        StringBuilder desc = new StringBuilder(textOf(box.selectFirst("#synopsis")));
        String alt = textOf(box.selectFirst("header > p"));
        if (!alt.isEmpty()) m.altTitle = alt;
        m.description = desc.toString().trim();

        for (Element g : box.select("div.mt-15 > a[rel=tag]")) {
            String t = g.text().trim();
            if (!t.isEmpty() && !m.genres.contains(t)) m.genres.add(t);
        }

        m.author = textOf(box.selectFirst("span#author"));
        m.artist = textOf(box.selectFirst("span#artist"));
        m.status = Manga.Status.fromTurkish(textOf(box.selectFirst("span[data-status]")));

        for (Element row : box.select(".y6x11p")) {
            String label = row.ownText().trim();
            if (label.isEmpty()) label = textOf(row.selectFirst("strong"));
            String value = textOf(row.selectFirst("span.dt"));
            if (label.isEmpty() || value.isEmpty()) continue;
            if (containsAny(label, STATUS_LABELS)) m.status = Manga.Status.fromTurkish(value);
            else if (containsAny(label, AUTHOR_LABELS)) m.author = value;
            else if (containsAny(label, ARTIST_LABELS)) m.artist = value;
        }
        return m;
    }

    private static boolean containsAny(String haystack, List<String> needles) {
        for (String n : needles) {
            if (haystack.contains(n)) return true;
        }
        return false;
    }

    @Override
    public List<Chapter> chapters(Manga manga) throws IOException {
        Element doc = fetchDoc(manga.url);
        String feed = chapterFeedUrl(doc);
        if (feed.isEmpty()) return new ArrayList<Chapter>();

        List<Json> all = new ArrayList<Json>();
        for (int startIndex = 1; startIndex < 20000; ) {
            String url = feed + (feed.contains("?") ? "&" : "?")
                + "start-index=" + startIndex + "&max-results=" + CHAPTERS_PER_REQUEST;
            List<Json> entries = Json.parse(fetchString(url)).path("feed", "entry").array();
            if (entries.isEmpty()) break;
            all.addAll(entries);
            startIndex += entries.size();
            if (entries.size() < CHAPTERS_PER_REQUEST) break;
        }

        boolean labelMatches = false;
        for (Json e : all) {
            if (hasCategory(e, chapterCategory())) {
                labelMatches = true;
                break;
            }
        }

        boolean preferUpdated = info.flag("preferChapterUpdatedDate", false);
        List<Chapter> out = new ArrayList<Chapter>();
        Set<String> seen = new LinkedHashSet<String>();
        for (Json e : all) {
            boolean keep = labelMatches ? hasCategory(e, chapterCategory())
                : !hasCategory(e, mangaCategory());
            if (!keep) continue;
            String href = alternateLink(e);
            if (href.isEmpty() || !seen.add(href)) continue;

            Chapter c = new Chapter();
            c.url = href;
            c.name = e.path("title", "$t").str();
            String published = e.path("published", "$t").str().trim();
            String updated = e.path("updated", "$t").str().trim();
            String raw = preferUpdated
                ? (updated.isEmpty() ? published : updated)
                : (published.isEmpty() ? updated : published);
            c.dateUploaded = Dates.parse(raw, info.cfg("dateFormat", "yyyy-MM-dd"), "");
            c.number = Chapter.parseNumber(c.name, href);
            out.add(c);
        }
        return out;
    }

    private String chapterFeedUrl(Element doc) {
        if (info.flag("useOldChapterFeed", false)) {
            String old = oldChapterFeedUrl(doc);
            if (!old.isEmpty()) return old;
        }

        Element script = doc.selectFirst(info.cfg("scriptSelector", "#clwd > script"));
        if (script != null) {
            Matcher m = FEED_CALL.matcher(script.html());

            if (m.find()) return feedUrl(m.group(1));
        }
        String old = oldChapterFeedUrl(doc);
        if (!old.isEmpty()) return old;

        Element latest = doc.selectFirst("#latest > script");
        if (latest != null) {
            Matcher m = FEED_LABEL.matcher(latest.html());
            if (m.find()) return feedUrl(m.group(1));
        }
        return "";
    }

    private static String pathSegment(String s) {
        return Http.urlEncode(s).replace("+", "%20");
    }

    private String oldChapterFeedUrl(Element doc) {
        Element script = doc.selectFirst("#myUL > script");
        if (script == null) return "";
        Matcher m = OLD_FEED_PATH.matcher(script.attr("src"));
        return m.find() ? absolute(m.group(1)) + "?alt=json" : "";
    }

    @Override
    public List<String> pages(Manga manga, Chapter chapter) throws IOException {
        Element doc = fetchDoc(chapter.url);
        List<String> out = new ArrayList<String>();
        for (Element box : doc.select(info.cfg("pageListSelector", "div.check-box div.separator"))) {
            Element container = box;
            String imgSelector = "img[src]";
            if ("script".equals(box.tagName())) {
                String embedded = templateLiteral(box.html(), info.cfg("scriptContentVar", "content"));
                if (embedded.isEmpty()) continue;
                container = HtmlParser.parse(embedded, chapter.url);
                imgSelector = "a img[src]";
            }
            for (Element img : container.select(imgSelector)) {
                String u = imageFrom(img);
                if (!u.isEmpty()) out.add(u);
            }
        }
        return out;
    }

    private static String templateLiteral(String script, String varName) {
        Matcher m = Pattern.compile("const\\s+" + Pattern.quote(varName) + "\\s*=\\s*`(.*?)`", Pattern.DOTALL)
            .matcher(script);
        return m.find() ? m.group(1) : "";
    }
}
