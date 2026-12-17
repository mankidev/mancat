package com.mancat.reader;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

public final class Words {

    private static final String[][] SWAP = {
            {"o", "dqg"}, {"d", "ob"}, {"q", "o"}, {"i", "lt"}, {"l", "i"}, {"r", "tn"}, {"t", "r"},
            {"c", "ge"}, {"g", "cs"}, {"u", "v"}, {"v", "u"}, {"e", "cfgr"}, {"f", "e"}, {"n", "hr"}, {"h", "n"},
            {"s", "g"}, {"b", "d"}, {"k", "r"}, {"p", "rf"}, {"m", "n"}, {"w", "n"}};

    private static final String[] DIGIT = {"oqd", "ilt", "z", "be", "a", "s", "gbs", "t", "bsg", "gq"};

    private static volatile Map<String, Integer> rank;
    private static boolean failed;

    private Words() {
    }

    private static Map<String, Integer> rank() {
        Map<String, Integer> r = rank;
        if (r != null || failed) return r;
        synchronized (Words.class) {
            if (rank != null || failed) return rank;
            try {
                Map<String, Integer> m = new HashMap<>(140000);
                int level = 0;
                try (BufferedReader in = new BufferedReader(new InputStreamReader(new GZIPInputStream(
                        com.mancat.app.App.get().getAssets().open("words.gz")), "UTF-8"))) {
                    String line;
                    while ((line = in.readLine()) != null) {
                        if (line.startsWith("#")) level = Integer.parseInt(line.substring(1));
                        else if (!line.isEmpty()) m.put(line, level);
                    }
                }
                rank = m;
            } catch (Exception e) {
                failed = true;
            }
            return rank;
        }
    }

    private static final java.util.Set<String> EXTRA = new java.util.HashSet<>(java.util.Arrays.asList(
            "cum", "cums", "cumming", "cummed", "senpai", "kouhai", "sensei", "kun", "chan", "sama", "san", "onee", "onii",
            "nee", "nii", "ara", "rom", "roms", "cosplay", "cosplays", "cosplayer", "dildo", "oppai", "hentai", "doujin",
            "baka", "pre", "precum", "creampie", "ahegao", "lewd", "bitch", "slut", "boobs", "tits", "pussy", "dick"));

    private static final java.util.Map<String, String> SHORT = new java.util.HashMap<>();
    private static final java.util.Map<String, String> SLANG = new java.util.HashMap<>();

    static {
        SHORT.put("ive", "i've");
        SHORT.put("im", "i'm");
        SHORT.put("ill", null);
        SHORT.put("youre", "you're");
        SHORT.put("theyre", "they're");
        SHORT.put("were", null);
        String[] slang = {"mighta", "might have", "woulda", "would have", "coulda", "could have", "shoulda", "should have",
                "musta", "must have", "wont", "won't", "cant", "can't", "tll", "i'll", "lll", "i'll", "lesh", "let's",
                "lotta", "lot of", "buncha", "bunch of", "outta", "out of", "kinda", "kind of", "sorta", "sort of",
                "lemme", "let me", "gimme", "give me", "dunno", "don't know", "sec", "second", "secs", "seconds", "jst", "just"};
        for (int i = 0; i < slang.length; i += 2) SLANG.put(slang[i], slang[i + 1]);
    }

