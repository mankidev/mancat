package com.mancat.local;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonParser;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Booru {

    public static final int PAGE = 40;
    private static final String BASE = "https://safebooru.org/";
    private static final Pattern TAG = Pattern.compile("^(.+?)(?:_\\(([^()]+)\\))?$");
    private static final Map<String, String> FOUND = new ConcurrentHashMap<>();

    private Booru() {
    }

    public static void urgent(boolean on) {
        Net.urgent(on);
    }

    public static final class Pic {
        public final String thumb;
        public final String full;
        public final int width;
        public final int height;

        Pic(String thumb, String full, int width, int height) {
            this.thumb = thumb;
            this.full = full;
            this.width = width;
            this.height = height;
        }
    }

    private static Object get(String url) throws IOException {
        String body = new String(Net.raw(url, null, null, 3, 2), StandardCharsets.UTF_8).trim();
        if (body.isEmpty()) return new JsonArray();
        try {
            return JsonParser.any().from(body);
        } catch (com.grack.nanojson.JsonParserException e) {
            throw new IOException(e);
        }
    }

    static String slug(String s) {
        String n = java.text.Normalizer.normalize(s == null ? "" : s, java.text.Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c >= 'a' && c <= 'z' || c >= '0' && c <= '9') b.append(c);
            else if (Character.isWhitespace(c) || c == '-' || c == '_' || c == ':' || c == '.') {
                if (b.length() > 0 && b.charAt(b.length() - 1) != '_') b.append('_');
            }
        }
        while (b.length() > 0 && b.charAt(b.length() - 1) == '_') b.setLength(b.length() - 1);
        return b.toString();
    }

    private static String key(String s) {
        String n = java.text.Normalizer.normalize(s == null ? "" : s, java.text.Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c >= 'a' && c <= 'z' || c >= '0' && c <= '9') b.append(c);
        }
        return b.toString();
    }

    private static List<List<String>> forms(String name) {
        List<List<String>> out = new ArrayList<>();
        List<String> p = new ArrayList<>(java.util.Arrays.asList(slug(name).split("_")));
        if (p.isEmpty() || p.get(0).isEmpty()) return out;
        out.add(p);
        if (p.size() >= 2) {
            List<String> left = new ArrayList<>(p.subList(1, p.size()));
            left.add(p.get(0));
            if (!out.contains(left)) out.add(left);
            List<String> right = new ArrayList<>();
            right.add(p.get(p.size() - 1));
            right.addAll(p.subList(0, p.size() - 1));
            if (!out.contains(right)) out.add(right);
            if (p.get(0).length() >= 3) out.add(java.util.Collections.singletonList(p.get(0)));
        }
        return out;
    }

    private static String ask(List<String> f) {
        return f.size() == 1 ? f.get(0) : f.get(0) + "_" + f.get(1).substring(0, Math.min(3, f.get(1).length()));
    }

    private static boolean related(String a, String b) {
        a = key(a);
        b = key(b);
        return a.length() >= 5 && b.length() >= 5 && (a.startsWith(b) || b.startsWith(a));
    }

    private static boolean fits(String qualifier, List<String> series) {
        String q = key(qualifier);
        for (String s : series) {
            if (related(qualifier, s) || q.length() >= 4 && key(s).contains(q)) return true;
        }
        return false;
    }

    private static boolean mentions(JsonArray posts, List<String> series) {
        for (Object o : posts) {
            for (String t : J.s(o, "tags", "").split(" ")) {
                for (String s : series) if (related(t, s)) return true;
            }
        }
        return false;
    }

    public static String tag(List<String> names, List<String> titles) throws IOException {
        List<String> tried = new ArrayList<>();
        int alts = 0;
        for (int i = 0; i < names.size(); i++) {
            String slug = slug(names.get(i));
            if (slug.isEmpty() || tried.contains(slug)) continue;
            if (i > 0 && (slug.split("_").length < 2 || alts++ >= 3)) continue;
            tried.add(slug);
            String got = tag(names.get(i), titles);
            if (got != null) return got;
        }
        return null;
    }

    public static String tag(String name, List<String> titles) throws IOException {
        String key = slug(name) + "|" + titles;
        String hit = FOUND.get(key);
        if (hit != null) return hit.isEmpty() ? null : hit;
        List<String> series = new ArrayList<>();
        for (String t : titles) {
            String s = slug(t);
            if (!s.isEmpty() && !series.contains(s)) series.add(s);
        }
        List<Object[]> cands = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (List<String> form : forms(name)) {
            String want = key(String.join("", form));
            Object ac = get(BASE + "autocomplete.php?q=" + URLEncoder.encode(ask(form), "UTF-8"));
            if (!(ac instanceof JsonArray)) continue;
            for (Object o : (JsonArray) ac) {
                String v = J.s(o, "value", "");
                if (v.contains("cosplay") || seen.contains(v)) continue;
                Matcher m = TAG.matcher(v);
                if (!m.matches() || !key(m.group(1)).equals(want)) continue;
                int score = m.group(2) == null ? 1 : fits(m.group(2), series) ? 3 : 0;
                if (score == 0) continue;
                int count = 0;
                Matcher c = Pattern.compile("\\((\\d+)\\)$").matcher(J.s(o, "label", ""));
                if (c.find()) count = Integer.parseInt(c.group(1));
                if (count < 3) continue;
                seen.add(v);
                cands.add(new Object[]{score, form.size() > 1 ? 1 : 0, count, v});
            }
        }
        cands.sort((x, y) -> {
            for (int i = 0; i < 3; i++) {
                int d = Integer.compare((Integer) y[i], (Integer) x[i]);
                if (d != 0) return d;
            }
            return 0;
        });
        String best = null;
        for (int i = 0; i < Math.min(3, cands.size()) && best == null; i++) {
            Object[] c = cands.get(i);
            if ((Integer) c[0] == 3 || mentions(posts((String) c[3], 0, PAGE), series)) best = (String) c[3];
        }
        FOUND.put(key, best == null ? "" : best);
        return best;
    }

    private static JsonArray posts(String tag, int page, int limit) throws IOException {
        Object r = get(BASE + "index.php?page=dapi&s=post&q=index&json=1&limit=" + limit + "&pid=" + page + "&tags=" + URLEncoder.encode(tag, "UTF-8"));
        return r instanceof JsonArray ? (JsonArray) r : new JsonArray();
    }

    public static List<Pic> pictures(String tag, int page) throws IOException {
        JsonArray raw = posts(tag, page, PAGE);
        if (raw.isEmpty()) return null;
        List<Pic> out = new ArrayList<>();
        for (Object o : raw) {
            String rating = J.s(o, "rating", "");
            if (!"general".equals(rating) && !"safe".equals(rating)) continue;
            String file = J.s(o, "file_url");
            if (file == null || !(file.endsWith(".jpg") || file.endsWith(".jpeg") || file.endsWith(".png") || file.endsWith(".webp"))) continue;
            String sample = J.b(o, "sample") ? J.s(o, "sample_url", file) : file;
            out.add(new Pic(sample, sample, J.i(o, "width", 0), J.i(o, "height", 0)));
        }
        return out;
    }
}
