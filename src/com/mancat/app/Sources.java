package com.mancat.app;

import android.content.Context;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonWriter;
import com.mancat.engine.source.MangaSource;
import com.mancat.engine.source.SourceInfo;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class Sources {

    private static final String EMPTY = "{\"sources\":[]}";
    private static final long STALE = 6 * 3600L * 1000;
    public static final List<String> LANGS = java.util.Arrays.asList("tr", "en", "ja", "ko", "zh");
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static File file;
    private static File icons;
    private static volatile com.mancat.engine.source.Catalog catalog;
    private static volatile List<SourceInfo> infos = Collections.emptyList();
    private static final Map<String, Integer> QUALITY = new HashMap<>();
    private static volatile String version = "";
    private static volatile long stamp;
    private static volatile long fetched;

    private Sources() {
    }

    static void init(Context c) {
        file = new File(c.getFilesDir(), "sources.json");
        icons = new File(c.getFilesDir(), "source-icons");
        String saved = null;
        try {
            if (file.exists()) saved = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
        if (repos().isEmpty() || !load(saved)) load(EMPTY);
        com.mancat.engine.net.Http.relocator = Sources::relocate;
        IO.execute(Sources::fetch);
    }

    private static boolean relocate(String url) {
        for (SourceInfo s : infos) {
            String c = s.cfg("cdnUrl", "");
            if (c.isEmpty() || !url.startsWith(c.endsWith("/") ? c : c + "/")) continue;
            MangaSource m = get(s.id);
            return m != null && m.relocate(url);
        }
        return false;
    }

    public static int count() {
        return infos.size();
    }

    public static List<SourceInfo> all() {
        if (!Region.home()) return infos;
        List<SourceInfo> out = new ArrayList<>();
        for (SourceInfo s : infos) if (!s.nsfw) out.add(s);
        return out;
    }

    public static MangaSource get(String id) {
        com.mancat.engine.source.Catalog c = catalog;
        if (c == null) return null;
        if (Region.home()) {
            SourceInfo s = c.info(id);
            if (s == null || s.nsfw) return null;
        }
        return c.source(id);
    }

    public static boolean lewdHost(String host) {
        if (host == null || !Region.home()) return false;
        String h = host.toLowerCase(java.util.Locale.ROOT);
        for (SourceInfo s : infos) {
            if (!s.nsfw) continue;
            String b = s.host().toLowerCase(java.util.Locale.ROOT);
            if (b.startsWith("www.")) b = b.substring(4);
            if (!b.isEmpty() && (h.equals(b) || h.endsWith("." + b))) return true;
        }
        return false;
    }

    public static SourceInfo info(String id) {
        com.mancat.engine.source.Catalog c = catalog;
        return c == null ? null : c.info(id);
    }

    public static int quality(String id) {
        Integer q = QUALITY.get(id);
        return q == null ? 50 : q;
    }

    public static String icon(String id) {
        File png = new File(icons, id + ".png");
        return png.exists() ? "file:" + png.getPath() : null;
    }

    public static String repoUrl(String repo) {
        String r = repo == null ? "" : repo.trim();
        if (r.isEmpty()) return "";
        if (r.matches("[A-Za-z0-9_-][A-Za-z0-9_-]*/[A-Za-z0-9_.-]+/?")) r = "github.com/" + r;
        if (!r.startsWith("http://") && !r.startsWith("https://")) r = "https://" + r;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^https://github\\.com/([^/]+)/([^/]+?)(?:\\.git)?/?$").matcher(r);
        if (m.find()) return "https://raw.githubusercontent.com/" + m.group(1) + "/" + m.group(2) + "/main/sources.json";
        if (r.endsWith(".json")) return r;
        return (r.endsWith("/") ? r : r + "/") + "sources.json";
    }

    public static List<String> repos() {
        return App.prefs().sourceRepos();
    }

    public static int repoCount(String repo) {
        Integer n = REPO_COUNT.get(repoUrl(repo));
        return n == null ? -1 : n;
    }

    public static void addRepo(String repo, java.util.function.IntConsumer done) {
        IO.execute(() -> {
            String r = repo == null ? "" : repo.trim();
            int n = -1;
            List<String> list = new ArrayList<>(repos());
            if (!r.isEmpty() && !list.contains(r)) {
                String url = repoUrl(r);
                try {
                    String body = com.mancat.net.Http.getText(url);
                    JsonObject o = JsonParser.object().from(body);
                    JsonArray items = o.getArray("sources");
                    if (items != null && !items.isEmpty()) {
                        Files.write(repoFile(url).toPath(), body.getBytes(StandardCharsets.UTF_8));
                        list.add(r);
                        App.prefs().setSourceRepos(list);
                        version = "";
                        fetch();
                        n = Math.max(0, repoCount(r));
                    }
                } catch (Exception e) {
                    android.util.Log.w("mancat", "repo add failed: " + url, e);
                }
            } else if (list.contains(r)) {
                n = repoCount(r);
            }
            post(done, n);
        });
    }

    public static void removeRepo(String repo, java.util.function.IntConsumer done) {
        IO.execute(() -> {
            List<String> list = new ArrayList<>(repos());
            list.remove(repo);
            App.prefs().setSourceRepos(list);
            repoFile(repoUrl(repo)).delete();
            version = "";
            if (list.isEmpty()) {
                file.delete();
                load(EMPTY);
            } else {
                fetch();
            }
            post(done, count());
        });
    }

    private static void post(java.util.function.IntConsumer done, int n) {
        if (done != null) new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> done.accept(n));
    }

    private static final Map<String, Integer> REPO_COUNT = new java.util.concurrent.ConcurrentHashMap<>();

    private static File repoFile(String url) {
        File dir = new File(file.getParentFile(), "source-repos");
        dir.mkdirs();
        return new File(dir, Integer.toHexString(url.hashCode()) + ".json");
    }

    private static JsonObject readRepo(File f) {
        try {
            return f.exists() ? JsonParser.object().from(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)) : null;
        } catch (Exception e) {
            return null;
        }
    }

    public static void refreshIfStale() {
        if (repos().isEmpty()) return;
        if (System.currentTimeMillis() - fetched > STALE && !FETCHING.get()) IO.execute(Sources::fetch);
    }

    private static final java.util.concurrent.atomic.AtomicBoolean FETCHING = new java.util.concurrent.atomic.AtomicBoolean();

    private static boolean fetch() {
        if (!FETCHING.compareAndSet(false, true)) return false;
        try {
            return fetchNow();
        } finally {
            FETCHING.set(false);
        }
    }

    private static boolean fetchNow() {
        List<String> list = repos();
        if (list.isEmpty()) return false;
        JsonArray merged = new JsonArray();
        java.util.Set<String> seen = new java.util.HashSet<>();
        StringBuilder v = new StringBuilder();
        long at = 0;
        boolean any = false;
        for (String r : list) {
            String url = repoUrl(r);
            File cache = repoFile(url);
            JsonObject o = null;
            try {
                String body = com.mancat.net.Http.getText(url);
                o = JsonParser.object().from(body);
                JsonObject old = readRepo(cache);
                if (old != null && old.getLong("at", 0) > o.getLong("at", 0)) o = old;
                else Files.write(cache.toPath(), body.getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                o = readRepo(cache);
            }
            JsonArray items = o == null ? null : o.getArray("sources");
            if (items == null) continue;
            any = true;
            int n = 0;
            for (int i = 0; i < items.size(); i++) {
                JsonObject d = items.getObject(i);
                String id = d == null ? "" : d.getString("id", "");
                if (id.isEmpty() || !seen.add(id)) continue;
                merged.add(d);
                n++;
            }
            REPO_COUNT.put(url, n);
            v.append(o.getString("v", "")).append('.');
            at = Math.max(at, o.getLong("at", 0));
        }
        fetched = System.currentTimeMillis();
        if (!any) return false;
        String mv = v.toString();
        if (mv.equals(version) && count() > 0) return true;
        JsonObject pack = J("sources", merged);
        pack.put("v", mv);
        pack.put("at", at);
        String body = JsonWriter.string(pack);
        if (!load(body)) return false;
        try {
            File tmp = new File(file.getPath() + ".tmp");
            Files.write(tmp.toPath(), body.getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(file)) tmp.delete();
        } catch (Exception ignored) {
        }
        return true;
    }

    private static synchronized boolean load(String body) {
        if (body == null) return false;
        JsonArray kept = new JsonArray();
        Map<String, Integer> quality = new HashMap<>();
        String v;
        long at;
        try {
            JsonObject o = JsonParser.object().from(body);
            v = o.getString("v", "");
            at = o.getLong("at", 0);
            JsonArray list = o.getArray("sources");
            if (list == null) return false;
            icons.mkdirs();
            for (int i = 0; i < list.size(); i++) {
                JsonObject d = list.getObject(i);
                String id = d == null ? "" : d.getString("id", "");
                if (!id.matches("[A-Za-z0-9_-]+")) continue;
                if (!LANGS.contains(d.getString("lang", ""))) continue;
                String data = d.getString("iconData", null);
                d.remove("iconData");
                if (data != null) {
                    File png = new File(icons, id + ".png");
                    Files.write(png.toPath(), android.util.Base64.decode(data, android.util.Base64.DEFAULT));
                }
                quality.put(id, d.getInt("quality", 50));
                kept.add(d);
            }
        } catch (Exception e) {
            return false;
        }
        com.mancat.engine.source.Catalog c = com.mancat.engine.source.Catalog.parse(JsonWriter.string(J("sources", kept)));
        List<SourceInfo> usable = new ArrayList<>();
        for (SourceInfo s : c.all()) if (c.source(s.id) != null) usable.add(s);
        synchronized (QUALITY) {
            QUALITY.clear();
            QUALITY.putAll(quality);
        }
        catalog = c;
        infos = Collections.unmodifiableList(usable);
        version = v;
        stamp = at;
        return true;
    }

    private static JsonObject J(String k, Object v) {
        JsonObject o = new JsonObject();
        o.put(k, v);
        return o;
    }
}
