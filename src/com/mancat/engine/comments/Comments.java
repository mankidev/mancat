package com.mancat.engine.comments;

import com.mancat.engine.html.Element;
import com.mancat.engine.html.HtmlParser;
import com.mancat.engine.html.Selector;
import com.mancat.engine.net.Http;
import com.mancat.engine.net.Json;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Comments {

    public static final class Comment {
        public String author = "";
        public String date = "";
        public String text = "";
        public int depth;
        public String translated;
        public final List<String> images = new ArrayList<String>();
    }

    private static final Pattern IMAGE_URL = Pattern.compile(
        "https?://[^\\s\"'<>]+?\\.(?:jpe?g|png|gif|webp)(?:\\?[^\\s\"'<>]*)?|https?://(?:i\\.)?imgur\\.com/[A-Za-z0-9]{5,}(?:\\.[a-z]{3,4})?", Pattern.CASE_INSENSITIVE);
    private static final Pattern AVATAR = Pattern.compile("avatar|gravatar|emoji|smil|wp-includes|/plugins/|disquscdn\\.com/[^ ]*/images/", Pattern.CASE_INSENSITIVE);

    private static void addImage(Comment c, String url) {
        if (url == null) return;
        String u = url.trim().replace("&amp;", "&");
        if (u.startsWith("//")) u = "https:" + u;
        if (!u.startsWith("http") || AVATAR.matcher(u).find() || c.images.contains(u)) return;
        if (u.matches("(?i)https?://(?:i\\.)?imgur\\.com/[A-Za-z0-9]{5,}")) u = u.replaceFirst("(?i)https?://(?:i\\.)?imgur\\.com/", "https://i.imgur.com/") + ".jpg";
        c.images.add(u);
    }

    private static void imagesIn(Comment c, Element body) {
        if (body == null) return;
        for (Element img : Selector.select("img", body)) {
            String src = img.attr("data-src");
            if (src.isEmpty()) src = img.attr("src");
            if (!src.startsWith("data:")) addImage(c, src);
        }
        for (Element a : Selector.select("a[href]", body)) {
            Matcher m = IMAGE_URL.matcher(a.attr("href"));
            if (m.matches()) addImage(c, m.group());
        }
    }

    private static void imagesIn(Comment c, String text) {
        Matcher m = IMAGE_URL.matcher(text);
        while (m.find()) addImage(c, m.group());
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Pattern DISQUS = Pattern.compile(
        "([a-z0-9-]+)\\.disqus\\.com/embed\\.js|disqus_shortname\\s*=\\s*['\"]([^'\"]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DEPTH = Pattern.compile("(?:depth-|wpd_comment_level-)(\\d+)");
    private static final Pattern THREAD_DATA = Pattern.compile(
        "<script[^>]*id=\"disqus-threadData\"[^>]*>(.*?)</script>", Pattern.DOTALL);

    private Comments() {
    }

    public static List<Comment> fetch(String pageUrl, Map<String, String> headers) throws IOException {
        Http.Response r = new Http().execute(new Http.Request(pageUrl).headers(headers).quiet());
        if (!r.ok()) throw new IOException("HTTP " + r.code);
        return fromPage(pageUrl, new String(r.body, UTF8));
    }

    public static List<Comment> fromPage(String pageUrl, String html) throws IOException {
        Element doc = HtmlParser.parse(html, pageUrl);
        List<Comment> out = wpDiscuz(doc);
        if (out.isEmpty()) out = wordpress(doc);
        if (out.isEmpty()) {
            Matcher m = DISQUS.matcher(html);
            if (m.find()) out = disqus(m.group(1) != null ? m.group(1) : m.group(2), pageUrl);
        }
        return out;
    }

    private static List<Comment> wordpress(Element doc) {
        List<Comment> out = new ArrayList<Comment>();
        for (Element li : Selector.select("li.comment, li.pingback, div.comment", doc)) {
            Element body = first(li, ".comment-content, .comment-body > p, .comment-text, .comment-body");
            Comment c = new Comment();
            c.author = cleanAuthor(text(first(li, ".comment-author .fn, cite.fn, .fn, b.fn, .comment-author")));
            c.date = text(first(li, ".comment-metadata time, .comment-meta time, time, .comment-metadata, .comment-meta"));
            c.text = body == null ? "" : stripHeader(ownBody(body, li), li);
            c.depth = depth(li);
            imagesIn(c, body);
            if (!c.text.isEmpty() || !c.images.isEmpty()) out.add(c);
        }
        return out;
    }

    private static List<Comment> wpDiscuz(Element doc) {
        List<Comment> out = new ArrayList<Comment>();
        for (Element block : Selector.select("div.wpd-comment", doc)) {
            Comment c = new Comment();
            c.author = text(first(block, ".wpd-comment-author"));
            c.date = text(first(block, ".wpd-comment-date"));
            c.text = text(first(block, ".wpd-comment-text"));
            c.depth = depth(block);
            imagesIn(c, first(block, ".wpd-comment-text"));
            if (!c.text.isEmpty() || !c.images.isEmpty()) out.add(c);
        }
        return out;
    }

    private static List<Comment> disqus(String forum, String pageUrl) throws IOException {
        String url = "https://disqus.com/embed/comments/?base=default&f=" + URLEncoder.encode(forum, "UTF-8")
            + "&t_u=" + URLEncoder.encode(pageUrl, "UTF-8") + "&s_o=default";
        Map<String, String> headers = new HashMap<String, String>();
        headers.put("Referer", pageUrl);
        Http.Response r = new Http().get(url, headers);
        if (!r.ok()) return new ArrayList<Comment>();
        Matcher m = THREAD_DATA.matcher(new String(r.body, UTF8));
        List<Comment> out = new ArrayList<Comment>();
        if (!m.find()) return out;
        Json posts = Json.parse(m.group(1)).path("response", "posts");
        Map<String, Integer> depthById = new HashMap<String, Integer>();
        for (Json p : posts.array()) {
            Comment c = new Comment();
            c.author = p.path("author", "name").str("");
            c.date = isoDate(p.get("createdAt").str(""));
            c.text = p.get("raw_message").str("").trim();
            String parent = p.get("parent").str("");
            Integer d = parent.isEmpty() ? null : depthById.get(parent);
            c.depth = d == null ? 0 : d + 1;
            depthById.put(p.get("id").str(""), c.depth);
            for (Json media : p.get("media").array()) {
                String u = media.get("url").str("");
                if (u.isEmpty() || !IMAGE_URL.matcher(u).find()) u = media.get("thumbnailUrl").str("");
                if (IMAGE_URL.matcher(u).find()) addImage(c, u);
            }
            imagesIn(c, c.text);
            if ((!c.text.isEmpty() || !c.images.isEmpty()) && !p.get("isDeleted").bool(false)) out.add(c);
        }
        return out;
    }

    public static String isoDate(String iso) {
        String d = iso == null ? "" : iso.replace('T', ' ');
        return d.length() > 16 ? d.substring(0, 16) : d;
    }

    private static final Pattern SAYS = Pattern.compile("\\s*(★.*)?\\s*(dedi ki|says|said|a dit|dijo|disse)\\s*:?\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern STAMP = Pattern.compile("^\\s*\\d{1,2}[./-]\\d{1,2}[./-]\\d{2,4},?\\s*\\d{1,2}:\\d{2}\\s*");

    private static String cleanAuthor(String author) {
        return SAYS.matcher(author).replaceAll("").replaceAll("\\s*★.*$", "").trim();
    }

    private static String stripHeader(String text, Element li) {
        Element head = first(li, ".comment-author, .comment-meta, .comment-metadata");
        if (head != null) {
            String h = head.text().trim();
            if (!h.isEmpty() && text.startsWith(h)) text = text.substring(h.length()).trim();
        }
        Element meta = first(li, ".comment-metadata, .comment-meta");
        if (meta != null) {
            String m = meta.text().trim();
            if (!m.isEmpty() && text.startsWith(m)) text = text.substring(m.length()).trim();
        }
        return STAMP.matcher(text).replaceFirst("").trim();
    }

    private static Element first(Element root, String query) {
        return Selector.selectFirst(query, root);
    }

    private static String text(Element e) {
        return e == null ? "" : e.text().trim();
    }

    private static String ownBody(Element body, Element li) {
        String t = body.text().trim();
        Element children = Selector.selectFirst("ol.children, ul.children", li);
        if (children != null && body == li) t = t.replace(children.text().trim(), "").trim();
        return t;
    }

    private static int depth(Element e) {
        Matcher m = DEPTH.matcher(e.attr("class"));
        return m.find() ? Math.max(0, Integer.parseInt(m.group(1)) - 1) : 0;
    }
}