    private static final java.util.Set<String> STEMS = new java.util.HashSet<>(java.util.Arrays.asList(
            "so", "am", "if", "as", "do", "did", "can", "and", "but", "then", "when", "could", "would", "should", "what", "was"));
    private static final java.util.Set<String> A_STEMS = new java.util.HashSet<>(java.util.Arrays.asList(
            "is", "was", "its", "what", "such", "have", "has", "had", "be", "for", "as", "not", "of", "in", "at", "with", "like",
            "got", "get", "make", "take", "want", "need", "just", "quite", "only", "into", "from", "it", "there", "that"));
    private static final java.util.regex.Pattern BULLET = java.util.regex.Pattern.compile("^\\s*[o•·∙]\\s+(?=[A-Z][A-Z' ])");
    private static final java.util.regex.Pattern IG = java.util.regex.Pattern.compile("(?<=[A-Z]{2} )IG(?= [A-Z])");
    private static final java.util.regex.Pattern HT = java.util.regex.Pattern.compile("(?<=[A-Z] )HT(?=[.!?,]|$)");
    private static final java.util.regex.Pattern ONE_S = java.util.regex.Pattern.compile("(?<=[A-Za-z]{2}[,]? )1([ST])(?![A-Za-z0-9])");
    private static final java.util.Set<String> STATE = new java.util.HashSet<>(java.util.Arrays.asList(
            "is", "am", "are", "was", "were", "be", "been", "being", "get", "got", "getting", "feel", "feels", "felt", "feeling",
            "look", "looks", "looked", "seem", "seems", "seemed", "so", "very", "too", "an", "fall", "fell", "falls", "become", "became",
            "mentally", "terminally", "critically", "seriously", "he's", "she's", "i'm", "you're", "they're", "we're", "it's", "not"));
    private static final java.util.Set<String> GRUNT = new java.util.HashSet<>(java.util.Arrays.asList(
            "uh", "um", "ah", "oh", "hm", "mm", "hmm", "huh", "eh"));
    private static final java.util.regex.Pattern ILL = java.util.regex.Pattern.compile("(?<![A-Za-z'])(ILL|Ill)(?=\\s+[A-Za-z])");
    private static final java.util.regex.Pattern HM = java.util.regex.Pattern.compile("(?<![A-Za-z'])(HM|Hm)(?=[\\s,.!?…]|$)");
    private static final java.util.regex.Pattern LAST = java.util.regex.Pattern.compile("([A-Za-z']+)[^A-Za-z']*$");
    private static final java.util.regex.Pattern SLASH_WORD = java.util.regex.Pattern.compile("(?<![A-Za-z/])([A-Za-z]*)/([A-Za-z]+)");
    private static final java.util.regex.Pattern OPEN_C = java.util.regex.Pattern.compile("\\(([A-Za-z]{2,})(?![^()]*\\))");
    private static final java.util.regex.Pattern SLASH_I = java.util.regex.Pattern.compile("(?<![A-Za-z])([A-Z])/(?=[A-Z]{2})");
    private static final java.util.Set<String> COUNTED = new java.util.HashSet<>(java.util.Arrays.asList(
            "year", "years", "day", "days", "week", "weeks", "month", "months", "hour", "hours", "minute", "minutes", "second",
            "seconds", "time", "times", "more", "point", "points", "shot", "step", "last", "person", "people", "man", "men", "on"));
    private static final java.util.regex.Pattern IS_IT = java.util.regex.Pattern.compile("(?:^|(?<=[.!?…] ))(?:15|1S) ?(?=(?:IT|THIS|THAT|THERE|HE|SHE|EVERYTHING|EVERYONE|ANYONE|ANYTHING|SOMETHING|SOMEONE)(?![A-Za-z]))");
    private static final java.util.regex.Pattern NUM_WORD = java.util.regex.Pattern.compile("([0-9]+)([A-Za-z]{2,})");
    private static final java.util.regex.Pattern GONG = java.util.regex.Pattern.compile("(?<![A-Za-z'])(GONG|Gong|gong)(?=\\s+(?:TO|to|To)\\b)");
    private static final java.util.regex.Pattern WORD_NUM = java.util.regex.Pattern.compile("([A-Za-z]{2,}?)([0-9]{2,})");
    private static final java.util.regex.Pattern LOWER_WORD = java.util.regex.Pattern.compile("(?<![A-Za-z'’])[a-z]{3,}(?![A-Za-z])(?!['’][tT](?![A-Za-z]))");

    private static String previous(String text, int at) {
        java.util.regex.Matcher m = LAST.matcher(text.substring(0, at));
        return m.find() ? m.group(1).toLowerCase(Locale.ENGLISH) : null;
    }

