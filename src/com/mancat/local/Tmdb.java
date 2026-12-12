package com.mancat.local;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

final class Tmdb {

    static volatile String LANG = "tr-TR";
    static final String API = "https://api.themoviedb.org/3";
    static final String IMG = "https://image.tmdb.org/t/p/";
    private static final Pattern GENERIC = Pattern.compile("^(\\d+\\.\\s*Bölüm|Bölüm\\s*\\d+|Episode\\s*\\d+|第\\s*\\d+\\s*話)$", Pattern.CASE_INSENSITIVE);
    private static final List<String> LANGS = Arrays.asList("ja", "zh", "cn", "ko");
    private static final Pattern SEASON_TAIL = Pattern.compile("[\\s\\p{Z}:\\-]*(\\d+(st|nd|rd|th)\\s+season|season\\s*\\d+|(second|third|final)\\s+season|part\\s*\\d+(\\s*(&|and)\\s*\\d+)?|\\d+(st|nd|rd|th)\\s+cour|cour\\s*\\d+|\\(\\s*(tv|\\d{4})\\s*\\))$|[\\s\\p{Z}:\\-]+(s\\d+|i{2,3}|iv|\\d{1,2}|ova|oad|specials?)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern ARTICLES = Pattern.compile("(?<![\\p{L}\\p{N}_])(the|a|an)(?![\\p{L}\\p{N}_])");
    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");

    private final Store store;
    private final ExecutorService pool;

    Tmdb(Store store, ExecutorService pool) {
        this.store = store;
        this.pool = pool;
    }

    static boolean generic(String t) {
        return t == null || t.trim().isEmpty() || GENERIC.matcher(t.trim()).matches();
    }

    JsonObject get(String path, long ttl, String... kv) throws IOException {
        if (Keys.TMDB.isEmpty()) return new JsonObject();
        TreeMap<String, String> params = new TreeMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) params.put(kv[i], kv[i + 1]);
        String cache = "tmdb:" + path + ":" + params;
        Object hit = store.get(cache, ttl);
        if (hit instanceof JsonObject) return (JsonObject) hit;
        Map<String, String> q = new TreeMap<>(params);
        q.put("api_key", Keys.TMDB);
        Object data = Net.json(API + path + Net.query(q), null, 40);
        JsonObject o = data instanceof JsonObject ? (JsonObject) data : new JsonObject();
        store.put(cache, o);
        return o;
    }

    JsonObject get(String path, String... kv) throws IOException {
        return get(path, 86400 * 3, kv);
    }

    JsonArray search(String query) throws IOException {
        return J.a(get("/search/tv", 86400 * 14, "query", query, "include_adult", "true"), "results");
    }

    JsonObject show(int tv) throws IOException {
        return get("/tv/" + tv, "language", LANG);
    }

    JsonObject season(int tv, int number, String language) throws IOException {
        return get("/tv/" + tv + "/season/" + number, 43200, "language", language);
    }

    JsonObject images(int id, String kind) throws IOException {
        return get("/" + kind + "/" + id + "/images", 86400 * 7, "include_image_language", "null,en,ja");
    }

    JsonObject movie(int id, String language) throws IOException {
        return get("/movie/" + id, "language", language);
    }

