package com.mancat.local;

import java.util.HashSet;
import java.util.Set;

public final class SiteTags {
    private static volatile Set<String> only;
    private static final java.util.Map<String, String> NAMES = new java.util.HashMap<>();

    private SiteTags() {
    }

    public static boolean only(String tag) {
        Set<String> s = only;
        if (s == null) s = load();
        return tag != null && s.contains(tag);
    }

    static String name(String canon) {
        if (only == null) load();
        synchronized (SiteTags.class) {
            return NAMES.get(canon);
        }
    }

    private static synchronized Set<String> load() {
        if (only != null) return only;
        Set<String> out = new HashSet<>();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(com.mancat.app.App.get().getAssets().open("tags.txt"), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) {
                int at = line.lastIndexOf('\t');
                if (at <= 0) continue;
                String name = line.substring(0, at);
                if (line.endsWith("\t2")) out.add(name);
                String c = DoujinTags.canon(name);
                if (!c.isEmpty() && (!NAMES.containsKey(c) || line.endsWith("\t0") || line.endsWith("\t1"))) NAMES.put(c, name);
            }
        } catch (java.io.IOException ignored) {
        }
        only = out;
        return out;
    }
}