    private static String spoken(String text) {
        StringBuilder out = new StringBuilder();
        java.util.regex.Matcher m = ILL.matcher(text);
        int at = 0;
        while (m.find()) {
            String prev = previous(text, m.start());
            if (prev != null && STATE.contains(prev)) continue;
            out.append(text, at, m.start()).append(m.group(1).equals("ILL") ? "I'LL" : "I'll");
            at = m.end();
        }
        text = out.append(text.substring(at)).toString();
        out = new StringBuilder();
        m = HM.matcher(text);
        at = 0;
        while (m.find()) {
            String prev = previous(text, m.start());
            if (prev == null || prev.length() < 2 || GRUNT.contains(prev)) continue;
            String gap = text.substring(0, m.start());
            if (!gap.endsWith(" ") || gap.trim().matches(".*[.!?…]$")) continue;
            out.append(text, at, m.start()).append(m.group(1).equals("HM") ? "HIM" : "Him");
            at = m.end();
        }
        text = out.append(text.substring(at)).toString();
        text = ONE_S.matcher(text).replaceAll("I$1");
        text = IG.matcher(text).replaceAll("IS");
        text = HT.matcher(text).replaceAll("HIT");
        m = GONG.matcher(text);
        out = new StringBuilder();
        at = 0;
        while (m.find()) {
            String g = m.group(1);
            out.append(text, at, m.start()).append(g.equals("GONG") ? "GOING" : g.charAt(0) == 'G' ? "Going" : "going");
            at = m.end();
        }
        return out.append(text.substring(at)).toString();
    }

    private static boolean typo(Map<String, Integer> r, String low) {
        for (int i = 0; i < low.length(); i++) {
            String del = low.substring(0, i) + low.substring(i + 1);
            if (del.length() >= 3 && common(r, del) && r.get(del) <= 20) return true;
            for (char c = 'a'; c <= 'z'; c++) {
                if (c == low.charAt(i)) continue;
                String sub = low.substring(0, i) + c + low.substring(i + 1);
                Integer lv = r.get(sub);
                if (lv != null && lv <= 20) return true;
            }
        }
        for (int i = 0; i <= low.length(); i++) for (char c = 'a'; c <= 'z'; c++) {
            Integer lv = r.get(low.substring(0, i) + c + low.substring(i));
            if (lv != null && lv <= 20) return true;
        }
        return false;
    }

    static boolean acronym(String up) {
        Map<String, Integer> r = rank();
        if (r == null || up.length() < 2 || up.length() > 4 || !up.equals(up.toUpperCase(Locale.ENGLISH))) return false;
        String low = up.toLowerCase(Locale.ENGLISH);
        if (has(r, low) || foreign(low) || SLANG.containsKey(low) || SHORT.containsKey(low)) return false;
        int vowels = 0;
        for (int i = 0; i < low.length(); i++) {
            char c = low.charAt(i);
            if (!Character.isLetter(c)) return false;
            if ("aeiou".indexOf(c) >= 0) vowels++;
            if (low.indexOf(c) != i) return false;
        }
        return vowels <= 1;
    }

    private static String misread(Map<String, Integer> r, String text) {
        StringBuilder out = new StringBuilder();
        java.util.regex.Matcher m = SLASH_WORD.matcher(text);
        int at = 0;
        while (m.find()) {
            String a = m.group(1);
            String b = m.group(2);
            boolean up = Character.isUpperCase(b.charAt(0)) && (a.isEmpty() || Character.isUpperCase(a.charAt(a.length() - 1)));
            String whole = a + (up ? "I" : "i") + b;
            if (!has(r, whole.toLowerCase(Locale.ENGLISH))) continue;
            if (Trace.active()) Trace.log("  letter fix: %s -> %s", m.group(), whole);
            out.append(text, at, m.start()).append(whole);
            at = m.end();
        }
        text = out.append(text.substring(at)).toString();
        out = new StringBuilder();
        m = OPEN_C.matcher(text);
        at = 0;
        while (m.find()) {
            String b = m.group(1);
            String whole = (Character.isUpperCase(b.charAt(0)) ? "C" : "c") + b;
            if (!has(r, whole.toLowerCase(Locale.ENGLISH))) continue;
            if (Trace.active()) Trace.log("  letter fix: %s -> %s", m.group(), whole);
            out.append(text, at, m.start()).append(whole);
            at = m.end();
        }
        return out.append(text.substring(at)).toString();
    }