    static LocalDate date(String s) {
        try {
            return s == null || s.isEmpty() ? null : LocalDate.parse(s.substring(0, 10));
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean animated(Object r) {
        if (!LANGS.contains(J.s(r, "original_language"))) return false;
        for (Object g : J.a(r, "genre_ids")) if (g instanceof Number && ((Number) g).intValue() == 16) return true;
        return false;
    }

    Integer findMovie(List<String> titles, LocalDate start) throws IOException {
        for (String t : new LinkedHashSet<>(titles)) {
            if (t == null || t.isEmpty()) continue;
            JsonArray results = J.a(get("/search/movie", 86400 * 14, "query", t, "include_adult", "true"), "results");
            for (int i = 0; i < Math.min(8, results.size()); i++) {
                Object r = results.get(i);
                if (!animated(r)) continue;
                LocalDate rel = date(J.s(r, "release_date"));
                if (start != null && rel != null && Math.abs(java.time.temporal.ChronoUnit.DAYS.between(start, rel)) > 120) continue;
                return J.i(r, "id", 0);
            }
        }
        return null;
    }

    Integer find(List<String> titles, LocalDate start) throws IOException {
        List<String> queries = new ArrayList<>();
        for (int i = 0; i < Math.min(2, titles.size()); i++) queries.add(titles.get(i));
        for (int i = 0; i < Math.min(2, titles.size()); i++) queries.add(titles.get(i) == null ? null : baseTitle(titles.get(i)));
        queries.addAll(titles.subList(Math.min(2, titles.size()), titles.size()));
        for (String t : new LinkedHashSet<>(queries)) {
            if (t == null || t.isEmpty()) continue;
            JsonArray results = search(t);
            List<Object> fit = new ArrayList<>();
            for (int i = 0; i < Math.min(8, results.size()); i++) {
                Object r = results.get(i);
                if (!animated(r)) continue;
                LocalDate first = date(J.s(r, "first_air_date"));
                if (start != null && first != null && first.isAfter(start.plusDays(45))) continue;
                fit.add(r);
            }
            for (int mode = 0; mode < 3; mode++)
                for (Object r : fit) if (same(t, r, mode)) return J.i(r, "id", 0);
        }
        return null;
    }

    private boolean same(String query, Object r, int mode) throws IOException {
        boolean strip = mode != 0;
        String q = titleKey(query, strip);
        if (q.isEmpty()) return false;
        if (close(q, titleKey(J.s(r, "name"), strip), mode) || close(q, titleKey(J.s(r, "original_name"), strip), mode)) return true;
        for (Object a : J.a(get("/tv/" + J.i(r, "id", 0) + "/alternative_titles", 86400 * 14), "results"))
            if (close(q, titleKey(J.s(a, "title"), strip), mode)) return true;
        return false;
    }

    private static boolean close(String query, String name, int mode) {
        if (query.isEmpty() || name.isEmpty()) return false;
        if (mode == 2) return name.length() >= 5 && query.startsWith(name);
        return query.equals(name);
    }

    static String baseTitle(String t) {
        t = t == null ? "" : t.trim();
        while (true) {
            String cut = SEASON_TAIL.matcher(t).replaceAll("").trim();
            if (cut.equals(t) || cut.isEmpty()) return t;
            t = cut;
        }
    }

    static String titleKey(String t, boolean strip) {
        String s = strip ? baseTitle(t) : (t == null ? "" : t);
        s = ARTICLES.matcher(s.toLowerCase(java.util.Locale.ROOT)).replaceAll("");
        return NON_WORD.matcher(s).replaceAll("");
    }

    private static JsonObject ep(int season, Object e, Object en) {
        return J.obj("season", season, "number", J.i(e, "episode_number", 0), "title", J.s(e, "name", ""),
                "titleEn", J.s(en, "name", ""), "overview", J.first(J.s(e, "overview"), J.s(en, "overview"), ""),
                "still", J.s(e, "still_path"), "air", J.s(e, "air_date"), "runtime", J.n(e, "runtime"));
    }

    private static Map<Integer, Object> byNumber(JsonObject season) {
        Map<Integer, Object> m = new HashMap<>();
        for (Object e : J.a(season, "episodes")) m.put(J.i(e, "episode_number", 0), e);
        return m;
    }

    Object[] episodes(int tv) throws Exception {
        JsonObject info = show(tv);
        List<Integer> numbers = new ArrayList<>();
        for (Object s : J.a(info, "seasons")) if (J.i(s, "season_number", 0) > 0) numbers.add(J.i(s, "season_number", 0));
        Map<Integer, Future<JsonObject>> tr = new HashMap<>();
        Map<Integer, Future<JsonObject>> en = new HashMap<>();
        for (int n : numbers) {
            tr.put(n, pool.submit(Net.carry(() -> season(tv, n, LANG))));
            en.put(n, pool.submit(Net.carry(() -> season(tv, n, "en-US"))));
        }
        List<JsonObject> out = new ArrayList<>();
        for (int n : numbers) {
            Map<Integer, Object> eng = byNumber(en.get(n).get());
            for (Object e : J.a(tr.get(n).get(), "episodes")) out.add(ep(n, e, eng.get(J.i(e, "episode_number", 0))));
        }
        List<Integer> bare = new ArrayList<>();
        for (JsonObject e : out) {
            int s = J.i(e, "season", 0);
            if (generic(J.s(e, "title")) && generic(J.s(e, "titleEn")) && !bare.contains(s)) bare.add(s);
        }
        if (!bare.isEmpty()) {
            Map<Integer, Future<JsonObject>> ja = new HashMap<>();
            for (int n : bare) ja.put(n, pool.submit(Net.carry(() -> season(tv, n, "ja-JP"))));
            for (JsonObject e : out) {
                int s = J.i(e, "season", 0);
                if (!ja.containsKey(s) || !generic(J.s(e, "title")) || !generic(J.s(e, "titleEn"))) continue;
                Object hit = byNumber(ja.get(s).get()).get(J.i(e, "number", 0));
                e.put("titleJa", J.s(hit, "name", ""));
            }
        }
        return new Object[]{info, out};
    }

    List<JsonObject> specials(int tv) throws IOException {
        Map<Integer, Object> eng = byNumber(season(tv, 0, "en-US"));
        List<JsonObject> out = new ArrayList<>();
        for (Object e : J.a(season(tv, 0, LANG), "episodes")) out.add(ep(0, e, eng.get(J.i(e, "episode_number", 0))));
        return out;
    }

    private static Bitmap image(String url, int max) throws IOException {
        byte[] data = Net.raw(url, null, null, 30, 2);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= max) sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(data, 0, data.length, d);
    }

    Double luma(String url) {
        String key = "luma:" + url;
        Object hit = store.get(key, 0);
        if (hit instanceof Number) return ((Number) hit).doubleValue() >= 0 ? ((Number) hit).doubleValue() : null;
        double v = -1;
        try {
            Bitmap b = image(url, 300);
            if (b != null) {
                int w = Math.max(1, (int) (b.getWidth() * 0.4));
                long sum = 0;
                int n = 0;
                for (int y = 0; y < 40; y++) {
                    for (int x = 0; x < 40; x++) {
                        int p = b.getPixel(x * w / 40, y * b.getHeight() / 40);
                        sum += (299 * ((p >> 16) & 255) + 587 * ((p >> 8) & 255) + 114 * (p & 255)) / 1000;
                        n++;
                    }
                }
                v = Math.round(sum * 10.0 / n) / 10.0;
                b.recycle();
            }
        } catch (Exception e) {
            return null;
        }
        store.put(key, v);
        return v >= 0 ? v : null;
    }

    Object darkLogo(String path) {
        String key = "logodark3:" + path;
        Object hit = store.get(key, 0);
        if (hit != null) return hit;
        Object value;
        try {
            Bitmap b = image(IMG + "w300" + path, 160);
            int total = b.getWidth() * b.getHeight();
            int solid = 0;
            int dark = 0;
            for (int y = 0; y < b.getHeight(); y++) {
                for (int x = 0; x < b.getWidth(); x++) {
                    int p = b.getPixel(x, y);
                    if ((p >>> 24) <= 128) continue;
                    solid++;
                    int r = (p >> 16) & 255, g = (p >> 8) & 255, bl = p & 255;
                    int hi = Math.max(r, Math.max(g, bl)), lo = Math.min(r, Math.min(g, bl));
                    if (hi < 90 && hi - lo < 40) dark++;
                }
            }
            b.recycle();
            value = solid > total * 0.9 || solid == 0 ? "boxed" : (Object) (dark > solid * 0.3);
        } catch (Exception e) {
            return false;
        }
        store.put(key, value);
        return value;
    }

    Object[] poster(JsonObject im, String origin) {
        String local = "CN".equals(origin) || "TW".equals(origin) ? "zh" : "KR".equals(origin) ? "ko" : null;
        List<JsonObject> pref = new ArrayList<>();
        List<JsonObject> extra = new ArrayList<>();
        for (Object p : J.a(im, "posters")) {
            String lang = J.s(p, "iso_639_1");
            if (lang == null || lang.equals("en") || lang.equals("ja")) pref.add((JsonObject) p);
            else if (local != null && local.equals(lang)) extra.add((JsonObject) p);
        }
        pref.sort(Comparator.comparing((JsonObject p) -> J.s(p, "iso_639_1") != null).thenComparing(p -> -J.d(p, "vote_average", 0)));
        extra.sort(Comparator.comparing(p -> -J.d(p, "vote_average", 0)));
        List<JsonObject> picks = new ArrayList<>(pref.subList(0, Math.min(3, pref.size())));
        picks.addAll(extra.subList(0, Math.min(2, extra.size())));
        if (picks.isEmpty()) return new Object[]{null, false};
        JsonObject best = null;
        for (JsonObject p : picks) {
            boolean shot = J.s(p, "iso_639_1") == null && J.d(p, "vote_average", 0) == 0 && J.i(p, "width", 0) < 1000;
            if (shot) continue;
            if (J.i(p, "width", 0) >= 1000) {
                best = p;
                break;
            }
            if (best == null) best = p;
        }
        if (best == null) best = picks.get(0);
        return new Object[]{J.s(best, "file_path"), "en".equals(J.s(best, "iso_639_1"))};
    }

    Object[] art(int id, String kind, String origin, boolean light) throws Exception {
        JsonObject im = images(id, kind);
        List<JsonObject> textless = new ArrayList<>();
        JsonArray every = J.a(im, "backdrops");
        for (Object b : every) if (J.s(b, "iso_639_1") == null && J.i(b, "width", 0) >= 1920) textless.add((JsonObject) b);
        if (textless.isEmpty()) for (Object b : every) if (J.s(b, "iso_639_1") == null) textless.add((JsonObject) b);
        if (textless.isEmpty()) for (Object b : every) textless.add((JsonObject) b);
        textless.sort(Comparator.comparing((JsonObject b) -> -J.d(b, "vote_average", 0)).thenComparing(b -> -J.i(b, "width", 0)));
        List<JsonObject> candidates = textless.subList(0, Math.min(light ? 2 : 4, textless.size()));
        List<Future<Double>> lumas = new ArrayList<>();
        for (JsonObject b : candidates) lumas.add(pool.submit(Net.carry(() -> luma(IMG + "w300" + J.s(b, "file_path")))));
        JsonObject backdrop = null;
        for (int i = 0; i < candidates.size(); i++) {
            JsonObject b = candidates.get(i);
            Double left = lumas.get(i).get();
            JsonObject item = J.obj("path", J.s(b, "file_path"), "width", J.i(b, "width", 0), "leftLuma", left);
            if (backdrop == null) backdrop = item;
            if (left != null && left < 60) {
                backdrop = item;
                break;
            }
        }
        List<JsonObject> logos = new ArrayList<>();
        for (Object l : J.a(im, "logos")) if (J.s(l, "file_path", "").endsWith(".png")) logos.add((JsonObject) l);
        logos.sort(Comparator.comparing((JsonObject l) -> {
            String lang = J.s(l, "iso_639_1");
            return lang == null ? 1 : lang.equals("en") ? 0 : lang.equals("ja") ? 2 : 3;
        }).thenComparing(l -> J.i(l, "width", 0) < 600).thenComparing(l -> -J.d(l, "vote_average", 0)));
        List<JsonObject> picks = new ArrayList<>();
        for (JsonObject l : logos) {
            String lang = J.s(l, "iso_639_1");
            if ((lang == null || lang.equals("en")) && picks.size() < (light ? 3 : 6)) picks.add(l);
        }
        if (picks.isEmpty()) picks.addAll(logos.subList(0, Math.min(3, logos.size())));
        List<Future<Object>> darks = new ArrayList<>();
        for (JsonObject l : picks) darks.add(pool.submit(Net.carry(() -> darkLogo(J.s(l, "file_path")))));
        JsonObject logo = null;
        JsonObject boxed = null;
        for (int i = 0; i < picks.size(); i++) {
            JsonObject l = picks.get(i);
            Object dark = darks.get(i).get();
            JsonObject item = J.obj("path", J.s(l, "file_path"), "width", J.i(l, "width", 0), "height", J.i(l, "height", 0), "dark", Boolean.TRUE.equals(dark));
            if ("boxed".equals(dark)) {
                if (boxed == null) boxed = item;
                continue;
            }
            if (logo == null) logo = item;
            if (Boolean.FALSE.equals(dark)) {
                logo = item;
                break;
            }
        }
        if (boxed != null && (logo == null || J.b(logo, "dark"))) logo = boxed;
        Object[] poster = poster(im, origin);
        return new Object[]{backdrop, logo, poster[0], poster[1]};
    }
}
