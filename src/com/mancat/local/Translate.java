package com.mancat.local;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonWriter;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

final class Translate {

    static final String GOOGLE = "google";
    private static final String GOOGLE_URL = "https://translate.googleapis.com/translate_a/t?client=dict-chrome-ex&sl=";
    private static final Map<String, String[]> LANGS = new HashMap<>();

    static {
        LANGS.put("tr", new String[]{"Turkish", "Pick sen or siz from the relationship between speaker and listener, and keep that choice stable."});
    }

    private final Store store;
    private final ExecutorService pool;

    Translate(Store store, ExecutorService pool) {
        this.store = store;
        this.pool = pool;
    }

    private static String digest(String show, String lang, List<String> lines) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update((lang + "\n" + show + "\n").getBytes(StandardCharsets.UTF_8));
            for (String l : lines) md.update((l + "\u0000").getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : md.digest()) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    JsonObject cached(String show, String lang, List<String> lines) {
        Object hit = store.get("tl1:" + digest(show, lang, lines), 0);
        return hit instanceof JsonObject ? (JsonObject) hit : null;
    }

    private void save(String show, String lang, List<String> source, List<String> lines, String quality) {
        JsonArray a = new JsonArray();
        a.addAll(lines);
        store.put("tl1:" + digest(show, lang, source), J.obj("quality", quality, "lines", a));
    }

    List<String> google(String show, String lang, List<String> lines) throws IOException {
        JsonObject hit = cached(show, lang, lines);
        if (hit != null) return strings(J.a(hit, "lines"));
        List<String> out = new ArrayList<>();
        List<String> part = new ArrayList<>();
        int size = 0;
        for (String raw : lines) {
            String t = raw.replace('\n', ' ');
            if (!part.isEmpty() && (size + t.length() > 4000 || part.size() >= 100)) {
                out.addAll(googleBatch(part, lang));
                part.clear();
                size = 0;
            }
            part.add(t);
            size += t.length();
        }
        if (!part.isEmpty()) out.addAll(googleBatch(part, lang));
        save(show, lang, lines, out, GOOGLE);
        return out;
    }

    private static List<String> googleBatch(List<String> lines, String lang) throws IOException {
        return google(lines, "en", lang);
    }

    static List<String> google(List<String> lines, String from, String lang) throws IOException {
        StringBuilder body = new StringBuilder();
        for (String l : lines) body.append(body.length() == 0 ? "" : "&").append("q=").append(URLEncoder.encode(l, "UTF-8"));
        Map<String, String> h = new HashMap<>();
        h.put("User-Agent", "Mozilla/5.0");
        h.put("Content-Type", "application/x-www-form-urlencoded");
        Object data;
        try {
            data = JsonParser.any().from(new String(Net.raw(GOOGLE_URL + from + "&tl=" + lang, body.toString().getBytes(StandardCharsets.UTF_8), h, 5, 3), StandardCharsets.UTF_8));
        } catch (com.grack.nanojson.JsonParserException e) {
            throw new IOException(e);
        }
        List<String> out = new ArrayList<>();
        if (data instanceof String) out.add((String) data);
        else if (data instanceof JsonArray) {
            for (Object d : (JsonArray) data) {
                if (d instanceof JsonArray) d = ((JsonArray) d).isEmpty() ? "" : ((JsonArray) d).get(0);
                out.add(unescape(String.valueOf(d)));
            }
        }
        if (out.size() != lines.size()) throw new IOException("google count mismatch");
        return out;
    }

    private static String unescape(String s) {
        return s.replace("&#39;", "'").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
    }

    private static List<String> strings(JsonArray a) {
        List<String> out = new ArrayList<>();
        for (Object o : a) out.add(o instanceof String ? (String) o : "");
        return out;
    }

    static final class KeyRejected extends IOException {
        KeyRejected(String m) {
            super(m);
        }
    }

}
