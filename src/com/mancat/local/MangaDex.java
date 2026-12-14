package com.mancat.local;

import com.grack.nanojson.JsonObject;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public final class MangaDex {

    static final String API = "https://api.mangadex.org";
    static final String UPLOADS = "https://uploads.mangadex.org/covers/";
    private static final Map<String, String> HEADERS = Collections.singletonMap("User-Agent", "Mancat/1.0");

    private MangaDex() {
    }

    static String cover(Store store, int anilist, List<String> titles) {
        String key = "mdcover1:" + anilist;
        Object hit = store.get(key, 30L * 86400);
        if (hit instanceof String) return ((String) hit).isEmpty() ? null : (String) hit;
        String found = null;
        boolean failed = false;
        for (String t : titles.subList(0, Math.min(3, titles.size()))) {
            if (t == null || t.trim().isEmpty()) continue;
            try {
                found = find(anilist, t);
            } catch (IOException e) {
                failed = true;
                break;
            }
            if (found != null) break;
        }
        if (!failed) store.put(key, found == null ? "" : found);
        com.grack.nanojson.JsonArray a = alts.remove(anilist);
        if (a != null) store.put("mdalt1:" + anilist, a);
        return found;
    }

    private static final Map<Integer, com.grack.nanojson.JsonArray> alts = new java.util.concurrent.ConcurrentHashMap<>();

    static com.grack.nanojson.JsonArray alts(Store store, int anilist) {
        Object hit = store.get("mdalt1:" + anilist, 30L * 86400);
        return hit instanceof com.grack.nanojson.JsonArray ? (com.grack.nanojson.JsonArray) hit : new com.grack.nanojson.JsonArray();
    }

    private static String find(int anilist, String title) throws IOException {
        String url = API + "/manga?limit=10&includes[]=cover_art&contentRating[]=safe&contentRating[]=suggestive&contentRating[]=erotica&title="
                + java.net.URLEncoder.encode(title, "UTF-8");
        Object r;
        try {
            r = com.grack.nanojson.JsonParser.any().from(new String(Net.raw(url, null, HEADERS, 4, 2), java.nio.charset.StandardCharsets.UTF_8));
        } catch (com.grack.nanojson.JsonParserException e) {
            throw new IOException(e);
        }
        for (Object o : J.a(r, "data")) {
            JsonObject links = J.o(J.o(o, "attributes"), "links");
            if (!String.valueOf(anilist).equals(J.s(links, "al"))) continue;
            alts.put(anilist, J.a(J.o(o, "attributes"), "altTitles"));
            for (Object rel : J.a(o, "relationships")) {
                if (!"cover_art".equals(J.s(rel, "type"))) continue;
                String file = J.s(J.o(rel, "attributes"), "fileName");
                if (file != null) return "md:" + J.s(o, "id") + "/" + file;
            }
        }
        return null;
    }

    static com.grack.nanojson.JsonArray volumes(Store store, int anilist) throws IOException {
        String key = "mdvols2:" + anilist;
        Object hit = store.get(key, 7L * 86400);
        if (hit instanceof com.grack.nanojson.JsonArray) return (com.grack.nanojson.JsonArray) hit;
        Object path = store.get("mdcover1:" + anilist, 0);
        com.grack.nanojson.JsonArray out = new com.grack.nanojson.JsonArray();
        if (!(path instanceof String) || !((String) path).startsWith("md:")) return out;
        String manga = ((String) path).substring(3, ((String) path).indexOf('/'));
        Object r;
        try {
            r = com.grack.nanojson.JsonParser.any().from(new String(Net.raw(API + "/cover?limit=100&order[volume]=asc&manga[]=" + manga, null, HEADERS, 4, 2),
                    java.nio.charset.StandardCharsets.UTF_8));
        } catch (com.grack.nanojson.JsonParserException e) {
            throw new IOException(e);
        }
        java.util.LinkedHashMap<String, String[]> best = new java.util.LinkedHashMap<>();
        for (Object o : J.a(r, "data")) {
            JsonObject at = J.o(o, "attributes");
            String file = J.s(at, "fileName");
            if (file == null) continue;
            String vol = J.s(at, "volume");
            String slot = vol == null || vol.trim().isEmpty() ? "file:" + file : "vol:" + vol.trim();
            String locale = J.s(at, "locale");
            String[] have = best.get(slot);
            if (have == null || rank(locale) < rank(have[1])) best.put(slot, new String[]{file, locale});
        }
        for (String[] f : best.values()) out.add("md:" + manga + "/" + f[0]);
        store.put(key, out);
        return out;
    }

    private static int rank(String locale) {
        if (locale == null) return 9;
        switch (locale) {
            case "ja":
                return 0;
            case "ko":
                return 1;
            case "zh":
                return 2;
            case "zh-hk":
                return 3;
            case "en":
                return 4;
            default:
                return 8;
        }
    }

    private static final Map<Integer, List<String>> LANGS = new java.util.concurrent.ConcurrentHashMap<>();

    public static List<String> languages(int anilist, List<String> titles) {
        List<String> hit = LANGS.get(anilist);
        if (hit != null) return hit;
        java.util.Set<String> want = new java.util.HashSet<>();
        for (String t : titles) if (t != null && !flat(t).isEmpty()) want.add(flat(t));
        int tries = 0;
        for (String t : titles) {
            if (t == null || !t.matches(".*[A-Za-z].*")) continue;
            if (++tries > 3) break;
            try {
                String url = API + "/manga?limit=10&order[relevance]=desc&contentRating[]=safe&contentRating[]=suggestive&contentRating[]=erotica&title="
                        + java.net.URLEncoder.encode(t, "UTF-8");
                for (Object o : J.a(get(url), "data")) {
                    JsonObject a = J.o(o, "attributes");
                    String al = J.s(J.o(a, "links"), "al");
                    boolean same = String.valueOf(anilist).equals(al);
                    if (!same && al == null) {
                        for (Object v : J.o(a, "title").values()) same |= want.contains(flat(String.valueOf(v)));
                        for (Object x : J.a(a, "altTitles")) for (Object v : ((JsonObject) x).values()) same |= want.contains(flat(String.valueOf(v)));
                    }
                    if (!same) continue;
                    List<String> out = new java.util.ArrayList<>();
                    for (Object l : J.a(a, "availableTranslatedLanguages")) if (l != null) out.add(String.valueOf(l));
                    LANGS.put(anilist, out);
                    return out;
                }
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    private static String flat(String t) {
        return t.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    static com.grack.nanojson.JsonArray titleSearch(String text) throws IOException {
        String url = API + "/manga?limit=10&contentRating[]=safe&contentRating[]=suggestive&contentRating[]=erotica&title="
                + java.net.URLEncoder.encode(text, "UTF-8");
        try {
            return J.a(com.grack.nanojson.JsonParser.any().from(new String(Net.raw(url, null, HEADERS, 4, 2), java.nio.charset.StandardCharsets.UTF_8)), "data");
        } catch (com.grack.nanojson.JsonParserException e) {
            throw new IOException(e);
        }
    }

    static List<Integer> anilistIds(String text) throws IOException {
        String url = API + "/manga?limit=10&contentRating[]=safe&contentRating[]=suggestive&contentRating[]=erotica&title="
                + java.net.URLEncoder.encode(text, "UTF-8");
        Object r;
        try {
            r = com.grack.nanojson.JsonParser.any().from(new String(Net.raw(url, null, HEADERS, 4, 2), java.nio.charset.StandardCharsets.UTF_8));
        } catch (com.grack.nanojson.JsonParserException e) {
            throw new IOException(e);
        }
        List<Integer> out = new java.util.ArrayList<>();
        for (Object o : J.a(r, "data")) {
            String al = J.s(J.o(J.o(o, "attributes"), "links"), "al");
            if (al == null) continue;
            try {
                int id = Integer.parseInt(al.trim());
                if (id > 0 && !out.contains(id)) out.add(id);
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    private static final String RATINGS = "&contentRating[]=safe&contentRating[]=suggestive&contentRating[]=erotica&contentRating[]=pornographic";
    private static final java.util.Set<String> GENRES = new java.util.HashSet<>(java.util.Arrays.asList(
            "Action", "Adventure", "Comedy", "Drama", "Fantasy", "Horror", "Mecha", "Music", "Mystery", "Psychological",
            "Romance", "Sci-Fi", "Slice of Life", "Sports", "Supernatural", "Thriller"));
    private static final Map<String, String> TAGS = new java.util.HashMap<>();

    static {
        TAGS.put("Magical Girls", "Mahou Shoujo");
        TAGS.put("Girls' Love", "Yuri");
        TAGS.put("School Life", "School");
        TAGS.put("Time Travel", "Time Manipulation");
        TAGS.put("Genderswap", "Gender Bending");
        TAGS.put("Vampires", "Vampire");
        TAGS.put("Zombies", "Zombie");
        TAGS.put("Monster Girls", "Monster Girl");
        TAGS.put("Cooking", "Food");
        TAGS.put("Oneshot", "Oneshot");
    }

    static final java.util.Set<String> MINOR_TAGS = new java.util.HashSet<>(java.util.Arrays.asList(
            "2d1f5d56-a1e5-4d0d-a961-2193588b08ec", "ddefd648-5140-4e5f-ba18-4eca4071d19b"));

    static com.grack.nanojson.JsonArray adultLike(Store store, Object seed) throws IOException {
        List<String> tags = new java.util.ArrayList<>();
        for (Object t : J.a(J.o(seed, "attributes"), "tags")) {
            String tid = J.s(t, "id");
            String group = J.s(J.o(t, "attributes"), "group");
            if (tid == null || MINOR_TAGS.contains(tid) || "format".equals(group)) continue;
            tags.add(tid);
        }
        com.grack.nanojson.JsonArray out = new com.grack.nanojson.JsonArray();
        if (tags.isEmpty()) return out;
        String key = "mdadult1:" + J.s(seed, "id");
        Object hit = store.get(key, 3L * 86400);
        if (hit instanceof com.grack.nanojson.JsonArray) return (com.grack.nanojson.JsonArray) hit;
        StringBuilder url = new StringBuilder(API + "/manga?excludedTags[]=5920b825-4181-4a17-beeb-9918b0ff7a30&limit=60&includes[]=cover_art&contentRating[]=pornographic&contentRating[]=erotica"
                + "&order[followedCount]=desc&includedTagsMode=OR");
        for (String t : tags.subList(0, Math.min(6, tags.size()))) url.append("&includedTags[]=").append(t);
        for (String t : MINOR_TAGS) url.append("&excludedTags[]=").append(t);
        java.util.Set<String> want = new java.util.HashSet<>(tags);
        List<Object[]> ranked = new java.util.ArrayList<>();
        for (Object o : J.a(get(url.toString()), "data")) {
            if (J.s(o, "id") == null || J.s(o, "id").equals(J.s(seed, "id"))) continue;
            boolean minor = false;
            int shared = 0;
            for (Object t : J.a(J.o(o, "attributes"), "tags")) {
                String tid = J.s(t, "id");
                if (MINOR_TAGS.contains(tid)) minor = true;
                if (want.contains(tid)) shared++;
            }
            if (minor) continue;
            store.put("mdm1:" + J.s(o, "id"), o);
            ranked.add(new Object[]{o, shared});
        }
        ranked.sort((x, y) -> (Integer) y[1] - (Integer) x[1]);
        for (Object[] r : ranked) if (out.size() < 20) out.add(r[0]);
        store.put(key, out);
        return out;
    }

    private static Object get(String url) throws IOException {
        try {
            return com.grack.nanojson.JsonParser.any().from(new String(Net.raw(url, null, HEADERS, 4, 2), java.nio.charset.StandardCharsets.UTF_8));
        } catch (com.grack.nanojson.JsonParserException e) {
            throw new IOException(e);
        }
    }

    static com.grack.nanojson.JsonArray fetch(Store store, List<String> uuids) throws IOException {
        com.grack.nanojson.JsonArray out = new com.grack.nanojson.JsonArray();
        List<String> missing = new java.util.ArrayList<>();
        Map<String, JsonObject> got = new java.util.HashMap<>();
        for (String u : uuids) {
            Object hit = store.get("mdm1:" + u, 86400);
            if (hit instanceof JsonObject) got.put(u, (JsonObject) hit);
            else if (!missing.contains(u)) missing.add(u);
        }
        for (int k = 0; k < missing.size(); k += 100) {
            StringBuilder q = new StringBuilder(API + "/manga?excludedTags[]=5920b825-4181-4a17-beeb-9918b0ff7a30&limit=100&includes[]=cover_art&includes[]=author&includes[]=artist" + RATINGS);
            for (String u : missing.subList(k, Math.min(missing.size(), k + 100))) q.append("&ids[]=").append(u);
            for (Object o : J.a(get(q.toString()), "data")) {
                String u = J.s(o, "id");
                if (u == null) continue;
                store.put("mdm1:" + u, o);
                got.put(u, (JsonObject) o);
            }
        }
        for (String u : uuids) if (got.containsKey(u)) out.add(got.get(u));
        return out;
    }

    static com.grack.nanojson.JsonArray fresh(Store store, int page, boolean adult) throws IOException {
        String since = java.time.LocalDate.now().minusDays(120) + "T00:00:00";
        String url = API + "/manga?excludedTags[]=5920b825-4181-4a17-beeb-9918b0ff7a30&limit=100&offset=" + (page - 1) * 100 + "&includes[]=cover_art&includes[]=author&includes[]=artist"
                + "&hasAvailableChapters=true&availableTranslatedLanguage[]=en&availableTranslatedLanguage[]=tr&order[followedCount]=desc"
                + "&createdAtSince=" + since + "&contentRating[]=safe&contentRating[]=suggestive" + (adult ? "&contentRating[]=erotica" : "");
        com.grack.nanojson.JsonArray out = J.a(get(url), "data");
        for (Object o : out) if (J.s(o, "id") != null) store.put("mdm1:" + J.s(o, "id"), o);
        return out;
    }

    private static final Map<String, String> BACK = new java.util.HashMap<>();

    static {
        for (Map.Entry<String, String> e : TAGS.entrySet()) BACK.put(e.getValue(), e.getKey());
        BACK.put("Female Harem", "Harem");
        BACK.put("Male Harem", "Reverse Harem");
        BACK.put("Murim", "Martial Arts");
        BACK.put("Cultivation", "Wuxia");
        BACK.put("Ghost", "Ghosts");
        BACK.put("Demons", "Demons");
    }

    private static JsonObject tagIds(Store store) throws IOException {
        Object hit = store.get("mdtags1", 30L * 86400);
        if (hit instanceof JsonObject) return (JsonObject) hit;
        JsonObject out = new JsonObject();
        for (Object t : J.a(get(API + "/manga/tag"), "data")) {
            String name = J.s(J.o(J.o(t, "attributes"), "name"), "en");
            if (name != null && J.s(t, "id") != null) out.put(name.toLowerCase(java.util.Locale.ROOT), J.s(t, "id"));
        }
        if (!out.isEmpty()) store.put("mdtags1", out);
        return out;
    }

    static com.grack.nanojson.JsonArray byTags(Store store, List<String> names, String lang, int page, boolean adult, boolean[] more) throws IOException {
        JsonObject ids = tagIds(store);
        StringBuilder url = new StringBuilder(API + "/manga?limit=30&offset=" + (Math.max(1, page) - 1) * 30
                + "&includes[]=cover_art&includes[]=author&includes[]=artist&order[followedCount]=desc"
                + "&contentRating[]=safe&contentRating[]=suggestive&contentRating[]=erotica" + (adult ? "&contentRating[]=pornographic" : ""));
        for (String n : names) {
            String md = BACK.containsKey(n) ? BACK.get(n) : n;
            String id = J.s(ids, md.toLowerCase(java.util.Locale.ROOT));
            if (id == null) return null;
            url.append("&includedTags[]=").append(id);
        }
        url.append("&excludedTags[]=5920b825-4181-4a17-beeb-9918b0ff7a30");
        for (String t : MINOR_TAGS) url.append("&excludedTags[]=").append(t);
        if (lang == null) url.append("&originalLanguage[]=ja&originalLanguage[]=ko&originalLanguage[]=zh&originalLanguage[]=zh-hk");
        else if (lang.equals("zh")) url.append("&originalLanguage[]=zh&originalLanguage[]=zh-hk");
        else url.append("&originalLanguage[]=").append(lang);
        Object r = get(url.toString());
        com.grack.nanojson.JsonArray out = J.a(r, "data");
        for (Object o : out) if (J.s(o, "id") != null) store.put("mdm1:" + J.s(o, "id"), o);
        more[0] = (Math.max(1, page) - 1) * 30 + out.size() < J.i(r, "total", 0);
        return out;
    }

    static com.grack.nanojson.JsonArray search(Store store, String text, boolean adult, int limit) throws IOException {
        String url = API + "/manga?excludedTags[]=5920b825-4181-4a17-beeb-9918b0ff7a30&limit=" + limit + "&includes[]=cover_art&includes[]=author&includes[]=artist&order[relevance]=desc"
                + "&contentRating[]=safe&contentRating[]=suggestive&contentRating[]=erotica" + (adult ? "&contentRating[]=pornographic" : "")
                + "&title=" + java.net.URLEncoder.encode(text, "UTF-8");
        com.grack.nanojson.JsonArray out = J.a(get(url), "data");
        for (Object o : out) if (J.s(o, "id") != null) store.put("mdm1:" + J.s(o, "id"), o);
        return out;
    }

    static com.grack.nanojson.JsonArray recs(Store store, String uuid) throws IOException {
        String key = "mdrec1:" + uuid;
        Object hit = store.get(key, 3L * 86400);
        if (hit instanceof com.grack.nanojson.JsonArray) return (com.grack.nanojson.JsonArray) hit;
        com.grack.nanojson.JsonArray out = new com.grack.nanojson.JsonArray();
        for (Object o : J.a(get(API + "/manga/" + uuid + "/recommendation"), "data")) {
            double score = J.d(J.o(o, "attributes"), "score", 0);
            for (Object rel : J.a(o, "relationships")) {
                String id = J.s(rel, "id");
                if ("manga".equals(J.s(rel, "type")) && id != null && !id.equals(uuid)) out.add(J.obj("id", id, "score", score));
            }
        }
        store.put(key, out);
        return out;
    }

    static String uuidOf(Store store, int anilist) {
        Object path = store.get("mdcover1:" + anilist, 0);
        if (!(path instanceof String) || !((String) path).startsWith("md:")) return null;
        String p = (String) path;
        int slash = p.indexOf('/');
        return slash > 3 ? p.substring(3, slash) : null;
    }

    static String link(Object md, String key) {
        return J.s(J.o(J.o(md, "attributes"), "links"), key);
    }

    static List<String> creators(Object md) {
        List<String> out = new java.util.ArrayList<>();
        for (Object rel : J.a(md, "relationships")) {
            String t = J.s(rel, "type");
            String id = J.s(rel, "id");
            if (id != null && ("author".equals(t) || "artist".equals(t)) && !out.contains(id)) out.add(id);
        }
        return out;
    }

    static com.grack.nanojson.JsonArray byCreator(Store store, String creator) throws IOException {
        String key = "mdby1:" + creator;
        Object hit = store.get(key, 7L * 86400);
        if (hit instanceof com.grack.nanojson.JsonArray) return (com.grack.nanojson.JsonArray) hit;
        String url = API + "/manga?excludedTags[]=5920b825-4181-4a17-beeb-9918b0ff7a30&limit=20&includes[]=cover_art&includes[]=author&includes[]=artist&order[followedCount]=desc"
                + "&contentRating[]=safe&contentRating[]=suggestive&authorOrArtist=" + creator;
        com.grack.nanojson.JsonArray out = J.a(get(url), "data");
        for (Object o : out) if (J.s(o, "id") != null) store.put("mdm1:" + J.s(o, "id"), o);
        store.put(key, out);
        return out;
    }

    static int anilistOf(Object md) {
        String al = J.s(J.o(J.o(md, "attributes"), "links"), "al");
        if (al == null) return 0;
        try {
            return Integer.parseInt(al.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static String coverFile(Object md) {
        for (Object rel : J.a(md, "relationships")) {
            if ("cover_art".equals(J.s(rel, "type"))) return J.s(J.o(rel, "attributes"), "fileName");
        }
        return null;
    }

    private static String lang(Object titles, String want, boolean suffix) {
        if (titles instanceof JsonObject) {
            for (Map.Entry<String, Object> e : ((JsonObject) titles).entrySet()) {
                if (suffix ? e.getKey().endsWith(want) : e.getKey().equals(want)) return String.valueOf(e.getValue());
            }
        }
        return null;
    }

    private static String alt(com.grack.nanojson.JsonArray alts, String want, boolean suffix) {
        for (Object o : alts) {
            String v = lang(o, want, suffix);
            if (v != null) return v;
        }
        return null;
    }

    static JsonObject toMedia(Object md, int id) {
        JsonObject a = J.oe(md, "attributes");
        JsonObject title = J.oe(a, "title");
        com.grack.nanojson.JsonArray alts = J.a(a, "altTitles");
        String ol = J.s(a, "originalLanguage");
        String en = J.first(lang(title, "en", false), alt(alts, "en", false));
        String ro = J.first(lang(title, "-ro", true), alt(alts, "-ro", true));
        String nat = ol == null ? null : J.first(lang(title, ol, false), alt(alts, ol, false));
        if (en == null && ro == null) {
            for (Map.Entry<String, Object> e : title.entrySet()) {
                ro = String.valueOf(e.getValue());
                break;
            }
        }
        com.grack.nanojson.JsonArray syn = new com.grack.nanojson.JsonArray();
        for (Object o : alts) {
            if (!(o instanceof JsonObject)) continue;
            for (Map.Entry<String, Object> e : ((JsonObject) o).entrySet()) {
                String v = String.valueOf(e.getValue());
                if ((e.getKey().equals("en") || e.getKey().endsWith("-ro")) && !v.equals(en) && !v.equals(ro) && !syn.contains(v) && syn.size() < 6) syn.add(v);
            }
        }
        com.grack.nanojson.JsonArray genres = new com.grack.nanojson.JsonArray();
        com.grack.nanojson.JsonArray tags = new com.grack.nanojson.JsonArray();
        boolean oneshot = false;
        for (Object t : J.a(a, "tags")) {
            String name = J.s(J.o(J.o(t, "attributes"), "name"), "en");
            if (name == null) continue;
            if ("Oneshot".equals(name)) oneshot = true;
            String mapped = TAGS.containsKey(name) ? TAGS.get(name) : name;
            if (GENRES.contains(mapped) || "Mahou Shoujo".equals(mapped)) {
                if (!genres.contains(mapped)) genres.add(mapped);
            } else tags.add(J.obj("name", mapped, "rank", 80, "isMediaSpoiler", false, "isAdult", false));
        }
        String rating = J.s(a, "contentRating");
        boolean adult = "pornographic".equals(rating);
        if (adult) genres.add("Hentai");
        else if ("erotica".equals(rating)) genres.add("Ecchi");
        String country = ol == null ? null : ol.equals("ja") ? "JP" : ol.equals("ko") ? "KR" : ol.startsWith("zh") ? "CN" : null;
        String st = J.s(a, "status");
        String status = "completed".equals(st) ? "FINISHED" : "hiatus".equals(st) ? "HIATUS" : "cancelled".equals(st) ? "CANCELLED" : "RELEASING";
        Integer chapters = null;
        Integer volumes = null;
        if ("FINISHED".equals(status)) {
            try {
                chapters = (int) Double.parseDouble(J.s(a, "lastChapter", ""));
            } catch (NumberFormatException ignored) {
            }
            try {
                volumes = (int) Double.parseDouble(J.s(a, "lastVolume", ""));
            } catch (NumberFormatException ignored) {
            }
        }
        String uuid = J.s(md, "id");
        String file = coverFile(md);
        Integer mal = null;
        try {
            String m = J.s(J.o(a, "links"), "mal");
            if (m != null) mal = Integer.parseInt(m.trim());
        } catch (NumberFormatException ignored) {
        }
        JsonObject desc = J.o(a, "description");
        String text = J.first(lang(desc, "en", false), lang(desc, "tr", false));
        com.grack.nanojson.JsonArray staff = new com.grack.nanojson.JsonArray();
        for (Object rel : J.a(md, "relationships")) {
            String type = J.s(rel, "type");
            String name = J.s(J.o(rel, "attributes"), "name");
            if (name == null || !("author".equals(type) || "artist".equals(type))) continue;
            staff.add(J.obj("name", name, "role", "author".equals(type) ? "Story" : "Art", "image", null));
        }
        return J.obj("id", id, "md", uuid, "title", J.obj("english", en, "romaji", ro, "native", nat), "synonyms", syn,
                "genres", genres, "tags", tags, "isAdult", adult, "countryOfOrigin", country, "format", oneshot ? "ONE_SHOT" : "MANGA",
                "status", status, "chapters", chapters, "volumes", volumes, "startDate", J.obj("year", J.n(a, "year")),
                "coverImage", J.obj("extraLarge", file == null ? null : UPLOADS + uuid + "/" + file + ".512.jpg"), "description", text,
                "idMal", mal, "mdStaff", staff);
    }


    public static String url(String size, String path) {
        String base = UPLOADS + path.substring(3);
        if ("original".equals(size)) return base;
        return "w92".equals(size) ? base + ".256.jpg" : base + ".512.jpg";
    }
}
