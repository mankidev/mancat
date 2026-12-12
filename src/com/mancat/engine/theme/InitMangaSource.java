package com.mancat.engine.theme;

import com.mancat.engine.html.Element;
import com.mancat.engine.html.HtmlParser;
import com.mancat.engine.html.Node;
import com.mancat.engine.net.Base64Util;
import com.mancat.engine.net.Charsets;
import com.mancat.engine.net.Http;
import com.mancat.engine.net.Json;
import com.mancat.engine.source.Chapter;
import com.mancat.engine.source.Manga;
import com.mancat.engine.source.SourceInfo;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class InitMangaSource extends BaseSource {
    private static final Pattern ENCRYPTED_CHAPTER =

        Pattern.compile("var\\s+InitMangaEncryptedChapter\\s*=\\s*(\\{.*?\\})\\s*(?:;|$)", Pattern.DOTALL);
    private static final Pattern KEY_IN_SCRIPT =
        Pattern.compile("[\"']?decryption_key[\"']?\\s*[:=]\\s*[\"']([^\"']+)[\"']");
    private static final Pattern KEY_IN_HTML = Pattern.compile(
        "InitMangaData[\\s\\S]*?decryption_key[\"']?\\s*[:=]\\s*[\"']([^\"']+)[\"']");

    private static final Set<String> NON_RENDERED =
        new HashSet<String>(Arrays.asList("script", "style", "noscript"));

    private static final String ENTRY_SELECTOR =
        "div.manga-item-grid > div.uk-panel.uk-position-relative, "
      + "div.manga-item-grid > div.uk-panel:not(.manga-item-ranking):not(.user-item-info), "
      + "div.uk-panel.uk-position-relative, "
      + "div.uk-panel:not(.manga-item-ranking):not(.user-item-info)";

    private static final String NEXT_PAGE_SELECTOR =
        "head link[rel=next], link[rel=next], "
      + "ul.uk-pagination li:not(.uk-disabled) a[aria-label=\"Sonraki sayfa\"], "
      + "ul.uk-pagination li:not(.uk-disabled) a[aria-label=\"Next page\"], "
      + "ul.uk-pagination li#next-link:not(.uk-disabled) a, "
      + "a:contains(Sonraki sayfa), a:contains(Next page), a.next";

    public InitMangaSource(SourceInfo info) {
        super(info);
    }

    private String dir() {
        return info.cfg("mangaUrlDirectory", "seri");
    }

    @Override
    public MangaPage popular(int page) throws IOException {
        return listing(info.cfg("popularUrlSlug", dir()), page);
    }

    @Override
    public MangaPage latest(int page) throws IOException {
        return listing(info.cfg("latestUrlSlug", "son-guncellemeler"), page);
    }

    private MangaPage listing(String slug, int page) throws IOException {
        String url = info.baseUrl + "/" + slug + "/" + (page == 1 ? "" : "page/" + page + "/");
        Element doc = fetchDoc(url);
        List<Manga> out = new ArrayList<Manga>();
        Set<String> seen = new LinkedHashSet<String>();
        for (Element el : doc.select(ENTRY_SELECTOR)) {
            Manga m = fromElement(el);
            if (m != null && seen.add(m.url)) out.add(m);
        }
        return new MangaPage(out, doc.selectFirst(NEXT_PAGE_SELECTOR) != null);
    }

    private Manga fromElement(Element el) {
        Element link = el.selectFirst(
            "h3 a, h2.manga-card-title a, a.uk-link-heading, div.uk-overflow-hidden a");
        if (link == null) link = el.selectFirst("a");
        if (link == null) return null;

        Manga m = newManga();
        m.url = link.absUrl("href");
        Element title = el.selectFirst("h3, h2.manga-card-title, a.uk-link-heading");

        m.title = title != null ? title.text() : textWithout(el, "span, small");
        if (m.url.isEmpty() || m.title.isEmpty()) return null;
        m.thumbnailUrl = imageFrom(el.selectFirst("img"));

        Element newest = el.selectFirst("div.manga-chapter-list a.manga-chapter-btn");
        if (newest != null) {
            m.latestChapter = textOf(newest.selectFirst("span.chapter-title"));
            m.updatedAt = Dates.parse(textOf(newest.selectFirst("span.chapter-meta")),
                info.cfg("dateFormat", ""), info.cfg("dateLocale", ""));
        }
        return m;
    }

    private static String textWithout(Element el, String selector) {
        if (el == null) return "";
        StringBuilder sb = new StringBuilder();
        collectText(el, selector, sb);
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    private static void collectText(Element el, String selector, StringBuilder sb) {
        for (Node n : el.childNodes()) {
            if (n instanceof Element) {
                Element child = (Element) n;
                if (!child.is(selector) && !NON_RENDERED.contains(child.tagName())) {
                    collectText(child, selector, sb);
                    sb.append(' ');
                }
            } else {
                sb.append(n.text());
            }
        }
    }

    @Override
    public MangaPage search(String query, int page) throws IOException {
        String url = info.baseUrl + "/wp-json/initlise/v1/search?term="
            + Http.urlEncode(query) + "&page=" + page;
        String body = fetchString(url).trim();

        if (body.startsWith("<")) {
            Element doc = parse(body, url);
            List<Manga> out = new ArrayList<Manga>();
            for (Element el : doc.select(ENTRY_SELECTOR)) {
                Manga m = fromElement(el);
                if (m != null) out.add(m);
            }
            return new MangaPage(out, false);
        }

        List<Manga> out = new ArrayList<Manga>();
        for (Json item : Json.parse(body).array()) {
            Manga m = newManga();
            m.title = stripTags(item.get("title").str());
            String slug = item.get("slug").str();
            m.url = item.get("url").exists() ? absolute(item.get("url").str())
                : info.baseUrl + "/" + dir() + "/" + slug + "/";
            String thumb = item.get("thumb").str(
                item.get("thumbnail").str(item.get("image").str()));

            m.thumbnailUrl = absolute(thumb.replaceAll("-\\d+x\\d+(\\.[a-zA-Z]+)$", "$1"));
            if (!m.title.isEmpty()) out.add(m);
        }
        return new MangaPage(out, false);
    }

    private static String stripTags(String s) {
        if (s.indexOf('<') < 0) return s;
        return HtmlParser.unescape(s.replaceAll("<[^>]*>", "")).replaceAll("\\s+", " ").trim();
    }

    @Override
    public Manga details(Manga manga) throws IOException {
        Element doc = fetchDoc(manga.url);
        Manga m = newManga();
        m.url = manga.url;

        Element h1 = doc.selectFirst("h1");
        m.title = h1 != null ? h1.text() : textOf(doc.selectFirst("h2.uk-h3"));

        m.description = textWithout(doc.selectFirst("div#manga-description"), "a, span");
        String altName = textOf(doc.selectFirst("span#comic-othername"));
        if (!altName.isEmpty()) m.altTitle = altName;

        for (Element g : doc.select("div.uk-flex.uk-flex-nowrap.uk-flex-left.uk-grid-small.uk-grid "
                + "span.uk-label-contest")) {
            addGenre(m, g.text());
        }
        if (m.genres.isEmpty()) {
            for (Element g : doc.select("div#genre-tags a")) addGenre(m, g.text());
        }

        m.author = labelled(doc, "Yazar", "Çizer");
        m.artist = labelled(doc, "Çizer", "Durum");

        Element st = doc.selectFirst(
            "span#manga-status, div.manga-status-ribbons span.manga-status-ribbon__text");
        String statusText = st != null ? st.text() : after(text(doc, "div.manga-info-details:contains(Durum)"), "Durum:");
        m.status = Manga.Status.fromTurkish(statusText);

        m.thumbnailUrl = imageFrom(doc.selectFirst(
            "div.story-cover-wrap img, div.single-thumb img, a.story-cover img"));
        return m;
    }

    @Override
    public List<Manga> related(Manga manga) throws IOException {
        Element doc = fetchDoc(manga.url);
        Element holder = doc.selectFirst("[data-manga-id]");
        String id = holder == null ? "" : holder.attr("data-manga-id");
        if (id.isEmpty()) return new ArrayList<Manga>();

        String url = info.baseUrl + "/wp-json/initmanga/v1/explore/" + Http.urlEncode(id);
        String html = Json.parse(fetchString(url)).get("html").str();
        if (html.isEmpty()) return new ArrayList<Manga>();

        List<Manga> out = new ArrayList<Manga>();
        for (Element el : parse(html, url).select(ENTRY_SELECTOR)) {
            Manga m = fromElement(el);
            if (m != null) out.add(m);
        }
        return excluding(out, manga.url, 12);
    }

    private static void addGenre(Manga m, String raw) {
        String t = raw.trim();
        if (t.startsWith("#")) t = t.substring(1).trim();
        if (!t.isEmpty() && !m.genres.contains(t)) m.genres.add(t);
    }

    private static String labelled(Element doc, String label, String nextLabel) {
        String linked = text(doc, "div.manga-info-details:contains(" + label + ") a");
        if (!linked.isEmpty()) return linked;
        String all = text(doc, "div.manga-info-details:contains(" + label + ")");
        return before(after(all, label + ":"), nextLabel + ":").trim();
    }

    private static String text(Element doc, String selector) {
        StringBuilder sb = new StringBuilder();
        for (Element e : doc.select(selector)) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(e.text());
        }
        return sb.toString();
    }

    private static String after(String s, String marker) {
        int i = s.indexOf(marker);
        return i < 0 ? s : s.substring(i + marker.length());
    }

    private static String before(String s, String marker) {
        int i = s.indexOf(marker);
        return i < 0 ? s : s.substring(0, i);
    }

    private static final Pattern PAGE_LINK = Pattern.compile("^(.*/page/)(\\d+)(/[^?#]*)?([?#].*)?$");

    private static final java.util.concurrent.ExecutorService PAGES = java.util.concurrent.Executors.newFixedThreadPool(6, r -> {
        Thread t = new Thread(r, "initmanga-pages");
        t.setDaemon(true);
        return t;
    });

    @Override
    public List<Chapter> chapters(Manga manga) throws IOException {
        List<Chapter> out = new ArrayList<Chapter>();
        Set<String> seen = new LinkedHashSet<String>();
        Set<String> visited = new LinkedHashSet<String>();
        String url = manga.url;
        visited.add(url);
        Element doc = fetchDoc(url);
        boolean added = readChapters(doc, out, seen);
        if (!added) return out;

        String prefix = null;
        String suffix = "";
        int last = 1;
        for (Element a : doc.select("ul.uk-pagination a[href]")) {
            Matcher m = PAGE_LINK.matcher(a.absUrl("href"));
            if (!m.matches()) continue;
            int n = Integer.parseInt(m.group(2));
            if (n > last && n <= 50) {
                last = n;
                prefix = m.group(1);
                suffix = (m.group(3) == null ? "" : m.group(3)) + (m.group(4) == null ? "" : m.group(4));
            }
        }
        if (prefix != null && last >= 2) {
            List<java.util.concurrent.Future<Element>> jobs = new ArrayList<java.util.concurrent.Future<Element>>();
            for (int n = 2; n <= last; n++) {
                String pageUrl = prefix + n + suffix;
                visited.add(pageUrl);
                jobs.add(PAGES.submit(() -> fetchDoc(pageUrl)));
            }
            for (java.util.concurrent.Future<Element> f : jobs) {
                try {
                    doc = f.get();
                } catch (java.util.concurrent.ExecutionException e) {
                    for (java.util.concurrent.Future<Element> x : jobs) x.cancel(true);
                    Throwable c = e.getCause();
                    if (c instanceof IOException) throw (IOException) c;
                    throw new IOException(c);
                } catch (InterruptedException e) {
                    for (java.util.concurrent.Future<Element> x : jobs) x.cancel(true);
                    Thread.currentThread().interrupt();
                    throw new IOException("interrupted");
                }
                added = readChapters(doc, out, seen);
            }
        }

        for (int page = visited.size(); page <= 50 && added; page++) {
            Element next = doc.selectFirst(NEXT_PAGE_SELECTOR);
            if (next == null) break;
            url = next.absUrl("href");
            if (url.isEmpty() || !visited.add(url)) break;
            doc = fetchDoc(url);
            added = readChapters(doc, out, seen);
        }
        return out;
    }

    private boolean readChapters(Element doc, List<Chapter> out, Set<String> seen) {
        boolean added = false;
        for (Element el : doc.select(info.cfg("chapterListSelector", "div.chapter-item"))) {
            Element a = el.selectFirst("a");
            if (a == null) continue;
            String href = a.absUrl("href");
            if (href.isEmpty() || !seen.add(href)) continue;
            Chapter c = new Chapter();
            c.url = href;
            String raw = textOf(el.selectFirst("h3"));
            c.name = trimAfterLastDash(raw);
            if (c.name.isEmpty()) c.name = raw;
            Element time = el.selectFirst("time");
            c.dateUploaded = time == null ? 0
                : Dates.parse(time.attr("datetime"), info.cfg("dateFormat", ""), "");
            c.number = Chapter.parseNumber(c.name, href);
            out.add(c);
            added = true;
        }
        return added;
    }

    private static String trimAfterLastDash(String raw) {
        int i = Math.max(raw.lastIndexOf('–'), raw.lastIndexOf('-'));
        return i < 0 ? raw.trim() : raw.substring(i + 1).trim();
    }

    @Override
    public List<String> pages(Manga manga, Chapter chapter) throws IOException {
        String html = fetchString(chapter.url);
        Element doc = parse(html, chapter.url);

        String decrypted = decryptChapter(html, doc);
        if (!decrypted.isEmpty()) {
            List<String> pages = parseDecrypted(decrypted, chapter.url);
            if (!pages.isEmpty()) return pages;
        }

        List<String> out = new ArrayList<String>();
        for (Element img : doc.select(info.cfg("pageSelector", "div#chapter-content img[src]"))) {
            String u = imageFrom(img);
            if (!u.isEmpty() && !u.startsWith("data:")) out.add(u);
        }
        if (out.isEmpty() && doc.selectFirst("#chapter-content .lock-card") != null) {
            throw com.mancat.engine.source.SourceException.loginRequired(chapter.url);
        }
        return out;
    }

    private String decryptChapter(String html, Element doc) {
        String payload = "";

        for (Element loader : doc.select("script[src*=dmFyIElua]")) {
            String decoded = decodeDataUri(loader.attr("src"));
            Matcher m = ENCRYPTED_CHAPTER.matcher(decoded);
            if (m.find()) payload = m.group(1);
            else if (decoded.contains("InitMangaEncryptedChapter=")) {
                payload = before(after(decoded, "InitMangaEncryptedChapter="), ";");
            }
            if (!payload.isEmpty()) break;
        }
        if (payload.isEmpty()) {
            Matcher m = ENCRYPTED_CHAPTER.matcher(html);
            if (m.find()) payload = m.group(1);
        }
        if (payload.isEmpty()) return "";

        Json envelope = Json.parse(payload);
        String ciphertext = envelope.get("ciphertext").str();
        String ivHex = envelope.get("iv").str();
        String saltHex = envelope.get("salt").str();
        if (ciphertext.isEmpty() || ivHex.isEmpty() || saltHex.isEmpty()) return "";

        String rawKey = "";
        Element keyScript = doc.selectFirst("script#init-main-js-extra");
        if (keyScript != null) {
            Matcher m = KEY_IN_SCRIPT.matcher(decodeDataUri(keyScript.attr("src")));
            if (m.find()) rawKey = m.group(1);
        }
        if (rawKey.isEmpty()) {
            Matcher m = KEY_IN_HTML.matcher(html);
            if (m.find()) rawKey = m.group(1);
        }
        if (rawKey.isEmpty()) return "";

        String passphrase = new String(Base64Util.decode(rawKey), Charsets.UTF_8);
        String result = CryptoAES.decryptPbkdf2(Base64Util.decode(ciphertext),
            CryptoAES.hexToBytes(saltHex), CryptoAES.hexToBytes(ivHex), passphrase, 999, 32);
        String trimmed = result.trim();
        return trimmed.startsWith("<") || trimmed.startsWith("[") ? trimmed : "";
    }

    private static String decodeDataUri(String src) {
        if (src == null || !src.contains("base64,")) return "";
        return new String(Base64Util.decode(after(src, "base64,")), Charsets.UTF_8);
    }

    private List<String> parseDecrypted(String content, String pageUrl) {
        List<String> out = new ArrayList<String>();
        if (content.startsWith("<")) {
            for (Element img : HtmlParser.parse(content, pageUrl).select("img")) {
                String u = imageFrom(img);
                if (!u.isEmpty()) out.add(u);
            }
        } else {
            for (Json item : Json.parse(content).array()) {
                String u = absolute(item.str().trim());
                if (!u.isEmpty()) out.add(u);
            }
        }
        return out;
    }
}
