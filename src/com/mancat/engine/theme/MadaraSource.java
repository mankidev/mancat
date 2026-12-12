package com.mancat.engine.theme;

import com.mancat.engine.html.Element;
import com.mancat.engine.html.HtmlParser;
import com.mancat.engine.net.Base64Util;
import com.mancat.engine.net.Http;
import com.mancat.engine.net.Json;
import com.mancat.engine.source.Chapter;
import com.mancat.engine.source.Manga;
import com.mancat.engine.source.SourceException;
import com.mancat.engine.source.SourceInfo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MadaraSource extends BaseSource {
    private static final String LOAD_MORE_AUTO = "AutoDetect";
    private static final String LOAD_MORE_ALWAYS = "Always";

    private Boolean loadMoreDetected;

    public MadaraSource(SourceInfo info) {
        super(info);
    }

    protected String mangaSubString() {
        return info.cfg("mangaSubString", "manga");
    }

    protected boolean filterNonMangaItems() {
        return info.flag("filterNonMangaItems", true);
    }

    protected String mangaEntrySelector() {
        return filterNonMangaItems() ? ".manga" : "";
    }

    protected boolean useLoadMore() {
        String mode = info.cfg("useLoadMoreRequest", LOAD_MORE_AUTO);
        if (mode.equals(LOAD_MORE_ALWAYS)) return true;
        if (mode.equals("Never")) return false;
        return loadMoreDetected != null && loadMoreDetected;
    }

    protected String popularSelector() {
        return info.cfg("popularMangaSelector",
            "div.page-item-detail" + mangaEntrySelector() + ", .manga__item");
    }

    protected String searchSelector() {
        return info.cfg("searchMangaSelector", "div.c-tabs-item__content, .manga__item");
    }

    protected String nextPageSelector() {
        return useLoadMore()
            ? "body:not(:has(.no-posts))"
            : "div.nav-previous, nav.navigation-ajax, a.nextpostslink";
    }

    private String pagePath(int page) {
        return page <= 1 ? "" : "page/" + page + "/";
    }

    @Override
    public MangaPage popular(int page) throws IOException {
        if (useLoadMore()) return loadMore(page, true);
        String url = info.baseUrl + "/" + mangaSubString() + "/" + pagePath(page) + "?m_orderby=views";
        return listing(fetchDoc(url), popularSelector());
    }

    @Override
    public MangaPage latest(int page) throws IOException {
        if (useLoadMore()) return loadMore(page, false);
        String url = info.baseUrl + "/" + mangaSubString() + "/" + pagePath(page) + "?m_orderby=latest";
        return listing(fetchDoc(url), popularSelector());
    }

    @Override
    public MangaPage search(String query, int page) throws IOException {
        String url = info.baseUrl + "/" + pagePath(page)
            + "?s=" + Http.urlEncode(query) + "&post_type=wp-manga";
        return listing(fetchDoc(url), searchSelector());
    }

    @Override
    public List<Manga> related(Manga manga) throws IOException {
        Element doc = fetchDoc(manga.url);
        Element genre = doc.selectFirst(info.cfg("mangaDetailsSelectorGenre",
            "div.genres-content a"));
        String url = genre == null ? "" : genre.absUrl("href");
        if (url.isEmpty()) return new ArrayList<Manga>();
        return excluding(listing(fetchDoc(url), popularSelector()).items, manga.url, 12);
    }

    private MangaPage listing(Element doc, String selector) {
        detectLoadMore(doc);
        List<Manga> out = new ArrayList<Manga>();
        Set<String> seen = new LinkedHashSet<String>();
        for (Element el : doc.select(selector)) {
            Manga m = fromListElement(el);
            if (m != null && seen.add(m.url)) out.add(m);
        }
        boolean hasNext = doc.selectFirst(nextPageSelector()) != null;
        return new MangaPage(out, hasNext);
    }

    private void detectLoadMore(Element doc) {
        if (loadMoreDetected == null && info.cfg("useLoadMoreRequest", LOAD_MORE_AUTO).equals(LOAD_MORE_AUTO)) {
            loadMoreDetected = doc.selectFirst("nav.navigation-ajax") != null;
        }
    }

    protected Manga fromListElement(Element el) {
        Element link = el.selectFirst(info.cfg("mangaUrlSelector", "div.post-title a"));
        if (link == null) link = el.selectFirst("a[href]");
        if (link == null) return null;
        Manga m = newManga();
        m.url = link.absUrl("href");
        m.title = link.ownText().isEmpty() ? link.text() : link.ownText();
        if (m.url.isEmpty() || m.title.isEmpty()) return null;
        m.thumbnailUrl = imageFrom(el.selectFirst("img"));

        Element newest = el.selectFirst("div.list-chapter div.chapter-item, div.list-chapter li");
        if (newest != null) {
            Element name = newest.selectFirst("span.chapter a, a.btn-link");
            if (name != null) m.latestChapter = name.text();
            m.updatedAt = chapterDate(newest, "span.post-on, span.chapter-release-date",
                info.cfg("dateFormat", ""), info.cfg("dateLocale", ""));
        }
        return m;
    }

    private MangaPage loadMore(int page, boolean popular) throws IOException {
        Map<String, String> form = new LinkedHashMap<String, String>();
        form.put("action", "madara_load_more");
        form.put("page", String.valueOf(page - 1));
        form.put("template", "madara-core/content/content-archive");
        form.put("vars[orderby]", "meta_value_num");
        form.put("vars[paged]", "1");
        if (filterNonMangaItems()) {
            form.put("vars[meta_query][0][key]", "_wp_manga_chapter_type");
            form.put("vars[meta_query][0][value]", "manga");
        }
        form.put("vars[post_type]", "wp-manga");
        form.put("vars[post_status]", "publish");
        form.put("vars[meta_key]", popular ? "_wp_manga_views" : "_latest_update");
        form.put("vars[order]", "desc");
        form.put("vars[sidebar]", "right");
        form.put("vars[manga_archives_item_layout]", "big_thumbnail");

        Element doc = postDoc(info.baseUrl + "/wp-admin/admin-ajax.php", form, null);
        List<Manga> out = new ArrayList<Manga>();
        Set<String> seen = new LinkedHashSet<String>();
        for (Element el : doc.select(popularSelector())) {
            Manga m = fromListElement(el);
            if (m != null && seen.add(m.url)) out.add(m);
        }
        return new MangaPage(out, !out.isEmpty());
    }

    @Override
    public Manga details(Manga manga) throws IOException {
        Element doc = fetchDoc(manga.url);
        Manga m = newManga();
        m.url = manga.url;

        Element title = doc.selectFirst(info.cfg("mangaDetailsSelectorTitle",
            "div.post-title h3, div.post-title h1, #manga-title > h1"));
        if (title != null) m.title = title.ownText().isEmpty() ? title.text() : title.ownText();

        m.author = joinText(doc, info.cfg("mangaDetailsSelectorAuthor",
            "div.author-content > a, div.manga-authors > a"));
        m.artist = joinText(doc, info.cfg("mangaDetailsSelectorArtist", "div.artist-content > a"));

        Element thumb = doc.selectFirst(info.cfg("mangaDetailsSelectorThumbnail", "div.summary_image img"));
        m.thumbnailUrl = imageFrom(thumb);

        m.description = description(doc);

        List<Element> statuses = doc.select(info.cfg("mangaDetailsSelectorStatus",
            "div.summary-content, div.summary-heading:contains(Durum) + div, div.summary-heading:contains(Status) + div"));
        if (!statuses.isEmpty()) {
            m.status = Manga.Status.fromTurkish(statuses.get(statuses.size() - 1).text());
        }

        Set<String> genres = new LinkedHashSet<String>();
        for (Element g : doc.select(info.cfg("mangaDetailsSelectorGenre", "div.genres-content a"))) {
            String t = g.text().trim();
            if (!t.isEmpty() && notUpdating(t)) genres.add(t);
        }
        Element type = doc.selectFirst(info.cfg("seriesTypeSelector",
            ".post-content_item:contains(Tür) .summary-content, .post-content_item:contains(Type) .summary-content"));
        if (type != null) {
            String t = type.ownText().trim();
            if (!t.isEmpty() && !t.equals("-") && notUpdating(t)) genres.add(t);
        }
        m.genres.addAll(genres);

        Element alt = doc.selectFirst(info.cfg("altNameSelector",
            ".post-content_item:contains(Alternatif) .summary-content, .post-content_item:contains(Alt) .summary-content"));
        if (alt != null) {
            String a = alt.ownText().trim();
            if (!a.isEmpty() && notUpdating(a)) {
                m.altTitle = a;
            }
        }
        return m;
    }

    private String description(Element doc) {
        Element block = doc.selectFirst(info.cfg("mangaDetailsSelectorDescription",
            "div.description-summary div.summary__content, "
          + "div.summary_content div.post-content_item > h5 + div, "
          + "div.summary_content div.manga-excerpt"));
        if (block == null) return "";
        List<Element> paragraphs = block.select("p");
        if (paragraphs.isEmpty()) return block.wholeText();
        StringBuilder sb = new StringBuilder();
        for (Element p : paragraphs) {
            String t = p.wholeText().trim();
            if (t.isEmpty()) continue;
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(t);
        }
        return sb.toString();
    }

    private static String joinText(Element doc, String selector) {
        StringBuilder sb = new StringBuilder();
        for (Element e : doc.select(selector)) {
            String t = e.text().trim();
            if (t.isEmpty() || !notUpdating(t)) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(t);
        }
        return sb.toString();
    }

    private static boolean notUpdating(String s) {
        String l = s.toLowerCase();
        return !l.contains("updating") && !l.contains("güncelleniyor") && !l.contains("guncelleniyor");
    }

    private static final Map<String, String> ROUTE = new java.util.concurrent.ConcurrentHashMap<String, String>();

    private static final java.util.concurrent.ExecutorService AHEAD = java.util.concurrent.Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "madara-ahead");
        t.setDaemon(true);
        return t;
    });

    @Override
    public List<Chapter> chapters(Manga manga) throws IOException {
        String selector = info.cfg("chapterListSelector", "li.wp-manga-chapter");
        String known = ROUTE.get(info.id);
        boolean guess = info.flag("useNewChapterEndpoint", false) || !"inline".equals(known) && !"old".equals(known);
        String base = manga.url.endsWith("/") ? manga.url.substring(0, manga.url.length() - 1) : manga.url;
        java.util.concurrent.Future<Element> ahead = guess
            ? AHEAD.submit(() -> postDoc(base + "/ajax/chapters", new LinkedHashMap<String, String>(), null)) : null;
        Element doc;
        try {
            doc = fetchDoc(manga.url);
        } catch (IOException e) {
            if (ahead != null) ahead.cancel(true);
            throw e;
        }
        List<Element> elements = doc.select(selector);
        if (!elements.isEmpty()) {
            ROUTE.put(info.id, "inline");
            if (ahead != null) ahead.cancel(true);
        }

        if (elements.isEmpty()) {
            Element holder = doc.selectFirst("div[id^=manga-chapters-holder]");
            if (ahead != null) {
                try {
                    Element got = ahead.get();
                    List<Element> found = got == null ? null : got.select(selector);
                    if (found != null && !found.isEmpty()) {
                        elements = found;
                        ROUTE.put(info.id, "new");
                    }
                } catch (Exception ignored) {
                }
            }
            if (elements.isEmpty() && holder != null) {
                Element ajax = fetchChaptersAjax(manga.url, holder.attr("data-id"), ahead != null);
                if (ajax != null) {
                    elements = ajax.select(selector);
                    if (!elements.isEmpty() && ahead != null) ROUTE.put(info.id, "old");
                }
            }
        }
        if (elements.isEmpty()) {
            List<Chapter> cards = cards(doc, info.cfg("chapterUrlSuffix", "?style=list"));
            if (!cards.isEmpty()) return cards;
        }
        if (elements.isEmpty() && isLoginWalled(doc)) {
            throw SourceException.loginRequired(manga.url);
        }

        String urlSelector = info.cfg("chapterUrlSelector", "a");
        String nameSelector = info.cfg("chapterNameSelector", "");
        String suffix = info.cfg("chapterUrlSuffix", "?style=list");
        String dateSelector = info.cfg("chapterDateSelector", "span.chapter-release-date");
        String datePattern = info.cfg("dateFormat", "");
        String dateLocale = info.cfg("dateLocale", "");

        List<Chapter> out = new ArrayList<Chapter>();
        Set<String> seen = new LinkedHashSet<String>();
        for (Element el : elements) {
            Element link = el.selectFirst(urlSelector);

            if (link == null && el.is(urlSelector)) link = el;
            if (link == null) continue;
            String href = link.absUrl("href");
            if (href.isEmpty()) continue;
            int paged = href.indexOf("?style=paged");
            if (paged >= 0) href = href.substring(0, paged);
            if (!suffix.isEmpty() && !href.endsWith(suffix)) href = href + suffix;
            if (!seen.add(href)) continue;

            Chapter c = new Chapter();
            c.url = href;
            Element named = nameSelector.isEmpty() ? null : el.selectFirst(nameSelector);
            c.name = named != null ? named.text() : link.text();
            c.dateUploaded = chapterDate(el, dateSelector, datePattern, dateLocale);
            c.number = Chapter.parseNumber(c.name, href);
            out.add(c);
        }
        return out;
    }

    private List<Chapter> cards(Element doc, String suffix) {
        List<Chapter> out = new ArrayList<Chapter>();
        Set<String> seen = new LinkedHashSet<String>();
        for (Element el : doc.select("div[data-href][data-index]")) {
            String href = el.absUrl("data-href");
            if (href.isEmpty()) continue;
            if (!suffix.isEmpty() && !href.endsWith(suffix)) href = href + suffix;
            if (!seen.add(href)) continue;
            Chapter c = new Chapter();
            c.url = href;
            Element named = el.selectFirst(".chap-name");
            c.name = named != null ? named.text() : el.attr("data-title");
            long t = 0;
            try {
                t = Long.parseLong(el.attr("data-time").trim()) * 1000L;
            } catch (NumberFormatException ignored) {
            }
            c.dateUploaded = t;
            c.number = Chapter.parseNumber(c.name, href);
            out.add(c);
        }
        return out;
    }

    private long chapterDate(Element el, String dateSelector, String pattern, String localeTag) {
        Element img = el.selectFirst("img:not(.thumb)");
        if (img != null && !img.attr("alt").isEmpty()) {
            long t = Dates.parse(img.attr("alt"), pattern, localeTag);
            if (t > 0) return t;
        }
        Element titled = el.selectFirst("span a[title]");
        if (titled != null) {
            long t = Dates.parse(titled.attr("title"), pattern, localeTag);
            if (t > 0) return t;
        }
        Element d = el.selectFirst(dateSelector);
        return d == null ? 0 : Dates.parse(d.text(), pattern, localeTag);
    }

    private Element fetchChaptersAjax(String mangaUrl, String mangaId, boolean newTried) {
        String base = mangaUrl.endsWith("/") ? mangaUrl.substring(0, mangaUrl.length() - 1) : mangaUrl;
        boolean useNew = info.flag("useNewChapterEndpoint", false);
        if (!useNew && mangaId != null && !mangaId.isEmpty()) {
            Map<String, String> form = new LinkedHashMap<String, String>();
            form.put("action", "manga_get_chapters");
            form.put("manga", mangaId);
            try {
                return postDoc(info.baseUrl + "/wp-admin/admin-ajax.php", form, null);
            } catch (IOException e) {
            }
        }
        if (newTried) return null;
        try {
            return postDoc(base + "/ajax/chapters", new LinkedHashMap<String, String>(), null);
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean isLoginWalled(Element doc) {
        return doc.selectFirst(".content-blocked, .login-required, .c-user_area .login-link") != null;
    }

    @Override
    public List<String> pages(Manga manga, Chapter chapter) throws IOException {
        Element doc = fetchDoc(chapter.url);
        List<String> protectedPages = decodeChapterProtector(doc);
        if (protectedPages != null) return protectedPages;

        List<String> out = new ArrayList<String>();
        String selector = info.cfg("pageListParseSelector",
            "div.page-break, li.blocks-gallery-item, "
          + ".reading-content .text-left:not(:has(.blocks-gallery-item)) img");
        for (Element el : doc.select(selector)) {
            Element img = el.tagName().equals("img") ? el : el.selectFirst("img");
            String url = imageFrom(img);
            if (!url.isEmpty()) out.add(url);
        }
        if (out.isEmpty()) {
            Element stream = doc.selectFirst("div.asura-stream-images");
            if (stream != null) for (Element img : stream.select("img")) {
                String url = imageFrom(img);
                if (!url.isEmpty() && !out.contains(url)) out.add(url);
            }
        }
        if (out.isEmpty() && isLoginWalled(doc)) {
            throw SourceException.loginRequired(chapter.url);
        }
        return out;
    }

    private List<String> decodeChapterProtector(Element doc) {
        Element node = doc.selectFirst(info.cfg("chapterProtectorSelector", "#chapter-protector-data"));
        if (node == null) return null;

        String script = node.attr("src");
        String prefix = "data:text/javascript;base64,";
        if (script.startsWith(prefix)) {
            script = new String(Base64Util.decode(script.substring(prefix.length())), com.mancat.engine.net.Charsets.UTF_8);
        } else {
            script = node.html();
        }

        String password = between(script, "wpmangaprotectornonce='", "';");
        String dataJson = between(script, "chapter_data='", "';").replace("\\/", "/");
        if (password.isEmpty() || dataJson.isEmpty()) return null;

        Json data = Json.parse(dataJson);
        byte[] ciphertext = Base64Util.decode(data.get("ct").str());
        byte[] salt = CryptoAES.hexToBytes(data.get("s").str());
        if (ciphertext.length == 0) return null;

        String decrypted = CryptoAES.decrypt(ciphertext, salt, password);
        if (decrypted.isEmpty()) return null;

        Json inner = Json.parse(decrypted);
        Json array = inner.isArray() ? inner : Json.parse(inner.str());
        List<String> out = new ArrayList<String>();
        for (Json item : array.array()) {
            String u = item.str().trim();
            if (!u.isEmpty()) out.add(u);
        }
        return out.isEmpty() ? null : out;
    }

    private static String between(String s, String start, String end) {
        int a = s.indexOf(start);
        if (a < 0) return "";
        a += start.length();
        int b = s.indexOf(end, a);
        return b < 0 ? "" : s.substring(a, b);
    }
}
