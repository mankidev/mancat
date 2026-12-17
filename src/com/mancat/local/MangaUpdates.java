package com.mancat.local;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class MangaUpdates {

    private static final String API = "https://api.mangaupdates.com/v1";
    private static final Set<String> ADULT = new HashSet<>(Arrays.asList("Adult", "Hentai", "Smut"));
    private static final Set<String> SPICY = new HashSet<>(Arrays.asList("Mature", "Ecchi"));

    private MangaUpdates() {
    }

    private static Object call(String url, Object body) throws IOException {
        try {
            return com.grack.nanojson.JsonParser.any().from(new String(Net.raw(url, body, null, 2, 2), StandardCharsets.UTF_8));
        } catch (com.grack.nanojson.JsonParserException e) {
            throw new IOException(e);
        }
    }

    static JsonArray search(Store store, String query, int most) throws IOException {
        String key = "mus1:" + most + ":" + query.toLowerCase(java.util.Locale.ROOT);
        Object hit = store.get(key, 6 * 3600);
        if (hit instanceof JsonArray) return (JsonArray) hit;
        JsonArray out = new JsonArray();
        for (Object o : J.a(call(API + "/series/search", J.obj("search", query, "perpage", most)), "results")) {
            JsonObject rec = J.o(o, "record");
            if (rec == null) continue;
            String matched = J.s(o, "hit_title");
            if (matched != null) rec.put("hit", matched);
            out.add(rec);
        }
        store.put(key, out);
        return out;
    }

    static JsonObject category(Store store, List<String> cats, List<String> genres, String type, int page, boolean mature) throws IOException {
        return category(store, cats, genres, type, page, mature, false);
    }

    static final List<String> QUEER = Arrays.asList("Yaoi", "Shounen Ai", "Yuri", "Shoujo Ai");

    static String queerSide(JsonObject series) {
        boolean bl = false;
        for (Object o : J.a(series, "genres")) {
            String g = J.s(o, "genre");
            if ("Yuri".equals(g) || "Shoujo Ai".equals(g)) return "GL";
            if ("Yaoi".equals(g) || "Shounen Ai".equals(g)) bl = true;
        }
        return bl ? "BL" : null;
    }

    static boolean queer(JsonObject series) {
        for (Object o : J.a(series, "genres")) if (QUEER.contains(J.s(o, "genre"))) return true;
        return false;
    }

    static JsonObject category(Store store, List<String> cats, List<String> genres, String type, int page, boolean mature, boolean straight) throws IOException {
        String key = "mucat3:" + mature + ":" + straight + ":" + page + ":" + cats + genres + type;
        Object hit = store.get(key, 3 * 86400);
        if (hit instanceof JsonObject) return (JsonObject) hit;
        JsonArray c = new JsonArray();
        c.addAll(cats);
        JsonObject body = J.obj("category", c, "page", page, "perpage", 50, "orderby", "rating");
        if (!genres.isEmpty()) {
            JsonArray g = new JsonArray();
            g.addAll(genres);
            body.put("genre", g);
        }
        if (type != null) {
            JsonArray t = new JsonArray();
            t.add(type);
            body.put("type", t);
        }
        JsonArray ex = new JsonArray();
        ex.addAll(mature ? Arrays.asList("Adult", "Hentai") : Arrays.asList("Adult", "Hentai", "Smut"));
        if (straight) ex.addAll(QUEER);
        body.put("exclude_genre", ex);
        JsonArray out = new JsonArray();
        JsonArray res = J.a(call(API + "/series/search", body), "results");
        for (Object o : res) {
            JsonObject rec = J.o(o, "record");
            if (rec == null || novel(rec) || country(rec) == null || J.n(rec, "series_id") == null) continue;
            out.add(rec);
        }
        JsonObject r = J.obj("rows", out, "next", res.size() >= 50);
        store.put(key, r);
        return r;
    }

    static int score(JsonObject series, Object cat) {
        int plus = J.i(cat, "votes_plus", J.i(cat, "votes", 0));
        int minus = J.i(cat, "votes_minus", 0);
        if (plus != 0 || minus != 0) return plus - minus;
        for (Object o : J.a(series, "categories")) if (J.i(o, "votes_plus", J.i(o, "votes", 0)) != 0 || J.i(o, "votes_minus", 0) != 0) return 0;
        return 1;
    }

        static List<String> voted(JsonObject series, int least) {
        List<JsonObject> all = new java.util.ArrayList<>();
        for (Object o : J.a(series, "categories")) {
            if (!(o instanceof JsonObject) || J.s(o, "category") == null) continue;
            int score = score(series, o);
            if (score >= least) all.add(J.obj("n", J.s(o, "category"), "s", score));
        }
        all.sort((a, b) -> b.getInt("s") != a.getInt("s") ? b.getInt("s") - a.getInt("s") : a.getString("n").compareToIgnoreCase(b.getString("n")));
        List<String> out = new java.util.ArrayList<>();
        for (JsonObject o : all) out.add(o.getString("n"));
        return out;
    }

    static JsonObject series(Store store, long id) throws IOException {
        String key = "mu1:" + id;
        Object hit = store.get(key, 24 * 3600);
        if (hit instanceof JsonObject) return (JsonObject) hit;
        Object r = call(API + "/series/" + id, null);
        if (!(r instanceof JsonObject) || J.n(r, "series_id") == null) {
            Object old = store.get(key, 0);
            if (old instanceof JsonObject) return (JsonObject) old;
            throw new IOException("mu " + id);
        }
        store.put(key, r);
        return (JsonObject) r;
    }

    static double close(String a, String b) {
        Set<String> x = words(a);
        Set<String> y = words(b);
        if (x.size() < 10 || y.size() < 10) return 0;
        int same = 0;
        for (String w : x) if (y.contains(w)) same++;
        return 2.0 * same / (x.size() + y.size());
    }

    private static Set<String> words(String s) {
        Set<String> out = new HashSet<>();
        if (s == null) return out;
        String n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKD).toLowerCase(java.util.Locale.ROOT);
        for (String w : n.split("[^\\p{L}\\p{N}]+")) if (w.length() > 1) out.add(w);
        return out;
    }

    static String key(String s) {
        String n = java.text.Normalizer.normalize(s == null ? "" : s, java.text.Normalizer.Form.NFKD).toLowerCase(java.util.Locale.ROOT);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.isLetterOrDigit(c)) b.append(c);
        }
        return b.toString();
    }

    static boolean novel(JsonObject rec) {
        String type = J.s(rec, "type", "");
        return type.contains("Novel");
    }

    static String country(JsonObject rec) {
        String type = J.s(rec, "type", "");
        return "Manhwa".equals(type) ? "KR" : "Manhua".equals(type) ? "CN" : "Manga".equals(type) || "Doujinshi".equals(type) ? "JP" : null;
    }

    static JsonArray alts(JsonObject rec) {
        JsonArray out = new JsonArray();
        for (Object o : J.a(rec, "associated")) {
            String t = J.s(o, "title");
            if (t == null || t.trim().isEmpty()) continue;
            out.add(J.obj(script(t), t.trim()));
        }
        return out;
    }

    private static String script(String t) {
        for (int i = 0; i < t.length(); i++) {
            Character.UnicodeScript s = Character.UnicodeScript.of(t.codePointAt(i));
            if (s == Character.UnicodeScript.HANGUL) return "ko";
            if (s == Character.UnicodeScript.HIRAGANA || s == Character.UnicodeScript.KATAKANA) return "ja";
        }
        for (int i = 0; i < t.length(); i++) {
            if (Character.UnicodeScript.of(t.codePointAt(i)) == Character.UnicodeScript.HAN) return "zh";
        }
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c > 0x24F && Character.isLetter(c)) return "xx";
        }
        return "en";
    }

    static JsonObject toMedia(JsonObject rec, int id) {
        String title = J.s(rec, "title", "");
        JsonArray syn = new JsonArray();
        String nat = null;
        String country = country(rec);
        for (Object o : alts(rec)) {
            for (java.util.Map.Entry<String, Object> e : ((JsonObject) o).entrySet()) {
                String v = String.valueOf(e.getValue());
                if ("en".equals(e.getKey())) {
                    if (!v.equals(title) && !syn.contains(v) && syn.size() < 6) syn.add(v);
                } else if (nat == null && ("KR".equals(country) ? "ko".equals(e.getKey()) : "CN".equals(country) ? "zh".equals(e.getKey()) : "ja".equals(e.getKey()))) {
                    nat = v;
                }
            }
        }
        JsonArray genres = new JsonArray();
        boolean adult = false;
        boolean spicy = false;
        for (Object g : J.a(rec, "genres")) {
            String name = J.s(g, "genre");
            if (name == null) continue;
            if (ADULT.contains(name)) adult = true;
            else if (SPICY.contains(name)) spicy = true;
            else if (AniList.GENRES.contains(name) && !genres.contains(name)) genres.add(name);
        }
        if (adult) genres.add("Hentai");
        else if (spicy) genres.add("Ecchi");
        boolean done = J.b(rec, "completed");
        Integer chapters = null;
        if (done) {
            Number n = J.n(rec, "latest_chapter");
            if (n != null && n.intValue() > 0) chapters = n.intValue();
        }
        Integer year = null;
        try {
            year = Integer.parseInt(J.s(rec, "year", "").trim());
        } catch (NumberFormatException ignored) {
        }
        JsonArray staff = new JsonArray();
        for (Object a : J.a(rec, "authors")) {
            String name = J.s(a, "name");
            if (name == null) continue;
            staff.add(J.obj("name", name, "role", "Artist".equals(J.s(a, "type")) ? "Art" : "Story", "image", null));
        }
        String cover = J.s(J.o(J.o(rec, "image"), "url"), "original");
        String desc = J.s(rec, "description");
        if (desc != null) desc = desc.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("<[^>]+>", "").trim();
        return J.obj("id", id, "mu", J.n(rec, "series_id"), "title", J.obj("english", title, "romaji", null, "native", nat), "synonyms", syn,
                "genres", genres, "tags", new JsonArray(), "isAdult", adult, "countryOfOrigin", country,
                "format", "MANGA", "status", done ? "FINISHED" : "RELEASING", "chapters", chapters, "volumes", null,
                "startDate", J.obj("year", year), "coverImage", J.obj("extraLarge", cover), "description", desc, "idMal", null, "mdStaff", staff,
                "muFull", rec.containsKey("associated"));
    }
}