    static String bareLetters(String text) {
        String n = java.text.Normalizer.normalize(text.replace('ı', 'i'), java.text.Normalizer.Form.NFD);
        return java.text.Normalizer.normalize(n.replaceAll("(?<=[A-Za-z])\\p{M}+", ""), java.text.Normalizer.Form.NFC);
    }

    static String names(String text) {
        Map<String, Integer> r = rank();
        if (r == null) return text;
        StringBuffer out = new StringBuffer();
        java.util.regex.Matcher m = LOWER_WORD.matcher(text);
        while (m.find()) {
            String w = m.group();
            boolean name = KEEP.contains(w) || !r.containsKey(w) && !EXTRA.contains(w) && foreign(w) && !typo(r, w);
            m.appendReplacement(out, name ? Character.toUpperCase(w.charAt(0)) + w.substring(1) : w);
        }
        m.appendTail(out);
        return out.toString();
    }

    private static final java.util.Set<String> KEEP = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.regex.Pattern UNIT = java.util.regex.Pattern.compile(
            "(?i)\\d{3,}\\p{L}*|\\d+(?:st|nd|rd|th|s|k|m|g|kg|km|cm|mm|x|h|p|am|pm|hp|mp|lv|v)");

    private static final java.util.regex.Pattern ROMAJI = java.util.regex.Pattern.compile(
            "(?:(?:kk|ss|tt|pp|tch)?(?:sh|ch|ts|[kgsztdnhbpmrwfj]y?|y)?[aeiou]|n(?![aeiouy]))+");
    private static final java.util.regex.Pattern HANGUL = java.util.regex.Pattern.compile(
            "(?:(?:kk|tt|pp|ss|jj|ch|[gkndtrlmbpsjh])?(?:yeo|yae|wae|ae|eo|eu|oe|ui|ya|ye|yo|yu|wa|we|wo|wi|oo|ee|[aeiou])(?:ng|[nklmpt](?![aeiouwy]))?)+");

    static boolean foreign(String low) {
        return low.length() >= 3 && (ROMAJI.matcher(low).matches() || HANGUL.matcher(low).matches());
    }

    static void keep(String word) {
        if (word != null && word.length() >= 3) KEEP.add(word.toLowerCase(Locale.ENGLISH));
    }

    private static boolean has(Map<String, Integer> r, String low) {
        return r.containsKey(low) || EXTRA.contains(low) || KEEP.contains(low);
    }

    public static boolean known(String word) {
        Map<String, Integer> r = rank();
        return r != null && has(r, word.toLowerCase(Locale.ENGLISH));
    }

    private static final java.util.regex.Pattern BROKEN = java.util.regex.Pattern.compile("([A-Za-z]+)-\\s+([A-Za-z]+)");
    private static final java.util.regex.Pattern SPLIT = java.util.regex.Pattern.compile("([A-Za-z]+) ([A-Za-z]+)");

