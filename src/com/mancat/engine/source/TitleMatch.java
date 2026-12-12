package com.mancat.engine.source;

import java.text.Normalizer;
import java.util.Locale;

public final class TitleMatch {

    private TitleMatch() {
    }

    public static String normalize(String title) {
        if (title == null) return "";
        String s = title.toLowerCase(Locale.ROOT)
            .replace('ı', 'i').replace('ş', 's').replace('ğ', 'g')
            .replace('ü', 'u').replace('ö', 'o').replace('ç', 'c');
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        s = s.replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        return s.replaceAll("\\s+", " ");
    }

    public static double similarity(String a, String b) {
        String x = normalize(a);
        String y = normalize(b);
        if (x.isEmpty() || y.isEmpty()) return 0;
        if (x.equals(y)) return 1;
        String shorter = x.length() <= y.length() ? x : y;
        String longer = shorter == x ? y : x;
        if (shorter.length() >= 6 && longer.startsWith(shorter + " ")) return 0.9;
        int d = distance(x, y);
        return 1.0 - (double) d / Math.max(x.length(), y.length());
    }

    private static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }

    private static final java.util.Set<String> STOP = new java.util.HashSet<String>(java.util.Arrays.asList(
        "the", "of", "a", "an", "to", "in", "and", "my", "is", "i", "as", "for", "on", "at", "with", "be"));

    public static double wordOverlap(String a, String b) {
        java.util.Set<String> left = stems(a);
        java.util.Set<String> right = stems(b);
        if (left.isEmpty() || right.isEmpty()) return 0;
        java.util.Set<String> both = new java.util.HashSet<String>(left);
        both.retainAll(right);
        return 2.0 * both.size() / (left.size() + right.size());
    }

    private static java.util.Set<String> stems(String text) {
        java.util.Set<String> out = new java.util.HashSet<String>();
        for (String w : normalize(text).split(" ")) {
            if (w.length() < 3 || STOP.contains(w)) continue;
            out.add(w.length() > 5 ? w.substring(0, 5) : w);
        }
        return out;
    }

    private static final java.util.regex.Pattern SPINOFF = java.util.regex.Pattern.compile(
            "\\b(dj|doujin|doujinshi|novel|light novel|side story|spin off|anthology|one shot|oneshot|book version|fan ?comic|parody)\\b");

    private static final java.util.regex.Pattern FILLER = java.util.regex.Pattern.compile(
            "((official|manga|manhwa|manhua|webtoon|comic|comics|colored|color|full color|digital|raw|remake|uncensored|tr|turkce|en|english)\\s*)+");

    public static double strict(String want, String got) {
        String a = normalize(want).replaceFirst("^(the|a) ", "");
        String b = normalize(got).replaceFirst("^(the|a) ", "");
        if (a.isEmpty() || b.isEmpty()) return 0;
        if (SPINOFF.matcher(b).find() && !SPINOFF.matcher(a).find()) return 0;
        if (a.equals(b)) return 1;
        if (a.replace(" ", "").equals(b.replace(" ", ""))) return 0.98;
        if (b.startsWith(a + " ") && FILLER.matcher(b.substring(a.length() + 1)).matches()) return 0.95;
        return Math.max(ratio(a, b), ratio(sortedWords(a), sortedWords(b)));
    }

    private static double ratio(String a, String b) {
        return 1.0 - (double) distance(a, b) / Math.max(a.length(), b.length());
    }

    public static double nameSimilarity(String a, String b) {
        return Math.max(similarity(a, b), similarity(sortedWords(a), sortedWords(b)));
    }

    private static String sortedWords(String s) {
        String[] words = normalize(s).split(" ");
        java.util.Arrays.sort(words);
        StringBuilder sb = new StringBuilder();
        for (String w : words) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(w);
        }
        return sb.toString();
    }

    public static String slugTitle(String url) {
        if (url == null) return "";
        String path = url.replaceAll("[?#].*$", "").replaceAll("/+$", "");
        int slash = path.lastIndexOf('/');
        String slug = slash >= 0 ? path.substring(slash + 1) : path;
        slug = slug.replaceAll("\\.html?$", "").replaceAll("-\\d+$", "");
        return slug.replace('-', ' ').replace('_', ' ').trim();
    }
}
