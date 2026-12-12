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
        if (App.prefs().sourceRepo().isEmpty() || !load(saved)) load(EMPTY);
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
        if (!r.startsWith("http://") && !r.startsWith("https://")) r = "https://" + r;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^https://github\\.com/([^/]+)/([^/]+?)(?:\\.git)?/?$").matcher(r);
        if (m.find()) return "https://raw.githubusercontent.com/" + m.group(1) + "/" + m.group(2) + "/main/sources.json";
        if (r.endsWith(".json")) return r;
        return (r.endsWith("/") ? r : r + "/") + "sources.json";
    }

    public static void setRepo(String repo, java.util.function.IntConsumer done) {
        IO.execute(() -> {
            String r = repo == null ? "" : repo.trim();
            App.prefs().setSourceRepo(r);
            version = "";
            stamp = 0;
            fetched = 0;
            int n;
            if (r.isEmpty()) {
                file.delete();
                load(EMPTY);
                n = 0;
            } else {
                n = fetch() ? count() : -1;
            }
            int result = n;
            if (done != null) new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> done.accept(result));
        });
    }

    public static void refreshIfStale() {
        if (App.prefs().sourceRepo().isEmpty()) return;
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
        try {
            String url = repoUrl(App.prefs().sourceRepo());
            if (url.isEmpty()) return false;
            String body = com.mancat.net.Http.getText(url);
            fetched = System.currentTimeMillis();
            JsonObject o = JsonParser.object().from(body);
            if (version.equals(o.getString("v", "")) && count() > 0) return true;
            if (count() > 0 && o.getLong("at", 0) < stamp) return true;
            if (!load(body)) return false;
            File tmp = new File(file.getPath() + ".tmp");
            Files.write(tmp.toPath(), body.getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(file)) tmp.delete();
            return true;
        } catch (Exception e) {
            return false;
        }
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