    static String join(Map<String, Integer> r, String text) {
        StringBuilder out = new StringBuilder();
        java.util.regex.Matcher m = BROKEN.matcher(text);
        int at = 0;
        while (m.find()) {
            String whole = m.group(1) + m.group(2);
            String lw = whole.toLowerCase(Locale.ENGLISH);
            if (!has(r, lw) && !r.containsKey(lw + "g") && !(foreign(lw) && m.group(2).length() >= 2)) continue;
            out.append(text, at, m.start()).append(whole);
            at = m.end();
        }
        text = out.append(text.substring(at)).toString();
        out = new StringBuilder();
        m = SPLIT.matcher(text);
        at = 0;
        int from = 0;
        while (from < text.length() && m.find(from)) {
            String a = m.group(1).toLowerCase(Locale.ENGLISH);
            String b = m.group(2).toLowerCase(Locale.ENGLISH);
            String whole = null;
            if (a.length() >= 2 && b.length() >= 2 && (!has(r, a) || !has(r, b))) {
                boolean suffix = b.equals("re") || b.equals("ve");
                if (!suffix && has(r, a + b)) whole = m.group(1) + m.group(2);
                else if (r.containsKey(a + "'" + b)) whole = m.group(1) + "'" + m.group(2);
                else {
                    String c = contracted(r, a + b);
                    if (c != null) whole = shape(m.group(1) + m.group(2), c);
                }
            }
            if (whole != null) {
                out.append(text, at, m.start()).append(whole);
                at = m.end();
                from = m.end();
            } else {
                from = m.start(2);
            }
        }
        return out.append(text.substring(at)).toString();
    }

    private static String contracted(Map<String, Integer> r, String low) {
        if (low.length() < 4) return null;
        for (int i = low.length() - 1; i >= 1; i--) {
            String c = low.substring(0, i) + "'" + low.substring(i);
            if (r.containsKey(c)) return c;
        }
        return null;
    }

