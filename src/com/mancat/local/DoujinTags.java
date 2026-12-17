package com.mancat.local;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class DoujinTags {

    private static final Map<String, String> ALIAS = new HashMap<>();
    private static final Set<String> GENERIC = new HashSet<>(Arrays.asList(
            "hentai", "adult", "mature", "smut", "ecchi", "18+", "+18", "r-18", "r18", "doujinshi", "doujin", "manga", "manhwa",
            "manhua", "webtoon", "one shot", "oneshot", "full color", "uncensored", "decensored", "censored", "english", "translated",
            "japanese", "chinese", "korean", "rewrite", "original", "multi-work series", "story arc", "tankoubon", "anthology",
            "artist cg", "game cg", "non-h imageset", "variant set", "sample", "already uploaded", "incomplete", "missing cover",
            "scanmark", "watermarked", "comic", "mosaic censorship", "first person perspective", "ai generated", "mtl", "completed", "ongoing", "sole female", "sole male"));
    private static final Set<String> COMMON = new HashSet<>(Arrays.asList(
            "big breasts", "nakadashi", "blowjob", "stockings", "schoolgirl uniform", "glasses", "paizuri", "defloration",
            "x-ray", "ahegao", "dark skin", "romance", "comedy", "drama", "harem", "school life", "milf", "huge breasts"));
    private static final Set<String> NOT_PARODY = new HashSet<>(Arrays.asList(
            "original", "various", "decensored", "uncensored", "english", "japanese", "chinese", "korean", "color", "colorized",
            "full color", "digital", "complete", "ongoing", "ongoing series", "textless", "censored", "oneshot", "one shot"));

    private static final Set<String> NOT_NAME = new HashSet<>(Arrays.asList(
            "group", "groups", "various", "various artists", "unknown", "anonymous", "n/a", "na", "none", "artist", "circle",
            "anthology", "original"));

    static {
        alias("big breasts", "busty", "big boobs", "large breasts", "oppai", "big tits", "kyonyuu");
        alias("huge breasts", "huge boobs", "gigantic breasts", "bakunyuu");
        alias("small breasts", "flat chest", "small boobs");
        alias("nakadashi", "creampie", "cream pie");
        alias("schoolgirl uniform", "schoolgirl", "school uniform", "school girl", "seifuku");
        alias("netorare", "ntr", "cuckold");
        alias("blowjob", "fellatio", "oral");
        alias("paizuri", "titjob", "titfuck", "boobjob");
        alias("mind break", "mindbreak");
        alias("glasses", "megane");
        alias("pantyhose", "tights");
        alias("kemonomimi", "animal ears");
        alias("catgirl", "cat girl", "nekomimi", "cat ears");
        alias("dark skin", "tanned", "dark-skinned");
        alias("tan lines", "tanlines");
        alias("gyaru", "gal");
        alias("milf", "mature woman", "hitozuma", "married woman", "wife");
        alias("teacher", "female teacher");
        alias("office lady", "ol");
        alias("group", "gangbang", "gang bang", "orgy");
        alias("virginity", "virgin");
        alias("x-ray", "xray", "x ray");
        alias("swimsuit", "bikini", "school swimsuit");
        alias("monster girl", "monster");
        alias("muscle", "muscle girl", "muscular", "muscular girl");
        alias("tentacles", "tentacle");
        alias("ahegao", "ahe gao");
        alias("cheating", "infidelity", "affair");
        alias("big ass", "big butt");
        alias("pregnant", "impregnation");
        alias("bondage", "bdsm");
        alias("femdom", "female domination");
        alias("vanilla", "wholesome");
        alias("gender change", "gender bender", "gender bending", "gender swap", "genderswap", "gender transformation", "tsf");
    }

    private static final Pattern HEAD = Pattern.compile("^\\s*(?:\\([^)]*\\)\\s*)?\\[([^\\]]+)\\]");
    private static final Pattern CIRCLE = Pattern.compile("^(.*?)\\s*\\(([^)]+)\\)\\s*$");
    private static final Pattern TAIL_BRACKET = Pattern.compile("\\s*(?:\\[[^\\]]*\\]|\\{[^}]*\\}|=[^=]*=)\\s*$");
    private static final Pattern TAIL_PAREN = Pattern.compile("\\(([^()]+)\\)\\s*$");
    private static final Pattern SPLIT = Pattern.compile("\\s*[,、]\\s*|\\s+&\\s+");
    private static final Pattern ANY_BRACKET = Pattern.compile("\\[[^\\]]*\\]|\\{[^}]*\\}");
    private static final Pattern SPACE = Pattern.compile("[\\s_]+");

    private DoujinTags() {
    }

    private static void alias(String canon, String... names) {
        ALIAS.put(canon, canon);
        for (String n : names) ALIAS.put(n, canon);
    }

    static String canon(String raw) {
        if (raw == null) return "";
        String t = raw.trim().toLowerCase(Locale.ROOT);
        int c = t.indexOf(':');
        if (c > 0 && c < 8) t = t.substring(c + 1);
        t = SPACE.matcher(t.replace('-', ' ')).replaceAll(" ").trim();
        String a = ALIAS.get(t);
        return a != null ? a : t;
    }

    static boolean useful(String canon) {
        return !canon.isEmpty() && !GENERIC.contains(canon);
    }

    static double weight(String canon) {
        return COMMON.contains(canon) ? 0.45 : 1.0;
    }

    static List<String> tags(List<String> raw) {
        List<String> out = new ArrayList<>();
        for (String r : raw) {
            String c = canon(r);
            if (useful(c) && !out.contains(c)) out.add(c);
        }
        return out;
    }

    static double overlap(List<String> a, List<String> b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        Set<String> all = new HashSet<>(a);
        all.addAll(b);
        double both = 0;
        double any = 0;
        for (String t : all) {
            double w = weight(t);
            any += w;
            if (a.contains(t) && b.contains(t)) both += w;
        }
        return any == 0 ? 0 : both / any;
    }

    static String[] creators(String title) {
        if (title == null) return new String[]{null, null};
        Matcher h = HEAD.matcher(title);
        if (!h.find()) return new String[]{null, null};
        String inside = h.group(1).trim();
        Matcher c = CIRCLE.matcher(inside);
        if (c.find() && !c.group(1).trim().isEmpty()) return new String[]{c.group(1).trim(), c.group(2).trim()};
        return new String[]{null, inside};
    }

    static List<String> names(String joined) {
        List<String> out = new ArrayList<>();
        if (joined == null) return out;
        for (String n : SPLIT.split(joined)) {
            String t = n.trim();
            if (t.length() >= 2 && !out.contains(t)) out.add(t);
        }
        return out;
    }

    static String parody(String title) {
        if (title == null) return null;
        String t = HEAD.matcher(title).replaceFirst("");
        int bar = t.indexOf(" | ");
        if (bar > 0) t = t.substring(0, bar);
        for (int i = 0; i < 6; i++) {
            String next = TAIL_BRACKET.matcher(t).replaceFirst("");
            if (next.equals(t)) break;
            t = next;
        }
        Matcher p = TAIL_PAREN.matcher(t);
        if (!p.find()) return null;
        String v = p.group(1).trim();
        String k = v.toLowerCase(Locale.ROOT);
        if (v.length() < 2 || NOT_PARODY.contains(k) || k.matches(".*\\d.*") || p.start() == 0) return null;
        return v;
    }

    static String fixText(String s) {
        if (s == null || s.indexOf('\u00e2') < 0 && s.indexOf('\u00c3') < 0) return s;
        try {
            java.nio.charset.Charset w = java.nio.charset.Charset.forName("windows-1252");
            String r = new String(s.getBytes(w), java.nio.charset.StandardCharsets.UTF_8);
            if (r.indexOf('\uFFFD') < 0 && new String(r.getBytes(java.nio.charset.StandardCharsets.UTF_8), w).equals(s)) return r;
        } catch (Exception ignored) {
        }
        return s;
    }

    static String display(String title) {
        if (title == null) return null;
        String t = fixText(title).trim();
        int bar = t.indexOf(" | ");
        if (bar > 0) t = t.substring(0, bar);
        t = t.replaceFirst("^\\([^)]*\\)\\s*", "").replaceFirst("^\\[[^\\]]*\\]\\s*", "");
        for (int i = 0; i < 8; i++) {
            String next = TAIL_BRACKET.matcher(t).replaceFirst("").trim();
            String bare = TAIL_PAREN.matcher(next).replaceFirst("").trim();
            if (bare.split("\\s+").length >= 2) next = bare;
            if (next.equals(t)) break;
            t = next;
        }
        return t.length() < 2 ? fixText(title).trim() : t;
    }

    static boolean sameWork(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return false;
        String s = a.length() <= b.length() ? a : b;
        String l = a.length() <= b.length() ? b : a;
        if (s.split(" ").length < 2 || !l.startsWith(s + " ")) return false;
        return !l.substring(s.length() + 1).trim().matches("(?i)(vol\\.? ?)?\\d+");
    }

    static String core(String title) {
        if (title == null) return "";
        String t = ANY_BRACKET.matcher(fixText(title).replaceFirst("^\\s*\\([^)]*\\)\\s*", "")).replaceAll(" ").replaceAll("(?i)\\b(eng|english)?\\s*ai translated\\b", " ").trim();
        int bar = t.indexOf(" | ");
        if (bar > 0) t = t.substring(0, bar);
        for (int i = 0; i < 8; i++) {
            String next = TAIL_PAREN.matcher(TAIL_BRACKET.matcher(t).replaceFirst("")).replaceFirst("");
            if (next.equals(t)) break;
            t = next;
        }
        return com.mancat.engine.source.TitleMatch.normalize(t);
    }

    static boolean person(String name) {
        return name != null && name.trim().length() >= 2 && !NOT_NAME.contains(name.trim().toLowerCase(Locale.ROOT));
    }

    static List<String> people(List<String> raw) {
        List<String> out = new ArrayList<>();
        for (String r : raw) if (person(r) && !out.contains(r)) out.add(r);
        return out;
    }

    static boolean same(String a, String b) {
        return person(a) && b != null && a.trim().equalsIgnoreCase(b.trim());
    }
}
