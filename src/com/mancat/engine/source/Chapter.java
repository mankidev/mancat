package com.mancat.engine.source;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Chapter {
    public String url = "";
    public String name = "";
    public String scanlator = "";
    public long dateUploaded;
    public float number = -1f;

    private static final Pattern NUMBER = Pattern.compile(
        "(?:bölüm|bolum|chapter|ch\\.?|episode|ep\\.?|sayı|sayi|#)\\s*([0-9]+(?:[.,][0-9]+)?)",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern ANY_NUMBER = Pattern.compile("([0-9]+(?:[.,][0-9]+)?)");

    public static String key(Chapter c) {
        float n = c.number >= 0 ? c.number : parseNumber(c.name, c.url);
        if (n < 0) return null;
        return n == (long) n ? Long.toString((long) n) : Float.toString(n);
    }

    public static float numberOf(Chapter c) {
        return c.number >= 0 ? c.number : parseNumber(c.name, c.url);
    }

    public static float parseNumber(String name, String url) {
        float n = extract(name);
        if (n >= 0) return n;
        return extract(url == null ? "" : url.replace('-', ' '));
    }

    private static float extract(String s) {
        if (s == null || s.isEmpty()) return -1f;
        Matcher m = NUMBER.matcher(s);
        if (m.find()) return toFloat(m.group(1));
        m = ANY_NUMBER.matcher(s);
        float last = -1f;
        while (m.find()) {
            float v = toFloat(m.group(1));

            if (v >= 0) last = v;
        }
        return last;
    }

    private static float toFloat(String s) {
        try {
            return Float.parseFloat(s.replace(',', '.'));
        } catch (NumberFormatException e) {
            return -1f;
        }
    }
}