    public static String fix(String text) {
        Map<String, Integer> r = rank();
        if (r == null) return text;
        text = text.replace('\u018F', '?').replace('\u0259', '?')
                .replaceAll("\\|(?=[A-Za-z])", "").replaceAll("\\|(?= )", "I");
        text = bareLetters(text);
        text = BULLET.matcher(text).replaceFirst("");
        text = misread(r, text);
        text = SLASH_I.matcher(text).replaceAll("$1I");
        text = IS_IT.matcher(text).replaceAll("IS ");
        String said = spoken(text);
        if (!said.equals(text) && Trace.active()) Trace.log("  speech fix: %s -> %s", text, said);
        text = said;
        String before = text;
        text = join(r, text);
        if (!text.equals(before) && Trace.active()) Trace.log("  line break join: %s -> %s", before, text);
        StringBuilder out = new StringBuilder();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[A-Za-z0-9]+(?:'[A-Za-z]+)?").matcher(text);
        int at = 0;
        while (m.find()) {
            out.append(text, at, m.start());
            String w = m.group();
            boolean num = false;
            boolean let = false;
            for (int i = 0; i < w.length(); i++) {
                if (Character.isDigit(w.charAt(i))) num = true;
                else if (Character.isLetter(w.charAt(i))) let = true;
            }
            boolean linked = w.length() >= 3 && (m.end() + 1 < text.length() && text.charAt(m.end()) == '-' && Character.isLetter(text.charAt(m.end() + 1))
                    || m.start() >= 2 && text.charAt(m.start() - 1) == '-' && Character.isLetter(text.charAt(m.start() - 2)));
            String f = !let || linked && !num ? null : num ? digits(r, w) : word(r, w);
            if (!num && w.length() >= 4 && w.endsWith("I") && w.equals(w.toUpperCase(Locale.ENGLISH)) && !has(r, w.toLowerCase(Locale.ENGLISH)) && has(r, w.substring(0, w.length() - 1).toLowerCase(Locale.ENGLISH))
                    && m.end() + 1 < text.length() && text.charAt(m.end()) == ' ' && Character.isLetter(text.charAt(m.end() + 1)))
                f = w.substring(0, w.length() - 1) + " I";
            if (f != null && !f.equalsIgnoreCase(w) && Trace.active()) Trace.log("  dictionary fix: %s -> %s", w, f);
            out.append(f == null ? w : f);
            at = m.end();
            boolean ing = f != null && f.length() == w.length() + 1 && f.toLowerCase(Locale.ENGLISH).equals(w.toLowerCase(Locale.ENGLISH) + "g");
            if (ing && at < text.length() && (text.charAt(at) == '\'' || text.charAt(at) == '’')) at++;
        }
        out.append(text.substring(at));
        return out.toString();
    }

    private static String word(Map<String, Integer> r, String w) {
        String low = w.toLowerCase(Locale.ENGLISH);
        if (SLANG.containsKey(low)) return shape(w, SLANG.get(low));
        if (low.length() >= 3 && low.length() <= 6 && low.endsWith("i") && STEMS.contains(low.substring(0, low.length() - 1))
                && (!r.containsKey(low) || r.get(low) > 20)) return shape(w, low.substring(0, low.length() - 1) + " I");
        if (low.length() >= 3 && low.endsWith("a") && A_STEMS.contains(low.substring(0, low.length() - 1))
                && (!r.containsKey(low) || r.get(low) > 20)) return shape(w, low.substring(0, low.length() - 1) + " a");
        int ap = low.indexOf('\'');
        if (ap > 0 && low.length() >= 4 && !has(r, low)) {
            char[] cs = low.toCharArray();
            for (int i = Math.max(0, ap - 1); i < cs.length; i++) {
                if (i == ap) continue;
                char o = cs[i];
                for (String[] sw : SWAP) {
                    if (sw[0].charAt(0) != o) continue;
                    for (int k = 0; k < sw[1].length(); k++) {
                        cs[i] = sw[1].charAt(k);
                        String c = new String(cs);
                        if (r.containsKey(c)) return shape(w, c);
                    }
                }
                cs[i] = o;
            }
        }
        if (low.length() < 2 || has(r, low) || low.indexOf('\'') >= 0) return null;
        if (low.length() >= 4 && low.endsWith("in") && r.containsKey(low + "g")) return shape(w, low + "g");
        if (low.length() >= 4 && low.charAt(0) == 'i' && common(r, low.substring(1)) && r.get(low.substring(1)) <= 10) return shape(w, "I " + low.substring(1));
        if (SHORT.containsKey(low)) return SHORT.get(low) == null ? null : shape(w, SHORT.get(low));
        String apos = contracted(r, low);
        if (apos != null) return shape(w, apos);
        if (low.length() < 3) return null;
        if (low.length() == 3) {
            for (String c : new String[]{low.substring(0, 2) + (low.charAt(2) == 'g' ? 'e' : low.charAt(2)), low.replace('v', 'u'), low.substring(0, 2) + (low.charAt(2) == 'o' ? 'd' : low.charAt(2)),
                    low.substring(0, 2) + (low.charAt(2) == 'e' ? 'g' : low.charAt(2)), low.replace('b', 'd')}) {
                Integer lv = r.get(c);
                if (!c.equals(low) && lv != null && lv <= 10) return shape(w, c);
            }
            Integer lv = r.get("l" + low);
            if (lv != null && lv <= 10) return shape(w, "l" + low);
            lv = r.get(low + low.charAt(2));
            if (lv != null && lv <= 10) return shape(w, low + low.charAt(2));
            return null;
        }
        List<String> cands = new ArrayList<>();
        List<Integer> cost = new ArrayList<>();
        int upper = 0;
        for (int i = 0; i < w.length(); i++) if (Character.isUpperCase(w.charAt(i))) upper++;
        char last = low.charAt(low.length() - 1);
        String stem = low.substring(0, low.length() - 1);
        boolean foreign = foreign(low);
        if (upper * 2 > w.length() && Character.isUpperCase(w.charAt(w.length() - 1)) && (foreign ? common(r, stem) && r.get(stem) <= 20 : has(r, stem))) {
            if (last == 'p') add(cands, cost, stem + "?", 0);
            if (last == 'l' || last == 'i') add(cands, cost, stem + "!", 0);
        }
        if (foreign && cands.isEmpty() && low.length() >= 4) {
            String only = null;
            int found = 0;
            for (int i = 1; i < low.length(); i++) for (char x = 'a'; x <= 'z'; x++) {
                String c = low.substring(0, i) + x + low.substring(i);
                Integer lv = r.get(c);
                if (lv != null && lv <= 10 && !c.equals(only)) {
                    only = c;
                    found++;
                }
            }
            if (found == 1) return shape(w, only);
        }
        if (foreign) {
            if (cands.isEmpty()) return null;
            return shape(w, cands.get(0));
        }
        int subs = low.length() >= 5 ? 2 : 1;
        swaps(r, low.toCharArray(), 0, subs, 0, cands, cost);
        if (low.length() >= 4) {
            for (int i = 0; i <= low.length(); i++) {
                for (char x : new char[]{'i', 'l', 'r', 't'}) {
                    String c = low.substring(0, i) + x + low.substring(i);
                    if (r.containsKey(c)) add(cands, cost, c, 1);
                }
            }
            if (r.containsKey("g" + low)) add(cands, cost, "g" + low, 1);
            for (int i = 1; i < low.length(); i++) {
                String c = low.substring(0, i) + "ll" + low.substring(i);
                if (r.containsKey(c)) add(cands, cost, c, 2);
            }
            for (int i = 1; i < low.length(); i++) {
                String a = low.substring(0, i);
                String b = low.substring(i);
                if (b.startsWith("'") || a.endsWith("'")) continue;
                boolean okA = a.length() >= 3 ? common(r, a) : a.equals("a") || a.equals("i");
                boolean okB = b.length() >= 3 ? common(r, b) : b.equals("a") || b.equals("i");
                if (okA && okB && Math.max(a.length(), b.length()) >= 4) add(cands, cost, a + " " + b, 1);
            }
        }
        if (low.length() >= 5) {
            for (int i = 0; i < low.length(); i++) {
                if (i == 0 && "clijtf'".indexOf(low.charAt(0)) < 0) continue;
                String c = low.substring(0, i) + low.substring(i + 1);
                if (r.containsKey(c)) add(cands, cost, c, 2);
            }
        }
        String best = null;
        int bestScore = Integer.MAX_VALUE;
        boolean tie = false;
        for (int i = 0; i < cands.size(); i++) {
            int score = level(r, cands.get(i)) * 4 + (cost.get(i) == 0 ? 20 : cost.get(i) * 15);
            if (score < bestScore) {
                bestScore = score;
                best = cands.get(i);
                tie = false;
            } else if (score == bestScore && !cands.get(i).equals(best)) {
                tie = true;
            }
        }
        if (best == null || tie) return null;
        if (best.indexOf(' ') > 0) {
            StringBuilder sb = new StringBuilder();
            for (String part : best.split(" ")) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(SLANG.getOrDefault(part, part));
            }
            best = sb.toString();
        }
        return shape(w, best);
    }

