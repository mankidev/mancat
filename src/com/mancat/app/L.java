package com.mancat.app;

import android.content.Context;

import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class L {

    public static final String[] CODES = {"tr", "en", "es", "pt", "fr", "de", "it", "id", "vi"};
    public static final String[] NAMES = {"Türkçe", "English", "Español", "Português", "Français", "Deutsch", "Italiano", "Bahasa Indonesia", "Tiếng Việt"};

    private static volatile Map<String, String> cur = new HashMap<>();
    private static volatile String code = "en";
    private static Context app;

    private L() {
    }

    static void init(Context c) {
        app = c.getApplicationContext();
        update();
    }

    private static void load(String lang, Map<String, String> into) {
        if (app == null) return;
        try (InputStream in = app.getAssets().open("i18n/" + lang + ".json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            JsonObject o = JsonParser.object().from(out.toString("UTF-8"));
            for (Map.Entry<String, Object> e : o.entrySet()) if (e.getValue() instanceof String) into.put(e.getKey(), (String) e.getValue());
        } catch (Exception ignored) {
        }
    }

    private static boolean supported(String c) {
        for (String x : CODES) if (x.equals(c)) return true;
        return false;
    }

    public static void update() {
        String mode = App.prefs().uiLang();
        String c = "auto".equals(mode) || !supported(mode) ? Locale.getDefault().getLanguage() : mode;
        if ("in".equals(c)) c = "id";
        if (!supported(c)) c = "en";
        Map<String, String> m = new HashMap<>();
        if (!"en".equals(c)) load(c, m);
        cur = m;
        code = c;
        com.mancat.local.Catalog.setLanguage(code());
    }

    public static boolean en() {
        return !"tr".equals(code);
    }

    public static String code() {
        return code;
    }

    public static Locale locale() {
        return Locale.forLanguageTag(code);
    }

    public static String t(String s) {
        if ("en".equals(code) || s == null) return s;
        String v = cur.get(s);
        return v != null ? v : s;
    }

    public static String f(String pattern, Object... args) {
        return String.format(Locale.ROOT, t(pattern), args);
    }
}
