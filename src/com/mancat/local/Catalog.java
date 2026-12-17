package com.mancat.local;

import android.content.Context;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class Catalog {

    private static Catalog instance;

    private final Store store;
    private final Tmdb tmdb;
    private final Translate translate;
    private final ExecutorService outer = Executors.newFixedThreadPool(8, daemon("catalog"));
    private final ExecutorService inner = Executors.newCachedThreadPool(daemon("tmdb"));
    private final ExecutorService front = Executors.newCachedThreadPool(daemon("front"));
    private final ExecutorService side = Executors.newFixedThreadPool(4, daemon("side"));
    private final ExecutorService sites = Executors.newFixedThreadPool(24, daemon("sites"));
    private final ExecutorService author = Executors.newCachedThreadPool(daemon("author"));
    private final Map<Integer, Future<String>> overviews = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Future<String>> localizing = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Integer, Object[]> detailing = new HashMap<>();
    private final Map<String, Future<JsonObject>> pending = new HashMap<>();
    private final android.content.SharedPreferences mdIds;

    private final Context app;
    private JsonArray seed;
    private String seedLang;
    private volatile boolean hiddenReal;

    public boolean hiddenReal() {
        return hiddenReal;
    }

    private synchronized JsonArray seed() {
        if (seed != null && Community.lang.equals(seedLang)) return seed;
        JsonArray out = new JsonArray();
        try (java.io.InputStream in = app.getAssets().open("seed/hero.json")) {
            for (Object x : com.grack.nanojson.JsonParser.array().from(in)) {
                if (!(x instanceof JsonObject)) continue;
                JsonObject o = J.copy((JsonObject) x);
                Object ov = o.remove("ov");
                String text = ov instanceof JsonObject ? J.s(ov, Community.lang) : "";
                if (text.isEmpty() && ov instanceof JsonObject) text = J.s(ov, "en");
                o.put("overview", text);
                out.add(o);
            }
        } catch (Exception ignored) {
        }
        java.io.File dir = new java.io.File(app.getCacheDir(), "img");
        dir.mkdirs();
        try {
            String[] names = app.getAssets().list("seed/img");
            if (names != null) for (String n : names) {
                java.io.File f = new java.io.File(dir, n);
                if (f.exists()) continue;
                java.io.File tmp = new java.io.File(dir, n + ".tmp");
                try (java.io.InputStream in = app.getAssets().open("seed/img/" + n); java.io.OutputStream os = new java.io.FileOutputStream(tmp)) {
                    byte[] buf = new byte[16384];
                    int r;
                    while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
                }
                if (!tmp.renameTo(f)) tmp.delete();
            }
        } catch (Exception ignored) {
        }
        seed = out;
        seedLang = Community.lang;
        return out;
    }

    private final Set<String> alTags = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final Set<String> LIST_STOP = new HashSet<>(Arrays.asList("manga", "manhwa", "manhua", "webtoon", "webcomic", "romance", "comedy", "drama", "action",
            "fantasy", "school", "love", "favorite", "favorites", "completed", "reading", "best", "other", "magic", "music", "sports", "horror", "mystery",
            "adventure", "slice of life", "seinen", "shounen", "shoujo", "josei", "full color", "korea", "japan", "china", "comics", "comic", "novel",
            "series", "anime", "manga i", "good", "cute", "funny", "sad", "plot", "art", "short", "long", "female", "male", "girl", "boy", "girls", "boys",
            "heroine", "hero", "protagonist", "lead", "king", "queen", "prince", "princess", "kings", "queens", "main character", "character", "characters", "story", "stories", "life", "world", "time", "family"));
    private static final Map<String, String> LIST_ALIAS = new HashMap<>();

    static {
        LIST_ALIAS.put("femdom", "Female Domination");
        LIST_ALIAS.put("tall girl", "Tall Girl");
        LIST_ALIAS.put("tall girls", "Tall Girl");
        LIST_ALIAS.put("tall woman", "Tall Girl");
        LIST_ALIAS.put("tall women", "Tall Girl");
        LIST_ALIAS.put("tall heroine", "Tall Girl");
        LIST_ALIAS.put("tall heroines", "Tall Girl");
        LIST_ALIAS.put("tall fl", "Tall Girl");
        LIST_ALIAS.put("short ml", "Short Male Lead");
        LIST_ALIAS.put("short guy", "Short Male Lead");
        LIST_ALIAS.put("short guys", "Short Male Lead");
        LIST_ALIAS.put("short king", "Short Male Lead");
        LIST_ALIAS.put("short kings", "Short Male Lead");
        LIST_ALIAS.put("short boy", "Short Male Lead");
        LIST_ALIAS.put("short boys", "Short Male Lead");
        LIST_ALIAS.put("height difference", "Height Difference");
        LIST_ALIAS.put("height gap", "Height Difference");
        LIST_ALIAS.put("bl", "Boys' Love");
        LIST_ALIAS.put("gl", "Yuri");
        LIST_ALIAS.put("girls love", "Yuri");
        LIST_ALIAS.put("villainess", "Villainess");
        LIST_ALIAS.put("crossdressing", "Crossdressing");
        LIST_ALIAS.put("crossdresser", "Crossdressing");
        LIST_ALIAS.put("genderbender", "Gender Bending");
        LIST_ALIAS.put("gender bender", "Gender Bending");
    }

    private static String flat(String x) {
        return " " + x.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim() + " ";
    }

    private Map<String, List<String>> listCatsFrom(List<String> titles) {
        Map<String, String> dict = new HashMap<>();
        for (String l : MuTags.labels(true)) {
            if (MuTags.usage(l) > 2500 && !body(l)) continue;
            dict.put(flat(l).trim(), l);
        }
        for (String t : alTags) dict.put(flat(t).trim(), t);
        for (Map.Entry<String, String> e : LIST_ALIAS.entrySet()) dict.put(e.getKey(), e.getValue());
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (String title : titles) {
            if (title == null || title.isEmpty()) continue;
            String f = flat(title);
            List<String> keys = new ArrayList<>();
            for (Map.Entry<String, String> e : dict.entrySet()) {
                String k = e.getKey();
                if (k.length() < 4 && !LIST_ALIAS.containsKey(k) || LIST_STOP.contains(k) || AniList.GENRES.contains(e.getValue())) continue;
                if (f.contains(" " + k + " ") || f.contains(" " + k + "s ")) keys.add(k);
            }
            for (String k : keys) {
                boolean inner = false;
                for (String o : keys) if (!o.equals(k) && (" " + o + " ").contains(" " + k + " ")) inner = true;
                if (inner) continue;
                List<String> l = out.computeIfAbsent(dict.get(k), x -> new ArrayList<>());
                if (!l.contains(title)) l.add(title);
            }
        }
        return out;
    }

    List<String> listCats(int id) {
        List<String> out = new ArrayList<>();
        Object o = store.get("listcats2:" + id, 0);
        if (o instanceof JsonObject) out.addAll(((JsonObject) o).keySet());
        return out;
    }

    private Catalog(Context c) {
        app = c.getApplicationContext();
        store = new Store(c.getApplicationContext());
        inner.execute(() -> {
            MuTags.load(store);
            List<String> taken = new ArrayList<>(AniList.GENRES);
            JsonArray col = tagCollection();
            if (col != null) for (Object o : col) {
                String n = J.s(o, "name");
                if (n != null) alTags.add(n);
                if (n != null) taken.add(n);
            }
            MuTags.anilist(taken);
        });
        store.forget("purge:nobl1", "%");
        mdIds = c.getApplicationContext().getSharedPreferences("mdids", Context.MODE_PRIVATE);
        Similar.init(c, side);
        tmdb = new Tmdb(store, inner);
        translate = new Translate(store, inner);
        store.trim(30L * 86400);
        seedHome();
    }

    private void seedHome() {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(app.getAssets().open("seed/home.tsv"), java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab > 0) store.putStaleIfMissing(line.substring(0, tab), line.substring(tab + 1));
            }
        } catch (Exception ignored) {
        }
    }

    public static synchronized Catalog get(Context c) {
        if (instance == null) instance = new Catalog(c);
        return instance;
    }

    private static java.util.concurrent.ThreadFactory daemon(String name) {
        return com.mancat.app.Pools.low(name);
    }

    private JsonObject cachedMedia(int id, long ttl) {
        Object m = store.get("media:" + id, ttl);
        return m instanceof JsonObject ? (JsonObject) m : null;
    }

    synchronized int mdId(String uuid) {
        int have = mdIds.getInt("u:" + uuid, 0);
        if (have != 0) return have;
        int id = -1 - (uuid.hashCode() & 0x3fffffff);
        while (mdIds.contains("i:" + id) || mdIds.contains("j:" + id)) id--;
        mdIds.edit().putInt("u:" + uuid, id).putString("i:" + id, uuid).apply();
        return id;
    }

    synchronized int muId(long mu) {
        int have = mdIds.getInt("m:" + mu, 0);
        if (have != 0) return have;
        int id = -0x48000000 - (int) (mu % 0x30000000L);
        while (mdIds.contains("i:" + id) || mdIds.contains("j:" + id)) id--;
        mdIds.edit().putInt("m:" + mu, id).putLong("j:" + id, mu).apply();
        return id;
    }

    synchronized int siteId(String key) {
        int have = mdIds.getInt("s:" + key, 0);
        if (have != 0) return have;
        int id = -0x78000001 - (key.hashCode() & 0x07fffffe);
        while (mdIds.contains("i:" + id) || mdIds.contains("j:" + id) || mdIds.contains("k:" + id)) id--;
        mdIds.edit().putInt("s:" + key, id).putString("k:" + id, key).apply();
        return id;
    }

    String siteOf(int id) {
        return id < 0 ? mdIds.getString("k:" + id, null) : null;
    }

    long muOf(int id) {
        return id < 0 ? mdIds.getLong("j:" + id, 0) : 0;
    }

    private JsonObject adoptMu(JsonObject rec) {
        int id = muId(J.n(rec, "series_id").longValue());
        JsonObject m = MangaUpdates.toMedia(rec, id);
        store.put("media:" + id, m);
        store.put("mdcover1:" + id, "");
        if (J.b(m, "muFull")) store.put("mdalt1:" + id, MangaUpdates.alts(rec));
        return m;
    }

    private JsonArray muOnly(String query, JsonArray shown, int most) {
        JsonArray out = new JsonArray();
        try {
            Set<String> seen = new HashSet<>();
            for (Object o : shown) {
                for (Object n : J.a(o, "names")) seen.add(MangaUpdates.key(String.valueOf(n)));
                seen.add(MangaUpdates.key(J.s(o, "title", "")));
                seen.add(MangaUpdates.key(J.s(o, "romaji", "")));
            }
            String q = MangaUpdates.key(query);
            if (q.length() < 3) return out;
            boolean adult = com.mancat.app.App.prefs().mature();
            for (Object o : MangaUpdates.search(store, query, 10)) {
                if (out.size() >= most) break;
                JsonObject rec = (JsonObject) o;
                if (MangaUpdates.novel(rec) || MangaUpdates.country(rec) == null || J.n(rec, "series_id") == null) continue;
                String title = MangaUpdates.key(J.s(rec, "title", ""));
                String hit = MangaUpdates.key(J.s(rec, "hit", ""));
                String bare = MangaUpdates.key(J.s(rec, "title", "").replaceAll("\\s*\\([^)]*\\)\\s*$", ""));
                if (seen.contains(title) || seen.contains(hit) || seen.contains(bare)) continue;
                if (!title.contains(q) && !hit.contains(q)) continue;
                int id = muId(J.n(rec, "series_id").longValue());
                JsonObject m = cachedMedia(id, 0);
                if (m == null) m = adoptMu(rec);
                if (!adult && J.b(m, "isAdult")) continue;
                seen.add(title);
                out.add(card(m));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private JsonObject mdFresh(int page, String key) throws IOException {
        boolean adult = com.mancat.app.App.prefs().mature();
        JsonArray got = MangaDex.fresh(store, page, adult);
        JsonArray out = new JsonArray();
        for (Object md : got) {
            if (MangaDex.anilistOf(md) > 0) continue;
            String ol = J.s(J.o(md, "attributes"), "originalLanguage", "");
            if (!(ol.equals("ja") || ol.equals("ko") || ol.startsWith("zh"))) continue;
            out.add(card(adopt(md)));
        }
        JsonObject rec = J.obj("shows", out, "next", got.size() >= 100, "page", page);
        if (!out.isEmpty()) store.put(key, rec);
        return rec;
    }

    String mdUuid(int id) {
        return mdIds.getString("i:" + id, null);
    }

    private JsonObject adopt(Object md) {
        String uuid = J.s(md, "id");
        int id = mdId(uuid);
        JsonObject m = MangaDex.toMedia(md, id);
        store.put("media:" + id, m);
        String file = MangaDex.coverFile(md);
        if (file != null) store.put("mdcover1:" + id, "md:" + uuid + "/" + file);
        store.put("mdalt1:" + id, J.a(J.o(md, "attributes"), "altTitles"));
        return m;
    }

    private void mdMedia(List<Integer> ids, Map<Integer, JsonObject> into) throws IOException {
        List<String> uuids = new ArrayList<>();
        for (int id : ids) {
            String u = mdUuid(id);
            if (u != null) uuids.add(u);
            else if (muOf(id) != 0 || siteOf(id) != null) {
                JsonObject m = media(id);
                if (m != null) into.put(id, m);
            }
        }
        if (uuids.isEmpty()) return;
        for (Object md : MangaDex.fetch(store, uuids)) {
            JsonObject m = adopt(md);
            into.put(J.i(m, "id", 0), m);
        }
    }

    private String uuidFor(int id) {
        if (id < 0) {
            String own = mdUuid(id);
            if (own != null) return own;
            Object known = store.get("mdtwin1:" + id, 30L * 86400);
            if (known instanceof String) return ((String) known).isEmpty() ? null : (String) known;
            JsonObject m = cachedMedia(id, 0);
            if (m == null) return null;
            Object mu = store.get("muof1:" + id, 0);
            String muKey = mu instanceof Number && ((Number) mu).longValue() > 0 ? Long.toString(((Number) mu).longValue(), 36) : null;
            try {
                String found = MangaDex.twin(titles(m), muKey);
                store.put("mdtwin1:" + id, found == null ? "" : found);
                com.mancat.app.AppLog.add("mangadex twin for " + id + ": " + (found == null ? "none" : found));
                return found;
            } catch (IOException e) {
                return null;
            }
        }
        String u = MangaDex.uuidOf(store, id);
        if (u != null) return u;
        JsonObject m = cachedMedia(id, 0);
        if (m == null) return null;
        MangaDex.cover(store, id, titles(m));
        return MangaDex.uuidOf(store, id);
    }

    private static final java.util.regex.Pattern SIDE = java.util.regex.Pattern.compile("(?i)doujinshi|\\bdj\\b|anthology|anthologie|fan ?book|art ?book|\\bpixiv\\b|pre-?serialization|\\(one ?shot\\)|\\(prototype\\)");

    private List<Object[]> mdNeighbours(int id, boolean adult, Set<Integer> skip) {
        List<Object[]> out = new ArrayList<>();
        String uuid = uuidFor(id);
        if (uuid == null) return out;
        try {
            JsonArray recs = MangaDex.recs(store, uuid);
            List<String> us = new ArrayList<>();
            Map<String, Double> score = new HashMap<>();
            for (Object r : recs) {
                String u = J.s(r, "id");
                if (u == null) continue;
                us.add(u);
                score.put(u, J.d(r, "score", 0));
            }
            if (us.isEmpty()) return out;
            for (Object md : MangaDex.fetch(store, us)) {
                JsonObject a = J.o(md, "attributes");
                if (!adult && "pornographic".equals(J.s(a, "contentRating"))) continue;
                int al = MangaDex.anilistOf(md);
                int rid = al > 0 ? al : J.i(adopt(md), "id", 0);
                if (rid == 0 || rid == id || skip.contains(rid)) continue;
                out.add(new Object[]{rid, score.get(J.s(md, "id"))});
            }
            out.sort((x, y) -> Double.compare((Double) y[1], (Double) x[1]));
            int flat = 0;
            for (Object[] o : out) if ((Double) o[1] >= 0.99) flat++;
            if (flat > 5) {
                for (Object[] o : out) o[1] = Math.min((Double) o[1], 0.8);
                com.mancat.app.AppLog.add("similar " + id + ": MangaDex list has " + flat + " perfect matches, treated as weak");
            }
            Map<Long, Integer> same = new HashMap<>();
            for (Object[] o : out) same.merge(Math.round((Double) o[1] * 100), 1, Integer::sum);
            int tied = 0;
            for (Object[] o : out) if (same.get(Math.round((Double) o[1] * 100)) >= 4) {
                o[1] = Math.min((Double) o[1], 0.78);
                tied++;
            }
            if (tied > 0) com.mancat.app.AppLog.add("similar " + id + ": " + tied + " MangaDex picks share the same score, treated as weak");
            if (tied >= 4 && tied == out.size()) {
                com.mancat.app.AppLog.add("similar " + id + ": every MangaDex pick ties, list dropped");
                out.clear();
            }
        } catch (IOException ignored) {
        }
        return out;
    }

    private List<int[]> coNeighbours(int id, Set<Integer> skip) {
        List<int[]> out = new ArrayList<>();
        Similar co = Similar.coread();
        if (co == null || id <= 0) return out;
        for (int[] e : co.near(id)) if (e[0] > 0 && e[0] != id && !skip.contains(e[0])) out.add(e);
        return out;
    }

    private JsonArray cards(List<Integer> ids) {
        Map<Integer, JsonObject> media = new HashMap<>();
        List<Integer> al = new ArrayList<>();
        List<Integer> md = new ArrayList<>();
        for (int i : ids) {
            JsonObject m = cachedMedia(i, 24 * 3600);
            if (m != null) media.put(i, m);
            else if (i > 0) al.add(i);
            else md.add(i);
        }
        try {
            if (!md.isEmpty()) mdMedia(md, media);
        } catch (IOException ignored) {
        }
        try {
            if (!al.isEmpty()) {
                Map<String, Object> fresh = new HashMap<>();
                for (Map.Entry<Integer, JsonObject> e : AniList.media(al).entrySet()) {
                    fresh.put("media:" + e.getKey(), e.getValue());
                    media.put(e.getKey(), e.getValue());
                }
                store.putAll(fresh);
            }
        } catch (IOException ignored) {
        }
        JsonArray out = new JsonArray();
        for (int i : ids) {
            JsonObject m = media.get(i);
            if (m == null || "NOT_YET_RELEASED".equals(J.s(m, "status"))) continue;
            out.add(card(m));
        }
        return out;
    }

    private JsonArray mdOnly(Future<JsonArray> found, Set<Integer> have, int most, boolean linked) {
        JsonArray out = new JsonArray();
        try {
            for (Object md : found.get(30, java.util.concurrent.TimeUnit.SECONDS)) {
                if (out.size() >= most) break;
                if (MangaDex.anilistOf(md) > 0 && !linked) continue;
                JsonObject c = mdCard(md);
                int id = J.i(c, "id", 0);
                if (have.contains(id)) continue;
                have.add(id);
                out.add(c);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private JsonObject mdCard(Object md) {
        int al = MangaDex.anilistOf(md);
        JsonObject m = al > 0 ? cachedMedia(al, 0) : null;
        if (m == null) m = al > 0 ? MangaDex.toMedia(md, al) : adopt(md);
        return card(m);
    }

    private JsonObject mdBrowse(int page, String genre, String key) {
        List<String> names = new ArrayList<>();
        String lang = null;
        for (String p : genre.split("\\|")) {
            p = p.trim();
            if (p.isEmpty()) continue;
            if (p.startsWith("staff:") || "Ecchi".equals(p) || "Hentai".equals(p)) return null;
            String c = AniList.COUNTRY.get(p);
            if (c != null) {
                lang = c.equals("JP") ? "ja" : c.equals("KR") ? "ko" : "zh";
                continue;
            }
            if (AniList.ONE_SHOT.equals(p)) {
                names.add("Oneshot");
                continue;
            }
            String[] t = AniList.TAGS.get(p);
            names.add(t != null ? t[0] : p);
        }
        boolean adult = com.mancat.app.App.prefs().mature();
        boolean[] more = {false};
        JsonArray got;
        try {
            got = MangaDex.byTags(store, names, lang, page, adult, more);
        } catch (Exception e) {
            return null;
        }
        if (got == null || got.isEmpty()) return null;
        JsonArray out = new JsonArray();
        Set<Integer> have = new HashSet<>();
        for (Object md : got) {
            JsonObject c = mdCard(md);
            if (!adult && J.b(c, "mature")) continue;
            if (have.add(J.i(c, "id", 0))) out.add(c);
        }
        JsonObject rec = J.obj("shows", out, "next", more[0], "page", page, "partial", true);
        store.put(key, rec);
        return rec;
    }

    private JsonObject media(int id) throws IOException {
        String site = siteOf(id);
        if (site != null) {
            JsonObject m = cachedMedia(id, 0);
            return m != null ? m : siteAgain(site);
        }
        long mu = muOf(id);
        if (mu != 0) {
            JsonObject m = cachedMedia(id, 24 * 3600);
            if (m != null && J.b(m, "muFull")) return m;
            try {
                return adoptMu(MangaUpdates.series(store, mu));
            } catch (IOException e) {
                JsonObject old = cachedMedia(id, 0);
                if (old != null) return old;
                throw e;
            }
        }
        if (id < 0) {
            JsonObject m = cachedMedia(id, 24 * 3600);
            if (m != null && AniList.flagged(m)) return m;
            Map<Integer, JsonObject> got = new HashMap<>();
            mdMedia(Collections.singletonList(id), got);
            return got.containsKey(id) ? got.get(id) : cachedMedia(id, 0);
        }
        JsonObject m = freshMedia(id);
        return m != null ? m : aniMedia(id);
    }

    private final Map<Integer, Object[]> mediaFlight = new HashMap<>();

    private JsonObject freshMedia(int id) {
        JsonObject m = cachedMedia(id, 6 * 3600);
        return m != null && AniList.flagged(m) ? m : null;
    }

    @SuppressWarnings("unchecked")
    private JsonObject aniMedia(int id) throws IOException {
        boolean u = Net.urgent();
        Object[] slot = {null, u};
        Object[] use;
        synchronized (mediaFlight) {
            use = mediaFlight.get(id);
            if (use == null || u && !(Boolean) use[1]) {
                slot[0] = inner.submit(Net.carry(() -> {
                    Net.want(u ? null : () -> freshMedia(id) == null);
                    try {
                        JsonObject got = AniList.media(Collections.singletonList(id)).get(id);
                        if (got != null) store.put("media:" + id, got);
                        return got;
                    } catch (Net.Skipped s) {
                        return freshMedia(id);
                    } finally {
                        Net.want(null);
                        synchronized (mediaFlight) {
                            if (mediaFlight.get(id) == slot) mediaFlight.remove(id);
                        }
                    }
                }));
                mediaFlight.put(id, slot);
                use = slot;
            }
        }
        try {
            return ((Future<JsonObject>) use[0]).get();
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof IOException) throw (IOException) e.getCause();
            throw new IOException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }

    static List<String> titles(JsonObject m) {
        JsonObject t = J.oe(m, "title");
        List<String> out = new ArrayList<>(Arrays.asList(J.s(t, "english"), J.s(t, "romaji")));
        JsonArray syn = J.a(m, "synonyms");
        for (int i = 0; i < Math.min(4, syn.size()); i++) if (syn.get(i) instanceof String) out.add((String) syn.get(i));
        out.add(J.s(t, "native"));
        List<String> clean = new ArrayList<>();
        for (String s : out) if (s != null && !s.trim().isEmpty() && !clean.contains(s)) clean.add(s);
        return clean;
    }

    public JsonObject entry(JsonObject m, boolean full) throws Exception {
        String key = Tmdb.LANG + ":entry5:" + J.i(m, "id", 0) + ":" + (full ? 1 : 0);
        Object hit = store.get(key, 12 * 3600);
        if (hit instanceof JsonObject) return (JsonObject) hit;
        JsonObject rec = build(m, full, true);
        store.put(key, rec);
        return rec;
    }

    private JsonObject pageEntry(JsonObject m) throws Exception {
        String base = Tmdb.LANG + ":entry5:" + J.i(m, "id", 0) + ":";
        for (String end : new String[]{"1", "0", "p"}) {
            Object hit = store.get(base + end, 12 * 3600);
            if (hit instanceof JsonObject) return (JsonObject) hit;
        }
        JsonObject rec = build(m, true, false);
        store.put(base + "p", rec);
        return rec;
    }

    private JsonObject build(JsonObject m, boolean full, boolean withArt) throws Exception {
        JsonObject rec = card(m);
        int id = J.i(m, "id", 0);
        Future<String> cover = inner.submit(Net.carry(() -> MangaDex.cover(store, id, titles(m))));
        JsonObject anime = withArt ? AniList.adaptation(m) : null;
        Integer tv = null;
        if (anime != null) {
            try {
                tv = tmdb.find(titles(anime), AniList.startDate(anime));
            } catch (IOException ignored) {
            }
        }
        rec.put("tmdb", tv);
        if (tv != null) {
            try {
                Object[] art = tmdb.art(tv, "tv", J.s(m, "countryOfOrigin"), !full);
                rec.put("backdrop", art[0]);
                JsonObject logo = (JsonObject) art[1];
                if (logo != null && J.b(logo, "dark")) logo = null;
                if (logo != null) logo.remove("dark");
                rec.put("logo", logo);
            } catch (Exception ignored) {
            }
        }
        try {
            cover.get();
        } catch (Exception ignored) {
        }
        JsonArray names = J.a(rec, "names");
        JsonArray tr = new JsonArray();
        JsonArray raw = new JsonArray();
        for (Object o : MangaDex.alts(store, id)) {
            if (!(o instanceof JsonObject)) continue;
            for (Map.Entry<String, Object> e : ((JsonObject) o).entrySet()) {
                String v = String.valueOf(e.getValue());
                if (("ja".equals(e.getKey()) || "ko".equals(e.getKey()) || "zh".equals(e.getKey()) || "zh-hk".equals(e.getKey())) && !raw.contains(v) && raw.size() < 6) raw.add(v);
                if ("tr".equals(e.getKey()) && !tr.contains(v)) tr.add(v);
                else if (("en".equals(e.getKey()) || e.getKey().endsWith("-ro")) && !names.contains(v) && names.size() < 12) names.add(v);
            }
        }
        rec.put("names", names);
        rec.put("trNames", tr);
        rec.put("rawNames", raw);
        rec.put("posterText", true);
        return rec;
    }

    private static final java.util.regex.Pattern TAG = java.util.regex.Pattern.compile("<[^>]+>");

    static String plain(String html) {
        if (html == null) return "";
        String s = html.replaceAll("(?i)<br\\s*/?>", "\n");
        s = TAG.matcher(s).replaceAll("");
        s = s.replace("&quot;", "\"").replace("&#039;", "'").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&mdash;", "-");
        int cut = s.indexOf("(Source:");
        if (cut > 0) s = s.substring(0, cut);
        s = s.replaceAll("\n{3,}", "\n\n").trim();
        return s;
    }

    private String localized(int id, String english) {
        if (english == null || english.trim().isEmpty() || "en".equals(Community.lang)) return english;
        String[] parts = english.split("\n", -1);
        List<String> src = new ArrayList<>();
        for (String p : parts) if (!p.trim().isEmpty()) src.add(p.trim());
        try {
            List<String> done = translate.google(("tr".equals(Community.lang) ? "overview:" : "overview:" + Community.lang + ":") + id, Community.lang, src);
            StringBuilder b = new StringBuilder();
            int k = 0;
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) b.append('\n');
                if (!parts[i].trim().isEmpty()) b.append(done.get(k++).trim());
            }
            return b.toString();
        } catch (Exception e) {
            return null;
        }
    }

    public JsonObject browse(int page, String query, String genre, String sort) throws Exception {
        return browse(page, query, genre, sort, false);
    }

    public JsonObject browse(int page, String query, String genre, String sort, boolean front) throws Exception {
        List<String> parts = genre.isEmpty() ? new ArrayList<>() : new ArrayList<>(java.util.Arrays.asList(genre.split("\\|")));
        if (parts.isEmpty() && query.trim().length() > 3) {
            for (String l : MuTags.labels(com.mancat.app.App.prefs().mature())) if (flatTag(l).equals(flatTag(query))) {
                parts.add(l);
                break;
            }
        }
        boolean viaMu = false;
        for (String x : parts) if (MuTags.has(x)) viaMu = true;
        if (!viaMu || !query.trim().isEmpty() && !genre.isEmpty()) return browseRaw(page, query, genre, sort, front);
        return muBrowse(page, parts, front);
    }

    private JsonObject muBrowse(int page, List<String> parts, boolean front) throws Exception {
        boolean mature = com.mancat.app.App.prefs().mature();
        String key = "mubrowse3:" + mature + ":" + page + ":" + parts;
        Object hit = store.get(key, 3 * 3600);
        if (hit instanceof JsonObject) return (JsonObject) hit;
        List<String> cats = new ArrayList<>();
        List<String> labs = new ArrayList<>();
        List<String> genres = new ArrayList<>();
        List<String> other = new ArrayList<>();
        String type = null;
        String status = null;
        for (String x : parts) {
            if (MuTags.has(x)) {
                cats.add(MuTags.mu(x));
                labs.add(x);
            } else if (AniList.GENRES.contains(x)) genres.add(x);
            else if ("Manga".equals(x) || "Manhwa".equals(x) || "Manhua".equals(x)) type = x;
            else if (x.startsWith("status:")) status = x.substring(7);
            else if (!"One-Shot".equals(x)) other.add(x);
        }
        JsonObject got = MangaUpdates.category(store, cats, genres, type, page, mature);
        List<JsonObject> rows = new ArrayList<>();
        for (Object o : J.a(got, "rows")) rows.add((JsonObject) o);
        Map<Long, Double> weight = categoryWeight(rows, cats);
        int before = rows.size();
        rows.removeIf(r -> {
            Double w = weight.get(J.n(r, "series_id").longValue());
            return w != null && w < MAIN_CATEGORY;
        });
        rows.sort((x, y) -> Double.compare(weight.getOrDefault(J.n(y, "series_id").longValue(), 0.0), weight.getOrDefault(J.n(x, "series_id").longValue(), 0.0)));
        com.mancat.app.AppLog.add("tag browse " + labs + " page " + page + ": " + rows.size() + " of " + before + " have it as a main theme, " + (before - weight.size()) + " unchecked");
        JsonArray shows = new JsonArray();
        Set<Integer> have = new HashSet<>();
        for (JsonObject rec : rows) {
            long sid = J.n(rec, "series_id").longValue();
            JsonObject m = null;
            Object mapped = store.get("mumapt1:" + sid, 0);
            if (mapped instanceof Number && ((Number) mapped).intValue() > 0) m = cachedMedia(((Number) mapped).intValue(), 0);
            if (m == null) {
                int mid = muId(sid);
                m = cachedMedia(mid, 0);
                if (m == null) m = adoptMu(rec);
            }
            JsonObject card = withCover(card(m));
            int id = J.i(card, "id", 0);
            if (id == 0 || !have.add(id)) continue;
            MuTags.member(id, labs);
            if (!mature && J.b(card, "mature")) continue;
            if (status != null && !status.equals(J.s(card, "status"))) continue;
            if (!other.isEmpty()) {
                Set<String> l = labels(card);
                boolean ok = true;
                for (String x : other) if (!l.contains(x)) ok = false;
                if (!ok) continue;
            }
            shows.add(card);
        }
        JsonObject rec = J.obj("shows", shows, "next", J.b(got, "next"), "page", page);
        store.put(key, rec);
        return rec;
    }

    private static final double MAIN_CATEGORY = 0.4;

    private Map<Long, Double> categoryWeight(List<JsonObject> rows, List<String> cats) {
        Map<Long, Double> out = new HashMap<>();
        if (cats.isEmpty()) return out;
        Map<Long, Future<JsonObject>> jobs = new HashMap<>();
        for (JsonObject r : rows) {
            long sid = J.n(r, "series_id").longValue();
            jobs.put(sid, outer.submit(Net.carry(() -> MangaUpdates.series(store, sid))));
        }
        long until = System.currentTimeMillis() + 8000;
        for (Map.Entry<Long, Future<JsonObject>> e : jobs.entrySet()) {
            JsonObject ser;
            try {
                ser = e.getValue().get(Math.max(1, until - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception x) {
                continue;
            }
            if (ser == null) continue;
            int top = 1;
            for (Object c : J.a(ser, "categories")) top = Math.max(top, MangaUpdates.score(ser, c));
            double least = Double.MAX_VALUE;
            for (String want : cats) {
                int got = 0;
                for (Object c : J.a(ser, "categories")) if (want.equalsIgnoreCase(J.s(c, "category"))) got = MangaUpdates.score(ser, c);
                least = Math.min(least, (double) got / top);
            }
            out.put(e.getKey(), least);
        }
        return out;
    }

    private static int matchTitle(String title, JsonArray media) {
        String want = MangaUpdates.key(title);
        if (want.isEmpty()) return 0;
        for (Object m : media) {
            List<String> names = new ArrayList<>();
            JsonObject t = J.oe(m, "title");
            names.add(J.s(t, "english", ""));
            names.add(J.s(t, "romaji", ""));
            names.add(J.s(t, "native", ""));
            for (Object s : J.a(m, "synonyms")) names.add(String.valueOf(s));
            for (String n : names) {
                String k = MangaUpdates.key(n);
                if (k.isEmpty()) continue;
                if (k.equals(want) || want.length() >= 10 && k.length() >= 10 && (k.startsWith(want) || want.startsWith(k))) return J.i(m, "id", 0);
            }
        }
        return 0;
    }

    public int anilistOfMu(int id, boolean network) {
        long sid = muOf(id);
        if (sid == 0) {
            if (id >= 0) return 0;
            Object c = store.get("alof1:" + id, 30L * 86400);
            if (c instanceof Number) return ((Number) c).intValue();
            if (!network) return 0;
            try {
                String u = uuidFor(id);
                int a = 0;
                if (u != null) for (Object md : MangaDex.fetch(store, java.util.Collections.singletonList(u))) {
                    a = MangaDex.anilistOf(md);
                    break;
                }
                store.put("alof1:" + id, a);
                com.mancat.app.AppLog.add("anilist of " + id + " via mangadex: " + a);
                if (a > 0) MuTags.member(a, MuTags.of(id));
                return a;
            } catch (Exception e) {
                return 0;
            }
        }
        Object m = store.get("mumapt1:" + sid, 30L * 86400);
        if (m instanceof Number) return ((Number) m).intValue();
        if (!network) return 0;
        JsonObject media = cachedMedia(id, 0);
        if (media == null) return 0;
        String title = J.s(J.oe(media, "title"), "english", "").replaceAll("\\s*\\([^)]*\\)\\s*$", "");
        if (title.isEmpty()) return 0;
        try {
            int a = matchTitle(title, AniList.findTitles(java.util.Collections.singletonList(title)).getOrDefault(0, new JsonArray()));
            store.put("mumapt1:" + sid, a);
            if (a > 0) MuTags.member(a, MuTags.of(id));
            return a;
        } catch (Exception e) {
            return 0;
        }
    }

    private final Map<Integer, Future<?>> muJobs = new java.util.concurrent.ConcurrentHashMap<>();

    private long muSeriesOf(int id) {
        try {
            String u = uuidFor(id);
            if (u == null) return 0;
            for (Object md : MangaDex.fetch(store, java.util.Collections.singletonList(u))) {
                String mu = MangaDex.link(md, "mu");
                if (mu == null || mu.isEmpty()) return 0;
                return mu.matches("\\d{6,}") ? 0 : Long.parseLong(mu.trim().toLowerCase(java.util.Locale.ROOT), 36);
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    private boolean muable(int id) {
        return id > 0 || muOf(id) != 0 || mdUuid(id) != null;
    }

    private static final String STILL_LOOKING = "still looking, the result is added below when ready";

    Future<?> muTagsLater(int id) {
        if (!muable(id)) return null;
        return muJobs.computeIfAbsent(id, k -> inner.submit(() -> {
            Object[] was = Trace.scope(id, "Categories");
            try {
                if (store.get("mutagdone5:" + id, 14L * 86400) != null) {
                    Object every = store.get("muall1:" + id, 0);
                    if (every instanceof JsonArray) {
                        List<String> l = new ArrayList<>();
                        for (Object x : (JsonArray) every) l.add(String.valueOf(x));
                        MuTags.member(id, l);
                        return;
                    }
                    long known = store.get("muof1:" + id, 0) instanceof Number ? ((Number) store.get("muof1:" + id, 0)).longValue() : 0;
                    if (known > 0) {
                        List<String> l = new ArrayList<>();
                        for (String cat : MangaUpdates.voted(MangaUpdates.series(store, known), 1)) l.add(MuTags.labelOf(cat));
                        JsonArray ea = new JsonArray();
                        ea.addAll(l);
                        store.put("muall1:" + id, ea);
                        MuTags.member(id, l);
                    }
                    return;
                }
                if (id < 0 && muOf(id) != 0) {
                    muFound(id, muOf(id), "the MangaUpdates series itself #" + Long.toString(muOf(id), 36));
                    return;
                }
                if (store.get("mutagmiss2:" + id, 2L * 86400) != null) {
                    Trace.add(id, "Categories", "MangaUpdates", "none found: an earlier search found nothing, tries again after 2 days");
                    return;
                }
                long direct = muSeriesOf(id);
                if (direct > 0) {
                    muFound(id, direct, "MangaDex link to MangaUpdates #" + Long.toString(direct, 36));
                    return;
                }
                long baka = id > 0 ? bakaMu(id) : 0;
                if (baka > 0) {
                    muFound(id, baka, "MangaBaka link to MangaUpdates #" + Long.toString(baka, 36));
                    return;
                }
                JsonObject m = cachedDetails(id);
                if (m == null) m = cachedMedia(id, 0);
                if (m == null) {
                    store.put("mutagvia1:" + id, "series info was not loaded yet");
                    Trace.add(id, "Categories", "MangaUpdates", "not searched: series info was not loaded yet, tries again on next open");
                    muJobs.remove(id);
                    return;
                }
                JsonObject t = J.oe(m, "title");
                List<String> names = new ArrayList<>();
                for (String n : new String[]{J.s(t, "english"), J.s(t, "romaji")}) if (n != null && !n.isEmpty() && !names.contains(n)) names.add(n);
                for (Object o : J.a(m, "synonyms")) names.add(String.valueOf(o));
                if (names.isEmpty()) {
                    Trace.add(id, "Categories", "MangaUpdates", "not searched: the series has no title to search with");
                    return;
                }
                Set<String> keys = new HashSet<>();
                for (String n : names) keys.add(MangaUpdates.key(n));
                JsonObject pick = null;
                List<String> tried = new ArrayList<>();
                for (String ask : names.subList(0, Math.min(2, names.size()))) {
                    tried.add(ask);
                    for (Object o : MangaUpdates.search(store, ask, 10)) {
                        JsonObject rec = (JsonObject) o;
                        if (MangaUpdates.novel(rec) || J.n(rec, "series_id") == null) continue;
                        String a = MangaUpdates.key(J.s(rec, "title", "").replaceAll("\\s*\\([^)]*\\)\\s*$", ""));
                        String b = MangaUpdates.key(J.s(rec, "hit", ""));
                        if (keys.contains(a) || keys.contains(b)) {
                            pick = rec;
                            break;
                        }
                    }
                    if (pick != null) break;
                }
                String how = "title search on MangaUpdates: ";
                if (pick == null) for (String ask : tried) {
                    int seen = 0;
                    for (Object o : MangaUpdates.search(store, ask, 10)) {
                        JsonObject rec = (JsonObject) o;
                        if (MangaUpdates.novel(rec) || J.n(rec, "series_id") == null) continue;
                        if (++seen > 1) break;
                        double best = 0;
                        for (String n : names) best = Math.max(best, Math.max(MangaUpdates.close(n, J.s(rec, "title", "")), MangaUpdates.close(n, J.s(rec, "hit", ""))));
                        if (best >= 0.75) {
                            pick = rec;
                            how = "close title on MangaUpdates (" + Math.round(best * 100) + "% same words): ";
                            break;
                        }
                    }
                    if (pick != null) break;
                }
                if (pick != null) {
                    muFound(id, J.n(pick, "series_id").longValue(), how + J.s(pick, "title", ""));
                    return;
                }
                store.put("mutagvia1:" + id, "no MangaDex link, title search found no match for " + tried);
                Trace.add(id, "Categories", "MangaUpdates", "none found: no MangaDex link, title search found no match for " + tried);
                store.put("mutagmiss2:" + id, true);
                MuTags.putShown(store, id, new ArrayList<>());
            } catch (Exception e) {
                store.put("mutagvia1:" + id, "failed: " + e.getMessage());
                Trace.add(id, "Categories", "MangaUpdates", "failed: " + e.getMessage() + ", tries again on next open");
                muJobs.remove(id);
            } finally {
                Trace.forget(id, "Categories", STILL_LOOKING);
                Trace.end(was);
            }
        }));
    }

    private long bakaMu(int id) {
        Object known = store.get("bakamu1:" + id, 14L * 86400);
        if (known instanceof Number) return ((Number) known).longValue();
        long out = 0;
        try {
            Object got = Net.json("https://api.mangabaka.org/v1/source/anilist/" + id, null, 1);
            for (Object o : J.a(J.o(got, "data"), "series")) {
                String slug = J.s(J.o(J.o(o, "source"), "manga_updates"), "id");
                if (slug != null && slug.matches("[0-9a-z]{1,12}")) {
                    out = Long.parseLong(slug, 36);
                    break;
                }
            }
        } catch (IOException | RuntimeException e) {
            return 0;
        }
        store.put("bakamu1:" + id, out);
        return out;
    }

    private List<Object[]> listMates(int id, Set<Integer> family, long until) {
        List<Object[]> out = new ArrayList<>();
        JsonArray lists;
        try {
            lists = J.a(stacks(id, Math.max(500, until - 1500 - System.currentTimeMillis())), "stacks");
        } catch (Exception e) {
            return out;
        }
        List<Object[]> pick = new ArrayList<>();
        int order = 0;
        for (Object o : lists) {
            int lid = J.i(o, "id", 0);
            int count = J.i(o, "count", 0);
            order++;
            if (lid == 0 || count > 300) continue;
            if (lid < 0 && (Community.anilist(lid) || Community.goodreads(lid) || Community.bangumi(lid) || Community.kitsu(lid))) continue;
            String title = J.s(o, "title", "");
            if (LOOSE_LIST.matcher(title).find()) continue;
            boolean cat = !listCatsFrom(Collections.singletonList(title)).isEmpty();
            double w = (cat ? 2 : 1) * Math.sqrt(Math.min(1, 40.0 / Math.max(10, count)));
            pick.add(new Object[]{lid, title, w, cat, order});
        }
        pick.sort((x, y) -> {
            int c = Boolean.compare((Boolean) y[3], (Boolean) x[3]);
            return c != 0 ? c : Integer.compare((Integer) x[4], (Integer) y[4]);
        });
        if (pick.size() > 10) pick = new ArrayList<>(pick.subList(0, 10));
        if (pick.isEmpty()) return out;
        List<Future<List<int[]>>> jobs = new ArrayList<>();
        for (Object[] p : pick) jobs.add(front.submit(Net.carry(() -> Community.stack(store, (Integer) p[0]))));
        JsonObject self = cachedMedia(id, 0);
        int selfMal = J.i(self, "idMal", 0);
        Map<Integer, double[]> sum = new LinkedHashMap<>();
        Map<Integer, List<String>> where = new HashMap<>();
        Map<Integer, Boolean> shiki = new HashMap<>();
        int read = 0;
        for (int k = 0; k < jobs.size(); k++) {
            List<int[]> got;
            try {
                got = jobs.get(k).get(Math.max(1, until - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                continue;
            }
            if (got.isEmpty()) continue;
            read++;
            Object[] p = pick.get(k);
            for (int[] r : got) {
                if (r[0] == selfMal) continue;
                double[] v = sum.computeIfAbsent(r[0], x -> new double[2]);
                v[0] += (Double) p[2];
                v[1]++;
                List<String> l = where.computeIfAbsent(r[0], x -> new ArrayList<>());
                if (l.size() < 4) l.add((String) p[1]);
                if ((Integer) p[0] < 0) shiki.put(r[0], true);
            }
        }
        if (Trace.on()) Trace.add(id, "Similar series", "Mancat", "user lists used as a source: read " + read + " of " + pick.size() + " lists, " + sum.size() + " series in them");
        List<Integer> cand = new ArrayList<>();
        for (Map.Entry<Integer, double[]> e : sum.entrySet()) if (e.getValue()[1] >= 2 || e.getValue()[0] >= 1.5) cand.add(e.getKey());
        cand.sort((x, y) -> Double.compare(sum.get(y)[0], sum.get(x)[0]));
        if (cand.size() > 60) cand = cand.subList(0, 60);
        List<int[]> ask = new ArrayList<>();
        for (int i = 0; i < cand.size(); i++) ask.add(new int[]{cand.get(i), i});
        for (Map.Entry<Integer, Integer> e : malToAniList(ask).entrySet()) {
            int al = e.getKey();
            if (family.contains(al)) continue;
            int mal = cand.get(e.getValue());
            double[] v = sum.get(mal);
            double sc = 0.12 + 0.33 * Math.min(1, v[0] / 3);
            String src = Boolean.TRUE.equals(shiki.get(mal)) ? "Shikimori" : "MyAnimeList";
            out.add(new Object[]{al, sc, src + "|in " + (int) v[1] + " user lists with this series: " + where.get(mal)});
        }
        return out;
    }

    private void muFound(int id, long sid, String how) throws IOException {
        List<String> labs = new ArrayList<>();
        for (String cat : MangaUpdates.voted(MangaUpdates.series(store, sid), 0)) {
            String l = MuTags.labelOf(cat);
            if (!labs.contains(l)) labs.add(l);
            if (labs.size() >= 10) break;
        }
        store.put("mumapt1:" + sid, id);
        store.put("muof1:" + id, sid);
        store.put("mutagvia1:" + id, how);
        List<String> every = new ArrayList<>();
        for (String cat : MangaUpdates.voted(MangaUpdates.series(store, sid), 1)) every.add(MuTags.labelOf(cat));
        for (String l : every) if (body(l) && !labs.contains(l)) labs.add(l);
        JsonArray ea = new JsonArray();
        ea.addAll(every);
        store.put("muall1:" + id, ea);
        MuTags.member(id, every);
        MuTags.putShown(store, id, labs);
        store.put("mutagdone5:" + id, true);
        Trace.add(id, "Categories", "MangaUpdates", "found: top 10 by votes via " + how + ": " + labs);
    }

    public List<String> muLate(int id) {
        Future<?> f = muTagsLater(id);
        if (f != null) try {
            f.get(20, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
        return new ArrayList<>(MuTags.shown(id));
    }

    private JsonObject withMu(JsonObject rec, int id) {
        if (!muable(id) || rec == null) return rec;
        Future<?> f = muTagsLater(id);
        if (f != null && !f.isDone() && MuTags.shown(id).isEmpty()) {
            try {
                f.get(300, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception ignored) {
            }
        }
        List<String> mu = MuTags.shown(id);
        if (Trace.on()) {
            Trace.add(id, "Categories", id > 0 ? "AniList" : muOf(id) != 0 ? "MangaUpdates" : "MangaDex", "genres: " + J.a(rec, "genres") + ", tags: " + J.a(rec, "topics"));
            Object how = store.get("mutagvia1:" + id, 0);
            if (mu.isEmpty() && f != null && !f.isDone()) {
                Trace.add(id, "Categories", "MangaUpdates", STILL_LOOKING);
                if (f.isDone()) Trace.forget(id, "Categories", STILL_LOOKING);
            }
            else Trace.add(id, "Categories", "MangaUpdates", mu.isEmpty() ? "none found" + (how != null ? " (" + how + ")" : "") : "top 10 by votes" + (how != null ? " via " + how : "") + ": " + mu);
        }
        if (mu.isEmpty()) return rec;
        JsonObject out = J.copy(rec);
        JsonArray topics = new JsonArray();
        topics.addAll(J.a(rec, "topics"));
        for (String t : mu) if (!topics.contains(t) && !J.a(rec, "genres").contains(t)) topics.add(t);
        out.put("topics", topics);
        return out;
    }

    private JsonObject browseRaw(int page, String query, String genre, String sort, boolean front) throws Exception {
        if (genre.isEmpty() && query.contains("#")) {
            String[] parts = query.split("#");
            String text = parts[0].trim();
            List<String> picked = new ArrayList<>();
            boolean adultOk = com.mancat.app.App.prefs().mature();
            for (int i = 1; i < parts.length; i++) {
                String t = parts[i].trim();
                if (t.isEmpty()) continue;
                String g = genreOf(t);
                if (g == null) {
                    if (!adultOk && (AniList.ADULT.contains(t) || "Hentai".equalsIgnoreCase(t))) continue;
                    g = t;
                }
                if (!picked.contains(g)) picked.add(g);
            }
            if (!picked.isEmpty()) {
                String many = String.join("|", picked);
                String order = sort.isEmpty() ? "popular" : sort;
                return urgently(() -> browseAny(page, text, many, order, front));
            }
        }
        String asked = genre.isEmpty() ? genreOf(query) : null;
        if (asked != null) return urgently(() -> browseAny(page, "", asked, sort.isEmpty() ? "popular" : sort, front));
        String tag = genre.isEmpty() && !query.contains(",") ? tagOf(query) : null;
        if (tag != null) return urgently(() -> browseAny(page, "", tag, sort.isEmpty() ? "popular" : sort, front));
        if (genre.isEmpty() && query.contains(",")) {
            List<String> picked = new ArrayList<>();
            StringBuilder rest = new StringBuilder();
            for (String part : query.split(",")) {
                if (part.trim().isEmpty()) continue;
                String g = genreOf(part);
                if (g != null) {
                    if (!picked.contains(g)) picked.add(g);
                } else {
                    rest.append(rest.length() == 0 ? "" : " ").append(part.trim());
                }
            }
            if (!picked.isEmpty()) {
                String many = String.join("|", picked);
                String text = rest.toString();
                String order = sort.isEmpty() ? "popular" : sort;
                return urgently(() -> browseAny(page, text, many, order, front));
            }
        }
        if (front && page == 1 && !query.trim().isEmpty() && genre.isEmpty()) {
            QUICK.set(true);
            try {
                return urgently(() -> browseAny(page, query, genre, sort, front));
            } finally {
                QUICK.remove();
            }
        }
        return query.trim().isEmpty() && !front ? browseAny(page, query, genre, sort, false) : urgently(() -> browseAny(page, query, genre, sort, front));
    }

    private static final ThreadLocal<Boolean> QUICK = new ThreadLocal<>();
    private final Map<String, Object[]> siteLater = new java.util.concurrent.ConcurrentHashMap<>();

    public JsonObject browseRest(int page, String query, String genre, String sort) throws Exception {
        String key = browseKey(page, query, genre, sort);
        Object[] p = siteLater.remove(key);
        if (p == null) return J.obj("shows", new JsonArray(), "next", false);
        return urgently(() -> {
            @SuppressWarnings("unchecked") Future<JsonObject> found = (Future<JsonObject>) p[0];
            JsonArray quick = (JsonArray) p[2];
            boolean[] partial = {(Boolean) p[4]};
            boolean[] more = {false};
            JsonArray base = new JsonArray();
            base.addAll(quick);
            JsonArray full = siteMerge(base, found, (Long) p[1], (Boolean) p[3], partial, more);
            Set<Integer> had = new HashSet<>();
            for (Object o : quick) had.add(J.i(o, "id", 0));
            JsonArray added = new JsonArray();
            for (Object o : full) if (!had.contains(J.i(o, "id", 0))) added.add(o);
            boolean next = (Boolean) p[5] || more[0];
            JsonObject rec = J.obj("shows", full, "next", next, "page", page);
            if (partial[0]) rec.put("partial", true);
            store.put(key, rec);
            return J.obj("shows", added, "next", next);
        });
    }

    private static final Map<String, String> GENRE_WORDS = new HashMap<>();

    static {
        String[][] words = {
                {"Action", "action"}, {"Adventure", "adventure"}, {"Comedy", "comedy"},
                {"Drama", "drama"}, {"Fantasy", "fantasy"}, {"Horror", "horror"},
                {"Mahou Shoujo", "mahoushoujo", "magicalgirl"}, {"Mecha", "mecha", "mech"},
                {"Music", "music"}, {"Mystery", "mystery"}, {"Psychological", "psychological"},
                {"Romance", "romance"}, {"Sci-Fi", "scifi", "sciencefiction"},
                {"Slice of Life", "sliceoflife"}, {"Sports", "sports", "sport"},
                {"Supernatural", "supernatural"}, {"Thriller", "thriller"},
                {"Ecchi", "ecchi", "etchi"}, {"Hentai", "hentai"},
                {"Manga", "manga"}, {"Manhwa", "manhwa", "webtoon"}, {"Manhua", "manhua"},
                {"Isekai", "isekai"}, {"Harem", "harem"}, {"Reverse Harem", "reverseharem"},
                {"School", "school"}, {"Shounen", "shounen", "shonen"}, {"Shoujo", "shoujo", "shojo"},
                {"Seinen", "seinen"}, {"Josei", "josei"}, {"Military", "military"}, {"Historical", "historical"},
                {"Martial Arts", "martialarts"}, {"Super Power", "superpower", "superpowers"},
                {"Vampire", "vampire"}, {"Time Loop", "timeloop"},
                {"Time Manipulation", "timetravel"}, {"Survival", "survival"},
                {"Magic", "magic"}, {"Gore", "gore"}, {"Idol", "idol"}, {"Iyashikei", "iyashikei"},
                {"Zombie", "zombie"}, {"Detective", "detective"}, {"Revenge", "revenge"},
                {"Villainess", "villainess"}, {"Video Games", "videogames", "videogame"}, {"Food", "food", "cooking"},
                {"Samurai", "samurai"}, {"Ninja", "ninja"}, {"Demons", "demons", "demon"},
                {"Space", "space"}, {"Post-Apocalyptic", "postapocalyptic"},
                {"Dungeon", "dungeon"}, {"Tragedy", "tragedy"},
                {"Reincarnation", "reincarnation"}, {"Murim", "murim"}, {"Cultivation", "cultivation"},
                {"One-Shot", "oneshot"}
        };
        for (String[] w : words) for (int i = 1; i < w.length; i++) GENRE_WORDS.put(w[i], w[0]);
        for (String t : AniList.ADULT) GENRE_WORDS.put(t.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z]", ""), t);
    }

    static String genreOf(String query) {
        String q = query == null ? "" : query.toLowerCase(java.util.Locale.ROOT)
                .replace('ı', 'i').replace('ş', 's').replace('ğ', 'g').replace('ü', 'u').replace('ö', 'o').replace('ç', 'c')
                .replaceAll("[^a-z]", "");
        String g = GENRE_WORDS.get(q);
        if (g != null && AniList.ADULT.contains(g) && !com.mancat.app.App.prefs().mature()) return null;
        return g;
    }

    private <T> T urgently(java.util.concurrent.Callable<T> job) throws Exception {
        if (Net.urgent()) return job.call();
        Net.urgent(true);
        Net.front(true);
        try {
            return job.call();
        } finally {
            Net.front(false);
            Net.urgent(false);
        }
    }

    private JsonObject browseAny(int page, String query, String genre, String sort, boolean front) throws Exception {
        String key = browseKey(page, query, genre, sort);
        Object hit = store.get(key, 3 * 3600);
        if (hit instanceof JsonObject && J.b(hit, "partial") && !(store.get(key, 60) instanceof JsonObject)) hit = null;
        JsonObject rec = hit instanceof JsonObject ? (JsonObject) hit : null;
        if (rec == null && page == 1 && query.isEmpty()) {
            Object old = store.get(key, 0);
            if (old instanceof JsonObject) {
                refreshBrowse(genre, sort, key);
                return (JsonObject) old;
            }
        }
        if (rec == null) {
            Future<JsonObject> f;
            synchronized (pending) {
                f = pending.get(key);
            }
            if (f != null && (!front || f.isDone())) {
                try {
                    rec = f.get();
                } catch (java.util.concurrent.ExecutionException ignored) {
                }
            }
        }
        if (rec == null) rec = browseNow(page, query, genre, sort, key);
        if (query.isEmpty() && genre.isEmpty() && sort.isEmpty() && J.b(rec, "next")) prefetchBrowse(page + 1);
        return rec;
    }

    private static volatile boolean away;

    public static void away(boolean on) {
        away = on;
    }

    private void refreshBrowse(String genre, String sort, String key) {
        if (away) return;
        synchronized (pending) {
            if (pending.containsKey(key)) return;
            pending.put(key, side.submit(() -> {
                try {
                    return browseNow(1, "", genre, sort, key);
                } finally {
                    synchronized (pending) {
                        pending.remove(key);
                    }
                }
            }));
        }
    }

    public static volatile boolean homeFirst = true;

    public void warmBrowse(List<String[]> asks) {
        List<String[]> need = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        List<java.util.concurrent.CompletableFuture<JsonObject>> futures = new ArrayList<>();
        synchronized (pending) {
            for (String[] ask : asks) {
                String g = ask[0];
                if (!g.isEmpty() && !AniList.GENRES.contains(g) && !AniList.COUNTRY.containsKey(g) && !AniList.TAGS.containsKey(g)) continue;
                String key = browseKey(1, "", g, ask[1]);
                if (keys.contains(key) || pending.containsKey(key) || store.get(key, 0) instanceof JsonObject) continue;
                java.util.concurrent.CompletableFuture<JsonObject> f = new java.util.concurrent.CompletableFuture<>();
                pending.put(key, f);
                need.add(ask);
                keys.add(key);
                futures.add(f);
            }
        }
        if (need.isEmpty()) return;
        side.execute(() -> {
            try {
                warmNow(need, keys, futures);
            } finally {
                for (int i = 0; i < futures.size(); i++) {
                    if (futures.get(i).isDone()) continue;
                    synchronized (pending) {
                        pending.remove(keys.get(i), futures.get(i));
                    }
                    futures.get(i).completeExceptionally(new IOException("warm failed"));
                }
            }
        });
    }

    private void warmNow(List<String[]> need, List<String> keys, List<java.util.concurrent.CompletableFuture<JsonObject>> futures) {
        for (int from = 0; from < need.size(); from += 5) {
            int to = Math.min(need.size(), from + 5);
            JsonObject res = null;
            List<String[]> part = need.subList(from, to);
            try {
                res = homeFirst ? urgently(() -> AniList.browseMany(part)) : AniList.browseMany(part);
            } catch (Exception ignored) {
            }
            for (int i = from; i < to; i++) {
                String key = keys.get(i);
                java.util.concurrent.CompletableFuture<JsonObject> f = futures.get(i);
                JsonObject p = res == null ? null : J.o(res, "a" + (i - from));
                JsonArray out = p == null ? new JsonArray() : cardsOf(p);
                if (out.isEmpty()) {
                    synchronized (pending) {
                        pending.remove(key, f);
                    }
                    f.completeExceptionally(new IOException("empty"));
                    continue;
                }
                JsonObject rec = J.obj("shows", out, "next", J.b(J.o(p, "pageInfo"), "hasNextPage"), "page", 1);
                store.put(key, rec);
                synchronized (pending) {
                    pending.remove(key, f);
                }
                f.complete(rec);
            }
        }
    }

    private JsonArray cardsOf(JsonObject res) {
        JsonArray out = new JsonArray();
        for (Object o : J.a(res, "media")) {
            JsonObject m = (JsonObject) o;
            if (cachedMedia(J.i(m, "id", 0), 3 * 3600) == null) store.put("media:" + J.i(m, "id", 0), m);
            out.add(withCover(card(m)));
        }
        return out;
    }

    private static String browseKey(int page, String query, String genre, String sort) {
        return "browse5:" + (com.mancat.app.App.prefs().mature() ? 1 : 0) + ":" + page + ":" + query.toLowerCase() + ":" + genre + ":" + sort;
    }

    private void prefetchBrowse(int page) {
        String key = browseKey(page, "", "", "");
        if (away || store.get(key, 3 * 3600) instanceof JsonObject) return;
        synchronized (pending) {
            if (pending.containsKey(key)) return;
            pending.put(key, side.submit(() -> {
                try {
                    return browseNow(page, "", "", "", key);
                } finally {
                    synchronized (pending) {
                        pending.remove(key);
                    }
                }
            }));
        }
    }

    private List<Integer> detailLike(int id, boolean hentai) {
        List<String> det = new ArrayList<>();
        for (Object o : extraTopics(id)) if (det.size() < 4) det.add(String.valueOf(o));
        List<Integer> out = new ArrayList<>();
        if (det.size() < 2) return out;
        List<List<String>> asks = new ArrayList<>();
        asks.add(det.subList(0, 2));
        if (det.size() > 2) asks.add(java.util.Arrays.asList(det.get(0), det.get(2)));
        if (det.size() > 3) asks.add(java.util.Arrays.asList(det.get(1), det.get(3)));
        List<Future<Integer>> found = new ArrayList<>();
        for (List<String> ask : asks) {
            for (String t : Community.muSearch(store, ask, hentai ? "Hentai" : "Ecchi", 1)) {
                if (found.size() >= 12) break;
                found.add(outer.submit(Net.carry(() -> mdMatch(t, hentai))));
            }
        }
        for (Future<Integer> f : found) {
            try {
                int i = f.get(30, java.util.concurrent.TimeUnit.SECONDS);
                if (i != 0 && i != id && !out.contains(i)) out.add(i);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private Map<String, Double> muVector(int id) {
        Map<String, Double> out = new HashMap<>();
        if (muOf(id) != 0) return muVectorOf(Long.toString(muOf(id), 36));
        String u = uuidFor(id);
        if (u == null) return out;
        try {
            for (Object md : MangaDex.fetch(store, java.util.Collections.singletonList(u))) return muVectorOf(MangaDex.link(md, "mu"));
        } catch (Exception ignored) {
        }
        return out;
    }

    private Map<String, Double> muVectorOf(String mu) {
        Map<String, Double> out = new HashMap<>();
        for (Object[] c : Community.muCategories(store, mu)) if ((Integer) c[1] > 0) out.put((String) c[0], Math.log1p((Integer) c[1]));
        return out;
    }

    private static double cosine(Map<String, Double> a, Map<String, Double> b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        double shared = 0;
        for (Map.Entry<String, Double> e : a.entrySet()) {
            Double w = b.get(e.getKey());
            if (w != null) shared += Math.min(e.getValue(), w);
        }
        double na = 0;
        double nb = 0;
        for (double w : a.values()) na += w;
        for (double w : b.values()) nb += w;
        return shared / Math.sqrt(na * nb);
    }

    public void clearCache() {
        store.clear();
        seedHome();
    }

    private JsonObject muBrowse(int page, String category, String key) throws Exception {
        List<String> titles = Community.muSearch(store, java.util.Collections.singletonList(category), null, page);
        List<Future<Integer>> found = new ArrayList<>();
        for (String t : titles) found.add(outer.submit(Net.carry(() -> mdMatch(t))));
        List<Integer> ids = new ArrayList<>();
        for (Future<Integer> f : found) {
            try {
                int i = f.get(30, java.util.concurrent.TimeUnit.SECONDS);
                if (i != 0 && !ids.contains(i)) ids.add(i);
            } catch (Exception ignored) {
            }
        }
        JsonArray out = new JsonArray();
        for (Object o : cards(ids)) out.add(o instanceof JsonObject ? withCover((JsonObject) o) : o);
        JsonObject rec = J.obj("shows", out, "next", titles.size() >= 25, "page", page);
        if (!out.isEmpty()) store.put(key, rec);
        return rec;
    }

    private JsonObject browseNow(int page, String query, String genre, String sort, String key) throws Exception {
        if ("mdnew".equals(sort)) return mdFresh(page, key);
        boolean siteOnly = false;
        for (String g : genre.split("\\|")) if (SiteTags.only(g)) siteOnly = true;
        boolean mu = !siteOnly && query.isEmpty() && !genre.isEmpty() && !genre.startsWith("staff:") && !genre.startsWith("status:") && !genre.contains("|") && !AniList.GENRES.contains(genre)
                && !AniList.COUNTRY.containsKey(genre) && !AniList.TAGS.containsKey(genre) && !AniList.ONE_SHOT.equals(genre);
        boolean searching = !query.isEmpty() && page == 1;
        boolean adult = com.mancat.app.App.prefs().mature();
        Future<JsonArray> mdFound = searching ? front.submit(Net.carry(() -> MangaDex.search(store, query, adult, 20))) : null;
        Future<List<Integer>> mdIds = searching ? front.submit(Net.carry(() -> MangaDex.anilistIds(query))) : null;
        if (searching && MangaUpdates.key(query).length() >= 3) front.submit(Net.carry(() -> MangaUpdates.search(store, query, 10)));
        boolean plain = query.isEmpty() && genre.isEmpty() && sort.isEmpty() && !com.mancat.app.Data.saving();
        String tagText = (query.isEmpty() || siteOnly) && adult ? adultWords(genre) : null;
        long siteUntil = System.currentTimeMillis() + (tagText != null ? 8000 : 5000);
        String siteAsk = siteOnly && tagText != null ? (query.trim() + " " + tagText).trim() : null;
        Future<JsonObject> siteFound = siteAsk != null ? front.submit(Net.carry(() -> siteCards(page, siteAsk, siteUntil, true))) : plain || !query.isEmpty() && com.mancat.engine.source.TitleMatch.normalize(query).length() >= 3
                ? front.submit(Net.carry(() -> siteCards(page, query, siteUntil, false)))
                : tagText != null ? front.submit(Net.carry(() -> siteCards(page, tagText, siteUntil, true))) : null;
        boolean[] partial = {false};
        IOException aniFail = null;
        JsonObject res;
        try {
            res = siteOnly ? J.obj("media", new JsonArray(), "pageInfo", J.obj("hasNextPage", false)) : AniList.browse(page, query, genre, sort);
        } catch (IOException e) {
            if (!mu && !searching) {
                JsonObject alt = query.isEmpty() ? mdBrowse(page, genre, key) : null;
                if (alt != null) return alt;
                throw e;
            }
            if (searching) aniFail = e;
            res = new JsonObject();
        }
        if (mu && J.a(res, "media").isEmpty()) return muBrowse(page, genre, key);
        JsonArray out = cardsOf(res);
        if (!query.isEmpty() && page == 1) out = exactFirst(out, query);
        if (!query.isEmpty() && page == 1 && out.size() < 3 && aniFail == null) fuzzy(mdIds, out);
        if (!query.isEmpty() && page == 1) {
            Set<Integer> have = new HashSet<>();
            for (Object o : out) have.add(J.i(o, "id", 0));
            out.addAll(mdOnly(mdFound, have, aniFail != null ? 20 : 12, aniFail != null));
            if (out.size() < 8) out.addAll(muOnly(query, out, 6));
        }
        boolean[] more = {false};
        if (aniFail != null && !out.isEmpty()) partial[0] = true;
        if (Boolean.TRUE.equals(QUICK.get()) && siteFound != null && !out.isEmpty()) {
            if (siteLater.size() > 6) siteLater.clear();
            boolean aniNext = J.b(J.o(res, "pageInfo"), "hasNextPage");
            siteLater.put(key, new Object[]{siteFound, siteUntil + 4000, out, plain || tagText != null, partial[0], aniNext});
            return J.obj("shows", out, "next", aniNext, "page", page, "later", true);
        }
        out = siteMerge(out, siteFound, siteUntil + 4000, plain || tagText != null, partial, more);
        if (aniFail != null) {
            if (out.isEmpty()) throw aniFail;
            partial[0] = true;
        }
        boolean next = J.b(J.o(res, "pageInfo"), "hasNextPage") || (!query.isEmpty() || tagText != null) && more[0];
        JsonObject rec = J.obj("shows", out, "next", next, "page", page);
        if (partial[0]) rec.put("partial", true);
        store.put(key, rec);
        return rec;
    }

    private static final java.util.regex.Pattern SITE_ALT = java.util.regex.Pattern.compile("\\s*[,;/|•]\\s*|\\s+-\\s+");

    private JsonObject siteAgain(String key) throws IOException {
        int cut = key.indexOf('|');
        if (cut <= 0) throw new IOException("bad site key");
        String sid = key.substring(0, cut);
        com.mancat.engine.source.SourceInfo info = com.mancat.app.Sources.info(sid);
        com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(sid);
        if (info == null || src == null) throw new IOException("source gone: " + sid);
        com.mancat.engine.source.Manga m = new com.mancat.engine.source.Manga();
        m.sourceId = sid;
        m.url = key.substring(cut + 1);
        com.mancat.engine.source.Manga full = siteDetails(info, src, m);
        if (full == null) throw new IOException("site details failed");
        return adoptSite(info, full);
    }

    private static com.mancat.engine.source.Manga siteDetails(com.mancat.engine.source.SourceInfo info, com.mancat.engine.source.MangaSource src, com.mancat.engine.source.Manga m) {
        try {
            com.mancat.engine.source.Manga full = src.details(m);
            if (full == null) return null;
            if (full.sourceId == null || full.sourceId.isEmpty()) full.sourceId = info.id;
            if (full.url == null || full.url.isEmpty()) full.url = m.url;
            if (full.title == null || full.title.trim().isEmpty()) full.title = m.title;
            if ((full.thumbnailUrl == null || full.thumbnailUrl.isEmpty()) && m.thumbnailUrl != null) full.thumbnailUrl = m.thumbnailUrl;
            return full.title == null || full.title.trim().isEmpty() ? null : full;
        } catch (Exception e) {
            return null;
        }
    }

    private JsonObject adoptSite(com.mancat.engine.source.SourceInfo info, com.mancat.engine.source.Manga m) {
        return siteMedia(info, m, true);
    }

    private JsonObject siteMedia(com.mancat.engine.source.SourceInfo info, com.mancat.engine.source.Manga m, boolean keep) {
        String key = info.id + "|" + m.url;
        int id = siteId(key);
        JsonArray genres = new JsonArray();
        boolean adult = info.nsfw;
        for (String g : m.genres) {
            String t = g == null ? "" : g.trim();
            if (t.equalsIgnoreCase("hentai") || t.equalsIgnoreCase("adult") || t.equalsIgnoreCase("smut") || t.equalsIgnoreCase("+18") || t.equals("18+")) adult = true;
            for (String a : AniList.GENRES) if (a.equalsIgnoreCase(t) && !genres.contains(a)) genres.add(a);
        }
        if (adult && !genres.contains("Hentai")) genres.add("Hentai");
        JsonArray syn = new JsonArray();
        if (m.altTitle != null) for (String a : SITE_ALT.split(m.altTitle)) {
            String t = a.trim();
            if (t.length() >= 2 && !t.equalsIgnoreCase(m.title) && !syn.contains(t) && syn.size() < 6) syn.add(t);
        }
        String country = "ja".equals(info.lang) ? "JP" : "ko".equals(info.lang) ? "KR" : info.lang.startsWith("zh") ? "CN" : null;
        if (country == null) country = siteCountry(info, m.genres);
        String status = m.status == com.mancat.engine.source.Manga.Status.ONGOING ? "RELEASING"
                : m.status == com.mancat.engine.source.Manga.Status.COMPLETED ? "FINISHED"
                : m.status == com.mancat.engine.source.Manga.Status.HIATUS ? "HIATUS"
                : m.status == com.mancat.engine.source.Manga.Status.CANCELLED ? "CANCELLED" : null;
        JsonArray staff = new JsonArray();
        if (m.author != null && !m.author.trim().isEmpty()) staff.add(J.obj("name", m.author.trim(), "role", "Story", "image", null));
        if (m.artist != null && !m.artist.trim().isEmpty() && !m.artist.trim().equals(m.author == null ? "" : m.author.trim())) staff.add(J.obj("name", m.artist.trim(), "role", "Art", "image", null));
        String desc = m.description == null || m.description.trim().isEmpty() ? null : m.description.trim();
        JsonObject media = J.obj("id", id, "site", key, "title", J.obj("english", DoujinTags.fixText(m.title.trim()), "romaji", null, "native", null), "synonyms", syn,
                "genres", genres, "tags", new JsonArray(), "isAdult", adult, "countryOfOrigin", country,
                "format", "MANGA", "status", status, "chapters", null, "volumes", null,
                "startDate", J.obj("year", null), "coverImage", J.obj("extraLarge", m.thumbnailUrl == null || m.thumbnailUrl.isEmpty() ? null : m.thumbnailUrl),
                "description", desc, "idMal", null, "mdStaff", staff, "siteFull", true);
        JsonArray siteTags = new JsonArray();
        siteTags.addAll(DoujinTags.tags(m.genres));
        List<String> artists = new ArrayList<>(m.artists);
        List<String> groups = new ArrayList<>(m.groups);
        List<String> parodies = new ArrayList<>(m.parodies);
        String[] head = DoujinTags.creators(m.title);
        if (head[1] == null) head = DoujinTags.creators(m.altTitle);
        if (groups.isEmpty() && head[0] != null) groups.addAll(DoujinTags.names(head[0]));
        if (artists.isEmpty() && head[1] != null) artists.addAll(DoujinTags.names(head[1]));
        if (artists.isEmpty() && groups.isEmpty()) {
            artists.addAll(DoujinTags.names(m.artist));
            for (String a : DoujinTags.names(m.author)) if (!artists.contains(a)) artists.add(a);
        }
        if (parodies.isEmpty()) {
            String p = DoujinTags.parody(m.title);
            if (p == null) p = DoujinTags.parody(m.altTitle);
            if (p != null) parodies.add(p);
        }
        JsonArray pa = new JsonArray();
        for (String p : parodies) if (!"original".equalsIgnoreCase(p.trim())) pa.add(p);
        JsonArray ar = new JsonArray();
        ar.addAll(artists);
        JsonArray gr = new JsonArray();
        gr.addAll(groups);
        media.put("siteTags", siteTags);
        media.put("siteArtists", ar);
        media.put("siteGroups", gr);
        media.put("siteParodies", pa);
        if (!keep) return media;
        store.put("media:" + id, media);
        store.put("mdcover1:" + id, "");
        com.mancat.source.Finder.seed(id, info.id, m);
        return media;
    }

    private List<com.mancat.engine.source.SourceInfo> sitePick(boolean search) {
        boolean adult = com.mancat.app.App.prefs().mature();
        List<com.mancat.engine.source.SourceInfo> en = new ArrayList<>();
        List<com.mancat.engine.source.SourceInfo> lewd = new ArrayList<>();
        for (com.mancat.engine.source.SourceInfo s : com.mancat.app.Sources.all()) {
            if (!"en".equals(s.lang)) continue;
            com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(s.id);
            if (src == null || search && !src.supportsSearch()) continue;
            if (s.nsfw) {
                if (adult && search) lewd.add(s);
            } else en.add(s);
        }
        java.util.Comparator<com.mancat.engine.source.SourceInfo> best = (a, b) -> com.mancat.app.Sources.quality(b.id) - com.mancat.app.Sources.quality(a.id);
        en.sort(best);
        lewd.sort(best);
        List<com.mancat.engine.source.SourceInfo> out = new ArrayList<>();
        out.addAll(en.subList(0, Math.min(search ? 10 : 5, en.size())));
        out.addAll(lewd);
        return out;
    }

    private List<Object[]> siteFetch(int page, String query, long deadline, boolean[] partial, boolean[] more, boolean doujinOnly) {
        List<com.mancat.engine.source.SourceInfo> pick = sitePick(!query.isEmpty());
        if (doujinOnly) pick.removeIf(s -> !doujinSite(s));
        List<Future<List<com.mancat.engine.source.Manga>>> jobs = new ArrayList<>();
        for (com.mancat.engine.source.SourceInfo s : pick) {
            com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(s.id);
            jobs.add(sites.submit(() -> {
                com.mancat.engine.source.MangaSource.MangaPage p = query.isEmpty() ? src.popular(page) : src.search(query, page);
                if (p != null && p.hasNext && p.items != null && !p.items.isEmpty()) more[0] = true;
                return p == null || p.items == null ? Collections.<com.mancat.engine.source.Manga>emptyList() : p.items;
            }));
        }
        List<List<Object[]>> per = new ArrayList<>();
        for (int i = 0; i < jobs.size(); i++) {
            List<Object[]> got = new ArrayList<>();
            try {
                long left = Math.max(1, deadline - System.currentTimeMillis());
                for (com.mancat.engine.source.Manga m : jobs.get(i).get(left, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                    if (m.sourceId == null || m.sourceId.isEmpty()) m.sourceId = pick.get(i).id;
                    got.add(new Object[]{pick.get(i), m});
                }
            } catch (java.util.concurrent.TimeoutException e) {
                partial[0] = true;
                jobs.get(i).cancel(true);
            } catch (Exception e) {
                jobs.get(i).cancel(true);
            }
            per.add(got);
        }
        List<Object[]> out = new ArrayList<>();
        for (int k = 0; ; k++) {
            boolean any = false;
            for (List<Object[]> l : per) if (k < l.size()) {
                out.add(l.get(k));
                any = true;
            }
            if (!any) return out;
        }
    }

    private int mdResolve(String key, com.mancat.engine.source.Manga m) throws IOException {
        Set<String> want = new HashSet<>();
        want.add(key);
        if (m.altTitle != null) for (String a : SITE_ALT.split(m.altTitle)) {
            String t = com.mancat.engine.source.TitleMatch.normalize(a);
            if (t.length() >= 3) want.add(t);
        }
        for (Object o : MangaDex.titleSearch(m.title)) {
            int al = MangaDex.anilistOf(o);
            if (al <= 0) continue;
            JsonObject at = J.o(o, "attributes");
            List<String> names = new ArrayList<>();
            JsonObject title = J.o(at, "title");
            if (title != null) for (Object v : title.values()) names.add(String.valueOf(v));
            for (Object alt : J.a(at, "altTitles")) if (alt instanceof JsonObject) for (Object v : ((JsonObject) alt).values()) names.add(String.valueOf(v));
            boolean hit = false;
            for (String n : names) if (want.contains(com.mancat.engine.source.TitleMatch.normalize(n))) hit = true;
            if (!hit) continue;
            for (Object tag : J.a(at, "tags")) {
                String tn = J.s(J.o(J.o(tag, "attributes"), "name"), "en");
                if ("Boys' Love".equals(tn) || "Girls' Love".equals(tn)) return -1;
            }
            return al;
        }
        return 0;
    }

    private static String adultWords(String genre) {
        if (genre == null || genre.isEmpty() || genre.startsWith("staff:")) return null;
        List<String> words = new ArrayList<>();
        boolean lewd = false;
        for (String g : genre.split("\\|")) {
            if (g.isEmpty() || AniList.COUNTRY.containsKey(g) || "Hentai".equals(g)) continue;
            if (AniList.ADULT.contains(g) || SiteTags.only(g)) lewd = true;
            String w = DoujinTags.canon(g);
            if (!w.isEmpty() && !words.contains(w)) words.add(w);
        }
        return lewd && !words.isEmpty() ? String.join(" ", words) : null;
    }

    private JsonObject siteCards(int page, String query, long deadline, boolean doujinOnly) {
        long cutoff = deadline + 3500;
        boolean[] partial = {false};
        boolean[] more = {false};
        List<Object[]> got = siteFetch(page, query, deadline, partial, more, doujinOnly);
        String q = com.mancat.engine.source.TitleMatch.normalize(query);
        Map<String, Object[]> byKey = new LinkedHashMap<>();
        for (Object[] e : got) {
            com.mancat.engine.source.Manga m = (com.mancat.engine.source.Manga) e[1];
            if (m.title == null || m.url == null || m.url.isEmpty()) continue;
            if (com.mancat.engine.source.ContentFilter.blocked(m)) continue;
            String k = com.mancat.engine.source.TitleMatch.normalize(m.title);
            if (k.length() < 2 || byKey.containsKey(k)) continue;
            boolean tagged = doujinSite((com.mancat.engine.source.SourceInfo) e[0]);
            if (!tagged && !q.isEmpty() && !k.contains(q) && !com.mancat.engine.source.TitleMatch.normalize(m.altTitle).contains(q)) continue;
            byKey.put(k, e);
        }
        List<String> need = new ArrayList<>();
        for (Map.Entry<String, Object[]> e : byKey.entrySet()) {
            if (doujinSite((com.mancat.engine.source.SourceInfo) e.getValue()[0])) continue;
            if (!(store.get("site2al1:" + e.getKey(), 7L * 86400) instanceof Number)) need.add(e.getKey());
        }
        for (int i = 0; i < need.size(); i += 20) {
            List<String> part = need.subList(i, Math.min(i + 20, need.size()));
            if (cutoff - 2000 - System.currentTimeMillis() <= 0) {
                partial[0] = true;
                break;
            }
            Map<String, Future<Integer>> jobs = new LinkedHashMap<>();
            for (String k : part) {
                com.mancat.engine.source.Manga m = (com.mancat.engine.source.Manga) byKey.get(k)[1];
                jobs.put(k, inner.submit(Net.carry(() -> mdResolve(k, m))));
            }
            boolean miss = false;
            for (Map.Entry<String, Future<Integer>> e : jobs.entrySet()) {
                long wait = Math.max(1, cutoff - 2000 - System.currentTimeMillis());
                try {
                    store.put("site2al1:" + e.getKey(), e.getValue().get(wait, java.util.concurrent.TimeUnit.MILLISECONDS));
                } catch (Exception x) {
                    e.getValue().cancel(true);
                    miss = true;
                }
            }
            if (miss) {
                partial[0] = true;
                break;
            }
        }
        List<Object> order = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();
        Map<String, Future<JsonObject>> details = new HashMap<>();
        for (Map.Entry<String, Object[]> e : byKey.entrySet()) {
            if (doujinSite((com.mancat.engine.source.SourceInfo) e.getValue()[0])) {
                com.mancat.engine.source.SourceInfo info = (com.mancat.engine.source.SourceInfo) e.getValue()[0];
                com.mancat.engine.source.Manga m = (com.mancat.engine.source.Manga) e.getValue()[1];
                JsonObject have = cachedMedia(siteId(info.id + "|" + m.url), 3L * 86400);
                order.add(have != null && J.b(have, "siteFull") ? have : siteMedia(info, m, false));
                continue;
            }
            Object v = store.get("site2al1:" + e.getKey(), 0);
            int al;
            if (v instanceof Number) al = ((Number) v).intValue();
            else continue;
            if (al > 0) {
                if (!ids.contains(al)) {
                    ids.add(al);
                    order.add(al);
                }
            } else if (al == 0) {
                com.mancat.engine.source.SourceInfo info = (com.mancat.engine.source.SourceInfo) e.getValue()[0];
                com.mancat.engine.source.Manga m = (com.mancat.engine.source.Manga) e.getValue()[1];
                int sid = siteId(info.id + "|" + m.url);
                JsonObject have = cachedMedia(sid, 3L * 86400);
                if (have != null && J.b(have, "siteFull")) {
                    order.add(have);
                    continue;
                }
                com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(info.id);
                if (src == null) continue;
                details.put(e.getKey(), sites.submit(Net.carry(() -> {
                    com.mancat.engine.source.Manga full = siteDetails(info, src, m);
                    if (full == null || com.mancat.engine.source.ContentFilter.blocked(full)) return null;
                    return adoptSite(info, full);
                })));
                order.add(e.getKey());
            }
        }
        Map<Integer, JsonObject> media = new HashMap<>();
        List<Integer> missing = new ArrayList<>();
        for (int id : ids) {
            JsonObject m = cachedMedia(id, 24 * 3600);
            if (m != null) media.put(id, m);
            else missing.add(id);
        }
        for (int i = 0; i < missing.size(); i += 25) {
            List<Integer> part = missing.subList(i, Math.min(i + 25, missing.size()));
            JsonArray res = null;
            long left = cutoff - 1000 - System.currentTimeMillis();
            if (left > 0) {
                Future<JsonArray> f = front.submit(Net.carry(() -> AniList.byIds(part)));
                try {
                    res = f.get(left, java.util.concurrent.TimeUnit.MILLISECONDS);
                } catch (Exception e) {
                    f.cancel(true);
                }
            }
            if (res == null) {
                partial[0] = true;
                break;
            }
            for (Object o : res) {
                JsonObject m = (JsonObject) o;
                store.put("media:" + J.i(m, "id", 0), m);
                media.put(J.i(m, "id", 0), m);
            }
        }
        JsonArray out = new JsonArray();
        for (Object o : order) {
            if (o instanceof Integer) {
                JsonObject m = media.get(o);
                if (m != null) out.add(card(m));
            } else if (o instanceof JsonObject) {
                out.add(card((JsonObject) o));
            } else {
                JsonObject m;
                try {
                    m = details.get(o).get(Math.max(1, cutoff - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
                } catch (java.util.concurrent.TimeoutException x) {
                    partial[0] = true;
                    Object[] e = byKey.get(o);
                    out.add(card(siteMedia((com.mancat.engine.source.SourceInfo) e[0], (com.mancat.engine.source.Manga) e[1], false)));
                    continue;
                } catch (Exception x) {
                    continue;
                }
                if (m != null) out.add(card(m));
            }
        }
        return J.obj("shows", out, "partial", partial[0], "more", more[0]);
    }

    private static String siteCountry(com.mancat.engine.source.SourceInfo info, List<String> raw) {
        Set<String> t = new HashSet<>();
        for (String g : raw) if (g != null) t.add(g.trim().toLowerCase(java.util.Locale.ROOT));
        if (t.contains("western")) return null;
        if (t.contains("manhwa") || t.contains("webtoon") || t.contains("korean")) return "KR";
        if (t.contains("manhua")) return "CN";
        if (t.contains("manga") || t.contains("doujinshi") || info != null && doujinSite(info)) return "JP";
        return null;
    }

    private static String siteCountry(JsonObject m) {
        String key = J.s(m, "site");
        int bar = key == null ? -1 : key.indexOf('|');
        if (bar <= 0) return null;
        com.mancat.engine.source.SourceInfo info = com.mancat.app.Sources.info(key.substring(0, bar));
        return siteCountry(info, strings(J.a(m, "siteTags")));
    }

    private static boolean doujinSite(com.mancat.engine.source.SourceInfo info) {
        com.mancat.engine.source.MangaSource src = info.nsfw ? com.mancat.app.Sources.get(info.id) : null;
        return src != null && src.supportsTags();
    }

    private static Set<String> shownNames(JsonArray cards) {
        Set<String> out = new HashSet<>();
        for (Object c : cards) {
            out.add(com.mancat.engine.source.TitleMatch.normalize(J.s(c, "title", "")));
            out.add(com.mancat.engine.source.TitleMatch.normalize(J.s(c, "romaji", "")));
            for (Object n : J.a(c, "names")) out.add(com.mancat.engine.source.TitleMatch.normalize(String.valueOf(n)));
        }
        out.remove("");
        return out;
    }

    private static JsonArray siteMerge(JsonArray out, Future<JsonObject> found, long until, boolean mix, boolean[] partial, boolean[] more) {
        if (found == null) return out;
        JsonArray extra;
        try {
            JsonObject got = found.get(Math.max(1, until - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            extra = J.a(got, "shows");
            if (J.b(got, "partial")) partial[0] = true;
            if (J.b(got, "more")) more[0] = true;
        } catch (Exception e) {
            partial[0] = true;
            return out;
        }
        Set<Integer> have = new HashSet<>();
        for (Object o : out) have.add(J.i(o, "id", 0));
        Set<String> names = shownNames(out);
        List<Object> add = new ArrayList<>();
        for (Object c : extra) {
            int id = J.i(c, "id", 0);
            if (id == 0 || have.contains(id)) continue;
            JsonArray one = new JsonArray();
            one.add(c);
            Set<String> own = shownNames(one);
            boolean dup = false;
            for (String n : own) if (names.contains(n)) dup = true;
            if (dup) continue;
            have.add(id);
            names.addAll(own);
            add.add(c);
        }
        if (add.isEmpty()) return out;
        if (!mix) {
            out.addAll(add);
            return out;
        }
        JsonArray merged = new JsonArray();
        int k = 0;
        for (int i = 0; i < out.size(); i++) {
            merged.add(out.get(i));
            if (i % 3 == 2 && k < add.size()) merged.add(add.get(k++));
        }
        while (k < add.size()) merged.add(add.get(k++));
        return merged;
    }

    private void fuzzy(Future<List<Integer>> found, JsonArray out) {
        try {
            List<Integer> ids = new ArrayList<>(found.get(30, java.util.concurrent.TimeUnit.SECONDS));
            for (Object o : out) ids.remove(Integer.valueOf(J.i(o, "id", 0)));
            if (ids.isEmpty()) return;
            for (Object o : AniList.byIds(ids)) {
                JsonObject m = (JsonObject) o;
                store.put("media:" + J.i(m, "id", 0), m);
                out.add(card(m));
            }
        } catch (Exception ignored) {
        }
    }

    private JsonObject withCover(JsonObject c) {
        return c;
    }

    private static String compact(String s) {
        return s == null ? "" : s.toLowerCase().replaceAll("[^a-z0-9]+", "");
    }

    private static JsonArray exactFirst(JsonArray shows, String query) {
        String q = compact(query);
        JsonArray exact = new JsonArray();
        JsonArray rest = new JsonArray();
        for (Object s : shows) {
            if (!q.isEmpty() && (q.equals(compact(J.s(s, "title"))) || q.equals(compact(J.s(s, "romaji"))))) exact.add(s);
            else rest.add(s);
        }
        exact.addAll(rest);
        return exact;
    }

    private static JsonArray topicArray(JsonObject m) {
        JsonArray a = new JsonArray();
        a.addAll(AniList.topics(m));
        for (String t : MuTags.shown(J.i(m, "id", 0))) if (!a.contains(t)) a.add(t);
        for (Object t : J.a(m, "siteTags")) {
            String n = SiteTags.name(String.valueOf(t));
            if (n != null && !a.contains(n) && !J.a(m, "genres").contains(n)) a.add(n);
        }
        return a;
    }

    private JsonArray tagCollection() {
        Object hit = store.get("tagcol1", 30L * 86400);
        if (hit instanceof JsonArray) return (JsonArray) hit;
        try {
            JsonArray all = J.a(AniList.query("{MediaTagCollection{name description category isAdult}}", new JsonObject()), "MediaTagCollection");
            if (!all.isEmpty()) store.put("tagcol1", all);
            return all;
        } catch (Exception e) {
            return null;
        }
    }

    private static String flatTag(String s) {
        return s == null ? "" : s.toLowerCase(java.util.Locale.ROOT)
                .replace('ı', 'i').replace('ş', 's').replace('ğ', 'g').replace('ü', 'u').replace('ö', 'o').replace('ç', 'c')
                .replaceAll("[^a-z0-9]", "");
    }

    private String tagOf(String query) {
        String q = flatTag(query);
        if (q.length() < 4) return null;
        JsonArray all = tagCollection();
        if (all == null) return null;
        boolean mature = com.mancat.app.App.prefs().mature();
        for (Object t : all) {
            String name = J.s(t, "name");
            if (name == null || !q.equals(flatTag(name))) continue;
            if (J.b(t, "isAdult") && !mature) return null;
            if ("Boys' Love".equals(name)) return null;
            return name;
        }
        return null;
    }

    public JsonObject tagInfo(String name) {
        String en = TagInfo.text(name);
        String category = null;
        if (en == null) {
            JsonArray all = tagCollection();
            if (all != null) for (Object t : all) {
                if (!name.equalsIgnoreCase(J.s(t, "name"))) continue;
                en = J.s(t, "description");
                category = J.s(t, "category");
                break;
            }
        }
        String text = en == null ? "" : en.trim();
        if (!text.isEmpty() && !"en".equals(Community.lang)) {
            String mine = com.mancat.app.L.t(text);
            if (!mine.equals(text)) text = mine;
            else {
                String key = "tagdesc1:" + Community.lang + ":" + name;
                Object hit = store.get(key, 90L * 86400);
                if (hit instanceof String) text = (String) hit;
                else try {
                    List<String> got = Translate.google(java.util.Collections.singletonList(text), "en", Community.lang);
                    if (got != null && got.size() == 1 && got.get(0) != null && !got.get(0).isEmpty()) {
                        text = got.get(0);
                        store.put(key, text);
                    }
                } catch (Exception ignored) {
                }
            }
        }
        return J.obj("description", text, "icon", TagInfo.icon(name, category));
    }

    public JsonObject labels(JsonArray names) {
        JsonArray out = new JsonArray();
        if ("en".equals(Community.lang)) {
            out.addAll(names);
            return J.obj("labels", out);
        }
        List<String> missing = new ArrayList<>();
        for (Object n : names) if (!AniList.KEEP.contains(String.valueOf(n)) && !MuTags.has(String.valueOf(n)) && !(store.get(tagKey() + n, 90L * 86400) instanceof String)) missing.add(String.valueOf(n));
        if (!missing.isEmpty()) {
            try {
                boolean lewd = false;
                for (String x : missing) if (AniList.ADULT.contains(x) || "Hentai".equals(x)) lewd = true;
                List<String> got;
                try {
                    got = Translate.google(missing, "en", Community.lang);
                } catch (java.io.IOException e) {
                    throw e;
                } catch (Exception e) {
                    throw new java.io.IOException(e);
                }
                for (int i = 0; i < missing.size(); i++) store.put(tagKey() + missing.get(i), got.get(i));
            } catch (java.io.IOException ignored) {
            }
        }
        for (Object n : names) {
            Object t = AniList.KEEP.contains(String.valueOf(n)) ? n : store.get(tagKey() + n, 90L * 86400);
            out.add(t instanceof String ? t : String.valueOf(n));
        }
        return J.obj("labels", out);
    }

    static JsonObject card(JsonObject m) {
        JsonObject t = J.oe(m, "title");
        LocalDate start = AniList.startDate(m);
        JsonArray names = new JsonArray();
        names.addAll(titles(m));
        String shown = J.first(J.s(t, "english"), J.s(t, "romaji"));
        if (J.s(m, "site") != null) shown = DoujinTags.display(shown);
        return J.obj("id", J.i(m, "id", 0), "title", shown, "romaji", J.s(t, "romaji"),
                "native", J.s(t, "native"), "mal", J.n(m, "idMal"), "mature", AniList.mature(m),
                "year", start != null ? (Object) start.getYear() : null,
                "genres", J.a(m, "genres"), "topics", topicArray(m), "total", J.n(m, "chapters"), "volumes", J.n(m, "volumes"),
                "status", J.s(m, "status"), "country", J.first(J.s(m, "countryOfOrigin"), siteCountry(m)), "format", J.s(m, "format"),
                "names", names, "posterText", true,
                "cover", J.s(J.o(m, "coverImage"), "extraLarge"), "color", J.s(J.o(m, "coverImage"), "color"));
    }

    public JsonObject suggest(String query) throws Exception {
        return urgently(() -> suggestNow(query));
    }

    private JsonObject suggestNow(String query) throws Exception {
        String q = query.trim();
        if (q.isEmpty() || genreOf(q) != null) return J.obj("shows", new JsonArray());
        String key = "suggest2:" + (com.mancat.app.App.prefs().mature() ? 1 : 0) + ":" + q.toLowerCase();
        Object hit = store.get(key, 6 * 3600);
        if (hit instanceof JsonObject) return (JsonObject) hit;
        return orStale(key, () -> {
            boolean adult = com.mancat.app.App.prefs().mature();
            Future<JsonArray> mdFound = front.submit(Net.carry(() -> MangaDex.search(store, q, adult, 20)));
            Future<List<Integer>> mdIds = front.submit(Net.carry(() -> MangaDex.anilistIds(q)));
            if (MangaUpdates.key(q).length() >= 3) front.submit(Net.carry(() -> MangaUpdates.search(store, q, 10)));
            JsonArray out = new JsonArray();
            for (Object o : AniList.search(q, 12)) {
                JsonObject m = (JsonObject) o;
                store.put("media:" + J.i(m, "id", 0), m);
                out.add(withCover(card(m)));
            }
            out = exactFirst(out, q);
            if (out.size() < 3) fuzzy(mdIds, out);
            Set<Integer> have = new HashSet<>();
            for (Object o : out) have.add(J.i(o, "id", 0));
            out.addAll(mdOnly(mdFound, have, 4, false));
            if (out.size() < 4) out.addAll(muOnly(q, out, 3));
            JsonObject rec = J.obj("shows", out);
            store.put(key, rec);
            return rec;
        });
    }

    public JsonObject dress(JsonObject o) {
        JsonArray out = new JsonArray();
        for (Object x : J.a(o, "shows")) {
            if (!(x instanceof JsonObject)) continue;
            JsonObject r = J.copy((JsonObject) x);
            int id = J.i(r, "id", 0);
            Object md = store.get("mdcover1:" + id, 0);
            if (md instanceof String && ((String) md).startsWith("md:")) r.put("hero", md);
            if (J.s(r, "overview", "").isEmpty()) {
                Object ov = store.get(Tmdb.LANG + ":ov1:" + id, 0);
                if (ov instanceof String) r.put("overview", ov);
            }
            out.add(r);
        }
        JsonObject res = J.copy(o);
        res.put("shows", out);
        return res;
    }

    public JsonObject dressOne(JsonObject rec) {
        JsonArray one = new JsonArray();
        one.add(rec);
        return (JsonObject) J.a(dress(J.obj("shows", one)), "shows").get(0);
    }

    public String overviewLater(int id) {
        Future<String> f = overviews.get(id);
        if (f == null) return null;
        try {
            String t = f.get(90, java.util.concurrent.TimeUnit.SECONDS);
            if (t != null && !t.trim().isEmpty() && !english()) store.put(Tmdb.LANG + ":ov1:" + id, t);
            return t;
        } catch (Exception e) {
            return null;
        }
    }

    public String overview(int id) {
        String key = Tmdb.LANG + ":ov1:" + id;
        Object hit = store.get(key, 0);
        if (hit instanceof String) return (String) hit;
        JsonObject m = cachedMedia(id, 0);
        String raw = J.s(m, "description", "");
        if (raw.isEmpty() && id > 0 && (m == null || !m.getBoolean("descFetched", false))) {
            try {
                JsonObject d = detailsIfComing(id);
                raw = d != null ? J.s(d, "description", "") : AniList.description(id);
            } catch (IOException e) {
                return "";
            }
            if (m != null) {
                m.put("description", raw);
                m.put("descFetched", true);
                store.put("media:" + id, m);
            }
        }
        String d = plain(raw);
        if (d.isEmpty()) return "";
        String o = localized(id, d);
        if (o == null) return english() ? d : "";
        if (o.trim().isEmpty()) return "";
        if (!"tr-TR".equals(Tmdb.LANG) || !o.equals(d)) store.put(key, o);
        return o;
    }

    private boolean hiddenRunning;

    public JsonObject hidden() {
        String key = Tmdb.LANG + ":list:hidden1";
        Object old = store.get(key, 0);
        if (!(old instanceof JsonArray) || ((JsonArray) old).isEmpty()) old = borrow(":list:hidden1");
        boolean stale = !(store.get(key, 12 * 3600) instanceof JsonArray);
        synchronized (this) {
            if (stale && !hiddenRunning) {
                hiddenRunning = true;
                inner.execute(() -> {
                    try {
                        List<Future<JsonObject>> jobs = new ArrayList<>();
                        for (Object o : AniList.hidden()) {
                            JsonObject m = (JsonObject) o;
                            if (AniList.mature(m) || AniList.adaptation(m) == null) continue;
                            store.put("media:" + J.i(m, "id", 0), m);
                            jobs.add(outer.submit(() -> entry(m, false)));
                            if (jobs.size() >= 30) break;
                        }
                        JsonArray arr = new JsonArray();
                        for (Future<JsonObject> f : jobs) {
                            try {
                                JsonObject r = f.get();
                                if (J.o(r, "logo") != null) arr.add(r);
                            } catch (Exception ignored) {
                            }
                        }
                        if (!arr.isEmpty()) store.put(key, arr);
                    } catch (Exception ignored) {
                    } finally {
                        synchronized (this) {
                            hiddenRunning = false;
                        }
                    }
                });
            }
        }
        JsonArray real = old instanceof JsonArray ? (JsonArray) old : new JsonArray();
        hiddenReal = !real.isEmpty();
        JsonArray out = new JsonArray();
        Set<Integer> have = new HashSet<>();
        for (Object x : real) if (x instanceof JsonObject && have.add(J.i(x, "id", 0))) out.add(x);
        for (Object x : seed()) if (have.add(J.i(x, "id", 0))) out.add(x);
        return J.obj("shows", out);
    }

    public JsonObject home() throws Exception {
        String key = Tmdb.LANG + ":list:releasing1";
        Object hit = store.get(key, 3 * 3600);
        if (hit instanceof JsonArray) return J.obj("shows", hit);
        Object old = store.get(key, 0);
        if (!(old instanceof JsonArray) || ((JsonArray) old).isEmpty()) old = borrow(":list:releasing1");
        if (old instanceof JsonArray && !((JsonArray) old).isEmpty()) {
            refreshHome();
            return J.obj("shows", old, "partial", true);
        }
        synchronized (this) {
            homeRunning = true;
        }
        List<Future<JsonObject>> jobs;
        List<JsonObject> metas = new ArrayList<>();
        try {
            jobs = homeJobs(metas);
        } catch (Exception e) {
            homeDone(false);
            throw e;
        }
        long deadline = System.currentTimeMillis() + 2500;
        boolean complete = true;
        JsonArray arr = new JsonArray();
        for (int i = 0; i < jobs.size(); i++) {
            Future<JsonObject> f = jobs.get(i);
            try {
                long left = deadline - System.currentTimeMillis();
                JsonObject r = left > 0 ? f.get(left, java.util.concurrent.TimeUnit.MILLISECONDS) : f.isDone() ? f.get() : null;
                if (r == null) {
                    complete = false;
                    arr.add(card(metas.get(i)));
                } else arr.add(r);
            } catch (java.util.concurrent.TimeoutException e) {
                complete = false;
                arr.add(card(metas.get(i)));
            } catch (Exception ignored) {
            }
        }
        if (complete) {
            if (!arr.isEmpty()) store.put(key, arr);
            homeDone(!arr.isEmpty());
        } else inner.execute(() -> finishHome(jobs));
        return J.obj("shows", arr, "partial", !complete);
    }

    private List<Future<JsonObject>> homeJobs(List<JsonObject> metas) throws Exception {
        List<Future<JsonObject>> jobs = new ArrayList<>();
        for (Object o : AniList.releasing(1)) {
            JsonObject m = (JsonObject) o;
            store.put("media:" + J.i(m, "id", 0), m);
            if (AniList.mature(m)) continue;
            metas.add(m);
            jobs.add(outer.submit(() -> entry(m, false)));
            if (jobs.size() >= 30) break;
        }
        return jobs;
    }

    private void finishHome(List<Future<JsonObject>> jobs) {
        JsonArray rest = new JsonArray();
        for (Future<JsonObject> f : jobs) {
            try {
                rest.add(f.get());
            } catch (Exception ignored) {
            }
        }
        if (!rest.isEmpty()) store.put(Tmdb.LANG + ":list:releasing1", rest);
        homeDone(!rest.isEmpty());
    }

    private void refreshHome() {
        synchronized (this) {
            if (homeRunning) return;
            homeRunning = true;
        }
        inner.execute(() -> {
            try {
                finishHome(homeJobs(new ArrayList<>()));
            } catch (Exception e) {
                homeDone(false);
            }
        });
    }

    private void homeDone(boolean ok) {
        Runnable r;
        synchronized (this) {
            homeRunning = false;
            r = ok ? homeReady : null;
            homeReady = null;
        }
        if (r != null) r.run();
    }

    private Runnable homeReady;
    private boolean homeRunning;

    public void whenHomeReady(Runnable r) {
        synchronized (this) {
            if (homeRunning) {
                homeReady = r;
                return;
            }
        }
        inner.execute(r);
    }

    public JsonObject show(int id, boolean urgent) throws Exception {
        if (!urgent || Net.urgent()) return show(id);
        Net.urgent(true);
        Net.front(true);
        try {
            return show(id);
        } finally {
            Net.front(false);
            Net.urgent(false);
        }
    }

    public JsonObject covers(int id) throws Exception {
        Object[] was = Trace.scope(id, "Gallery");
        try {
            if (id > 0 && !(store.get("mdcover1:" + id, 0) instanceof String)) {
                JsonObject m = cachedMedia(id, 0);
                if (m != null) MangaDex.cover(store, id, titles(m));
            }
            JsonArray v = MangaDex.volumes(store, id);
            Object hero = store.get("mdcover1:" + id, 0);
            Trace.add(id, "Gallery", "MangaDex", v.size() + " volume covers" + (hero instanceof String && ((String) hero).startsWith("md:") ? ", main cover from MangaDex" : ", main cover from AniList"));
            return J.obj("covers", v);
        } finally {
            Trace.end(was);
        }
    }

    private static final java.util.regex.Pattern MINOR = java.util.regex.Pattern.compile("(?i)shota|loli|underage|\\bminor\\b");

    private JsonArray extraTopics(int id) {
        JsonArray out = new JsonArray();
        String u = uuidFor(id);
        if (u == null) return out;
        try {
            for (Object md : MangaDex.fetch(store, java.util.Collections.singletonList(u))) {
                for (Object[] c : Community.muCategories(store, MangaDex.link(md, "mu"))) {
                    if (out.size() >= 12) break;
                    String name = (String) c[0];
                    if ((Integer) c[1] < 2 || MINOR.matcher(name).find()) continue;
                    out.add(name);
                }
                break;
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public JsonObject show(int id) throws Exception {
        String key = Tmdb.LANG + ":show4:" + id;
        Object[] was = Trace.scope(id, "Series info");
        try {
            muTagsLater(id);
            String from = id > 0 ? "AniList" : siteOf(id) != null || mdUuid(id) != null ? "MangaDex" : muOf(id) != 0 ? "MangaUpdates" : "?";
            Object hit = store.get(key, 6 * 3600);
            if (hit instanceof JsonObject) {
                Trace.add(id, "Series info", "Cache", "page from cache, originally " + from);
                return withMu((JsonObject) hit, id);
            }
            long t = System.currentTimeMillis();
            try {
                JsonObject r = fullShow(key, id);
                Trace.add(id, "Series info", from, "title, cover, genres, status, chapters count", System.currentTimeMillis() - t);
                return withMu(r, id);
            } catch (Exception e) {
                if (!limited(e)) throw e;
                JsonObject light = lightShow(id);
                if (light == null) throw e;
                Trace.add(id, "Series info", from, "rate limited, light page from cached media");
                return withMu(light, id);
            }
        } finally {
            Trace.end(was);
        }
    }

    private static boolean limited(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) if (t instanceof Net.Status && ((Net.Status) t).code == 429) return true;
        return false;
    }

    private JsonObject lightShow(int id) throws Exception {
        JsonObject m = cachedMedia(id, 0);
        if (m == null) return null;
        JsonObject rec = J.copy(pageEntry(m));
        Object done = store.get(Tmdb.LANG + ":ov1:" + id, 0);
        String en = plain(J.s(m, "description"));
        String mine = done instanceof String ? null : mdOverview(id);
        if (en.isEmpty() && J.i(m, "idMal", 0) > 0) {
            try {
                en = J.s(Jikan.info(store, J.i(m, "idMal", 0)), "synopsis", "");
            } catch (IOException ignored) {
            }
        }
        if (mine != null) {
            rec.put("overview", mine);
            store.put(Tmdb.LANG + ":ov1:" + id, mine);
        } else if (done instanceof String) rec.put("overview", done);
        else if (english() || en.isEmpty()) rec.put("overview", en);
        else {
            rec.put("overview", "");
            overviews.put(id, localizeSoon(id, en));
            rec.put("overviewLater", true);
        }
        if (store.get("det3:" + id, 86400) instanceof JsonObject) {
            try {
                JsonObject in = info(id);
                in.remove("overview");
                in.remove("overviewLater");
                rec.put("info", in);
            } catch (Exception ignored) {
            }
        }
        if (!rec.containsKey("info")) {
            JsonObject in = backupInfo(id, m);
            if (in != null) rec.put("info", in);
        }
        rec.put("related", related(m));
        rec.put("seasons", new JsonArray());
        rec.put("light", true);
        return rec;
    }

    private JsonObject fullShow(String key, int id) throws Exception {
        return orStale(key, () -> {
            JsonObject known = cachedMedia(id, 0);
            if (known != null && !english()) {
                String d = plain(J.s(known, "description"));
                if (!d.isEmpty()) localizeSoon(id, d);
            }
            if (id > 0 && siteOf(id) == null && muOf(id) == 0 && !(store.get("det3:" + id, 86400) instanceof JsonObject)) {
                inner.submit(Net.carry(() -> details(id)));
            }
            long t0 = System.currentTimeMillis();
            JsonObject m = media(id);
            lap(id, "media", t0);
            if (m == null) throw new IOException("not found");
            ExecutorService lane = Net.urgent() ? front : outer;
            Future<JsonObject> info = lane.submit(Net.carry(() -> info(id)));
            JsonObject rec = J.copy(pageEntry(m));
            JsonObject in = info.get();
            lap(id, "info ready", t0);
            rec.put("overview", J.s(in, "overview", ""));
            in.remove("overview");
            boolean later = J.b(in, "overviewLater");
            in.remove("overviewLater");
            if (later) rec.put("overviewLater", true);
            rec.put("info", in);
            rec.put("related", related(m));
            rec.put("seasons", new JsonArray());
            if (!later) store.put(key, rec);
            return rec;
        });
    }

    private JsonObject orStale(String key, java.util.concurrent.Callable<JsonObject> job) throws Exception {
        try {
            return job.call();
        } catch (Exception e) {
            Object old = store.get(key, 0);
            if (old instanceof JsonObject) return (JsonObject) old;
            throw e;
        }
    }

    public JsonObject many(List<Integer> ids) throws Exception {
        return many(ids, outer);
    }

    private JsonObject many(List<Integer> ids, ExecutorService pool) throws Exception {
        Map<Integer, JsonObject> media = new HashMap<>();
        List<Integer> missing = new ArrayList<>();
        for (int i : ids) {
            JsonObject m = cachedMedia(i, 24 * 3600);
            if (m == null) missing.add(i);
            else media.put(i, m);
        }
        List<Integer> mdMissing = new ArrayList<>();
        for (int i : missing) if (i < 0) mdMissing.add(i);
        missing.removeAll(mdMissing);
        if (!mdMissing.isEmpty()) {
            try {
                mdMedia(mdMissing, media);
            } catch (IOException ignored) {
            }
            for (int i : mdMissing) if (!media.containsKey(i) && cachedMedia(i, 0) != null) media.put(i, cachedMedia(i, 0));
        }
        if (!missing.isEmpty()) {
            for (Map.Entry<Integer, JsonObject> e : AniList.media(missing).entrySet()) {
                store.put("media:" + e.getKey(), e.getValue());
                media.put(e.getKey(), e.getValue());
            }
        }
        Map<Integer, Future<JsonObject>> jobs = new LinkedHashMap<>();
        for (int i : ids) {
            JsonObject m = media.get(i);
            if (m != null && !jobs.containsKey(i)) jobs.put(i, pool.submit(() -> entry(m, false)));
        }
        JsonArray out = new JsonArray();
        for (Future<JsonObject> f : jobs.values()) {
            try {
                out.add(f.get());
            } catch (Exception ignored) {
            }
        }
        return J.obj("shows", out);
    }

    private static String tagKey() {
        return "tr".equals(Community.lang) ? "tagtr1:" : "tag1:" + Community.lang + ":";
    }

    private static final String[][] LANG_MAP = {{"tr", "tr-TR"}, {"en", "en-US"}, {"es", "es-ES"}, {"pt", "pt-BR"}, {"fr", "fr-FR"}, {"de", "de-DE"}, {"it", "it-IT"}, {"id", "id-ID"}, {"vi", "vi-VN"}};

    private JsonArray borrow(String suffix) {
        for (String[] m : LANG_MAP) {
            if (m[1].equals(Tmdb.LANG)) continue;
            Object o = store.get(m[1] + suffix, 0);
            if (!(o instanceof JsonArray) || ((JsonArray) o).isEmpty()) continue;
            JsonArray out = new JsonArray();
            for (Object e : (JsonArray) o) {
                if (!(e instanceof JsonObject)) continue;
                JsonObject c = J.copy((JsonObject) e);
                c.put("overview", "");
                out.add(c);
            }
            return out;
        }
        return null;
    }

    public static void setLanguage(String code) {
        Community.lang = code;
        String lang = "en-US";
        for (String[] m : LANG_MAP) if (m[0].equals(code)) lang = m[1];
        Tmdb.LANG = lang;
    }

    public static boolean busy() {
        return Net.low("graphql.anilist.co");
    }

    public JsonObject popular() throws Exception {
        String key = Tmdb.LANG + ":list:popular1";
        Object hit = store.get(key, 12 * 3600);
        if (hit instanceof JsonArray) return J.obj("shows", hit);
        Object old = store.get(key, 0);
        if (!(old instanceof JsonArray) || ((JsonArray) old).isEmpty()) old = borrow(":list:popular1");
        if (old instanceof JsonArray && !((JsonArray) old).isEmpty()) {
            synchronized (this) {
                if (!popularRunning) {
                    popularRunning = true;
                    inner.execute(() -> {
                        try {
                            buildPopular();
                        } catch (Exception ignored) {
                        } finally {
                            synchronized (this) {
                                popularRunning = false;
                            }
                        }
                    });
                }
            }
            return J.obj("shows", old);
        }
        return buildPopular();
    }

    private boolean popularRunning;

    private JsonObject buildPopular() throws Exception {
        JsonArray shows = new JsonArray();
        for (Object o : AniList.popular()) {
            JsonObject m = (JsonObject) o;
            if (AniList.mature(m)) continue;
            store.put("media:" + J.i(m, "id", 0), m);
            if (shows.size() < 20 && !"NOT_YET_RELEASED".equals(J.s(m, "status"))) shows.add(card(m));
        }
        if (!shows.isEmpty()) store.put(Tmdb.LANG + ":list:popular1", shows);
        return J.obj("shows", shows);
    }

    public JsonObject recommend(List<Integer> ids, boolean mature) throws Exception {
        List<Integer> sorted = new ArrayList<>(ids);
        Collections.sort(sorted);
        String key = Tmdb.LANG + ":rec8:" + (mature ? 1 : 0) + tasteSig() + ":" + sorted;
        Object hit = store.get(key, 6 * 3600);
        if (hit instanceof JsonObject && J.b((JsonObject) hit, "partial")) hit = store.get(key, 120);
        List<Integer> picked = new ArrayList<>();
        if (hit instanceof JsonObject) {
            for (Object o : J.a((JsonObject) hit, "ids")) picked.add(((Number) o).intValue());
            return J.obj("shows", recShows(picked, mature));
        }
        Map<Integer, JsonObject> per = recsOf(ids);
        Set<Integer> seen = new HashSet<>(ids);
        Map<Integer, Double> score = new HashMap<>();
        Set<Integer> spicy = new HashSet<>();
        for (int rank = 0; rank < ids.size(); rank++) {
            double weight = 1.0 / (1 + rank * 0.08);
            JsonArray rows = J.a(per.get(ids.get(rank)), "recs");
            double top = 0;
            for (Object row : rows) top = Math.max(top, Math.log(2 + Math.max(0, ((JsonArray) row).getInt(1))));
            for (Object row : rows) {
                JsonArray r = (JsonArray) row;
                int rid = r.getInt(0);
                if (seen.contains(rid)) continue;
                if (r.getInt(2) == 1) spicy.add(rid);
                score.merge(rid, weight * Math.log(2 + Math.max(0, r.getInt(1))) / Math.max(top, 1e-6), Double::sum);
            }
            coBlend(ids.get(rank), weight, seen, score);
        }
        boolean full = mixBlend(ids, seen, score, mature);
        List<Integer> order = new ArrayList<>(score.keySet());
        order.sort((a, b) -> Double.compare(score.get(b), score.get(a)));
        for (int i : order) if (!spicy.contains(i) && picked.size() < 30) picked.add(i);
        boolean ecchiSeed = false;
        for (int i : ids) if (J.b(per.get(i), "ecchi")) ecchiSeed = true;
        if (mature && ecchiSeed) {
            List<Integer> extra = new ArrayList<>();
            for (int i : order) if (spicy.contains(i) && extra.size() < 5) extra.add(i);
            if (extra.size() < 5) {
                List<Integer> pop = new ArrayList<>();
                Object cached = store.get("ecchipop1", 86400);
                if (cached instanceof JsonArray) for (Object o : (JsonArray) cached) pop.add(((Number) o).intValue());
                else {
                    try {
                        pop = AniList.ecchiPopular();
                        JsonArray a = new JsonArray();
                        a.addAll(pop);
                        store.put("ecchipop1", a);
                    } catch (Exception ignored) {
                    }
                }
                for (int i : pop) if (extra.size() < 5 && !seen.contains(i) && !extra.contains(i) && !picked.contains(i)) extra.add(i);
            }
            int[] slots = {1, 4, 7, 11, 16};
            for (int k = 0; k < extra.size(); k++) picked.add(Math.min(slots[k], picked.size()), extra.get(k));
        }
        JsonArray save = new JsonArray();
        save.addAll(picked);
        store.put(key, J.obj("ids", save, "partial", !full));
        store.put(lastKey(mature), save);
        return J.obj("shows", recShows(picked, mature));
    }

    private static String lastKey(boolean mature) {
        return "reclast1:" + (mature ? 1 : 0);
    }

    public List<String> taste() {
        List<String> out = new ArrayList<>();
        Object hit = store.get("taste1", 0);
        if (hit instanceof JsonArray) for (Object o : (JsonArray) hit) out.add(String.valueOf(o));
        return out;
    }

    public JsonObject recommendLast(boolean mature) throws Exception {
        Object hit = store.get(lastKey(mature), 0);
        List<Integer> ids = new ArrayList<>();
        if (hit instanceof JsonArray) for (Object o : (JsonArray) hit) ids.add(((Number) o).intValue());
        return J.obj("shows", ids.isEmpty() ? new JsonArray() : recShows(ids, mature));
    }

    public JsonObject recommendPage(List<Integer> ids, boolean mature, Set<Integer> skip) throws Exception {
        int size = 30;
        List<Integer> sorted = new ArrayList<>(ids);
        Collections.sort(sorted);
        String key = Tmdb.LANG + ":recx5:" + (mature ? 1 : 0) + tasteSig() + ":" + sorted;
        List<Integer> order = new ArrayList<>();
        List<Integer> done = new ArrayList<>();
        Object hit = store.get(key, 6 * 3600);
        if (hit instanceof JsonObject) {
            for (Object o : J.a((JsonObject) hit, "order")) order.add(((Number) o).intValue());
            for (Object o : J.a((JsonObject) hit, "done")) done.add(((Number) o).intValue());
        }
        Set<Integer> seen = new HashSet<>(ids);
        seen.addAll(order);
        boolean grew = false;
        if (order.isEmpty()) {
            Map<Integer, Double> score = rank(ids, recsOf(ids), seen, mature);
            mixBlend(ids, seen, score, mature);
            done.addAll(ids);
            List<Integer> add = new ArrayList<>(score.keySet());
            add.sort((a, b) -> Double.compare(score.get(b), score.get(a)));
            order.addAll(add);
            seen.addAll(add);
            grew = true;
        }
        while (true) {
            int left = 0;
            for (int i : order) if (!skip.contains(i) && ++left >= size) break;
            if (left >= size) break;
            Set<Integer> doneSet = new HashSet<>(done);
            List<Integer> next = new ArrayList<>();
            for (int i : order) if (!doneSet.contains(i) && next.size() < 25) next.add(i);
            if (next.isEmpty()) break;
            done.addAll(next);
            Map<Integer, Double> score = rank(next, recsOf(next), seen, mature);
            List<Integer> add = new ArrayList<>(score.keySet());
            add.sort((a, b) -> Double.compare(score.get(b), score.get(a)));
            order.addAll(add);
            seen.addAll(add);
            grew = true;
        }
        if (grew) {
            JsonArray o = new JsonArray();
            o.addAll(order);
            JsonArray d = new JsonArray();
            d.addAll(done);
            store.put(key, J.obj("order", o, "done", d));
        }
        List<Integer> slice = new ArrayList<>();
        int rest = 0;
        for (int i : order) {
            if (skip.contains(i)) continue;
            if (slice.size() < size) slice.add(i);
            else rest++;
        }
        Set<Integer> doneSet = new HashSet<>(done);
        boolean more = rest > 0;
        if (!more) for (int i : order) if (!doneSet.contains(i)) {
            more = true;
            break;
        }
        JsonArray kept = recShows(slice, mature);
        Set<Integer> got = new HashSet<>();
        for (Object o : kept) got.add(J.i(o, "id", 0));
        boolean pruned = false;
        for (int i : slice) if (!got.contains(i)) pruned |= order.remove((Integer) i);
        if (pruned) {
            JsonArray o2 = new JsonArray();
            o2.addAll(order);
            JsonArray d2 = new JsonArray();
            d2.addAll(done);
            store.put(key, J.obj("order", o2, "done", d2));
        }
        JsonObject out = J.obj("shows", kept);
        out.put("next", more);
        return out;
    }

    private Map<Integer, Double> rank(List<Integer> from, Map<Integer, JsonObject> per, Set<Integer> seen, boolean mature) {
        Map<Integer, Double> score = new HashMap<>();
        for (int k = 0; k < from.size(); k++) {
            double weight = 1.0 / (1 + k * 0.08);
            JsonArray rows = J.a(per.get(from.get(k)), "recs");
            double top = 0;
            for (Object row : rows) top = Math.max(top, Math.log(2 + Math.max(0, ((JsonArray) row).getInt(1))));
            for (Object row : rows) {
                JsonArray r = (JsonArray) row;
                int rid = r.getInt(0);
                if (seen.contains(rid) || !mature && r.getInt(2) == 1) continue;
                score.merge(rid, weight * Math.log(2 + Math.max(0, r.getInt(1))) / Math.max(top, 1e-6), Double::sum);
            }
            coBlend(from.get(k), weight, seen, score);
        }
        return score;
    }

    private Map<String, Double> tasteTop(List<Integer> ids) {
        Map<String, Double> w = new HashMap<>();
        Map<String, Integer> hits = new HashMap<>();
        Set<String> broad = MuTags.broad();
        int known = 0;
        for (int k = 0; k < ids.size(); k++) {
            int id = ids.get(k);
            JsonObject m = cachedDetails(id);
            if (m == null) m = cachedMedia(id, 0);
            if (m == null) continue;
            known++;
            double weight = 1.0 / (1 + k * 0.08);
            Set<String> mine = new HashSet<>();
            for (String n : AniList.topics(m)) if (!AniList.GENRES.contains(n) && mine.add(n)) w.merge(n, weight, Double::sum);
            for (String n : MuTags.of(id)) if (!broad.contains(n) && mine.add(n)) w.merge(n, weight * 0.7, Double::sum);
            muTagsLater(id);
            for (String n : mine) hits.merge(n, 1, Integer::sum);
        }
        int need = known >= 4 ? 2 : 1;
        List<String> top = new ArrayList<>();
        for (String n : w.keySet()) if (hits.get(n) >= need) top.add(n);
        top.sort((a, b) -> Double.compare(w.get(b), w.get(a)));
        com.mancat.app.Prefs pr = com.mancat.app.App.prefs();
        List<String> added = pr.tasteList(true);
        Set<String> dropped = new HashSet<>(pr.tasteList(false));
        double strongest = 1;
        for (double v : w.values()) strongest = Math.max(strongest, v);
        List<String> chosen = new ArrayList<>();
        for (String n : added) if (chosen.size() < 5 && !dropped.contains(n)) chosen.add(n);
        for (String n : top) if (chosen.size() < 5 && !dropped.contains(n) && !chosen.contains(n)) chosen.add(n);
        chosen.sort((x, y) -> Double.compare(w.getOrDefault(y, 0.0), w.getOrDefault(x, 0.0)));
        Map<String, Double> out = new java.util.LinkedHashMap<>();
        for (String n : chosen) out.put(n, added.contains(n) ? Math.max(w.getOrDefault(n, 0.0), strongest * 1.1) : w.get(n));
        return out;
    }

    public static String tasteSig() {
        com.mancat.app.Prefs pr = com.mancat.app.App.prefs();
        return Integer.toHexString((pr.tasteList(true) + "|" + pr.tasteList(false)).hashCode());
    }

    public List<String> allTags() {
        List<String> out = new ArrayList<>(AniList.GENRES);
        out.remove("Hentai");
        boolean mature = com.mancat.app.App.prefs().mature();
        if (!mature) out.remove("Ecchi");
        JsonArray all = tagCollection();
        if (all != null) for (Object o : all) {
            if (!(o instanceof JsonObject)) continue;
            JsonObject t = (JsonObject) o;
            String n = t.getString("name", null);
            if (n == null || out.contains(n) || AniList.GENERAL.contains(n)) continue;
            if (t.getBoolean("isAdult", false) && !mature) continue;
            out.add(n);
        }
        for (String l : MuTags.labels(mature)) if (!out.contains(l)) out.add(l);
        Collections.sort(out);
        return out;
    }

    private static Set<String> labels(JsonObject m) {
        Set<String> out = new HashSet<>();
        for (Object g : J.a(m, "genres")) out.add(String.valueOf(g));
        for (Object t : J.a(m, "topics")) out.add(String.valueOf(t));
        for (Object t : J.a(m, "tags")) {
            if (t instanceof JsonObject) {
                JsonObject o = (JsonObject) t;
                if (o.getInt("rank", 100) >= 40 && !o.getBoolean("isMediaSpoiler", false)) out.add(o.getString("name", ""));
            } else if (t != null) out.add(String.valueOf(t));
        }
        if (AniList.dominant(m)) out.add(AniList.FEMDOM_SAFE);
        out.addAll(MuTags.of(J.i(m, "id", 0)));
        return out;
    }

    private boolean mixBlend(List<Integer> ids, Set<Integer> seen, Map<Integer, Double> score, boolean mature) {
        Map<String, Double> top = tasteTop(ids);
        JsonArray liked = new JsonArray();
        liked.addAll(top.keySet());
        store.put("taste1", liked);
        if (top.size() < 1) return true;
        List<String> names = new ArrayList<>(top.keySet());
        double total = 0;
        for (double v : top.values()) total += v;
        List<List<String>> combos = new ArrayList<>();
        int n = names.size();
        for (int size = n; size >= 2; size--) {
            List<List<String>> level = new ArrayList<>();
            combine(names, size, 0, new ArrayList<>(), level);
            level.sort((a, b) -> Double.compare(weightOf(b, top), weightOf(a, top)));
            int keep = size == n ? 1 : size >= 4 ? 2 : 3;
            for (List<String> c : level) {
                boolean broad = true;
                for (String x : c) if (!AniList.GENRES.contains(x)) broad = false;
                if (broad) continue;
                combos.add(c);
                if (--keep == 0) break;
            }
        }
        List<String> picked = com.mancat.app.App.prefs().tasteList(true);
        for (String x : names) if (picked.contains(x)) combos.add(java.util.Collections.singletonList(x));
        List<Future<JsonObject>> got = new ArrayList<>();
        List<Integer> batch = new ArrayList<>();
        for (int k = 0; k < combos.size(); k++) {
            List<String> c = combos.get(k);
            String genre = String.join("|", c);
            boolean viaMu = false;
            for (String x : c) if (MuTags.has(x)) viaMu = true;
            Object hit = viaMu ? null : store.get(browseKey(1, "", genre, "popular"), 6 * 3600);
            if (hit instanceof JsonObject) {
                got.add(java.util.concurrent.CompletableFuture.completedFuture((JsonObject) hit));
            } else if (viaMu) {
                got.add(inner.submit(Net.carry(() -> browse(1, "", genre, "popular"))));
            } else {
                got.add(new java.util.concurrent.CompletableFuture<>());
                batch.add(k);
            }
        }
        for (int from = 0; from < batch.size(); from += 6) {
            List<Integer> part = new ArrayList<>(batch.subList(from, Math.min(batch.size(), from + 6)));
            inner.submit(Net.carry(() -> {
                List<String[]> asks = new ArrayList<>();
                for (int k : part) asks.add(new String[]{String.join("|", combos.get(k)), "popular"});
                JsonObject res = null;
                try {
                    res = AniList.browseMany(asks);
                } catch (Exception ignored) {
                }
                for (int i = 0; i < part.size(); i++) {
                    java.util.concurrent.CompletableFuture<JsonObject> f = (java.util.concurrent.CompletableFuture<JsonObject>) got.get(part.get(i));
                    JsonObject p = res == null ? null : J.o(res, "a" + i);
                    if (p == null) {
                        f.completeExceptionally(new IOException("mix"));
                        continue;
                    }
                    JsonObject rec = J.obj("shows", cardsOf(p), "next", J.b(J.o(p, "pageInfo"), "hasNextPage"), "page", 1);
                    store.put(browseKey(1, "", asks.get(i)[0], "popular"), rec);
                    f.complete(rec);
                }
                return null;
            }));
        }
        Map<Integer, Set<String>> tagsOf = new HashMap<>();
        Map<Integer, Integer> rankOf = new HashMap<>();
        long until = System.currentTimeMillis() + 4000;
        boolean full = true;
        for (int k = 0; k < combos.size(); k++) {
            JsonObject r;
            try {
                r = got.get(k).get(Math.max(1, until - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                full = false;
                continue;
            }
            int pos = 0;
            for (Object o : J.a(r, "shows")) {
                if (!(o instanceof JsonObject)) continue;
                int rid = J.i(o, "id", 0);
                if (rid <= 0 || seen.contains(rid)) continue;
                if (!mature && J.b(o, "mature")) continue;
                Set<String> l = tagsOf.computeIfAbsent(rid, x -> new HashSet<>());
                l.addAll(labels((JsonObject) o));
                l.addAll(combos.get(k));
                rankOf.merge(rid, pos, Math::min);
                if (++pos >= 25) break;
            }
        }
        for (int rid : new ArrayList<>(score.keySet())) {
            if (tagsOf.containsKey(rid)) continue;
            JsonObject m = cachedMedia(rid, 0);
            if (m != null) tagsOf.put(rid, labels(m));
        }
        for (Map.Entry<Integer, Set<String>> e : tagsOf.entrySet()) {
            double hit = 0;
            int count = 0;
            boolean chosen = false;
            for (String x : names) if (e.getValue().contains(x)) {
                hit += top.get(x);
                count++;
                if (picked.contains(x)) chosen = true;
            }
            if (count < 2 && !chosen) continue;
            double share = hit / total;
            double boost = 3.0 * share * share * (count / (double) n);
            if (chosen) boost += 0.6;
            Integer pos = rankOf.get(e.getKey());
            Double base = score.get(e.getKey());
            if (base != null && base > 0) score.put(e.getKey(), base * (1 + Math.min(1.5, boost)));
            else score.put(e.getKey(), 0.3 * boost / (1 + (pos == null ? 10 : pos) * 0.05));
        }
        return full;
    }

    private List<Object[]> muRecs(int id, Set<Integer> family, long until) throws Exception {
        List<Object[]> out = new ArrayList<>();
        Object known = store.get("muof1:" + id, 0);
        long sid = known instanceof Number ? ((Number) known).longValue() : 0;
        if (sid == 0) {
            Future<?> f = muTagsLater(id);
            if (f != null) try {
                f.get(Math.max(1, until - 1800 - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception ignored) {
            }
            known = store.get("muof1:" + id, 0);
            sid = known instanceof Number ? ((Number) known).longValue() : 0;
            if (sid == 0 && f != null && !f.isDone()) return null;
        }
        if (sid == 0) return out;
        JsonObject s = MangaUpdates.series(store, sid);
        List<Object[]> asks = new ArrayList<>();
        int rank = 0;
        for (Object o : J.a(s, "recommendations")) {
            Number rs = J.n(o, "series_id");
            String name = J.s(o, "series_name");
            if (rs == null || name == null) continue;
            int w = J.i(o, "weight", 1);
            asks.add(new Object[]{rs.longValue(), name, 0.5 * Community.votes(Math.max(1, w), 4) + 0.3, "MangaUpdates|users recommended it (" + w + " votes)"});
        }
        for (Object o : J.a(s, "category_recommendations")) {
            Number rs = J.n(o, "series_id");
            String name = J.s(o, "series_name");
            if (rs == null || name == null) continue;
            asks.add(new Object[]{rs.longValue(), name, Math.max(0.35, 0.7 - rank * 0.05), "MangaUpdates|category recommendation #" + (++rank)});
        }
        String side = MangaUpdates.queerSide(s);
        JsonObject seedMedia = cachedMedia(id, 0);
        if (seedMedia != null) for (String l : labels(seedMedia)) {
            if (GL.contains(l)) side = "GL";
            else if (BL.contains(l) && side == null) side = "BL";
        }
        asks.addAll(nicheHits(sid, s, listCats(id), side));
        List<Object[]> unknown = new ArrayList<>();
        for (Object[] a : asks) {
            Object m = store.get("mumapt1:" + a[0], 30L * 86400);
            if (m instanceof Number) a[0] = ((Number) m).intValue();
            else unknown.add(a);
        }
        if (!unknown.isEmpty()) {
            List<String> titles = new ArrayList<>();
            for (Object[] a : unknown) titles.add(((String) a[1]).replaceAll("\\s*\\((Novel|Light Novel|Web Novel)\\)\\s*$", ""));
            int spare = Net.spare("graphql.anilist.co");
            int room = spare < 0 ? 4 : Math.min(8, Math.max(0, spare - 20));
            List<Object[]> part = unknown.subList(0, Math.min(Math.min(16, room), unknown.size()));
            if (part.size() < unknown.size()) com.mancat.app.AppLog.add("similar: AniList spare " + spare + ", mapping " + part.size() + " of " + unknown.size() + " MangaUpdates titles now");
            Map<Integer, JsonArray> found = part.isEmpty() ? new HashMap<>() : AniList.findTitles(titles.subList(0, part.size()));
            for (int i = 0; i < part.size(); i++) {
                Object[] a = part.get(i);
                int hit = matchTitle(titles.get(i), found.getOrDefault(i, new JsonArray()));
                store.put("mumapt1:" + a[0], hit);
                a[0] = hit;
            }
        }
        Map<Object[], Future<JsonObject>> late = new HashMap<>();
        for (Object[] a : asks) {
            int rid = a[0] instanceof Integer ? (Integer) a[0] : 0;
            if (rid > 0 || a.length > 4 && a[4] instanceof JsonObject || late.size() >= 8) continue;
            Object raw = a[0] instanceof Long ? a[0] : null;
            long rs = raw != null ? (Long) raw : 0;
            if (rs == 0) for (Object o : J.a(s, "recommendations")) if (a[1].equals(J.s(o, "series_name")) && J.n(o, "series_id") != null) rs = J.n(o, "series_id").longValue();
            if (rs == 0) for (Object o : J.a(s, "category_recommendations")) if (a[1].equals(J.s(o, "series_name")) && J.n(o, "series_id") != null) rs = J.n(o, "series_id").longValue();
            if (rs == 0) continue;
            long ask = rs;
            late.put(a, front.submit(Net.carry(() -> MangaUpdates.series(store, ask))));
        }
        for (Map.Entry<Object[], Future<JsonObject>> e : late.entrySet()) {
            try {
                JsonObject rec = e.getValue().get(Math.max(300, until - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
                if (rec != null && !MangaUpdates.novel(rec)) {
                    Object[] a = e.getKey();
                    Object[] wide = Arrays.copyOf(a, Math.max(5, a.length));
                    wide[4] = rec;
                    asks.set(asks.indexOf(a), wide);
                }
            } catch (Exception ex) {
                e.getValue().cancel(true);
            }
        }
        for (Object[] a : asks) {
            int rid = a[0] instanceof Integer ? (Integer) a[0] : 0;
            if (rid <= 0 && a.length > 4 && a[4] instanceof JsonObject) {
                try {
                    rid = J.i(adoptMu((JsonObject) a[4]), "id", 0);
                } catch (RuntimeException e) {
                    rid = 0;
                }
            }
            if (rid == 0 || family.contains(rid)) continue;
            out.add(new Object[]{rid, a[2], a[3]});
        }
        return out;
    }

    private static final String[][] BODY_PAIRS = {
            {"tall woman", "Tall Female Short Male"}, {"short man", "Tall Female Short Male"},
            {"tall man", "Tall Male Short Female"}, {"short woman", "Tall Male Short Female"},
            {"tall woman", "Tall Female Lead"}, {"short man", "Short Male Lead"}};

    private static List<String> bodySiblings(JsonObject s) {
        Set<String> keys = new HashSet<>();
        Set<String> own = new HashSet<>();
        for (Object o : J.a(s, "categories")) {
            String name = J.s(o, "category");
            int sc = MangaUpdates.score(s, o);
            if (name == null || sc < 1) continue;
            own.add(name);
            keys.addAll(bodyKeys(MuTags.labelOf(name)));
        }
        List<String> out = new ArrayList<>();
        for (String[] p : BODY_PAIRS) if (keys.contains(p[0]) && !out.contains(p[1]) && out.size() < 2) out.add(p[1]);
        return out;
    }

    private static List<String> bodyAsks(JsonObject s) {
        List<Object[]> own = new ArrayList<>();
        for (Object o : J.a(s, "categories")) {
            String name = J.s(o, "category");
            int sc = MangaUpdates.score(s, o);
            if (name == null || sc < 1 || !body(MuTags.labelOf(name)) || MuTags.usage(MuTags.labelOf(name)) <= 0) continue;
            own.add(new Object[]{name, (double) sc});
        }
        own.sort((x, y) -> Double.compare((Double) y[1], (Double) x[1]));
        List<String> out = new ArrayList<>();
        for (Object[] o : own) {
            if (out.size() >= 2) break;
            for (String n : MuTags.same((String) o[0])) if (!out.contains(n)) out.add(n);
        }
        for (String sib : bodySiblings(s)) if (!out.contains(sib) && out.size() < 5) out.add(sib);
        return out;
    }

    public int idOfMd(String uuid) throws IOException {
        for (Object md : MangaDex.fetch(store, java.util.Collections.singletonList(uuid))) return J.i(adopt(md), "id", 0);
        return 0;
    }

    public static void networkChanged() {
        Net.networkChanged();
    }

    private static boolean muLewd(JsonObject s) {
        for (Object g : J.a(s, "genres")) {
            String n = J.s(g, "genre", "");
            if (n.equals("Ecchi") || n.equals("Adult") || n.equals("Smut") || n.equals("Hentai") || n.equals("Mature")) return true;
        }
        return false;
    }

    private static List<Object[]> nicheTop(JsonObject s, List<String> forced) {
        List<Object[]> cats = new ArrayList<>();
        int most = 0;
        for (Object o : J.a(s, "categories")) most = Math.max(most, MangaUpdates.score(s, o));
        for (Object o : J.a(s, "categories")) {
            String name = J.s(o, "category");
            if (name == null) continue;
            int sc = MangaUpdates.score(s, o);
            if (sc < 1 || sc < most * 0.5) continue;
            String label = MuTags.labelOf(name);
            int u = MuTags.usage(label);
            if (u <= 0 || u > 1000) continue;
            if (META.matcher(label).find()) continue;
            if (body(label) && !muLewd(s)) continue;
            cats.add(new Object[]{name, label, sc * Math.min(4, MuTags.rarity(label)) * (body(label) ? 2 : 1), u});
        }
        cats.sort((x, y) -> Double.compare((Double) y[2], (Double) x[2]));
        Object[] bodyBest = null;
        for (Object o : J.a(s, "categories")) {
            String name = J.s(o, "category");
            int sc = MangaUpdates.score(s, o);
            if (name == null || sc < 1) continue;
            String label = MuTags.labelOf(name);
            if (!body(label) || MuTags.usage(label) <= 0) continue;
            if (!muLewd(s)) continue;
            double w = sc * Math.min(4, MuTags.rarity(label));
            if (bodyBest == null || w > (Double) bodyBest[2]) bodyBest = new Object[]{name, label, w, MuTags.usage(label)};
        }
        if (bodyBest != null) {
            Object[] b = bodyBest;
            cats.removeIf(x -> x[0].equals(b[0]));
            cats.add(0, b);
        }
        List<Object[]> kept = new ArrayList<>();
        for (Object[] c : cats) {
            boolean twin = false;
            for (Object[] k : kept) if (sameBody((String) c[1], (String) k[1])) twin = true;
            if (!twin) kept.add(c);
        }
        cats = kept;
        Object[] rare = null;
        for (Object[] c : cats) if (!body((String) c[1]) && (Integer) c[3] < 300) {
            rare = c;
            break;
        }
        if (rare != null && cats.indexOf(rare) > 3) {
            cats.remove(rare);
            cats.add(3, rare);
        }
        for (int i = forced.size() - 1; i >= 0; i--) {
            String label = forced.get(i);
            int u = MuTags.usage(label);
            if (u <= 0 || u > 1000 && !body(label) || META.matcher(label).find()) continue;
            cats.removeIf(x -> label.equals(x[1]));
            cats.add(0, new Object[]{MuTags.mu(label), label, 100.0, u});
        }
        return cats.size() < 2 ? new ArrayList<>() : new ArrayList<>(cats.subList(0, Math.min(4, cats.size())));
    }

    public List<String[]> weightLog(int id) {
        Map<String, String[]> best = new LinkedHashMap<>();
        JsonObject m = cachedMedia(id, 0);
        if (m != null) {
            for (Object g : J.a(m, "genres")) best.put(String.valueOf(g).toLowerCase(java.util.Locale.ROOT), new String[]{"AniList", String.valueOf(g), "60", "genre"});
            for (Object t : J.a(m, "tags")) {
                if (!(t instanceof JsonObject)) continue;
                int r = J.i(t, "rank", 0);
                String n = J.s(t, "name", "?");
                String d = "tag, " + r + "% of voters agree" + (J.b(t, "isMediaSpoiler") ? ", spoiler" : "") + (r < 40 ? ", ignored below 40%" : "");
                keep(best, new String[]{"AniList", n, String.valueOf(r), d});
            }
        }
        Object known = store.get("muof1:" + id, 0);
        long sid = known instanceof Number ? ((Number) known).longValue() : 0;
        Object ser = sid == 0 ? null : store.get("mu1:" + sid, 0);
        List<String[]> out = new ArrayList<>();
        if (ser instanceof JsonObject) {
            JsonObject s = (JsonObject) ser;
            Set<String> picked = new HashSet<>();
            for (Object[] t : nicheTop(s, listCats(id))) picked.add((String) t[1]);
            List<Object[]> rows = new ArrayList<>();
            double top = 0;
            for (Object o : J.a(s, "categories")) {
                String name = J.s(o, "category");
                if (name == null) continue;
                int sc = MangaUpdates.score(s, o);
                String label = MuTags.labelOf(name);
                int u = MuTags.usage(label);
                double w = sc < 1 || u <= 0 ? 0 : sc * Math.min(4, MuTags.rarity(label)) * (body(label) ? 2 : 1);
                top = Math.max(top, w);
                rows.add(new Object[]{label, sc, u, w});
            }
            for (Object[] r : rows) {
                String label = (String) r[0];
                int u = (Integer) r[2];
                long score = top == 0 ? 0 : Math.round((Double) r[3] / top * 100);
                String d = r[1] + " votes, " + (u > 0 ? "in " + u + " series" : "not in Mancat's list") + (body(label) ? ", body " + bodyKeys(label) : "") + (picked.contains(label) ? ", used in search" : "") + (u > 2500 ? ", too common" : "");
                keep(best, new String[]{"MangaUpdates", label, String.valueOf(score), d});
            }
        } else out.add(new String[]{"MangaUpdates", sid == 0 ? "series not found on MangaUpdates yet" : "categories not loaded yet, reopen in a few seconds", "", ""});
        Object lc = store.get("listcats2:" + id, 0);
        if (lc instanceof JsonObject) for (Map.Entry<String, Object> e : ((JsonObject) lc).entrySet()) {
            JsonArray from = e.getValue() instanceof JsonArray ? (JsonArray) e.getValue() : new JsonArray();
            String[] row = {"User lists", e.getKey(), String.valueOf(Math.min(100, 70 + 15 * (from.size() - 1))), "named in " + from.size() + " user list titles: " + from};
            String k = e.getKey().toLowerCase(java.util.Locale.ROOT);
            String[] had = best.get(k);
            if (had != null) row[3] = row[3] + "; " + had[0] + " " + had[2] + ": " + had[3];
            best.put(k, row);
        }
        List<String[]> list = new ArrayList<>(best.values());
        list.sort((x, y) -> Integer.parseInt(y[2]) - Integer.parseInt(x[2]));
        out.addAll(0, list);
        return out;
    }

    private List<String> flatNames(int rid, JsonObject c) {
        List<String> raw = new ArrayList<>();
        raw.add(J.s(c, "title", ""));
        JsonObject m = cachedMedia(rid, 0);
        if (m != null) {
            JsonObject t = J.oe(m, "title");
            raw.addAll(Arrays.asList(J.s(t, "english"), J.s(t, "romaji"), J.s(t, "native")));
        }
        List<String> out = new ArrayList<>();
        for (String t : raw) {
            String f = t == null ? "" : t.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
            if (f.length() >= 2 && !out.contains(f)) out.add(f);
        }
        return out;
    }

    private static final java.util.regex.Pattern LOOSE_LIST = java.util.regex.Pattern.compile("(?i)\\b(sunday|jump|magazine|champion|gangan|afternoon|morning|young ace|kodansha|shueisha|shogakukan|naver|kakao|lezhin|tappytoon)\\b|releas|publish|serializ|\\b(19|20)\\d\\d\\b|\\b\\d0'?s\\b|decade|hidden (manga |manhwa )?gems?|must[- ]?reads?|favou?rites?|adaptations?|recommend|to read|plan to|reading list|\\bbest\\b|\\btop \\d+|underrated|completed|finished|ongoing|\\bmanhwa for\\b|realistic|popular|deserve|unadapted|licen[sc]ed|\\beng(lish)?\\b|translat|scanlat|\\bgood\\b|\\bgreat\\b");

    private static final java.util.regex.Pattern META = java.util.regex.Pattern.compile("(?i)classic manga|old-?style|award-?winning|adapted to|based on (an? )?(anime|game|novel|movie|light novel)|long series|full color|official|serialized|completed|remake|sequel|spin-?off|collection of|anthology|short stories|one shot|glasses|beauty mark|mole\\b|freckle|heterochromia|eye ?patch|ponytail|twin ?tails|\\bhair\\b|-haired|\\beyes\\b|\\bteeth\\b|fang|muscular|strong character|tall |short |\\bbeautiful\\b|handsome|\\bcute\\b");

    private static void keep(Map<String, String[]> best, String[] row) {
        String k = row[1].toLowerCase(java.util.Locale.ROOT);
        String[] had = best.get(k);
        if (had == null) {
            best.put(k, row);
            return;
        }
        if (Integer.parseInt(row[2]) > Integer.parseInt(had[2])) {
            row[3] = row[3] + "; " + had[0] + " " + had[2] + ": " + had[3];
            best.put(k, row);
        } else had[3] = had[3] + "; " + row[0] + " " + row[2] + ": " + row[3];
    }

    private List<Object[]> nicheHits(long self, JsonObject s, List<String> forced, String side) {
        List<Object[]> top = nicheTop(s, forced);
        boolean straight = side == null;
        if (top.size() < 2) return new ArrayList<>();
        double whole = 0;
        for (Object[] t : top) whole += (Double) t[2];
        List<int[]> pairs = new ArrayList<>();
        for (int[] p : new int[][]{{0, 1}, {0, 2}, {0, 3}, {1, 2}}) if (p[1] < top.size()) pairs.add(p);
        boolean mature = com.mancat.app.App.prefs().mature();
        List<Future<JsonObject>> jobs = new ArrayList<>();
        for (int[] p : pairs) {
            List<String> ask = Arrays.asList((String) top.get(p[0])[0], (String) top.get(p[1])[0]);
            jobs.add(front.submit(Net.carry(() -> MangaUpdates.category(store, ask, new ArrayList<>(), null, 1, mature, straight))));
        }
        List<String> siblings = bodySiblings(s);
        for (String sib : siblings) jobs.add(front.submit(Net.carry(() -> MangaUpdates.category(store, Collections.singletonList(sib), new ArrayList<>(), null, 1, mature, straight))));
        Map<Long, Object[]> hits = new LinkedHashMap<>();
        long until = System.currentTimeMillis() + 3500;
        for (int k = 0; k < jobs.size(); k++) {
            JsonObject got;
            try {
                got = jobs.get(k).get(Math.max(1, until - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                continue;
            }
            boolean sib = k >= pairs.size();
            Object[] a = sib ? null : top.get(pairs.get(k)[0]);
            Object[] b = sib ? null : top.get(pairs.get(k)[1]);
            String sibLabel = sib ? MuTags.labelOf(siblings.get(k - pairs.size())) : null;
            for (Object o : J.a(got, "rows")) {
                Number rs = J.n(o, "series_id");
                if (rs == null || rs.longValue() == self) continue;
                if (side != null && o instanceof JsonObject && !side.equals(MangaUpdates.queerSide((JsonObject) o))) continue;
                Object[] h = hits.computeIfAbsent(rs.longValue(), x -> new Object[]{J.s(o, "title", ""), new java.util.LinkedHashSet<String>(), o});
                @SuppressWarnings("unchecked") Set<String> shared = (Set<String>) h[1];
                if (sib) shared.add("~" + sibLabel);
                else {
                    shared.add((String) a[1]);
                    shared.add((String) b[1]);
                }
            }
        }
        List<Object[]> out = new ArrayList<>();
        for (Map.Entry<Long, Object[]> e : hits.entrySet()) {
            @SuppressWarnings("unchecked") Set<String> shared = (Set<String>) e.getValue()[1];
            double w = 0;
            StringBuilder names = new StringBuilder();
            Set<String> named = new HashSet<>();
            for (Object[] t : top) if (shared.contains((String) t[1]) && named.add((String) t[1])) {
                w += (Double) t[2];
                names.append(names.length() == 0 ? "" : ", ").append(t[1]).append(" (").append(t[3]).append(" series)");
            }
            double part = whole == 0 ? 0 : w / whole * Math.min(1, top.size() / 4.0);
            boolean pairing = false;
            for (String x : shared) if (x.startsWith("~")) {
                pairing = true;
                if (!named.contains(x) && !named.contains(x.substring(1))) {
                    named.add(x);
                    names.append(names.length() == 0 ? "" : ", ").append(x.substring(1)).append(" (same body pairing)");
                }
            }
            if (pairing) part = Math.min(1, part + 0.4);
            out.add(new Object[]{e.getKey(), e.getValue()[0], 0.1 + 0.6 * part * part, "MangaUpdates|shares niche categories " + Math.round(part * 100) + "%: " + names, e.getValue()[2]});
        }
        out.sort((x, y) -> Double.compare((Double) y[2], (Double) x[2]));
        Map<String, Integer> perReason = new HashMap<>();
        out.removeIf(o -> perReason.merge((String) o[3], 1, Integer::sum) > 6);
        return out.subList(0, Math.min(40, out.size()));
    }

    private static final java.util.regex.Pattern BODY = java.util.regex.Pattern.compile("^(Tall|Short (Female|Male|Protagonist|Seme|Uke|Character)|Height Difference|Big Breasts|Large Breasts|Small Breasts|Big-Breasted|Small-Breasted|Busty|Big Ass|Big Butt|Muscular|Muscle|Chubby|Fat (Male|Female|Character|Protagonist)|Fat to Fit|Plump|Petite|Giant|Dark-Skinned|Dark/Tan-Skinned|Tanned)");
    private static final Set<String> BL = new HashSet<>(Arrays.asList("Boys' Love", "Boys Love", "Shounen Ai", "Yaoi"));
    private static final Set<String> GL = new HashSet<>(Arrays.asList("Yuri", "Girls' Love", "Girls Love", "Shoujo Ai"));

    static boolean body(String label) {
        return label != null && BODY.matcher(label).find();
    }

    private static Set<String> bodyKeys(String l) {
        Set<String> k = new java.util.TreeSet<>();
        if (!body(l)) return k;
        String x = l.toLowerCase(java.util.Locale.ROOT);
        boolean female = x.contains("female") || x.contains("girl") || x.contains("giantess");
        boolean male = x.contains("male") && !x.contains("female");
        if (x.startsWith("tall female") || x.equals("tall girl")) k.add("tall woman");
        if (x.startsWith("tall male") || x.startsWith("tall seme") || x.startsWith("tall uke")) k.add("tall man");
        if (x.contains("short female") || x.equals("tall male short female")) k.add("short woman");
        if (x.contains("short male") || x.equals("tall female short male")) k.add("short man");
        if (x.startsWith("tall") && x.contains("short") || x.startsWith("height difference")) k.add("height gap");
        if (x.contains("big breasts") || x.contains("large breasts") || x.contains("big-breasted") || x.contains("busty")) k.add("busty");
        if (x.contains("small breasts") || x.contains("small-breasted")) k.add("small chest");
        if (x.startsWith("big ass") || x.startsWith("big butt")) k.add("big butt");
        if (x.startsWith("muscular") || x.startsWith("muscle")) k.add(female ? "muscular woman" : male ? "muscular man" : "muscular");
        if (x.startsWith("fat") || x.startsWith("chubby") || x.startsWith("plump")) k.add(female ? "big woman" : male ? "big man" : "big body");
        if (x.startsWith("giant")) k.add(female ? "giantess" : "giant");
        if (x.startsWith("dark-skinned") || x.startsWith("dark/tan-skinned") || x.startsWith("tanned")) k.add("dark skin");
        if (x.startsWith("petite")) k.add("petite");
        if (k.isEmpty()) k.add(x);
        return k;
    }

    private static boolean sameBody(String a, String b) {
        if (!body(a) || !body(b)) return false;
        for (String x : bodyKeys(a))
            for (String y : bodyKeys(b))
                if (x.equals(y) || x.equals(y + " woman") || x.equals(y + " man") || y.equals(x + " woman") || y.equals(x + " man")) return true;
        return false;
    }

    private static Set<String> bodyKeys(Set<String> labels) {
        Set<String> k = new java.util.TreeSet<>();
        for (String l : labels) k.addAll(bodyKeys(l));
        return k;
    }

    private static String orientation(Set<String> l) {
        boolean bl = false;
        boolean gl = false;
        for (String x : l) {
            if (BL.contains(x)) bl = true;
            if (GL.contains(x)) gl = true;
        }
        boolean het = l.contains("Heterosexual");
        if (bl && !gl && !het) return "BL";
        if (gl && !bl && !het) return "GL";
        if (het && !bl && !gl) return "hetero";
        return null;
    }

    private static String sharedLabels(JsonObject a, JsonObject b) {
        if (a == null || b == null) return "";
        Set<String> x = labels(a);
        x.retainAll(labels(b));
        List<String> l = new ArrayList<>(x);
        l.sort((p, q) -> Double.compare(MuTags.rarity(q), MuTags.rarity(p)));
        return String.join(", ", l);
    }

    private static void because(Map<Integer, List<String>> why, int rid, String text) {
        List<String> l = why.computeIfAbsent(rid, k -> new ArrayList<>());
        if (!l.contains(text)) l.add(text);
    }

    private static double weightOf(List<String> c, Map<String, Double> top) {
        double v = 0;
        for (String x : c) v += top.get(x);
        return v;
    }

    private static void combine(List<String> from, int size, int at, List<String> cur, List<List<String>> out) {
        if (cur.size() == size) {
            out.add(new ArrayList<>(cur));
            return;
        }
        for (int i = at; i < from.size(); i++) {
            cur.add(from.get(i));
            combine(from, size, i + 1, cur, out);
            cur.remove(cur.size() - 1);
        }
    }

    private void coBlend(int seed, double weight, Set<Integer> seen, Map<Integer, Double> score) {
        Similar co = Similar.coread();
        if (co == null || seed <= 0) return;
        List<int[]> row = co.near(seed);
        int top = 1;
        for (int[] e : row) top = Math.max(top, e[1]);
        for (int[] e : row) {
            if (e[0] <= 0 || seen.contains(e[0])) continue;
            score.merge(e[0], weight * e[1] / (double) top, Double::sum);
        }
    }

    private JsonArray recShows(List<Integer> ids, boolean mature) throws Exception {
        JsonArray out = new JsonArray();
        for (Object o : J.a(many(ids), "shows")) {
            if (!(o instanceof JsonObject)) continue;
            JsonObject c = (JsonObject) o;
            String f = J.s(c, "format");
            if (f != null && !"MANGA".equals(f) && !"ONE_SHOT".equals(f)) continue;
            if (AniList.hasGenre(c, "Hentai") || !mature && J.b(c, "mature")) continue;
            if ("NOT_YET_RELEASED".equals(J.s(c, "status"))) continue;
            out.add(c);
        }
        return out;
    }

    private Map<Integer, JsonObject> recsOf(List<Integer> ids) throws Exception {
        Map<Integer, JsonObject> per = new HashMap<>();
        List<Integer> missing = new ArrayList<>();
        for (int i : ids) {
            Object r = store.get("recs1:" + i, 7 * 86400);
            if (r instanceof JsonObject) per.put(i, (JsonObject) r);
            else missing.add(i);
        }
        for (int k = 0; k < missing.size(); k += 25) {
            for (Object o : AniList.recommendations(missing.subList(k, Math.min(missing.size(), k + 25)))) {
                JsonObject m = (JsonObject) o;
                JsonArray recs = new JsonArray();
                for (Object n : J.a(J.o(m, "recommendations"), "nodes")) {
                    JsonObject r = J.o(n, "mediaRecommendation");
                    if (r == null || !"MANGA".equals(J.s(r, "type")) || J.b(r, "isAdult") || AniList.hasGenre(r, "Hentai")) continue;
                    String f = J.s(r, "format");
                    if (!("MANGA".equals(f) || "ONE_SHOT".equals(f)) || "NOT_YET_RELEASED".equals(J.s(r, "status"))) continue;
                    JsonArray row = new JsonArray();
                    row.add(J.i(r, "id", 0));
                    row.add(J.i(n, "rating", 0));
                    row.add(AniList.hasGenre(r, "Ecchi") ? 1 : 0);
                    recs.add(row);
                }
                JsonObject rec = J.obj("ecchi", AniList.hasGenre(m, "Ecchi"), "recs", recs);
                per.put(J.i(m, "id", 0), rec);
                store.put("recs1:" + J.i(m, "id", 0), rec);
            }
        }
        return per;
    }

    public JsonObject secretAlike(List<Integer> ids, Map<Integer, Integer> reads, boolean adult) throws Exception {
        Set<Integer> secret = new HashSet<>(ids);
        Map<Integer, Double> weight = new HashMap<>();
        for (int id : ids) weight.put(id, 1.0);
        for (Map.Entry<Integer, Integer> e : reads.entrySet()) {
            int n = e.getValue();
            if (n < 3 && !secret.contains(e.getKey())) continue;
            double more = Math.log(1 + n) / Math.log(10);
            weight.merge(e.getKey(), more, Double::sum);
        }
        List<Integer> seeds = new ArrayList<>(weight.keySet());
        Collections.sort(seeds);
        StringBuilder sig = new StringBuilder();
        for (int id : seeds) sig.append(id).append(secret.contains(id) ? "s" : "r").append(Math.round(weight.get(id) * 2)).append(',');
        String key = "secalike6:" + Similar.version() + ":" + (adult ? 1 : 0) + ":" + sig;
        Object hit = store.get(key, 6 * 3600);
        List<Integer> picked = new ArrayList<>();
        if (hit instanceof JsonArray) {
            for (Object o : (JsonArray) hit) picked.add(((Number) o).intValue());
            return J.obj("shows", J.a(many(picked), "shows"));
        }
        Set<Integer> seen = new HashSet<>(seeds);
        seen.addAll(reads.keySet());
        Map<Integer, Double> score = new HashMap<>();
        Map<String, Double> genres = new HashMap<>();
        Map<String, Double> tags = new HashMap<>();
        List<Integer> alSeeds = new ArrayList<>();
        for (int sid : seeds) {
            if (sid > 0) {
                alSeeds.add(sid);
                continue;
            }
            JsonObject sm = cachedMedia(sid, 0);
            if (sm == null || !secret.contains(sid) && !AniList.mature(sm)) continue;
            double w = weight.get(sid);
            for (Object g : J.a(sm, "genres")) genres.merge(String.valueOf(g), w, Double::sum);
            for (Object tg : J.a(sm, "tags")) {
                String tn = J.s(tg, "name");
                if (tn != null) tags.merge(tn, w, Double::sum);
            }
        }
        for (int k = 0; k < alSeeds.size(); k += 25) {
            for (Object o : AniList.recommendations(alSeeds.subList(k, Math.min(alSeeds.size(), k + 25)), 25)) {
                JsonObject m = (JsonObject) o;
                int mid = J.i(m, "id", 0);
                if (!secret.contains(mid) && !AniList.mature(m)) continue;
                double w = weight.getOrDefault(mid, 1.0);
                for (Object g : J.a(m, "genres")) genres.merge(String.valueOf(g), w, Double::sum);
                for (Object tg : J.a(m, "tags")) {
                    String tn = J.s(tg, "name");
                    if (tn != null && J.i(tg, "rank", 0) >= 60) tags.merge(tn, w, Double::sum);
                }
                for (Object n : J.a(J.o(m, "recommendations"), "nodes")) {
                    JsonObject r = J.o(n, "mediaRecommendation");
                    if (r == null || !"MANGA".equals(J.s(r, "type"))) continue;
                    String f = J.s(r, "format");
                    if (!("MANGA".equals(f) || "ONE_SHOT".equals(f)) || "NOT_YET_RELEASED".equals(J.s(r, "status"))) continue;
                    if (!adult && (J.b(r, "isAdult") || AniList.hasGenre(r, "Hentai"))) continue;
                    int rid = J.i(r, "id", 0);
                    if (rid <= 0 || seen.contains(rid)) continue;
                    score.merge(rid, w * Math.log(2 + Math.max(0, J.i(n, "rating", 0))), Double::sum);
                }
            }
        }
        List<Integer> heavy = new ArrayList<>(seeds);
        heavy.sort((a, b) -> Double.compare(weight.get(b), weight.get(a)));
        for (int k = 0; k < Math.min(12, heavy.size()); k++) {
            int sid = heavy.get(k);
            if (!secret.contains(sid)) {
                JsonObject sm = cachedMedia(sid, 0);
                if (sm == null || !AniList.mature(sm)) continue;
            }
            double w = weight.get(sid);
            for (Object[] n : mdNeighbours(sid, adult, seen)) score.merge((Integer) n[0], w * (Double) n[1] * 2.5, Double::sum);
        }
        List<Integer> order = new ArrayList<>(score.keySet());
        order.sort((a, b) -> Double.compare(score.get(b), score.get(a)));
        Map<String, Double> taste = taste(weight, secret, reads);
        List<Integer> top60 = new ArrayList<>(order.subList(0, Math.min(60, order.size())));
        Map<Integer, JsonObject> cand = new HashMap<>();
        List<Integer> needAl = new ArrayList<>();
        List<Integer> needMd = new ArrayList<>();
        for (int i : top60) {
            JsonObject m = cachedMedia(i, 0);
            if (m != null) cand.put(i, m);
            else if (i > 0) needAl.add(i);
            else needMd.add(i);
        }
        try {
            if (!needAl.isEmpty()) for (Map.Entry<Integer, JsonObject> e : AniList.media(needAl).entrySet()) {
                store.put("media:" + e.getKey(), e.getValue());
                cand.put(e.getKey(), e.getValue());
            }
            if (!needMd.isEmpty()) mdMedia(needMd, cand);
        } catch (IOException ignored) {
        }
        Map<Integer, Double> adj = new HashMap<>();
        for (int i : top60) adj.put(i, score.get(i) * (1 + 0.6 * fit(taste, cand.get(i))));
        top60.sort((a, b) -> Double.compare(adj.get(b), adj.get(a)));
        for (int i : top60) if (picked.size() < 30) picked.add(i);
        for (int i : order) if (picked.size() < 30 && !picked.contains(i)) picked.add(i);
        if (picked.size() < 24 && !genres.isEmpty()) {
            List<String> top = new ArrayList<>(genres.keySet());
            top.sort((a, b) -> Double.compare(genres.get(b), genres.get(a)));
            List<String> use = new ArrayList<>();
            for (String g : top) if (use.size() < 2 && (adult || !"Hentai".equals(g))) use.add(g);
            if (!use.isEmpty()) {
                try {
                    for (Object o : AniList.genrePopular(use, adult)) {
                        JsonObject r = (JsonObject) o;
                        int rid = J.i(r, "id", 0);
                        if (rid <= 0 || seen.contains(rid) || picked.contains(rid)) continue;
                        if ("NOT_YET_RELEASED".equals(J.s(r, "status"))) continue;
                        picked.add(rid);
                        if (picked.size() >= 30) break;
                    }
                } catch (Exception ignored) {
                }
            }
        }
        if (adult) {
            List<Integer> lewd = hentaiLike(tags, seen, picked);
            if (!lewd.isEmpty()) {
                List<Integer> mixed = new ArrayList<>();
                int a = 0;
                int b = 0;
                while (a < picked.size() || b < lewd.size()) {
                    for (int n = 0; n < 2 && a < picked.size(); n++) mixed.add(picked.get(a++));
                    if (b < lewd.size()) mixed.add(lewd.get(b++));
                }
                picked = mixed;
            }
        }
        JsonArray save = new JsonArray();
        save.addAll(picked);
        store.put(key, save);
        return J.obj("shows", J.a(many(picked), "shows"));
    }

    private Map<String, Double> taste(Map<Integer, Double> weight, Set<Integer> secret, Map<Integer, Integer> reads) {
        Map<String, Double> t = new HashMap<>();
        for (Map.Entry<Integer, Double> e : weight.entrySet()) addTaste(t, cachedMedia(e.getKey(), 0), e.getValue());
        long old = System.currentTimeMillis() - 14L * 86400 * 1000;
        for (com.mancat.app.History.Item h : com.mancat.app.History.all()) {
            if (secret.contains(h.show) || h.at > old) continue;
            Integer n = reads.get(h.show);
            if (n != null && n > 2) continue;
            JsonObject m = cachedMedia(h.show, 0);
            if (m != null && AniList.mature(m)) addTaste(t, m, -0.5);
        }
        return t;
    }

    private static void addTaste(Map<String, Double> t, JsonObject m, double w) {
        if (m == null) return;
        for (Object g : J.a(m, "genres")) t.merge("g:" + g, 0.5 * w, Double::sum);
        for (Object tg : J.a(m, "tags")) {
            String n = J.s(tg, "name");
            if (n != null) t.merge("t:" + n, J.i(tg, "rank", 60) / 100.0 * w, Double::sum);
        }
    }

    private static double fit(Map<String, Double> taste, JsonObject m) {
        if (m == null || taste.isEmpty()) return 0;
        Map<String, Double> v = new HashMap<>();
        addTaste(v, m, 1);
        double dot = 0;
        double a = 0;
        double b = 0;
        for (double x : taste.values()) a += x * x;
        for (Map.Entry<String, Double> e : v.entrySet()) {
            b += e.getValue() * e.getValue();
            Double x = taste.get(e.getKey());
            if (x != null) dot += x * e.getValue();
        }
        return a == 0 || b == 0 ? 0 : Math.max(-1, Math.min(1, dot / Math.sqrt(a * b)));
    }

    private static List<Integer> hentaiLike(Map<String, Double> tags, Set<Integer> seen, List<Integer> picked) {
        List<String> top = new ArrayList<>(tags.keySet());
        top.sort((a, b) -> Double.compare(tags.get(b), tags.get(a)));
        List<Integer> out = new ArrayList<>();
        List<List<String>> tries = new ArrayList<>();
        if (top.size() >= 3) tries.add(top.subList(0, 3));
        if (!top.isEmpty()) tries.add(top.subList(0, 1));
        tries.add(new ArrayList<>());
        for (List<String> use : tries) {
            JsonArray got;
            try {
                got = AniList.hentaiLike(use);
            } catch (Exception e) {
                continue;
            }
            List<JsonObject> pool = new ArrayList<>();
            Map<JsonObject, Double> fit = new HashMap<>();
            for (Object o : got) {
                JsonObject r = (JsonObject) o;
                int rid = J.i(r, "id", 0);
                if (rid <= 0 || seen.contains(rid) || picked.contains(rid) || out.contains(rid)) continue;
                if ("NOT_YET_RELEASED".equals(J.s(r, "status"))) continue;
                double f = 0;
                for (Object tg : J.a(r, "tags")) {
                    Double w = tags.get(J.s(tg, "name"));
                    if (w != null) f += w;
                }
                fit.put(r, f);
                pool.add(r);
            }
            pool.sort((x, y) -> Double.compare(fit.get(y), fit.get(x)));
            for (JsonObject r : pool) {
                if (out.size() >= 12) break;
                out.add(J.i(r, "id", 0));
            }
            if (out.size() >= 12) break;
        }
        return out;
    }

    private JsonObject info(int id) throws IOException {
        String key = Tmdb.LANG + ":info9:" + id;
        Object hit = store.get(key, 86400);
        if (hit instanceof JsonObject) {
            traceInfo(id, (JsonObject) hit, true, null);
            return withSimilar(id, J.copy((JsonObject) hit));
        }
        long t0 = System.currentTimeMillis();
        JsonObject d = details(id);
        lap(id, "details", t0);
        JsonArray cast = new JsonArray();
        for (Object e : J.a(J.o(d, "characters"), "edges")) {
            JsonObject node = J.oe(e, "node");
            cast.add(J.obj("character", J.s(J.o(node, "name"), "full"), "characterNative", J.s(J.o(node, "name"), "native"),
                    "characterAlt", J.a(J.o(node, "name"), "alternative"),
                    "characterImage", J.s(J.o(node, "image"), "large"), "main", "MAIN".equals(J.s(e, "role"))));
        }
        JsonArray staff = new JsonArray();
        for (Object e : J.a(J.o(d, "staff"), "edges")) {
            JsonObject node = J.oe(e, "node");
            staff.add(J.obj("name", J.s(J.o(node, "name"), "full"), "role", J.s(e, "role"), "image", J.s(J.o(node, "image"), "large"), "aid", J.i(node, "id", 0)));
        }
        for (Object o : J.a(d, "mdStaff")) staff.add(o);
        JsonObject info = J.obj("score", J.n(d, "averageScore"), "chapters", J.n(d, "chapters"), "volumes", J.n(d, "volumes"),
                "start", iso(J.o(d, "startDate")), "end", iso(J.o(d, "endDate")), "staff", staff, "cast", cast,
                "overview", "");
        String en = plain(J.s(d, "description"));
        Future<String> own = english() ? null : front.submit(Net.carry(() -> mdOverview(id)));
        Future<String> tr = localizeSoon(id, en);
        String ov;
        boolean later = false;
        String mine = null;
        if (own != null) try {
            mine = own.get(700, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
        }
        lap(id, "own-language description " + (mine != null ? "found" : "not found"), t0);
        if (mine != null) ov = mine;
        else try {
            ov = tr.get(english() ? 2000 : 600, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (ov == null) {
                ov = english() ? en : "";
                later = true;
            }
        } catch (Exception e) {
            ov = english() ? en : "";
            later = true;
            overviews.put(id, tr);
        }
        info.put("overview", ov);
        if (later) info.put("overviewLater", true);
        else store.put(key, info);
        lap(id, "translation " + (later ? "pending" : "done"), t0);
        traceInfo(id, info, false, mine != null ? "MangaDex (written in your language)" : later ? (english() ? "AniList" : "AniList, translation still running") : english() ? "AniList" : "AniList, translated by Google Translate");
        JsonObject out = withSimilar(id, J.copy(info));
        lap(id, "similar attached", t0);
        return out;
    }

    private void traceInfo(int id, JsonObject info, boolean cached, String overviewFrom) {
        if (!Trace.on()) return;
        String base = id > 0 ? "AniList" : siteOf(id) != null ? "MangaDex" : "MangaUpdates";
        if (cached) Trace.add(id, "Description", "Cache", "description and details from cache (1 day)");
        String ov = J.s(info, "overview", "");
        Trace.add(id, "Description", overviewFrom == null ? "Cache" : overviewFrom.startsWith("MangaDex") ? "MangaDex" : overviewFrom.contains("Google") ? "Google Translate" : base,
                (overviewFrom == null ? "cached" : overviewFrom) + ", " + ov.length() + " characters");
        JsonArray cast = J.a(info, "cast");
        int main = 0;
        int withImage = 0;
        for (Object c : cast) {
            if (J.b(c, "main")) main++;
            String img = J.s(c, "characterImage");
            if (img != null && !img.contains("/default.")) withImage++;
        }
        Trace.add(id, "Characters", base, cast.size() + " characters (" + main + " main), " + withImage + " with an image; only those are shown");
        int ani = 0;
        int md = 0;
        for (Object s : J.a(info, "staff")) {
            if (J.i(s, "aid", 0) > 0) ani++;
            else md++;
        }
        Trace.add(id, "Staff", base, ani + " people from " + base + (md > 0 ? ", " + md + " from MangaDex" : ""));
        Trace.add(id, "Series info", base, "score " + J.n(info, "score") + ", chapters " + J.n(info, "chapters") + ", volumes " + J.n(info, "volumes") + ", " + J.s(info, "start", "?") + " to " + J.s(info, "end", "?"));
    }

    private JsonObject cachedDetails(int id) {
        Object hit = store.get("det3:" + id, 86400);
        return hit instanceof JsonObject ? (JsonObject) hit : null;
    }

    @SuppressWarnings("unchecked")
    private JsonObject detailsIfComing(int id) {
        JsonObject hit = cachedDetails(id);
        if (hit != null) return hit;
        Object[] use;
        synchronized (detailing) {
            use = detailing.get(id);
        }
        if (use == null) return null;
        try {
            return ((Future<JsonObject>) use[0]).get(15, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) {
            return null;
        }
    }

    private static void lap(int id, String what, long since) {
        com.mancat.app.AppLog.add("series info " + id + ": " + what + " " + (System.currentTimeMillis() - since) + " ms");
    }

    @SuppressWarnings("unchecked")
    private JsonObject details(int id) throws IOException {
        muTagsLater(id);
        JsonObject hit = cachedDetails(id);
        if (hit != null) return hit;
        boolean u = Net.urgent();
        Object[] slot = {null, u};
        Object[] use;
        synchronized (detailing) {
            use = detailing.get(id);
            if (use == null || u && !(Boolean) use[1]) {
                slot[0] = inner.submit(Net.carry(() -> {
                    Net.want(u ? null : () -> cachedDetails(id) == null);
                    try {
                        JsonObject d = id < 0 ? mdDetails(id) : AniList.details(id);
                        store.put("det3:" + id, d);
                        return d;
                    } catch (Net.Skipped s) {
                        JsonObject d = cachedDetails(id);
                        if (d == null) throw s;
                        return d;
                    } finally {
                        Net.want(null);
                        synchronized (detailing) {
                            if (detailing.get(id) == slot) detailing.remove(id);
                        }
                    }
                }));
                detailing.put(id, slot);
                use = slot;
            }
        }
        try {
            return ((Future<JsonObject>) use[0]).get();
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof IOException) throw (IOException) e.getCause();
            throw new IOException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }

    private Future<String> localizeSoon(int id, String english) {
        String k = id + "\n" + english;
        return localizing.computeIfAbsent(k, x -> front.submit(Net.carry(() -> {
            try {
                return localized(id, english);
            } finally {
                localizing.remove(k);
            }
        })));
    }

    private static boolean english() {
        return "en".equals(Community.lang);
    }

    private String mdOverview(int id) {
        if (english()) return null;
        String u = uuidFor(id);
        if (u == null) return null;
        try {
            JsonArray got = MangaDex.fetch(store, Collections.singletonList(u));
            if (got.isEmpty()) return null;
            String t = J.s(J.o(J.o(got.get(0), "attributes"), "description"), Community.lang);
            if (t == null || t.trim().isEmpty()) return null;
            t = MD_LINK.matcher(t).replaceAll("$1").replace("**", "").replace("__", "");
            int cut = t.indexOf("\n---");
            if (cut > 0) t = t.substring(0, cut);
            t = t.replaceAll("\n{3,}", "\n\n").trim();
            return t.isEmpty() ? null : t;
        } catch (IOException e) {
            return null;
        }
    }

    private JsonObject backupInfo(int id, JsonObject m) {
        int mal = J.i(m, "idMal", 0);
        if (mal <= 0) return null;
        try {
            JsonObject in = Jikan.info(store, mal);
            in.remove("synopsis");
            in.put("similar", new JsonArray());
            in.put("more", new JsonArray());
            in.put("later", true);
            return in;
        } catch (IOException e) {
            return null;
        }
    }

    private String similarKey(int id) {
        return (siteOf(id) != null ? "ssim11:" : "sim41:") + Similar.version() + ":" + (com.mancat.app.App.prefs().mature() ? 1 : 0) + ":" + id;
    }

    private JsonObject withSimilar(int id, JsonObject info) {
        Object hit = store.get(similarKey(id), 86400);
        if (hit instanceof JsonObject && J.b(hit, "partial") && store.get(similarKey(id), 600) == null) hit = null;
        if (hit instanceof JsonObject && muable(id) && !J.b(hit, "mu") && store.get("muof1:" + id, 0) != null) hit = null;
        if (hit instanceof JsonObject && id > 0 && !J.b(hit, "lc") && store.get("listcats2:" + id, 0) != null) hit = null;
        if (hit instanceof JsonObject) {
            info.put("similar", J.a(hit, "similar"));
            info.put("more", J.a(hit, "more"));
            long made = J.n(hit, "made") == null ? 0 : J.n(hit, "made").longValue();
            String age = made > 0 ? " made " + (System.currentTimeMillis() - made) / 1000 + " s ago" : "";
            info.put("similarTrace", "with series info, from cache" + age + "\n" + J.s(hit, "trace", "no earlier trace"));
        } else {
            info.put("similar", new JsonArray());
            info.put("more", new JsonArray());
            info.put("later", true);
        }
        return info;
    }

    private final Map<Integer, java.util.concurrent.CompletableFuture<JsonArray>[]> stackParts = new HashMap<>();

    public JsonObject stacks(int id, long wait) throws Exception {
        java.util.concurrent.CompletableFuture<JsonArray>[] parts;
        synchronized (stackParts) {
            parts = stackParts.get(id);
        }
        if (parts == null) {
            parts = stackJobs(id);
            java.util.concurrent.CompletableFuture<JsonArray>[] mine = parts;
            synchronized (stackParts) {
                stackParts.put(id, mine);
            }
            java.util.concurrent.CompletableFuture.allOf(mine).whenComplete((v, e) -> {
                synchronized (stackParts) {
                    stackParts.remove(id, mine);
                }
            });
        }
        if (wait > 0) {
            try {
                java.util.concurrent.CompletableFuture.allOf(parts).get(wait, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (java.util.concurrent.TimeoutException ignored) {
            }
        } else java.util.concurrent.CompletableFuture.allOf(parts).join();
        JsonArray[] got = new JsonArray[parts.length];
        boolean later = false;
        for (int i = 0; i < parts.length; i++) {
            got[i] = parts[i].getNow(null);
            if (got[i] == null) {
                later = true;
                got[i] = new JsonArray();
            }
        }
        JsonArray ranked = Community.rank(Community.mix(got), null);
        if (id > 0) try {
            List<String> titles = new ArrayList<>();
            for (Object o : ranked) titles.add(J.s(o, "title", ""));
            Map<String, List<String>> lc = listCatsFrom(titles);
            Object had = store.get("listcats2:" + id, 0);
            JsonObject keep = had instanceof JsonObject ? J.copy((JsonObject) had) : new JsonObject();
            for (Map.Entry<String, List<String>> e : lc.entrySet()) {
                JsonArray a = new JsonArray();
                a.addAll(e.getValue());
                keep.put(e.getKey(), a);
            }
            if (!keep.isEmpty()) {
                store.put("listcats2:" + id, keep);
                MuTags.member(id, keep.keySet());
            }
            if (Trace.on() && !lc.isEmpty()) {
                StringBuilder b = new StringBuilder();
                for (Map.Entry<String, List<String>> e : lc.entrySet()) b.append(b.length() == 0 ? "" : "; ").append(e.getKey()).append(" from ").append(e.getValue());
                Trace.add(id, "Categories", "Mancat", "from user list titles: " + b);
            }
        } catch (RuntimeException ignored) {
        }
        if (Trace.on()) {
            String[] names = siteOf(id) != null ? new String[0] : new String[]{"MyAnimeList", "Shikimori", "Goodreads", "Bangumi", "Kitsu", "AniList"};
            for (int i = 0; i < parts.length; i++) {
                String n = i < names.length ? names[i] : "MyAnimeList";
                boolean done = parts[i].getNow(null) != null;
                if (done) Trace.forget(id, "User lists", n, "still loading");
                Trace.add(id, "User lists", n, done ? got[i].size() + " lists" : "still loading");
                if (!done) parts[i].thenAccept(arr -> {
                    Trace.forget(id, "User lists", n, "still loading");
                    Trace.add(id, "User lists", n, (arr == null ? 0 : arr.size()) + " lists, arrived late");
                });
            }
            Trace.add(id, "User lists", "Mancat", ranked.size() + " lists shown after merging and ranking");
        }
        return J.obj("stacks", ranked, "later", later);
    }

    @SuppressWarnings("unchecked")
    private java.util.concurrent.CompletableFuture<JsonArray>[] stackJobs(int id) throws Exception {
        JsonObject d = details(id);
        int mal = J.i(d, "idMal", 0);
        if (mal == 0) {
            JsonObject self = cachedMedia(id, 0);
            if (self != null) mal = J.i(self, "idMal", 0);
        }
        List<String> titles = new ArrayList<>();
        JsonObject media = cachedMedia(id, 0);
        for (JsonObject src : Arrays.asList(media, d)) {
            JsonObject t = J.o(src, "title");
            for (String v : Arrays.asList(J.s(t, "english"), J.s(t, "romaji"))) if (v != null && !v.trim().isEmpty() && !titles.contains(v)) titles.add(v);
        }
        String nativeTitle = J.s(J.o(media, "title"), "native");
        if (nativeTitle == null) nativeTitle = J.s(J.o(d, "title"), "native");
        int m = mal;
        String nat = nativeTitle;
        if (siteOf(id) != null) {
            List<String> tags = strings(J.a(d, "siteTags"));
            if (tags.isEmpty()) tags = strings(J.a(media, "siteTags"));
            List<String> rare = new ArrayList<>();
            for (String t : tags) if (DoujinTags.weight(t) >= 1) rare.add(t);
            for (String t : tags) if (!rare.contains(t)) rare.add(t);
            List<String> asks = new ArrayList<>(rare.subList(0, Math.min(3, rare.size())));
            if (asks.isEmpty()) asks.add(lewd(media) ? "hentai" : "manga");
            List<java.util.concurrent.CompletableFuture<JsonArray>> all = new ArrayList<>();
            for (String q : asks) all.add(later(() -> straight(Community.search(store, q))));
            return all.toArray(new java.util.concurrent.CompletableFuture[0]);
        }
        java.util.concurrent.CompletableFuture<JsonArray> a = later(() -> Community.stacks(store, m));
        java.util.concurrent.CompletableFuture<JsonArray> b = later(() -> Community.shikimori(store, m));
        java.util.concurrent.CompletableFuture<JsonArray> c = later(() -> Community.goodreads(store, titles));
        java.util.concurrent.CompletableFuture<JsonArray> e = later(() -> Community.bangumi(store, nat));
        java.util.concurrent.CompletableFuture<JsonArray> k = later(() -> Community.kitsu(store, id, m));
        java.util.concurrent.CompletableFuture<JsonArray> g = later(() -> Community.anilist(store, id));
        if (lewd(media)) {
            List<String> asks = new ArrayList<>();
            for (String t : adultTop(adultTaste(media))) if (asks.size() < 2 && AniList.ADULT.contains(t)) asks.add(t.toLowerCase(java.util.Locale.ROOT));
            if (asks.isEmpty()) asks.add("KR".equals(J.s(media, "countryOfOrigin")) ? "smut" : "hentai");
            List<java.util.concurrent.CompletableFuture<JsonArray>> all = new ArrayList<>(Arrays.asList(a, b, c, e, k, g));
            boolean bl = false;
            for (Object o : J.a(media, "tags")) if ("Boys' Love".equals(J.s((JsonObject) o, "name"))) bl = true;
            boolean keepBl = bl;
            for (String q : asks) all.add(later(() -> keepBl ? Community.search(store, q) : straight(Community.search(store, q))));
            return all.toArray(new java.util.concurrent.CompletableFuture[0]);
        }
        return new java.util.concurrent.CompletableFuture[]{a, b, c, e, k, g};
    }

    private static final java.util.regex.Pattern BL_LIST = java.util.regex.Pattern.compile(
            "(?i)\\b(bl|yaoi|boys'?\\s?love|shou?nen[ -]?ai|gay|omegaverse|bara|m\\s?/\\s?m|mxm|lgbtq?\\+?)\\b");

    private static JsonArray straight(JsonArray in) {
        JsonArray out = new JsonArray();
        for (Object o : in) {
            if (!(o instanceof JsonObject)) continue;
            String text = J.s((JsonObject) o, "title") + " " + J.s((JsonObject) o, "about");
            if (!BL_LIST.matcher(text).find()) out.add(o);
        }
        return out;
    }

    private static final java.util.concurrent.ExecutorService MATCH = java.util.concurrent.Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "list-match");
        t.setDaemon(true);
        return t;
    });

    private static final java.util.concurrent.ExecutorService LISTS = java.util.concurrent.Executors.newFixedThreadPool(8, r -> {
        Thread t = new Thread(r, "lists");
        t.setDaemon(true);
        return t;
    });

    private static java.util.concurrent.CompletableFuture<JsonArray> later(java.util.function.Supplier<JsonArray> f) {
        return java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try {
                JsonArray v = f.get();
                return v == null ? new JsonArray() : v;
            } catch (RuntimeException ex) {
                return new JsonArray();
            }
        }, LISTS);
    }

    public JsonObject listTitles(JsonArray names, boolean adult) {
        try {
            return listTitles(names);
        } catch (Exception e) {
            return cachedTitles(names);
        }
    }

    private JsonObject cachedTitles(JsonArray names) {
        JsonArray out = new JsonArray();
        for (Object n : names) {
            Object t = store.get("stt1:" + Community.lang + ":" + n, 0);
            out.add(t instanceof String ? t : String.valueOf(n));
        }
        return J.obj("titles", out);
    }

    public JsonObject listTitles(JsonArray names) {
        String lang = Community.lang;
        List<String> missing = new ArrayList<>();
        for (Object n : names) {
            String k = "stt1:" + lang + ":" + n;
            if (!(store.get(k, 30L * 86400) instanceof String) && !missing.contains(String.valueOf(n))) missing.add(String.valueOf(n));
        }
        if (!missing.isEmpty()) {
            try {
                List<String> got = Translate.google(missing, "auto", lang);
                for (int i = 0; i < missing.size() && i < got.size(); i++) store.put("stt1:" + lang + ":" + missing.get(i), got.get(i));
            } catch (IOException | RuntimeException ignored) {
            }
        }
        JsonArray out = new JsonArray();
        for (Object n : names) {
            Object t = store.get("stt1:" + lang + ":" + n, 0);
            out.add(t instanceof String ? t : String.valueOf(n));
        }
        return J.obj("titles", out);
    }

    public JsonObject searchStacks(String query) {
        return J.obj("stacks", Community.rank(Community.search(store, query), query));
    }

    public JsonObject profile(String user) {
        return Community.profile(store, user);
    }

    public JsonObject stack(int stackId) throws Exception {
        if (Community.anilist(stackId)) return J.obj("shows", cards(Community.anilistIds(store, stackId)));
        if (Community.goodreads(stackId) || Community.bangumi(stackId) || Community.kitsu(stackId)) {
            Set<Integer> found = new java.util.LinkedHashSet<>();
            List<String> names = Community.kitsu(stackId) ? Community.kitsuTitles(store, stackId)
                    : Community.bangumi(stackId) ? Community.bangumiTitles(store, stackId) : Community.goodreadsTitles(store, stackId);
            if (names.size() > 40) names = names.subList(0, 40);
            boolean adult = com.mancat.app.App.prefs().mature();
            List<java.util.concurrent.Future<Integer>> jobs = new ArrayList<>();
            for (int i = 0; i < names.size(); i++) {
                List<String> tries = new ArrayList<>(Community.variants(names.get(i)));
                jobs.add(MATCH.submit(() -> {
                    for (String v : tries) {
                        int al = mdMatch(v, adult);
                        if (al != 0) return al;
                    }
                    return 0;
                }));
            }
            for (java.util.concurrent.Future<Integer> j : jobs) {
                try {
                    int al = j.get(60, java.util.concurrent.TimeUnit.SECONDS);
                    if (al != 0) found.add(al);
                } catch (Exception e) {
                    j.cancel(true);
                }
            }
            return J.obj("shows", cards(new ArrayList<>(found)));
        }
        Map<Integer, Integer> ids = malToAniList(Community.stack(store, stackId));
        return J.obj("shows", cards(new ArrayList<>(ids.keySet())));
    }

    private Object[] mdVotes(int id, JsonObject self, Set<Integer> family) {
        String uuid = uuidFor(id);
        if (uuid == null) return null;
        Object md = null;
        try {
            JsonArray got = MangaDex.fetch(store, Collections.singletonList(uuid));
            if (!got.isEmpty()) md = got.get(0);
        } catch (IOException ignored) {
        }
        if (md == null) return null;
        Object found = md;
        Future<List<Integer>> creatorsF = inner.submit(Net.carry(() -> {
            List<Integer> out = new ArrayList<>();
            String selfTitle = compact(J.s(J.oe(self, "title"), "romaji"));
            int c = 0;
            for (String creator : MangaDex.creators(found)) {
                if (c++ >= 2) break;
                try {
                    for (Object o : MangaDex.byCreator(store, creator)) {
                        if (uuid.equals(J.s(o, "id"))) continue;
                        int al = MangaDex.anilistOf(o);
                        int rid = al > 0 ? al : J.i(adopt(o), "id", 0);
                        if (rid == 0 || family.contains(rid)) continue;
                        String t = compact(J.s(J.o(J.o(o, "attributes"), "title"), "ja-ro"));
                        if (selfTitle.length() >= 6 && t.length() >= 6 && (t.startsWith(selfTitle.substring(0, 6)))) continue;
                        if (!out.contains(rid)) out.add(rid);
                    }
                } catch (IOException ignored) {
                }
            }
            return out;
        }));
        Map<Integer, Double> mu = new HashMap<>();
        List<Future<Integer>> picks = new ArrayList<>();
        List<Integer> counts = new ArrayList<>();
        for (Object[] r : muable(id) ? new ArrayList<Object[]>() : Community.mangaUpdates(store, MangaDex.link(md, "mu"))) {
            if (picks.size() >= 11) break;
            String title = (String) r[0];
            picks.add(inner.submit(Net.carry(() -> mdMatch(title))));
            counts.add((Integer) r[1]);
        }
        long until = System.currentTimeMillis() + 10000;
        for (int i = 0; i < picks.size(); i++) {
            int rid;
            try {
                rid = picks.get(i).get(Math.max(1, until - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                picks.get(i).cancel(true);
                continue;
            }
            if (rid != 0 && !family.contains(rid)) mu.merge(rid, 0.25 * Community.votes(counts.get(i), 30), Double::sum);
        }
        List<Integer> by = new ArrayList<>();
        try {
            by = creatorsF.get(40, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
        return new Object[]{mu, by};
    }

    public void warmSimilar(int id) throws Exception {
        if (store.get(similarKey(id), 86400) instanceof JsonObject) return;
        similar(id);
    }

    public JsonObject similar(int id) throws Exception {
        if (Net.urgent()) return similarNow(id);
        Net.urgent(true);
        try {
            return similarNow(id);
        } catch (Exception e) {
            Net.urgent(false);
            return similarNow(id);
        } finally {
            Net.urgent(false);
        }
    }

    private static <T> T finished(Future<T> f) throws Exception {
        try {
            return f.get();
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable c = e.getCause();
            if (c instanceof Exception) throw (Exception) c;
            throw e;
        }
    }

    private final Map<Integer, StringBuilder> notes = new java.util.concurrent.ConcurrentHashMap<>();

    private void note(int id, String text) {
        StringBuilder b = notes.get(id);
        if (b != null) synchronized (b) {
            b.append(b.length() == 0 ? "" : "; ").append(text);
        }
    }

    public JsonObject staleCovers(int id) {
        Object hit = store.get(similarKey(id), 0);
        JsonArray out = new JsonArray();
        boolean mature = com.mancat.app.App.prefs().mature();
        if (hit instanceof JsonObject) for (Object o : J.a(hit, "similar")) {
            String c = J.s(o, "cover");
            if (c != null && (mature || !J.b(o, "mature")) && out.size() < 24) out.add(c);
        }
        return J.obj("covers", out);
    }

    private final Map<Integer, Future<JsonObject>> siteLate = new java.util.concurrent.ConcurrentHashMap<>();

    public JsonObject similarSites(int id) throws Exception {
        Future<JsonObject> f = siteLate.remove(id);
        if (f == null) return null;
        try {
            return f.get(30, java.util.concurrent.TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            return null;
        }
    }

    private void traceSimilar(int id, JsonObject rec, boolean cached) {
        if (!Trace.on()) return;
        if (cached) Trace.add(id, "Similar series", "Cache", "list from cache");
        JsonObject why = J.o(rec, "why");
        int n = 0;
        int firstMore = J.a(rec, "similar").size();
        List<Object> all = new ArrayList<>(J.a(rec, "similar"));
        all.addAll(J.a(rec, "more"));
        for (Object o : all) {
            int rid = J.i(o, "id", 0);
            StringBuilder b = new StringBuilder(++n + ". " + J.s(o, "title", "?") + (n > firstMore ? " (more, below the first " + firstMore + ")" : ""));
            String main = null;
            List<String[]> reasons = new ArrayList<>();
            for (Object r : J.a(why, String.valueOf(rid))) {
                String[] p = String.valueOf(r).split("\\|", 2);
                String text = p.length > 1 ? p[1] : "";
                if (main == null && !"Mancat".equals(p[0])) main = p[0];
                b.append("\n   ").append(p[0]).append(": ").append(text);
                reasons.add(new String[]{p[0], text, brief(text)});
            }
            String shared = sharedLabels(cachedMedia(id, 0), cachedMedia(rid, 0));
            if (!shared.isEmpty()) {
                b.append("\n   Matched categories: ").append(shared);
                reasons.add(new String[]{"Mancat", "matched categories: " + shared, "match " + shared.split(", ").length});
            }
            if (why == null) b.append("\n   (made before reasons were recorded)");
            else if (J.a(why, String.valueOf(rid)).isEmpty()) {
                b.append("\n   AniList: genre filler, same genres as this series");
                reasons.add(new String[]{"AniList", "genre filler, same genres as this series", "filler"});
            }
            Trace.card(id, main == null ? "Mancat" : main, b.toString(), rid, J.s(o, "title", "?"), J.s(o, "cover"), reasons);
        }
    }

    private static final java.util.regex.Pattern NUM = java.util.regex.Pattern.compile("(\\d+(?:\\.\\d+)?)");

    private static String brief(String text) {
        java.util.regex.Matcher m = NUM.matcher(text);
        String n = m.find() ? m.group(1) : "";
        if (text.startsWith("orientation differs")) return "other orientation";
        if (text.startsWith("same body traits")) return "same body";
        if (text.startsWith("has what user lists")) return "list category";
        if (text.startsWith("in ") && text.contains("user lists with")) return "in " + n + " lists";
        if (text.startsWith("genres differ")) return "other genres";
        if (text.startsWith("not ecchi")) return "not ecchi";
        if (text.startsWith("shares ") && text.endsWith(" genres")) return n + "/" + text.replaceAll(".* of (\\d+) genres", "$1") + " genres";
        if (text.contains("shares niche categories")) return "niche " + n + "%";
        if (text.contains("shared niche categories")) return "niche";
        if (text.contains("category recommendation")) return "category rec #" + n;
        if (text.contains("votes")) return n + " votes";
        if (text.startsWith("score")) return "= " + n;
        if (text.contains("also read")) return "co-read " + n + "%";
        if (text.contains("taste")) return "taste " + n + "%";
        if (text.contains("category match")) return "categories " + n + "%";
        if (text.contains("similar titles")) return "similar " + n + "%";
        if (text.contains("most voted categories")) return "categories";
        if (text.contains("author")) return "same author";
        if (text.contains("filler")) return "filler";
        if (text.contains("recommendations")) return "recommended";
        if (text.contains("recommended it")) return n.isEmpty() ? "recommended" : n + " votes";
        return text.length() > 18 ? text.substring(0, 18) : text;
    }

    private JsonObject similarNow(int id) throws Exception {
        Object[] was = Trace.scope(id, "Similar series");
        try {
            return similarTraced(id);
        } finally {
            Trace.end(was);
        }
    }

    private JsonObject similarTraced(int id) throws Exception {
        Object hit = store.get(similarKey(id), 86400);
        Number madeAt = hit instanceof JsonObject ? J.n((JsonObject) hit, "made") : null;
        boolean fresh = madeAt != null && System.currentTimeMillis() - madeAt.longValue() < 180000;
        if (!fresh && hit instanceof JsonObject && muable(id) && !J.b(hit, "mu") && store.get("muof1:" + id, 0) == null && store.get("mutagmiss2:" + id, 2L * 86400) == null) {
            Future<?> f = muTagsLater(id);
            if (f != null && !f.isDone()) try {
                f.get(4000, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception ignored) {
            }
        }
        if (hit instanceof JsonObject && J.b(hit, "partial") && store.get(similarKey(id), 600) == null) hit = null;
        if (!fresh && hit instanceof JsonObject && muable(id) && !J.b(hit, "mu") && store.get("muof1:" + id, 0) != null) hit = null;
        if (!fresh && hit instanceof JsonObject && id > 0 && !J.b(hit, "lc") && store.get("listcats2:" + id, 0) != null) hit = null;
        if (hit instanceof JsonObject) {
            traceSimilar(id, (JsonObject) hit, true);
            JsonObject out = new JsonObject((JsonObject) hit);
            if (siteLate.containsKey(id)) out.put("sitesLater", true);
            else out.remove("sitesLater");
            long made = J.n(out, "made") == null ? 0 : J.n(out, "made").longValue();
            String age = made > 0 ? " made " + (System.currentTimeMillis() - made) / 1000 + " s ago" : "";
            out.put("trace", "from cache" + age + "\n" + J.s(out, "trace", "no earlier trace"));
            return out;
        }
        long began = System.currentTimeMillis();
        Trace.drop(id, "Similar series");
        notes.put(id, new StringBuilder());
        JsonObject rec;
        String path;
        try {
            rec = similarMade(id);
        } finally {
            StringBuilder b = notes.remove(id);
            path = b == null || b.length() == 0 ? "no notes" : b.toString();
        }
        traceSimilar(id, rec, false);
        JsonArray list = J.a(rec, "similar");
        StringBuilder t = new StringBuilder(path).append("\n").append(System.currentTimeMillis() - began).append(" ms, ").append(list.size()).append(" shown");
        JsonObject whyAll = J.o(rec, "why");
        for (int i = 0; i < list.size(); i++) {
            Object o = list.get(i);
            t.append("\n  ").append(i + 1).append(". [").append(J.i(o, "id", 0) < 0 ? "site" : "anilist").append("] ").append(J.s(o, "title"));
            StringBuilder r = new StringBuilder();
            for (Object w : J.a(whyAll, String.valueOf(J.i(o, "id", 0)))) {
                String x = String.valueOf(w);
                if (r.length() > 160) break;
                r.append(r.length() == 0 ? "" : "; ").append(x.length() > 70 ? x.substring(0, 70) : x);
            }
            if (r.length() > 0) t.append("  <- ").append(r);
        }
        Object pool = store.get("simpool1:" + id, 0);
        if (pool instanceof JsonArray) {
            int n = 0;
            for (Object o : (JsonArray) pool) {
                if (J.b(o, "p")) continue;
                if (n++ >= 12) break;
                int rid = J.i(o, "id", 0);
                JsonObject m = cachedMedia(rid, 0);
                String name = m == null ? String.valueOf(rid) : J.s(J.o(m, "title"), "english") != null ? J.s(J.o(m, "title"), "english") : J.s(J.o(m, "title"), "romaji", String.valueOf(rid));
                StringBuilder r = new StringBuilder();
                for (Object w : J.a(o, "w")) {
                    String x = String.valueOf(w);
                    if (r.length() > 120) break;
                    r.append(r.length() == 0 ? "" : "; ").append(x.length() > 60 ? x.substring(0, 60) : x);
                }
                t.append("\n  not shown ").append(n).append(". ").append(name).append(" score ").append(String.format(java.util.Locale.ROOT, "%.2f", J.d(o, "s", 0))).append("  <- ").append(r);
            }
        }
        JsonObject out = new JsonObject(rec);
        out.put("trace", t.toString());
        out.put("made", System.currentTimeMillis());
        if (store.get(similarKey(id), 86400) instanceof JsonObject) store.put(similarKey(id), out);
        return out;
    }

    private JsonObject similarMade(int id) throws Exception {
        long t0 = System.currentTimeMillis();
        Future<JsonObject> detF = inner.submit(Net.carry(() -> details(id)));
        boolean failed = false;
        JsonObject self = cachedMedia(id, 0);
        boolean ecchi = self != null && AniList.hasGenre(self, "Ecchi");
        Future<List<Integer>> detailF = ecchi ? front.submit(Net.carry(() -> detailLike(id, false))) : null;
        Set<Integer> family = new HashSet<>();
        family.add(id);
        if (self != null) for (Object e : J.a(J.o(self, "relations"), "edges")) {
            JsonObject n = J.oe(e, "node");
            if ("MANGA".equals(J.s(n, "type"))) family.add(J.i(n, "id", 0));
        }
        Future<Map<Integer, Integer>> malF = null;
        Future<List<Object[]>> muRecF = muable(id) ? inner.submit(Net.carry(() -> muRecs(id, family, t0 + 5200))) : null;
        Future<List<Object[]>> listF = id > 0 && (self == null || !lewd(self)) ? inner.submit(Net.carry(() -> listMates(id, family, t0 + 6000))) : null;
        Future<List<Object[]>> nearF = null;
        Future<Object[]> mdF = null;
        if (self != null && !lewd(self)) {
            JsonObject early = self;
            int earlyMal = J.i(self, "idMal", 0);
            if (earlyMal > 0) malF = inner.submit(Net.carry(() -> malToAniList(Community.mal(store, earlyMal))));
            nearF = inner.submit(Net.carry(() -> mdNeighbours(id, false, family)));
            mdF = inner.submit(Net.carry(() -> mdVotes(id, early, family)));
            note(id, "started early");
        }
        JsonObject d = finished(detF);
        note(id, "details " + (System.currentTimeMillis() - t0) + " ms");
        if (lewd(self) && siteOf(id) != null) {
            note(id, "adult, opened from site");
            JsonArray doujin = siteAlike(id, self);
            if (doujin.size() >= 4) {
                JsonObject rec = J.obj("similar", doujin, "more", new JsonArray());
                store.put(similarKey(id), rec);
                return rec;
            }
        }
        if (lewd(self)) {
            note(id, "adult, " + J.s(self, "countryOfOrigin", "?") + (siteOf(id) == null && "JP".equals(J.s(self, "countryOfOrigin")) ? ", site search on" : ", site search off"));
            JsonObject me = self;
            JsonObject det = d;
            Future<JsonArray> twinF = siteOf(id) == null && "JP".equals(J.s(self, "countryOfOrigin")) ? front.submit(Net.carry(() -> siteTwinAlike(me, det))) : null;
            boolean[] shaky = {false};
            JsonArray lewd = adultAlike(self, family, d, shaky);
            note(id, "anilist " + lewd.size() + (shaky[0] ? " (some queries failed)" : ""));
            JsonArray base = lewd;
            boolean late = false;
            if (twinF != null) {
                try {
                    JsonArray fromSites = twinF.get(Math.max(1, t0 + 6000 - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
                    note(id, "sites " + fromSites.size());
                    lewd = blend(fromSites, lewd);
                } catch (java.util.concurrent.TimeoutException e) {
                    late = true;
                } catch (Exception e) {
                    note(id, "sites failed: " + e);
                    twinF.cancel(true);
                }
            }
            lewd = lewdPersonal(self, notSelf(self, lewd));
            note(id, "after merge " + lewd.size());
            if (lewd.size() >= 4 || AniList.hasGenre(self, "Hentai")) {
                JsonObject rec = J.obj("similar", lewd, "more", new JsonArray());
                if (shaky[0] && lewd.size() < 12 || late) rec.put("partial", true);
                if (!lewd.isEmpty() || !shaky[0]) store.put(similarKey(id), rec);
                if (late) {
                    note(id, "sites still running, shown later");
                    rec.put("sitesLater", true);
                    boolean wobbly = shaky[0];
                    Future<JsonArray> pending = twinF;
                    siteLate.put(id, side.submit(Net.carry(() -> {
                        JsonArray fromSites;
                        try {
                            fromSites = pending.get(Math.max(1, t0 + 25000 - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
                        } catch (Exception e) {
                            pending.cancel(true);
                            return null;
                        }
                        JsonArray all = lewdPersonal(me, notSelf(me, blend(fromSites, base)));
                        JsonObject done = J.obj("similar", all, "more", new JsonArray(), "made", System.currentTimeMillis(),
                                "trace", "sites " + fromSites.size() + " at " + (System.currentTimeMillis() - t0) + " ms, " + all.size() + " shown");
                        if (wobbly && all.size() < 12) done.put("partial", true);
                        store.put(similarKey(id), done);
                        return done;
                    })));
                }
                return rec;
            }
        }
        Map<Integer, Double> score = new HashMap<>();
        Map<Integer, List<String>> why = new HashMap<>();
        Map<Integer, JsonObject> inline = new HashMap<>();
        for (Object n : J.a(J.o(d, "recommendations"), "nodes")) {
            JsonObject r = J.o(n, "mediaRecommendation");
            if (r == null || !"MANGA".equals(J.s(r, "type"))) continue;
            String f = J.s(r, "format");
            if (!("MANGA".equals(f) || "ONE_SHOT".equals(f)) || "NOT_YET_RELEASED".equals(J.s(r, "status"))) continue;
            if (J.b(r, "isAdult") || AniList.hasGenre(r, "Hentai")) continue;
            int rid = J.i(r, "id", 0);
            if (family.contains(rid)) continue;
            inline.put(rid, withCover(card(r)));
            score.merge(rid, 0.35 * Community.votes(Math.max(1, J.i(n, "rating", 1)), 8), Double::sum);
            because(why, rid, "AniList|users recommended it (" + J.i(n, "rating", 1) + " votes)");
        }
        int malId = J.i(d, "idMal", 0);
        if (malId == 0 && self != null) malId = J.i(self, "idMal", 0);
        int mal = malId;
        JsonObject selfMedia = self;
        if (malF == null) malF = inner.submit(Net.carry(() -> malToAniList(Community.mal(store, mal))));
        if (nearF == null) nearF = inner.submit(Net.carry(() -> mdNeighbours(id, false, family)));
        if (mdF == null) mdF = inner.submit(Net.carry(() -> mdVotes(id, selfMedia, family)));
        JsonArray moreGenres = J.a(d, "genres").isEmpty() && self != null ? J.a(self, "genres") : J.a(d, "genres");
        String moreCountry = J.s(d, "countryOfOrigin") == null && self != null ? J.s(self, "countryOfOrigin") : J.s(d, "countryOfOrigin");
        Future<JsonArray> moreF = moreGenres.isEmpty() ? null : inner.submit(Net.carry(() -> alike(moreGenres, moreCountry)));
        note(id, "normal path");
        boolean partial = false;
        try {
            Map<Integer, Integer> got = malF.get(Math.max(1, t0 + 5000 - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            note(id, "mal " + got.size() + " at " + (System.currentTimeMillis() - t0) + " ms");
            for (Map.Entry<Integer, Integer> e : got.entrySet()) {
                if (!family.contains(e.getKey())) {
                    score.merge(e.getKey(), 0.35 * Community.votes(e.getValue(), 4), Double::sum);
                    because(why, e.getKey(), "MyAnimeList|users recommended it (" + e.getValue() + ")");
                }
            }
        } catch (java.util.concurrent.TimeoutException e) {
            partial = true;
            note(id, "mal skipped at " + (System.currentTimeMillis() - t0) + " ms");
        } catch (Exception e) {
            note(id, "mal failed at " + (System.currentTimeMillis() - t0) + " ms: " + e);
        }
        try {
            List<Object[]> got = nearF.get(Math.max(1, t0 + 4500 - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            note(id, "mangadex near " + got.size() + " at " + (System.currentTimeMillis() - t0) + " ms");
            for (Object[] n : got) {
                double sc = Math.max(0, Math.min(1.0, ((Double) n[1] - 0.75) / 0.25));
                score.merge((Integer) n[0], 0.2 * sc, Double::sum);
                because(why, (Integer) n[0], "MangaDex|similar titles list, " + Math.round((Double) n[1] * 100) + "% match");
            }
        } catch (java.util.concurrent.TimeoutException e) {
            partial = true;
            note(id, "mangadex near skipped at " + (System.currentTimeMillis() - t0) + " ms");
        } catch (Exception e) {
            note(id, "mangadex near failed at " + (System.currentTimeMillis() - t0) + " ms: " + e);
        }
        boolean muUsed = false;
        if (muRecF != null) try {
            List<Object[]> got = muRecF.get(Math.max(1, t0 + 6000 - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            if (got == null) {
                partial = true;
                got = new ArrayList<>();
            } else if (store.get("muof1:" + id, 0) != null) muUsed = true;
            note(id, "mangaupdates direct " + got.size() + " at " + (System.currentTimeMillis() - t0) + " ms");
            for (Object[] r : got) {
                score.merge((Integer) r[0], (Double) r[1], Double::sum);
                because(why, (Integer) r[0], (String) r[2]);
            }
        } catch (java.util.concurrent.TimeoutException e) {
            partial = true;
            note(id, "mangaupdates direct skipped at " + (System.currentTimeMillis() - t0) + " ms");
        } catch (Exception e) {
            note(id, "mangaupdates direct failed: " + e);
        }
        Object[] mdGot = null;
        try {
            mdGot = mdF.get(Math.max(1, t0 + 3000 - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            note(id, "votes at " + (System.currentTimeMillis() - t0) + " ms");
        } catch (java.util.concurrent.TimeoutException e) {
            partial = true;
            note(id, "votes skipped at " + (System.currentTimeMillis() - t0) + " ms");
        } catch (Exception e) {
            note(id, "votes failed at " + (System.currentTimeMillis() - t0) + " ms: " + e);
        }
        if (mdGot != null) {
            @SuppressWarnings("unchecked") Map<Integer, Double> mu = (Map<Integer, Double>) mdGot[0];
            for (Map.Entry<Integer, Double> e : mu.entrySet()) {
                score.merge(e.getKey(), e.getValue(), Double::sum);
                because(why, e.getKey(), "MangaUpdates|recommendations and category recommendations");
            }
            if (detailF != null) try {
                for (int rid : detailF.get(40, java.util.concurrent.TimeUnit.SECONDS)) if (!family.contains(rid)) {
                    score.merge(rid, 0.35, Math::max);
                    because(why, rid, "MangaUpdates|shares its most voted categories");
                }
            } catch (Exception ignored) {
            }
            @SuppressWarnings("unchecked") List<Integer> by = (List<Integer>) mdGot[1];
            if (by.size() > 10) {
                note(id, "same author skipped, " + by.size() + " works looks like a studio");
                by = new ArrayList<>();
            }
            JsonObject selfNowM = self != null ? self : cachedMedia(id, 0);
            boolean selfSide = selfNowM != null && SIDE.matcher(String.join(" ", titles(selfNowM))).find();
            for (int rid : by) {
                JsonObject bm = cachedMedia(rid, 0);
                if (!selfSide && bm != null && SIDE.matcher(String.join(" ", titles(bm))).find()) continue;
                score.merge(rid, 0.03, Math::max);
                because(why, rid, "MangaDex|same author or artist");
            }
        }
        boolean listsLate = false;
        if (listF != null) try {
            List<Object[]> got = listF.get(Math.max(1, t0 + 2500 - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            note(id, "user lists " + got.size() + " at " + (System.currentTimeMillis() - t0) + " ms");
            for (Object[] r : got) {
                score.merge((Integer) r[0], (Double) r[1], Double::sum);
                because(why, (Integer) r[0], (String) r[2]);
            }
        } catch (java.util.concurrent.TimeoutException e) {
            partial = true;
            listsLate = true;
            note(id, "user lists late at " + (System.currentTimeMillis() - t0) + " ms, added after");
        } catch (Exception e) {
            note(id, "user lists failed: " + e);
        }
        double coScale = 0.06;
        for (int[] e : coNeighbours(id, family)) {
            score.merge(e[0], coScale * e[1] / 255.0, Double::sum);
            because(why, e[0], "Mancat|readers of this also read it, strength " + Math.round(e[1] / 2.55) + "%");
        }
        note(id, "local index at " + (System.currentTimeMillis() - t0) + " ms");
        List<Integer> order = new ArrayList<>(score.keySet());
        order.sort((x, y) -> Double.compare(score.get(y), score.get(x)));
        if (order.size() > 48) order = new ArrayList<>(order.subList(0, 48));
        if (ecchi) {
            Map<String, Double> seedCats = muVector(id);
            if (seedCats.size() >= 3) {
                List<Integer> head = new ArrayList<>(order.subList(0, Math.min(24, order.size())));
                long ecchiEnd = System.currentTimeMillis() + 1500;
                Map<Integer, Future<String>> uu = new HashMap<>();
                for (int rid : head) uu.put(rid, outer.submit(Net.carry(() -> uuidFor(rid))));
                Map<String, Integer> byUuid = new HashMap<>();
                for (int rid : head) {
                    try {
                        String u = uu.get(rid).get(Math.max(1, ecchiEnd - 700 - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
                        if (u != null) byUuid.put(u, rid);
                    } catch (Exception ignored) {
                    }
                }
                Map<Integer, Future<Map<String, Double>>> vecs = new HashMap<>();
                try {
                    for (Object cand : MangaDex.fetch(store, new ArrayList<>(byUuid.keySet()))) {
                        Integer rid = byUuid.get(J.s(cand, "id"));
                        String mu = MangaDex.link(cand, "mu");
                        if (rid != null && mu != null) vecs.put(rid, outer.submit(Net.carry(() -> muVectorOf(mu))));
                    }
                } catch (Exception ignored) {
                }
                Map<Integer, Double> sims = new HashMap<>();
                for (int rid : head) {
                    Map<String, Double> v = new HashMap<>();
                    Future<Map<String, Double>> f = vecs.get(rid);
                    if (f != null) try {
                        v = f.get(Math.max(1, ecchiEnd - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
                    } catch (Exception ignored) {
                    }
                    if (!v.isEmpty()) sims.put(rid, cosine(seedCats, v));
                }
                double avg = 0;
                for (double x : sims.values()) avg += x;
                avg = sims.isEmpty() ? 0 : avg / sims.size();
                for (int rid : head) {
                    Double cs = sims.get(rid);
                    score.put(rid, score.get(rid) * 0.4 + 2.0 * (cs == null ? avg : cs));
                    if (cs != null) because(why, rid, "MangaUpdates|category match " + Math.round(cs * 100) + "%");
                }
                for (int rid : order) if (!head.contains(rid)) score.put(rid, score.get(rid) * 0.4);
                order.sort((x, y) -> Double.compare(score.get(y), score.get(x)));
                note(id, "ecchi check at " + (System.currentTimeMillis() - t0) + " ms");
            }
        }
        List<Integer> fetch = new ArrayList<>();
        for (int rid : order) if (!inline.containsKey(rid)) fetch.add(rid);
        Map<Integer, JsonObject> card = new HashMap<>(inline);
        for (Object o : cards(fetch)) card.put(J.i(o, "id", 0), (JsonObject) o);
        JsonObject sideSelf = self != null ? self : cachedMedia(id, 0);
        if (sideSelf != null) {
            Set<String> selfNames = new HashSet<>();
            for (String t : titles(sideSelf)) {
                String f = t == null ? "" : t.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
                if (f.length() >= 6) selfNames.add(f);
            }
            card.entrySet().removeIf(en -> {
                JsonObject m = cachedMedia(en.getKey(), 0);
                List<String> names = new ArrayList<>();
                names.add(J.s(en.getValue(), "title", ""));
                if (m != null) names.addAll(titles(m));
                for (String t : names) if (t != null && selfNames.contains(t.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", ""))) return true;
                return false;
            });
        }
        if (sideSelf == null || !SIDE.matcher(String.join(" ", titles(sideSelf))).find()) card.entrySet().removeIf(en -> {
            JsonObject m = cachedMedia(en.getKey(), 0);
            String all = J.s(en.getValue(), "title", "") + " " + (m == null ? "" : String.join(" ", titles(m)));
            return SIDE.matcher(all).find();
        });
        if (!lewd(self)) card.entrySet().removeIf(en -> {
            JsonObject m = cachedMedia(en.getKey(), 0);
            return AniList.hasGenre(en.getValue(), "Hentai") || m != null && (J.b(m, "isAdult") || AniList.hasGenre(m, "Hentai"));
        });
        note(id, "cards " + fetch.size() + " at " + (System.currentTimeMillis() - t0) + " ms");
        Map<String, Double> taste = personalTaste();
        Map<Integer, Double> adjusted = new HashMap<>();
        JsonObject selfNow = self != null ? self : cachedMedia(id, 0);
        Set<String> selfL = selfNow == null ? new HashSet<>() : labels(selfNow);
        List<String> fromLists = listCats(id);
        selfL.addAll(fromLists);
        String selfO = orientation(selfL);
        boolean selfQueer = false;
        for (String x : selfL) if (BL.contains(x) || GL.contains(x)) selfQueer = true;
        if (selfO == null && !selfQueer) selfO = "hetero";
        Set<String> selfBody = bodyKeys(selfL);
        LocalDate selfStart = selfNow == null ? null : AniList.startDate(selfNow);
        int selfYear = selfStart == null ? 0 : selfStart.getYear();
        for (int rid : order) {
            JsonObject c = card.get(rid);
            if (c == null) continue;
            JsonObject m = cachedMedia(rid, 0);
            Set<String> cl = labels(m != null ? m : c);
            double shape = 1;
            int candYear = J.i(c, "year", 0);
            int older = selfYear > 0 && candYear > 0 ? selfYear - candYear : 0;
            if (older > 8) {
                shape *= Math.max(0.3, 1 - 0.05 * (older - 8));
                because(why, rid, "Mancat|" + older + " years older than this series");
            }
            String co = orientation(cl);
            if (selfO != null && co != null && !selfO.equals(co)) {
                shape *= 0.15;
                because(why, rid, "Mancat|orientation differs: " + co + ", this series is " + selfO);
            }
            Set<Object> selfG = new HashSet<>(J.a(selfNow, "genres"));
            Set<Object> candG = new HashSet<>(J.a(m != null ? m : c, "genres"));
            if (selfG.size() > 1 && !candG.isEmpty()) {
                int hit = 0;
                for (Object g : selfG) if (candG.contains(g)) hit++;
                double cover = (double) hit / selfG.size();
                shape *= hit == 0 ? 0.1 : 0.25 + 0.75 * Math.sqrt(cover);
                if (hit == 0) because(why, rid, "Mancat|genres differ: has none of " + selfG);
                else if (cover < 1) because(why, rid, "Mancat|shares " + hit + " of " + selfG.size() + " genres");
                if (ecchi && !candG.contains("Ecchi")) {
                    shape *= 0.8;
                    because(why, rid, "Mancat|not ecchi, this series is");
                }
            }
            List<String> sameList = new ArrayList<>();
            for (String l : fromLists) if (cl.contains(l)) sameList.add(l);
            if (!sameList.isEmpty()) {
                shape *= 1 + Math.min(0.9, 0.45 * sameList.size());
                because(why, rid, "Mancat|has what user lists call this series: " + String.join(", ", sameList));
            }
            List<String> sameBody = new ArrayList<>();
            if (!selfBody.isEmpty()) for (String k : bodyKeys(cl)) if (selfBody.contains(k)) sameBody.add(k);
            if (!sameBody.isEmpty()) {
                shape *= 1 + Math.min(0.8, 0.4 * sameBody.size());
                because(why, rid, "Mancat|same body traits: " + String.join(", ", sameBody));
            }
            double ft = fit(taste, m != null ? m : c);
            double nb = 0;
            boolean byCat = false;
            for (String w : why.getOrDefault(rid, Collections.emptyList())) if (w.contains("niche categories")) byCat = true;
            if (!byCat) {
                StringBuilder nn = new StringBuilder();
                for (String l : MuTags.of(id)) if (MuTags.usage(l) > 0 && MuTags.usage(l) <= 2500 && MuTags.of(rid).contains(l)) {
                    nb += MuTags.rarity(l);
                    nn.append(nn.length() == 0 ? "" : ", ").append(l);
                }
                if (nb > 0) because(why, rid, "MangaUpdates|shared niche categories: " + nn);
            }
            adjusted.put(rid, score.get(rid) * (1 + 0.45 * ft) * (1 + Math.min(1.0, nb / 8)) * shape);
            if (ft > 0.05) because(why, rid, "Mancat|fits your taste " + Math.round(ft * 100) + "%");
        }
        JsonArray similar = new JsonArray();
        Map<String, Integer> nameAt = new HashMap<>();
        List<Integer> left = new ArrayList<>(adjusted.keySet());
        List<JsonObject> picked = new ArrayList<>();
        Map<Integer, Double> pickedAt = new HashMap<>();
        while (!left.isEmpty() && similar.size() < 24) {
            int best = 0;
            double top = -1e9;
            for (int rid : left) {
                double overlap = 0;
                for (JsonObject p : picked) overlap = Math.max(overlap, genreOverlap(card.get(rid), p));
                double v = adjusted.get(rid) - 0.12 * overlap * adjusted.get(rid);
                if (v > top) {
                    top = v;
                    best = rid;
                }
            }
            left.remove((Integer) best);
            List<String> names = flatNames(best, card.get(best));
            Integer at = null;
            for (String n : names) if (nameAt.containsKey(n)) at = nameAt.get(n);
            if (at != null) {
                if (best > 0 && J.i(similar.get(at), "id", 0) < 0) {
                    similar.set(at, card.get(best));
                    for (String n : names) nameAt.put(n, at);
                    pickedAt.put(best, top);
                }
                continue;
            }
            for (String n : names) nameAt.put(n, similar.size());
            pickedAt.put(best, top);
            picked.add(card.get(best));
            similar.add(card.get(best));
        }
        int clean = 0;
        for (Object o : similar) if (!J.b(o, "mature")) clean++;
        boolean muKnown = store.get("muof1:" + id, 0) != null;
        boolean thin = similar.size() < 18;
        int fillTo = muKnown ? 18 : 12;
        if ((similar.size() < 12 || clean < 9) && !muKnown || muKnown && thin) {
            java.util.Set<Integer> have = new java.util.HashSet<>();
            have.add(id);
            for (Object o : similar) have.add(J.i(o, "id", 0));
            if (self == null) self = cachedMedia(id, 0);
            JsonArray genres = J.a(d, "genres");
            if (genres.isEmpty() && self != null) genres = J.a(self, "genres");
            String country = J.s(d, "countryOfOrigin");
            if (country == null && self != null) country = J.s(self, "countryOfOrigin");
            if (!genres.isEmpty()) {
                try {
                    List<JsonObject> pool = new ArrayList<>();
                    for (Object o : alike(genres, country)) {
                        JsonObject r = (JsonObject) o;
                        if (!have.contains(J.i(r, "id", 0)) && !"NOT_YET_RELEASED".equals(J.s(r, "status"))) pool.add(r);
                    }
                    java.util.Collections.shuffle(pool, new java.util.Random(id));
                    Set<String> mine = self == null ? new HashSet<>() : labels(self);
                    mine.addAll(MuTags.of(id));
                    Map<Integer, Integer> shared = new HashMap<>();
                    for (JsonObject r : pool) {
                        int n = 0;
                        for (String l : labels(r)) if (mine.contains(l)) n++;
                        shared.put(J.i(r, "id", 0), n);
                    }
                    pool.sort((x, y) -> Integer.compare(shared.get(J.i(y, "id", 0)), shared.get(J.i(x, "id", 0))));
                    for (JsonObject r : pool) {
                        if (similar.size() >= fillTo && clean >= 12) break;
                        if (mine.isEmpty() || shared.get(J.i(r, "id", 0)) < Math.min(3, mine.size())) break;
                        boolean dup = false;
                        for (String n : flatNames(J.i(r, "id", 0), r)) if (nameAt.containsKey(n)) dup = true;
                        if (dup) continue;
                        if (cachedMedia(J.i(r, "id", 0), 0) == null) store.put("media:" + J.i(r, "id", 0), r);
                        JsonObject c = withCover(card(r));
                        if (!J.b(c, "mature")) clean++;
                        similar.add(c);
                        because(why, J.i(c, "id", 0), "AniList|filler: same genres " + genres + ", list was short");
                    }
                } catch (IOException e) {
                    failed = true;
                }
            }
        }
        JsonArray more = new JsonArray();
        try {
            java.util.Set<Integer> have = new java.util.HashSet<>();
            have.add(id);
            for (Object o : similar) have.add(J.i(o, "id", 0));
            List<Integer> rest = new ArrayList<>(adjusted.keySet());
            rest.sort((x, y) -> Double.compare(adjusted.get(y), adjusted.get(x)));
            for (int rid : rest) if (have.add(rid) && card.get(rid) != null && adjusted.get(rid) >= 0.2) more.add(card.get(rid));
            if (self == null) self = cachedMedia(id, 0);
            JsonArray genres = J.a(d, "genres");
            if (genres.isEmpty() && self != null) genres = J.a(self, "genres");
            String country = J.s(d, "countryOfOrigin");
            if (country == null && self != null) country = J.s(self, "countryOfOrigin");
            if (!genres.isEmpty() && (!muKnown || thin)) {
                for (Object o : moreF != null ? finished(moreF) : alike(genres, country)) {
                    JsonObject r = (JsonObject) o;
                    if (have.contains(J.i(r, "id", 0)) || "NOT_YET_RELEASED".equals(J.s(r, "status"))) continue;
                    if (J.b(r, "isAdult") || AniList.hasGenre(r, "Hentai")) continue;
                    more.add(withCover(card(r)));
                }
            }
        } catch (Exception e) {
            failed = true;
        }
        note(id, "more at " + (System.currentTimeMillis() - t0) + " ms");
        JsonObject rec = J.obj("similar", similar, "more", more);
        JsonObject whyOut = new JsonObject();
        List<Object> both = new ArrayList<>(similar);
        both.addAll(more);
        for (Object o : both) {
            int rid = J.i(o, "id", 0);
            JsonArray a = new JsonArray();
            if (why.containsKey(rid)) a.addAll(why.get(rid));
            if (score.containsKey(rid)) a.add("Mancat|score " + String.format(java.util.Locale.ROOT, "%.2f", pickedAt.containsKey(rid) ? pickedAt.get(rid) : adjusted.containsKey(rid) ? adjusted.get(rid) : score.get(rid)));
            whyOut.put(String.valueOf(rid), a);
        }
        rec.put("why", whyOut);
        if (muUsed) rec.put("mu", true);
        if (!fromLists.isEmpty()) rec.put("lc", true);
        if (partial) rec.put("partial", true);
        if (listsLate) {
            Set<Integer> have = new HashSet<>(family);
            for (Object o : similar) have.add(J.i(o, "id", 0));
            for (Object o : more) have.add(J.i(o, "id", 0));
            boolean adultOk = lewd(self);
            Future<List<Object[]>> pending = listF;
            rec.put("sitesLater", true);
            siteLate.put(id, side.submit(Net.carry(() -> {
                List<Object[]> got;
                try {
                    got = pending.get(Math.max(1, t0 + 20000 - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
                } catch (Exception e) {
                    com.mancat.app.AppLog.add("similar " + id + ": user lists gave up at " + (System.currentTimeMillis() - t0) + " ms");
                    return null;
                }
                Map<Integer, Double> best = new HashMap<>();
                for (Object[] r : got) {
                    int rid = (Integer) r[0];
                    if (rid > 0 && !have.contains(rid)) best.merge(rid, (Double) r[1], Double::sum);
                }
                List<Integer> ids = new ArrayList<>(best.keySet());
                ids.sort((x, y) -> Double.compare(best.get(y), best.get(x)));
                if (ids.size() > 9) ids = new ArrayList<>(ids.subList(0, 9));
                JsonArray add = new JsonArray();
                for (Object o : cards(ids)) {
                    JsonObject m = cachedMedia(J.i(o, "id", 0), 0);
                    if (!adultOk && (AniList.hasGenre((JsonObject) o, "Hentai") || m != null && (J.b(m, "isAdult") || AniList.hasGenre(m, "Hentai")))) continue;
                    add.add(o);
                }
                com.mancat.app.AppLog.add("similar " + id + ": user lists " + got.size() + " at " + (System.currentTimeMillis() - t0) + " ms, " + add.size() + " added");
                return J.obj("similar", add);
            })));
        }
        if (!failed) store.put(similarKey(id), rec);
        if (Trace.on()) {
            Set<Integer> shown = new HashSet<>();
            for (Object o : similar) shown.add(J.i(o, "id", 0));
            Map<Integer, Double> fin = new HashMap<>();
            for (Map.Entry<Integer, Double> e : score.entrySet()) fin.put(e.getKey(), adjusted.getOrDefault(e.getKey(), e.getValue()));
            List<Integer> all = new ArrayList<>(fin.keySet());
            all.sort((x, y) -> Double.compare(fin.get(y), fin.get(x)));
            JsonArray pool = new JsonArray();
            for (int rid : all.subList(0, Math.min(400, all.size()))) {
                if (rid == 0 || family.contains(rid)) continue;
                JsonArray w = new JsonArray();
                w.addAll(why.getOrDefault(rid, Collections.emptyList()));
                pool.add(J.obj("id", rid, "s", fin.get(rid), "p", shown.contains(rid), "w", w));
            }
            store.put("simpool1:" + id, pool);
        }
        return rec;
    }

    public List<Trace.Entry> simPool(int id) {
        List<Trace.Entry> out = new ArrayList<>();
        Object hit = store.get("simpool1:" + id, 0);
        if (!(hit instanceof JsonArray)) return out;
        for (Object o : (JsonArray) hit) {
            List<String[]> reasons = new ArrayList<>();
            for (Object r : J.a(o, "w")) {
                String[] p = String.valueOf(r).split("\\|", 2);
                String text = p.length > 1 ? p[1] : "";
                reasons.add(new String[]{p[0], text, brief(text)});
            }
            Trace.Entry e = new Trace.Entry("Similar series", "Mancat", "", -1);
            e.show = J.i(o, "id", 0);
            e.score = J.n(o, "s") == null ? 0 : J.n(o, "s").doubleValue();
            e.picked = J.b(o, "p");
            e.reasons = reasons;
            out.add(e);
        }
        return out;
    }

    public void dress(List<Trace.Entry> list) {
        List<Integer> ids = new ArrayList<>();
        for (Trace.Entry e : list) if (e.title == null) ids.add(e.show);
        Map<Integer, JsonObject> got = new HashMap<>();
        for (Object o : cards(ids)) got.put(J.i(o, "id", 0), (JsonObject) o);
        for (Trace.Entry e : list) {
            JsonObject c = got.get(e.show);
            if (c == null) continue;
            e.title = J.s(c, "title", "?");
            e.cover = J.s(c, "cover");
            e.mature = J.b(c, "mature");
        }
    }

    public JsonObject moreSimilarNow(int id, int page) throws Exception {
        return urgently(() -> moreSimilar(id, page));
    }

    public JsonObject moreSimilar(int id, int page) throws Exception {
        JsonObject self = cachedMedia(id, 0);
        JsonArray out = new JsonArray();
        if (self == null) return J.obj("shows", out);
        if (lewd(self) && siteOf(id) != null) {
            JsonArray site = siteMore(id, self, page);
            if (!site.isEmpty()) return J.obj("shows", site);
        }
        if (lewd(self)) return J.obj("shows", adultMore(self, id, page));
        JsonArray mu = muMore(id, self, page);
        if (!mu.isEmpty() || store.get("muof1:" + id, 0) != null) return J.obj("shows", mu);
        JsonArray genres = J.a(self, "genres");
        if (genres.isEmpty()) return J.obj("shows", out);
        String country = J.s(self, "countryOfOrigin");
        StringBuilder k = new StringBuilder("alikep2:").append(page).append(':').append(country);
        for (Object g : genres) k.append('|').append(g);
        String key = k.toString();
        Object hit = store.get(key, 3L * 86400);
        JsonArray a;
        if (hit instanceof JsonArray) a = (JsonArray) hit;
        else {
            a = AniList.alike(genres, country, page);
            if (!a.isEmpty()) store.put(key, a);
        }
        for (Object o : a) {
            JsonObject r = (JsonObject) o;
            if (J.i(r, "id", 0) == id || "NOT_YET_RELEASED".equals(J.s(r, "status"))) continue;
            JsonObject c = withCover(card(r));
            out.add(c);
            if (Trace.on()) {
                List<String[]> rs = new ArrayList<>();
                rs.add(new String[]{"AniList", "more page " + page + ": genre filler " + genres, "filler p" + page});
                Trace.card(id, "AniList", "more p" + page + ". " + J.s(c, "title", "?") + "\n   AniList: genre filler " + genres, J.i(c, "id", 0), J.s(c, "title", "?"), J.s(c, "cover"), rs);
            }
        }
        return J.obj("shows", out);
    }

    private final Map<Integer, Set<Integer>> moreSeen = new java.util.concurrent.ConcurrentHashMap<>();

    private JsonArray muMore(int id, JsonObject self, int page) {
        JsonArray out = new JsonArray();
        if (!muable(id)) return out;
        Object known = store.get("muof1:" + id, 0);
        long sid = known instanceof Number ? ((Number) known).longValue() : 0;
        Object ser = sid == 0 ? null : store.get("mu1:" + sid, 0);
        if (!(ser instanceof JsonObject)) return out;
        List<Object[]> top = nicheTop((JsonObject) ser, listCats(id));
        if (top.size() < 2) return out;
        boolean mature = com.mancat.app.App.prefs().mature();
        boolean straight = !MangaUpdates.queer((JsonObject) ser);
        List<int[]> pairs = new ArrayList<>();
        for (int[] p : new int[][]{{0, 1}, {0, 2}, {0, 3}, {1, 2}}) if (p[1] < top.size()) pairs.add(p);
        List<Future<JsonObject>> jobs = new ArrayList<>();
        for (int[] p : pairs) {
            List<String> ask = Arrays.asList((String) top.get(p[0])[0], (String) top.get(p[1])[0]);
            jobs.add(front.submit(Net.carry(() -> MangaUpdates.category(store, ask, new ArrayList<>(), null, page, mature, straight))));
        }
        for (String b : bodyAsks((JsonObject) ser)) {
            List<String> ask = Collections.singletonList(b);
            jobs.add(front.submit(Net.carry(() -> MangaUpdates.category(store, ask, new ArrayList<>(), null, page, mature, straight))));
        }
        int widePage = Math.max(1, page - 1);
        for (Object[] t : top) {
            List<String> ask = Collections.singletonList((String) t[0]);
            jobs.add(front.submit(Net.carry(() -> MangaUpdates.category(store, ask, new ArrayList<>(), null, widePage, mature, straight))));
        }
        Map<Long, Object[]> hits = new LinkedHashMap<>();
        for (int k = 0; k < jobs.size(); k++) {
            Future<JsonObject> f = jobs.get(k);
            boolean pairJob = k < pairs.size();
            try {
                for (Object o : J.a(f.get(8, java.util.concurrent.TimeUnit.SECONDS), "rows")) {
                    Number rs = J.n(o, "series_id");
                    if (rs == null || rs.longValue() == sid) continue;
                    Object[] h = hits.computeIfAbsent(rs.longValue(), x -> new Object[]{o, new int[2]});
                    ((int[]) h[1])[0]++;
                    if (pairJob) ((int[]) h[1])[1]++;
                }
            } catch (Exception ignored) {
            }
        }
        LocalDate selfStart = AniList.startDate(self);
        int selfYear = selfStart == null ? 0 : selfStart.getYear();
        List<Object[]> order = new ArrayList<>(hits.values());
        java.util.function.ToIntFunction<Object[]> old = h -> {
            int y;
            try {
                y = Integer.parseInt(J.s(h[0], "year", "").trim());
            } catch (NumberFormatException e) {
                y = 0;
            }
            return selfYear > 0 && y > 0 && selfYear - y > 8 ? 1 : 0;
        };
        order.sort((x, y) -> {
            int c = ((int[]) y[1])[1] - ((int[]) x[1])[1];
            if (c != 0) return c;
            c = old.applyAsInt(x) - old.applyAsInt(y);
            return c != 0 ? c : ((int[]) y[1])[0] - ((int[]) x[1])[0];
        });
        Set<Object> selfG = new HashSet<>(J.a(self, "genres"));
        int needG = Math.min(2, selfG.size());
        Set<String> selfL = labels(self);
        selfL.addAll(listCats(id));
        String selfO = orientation(selfL);
        boolean queer = false;
        for (String x : selfL) if (BL.contains(x) || GL.contains(x)) queer = true;
        if (selfO == null && !queer) selfO = "hetero";
        if (page <= 2) moreSeen.remove(id);
        Set<Integer> have = moreSeen.computeIfAbsent(id, x -> java.util.concurrent.ConcurrentHashMap.newKeySet());
        Object simHit = store.get(similarKey(id), 0);
        for (Object o : J.a(simHit, "similar")) have.add(J.i(o, "id", 0));
        for (Object o : J.a(simHit, "more")) have.add(J.i(o, "id", 0));
        have.add(id);
        for (Object[] h : order) {
            JsonObject rec = (JsonObject) h[0];
            long rs = J.n(rec, "series_id").longValue();
            Object mapped = store.get("mumapt1:" + rs, 30L * 86400);
            JsonObject m = mapped instanceof Number && ((Number) mapped).intValue() > 0 ? cachedMedia(((Number) mapped).intValue(), 0) : null;
            if (m == null) m = cachedMedia(muId(rs), 0);
            if (m == null) m = adoptMu(rec);
            String co = orientation(labels(m));
            if (selfO != null && co != null && !selfO.equals(co)) continue;
            int[] cnt = (int[]) h[1];
            if (cnt[1] == 0 && cnt[0] < 2) {
                int g = 0;
                for (Object x : J.a(m, "genres")) if (selfG.contains(x)) g++;
                if (g < needG) continue;
            }
            JsonObject c = withCover(card(m));
            int cid = J.i(c, "id", 0);
            if (cid == 0 || !have.add(cid) || !mature && J.b(c, "mature")) continue;
            out.add(c);
            if (Trace.on()) {
                String t = "MangaUpdates more page " + page + ", found by " + cnt[0] + " of " + jobs.size() + " category searches" + (cnt[1] > 0 ? ", " + cnt[1] + " of them with two categories at once" : ", genres match");
                List<String[]> why = new ArrayList<>();
                why.add(new String[]{"MangaUpdates", t, "page " + page});
                Trace.card(id, "MangaUpdates", "more p" + page + ". " + J.s(c, "title", "?") + "\n   " + t, cid, J.s(c, "title", "?"), J.s(c, "cover"), why);
            }
        }
        return out;
    }

    private static final java.util.regex.Pattern MD_LINK = java.util.regex.Pattern.compile("\\[([^\\]]*)\\]\\([^)]*\\)");

    private JsonObject mdDetails(int id) throws IOException {
        JsonObject m = media(id);
        if (m == null) throw new IOException("not found");
        String text = J.s(m, "description");
        if (text != null) {
            text = MD_LINK.matcher(text).replaceAll("$1").replace("**", "").replace("__", "");
            int cut = text.indexOf("\n---");
            if (cut > 0) text = text.substring(0, cut);
        }
        return J.obj("genres", J.a(m, "genres"), "countryOfOrigin", J.s(m, "countryOfOrigin"), "chapters", J.n(m, "chapters"),
                "volumes", J.n(m, "volumes"), "startDate", J.o(m, "startDate"), "description", text, "mdStaff", J.a(m, "mdStaff"));
    }

    private Map<Integer, Integer> malToAniList(List<int[]> recs) {
        Map<Integer, Integer> out = new LinkedHashMap<>();
        List<Integer> need = new ArrayList<>();
        for (int[] r : recs) {
            Object known = store.get("mal2al1:" + r[0], 30L * 86400);
            if (known instanceof Number) {
                int al = ((Number) known).intValue();
                if (al > 0) out.merge(al, r[1], Math::max);
            } else need.add(r[0]);
        }
        if (need.isEmpty()) return out;
        try {
            Map<Integer, JsonObject> got = AniList.byMal(need);
            for (int r : need) {
                JsonObject m = got.get(r);
                store.put("mal2al1:" + r, m == null ? 0 : J.i(m, "id", 0));
                if (m != null && cachedMedia(J.i(m, "id", 0), 6 * 3600) == null) store.put("media:" + J.i(m, "id", 0), m);
            }
            for (int[] r : recs) {
                JsonObject m = got.get(r[0]);
                if (m != null && (!J.b(m, "isAdult") || com.mancat.app.App.prefs().mature())) out.merge(J.i(m, "id", 0), r[1], Math::max);
            }
        } catch (IOException ignored) {
        }
        return out;
    }

    private int mdMatch(String title) {
        return mdMatch(title, false);
    }

    private int mdMatch(String title, boolean adult) {
        String key = (adult ? "mu2id1a:" : "mu2id1:") + title.toLowerCase(java.util.Locale.ROOT);
        Object known = store.get(key, 30L * 86400);
        if (known instanceof Number) return ((Number) known).intValue();
        int found = 0;
        try {
            for (Object o : MangaDex.search(store, title, adult, 3)) {
                JsonObject at = J.o(o, "attributes");
                boolean same = false;
                for (Object v : J.o(at, "title").values()) if (com.mancat.engine.source.TitleMatch.strict(title, String.valueOf(v)) >= 0.9) same = true;
                for (Object alt : J.a(at, "altTitles")) for (Object v : ((JsonObject) alt).values()) if (com.mancat.engine.source.TitleMatch.strict(title, String.valueOf(v)) >= 0.9) same = true;
                if (!same) continue;
                int al = MangaDex.anilistOf(o);
                found = al > 0 ? al : J.i(adopt(o), "id", 0);
                break;
            }
            store.put(key, found);
        } catch (IOException ignored) {
        }
        return found;
    }

    public List<String[]> tasteLog(int id) {
        List<String[]> out = new ArrayList<>();
        int follows = com.mancat.app.Library.followIds().size();
        int hist = 0;
        int skipped = 0;
        for (com.mancat.app.History.Item h : com.mancat.app.History.all()) {
            if (hist >= 40) break;
            hist++;
            JsonObject m = cachedMedia(h.show, 0);
            if (m == null || AniList.mature(m)) skipped++;
        }
        int interests = com.mancat.app.App.prefs().interests().size();
        out.add(new String[]{"Mancat", "built from " + follows + " followed series (weight 1.0), last " + hist + " read series (0.8, " + skipped + " left out as 18+ or not cached) and " + interests + " picked interests (0.4)"});
        Map<String, Double> t = personalTaste();
        if (t.isEmpty()) {
            out.add(new String[]{"Mancat", "nothing yet, read or follow a few series"});
            return out;
        }
        List<Map.Entry<String, Double>> top = new ArrayList<>(t.entrySet());
        top.sort((x, y) -> Double.compare(y.getValue(), x.getValue()));
        double max = top.get(0).getValue();
        StringBuilder g = new StringBuilder();
        StringBuilder tg = new StringBuilder();
        int gn = 0;
        int tn = 0;
        for (Map.Entry<String, Double> e : top) {
            if (e.getValue() <= 0) break;
            String k = e.getKey();
            String line = k.substring(2) + " " + Math.round(e.getValue() / max * 100) + "%";
            if (k.startsWith("g:") && gn < 8) {
                g.append(gn++ == 0 ? "" : ", ").append(line);
            } else if (k.startsWith("t:") && tn < 15) {
                tg.append(tn++ == 0 ? "" : ", ").append(line);
            }
        }
        out.add(new String[]{"AniList", "your top genres: " + g});
        out.add(new String[]{"AniList", "your top tags: " + tg});
        JsonObject self = cachedMedia(id, 0);
        if (self != null) {
            Map<String, Double> v = new HashMap<>();
            addTaste(v, self, 1);
            List<String[]> hits = new ArrayList<>();
            List<String> miss = new ArrayList<>();
            for (String k : v.keySet()) {
                Double x = t.get(k);
                if (x != null && x > 0) hits.add(new String[]{k.substring(2), String.valueOf(Math.round(x / max * 100))});
                else miss.add(k.substring(2));
            }
            hits.sort((x, y) -> Integer.parseInt(y[1]) - Integer.parseInt(x[1]));
            StringBuilder h = new StringBuilder();
            for (String[] x : hits) h.append(h.length() == 0 ? "" : ", ").append(x[0]).append(' ').append(x[1]).append('%');
            out.add(new String[]{"Mancat", "this series fits your taste " + Math.round(fit(t, self) * 100) + "%"});
            if (h.length() > 0) out.add(new String[]{"Mancat", "matches what you like: " + h});
            if (!miss.isEmpty()) out.add(new String[]{"Mancat", "new to you: " + String.join(", ", miss)});
        }
        return out;
    }

    private Map<String, Double> personalTaste() {
        Map<String, Double> t = new HashMap<>();
        for (int f : com.mancat.app.Library.followIds()) addTaste(t, cachedMedia(f, 0), 1.0);
        int n = 0;
        for (com.mancat.app.History.Item h : com.mancat.app.History.all()) {
            if (n++ >= 40) break;
            JsonObject m = cachedMedia(h.show, 0);
            if (m != null && !AniList.mature(m)) addTaste(t, m, 0.8);
        }
        for (int i : com.mancat.app.App.prefs().interests()) addTaste(t, cachedMedia(i, 0), 0.4);
        return t;
    }

    private static double genreOverlap(JsonObject a, JsonObject b) {
        if (a == null || b == null) return 0;
        Set<Object> x = new HashSet<>(J.a(a, "genres"));
        Set<Object> y = new HashSet<>(J.a(b, "genres"));
        if (x.isEmpty() || y.isEmpty()) return 0;
        int both = 0;
        for (Object g : x) if (y.contains(g)) both++;
        return (double) both / (x.size() + y.size() - both);
    }

    private static boolean lewd(JsonObject self) {
        return self != null && (J.b(self, "isAdult") || AniList.hasGenre(self, "Hentai")) && com.mancat.app.App.prefs().mature();
    }

    private interface AdultAsk {
        JsonArray run() throws IOException;
    }

    private static JsonArray adultQuery(AdultAsk ask, boolean[] shaky) {
        for (int i = 0; i < 2; i++) {
            try {
                return ask.run();
            } catch (IOException e) {
                if (i == 0) {
                    try {
                        Thread.sleep(1500);
                    } catch (InterruptedException x) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        shaky[0] = true;
        return null;
    }

    private static Map<String, Double> adultTaste(JsonObject m) {
        Map<String, Double> w = new HashMap<>();
        for (Object o : J.a(m, "tags")) {
            if (!(o instanceof JsonObject)) continue;
            JsonObject t = (JsonObject) o;
            String n = J.s(t, "name");
            int rank = J.i(t, "rank", 0);
            if (n == null || rank < 40 || AniList.GENERAL.contains(n) || t.getBoolean("isAdult", false) && !AniList.ADULT.contains(n)) continue;
            w.put(n, rank / 100.0 * AniList.idf(n));
        }
        for (Object g : J.a(m, "genres")) {
            String n = String.valueOf(g);
            if (!"Hentai".equals(n)) w.put("g:" + n, 0.8 * AniList.idf("g:" + n));
        }
        return w;
    }

    private static List<String> adultTop(Map<String, Double> mine) {
        List<String> top = new ArrayList<>();
        for (String n : mine.keySet()) if (!n.startsWith("g:")) top.add(n);
        top.sort((a, b) -> Double.compare(mine.get(b), mine.get(a)));
        return top;
    }

    private static double norm(Map<String, Double> w) {
        double s = 0;
        for (double v : w.values()) s += v * v;
        return Math.sqrt(s);
    }

    private static void adultScore(JsonArray got, Map<String, Double> mine, Set<Integer> skip, Map<Integer, JsonObject> rows, Map<Integer, Double> score) {
        double self = norm(mine);
        for (Object o : got) {
            JsonObject r = (JsonObject) o;
            int rid = J.i(r, "id", 0);
            if (rid <= 0 || skip.contains(rid) || rows.containsKey(rid) || "NOT_YET_RELEASED".equals(J.s(r, "status"))) continue;
            Map<String, Double> theirs = adultTaste(r);
            double dot = 0;
            for (Map.Entry<String, Double> e : theirs.entrySet()) {
                Double w = mine.get(e.getKey());
                if (w != null) dot += w * e.getValue();
            }
            double n = norm(theirs);
            rows.put(rid, r);
            score.put(rid, self == 0 || n == 0 ? 0 : dot / (self * n));
        }
    }

    private JsonArray adultRanked(Map<Integer, JsonObject> rows, Map<Integer, Double> score, int limit) {
        return adultRanked(rows, score, limit, Collections.emptySet());
    }

    private JsonArray adultRanked(Map<Integer, JsonObject> rows, Map<Integer, Double> score, int limit, Set<Integer> thin) {
        List<Integer> ids = new ArrayList<>(rows.keySet());
        ids.sort((a, b) -> Double.compare(score.get(b), score.get(a)));
        JsonArray out = new JsonArray();
        for (int rid : ids) {
            if (out.size() >= limit) break;
            if (!thin.contains(rid) && cachedMedia(rid, 0) == null) store.put("media:" + rid, rows.get(rid));
            out.add(withCover(card(rows.get(rid))));
        }
        return out;
    }

    private static List<String> strings(JsonArray a) {
        List<String> out = new ArrayList<>();
        for (Object o : a) if (o instanceof String && !((String) o).trim().isEmpty()) out.add(((String) o).trim());
        return out;
    }

    private static List<String> creatorsOf(com.mancat.engine.source.Manga m) {
        List<String> out = new ArrayList<>(m.artists);
        out.addAll(m.groups);
        String[] head = DoujinTags.creators(m.title);
        if (head[0] != null) out.addAll(DoujinTags.names(head[0]));
        if (head[1] != null) out.addAll(DoujinTags.names(head[1]));
        out.addAll(DoujinTags.names(m.author));
        out.addAll(DoujinTags.names(m.artist));
        return out;
    }

    private static boolean shares(List<String> a, List<String> b) {
        for (String x : a) for (String y : b) if (DoujinTags.same(x, y)) return true;
        return false;
    }

    private JsonArray siteAlike(int id, JsonObject self) {
        String key = siteOf(id);
        int cut = key == null ? -1 : key.indexOf('|');
        if (cut <= 0) return new JsonArray();
        if (!self.containsKey("siteTags")) {
            try {
                self = siteAgain(key);
            } catch (IOException e) {
                return new JsonArray();
            }
        }
        return siteAlike(key.substring(0, cut), key.substring(cut + 1), self);
    }

    private JsonArray siteAlike(String own, String ownUrl, JsonObject self) {
        List<String> artists = DoujinTags.people(strings(J.a(self, "siteArtists")));
        List<String> groups = DoujinTags.people(strings(J.a(self, "siteGroups")));
        List<String> parodies = strings(J.a(self, "siteParodies"));
        List<String> tags = strings(J.a(self, "siteTags"));
        List<String> makers = new ArrayList<>(artists);
        makers.addAll(groups);
        String selfCore = DoujinTags.core(J.s(J.oe(self, "title"), "english"));
        List<String> selfNames = strings(J.a(self, "siteNames"));
        String selfTitle = J.s(J.oe(self, "title"), "english");
        if (selfTitle != null) selfNames.add(selfTitle);
        List<String> sharp = strings(J.a(self, "siteLead"));
        List<com.mancat.engine.source.SourceInfo> pool = new ArrayList<>();
        com.mancat.engine.source.SourceInfo ownInfo = own == null ? null : com.mancat.app.Sources.info(own);
        if (ownInfo != null && com.mancat.app.Sources.get(own) != null) pool.add(ownInfo);
        List<com.mancat.engine.source.SourceInfo> others = new ArrayList<>();
        for (com.mancat.engine.source.SourceInfo s : com.mancat.app.Sources.all()) {
            com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(s.id);
            if (s.nsfw && !s.id.equals(own) && src != null && src.supportsTags()) others.add(s);
        }
        others.sort((a, b) -> com.mancat.app.Sources.quality(b.id) - com.mancat.app.Sources.quality(a.id));
        pool.addAll(others.subList(0, Math.min(2, others.size())));
        List<String[]> asks = new ArrayList<>();
        for (String g : groups.subList(0, Math.min(1, groups.size()))) asks.add(new String[]{"creator", g});
        for (String a : artists.subList(0, Math.min(2, artists.size()))) asks.add(new String[]{"creator", a});
        if (!parodies.isEmpty()) asks.add(new String[]{"parody", parodies.get(0)});
        List<String> byWeight = new ArrayList<>(tags);
        byWeight.sort((a, b) -> Double.compare(DoujinTags.weight(b), DoujinTags.weight(a)));
        for (String t : byWeight.subList(0, Math.min(2, byWeight.size()))) asks.add(new String[]{"tag", t});
        if (pool.isEmpty()) return new JsonArray();
        String lead = !artists.isEmpty() ? artists.get(0) : groups.isEmpty() ? null : groups.get(0);
        Future<List<com.mancat.engine.source.Manga>> authorJob = null;
        com.mancat.engine.source.SourceInfo authorInfo = null;
        List<Future<List<com.mancat.engine.source.Manga>>> jobs = new ArrayList<>();
        List<Object[]> origin = new ArrayList<>();
        for (com.mancat.engine.source.SourceInfo info : pool) {
            com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(info.id);
            if (!src.supportsTags()) {
                if (!info.id.equals(own)) continue;
                com.mancat.engine.source.Manga base = new com.mancat.engine.source.Manga();
                base.sourceId = own;
                base.url = ownUrl;
                jobs.add(sites.submit(() -> src.related(base)));
                origin.add(new Object[]{info, "related"});
                continue;
            }
            for (String[] ask : asks) {
                Future<List<com.mancat.engine.source.Manga>> job = sites.submit(() -> {
                    com.mancat.engine.source.MangaSource.MangaPage p = src.tagged(ask[0], ask[1], 1);
                    return p == null || p.items == null ? Collections.<com.mancat.engine.source.Manga>emptyList() : p.items;
                });
                jobs.add(job);
                origin.add(new Object[]{info, ask[0]});
                if (authorJob == null && "creator".equals(ask[0]) && ask[1].equals(lead)) {
                    authorJob = job;
                    authorInfo = info;
                }
            }
        }
        Set<String> asked = new HashSet<>();
        for (String[] ask : asks) if ("tag".equals(ask[0])) asked.add(ask[1]);
        Future<Object[]> wave = authorJob == null ? null : authorWave(lead, authorInfo, authorJob, tags, ownUrl, asked);
        long begun = System.currentTimeMillis();
        long until = begun + 9000;
        Map<String, Object[]> found = new LinkedHashMap<>();
        for (int i = 0; i < jobs.size(); i++) {
            if (found.size() >= 30) until = Math.min(until, Math.max(System.currentTimeMillis(), begun + 3000));
            List<com.mancat.engine.source.Manga> got;
            try {
                got = jobs.get(i).get(Math.max(1, until - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                jobs.get(i).cancel(true);
                continue;
            }
            com.mancat.engine.source.SourceInfo info = (com.mancat.engine.source.SourceInfo) origin.get(i)[0];
            String kind = (String) origin.get(i)[1];
            for (com.mancat.engine.source.Manga m : got) {
                if (m == null || m.url == null || m.url.isEmpty() || m.title == null) continue;
                if (m.sourceId == null || m.sourceId.isEmpty()) m.sourceId = info.id;
                if (info.id.equals(own) && m.url.equals(ownUrl)) continue;
                if (com.mancat.engine.source.ContentFilter.blocked(m)) continue;
                String core = DoujinTags.core(m.title);
                if (core.length() < 2 || core.equals(selfCore) || titleFit(selfNames, m.title) >= 0.8) continue;
                Object[] c = found.computeIfAbsent(core, k -> new Object[]{info, m, new double[3]});
                double[] hit = (double[]) c[2];
                if (kind.equals("creator")) hit[0] = 1;
                else if (kind.equals("parody")) hit[1] = 1;
                else hit[2] += kind.equals("tag") ? 1 : 0.5;
            }
        }
        Map<String, Double> profile = new HashMap<>();
        if (wave != null) {
            try {
                Object[] w = wave.get(Math.max(1, begun + 11000 - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
                @SuppressWarnings("unchecked") Map<String, Double> prof = (Map<String, Double>) w[0];
                profile = prof;
                com.mancat.engine.source.SourceInfo info = (com.mancat.engine.source.SourceInfo) w[1];
                @SuppressWarnings("unchecked") List<com.mancat.engine.source.Manga> extra = (List<com.mancat.engine.source.Manga>) w[2];
                for (com.mancat.engine.source.Manga m : extra) {
                    if (m == null || m.url == null || m.url.isEmpty() || m.title == null) continue;
                    if (m.sourceId == null || m.sourceId.isEmpty()) m.sourceId = info.id;
                    if (info.id.equals(own) && m.url.equals(ownUrl)) continue;
                    if (com.mancat.engine.source.ContentFilter.blocked(m)) continue;
                    String core = DoujinTags.core(m.title);
                    if (core.length() < 2 || core.equals(selfCore) || titleFit(selfNames, m.title) >= 0.8) continue;
                    Object[] c = found.computeIfAbsent(core, k -> new Object[]{info, m, new double[3]});
                    ((double[]) c[2])[2] += 1.5;
                }
            } catch (Exception e) {
                wave.cancel(true);
            }
        }
        List<String> style = topTags(profile, 10, Collections.emptySet());
        List<Object[]> ranked = new ArrayList<>(found.values());
        java.util.function.ToDoubleFunction<Object[]> rough = c -> {
            double[] h = (double[]) c[2];
            return 3 * h[0] + 1.5 * h[1] + 0.5 * h[2];
        };
        ranked.sort((a, b) -> Double.compare(rough.applyAsDouble(b), rough.applyAsDouble(a)));
        if (ranked.size() > 40) ranked = new ArrayList<>(ranked.subList(0, 40));
        Map<Object[], Future<com.mancat.engine.source.Manga>> full = new HashMap<>();
        for (Object[] c : ranked.subList(0, Math.min(24, ranked.size()))) {
            com.mancat.engine.source.SourceInfo info = (com.mancat.engine.source.SourceInfo) c[0];
            com.mancat.engine.source.Manga m = (com.mancat.engine.source.Manga) c[1];
            com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(info.id);
            if (!m.detailsLoaded && src != null) full.put(c, sites.submit(() -> siteDetails(info, src, m)));
        }
        long later = System.currentTimeMillis() + 6000;
        List<Object[]> rows = new ArrayList<>();
        for (Object[] c : ranked) {
            com.mancat.engine.source.Manga m = (com.mancat.engine.source.Manga) c[1];
            Future<com.mancat.engine.source.Manga> f = full.get(c);
            if (f != null) {
                try {
                    com.mancat.engine.source.Manga got = f.get(Math.max(1, later - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
                    if (got != null) m = got;
                } catch (Exception e) {
                    f.cancel(true);
                }
            }
            if (m == null || com.mancat.engine.source.ContentFilter.blocked(m)) continue;
            double[] h = (double[]) c[2];
            boolean maker = h[0] > 0 || shares(makers, creatorsOf(m));
            List<String> theirParody = new ArrayList<>(m.parodies);
            String tp = DoujinTags.parody(m.title);
            if (tp != null) theirParody.add(tp);
            boolean parody = h[1] > 0 || shares(parodies, theirParody);
            List<String> theirs = DoujinTags.tags(m.genres);
            double fit = style.isEmpty() ? DoujinTags.overlap(tags, theirs) : 0.4 * DoujinTags.overlap(tags, theirs) + 0.6 * DoujinTags.overlap(style, theirs);
            double edge = 0;
            for (String l : sharp) if (theirs.contains(l)) edge += 0.6;
            double total = 3.0 * (maker ? 1 : 0) + 1.5 * (parody ? 1 : 0) + 2.0 * fit + edge;
            if (!sharp.isEmpty() && total < 0.15) continue;
            rows.add(new Object[]{c[0], m, total});
        }
        rows.sort((a, b) -> Double.compare((Double) b[2], (Double) a[2]));
        JsonArray out = new JsonArray();
        List<Object[]> crowd = new ArrayList<>();
        Map<String, Integer> per = new HashMap<>();
        List<String> kept = new ArrayList<>();
        for (int pass = 0; pass < 2; pass++) {
            for (Object[] r : pass == 0 ? rows : crowd) {
                if (out.size() >= (pass == 0 ? 30 : 12)) break;
                com.mancat.engine.source.Manga m = (com.mancat.engine.source.Manga) r[1];
                String core = DoujinTags.core(m.title);
                boolean copy = false;
                for (String k : kept) if (com.mancat.engine.source.TitleMatch.wordOverlap(k, core) >= 0.7 || DoujinTags.sameWork(k, core)) copy = true;
                if (copy) continue;
                Set<String> who = new HashSet<>();
                for (String w : DoujinTags.people(creatorsOf(m))) who.add(com.mancat.engine.source.TitleMatch.normalize(w).replace(" ", ""));
                if (pass == 0) {
                    boolean crowded = false;
                    for (String w : who) if (per.getOrDefault(w, 0) >= 4) crowded = true;
                    if (crowded) {
                        crowd.add(r);
                        continue;
                    }
                    for (String w : who) per.merge(w, 1, Integer::sum);
                }
                kept.add(core);
                out.add(card(siteMedia((com.mancat.engine.source.SourceInfo) r[0], m, m.detailsLoaded)));
            }
        }
        return out;
    }

    private String profileKey(com.mancat.engine.source.SourceInfo info, String name) {
        return "authortags1:" + info.id + ":" + name.toLowerCase(java.util.Locale.ROOT);
    }

    private Map<String, Double> savedProfile(com.mancat.engine.source.SourceInfo info, String name) {
        Object hit = store.get(profileKey(info, name), 7L * 86400);
        Map<String, Double> out = new HashMap<>();
        if (hit instanceof JsonObject) for (Map.Entry<String, Object> e : ((JsonObject) hit).entrySet()) {
            if (e.getValue() instanceof Number) out.put(e.getKey(), ((Number) e.getValue()).doubleValue());
        }
        return out;
    }

    private static List<String> topTags(Map<String, Double> profile, int limit, Set<String> skip) {
        List<String> out = new ArrayList<>();
        for (String t : profile.keySet()) if (!skip.contains(t)) out.add(t);
        out.sort((a, b) -> Double.compare(profile.get(b), profile.get(a)));
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }

    private Map<String, Double> authorProfile(com.mancat.engine.source.SourceInfo info, List<com.mancat.engine.source.Manga> works, List<String> ownTags, String ownUrl) {
        com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(info.id);
        List<Future<com.mancat.engine.source.Manga>> full = new ArrayList<>();
        List<com.mancat.engine.source.Manga> ready = new ArrayList<>();
        for (com.mancat.engine.source.Manga m : works) {
            if (full.size() + ready.size() >= 10) break;
            if (m == null || m.url == null || m.url.equals(ownUrl)) continue;
            if (m.detailsLoaded || src == null) ready.add(m);
            else full.add(author.submit(() -> siteDetails(info, src, m)));
        }
        long until = System.currentTimeMillis() + 4500;
        for (Future<com.mancat.engine.source.Manga> f : full) {
            try {
                com.mancat.engine.source.Manga got = f.get(Math.max(1, until - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
                if (got != null) ready.add(got);
            } catch (Exception e) {
                f.cancel(true);
            }
        }
        Map<String, Integer> count = new HashMap<>();
        int n = 1;
        for (String t : ownTags) count.merge(t, 1, Integer::sum);
        for (com.mancat.engine.source.Manga m : ready) {
            List<String> t = DoujinTags.tags(m.genres);
            if (t.isEmpty()) continue;
            n++;
            for (String x : t) count.merge(x, 1, Integer::sum);
        }
        Map<String, Double> out = new HashMap<>();
        int least = n >= 4 ? 2 : 1;
        for (Map.Entry<String, Integer> e : count.entrySet()) {
            if (e.getValue() < least) continue;
            out.put(e.getKey(), (double) e.getValue() / n * DoujinTags.weight(e.getKey()));
        }
        return n < 3 ? new HashMap<>() : out;
    }

    private Future<Object[]> authorWave(String name, com.mancat.engine.source.SourceInfo info, Future<List<com.mancat.engine.source.Manga>> worksJob, List<String> ownTags, String ownUrl, Set<String> asked) {
        return author.submit(() -> {
            Map<String, Double> profile = savedProfile(info, name);
            if (profile.isEmpty()) {
                List<com.mancat.engine.source.Manga> works;
                try {
                    works = worksJob.get(6, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Exception e) {
                    works = Collections.emptyList();
                }
                profile = authorProfile(info, works, ownTags, ownUrl);
                if (!profile.isEmpty()) {
                    JsonObject keep = new JsonObject();
                    keep.putAll(profile);
                    store.put(profileKey(info, name), keep);
                }
            }
            com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(info.id);
            List<com.mancat.engine.source.Manga> extra = new ArrayList<>();
            if (src != null && src.supportsTags()) {
                List<Future<List<com.mancat.engine.source.Manga>>> asks = new ArrayList<>();
                for (String t : topTags(profile, 3, asked)) {
                    asks.add(author.submit(() -> {
                        com.mancat.engine.source.MangaSource.MangaPage p = src.tagged("tag", t, 1);
                        return p == null || p.items == null ? Collections.<com.mancat.engine.source.Manga>emptyList() : p.items;
                    }));
                }
                long until = System.currentTimeMillis() + 4000;
                for (Future<List<com.mancat.engine.source.Manga>> f : asks) {
                    try {
                        extra.addAll(f.get(Math.max(1, until - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS));
                    } catch (Exception e) {
                        f.cancel(true);
                    }
                }
            }
            return new Object[]{profile, info, extra};
        });
    }

    private JsonArray siteMore(int id, JsonObject self, int page) {
        String key = siteOf(id);
        int cut = key == null ? -1 : key.indexOf('|');
        if (cut <= 0) return new JsonArray();
        String memo = "sitemore1:" + id + ":" + page;
        Object hit = store.get(memo, 86400);
        if (hit instanceof JsonArray) return (JsonArray) hit;
        if (!self.containsKey("siteTags")) {
            try {
                self = siteAgain(key);
            } catch (IOException e) {
                return new JsonArray();
            }
        }
        String own = key.substring(0, cut);
        String ownUrl = key.substring(cut + 1);
        List<String> makers = DoujinTags.people(strings(J.a(self, "siteArtists")));
        makers.addAll(DoujinTags.people(strings(J.a(self, "siteGroups"))));
        List<String> parodies = strings(J.a(self, "siteParodies"));
        List<String> tags = new ArrayList<>(strings(J.a(self, "siteTags")));
        tags.sort((a, b) -> Double.compare(DoujinTags.weight(b), DoujinTags.weight(a)));
        String selfCore = DoujinTags.core(J.s(J.oe(self, "title"), "english"));
        Map<String, Double> profile = new HashMap<>();
        if (!makers.isEmpty()) {
            List<String> artistsOnly = DoujinTags.people(strings(J.a(self, "siteArtists")));
            String maker = artistsOnly.isEmpty() ? makers.get(0) : artistsOnly.get(0);
            com.mancat.engine.source.SourceInfo ownProfileInfo = com.mancat.app.Sources.info(own);
            if (ownProfileInfo != null) profile = savedProfile(ownProfileInfo, maker);
            if (profile.isEmpty()) for (com.mancat.engine.source.SourceInfo s : com.mancat.app.Sources.all()) {
                if (!s.nsfw || s.id.equals(own)) continue;
                profile = savedProfile(s, maker);
                if (!profile.isEmpty()) break;
            }
        }
        List<String> style = topTags(profile, 10, Collections.emptySet());
        List<com.mancat.engine.source.SourceInfo> pool = new ArrayList<>();
        com.mancat.engine.source.SourceInfo ownInfo = com.mancat.app.Sources.info(own);
        com.mancat.engine.source.MangaSource ownSrc = com.mancat.app.Sources.get(own);
        if (ownInfo != null && ownSrc != null && ownSrc.supportsTags()) pool.add(ownInfo);
        List<com.mancat.engine.source.SourceInfo> others = new ArrayList<>();
        for (com.mancat.engine.source.SourceInfo s : com.mancat.app.Sources.all()) {
            com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(s.id);
            if (s.nsfw && !s.id.equals(own) && src != null && src.supportsTags()) others.add(s);
        }
        others.sort((a, b) -> com.mancat.app.Sources.quality(b.id) - com.mancat.app.Sources.quality(a.id));
        pool.addAll(others.subList(0, Math.min(pool.isEmpty() ? 2 : 1, others.size())));
        List<String[]> asks = new ArrayList<>();
        for (String m : makers.subList(0, Math.min(2, makers.size()))) asks.add(new String[]{"creator", m});
        if (!parodies.isEmpty()) asks.add(new String[]{"parody", parodies.get(0)});
        List<String> lead = new ArrayList<>(style.subList(0, Math.min(4, style.size())));
        for (String t : tags) if (lead.size() < 4 && !lead.contains(t)) lead.add(t);
        for (String t : lead) asks.add(new String[]{"tag", t});
        if (pool.isEmpty() || asks.isEmpty()) return new JsonArray();
        int tagPage = page + 1;
        List<Future<List<com.mancat.engine.source.Manga>>> jobs = new ArrayList<>();
        List<com.mancat.engine.source.SourceInfo> origin = new ArrayList<>();
        for (com.mancat.engine.source.SourceInfo info : pool) {
            com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(info.id);
            for (String[] ask : asks) {
                jobs.add(sites.submit(() -> {
                    com.mancat.engine.source.MangaSource.MangaPage p = src.tagged(ask[0], ask[1], tagPage);
                    return p == null || p.items == null ? Collections.<com.mancat.engine.source.Manga>emptyList() : p.items;
                }));
                origin.add(info);
            }
        }
        long until = System.currentTimeMillis() + 8000;
        Map<String, Object[]> found = new LinkedHashMap<>();
        for (int i = 0; i < jobs.size(); i++) {
            List<com.mancat.engine.source.Manga> got;
            try {
                got = jobs.get(i).get(Math.max(1, until - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                jobs.get(i).cancel(true);
                continue;
            }
            com.mancat.engine.source.SourceInfo info = origin.get(i);
            for (com.mancat.engine.source.Manga m : got) {
                if (m == null || m.url == null || m.url.isEmpty() || m.title == null) continue;
                if (m.sourceId == null || m.sourceId.isEmpty()) m.sourceId = info.id;
                if (info.id.equals(own) && m.url.equals(ownUrl)) continue;
                if (com.mancat.engine.source.ContentFilter.blocked(m)) continue;
                String core = DoujinTags.core(m.title);
                if (core.length() < 2 || core.equals(selfCore)) continue;
                found.putIfAbsent(core, new Object[]{info, m});
                if (found.size() >= 36) break;
            }
        }
        List<Object[]> picked = new ArrayList<>(found.values());
        Map<Object[], Future<com.mancat.engine.source.Manga>> full = new HashMap<>();
        for (Object[] c : picked) {
            com.mancat.engine.source.SourceInfo info = (com.mancat.engine.source.SourceInfo) c[0];
            com.mancat.engine.source.Manga m = (com.mancat.engine.source.Manga) c[1];
            com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(info.id);
            if (!m.detailsLoaded && src != null) full.put(c, sites.submit(() -> siteDetails(info, src, m)));
        }
        long later = System.currentTimeMillis() + 6000;
        Map<Object[], Double> fit = new HashMap<>();
        List<Object[]> rows = new ArrayList<>();
        for (Object[] c : picked) {
            com.mancat.engine.source.Manga m = (com.mancat.engine.source.Manga) c[1];
            Future<com.mancat.engine.source.Manga> f = full.get(c);
            if (f != null) {
                try {
                    m = f.get(Math.max(1, later - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
                } catch (Exception e) {
                    f.cancel(true);
                    m = null;
                }
            }
            if (m == null || com.mancat.engine.source.ContentFilter.blocked(m)) continue;
            Object[] row = new Object[]{c[0], m};
            List<String> theirs = DoujinTags.tags(m.genres);
            double match = style.isEmpty() ? DoujinTags.overlap(tags, theirs) : 0.4 * DoujinTags.overlap(tags, theirs) + 0.6 * DoujinTags.overlap(style, theirs);
            fit.put(row, 3.0 * (shares(makers, creatorsOf(m)) ? 1 : 0) + 2.0 * match);
            rows.add(row);
        }
        rows.sort((a, b) -> Double.compare(fit.get(b), fit.get(a)));
        JsonArray out = new JsonArray();
        for (Object[] r : rows) {
            com.mancat.engine.source.Manga m = (com.mancat.engine.source.Manga) r[1];
            out.add(card(siteMedia((com.mancat.engine.source.SourceInfo) r[0], m, m.detailsLoaded)));
        }
        if (!out.isEmpty()) store.put(memo, out);
        return out;
    }

    private JsonArray adultAlike(JsonObject self, Set<Integer> family, JsonObject details, boolean[] shaky) {
        Map<String, Double> mine = adultTaste(self);
        List<String> top = adultTop(mine);
        List<List<String>> tries = new ArrayList<>();
        if (top.size() >= 2) tries.add(new ArrayList<>(top.subList(0, 2)));
        for (int i = 0; i < Math.min(4, top.size()); i++) tries.add(Collections.singletonList(top.get(i)));
        Map<Integer, Double> score = new HashMap<>();
        Map<Integer, JsonObject> rows = new HashMap<>();
        for (List<String> use : tries) {
            if (rows.size() >= 100) break;
            JsonArray got = adultQuery(() -> AniList.adultTagged(use, 1), shaky);
            if (got != null) adultScore(got, mine, family, rows, score);
        }
        if (rows.size() < 12) {
            JsonArray got = adultQuery(() -> AniList.adultGenres(J.a(self, "genres"), J.s(self, "countryOfOrigin")), shaky);
            if (got != null) adultScore(got, mine, family, rows, score);
        }
        Set<Integer> thin = new HashSet<>();
        for (Object n : J.a(J.o(details, "recommendations"), "nodes")) {
            JsonObject r = J.o(n, "mediaRecommendation");
            if (r == null || !"MANGA".equals(J.s(r, "type")) || "NOT_YET_RELEASED".equals(J.s(r, "status"))) continue;
            if (!J.b(r, "isAdult") && !AniList.hasGenre(r, "Hentai")) continue;
            int rid = J.i(r, "id", 0);
            if (rid <= 0 || family.contains(rid)) continue;
            int rating = Math.max(1, J.i(n, "rating", 1));
            double vote = 0.5 * Community.votes(rating, 5);
            if (rows.containsKey(rid)) {
                score.merge(rid, vote, Double::sum);
            } else if (rating >= 4) {
                rows.put(rid, r);
                thin.add(rid);
                score.put(rid, 0.2 + vote);
            }
        }
        return adultRanked(rows, score, 24, thin);
    }

    private JsonArray siteTwinAlike(JsonObject self, JsonObject details) {
        List<String> makers = new ArrayList<>();
        for (Object e : J.a(J.o(details, "staff"), "edges")) {
            String role = J.s(e, "role");
            String name = J.s(J.o(J.oe(e, "node"), "name"), "full");
            if (role == null || name == null || !(role.contains("Story") || role.contains("Art")) || makers.contains(name)) continue;
            makers.add(name);
        }
        List<com.mancat.engine.source.SourceInfo> pool = new ArrayList<>();
        for (com.mancat.engine.source.SourceInfo s : com.mancat.app.Sources.all()) {
            com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(s.id);
            if (s.nsfw && src != null && src.supportsTags()) pool.add(s);
        }
        if (pool.isEmpty()) return new JsonArray();
        pool.sort((a, b) -> com.mancat.app.Sources.quality(b.id) - com.mancat.app.Sources.quality(a.id));
        if (pool.size() > 2) pool = new ArrayList<>(pool.subList(0, 2));
        List<String> mine = new ArrayList<>();
        for (Object o : J.a(self, "tags")) {
            String n = J.s(o, "name");
            if (n == null || J.i(o, "rank", 0) < 40) continue;
            String c = DoujinTags.canon(n);
            if (DoujinTags.useful(c) && !mine.contains(c)) mine.add(c);
        }
        Object[] twin = siteTwin(self, makers, pool, mine);
        if (twin != null) {
            com.mancat.engine.source.SourceInfo info = (com.mancat.engine.source.SourceInfo) twin[0];
            com.mancat.engine.source.Manga m = (com.mancat.engine.source.Manga) twin[1];
            com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(info.id);
            com.mancat.engine.source.Manga full = m.detailsLoaded || src == null ? m : siteDetails(info, src, m);
            if (full != null) {
                note(J.i(self, "id", 0), "matched on " + info.id + ": " + full.title);
                JsonObject me = adoptSite(info, full);
                me.put("siteNames", twinNames(self));
                List<String> have = strings(J.a(me, "siteTags"));
                JsonArray lead = new JsonArray();
                for (String t : adultTop(adultTaste(self))) {
                    String c = DoujinTags.canon(t);
                    if (have.contains(c) && !lead.contains(c)) lead.add(c);
                }
                JsonArray sharp = new JsonArray();
                for (int k = 0; k < Math.min(2, lead.size()); k++) sharp.add(lead.get(k));
                for (String t : have) if (!lead.contains(t)) lead.add(t);
                me.put("siteTags", lead);
                me.put("siteLead", sharp);
                return siteAlike(info.id, full.url, me);
            }
        }
        JsonArray tags = new JsonArray();
        for (String t : adultTop(adultTaste(self))) {
            String c = DoujinTags.canon(t);
            if (DoujinTags.useful(c) && !tags.contains(c)) tags.add(c);
        }
        note(J.i(self, "id", 0), "no site match, searching tags " + (tags.size() > 3 ? new JsonArray(tags.subList(0, 3)) : tags) + " and makers " + makers);
        JsonArray artists = new JsonArray();
        for (String m : makers) {
            String f = familyFirst(m);
            if (!artists.contains(f)) artists.add(f);
        }
        JsonObject t = J.oe(self, "title");
        JsonObject guess = J.obj("title", J.obj("english", J.first(J.s(t, "english"), J.s(t, "romaji"))), "siteTags", tags,
                "siteArtists", artists, "siteGroups", new JsonArray(), "siteParodies", new JsonArray(), "siteNames", twinNames(self));
        JsonArray sharp = new JsonArray();
        for (int k = 0; k < Math.min(2, tags.size()); k++) sharp.add(tags.get(k));
        guess.put("siteLead", sharp);
        return siteAlike(null, null, guess);
    }

    private static JsonArray twinNames(JsonObject self) {
        JsonArray out = new JsonArray();
        JsonObject t = J.oe(self, "title");
        for (String k : new String[]{"romaji", "english"}) {
            String v = J.s(t, k);
            if (v != null && !v.trim().isEmpty() && !out.contains(v.trim())) out.add(v.trim());
        }
        return out;
    }

    private Object[] siteTwin(JsonObject self, List<String> makers, List<com.mancat.engine.source.SourceInfo> pool, List<String> mine) {
        List<String> names = new ArrayList<>();
        JsonObject t = J.oe(self, "title");
        for (String k : new String[]{"romaji", "english"}) {
            String v = J.s(t, k);
            if (v != null && !v.trim().isEmpty() && !names.contains(v.trim())) names.add(v.trim());
        }
        if (names.isEmpty()) return null;
        List<Future<List<com.mancat.engine.source.Manga>>> jobs = new ArrayList<>();
        List<com.mancat.engine.source.SourceInfo> from = new ArrayList<>();
        for (com.mancat.engine.source.SourceInfo info : pool) {
            com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(info.id);
            for (String name : names) {
                jobs.add(sites.submit(() -> {
                    com.mancat.engine.source.MangaSource.MangaPage p = src.search(name, 1);
                    return p == null || p.items == null ? Collections.<com.mancat.engine.source.Manga>emptyList() : p.items;
                }));
                from.add(info);
            }
        }
        long until = System.currentTimeMillis() + 8000;
        Object[] best = null;
        double top = 0;
        List<Object[]> named = new ArrayList<>();
        for (int i = 0; i < jobs.size(); i++) {
            List<com.mancat.engine.source.Manga> got;
            try {
                got = jobs.get(i).get(Math.max(1, until - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                jobs.get(i).cancel(true);
                continue;
            }
            for (int k = 0; k < Math.min(10, got.size()); k++) {
                com.mancat.engine.source.Manga m = got.get(k);
                if (m == null || m.url == null || m.url.isEmpty() || m.title == null) continue;
                if (m.sourceId == null || m.sourceId.isEmpty()) m.sourceId = from.get(i).id;
                if (com.mancat.engine.source.ContentFilter.blocked(m)) continue;
                double fit = titleFit(names, m.title);
                List<String> theirs = creatorsOf(m);
                boolean maker = false;
                for (String a : makers) for (String b : theirs) if (sameMaker(a, b)) maker = true;
                if (maker && fit >= 0.7) {
                    if (1 + fit > top) {
                        top = 1 + fit;
                        best = new Object[]{from.get(i), m};
                    }
                } else if ((makers.isEmpty() || theirs.isEmpty()) && fit >= 0.8) {
                    named.add(new Object[]{from.get(i), m, fit});
                }
            }
        }
        if (best != null) return best;
        named.sort((a, b) -> Double.compare((Double) b[2], (Double) a[2]));
        for (Object[] c : named.subList(0, Math.min(2, named.size()))) {
            com.mancat.engine.source.SourceInfo info = (com.mancat.engine.source.SourceInfo) c[0];
            com.mancat.engine.source.MangaSource src = com.mancat.app.Sources.get(info.id);
            com.mancat.engine.source.Manga full = src == null ? null : siteDetails(info, src, (com.mancat.engine.source.Manga) c[1]);
            if (full == null) continue;
            boolean maker = false;
            for (String a : makers) for (String b : creatorsOf(full)) if (sameMaker(a, b)) maker = true;
            if (maker || !mine.isEmpty() && DoujinTags.overlap(mine, DoujinTags.tags(full.genres)) >= 0.25) {
                full.detailsLoaded = true;
                return new Object[]{info, full};
            }
        }
        return null;
    }

    private static double titleFit(List<String> names, String title) {
        double best = 0;
        for (String part : title.split(" \\| ")) {
            String c = DoujinTags.core(part);
            if (c.isEmpty()) continue;
            for (String n : names) {
                String a = com.mancat.engine.source.TitleMatch.normalize(n);
                if (a.isEmpty()) continue;
                double s = com.mancat.engine.source.TitleMatch.strict(a, c);
                if (a.length() >= 4 && c.startsWith(a + " ")) s = Math.max(s, 0.8);
                best = Math.max(best, s);
            }
        }
        return best;
    }

    private static boolean sameMaker(String a, String b) {
        String x = com.mancat.engine.source.TitleMatch.normalize(a);
        String y = com.mancat.engine.source.TitleMatch.normalize(b);
        if (x.replace(" ", "").length() < 3) return false;
        if (x.replace(" ", "").equals(y.replace(" ", ""))) return true;
        String[] p = x.split(" ");
        String[] q = y.split(" ");
        java.util.Arrays.sort(p);
        java.util.Arrays.sort(q);
        if (p.length > 1 && java.util.Arrays.equals(p, q)) return true;
        String[] small = p.length <= q.length ? p : q;
        List<String> big = Arrays.asList(p.length <= q.length ? q : p);
        if (small.length == big.size()) return false;
        for (String w : small) if (w.length() < 5 || !big.contains(w)) return false;
        return true;
    }

    private static String familyFirst(String name) {
        String[] w = name.trim().split("\\s+");
        return w.length == 2 ? w[1] + " " + w[0] : name.trim();
    }

    private JsonArray lewdPersonal(JsonObject self, JsonArray list) {
        if (list.size() < 2) return list;
        Map<String, Double> me = lewdVector(self);
        int selfId = J.i(self, "id", 0);
        Map<String, Double> taste = new HashMap<>();
        Map<Integer, Double> likes = lewdLikes();
        for (Map.Entry<Integer, Double> e : likes.entrySet()) {
            if (e.getKey() == selfId) continue;
            Map<String, Double> v = lewdVector(cachedMedia(e.getKey(), 0));
            double near = lewdCos(me, v);
            if (near < 0.05) continue;
            for (Map.Entry<String, Double> x : v.entrySet()) taste.merge(x.getKey(), e.getValue() * near * x.getValue(), Double::sum);
        }
        if (taste.isEmpty()) {
            note(selfId, "personal taste: none");
            return list;
        }
        note(selfId, "personal taste from " + likes.size() + " series");
        int n = list.size();
        Map<Object, Double> score = new HashMap<>();
        List<Object> order = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Object o = list.get(i);
            JsonObject m = cachedMedia(J.i(o, "id", 0), 0);
            double fit = Math.max(-1, Math.min(1, lewdCos(taste, lewdVector(m != null ? m : (JsonObject) o))));
            score.put(o, (1 - 0.5 * i / n) * (1 + 0.25 * fit));
            order.add(o);
        }
        order.sort((a, b) -> Double.compare(score.get(b), score.get(a)));
        JsonArray out = new JsonArray();
        out.addAll(order);
        return out;
    }

    private Map<Integer, Double> lewdLikes() {
        Map<Integer, Double> w = new HashMap<>();
        Set<Integer> secret = new HashSet<>(com.mancat.app.Library.secretIds());
        for (int id : secret) w.put(id, 1.0 + Math.log10(1 + com.mancat.app.Library.readCount(id)));
        long old = System.currentTimeMillis() - 14L * 86400 * 1000;
        for (com.mancat.app.History.Item h : com.mancat.app.History.all()) {
            if (secret.contains(h.show) || w.containsKey(h.show)) continue;
            JsonObject m = cachedMedia(h.show, 0);
            if (m == null || !lewdLike(m)) continue;
            int reads = com.mancat.app.Library.readCount(h.show);
            if (reads >= 3) w.put(h.show, Math.log10(1 + reads));
            else if (h.at < old) w.put(h.show, -0.5);
        }
        return w;
    }

    private static boolean lewdLike(JsonObject m) {
        return J.b(m, "isAdult") || AniList.hasGenre(m, "Hentai") || J.o(m, "site") != null && !strings(J.a(m, "siteTags")).isEmpty();
    }

    private static double lewdCos(Map<String, Double> a, Map<String, Double> b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        double dot = 0;
        for (Map.Entry<String, Double> e : a.entrySet()) {
            Double w = b.get(e.getKey());
            if (w != null) dot += e.getValue() * w;
        }
        double na = 0;
        double nb = 0;
        for (double w : a.values()) na += w * w;
        for (double w : b.values()) nb += w * w;
        return na == 0 || nb == 0 ? 0 : dot / Math.sqrt(na * nb);
    }

    private static Map<String, Double> lewdVector(JsonObject m) {
        Map<String, Double> v = new HashMap<>();
        if (m == null) return v;
        for (Object g : J.a(m, "genres")) if (!"Hentai".equals(String.valueOf(g))) v.merge("g:" + g, 0.4, Double::sum);
        for (Object tg : J.a(m, "tags")) {
            String n = J.s(tg, "name");
            int rank = J.i(tg, "rank", 60);
            if (n == null || rank < 40 || AniList.GENERAL.contains(n)) continue;
            String c = DoujinTags.canon(n);
            if (DoujinTags.useful(c)) v.merge("s:" + c, rank / 100.0 * DoujinTags.weight(c), Double::max);
        }
        for (String t : strings(J.a(m, "siteTags"))) {
            String c = DoujinTags.canon(t);
            if (DoujinTags.useful(c)) v.merge("s:" + c, 0.7 * DoujinTags.weight(c), Double::max);
        }
        for (Object t : J.a(m, "topics")) {
            String c = DoujinTags.canon(String.valueOf(t));
            if (DoujinTags.useful(c)) v.merge("s:" + c, 0.5 * DoujinTags.weight(c), Double::max);
        }
        for (String a : strings(J.a(m, "siteArtists"))) v.merge("a:" + com.mancat.engine.source.TitleMatch.normalize(a).replace(" ", ""), 1.0, Double::max);
        return v;
    }

    private static JsonArray blend(JsonArray site, JsonArray ani) {
        JsonArray out = new JsonArray();
        List<String> seen = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (out.size() < 40 && (i < site.size() || j < ani.size())) {
            for (int k = 0; k < 2 && i < site.size(); k++) keepNew(site.get(i++), seen, out);
            if (j < ani.size()) keepNew(ani.get(j++), seen, out);
        }
        return out;
    }

    private static void keepNew(Object o, List<String> seen, JsonArray out) {
        List<String> mine = new ArrayList<>();
        for (Object n : J.a(o, "names")) mine.add(DoujinTags.core(String.valueOf(n)));
        mine.add(DoujinTags.core(J.s(o, "title")));
        for (String a : mine) {
            if (a.length() < 2) continue;
            for (String b : seen) if (a.equals(b) || com.mancat.engine.source.TitleMatch.wordOverlap(a, b) >= 0.7) return;
        }
        for (String a : mine) if (a.length() >= 2) seen.add(a);
        out.add(o);
    }

    private static JsonArray notSelf(JsonObject self, JsonArray list) {
        List<String> names = strings(twinNames(self));
        for (Object s : J.a(self, "synonyms")) names.add(String.valueOf(s));
        JsonArray out = new JsonArray();
        for (Object o : list) {
            boolean same = false;
            for (Object n : J.a(o, "names")) if (titleFit(names, String.valueOf(n)) >= 0.9) same = true;
            if (J.s(o, "title") != null && titleFit(names, J.s(o, "title")) >= 0.9) same = true;
            if (!same) out.add(o);
        }
        return out;
    }

    private JsonArray adultMore(JsonObject self, int id, int page) throws IOException {
        Map<String, Double> mine = adultTaste(self);
        List<String> top = adultTop(mine);
        if (top.isEmpty()) return new JsonArray();
        String key = "adultp3:" + id + ":" + page;
        Object hit = store.get(key, 3L * 86400);
        if (hit instanceof JsonArray) return (JsonArray) hit;
        Map<Integer, Double> score = new HashMap<>();
        Map<Integer, JsonObject> rows = new HashMap<>();
        Set<Integer> skip = new HashSet<>();
        skip.add(id);
        int n = Math.min(3, top.size());
        int step = Math.max(0, page - 2);
        adultScore(AniList.adultTagged(Collections.singletonList(top.get(step % n)), step / n + 1), mine, skip, rows, score);
        JsonArray out = adultRanked(rows, score, 50);
        if (!out.isEmpty()) store.put(key, out);
        return out;
    }

    private JsonArray alike(JsonArray genres, String country) throws IOException {
        StringBuilder k = new StringBuilder("alike2:").append(country);
        for (Object g : genres) k.append('|').append(g);
        String key = k.toString();
        Object hit = store.get(key, 3L * 86400);
        if (hit instanceof JsonArray) return (JsonArray) hit;
        JsonArray a = AniList.alike(genres, country);
        if (!a.isEmpty()) store.put(key, a);
        return a;
    }

    private static String iso(JsonObject d) {
        if (J.n(d, "year") == null) return null;
        if (J.n(d, "month") == null) return String.format(java.util.Locale.ROOT, "%04d", J.i(d, "year", 0));
        return String.format(java.util.Locale.ROOT, "%04d-%02d-%02d", J.i(d, "year", 0), J.i(d, "month", 1), J.i(d, "day", 1));
    }

    private static JsonArray related(JsonObject m) {
        JsonArray out = new JsonArray();
        for (Object e : J.a(J.o(m, "relations"), "edges")) {
            JsonObject n = J.oe(e, "node");
            String r = J.s(e, "relationType");
            String f = J.s(n, "format");
            if (!"MANGA".equals(J.s(n, "type")) || !("MANGA".equals(f) || "ONE_SHOT".equals(f))) continue;
            if ("PREQUEL".equals(r) || "SEQUEL".equals(r) || "SIDE_STORY".equals(r) || "SPIN_OFF".equals(r) || "PARENT".equals(r)) {
                out.add(J.obj("id", J.i(n, "id", 0), "relation", r, "title", J.first(J.s(J.o(n, "title"), "english"), J.s(J.o(n, "title"), "romaji")),
                        "year", J.n(J.o(n, "startDate"), "year")));
            }
        }
        return out;
    }
}