    private static boolean numberish(String w) {
        int d = 0;
        int l = 0;
        for (int i = 0; i < w.length(); i++) {
            char c = w.charAt(i);
            if (Character.isDigit(c)) d++;
            else if ("OoIlSsBZ".indexOf(c) >= 0) l++;
            else if (Character.isLetter(c)) return false;
        }
        return d > l;
    }

    private static String digits(Map<String, Integer> r, String w) {
        if (UNIT.matcher(w).matches() || numberish(w)) return null;
        if (w.length() >= 4 && w.replaceAll("[^0-9]", "").length() == 1) {
            List<Integer> one = new ArrayList<>();
            String lw = w.toLowerCase(Locale.ENGLISH);
            for (int i = 0; i < lw.length(); i++) if (Character.isDigit(lw.charAt(i))) one.add(i);
            List<String> cs = new ArrayList<>();
            spell(lw.toCharArray(), one, 0, cs);
            for (String c : cs) if (common(r, c)) return shape(w.replaceAll("[0-9]", "X"), c);
        }
        java.util.regex.Matcher wn = WORD_NUM.matcher(w);
        if (wn.matches() && has(r, wn.group(1).toLowerCase(Locale.ENGLISH))) return wn.group(1) + " " + wn.group(2);
        java.util.regex.Matcher nw = NUM_WORD.matcher(w);
        if (nw.matches() && has(r, nw.group(2).toLowerCase(Locale.ENGLISH))) {
            String word = nw.group(2).toLowerCase(Locale.ENGLISH);
            if (nw.group(1).equals("1") && !COUNTED.contains(word) && common(r, word) && r.get(word) <= 10) return "I " + nw.group(2);
            return nw.group(1) + " " + nw.group(2);
        }
        if (w.matches(".*[0-9]{3,}.*")) return null;
        String low = w.toLowerCase(Locale.ENGLISH);
        List<Integer> at = new ArrayList<>();
        for (int i = 0; i < low.length(); i++) if (Character.isDigit(low.charAt(i))) at.add(i);
        String like = w.replaceAll("[0-9]", "X");
        String plain = old(low);
        if (at.size() <= 3) {
            List<String> combos = new ArrayList<>();
            combos.add(plain);
            spell(low.toCharArray(), at, 0, combos);
            String best = null;
            int bestLevel = Integer.MAX_VALUE;
            for (String c : combos) {
                if (!has(r, c)) continue;
                int lv = r.containsKey(c) ? r.get(c) : 20;
                if (lv < bestLevel) {
                    bestLevel = lv;
                    best = c;
                }
            }
            if (best != null) return shape(like, best);
            for (String c : combos) {
                if (c.matches(".*[0-9].*")) continue;
                String f = word(r, shape(like, c));
                if (f != null) return f;
            }
        }
        int letters = 0;
        for (int i = 0; i < low.length(); i++) if (Character.isLetter(low.charAt(i))) letters++;
        if (letters < 3) return null;
        return shape(like, plain);
    }

