package com.mancat.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;

public final class Updates {

    private static final String LATEST = "https://api.github.com/repos/mankidev/mancat/releases/latest";
    private static final String PAGE = "https://github.com/mankidev/mancat/releases/latest";
    private static final long SNOOZE = 3 * 24 * 60 * 60 * 1000L;

    public static final class Release {
        public final String version;
        public final String notes;
        public final String url;
        final String tag;

        Release(String tag, String notes, String url) {
            this.tag = tag;
            this.version = tag.replaceFirst("^[vV]", "");
            this.notes = notes;
            this.url = url;
        }
    }

    private Updates() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("updates", Context.MODE_PRIVATE);
    }

    public static Release pending(Context c) {
        try {
            JsonObject o = JsonParser.object().from(com.mancat.net.Http.getText(LATEST));
            if (o.getBoolean("draft", false) || o.getBoolean("prerelease", false)) return null;
            String tag = o.getString("tag_name", "");
            String mine = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            if (!newer(tag, mine)) return null;
            SharedPreferences p = sp(c);
            if (tag.equals(p.getString("shut", "")) && System.currentTimeMillis() - p.getLong("at", 0) < SNOOZE) return null;
            String url = o.getString("html_url", PAGE);
            JsonArray assets = o.getArray("assets");
            if (assets != null) for (int i = 0; i < assets.size(); i++) {
                JsonObject a = assets.getObject(i);
                if (a != null && a.getString("name", "").endsWith(".apk")) url = a.getString("browser_download_url", url);
            }
            return new Release(tag, notes(o.getString("body", ""), L.code()), url);
        } catch (Exception e) {
            return null;
        }
    }

    public static void later(Context c, Release r) {
        sp(c).edit().putString("shut", r.tag).putLong("at", System.currentTimeMillis()).apply();
    }

    static boolean newer(String tag, String mine) {
        int[] a = parts(tag);
        int[] b = parts(mine);
        if (a.length == 0 || b.length == 0) return false;
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? a[i] : 0;
            int y = i < b.length ? b[i] : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    private static int[] parts(String v) {
        if (v == null) return new int[0];
        String s = v.trim().replaceFirst("^[vV]", "").replaceFirst("[^0-9.].*$", "");
        if (s.isEmpty()) return new int[0];
        String[] p = s.split("\\.");
        int[] out = new int[p.length];
        for (int i = 0; i < p.length; i++) {
            try {
                out[i] = Integer.parseInt(p[i]);
            } catch (NumberFormatException e) {
                return new int[0];
            }
        }
        return out;
    }

    static String notes(String body, String lang) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (String line : body.replace("\r", "").split("\n")) {
            String s = line.trim().replaceFirst("^[-*]\\s+", "");
            if (!s.isEmpty() && !s.startsWith("#")) lines.add(s);
        }
        if (!lines.isEmpty() && lang != null && !lang.isEmpty() && !"en".equals(lang)) {
            try {
                java.util.List<String> t = com.mancat.local.Translate.google(lines, "en", lang);
                if (t.size() == lines.size()) lines = t;
            } catch (Exception ignored) {
            }
        }
        StringBuilder b = new StringBuilder();
        for (String s : lines) {
            if (b.length() > 0) b.append('\n');
            b.append("• ").append(s.trim());
        }
        return b.toString();
    }
}
