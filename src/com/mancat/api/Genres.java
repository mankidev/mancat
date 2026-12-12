package com.mancat.api;

import java.util.HashMap;
import java.util.Map;

public final class Genres {

    private static final Map<String, String> TR = new HashMap<>();

    private Genres() {
    }

    public static void learn(String g, String t) {
        if ("tr".equals(com.mancat.app.L.code()) && t != null && !t.isEmpty()) TR.putIfAbsent(g, t.substring(0, 1).toUpperCase(java.util.Locale.forLanguageTag("tr")) + t.substring(1));
    }

    public static String tr(String g) {
        if ("Female Harem".equals(g)) g = "Harem";
        else if ("Male Harem".equals(g)) g = "Reverse Harem";
        if (g == null || "en".equals(com.mancat.app.L.code())) return g;
        String v = com.mancat.app.L.t(g);
        if (!v.equals(g)) return v;
        String t = TR.get(g);
        return t == null ? g : t;
    }
}