    private static String old(String low) {
        String s = low.replaceAll("(?<=\\p{L}{2})6$", "g");
        return s.replace('0', 'o').replace('1', 'i').replace('5', 's').replace('8', 'b');
    }

    private static void spell(char[] w, List<Integer> at, int k, List<String> out) {
        if (k == at.size()) {
            String c = new String(w);
            if (!out.contains(c)) out.add(c);
            return;
        }
        int i = at.get(k);
        char o = w[i];
        for (char x : DIGIT[o - '0'].toCharArray()) {
            w[i] = x;
            spell(w, at, k + 1, out);
        }
        w[i] = o;
    }

    private static boolean common(Map<String, Integer> r, String w) {
        Integer lv = r.get(w);
        return lv != null && lv <= 35;
    }

    private static int level(Map<String, Integer> r, String c) {
        int lv = 0;
        for (String p : c.replaceAll("[!?]$", "").split(" ")) lv = Math.max(lv, r.containsKey(p) ? r.get(p) : EXTRA.contains(p) ? 20 : 10);
        return lv;
    }

    private static void swaps(Map<String, Integer> r, char[] w, int from, int left, int used, List<String> cands, List<Integer> cost) {
        if (used > 0) {
            String c = new String(w);
            if (r.containsKey(c)) add(cands, cost, c, used);
        }
        if (left == 0) return;
        for (int i = from; i < w.length; i++) {
            char o = w[i];
            for (String[] s : SWAP) {
                if (s[0].charAt(0) != o) continue;
                for (int k = 0; k < s[1].length(); k++) {
                    w[i] = s[1].charAt(k);
                    swaps(r, w, i + 1, left - 1, used + 1, cands, cost);
                }
                w[i] = o;
            }
        }
    }

    private static void add(List<String> cands, List<Integer> cost, String c, int n) {
        int at = cands.indexOf(c);
        if (at < 0) {
            cands.add(c);
            cost.add(n);
        } else if (n < cost.get(at)) {
            cost.set(at, n);
        }
    }

    private static String shape(String like, String w) {
        int upper = 0;
        int letters = 0;
        for (int i = 0; i < like.length(); i++) {
            char c = like.charAt(i);
            if (!Character.isLetter(c)) continue;
            letters++;
            if (Character.isUpperCase(c)) upper++;
        }
        if (letters > 1 && upper * 2 > letters) return w.toUpperCase(Locale.ENGLISH);
        if (Character.isUpperCase(like.charAt(0))) return Character.toUpperCase(w.charAt(0)) + w.substring(1);
        return w;
    }
}
