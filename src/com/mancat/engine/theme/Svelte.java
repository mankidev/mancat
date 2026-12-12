package com.mancat.engine.theme;

import com.mancat.engine.net.Json;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class Svelte {
    private static final Json EMPTY = Json.parse("null");

    private final Json flat;
    private final Map<Integer, Json> chunks;

    private Svelte(Json flat, Map<Integer, Json> chunks) {
        this.flat = flat;
        this.chunks = chunks;
    }

    public static Svelte of(String body) {
        Json data = EMPTY;
        Map<Integer, Json> chunks = new HashMap<Integer, Json>();
        for (String line : body.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            Json doc = Json.parse(trimmed);
            if ("chunk".equals(doc.get("type").str())) {
                chunks.put((int) doc.get("id").num(-1), doc.get("data"));
                continue;
            }
            for (Json node : doc.get("nodes").array()) {
                if ("data".equals(node.get("type").str())) data = node.get("data");
            }
        }
        return new Svelte(data, chunks);
    }

    public Json raw(int index) {
        return index < 0 ? EMPTY : flat.at(index);
    }

    public Json object(int index) {
        Json v = raw(index);
        return v.isObject() ? v : EMPTY;
    }

    public Json objectOf(Json node, String key) {
        return object((int) node.get(key).num(-1));
    }

    public List<Json> arrayOf(Json node, String key) {
        Json v = raw((int) node.get(key).num(-1));
        return v.isArray() ? v.array() : new ArrayList<Json>();
    }

    public Json item(Json ref) {
        return object((int) ref.num(-1));
    }

    public String string(Json node, String key) {
        Json v = raw((int) node.get(key).num(-1));
        return v.isObject() || v.isArray() || !v.exists() ? "" : v.str();
    }

    public List<String> strings(Json node, String key) {
        List<String> out = new ArrayList<String>();
        for (Json ref : arrayOf(node, key)) {
            String s = raw((int) ref.num(-1)).str();
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    public int integer(Json node, String key, int fallback) {
        return (int) raw((int) node.get(key).num(-1)).num(fallback);
    }

    public boolean flag(Json node, String key) {
        return raw((int) node.get(key).num(-1)).bool(false);
    }

    public long date(Json node, String key) {
        Json v = raw((int) node.get(key).num(-1));
        String iso;
        if (v.isArray()) {
            if (v.size() < 2) return 0;
            iso = v.at(1).str();
        } else {
            iso = v.str();
        }
        if (iso.isEmpty()) return 0;
        long t = Dates.parse(iso, "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "");
        return t != 0 ? t : Dates.parse(iso, "yyyy-MM-dd'T'HH:mm:ss'Z'", "");
    }

    public Svelte promise(Json node, String key) {
        List<Json> marker = arrayOf(node, key);
        if (marker.size() < 2) return new Svelte(EMPTY, chunks);
        Json body = chunks.get((int) raw((int) marker.get(1).num(-1)).num(-1));
        return new Svelte(body == null ? EMPTY : body, chunks);
    }
}
