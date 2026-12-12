package com.mancat.engine.theme;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Dates {
    private static final Locale TR = new Locale("tr", "TR");

    private static final String[] FALLBACK_PATTERNS = {
        "MMMM d, yyyy", "d MMMM yyyy", "dd MMMM yyyy", "MMM d, yyyy", "d MMM yyyy",
        "yyyy-MM-dd", "dd/MM/yyyy", "MM/dd/yyyy", "dd.MM.yyyy", "yyyy/MM/dd",
        "dd-MM-yyyy", "MMMM dd, yyyy", "d MMMM, yyyy",
    };

    private static final Map<String, Integer> TR_MONTHS = new HashMap<String, Integer>();

    static {
        String[] names = {"ocak", "şubat", "mart", "nisan", "mayıs", "haziran",
            "temmuz", "ağustos", "eylül", "ekim", "kasım", "aralık"};
        String[] ascii = {"ocak", "subat", "mart", "nisan", "mayis", "haziran",
            "temmuz", "agustos", "eylul", "ekim", "kasim", "aralik"};
        for (int i = 0; i < names.length; i++) {
            TR_MONTHS.put(names[i], i);
            TR_MONTHS.put(ascii[i], i);
        }
    }

    private static final Pattern ISO_8601 = Pattern.compile(
        "(\\d{4})-(\\d{2})-(\\d{2})[T ](\\d{2}):(\\d{2})(?::(\\d{2}))?(?:\\.\\d+)?"
      + "(Z|[+-]\\d{2}:?\\d{2})?");

    private static final Pattern TR_ABSOLUTE =
        Pattern.compile("(\\d{1,2})\\s+([\\p{L}]+)\\s+(\\d{4})");
    private static final Pattern RELATIVE =
        Pattern.compile("(\\d+)\\s*(saniye|dakika|saat|gün|gun|hafta|ay|yıl|yil|"
            + "second|sec|minute|min|hour|day|week|month|year)", Pattern.CASE_INSENSITIVE);

    private Dates() {
    }

    public static long parse(String raw, String pattern, String localeTag) {
        if (raw == null) return 0;
        String s = raw.trim();
        if (s.isEmpty()) return 0;

        long rel = relative(s);
        if (rel > 0) return rel;

        long iso = iso8601(s);
        if (iso > 0) return iso;

        if (pattern != null && !pattern.isEmpty()) {
            long t = withPattern(s, pattern, locale(localeTag));
            if (t > 0) return t;
        }
        long t = turkishAbsolute(s);
        if (t > 0) return t;

        for (String p : FALLBACK_PATTERNS) {
            t = withPattern(s, p, Locale.US);
            if (t > 0) return t;
            t = withPattern(s, p, TR);
            if (t > 0) return t;
        }
        return 0;
    }

    private static long iso8601(String s) {
        Matcher m = ISO_8601.matcher(s);
        if (!m.find()) return 0;
        Calendar c = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
        c.clear();
        c.set(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) - 1,
            Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)),
            Integer.parseInt(m.group(5)), m.group(6) == null ? 0 : Integer.parseInt(m.group(6)));

        String zone = m.group(7);
        long millis = c.getTimeInMillis();
        if (zone != null && !zone.equals("Z")) {
            String digits = zone.substring(1).replace(":", "");
            int offset = (Integer.parseInt(digits.substring(0, 2)) * 60
                + Integer.parseInt(digits.substring(2))) * 60000;
            millis += zone.charAt(0) == '+' ? -offset : offset;
        }
        return millis;
    }

    private static Locale locale(String tag) {
        if (tag == null || tag.isEmpty()) return Locale.US;
        if (tag.equalsIgnoreCase("tr")) return TR;
        return new Locale(tag);
    }

    private static long withPattern(String s, String pattern, Locale loc) {
        try {
            SimpleDateFormat f = new SimpleDateFormat(pattern, loc);
            f.setLenient(true);
            Date d = f.parse(s, new ParsePosition(0));
            return d == null ? 0 : d.getTime();
        } catch (Exception e) {
            return 0;
        }
    }

    private static long turkishAbsolute(String s) {
        Matcher m = TR_ABSOLUTE.matcher(s.toLowerCase(TR));
        if (!m.find()) return 0;
        Integer month = TR_MONTHS.get(m.group(2));
        if (month == null) return 0;
        try {
            Calendar c = Calendar.getInstance();
            c.clear();
            c.set(Integer.parseInt(m.group(3)), month, Integer.parseInt(m.group(1)));
            return c.getTimeInMillis();
        } catch (Exception e) {
            return 0;
        }
    }

    private static long relative(String raw) {
        String s = raw.toLowerCase(TR);
        Calendar c = Calendar.getInstance();
        if (s.startsWith("dün") || s.startsWith("dun") || s.startsWith("yesterday")) {
            c.add(Calendar.DAY_OF_MONTH, -1);
            return midnight(c);
        }
        if (s.startsWith("bugün") || s.startsWith("bugun") || s.startsWith("today")
            || s.startsWith("az önce") || s.startsWith("şimdi") || s.startsWith("simdi")
            || s.startsWith("just now") || s.startsWith("new")) {
            return midnight(c);
        }
        Matcher m = RELATIVE.matcher(s);
        if (!m.find()) return 0;
        int n;
        try {
            n = Integer.parseInt(m.group(1));
        } catch (NumberFormatException e) {
            return 0;
        }
        String unit = m.group(2).toLowerCase(TR);
        if (unit.startsWith("saniye") || unit.startsWith("sec")) c.add(Calendar.SECOND, -n);
        else if (unit.startsWith("dakika") || unit.startsWith("min")) c.add(Calendar.MINUTE, -n);
        else if (unit.startsWith("saat") || unit.startsWith("hour")) c.add(Calendar.HOUR_OF_DAY, -n);
        else if (unit.startsWith("gün") || unit.startsWith("gun") || unit.startsWith("day")) c.add(Calendar.DAY_OF_MONTH, -n);
        else if (unit.startsWith("hafta") || unit.startsWith("week")) c.add(Calendar.DAY_OF_MONTH, -7 * n);
        else if (unit.startsWith("ay") || unit.startsWith("month")) c.add(Calendar.MONTH, -n);
        else if (unit.startsWith("yıl") || unit.startsWith("yil") || unit.startsWith("year")) c.add(Calendar.YEAR, -n);
        else return 0;
        return c.getTimeInMillis();
    }

    private static long midnight(Calendar c) {
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }
}
