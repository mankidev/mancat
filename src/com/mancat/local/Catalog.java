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

    private Catalog(Context c) {
        app = c.getApplicationContext();
        store = new Store(c.getApplicationContext());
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
        if (id < 0) return mdUuid(id);
        String u = MangaDex.uuidOf(store, id);
        if (u != null) return u;
        JsonObject m = cachedMedia(id, 0);
        if (m == null) return null;
        MangaDex.cover(store, id, titles(m));
        return MangaDex.uuidOf(store, id);
    }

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
        } catch (IOException ignored) {
        }
        return out;
    }

    private List<Object[]> indexNeighbours(int id, Set<Integer> skip) {
        List<Object[]> out = new ArrayList<>();
        Similar sim = Similar.get();
        if (sim == null) return out;
        int key = id > 0 ? id : sim.keyOf(mdUuid(id));
        if (key == 0) return out;
        for (int[] e : sim.near(key)) {
            int nid = e[0] > 0 ? e[0] : 0;
            if (e[0] < 0) {
                String u = sim.uuidOf(e[0]);
                if (u != null) nid = mdId(u);
            }
            if (nid == 0 || nid == id || skip.contains(nid)) continue;
            out.add(new Object[]{nid, e[1] / 255.0, sim.flags(e[0])});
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
            if (!al.isEmpty()) for (Map.Entry<Integer, JsonObject> e : AniList.media(al).entrySet()) {
                store.put("media:" + e.getKey(), e.getValue());
                media.put(e.getKey(), e.getValue());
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

    private boolean adultId(int id) {
        JsonObject m = cachedMedia(id, 0);
        return m == null || J.b(m, "isAdult") || AniList.hasGenre(m, "Hentai");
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

    private boolean minorTagged(int id) {
        String u = uuidFor(id);
        if (u == null) return false;
        try {
            for (Object md : MangaDex.fetch(store, java.util.Collections.singletonList(u))) {
                for (Object t : J.a(J.o(md, "attributes"), "tags")) if (MangaDex.MINOR_TAGS.contains(J.s(t, "id"))) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    public void clearCache() {
        store.clear();
        seedHome();
    }

    private List<Integer> adultIds(int id) throws Exception {
        List<Integer> ids = new ArrayList<>();
        String u = uuidFor(id);
        if (u == null) return ids;
        for (int rid : detailLike(id, true)) if (ids.size() < 12 && !minorTagged(rid)) ids.add(rid);
        for (Object seed : MangaDex.fetch(store, java.util.Collections.singletonList(u))) {
            for (Object md : MangaDex.adultLike(store, seed)) {
                int al = MangaDex.anilistOf(md);
                int rid = al > 0 ? al : J.i(adopt(md), "id", 0);
                if (rid != 0 && rid != id && !ids.contains(rid)) ids.add(rid);
            }
            break;
        }
        return ids;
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
        boolean mu = query.isEmpty() && !genre.isEmpty() && !genre.startsWith("staff:") && !genre.contains("|") && !AniList.GENRES.contains(genre)
                && !AniList.COUNTRY.containsKey(genre) && !AniList.TAGS.containsKey(genre) && !AniList.ONE_SHOT.equals(genre);
        boolean searching = !query.isEmpty() && page == 1;
        boolean adult = com.mancat.app.App.prefs().mature();
        Future<JsonArray> mdFound = searching ? front.submit(Net.carry(() -> MangaDex.search(store, query, adult, 20))) : null;
        Future<List<Integer>> mdIds = searching ? front.submit(Net.carry(() -> MangaDex.anilistIds(query))) : null;
        if (searching && MangaUpdates.key(query).length() >= 3) front.submit(Net.carry(() -> MangaUpdates.search(store, query, 10)));
        boolean plain = query.isEmpty() && genre.isEmpty() && sort.isEmpty() && !com.mancat.app.Data.saving();
        String tagText = query.isEmpty() && adult ? adultWords(genre) : null;
        long siteUntil = System.currentTimeMillis() + (tagText != null ? 8000 : 5000);
        Future<JsonObject> siteFound = plain || !query.isEmpty() && com.mancat.engine.source.TitleMatch.normalize(query).length() >= 3
                ? front.submit(Net.carry(() -> siteCards(page, query, siteUntil, false)))
                : tagText != null ? front.submit(Net.carry(() -> siteCards(page, tagText, siteUntil, true))) : null;
        boolean[] partial = {false};
        IOException aniFail = null;
        JsonObject res;
        try {
            res = AniList.browse(page, query, genre, sort);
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
    private static final Set<String> SITE_BLOCK = new HashSet<>(Arrays.asList("Boys' Love", "Yuri", "Shounen Ai", "Shoujo Ai"));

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
        JsonObject media = J.obj("id", id, "site", key, "title", J.obj("english", m.title.trim(), "romaji", null, "native", null), "synonyms", syn,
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
            if (AniList.ADULT.contains(g)) lewd = true;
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
            if (com.mancat.engine.source.ContentFilter.blocked(m) || com.mancat.engine.source.ContentFilter.hidden(m.sourceId, m.url)) continue;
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
        for (Object n : names) if (!AniList.KEEP.contains(String.valueOf(n)) && !(store.get(tagKey() + n, 90L * 86400) instanceof String)) missing.add(String.valueOf(n));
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
        return J.obj("id", J.i(m, "id", 0), "title", J.first(J.s(t, "english"), J.s(t, "romaji")), "romaji", J.s(t, "romaji"),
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
                raw = AniList.description(id);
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
        if (id > 0 && !(store.get("mdcover1:" + id, 0) instanceof String)) {
            JsonObject m = cachedMedia(id, 0);
            if (m != null) MangaDex.cover(store, id, titles(m));
        }
        return J.obj("covers", MangaDex.volumes(store, id));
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
        Object hit = store.get(key, 6 * 3600);
        if (hit instanceof JsonObject) return (JsonObject) hit;
        try {
            return fullShow(key, id);
        } catch (Exception e) {
            if (!limited(e)) throw e;
            JsonObject light = lightShow(id);
            if (light == null) throw e;
            return light;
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
        if (store.get("det2:" + id, 86400) instanceof JsonObject) {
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
            if (id > 0 && siteOf(id) == null && muOf(id) == 0 && !(store.get("det2:" + id, 86400) instanceof JsonObject)) {
                inner.submit(Net.carry(() -> details(id)));
            }
            JsonObject m = media(id);
            if (m == null) throw new IOException("not found");
            ExecutorService lane = Net.urgent() ? front : outer;
            Future<JsonObject> info = lane.submit(Net.carry(() -> info(id)));
            JsonObject rec = J.copy(pageEntry(m));
            JsonObject in = info.get();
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
        String key = Tmdb.LANG + ":rec1:" + (mature ? 1 : 0) + ":" + sorted;
        Object hit = store.get(key, 6 * 3600);
        List<Integer> picked = new ArrayList<>();
        if (hit instanceof JsonArray) {
            for (Object o : (JsonArray) hit) picked.add(((Number) o).intValue());
            return J.obj("shows", J.a(many(picked), "shows"));
        }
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
        Set<Integer> seen = new HashSet<>(ids);
        Map<Integer, Double> score = new HashMap<>();
        Set<Integer> spicy = new HashSet<>();
        for (int rank = 0; rank < ids.size(); rank++) {
            double weight = 1.0 / (1 + rank * 0.08);
            for (Object row : J.a(per.get(ids.get(rank)), "recs")) {
                JsonArray r = (JsonArray) row;
                int rid = r.getInt(0);
                if (seen.contains(rid)) continue;
                if (r.getInt(2) == 1) spicy.add(rid);
                score.merge(rid, weight * Math.log(2 + Math.max(0, r.getInt(1))), Double::sum);
            }
        }
        List<Integer> order = new ArrayList<>(score.keySet());
        order.sort((a, b) -> Double.compare(score.get(b), score.get(a)));
        for (int i : order) if (!spicy.contains(i) && picked.size() < 24) picked.add(i);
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
        store.put(key, save);
        return J.obj("shows", J.a(many(picked), "shows"));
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
            for (Object[] n : indexNeighbours(sid, seen)) score.merge((Integer) n[0], w * (Double) n[1] * 3.0, Double::sum);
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
        for (int i : top60) adj.put(i, score.get(i) * (1 + 0.6 * fit(taste, cand.get(i))) * reach(i));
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

    private double reach(int id) {
        Similar sim = Similar.get();
        if (sim == null) return 1;
        int key = id > 0 ? id : sim.keyOf(mdUuid(id));
        int f = key == 0 ? -1 : sim.flags(key);
        if (f < 0) return 1;
        return (f & 1) != 0 ? 1.15 : (f & 2) != 0 || key > 0 ? 1.0 : 0.85;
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
        String key = Tmdb.LANG + ":info8:" + id;
        Object hit = store.get(key, 86400);
        if (hit instanceof JsonObject) return withSimilar(id, J.copy((JsonObject) hit));
        JsonObject d = details(id);
        JsonArray cast = new JsonArray();
        for (Object e : J.a(J.o(d, "characters"), "edges")) {
            JsonObject node = J.oe(e, "node");
            cast.add(J.obj("character", J.s(J.o(node, "name"), "full"), "characterNative", J.s(J.o(node, "name"), "native"),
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
        return withSimilar(id, J.copy(info));
    }

    private JsonObject cachedDetails(int id) {
        Object hit = store.get("det2:" + id, 86400);
        return hit instanceof JsonObject ? (JsonObject) hit : null;
    }

    @SuppressWarnings("unchecked")
    private JsonObject details(int id) throws IOException {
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
                        store.put("det2:" + id, d);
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
        return (siteOf(id) != null ? "ssim2:" : "sim7:") + Similar.version() + ":" + (com.mancat.app.App.prefs().mature() ? 1 : 0) + ":" + id;
    }

    private JsonObject withSimilar(int id, JsonObject info) {
        Object hit = store.get(similarKey(id), 86400);
        if (hit instanceof JsonObject && J.b(hit, "partial") && store.get(similarKey(id), 600) == null) hit = null;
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

    public JsonObject stacks(int id) throws Exception {
        return stacks(id, 0);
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
        return J.obj("stacks", Community.rank(Community.mix(got), null), "later", later);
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
        java.util.concurrent.CompletableFuture<JsonArray> f = later(() -> Community.douban(store, nat));
        java.util.concurrent.CompletableFuture<JsonArray> k = later(() -> Community.kitsu(store, id, m));
        if (lewd(media)) {
            List<String> asks = new ArrayList<>();
            for (String t : adultTop(adultTaste(media))) if (asks.size() < 2 && AniList.ADULT.contains(t)) asks.add(t.toLowerCase(java.util.Locale.ROOT));
            if (asks.isEmpty()) asks.add("KR".equals(J.s(media, "countryOfOrigin")) ? "smut" : "hentai");
            List<java.util.concurrent.CompletableFuture<JsonArray>> all = new ArrayList<>(Arrays.asList(a, b, c, e, f, k));
            boolean bl = false;
            for (Object o : J.a(media, "tags")) if ("Boys' Love".equals(J.s((JsonObject) o, "name"))) bl = true;
            boolean keepBl = bl;
            for (String q : asks) all.add(later(() -> keepBl ? Community.search(store, q) : straight(Community.search(store, q))));
            return all.toArray(new java.util.concurrent.CompletableFuture[0]);
        }
        return new java.util.concurrent.CompletableFuture[]{a, b, c, e, f, k};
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
        if (Community.goodreads(stackId) || Community.bangumi(stackId) || Community.douban(stackId) || Community.kitsu(stackId)) {
            Set<Integer> found = new java.util.LinkedHashSet<>();
            List<String> names = Community.kitsu(stackId) ? Community.kitsuTitles(store, stackId)
                    : Community.douban(stackId) ? Community.doubanTitles(store, stackId)
                    : Community.bangumi(stackId) ? Community.bangumiTitles(store, stackId) : Community.goodreadsTitles(store, stackId);
            if (names.size() > 40) names = names.subList(0, 40);
            boolean db = Community.douban(stackId);
            List<String> en = db ? Community.english(names) : null;
            boolean adult = com.mancat.app.App.prefs().mature();
            List<java.util.concurrent.Future<Integer>> jobs = new ArrayList<>();
            for (int i = 0; i < names.size(); i++) {
                List<String> tries = new ArrayList<>(Community.variants(names.get(i)));
                if (db) {
                    for (String v : Community.dbVariants(names.get(i))) if (!tries.contains(v)) tries.add(v);
                    if (en != null && i < en.size() && en.get(i) != null) for (String v : Community.variants(en.get(i))) if (!tries.contains(v)) tries.add(v);
                }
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
        for (Object[] r : Community.mangaUpdates(store, MangaDex.link(md, "mu"))) {
            if (picks.size() >= 6) break;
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

    private JsonObject similarNow(int id) throws Exception {
        Object hit = store.get(similarKey(id), 86400);
        if (hit instanceof JsonObject && J.b(hit, "partial") && store.get(similarKey(id), 600) == null) hit = null;
        if (hit instanceof JsonObject) {
            JsonObject out = new JsonObject((JsonObject) hit);
            long made = J.n(out, "made") == null ? 0 : J.n(out, "made").longValue();
            String age = made > 0 ? " made " + (System.currentTimeMillis() - made) / 1000 + " s ago" : "";
            out.put("trace", "from cache" + age + "\n" + J.s(out, "trace", "no earlier trace"));
            return out;
        }
        long began = System.currentTimeMillis();
        notes.put(id, new StringBuilder());
        JsonObject rec;
        String path;
        try {
            rec = similarMade(id);
        } finally {
            StringBuilder b = notes.remove(id);
            path = b == null || b.length() == 0 ? "no notes" : b.toString();
        }
        JsonArray list = J.a(rec, "similar");
        StringBuilder t = new StringBuilder(path).append("\n").append(System.currentTimeMillis() - began).append(" ms, ").append(list.size()).append(" shown");
        for (int i = 0; i < Math.min(10, list.size()); i++) {
            Object o = list.get(i);
            t.append("\n  ").append(i + 1).append(". [").append(J.i(o, "id", 0) < 0 ? "site" : "anilist").append("] ").append(J.s(o, "title"));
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
        Future<List<Integer>> adultF = ecchi && com.mancat.app.App.prefs().mature() ? front.submit(Net.carry(() -> adultIds(id))) : null;
        Set<Integer> family = new HashSet<>();
        family.add(id);
        if (self != null) for (Object e : J.a(J.o(self, "relations"), "edges")) {
            JsonObject n = J.oe(e, "node");
            if ("MANGA".equals(J.s(n, "type"))) family.add(J.i(n, "id", 0));
        }
        Future<Map<Integer, Integer>> malF = null;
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
            JsonArray lewd = adultAlike(self, family, d);
            note(id, "anilist " + lewd.size());
            if (twinF != null) {
                try {
                    JsonArray fromSites = twinF.get(25, java.util.concurrent.TimeUnit.SECONDS);
                    note(id, "sites " + fromSites.size());
                    lewd = blend(fromSites, lewd);
                } catch (Exception e) {
                    note(id, "sites failed: " + e);
                    twinF.cancel(true);
                }
            }
            lewd = lewdPersonal(self, notSelf(self, lewd));
            note(id, "after merge " + lewd.size());
            if (lewd.size() >= 4) {
                JsonObject rec = J.obj("similar", lewd, "more", new JsonArray());
                store.put(similarKey(id), rec);
                return rec;
            }
        }
        Map<Integer, Double> score = new HashMap<>();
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
                if (!family.contains(e.getKey())) score.merge(e.getKey(), 0.35 * Community.votes(e.getValue(), 4), Double::sum);
            }
        } catch (java.util.concurrent.TimeoutException e) {
            partial = true;
            note(id, "mal skipped at " + (System.currentTimeMillis() - t0) + " ms");
        } catch (Exception e) {
            note(id, "mal failed at " + (System.currentTimeMillis() - t0) + " ms: " + e);
        }
        try {
            List<Object[]> got = nearF.get(Math.max(1, t0 + 3000 - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            note(id, "mangadex near " + got.size() + " at " + (System.currentTimeMillis() - t0) + " ms");
            for (Object[] n : got) {
                double sc = Math.max(0, Math.min(1.0, ((Double) n[1] - 0.75) / 0.25));
                score.merge((Integer) n[0], 0.2 * sc, Double::sum);
            }
        } catch (java.util.concurrent.TimeoutException e) {
            partial = true;
            note(id, "mangadex near skipped at " + (System.currentTimeMillis() - t0) + " ms");
        } catch (Exception e) {
            note(id, "mangadex near failed at " + (System.currentTimeMillis() - t0) + " ms: " + e);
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
            for (Map.Entry<Integer, Double> e : mu.entrySet()) score.merge(e.getKey(), e.getValue(), Double::sum);
            if (detailF != null) try {
                for (int rid : detailF.get(40, java.util.concurrent.TimeUnit.SECONDS)) if (!family.contains(rid)) score.merge(rid, 0.35, Math::max);
            } catch (Exception ignored) {
            }
            if (adultF != null) try {
                for (int rid : adultF.get(40, java.util.concurrent.TimeUnit.SECONDS)) if (!family.contains(rid)) score.merge(rid, 0.3, Math::max);
            } catch (Exception ignored) {
            }
            @SuppressWarnings("unchecked") List<Integer> by = (List<Integer>) mdGot[1];
            for (int rid : by) score.merge(rid, 0.22, Math::max);
        }
        double indexTop = 0;
        for (Object[] n : indexNeighbours(id, family)) {
            int f = (Integer) n[2];
            double lang = f < 0 ? 1 : (f & 1) != 0 ? 1.15 : (f & 2) != 0 || (Integer) n[0] > 0 ? 1.0 : 0.85;
            score.merge((Integer) n[0], 0.3 * (Double) n[1] * lang, Double::sum);
            indexTop = Math.max(indexTop, (Double) n[1]);
        }
        double coScale = 0.3 * (indexTop > 0 ? indexTop : 0.5);
        for (int[] e : coNeighbours(id, family)) score.merge(e[0], coScale * e[1] / 255.0, Double::sum);
        note(id, "local index at " + (System.currentTimeMillis() - t0) + " ms");
        List<Integer> order = new ArrayList<>(score.keySet());
        order.sort((x, y) -> Double.compare(score.get(y), score.get(x)));
        if (order.size() > 48) order = new ArrayList<>(order.subList(0, 48));
        if (ecchi) {
            Map<String, Double> seedCats = muVector(id);
            if (seedCats.size() >= 3) {
                List<Integer> head = new ArrayList<>(order.subList(0, Math.min(24, order.size())));
                Map<Integer, Future<String>> uu = new HashMap<>();
                for (int rid : head) uu.put(rid, outer.submit(Net.carry(() -> uuidFor(rid))));
                Map<String, Integer> byUuid = new HashMap<>();
                for (int rid : head) {
                    try {
                        String u = uu.get(rid).get(20, java.util.concurrent.TimeUnit.SECONDS);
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
                for (int rid : head) {
                    Map<String, Double> v = new HashMap<>();
                    Future<Map<String, Double>> f = vecs.get(rid);
                    if (f != null) try {
                        v = f.get(20, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (Exception ignored) {
                    }
                    score.put(rid, score.get(rid) * 0.4 + 2.0 * cosine(seedCats, v));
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
        note(id, "cards " + fetch.size() + " at " + (System.currentTimeMillis() - t0) + " ms");
        Map<String, Double> taste = personalTaste();
        Map<Integer, Double> adjusted = new HashMap<>();
        for (int rid : order) {
            JsonObject c = card.get(rid);
            if (c == null) continue;
            JsonObject m = cachedMedia(rid, 0);
            adjusted.put(rid, score.get(rid) * (1 + 0.25 * fit(taste, m != null ? m : c)) * reach(rid));
        }
        JsonArray similar = new JsonArray();
        List<Integer> left = new ArrayList<>(adjusted.keySet());
        List<JsonObject> picked = new ArrayList<>();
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
            picked.add(card.get(best));
            similar.add(card.get(best));
        }
        int clean = 0;
        for (Object o : similar) if (!J.b(o, "mature")) clean++;
        if (similar.size() < 12 || clean < 9) {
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
                    for (JsonObject r : pool) {
                        if (similar.size() >= 12 && clean >= 12) break;
                        if (cachedMedia(J.i(r, "id", 0), 0) == null) store.put("media:" + J.i(r, "id", 0), r);
                        JsonObject c = withCover(card(r));
                        if (!J.b(c, "mature")) clean++;
                        similar.add(c);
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
            if (self == null) self = cachedMedia(id, 0);
            JsonArray genres = J.a(d, "genres");
            if (genres.isEmpty() && self != null) genres = J.a(self, "genres");
            String country = J.s(d, "countryOfOrigin");
            if (country == null && self != null) country = J.s(self, "countryOfOrigin");
            if (!genres.isEmpty()) {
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
        if (partial) rec.put("partial", true);
        if (!failed) store.put(similarKey(id), rec);
        return rec;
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
        JsonArray genres = J.a(self, "genres");
        if (genres.isEmpty()) return J.obj("shows", out);
        String country = J.s(self, "countryOfOrigin");
        StringBuilder k = new StringBuilder("alikep1:").append(page).append(':').append(country);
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
            out.add(withCover(card(r)));
        }
        return J.obj("shows", out);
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
                if (com.mancat.engine.source.ContentFilter.blocked(m) || com.mancat.engine.source.ContentFilter.hidden(m.sourceId, m.url)) continue;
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
                    if (com.mancat.engine.source.ContentFilter.blocked(m) || com.mancat.engine.source.ContentFilter.hidden(m.sourceId, m.url)) continue;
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
                if (out.size() >= 30) break;
                com.mancat.engine.source.Manga m = (com.mancat.engine.source.Manga) r[1];
                String core = DoujinTags.core(m.title);
                boolean copy = false;
                for (String k : kept) if (com.mancat.engine.source.TitleMatch.wordOverlap(k, core) >= 0.7) copy = true;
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
                if (com.mancat.engine.source.ContentFilter.blocked(m) || com.mancat.engine.source.ContentFilter.hidden(m.sourceId, m.url)) continue;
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

    private JsonArray adultAlike(JsonObject self, Set<Integer> family, JsonObject details) {
        Map<String, Double> mine = adultTaste(self);
        List<String> top = adultTop(mine);
        List<List<String>> tries = new ArrayList<>();
        if (top.size() >= 2) tries.add(new ArrayList<>(top.subList(0, 2)));
        for (int i = 0; i < Math.min(4, top.size()); i++) tries.add(Collections.singletonList(top.get(i)));
        Map<Integer, Double> score = new HashMap<>();
        Map<Integer, JsonObject> rows = new HashMap<>();
        for (List<String> use : tries) {
            if (rows.size() >= 100) break;
            try {
                adultScore(AniList.adultTagged(use, 1), mine, family, rows, score);
            } catch (IOException ignored) {
            }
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
        StringBuilder k = new StringBuilder("alike1:").append(country);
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
