package com.mancat.source;

import com.mancat.engine.net.Http;
import com.mancat.engine.net.Json;
import com.mancat.engine.source.TitleMatch;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Art {
    public static final class Pic {
        public final String thumb;
        public final String full;
        public final String from;

        public Pic(String thumb, String full, String from) {
            this.thumb = thumb;
            this.full = full == null || full.isEmpty() ? thumb : full;
            this.from = from;
        }
    }

    private static final Http HTTP = new Http();
    private static final Map<String, String> HEADERS = Collections.singletonMap("User-Agent", "Mancat/1.0");
    private static final Pattern COUNT = Pattern.compile("\\((\\d+)\\)\\s*$");

    private Art() {
    }

    private static String get(String url) throws IOException {
        Http.Response r = HTTP.get(url, HEADERS);
        if (r.body == null) throw new IOException("HTTP " + r.code);
        if (!r.ok() && r.code != 500) throw new IOException("HTTP " + r.code);
        return new String(r.body, StandardCharsets.UTF_8);
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static String unescape(String s) {
        return s.replace("&amp;", "&").replace("&#039;", "'").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">");
    }

    static String tagForm(String name) {
        return name.trim().toLowerCase(java.util.Locale.ROOT).replace('’', '\'').replace('‘', '\'')
                .replace('“', '"').replace('”', '"').replaceAll("\\s+", "_");
    }

    private static final java.util.Map<String, String> TAGS = new java.util.concurrent.ConcurrentHashMap<>();

    public static String tag(List<String> names) {
        String key = String.valueOf(names);
        String known = TAGS.get(key);
        if (known != null) return known.isEmpty() ? null : known;
        String found = lookTag(names);
        TAGS.put(key, found == null ? "" : found);
        return found;
    }

    private static String lookTag(List<String> names) {
        String best = null;
        long bestCount = 0;
        java.util.Set<String> asked = new java.util.HashSet<>();
        for (String n : names) {
            if (n == null || n.trim().isEmpty() || !n.matches(".*[A-Za-z].*")) continue;
            String full = tagForm(n);
            List<String> asks = new ArrayList<>();
            asks.add(full);
            String[] words = full.split("[^a-z0-9-]+");
            StringBuilder pre = new StringBuilder();
            int taken = 0;
            for (String w : words) {
                if (taken >= 2 || w.length() < 2) continue;
                pre.append(taken++ > 0 ? "_" : "").append(w);
            }
            if (pre.length() >= 6 && !pre.toString().equals(full)) asks.add(pre.toString());
            for (String q : asks) {
                if (!asked.add(q)) continue;
                try {
                    for (Json e : Json.parse(get("https://safebooru.org/autocomplete.php?q=" + enc(q))).array()) {
                        String v = unescape(e.get("value").str(""));
                        Matcher m = COUNT.matcher(e.get("label").str(""));
                        long c = m.find() ? Long.parseLong(m.group(1)) : 0;
                        if (c < 3) continue;
                        double s = v.equals(full) ? 1 : TitleMatch.strict(n, v.replace('_', ' '));
                        if (s >= 0.9 && c > bestCount) {
                            best = v;
                            bestCount = c;
                        }
                    }
                } catch (Exception ignored) {
                }
                if (best != null) return best;
            }
        }
        return best;
    }

    public static List<Pic> safebooru(String tag, int page) throws IOException {
        List<Pic> out = new ArrayList<>();
        String body = get("https://safebooru.org/index.php?page=dapi&s=post&q=index&json=1&limit=60&pid=" + page + "&tags=" + enc(tag));
        if (body.trim().isEmpty()) return out;
        for (Json p : Json.parse(body).array()) {
            String full = p.get("sample").bool(false) ? p.get("sample_url").str("") : p.get("file_url").str("");
            String thumb = p.get("preview_url").str("");
            if (!thumb.isEmpty()) out.add(new Pic(thumb, full, "safebooru"));
        }
        return out;
    }

    private static List<Pic> moebooru(String host, String tag, int page, String from) throws IOException {
        List<Pic> out = new ArrayList<>();
        for (Json p : Json.parse(get("https://" + host + "/post.json?limit=40&page=" + (page + 1) + "&tags=" + enc(tag + " rating:s"))).array()) {
            if (!"s".equals(p.get("rating").str(""))) continue;
            String thumb = p.get("preview_url").str("");
            if (!thumb.isEmpty()) out.add(new Pic(thumb, p.get("sample_url").str(""), from));
        }
        return out;
    }

    public static List<Pic> konachan(String tag, int page) throws IOException {
        return moebooru("konachan.net", tag, page, "konachan");
    }

    public static List<Pic> yandere(String tag, int page) throws IOException {
        return moebooru("yande.re", tag, page, "yandere");
    }

    public static List<Pic> zerochan(String name, int page) throws IOException {
        List<Pic> out = new ArrayList<>();
        String body = get("https://www.zerochan.net/" + enc(name.trim()).replace("%20", "+") + "?json&l=40&p=" + (page + 1));
        int a = body.indexOf('{');
        int b = a < 0 ? -1 : body.indexOf('{', a + 1);
        if (b < 0) return out;
        Json root = Json.parse(body.substring(b));
        List<Json> items = root.get("items").array();
        java.util.Map<String, Integer> seen = new java.util.HashMap<>();
        for (Json p : items) for (Json t : p.get("tags").array()) seen.merge(t.str(""), 1, Integer::sum);
        boolean ours = false;
        for (java.util.Map.Entry<String, Integer> e : seen.entrySet()) {
            if (e.getValue() * 5 < items.size() * 4) continue;
            if (TitleMatch.strict(name, e.getKey()) >= 0.9 || tagForm(name).equals(tagForm(e.getKey()))) ours = true;
        }
        if (!ours) return out;
        for (Json p : items) {
            String thumb = p.get("thumbnail").str("");
            if (thumb.isEmpty()) continue;
            thumb = thumb.replaceFirst("\\.avif$", ".jpg");
            String full = thumb.replaceFirst("/240/", "/600/");
            out.add(new Pic(thumb, full, "zerochan"));
        }
        return out;
    }

    public static List<Pic> wallhaven(String query, int page) throws IOException {
        List<Pic> out = new ArrayList<>();
        Json root = Json.parse(get("https://wallhaven.cc/api/v1/search?categories=010&purity=100&sorting=relevance&page=" + (page + 1) + "&q=" + enc("\"" + query + "\"")));
        for (Json p : root.get("data").array()) {
            String thumb = p.path("thumbs", "large").str("");
            if (thumb.isEmpty()) continue;
            out.add(new Pic(thumb, p.path("thumbs", "original").str(thumb), "wallhaven"));
        }
        return out;
    }
}
