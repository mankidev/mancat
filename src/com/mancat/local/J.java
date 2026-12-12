package com.mancat.local;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;

final class J {

    private J() {
    }

    static JsonObject o(Object o, String k) {
        Object v = o instanceof JsonObject ? ((JsonObject) o).get(k) : null;
        return v instanceof JsonObject ? (JsonObject) v : null;
    }

    static JsonObject oe(Object o, String k) {
        JsonObject v = o(o, k);
        return v != null ? v : new JsonObject();
    }

    static JsonArray a(Object o, String k) {
        Object v = o instanceof JsonObject ? ((JsonObject) o).get(k) : null;
        return v instanceof JsonArray ? (JsonArray) v : new JsonArray();
    }

    static String s(Object o, String k) {
        Object v = o instanceof JsonObject ? ((JsonObject) o).get(k) : null;
        return v instanceof String ? (String) v : null;
    }

    static String s(Object o, String k, String def) {
        String v = s(o, k);
        return v != null ? v : def;
    }

    static Number n(Object o, String k) {
        Object v = o instanceof JsonObject ? ((JsonObject) o).get(k) : null;
        return v instanceof Number ? (Number) v : null;
    }

    static int i(Object o, String k, int def) {
        Number v = n(o, k);
        return v != null ? v.intValue() : def;
    }

    static long l(Object o, String k, long def) {
        Number v = n(o, k);
        return v != null ? v.longValue() : def;
    }

    static double d(Object o, String k, double def) {
        Number v = n(o, k);
        return v != null ? v.doubleValue() : def;
    }

    static boolean b(Object o, String k) {
        Object v = o instanceof JsonObject ? ((JsonObject) o).get(k) : null;
        return v instanceof Boolean && (Boolean) v;
    }

    static JsonObject obj(Object... kv) {
        JsonObject o = new JsonObject();
        for (int i = 0; i + 1 < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]);
        return o;
    }

    static JsonObject copy(JsonObject o) {
        JsonObject c = new JsonObject();
        c.putAll(o);
        return c;
    }

    static String first(String... v) {
        for (String x : v) if (x != null && !x.isEmpty()) return x;
        return null;
    }
}
