package com.mancat.reader;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class NameGuard {
    private static final Locale TR = Locale.forLanguageTag("tr");
    private static final Pattern TOKEN = Pattern.compile("(?i)Xq(\\d+)(?:([’'])?(\\p{L}+))?");
    private static final Pattern CJK = Pattern.compile("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]");
    private static final Pattern LATIN = Pattern.compile("\\p{IsLatin}");
    private static final Pattern GEN = Pattern.compile("^n?[ıiuü]n");
    private static final Pattern ABL = Pattern.compile("^[dt][ae]n");
    private static final Pattern LOC = Pattern.compile("^[dt][ae]");
    private static final Pattern PLU = Pattern.compile("^l[ae]r");
    private static final Pattern INS = Pattern.compile("^y?l[ae]");
    private static final Pattern ACC = Pattern.compile("^y?[ıiuü]");
    private static final Pattern DAT = Pattern.compile("^y?[ae]");
    private static final Pattern OWN = Pattern.compile("^[ıiuü]m(.*)$");
    private static final Pattern MY = Pattern.compile("(?i)\\b(my|our)\\s+$");

    private final Map<String, String> names;
    private final Pattern find;

    private NameGuard(Map<String, String> names) {
        this.names = names;
        List<String> keys = new ArrayList<>(names.keySet());
        keys.sort((a, b) -> b.length() - a.length());
        StringBuilder b = new StringBuilder();
        for (String k : keys) {
            if (b.length() > 0) b.append('|');
            if (CJK.matcher(k).find()) b.append(Pattern.quote(k));
            else b.append("(?<![\\p{L}\\p{N}])").append(Pattern.quote(k)).append("(?![\\p{L}\\p{N}])(?!['’][tT](?!\\p{L}))");
        }
        find = keys.isEmpty() ? null : Pattern.compile(b.toString());
    }

    public static NameGuard of(List<String[]> cast) {
        Map<String, String> names = new LinkedHashMap<>();
        Set<String> clash = new HashSet<>();
        for (String[] c : cast) {
            String latin = c[0] == null ? "" : c[0].trim();
            String nat = c.length > 1 && c[1] != null ? c[1].trim() : "";
            if (!LATIN.matcher(latin).find()) continue;
            String[] lp = latin.split("\\s+");
            for (String p : lp) Words.keep(p);
            put(names, clash, latin, latin);
            if (lp.length > 1) for (String p : lp) if (letters(p) >= 3) put(names, clash, p, p);
            if (!CJK.matcher(nat).find()) continue;
            String[] np = nat.split("[\\s・·]+");
            String joined = String.join("", np);
            if (cjk(joined) >= 2) {
                put(names, clash, joined, latin);
                if (!joined.equals(nat)) put(names, clash, nat, latin);
            }
            if (np.length == 2 && lp.length == 2) {
                if (cjk(np[0]) >= 2) put(names, clash, np[0], lp[1]);
                if (cjk(np[1]) >= 2) put(names, clash, np[1], lp[0]);
            }
        }
        for (String k : clash) names.remove(k);
        Map<String, String> all = new LinkedHashMap<>(names);
        for (Map.Entry<String, String> e : names.entrySet()) {
            String up = e.getKey().toUpperCase(Locale.ROOT);
            if (!CJK.matcher(up).find() && !all.containsKey(up)) all.put(up, e.getValue().toUpperCase(Locale.ROOT));
        }
        return new NameGuard(all);
    }

    private static void put(Map<String, String> names, Set<String> clash, String key, String value) {
        String was = names.get(key);
        if (was != null && !was.equals(value)) clash.add(key);
        else names.put(key, value);
    }

    private static int letters(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (Character.isLetter(s.charAt(i))) n++;
        return n;
    }

    private static int cjk(String s) {
        int n = 0;
        Matcher m = CJK.matcher(s);
        while (m.find()) n++;
        return n;
    }

    public boolean isEmpty() {
        return find == null;
    }

    public Masked mask(String text) {
        Masked out = new Masked();
        if (find == null || text == null) {
            out.text = text;
            return out;
        }
        Map<String, String> tokens = new HashMap<>();
        Matcher m = find.matcher(text);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            String show = names.get(m.group());
            String token = tokens.get(show);
            if (token == null) {
                token = "Xq" + (tokens.size() + 1);
                tokens.put(show, token);
                out.show.put(token.toLowerCase(Locale.ROOT), show);
            }
            if (MY.matcher(text.substring(Math.max(0, m.start() - 8), m.start())).find()) out.owned.add(token.toLowerCase(Locale.ROOT));
            m.appendReplacement(b, token);
        }
        m.appendTail(b);
        out.text = b.toString();
        return out;
    }

    public static final class Masked {
        public String text;
        final Map<String, String> show = new HashMap<>();
        final Set<String> owned = new HashSet<>();

        public boolean any() {
            return !show.isEmpty();
        }

        public boolean kept(String out) {
            if (out == null) return show.isEmpty();
            Set<String> seen = new HashSet<>();
            Matcher m = TOKEN.matcher(out);
            while (m.find()) seen.add("xq" + m.group(1));
            return seen.equals(show.keySet());
        }

        public String unmask(String out, String lang) {
            if (out == null || show.isEmpty()) return out;
            boolean tr = lang != null && lang.startsWith("tr");
            Matcher m = TOKEN.matcher(out);
            StringBuffer b = new StringBuffer();
            while (m.find()) {
                String name = show.get("xq" + m.group(1));
                if (name == null) continue;
                String apos = m.group(2);
                String tail = m.group(3);
                String v;
                String own = tail != null && tr && owned.contains("xq" + m.group(1)) ? possessive(name, tail) : null;
                if (tail == null) v = name;
                else if (own != null) v = name + (apos == null ? "'" : apos) + own;
                else if (tr) v = name + (apos == null ? "'" : apos) + attach(name, tail);
                else v = name + (apos == null ? "" : apos) + tail;
                m.appendReplacement(b, Matcher.quoteReplacement(v));
            }
            m.appendTail(b);
            return b.toString();
        }
    }

    static String possessive(String name, String suffix) {
        Matcher m = OWN.matcher(suffix.toLowerCase(TR));
        if (!m.matches()) return null;
        boolean upper = !suffix.equals(suffix.toLowerCase(TR)) && suffix.equals(suffix.toUpperCase(TR));
        String n = name.toLowerCase(Locale.ROOT);
        char v = lastVowel(n);
        boolean back = "aıou".indexOf(v) >= 0;
        boolean round = "ouöü".indexOf(v) >= 0;
        char i4 = back ? (round ? 'u' : 'ı') : (round ? 'ü' : 'i');
        String stem = (vowel(lastLetter(n)) ? "" : String.valueOf(i4)) + "m";
        String rest = m.group(1);
        String out = rest.isEmpty() ? stem : stem + attach(name + stem, rest).toLowerCase(TR);
        return upper ? out.toUpperCase(TR) : out;
    }

    static String attach(String name, String suffix) {
        String low = suffix.toLowerCase(TR);
        boolean upper = !suffix.equals(low) && suffix.equals(suffix.toUpperCase(TR));
        String n = name.toLowerCase(Locale.ROOT);
        char last = lastLetter(n);
        char v = lastVowel(n);
        boolean open = vowel(last) || (last == 'y' && n.length() > 1 && !vowel(n.charAt(n.length() - 2)));
        boolean hard = "çfhkpsştx".indexOf(last) >= 0;
        boolean back = "aıou".indexOf(v) >= 0;
        boolean round = "ouöü".indexOf(v) >= 0;
        char a = back ? 'a' : 'e';
        char i4 = back ? (round ? 'u' : 'ı') : (round ? 'ü' : 'i');
        String head = null;
        int used = 0;
        Matcher m;
        if ((m = GEN.matcher(low)).find()) head = (open ? "n" : "") + i4 + "n";
        else if ((m = ABL.matcher(low)).find()) head = (hard ? "t" : "d") + a + "n";
        else if ((m = LOC.matcher(low)).find()) head = (hard ? "t" : "d") + String.valueOf(a);
        else if ((m = PLU.matcher(low)).find()) head = "l" + a + "r";
        else if ((m = INS.matcher(low)).find()) head = (open ? "y" : "") + "l" + a;
        else if ((m = ACC.matcher(low)).find()) head = (open ? "y" : "") + i4;
        else if ((m = DAT.matcher(low)).find()) head = (open ? "y" : "") + a;
        if (head != null) used = m.end();
        else head = "";
        String rest = low.substring(used);
        char pv = head.isEmpty() ? v : lastVowel(head);
        char pc = head.isEmpty() ? (open ? 'a' : last) : head.charAt(head.length() - 1);
        StringBuilder b = new StringBuilder(head);
        for (int k = 0; k < rest.length(); k++) {
            char c = rest.charAt(k);
            if (k == 0 && (c == 'd' || c == 't')) c = "çfhkpsştx".indexOf(pc) >= 0 ? 't' : 'd';
            else if (c == 'a' || c == 'e') {
                c = "aıou".indexOf(pv) >= 0 ? 'a' : 'e';
                pv = c;
            } else if ("ıiuü".indexOf(c) >= 0) {
                if (!(c == 'i' && pc == 'k')) {
                    boolean bk = "aıou".indexOf(pv) >= 0;
                    boolean rd = "ouöü".indexOf(pv) >= 0;
                    c = bk ? (rd ? 'u' : 'ı') : (rd ? 'ü' : 'i');
                }
                pv = c;
            } else if (c == 'o' || c == 'ö') pv = c;
            b.append(c);
            pc = c;
        }
        String out = b.toString();
        return upper ? out.toUpperCase(TR) : out;
    }

    private static char plainVowel(char c) {
        switch (c) {
            case 'ä': return 'e';
            case 'à': case 'á': case 'â': case 'ā': return 'a';
            case 'è': case 'é': case 'ê': case 'ë': case 'ē': return 'e';
            case 'ì': case 'í': case 'î': case 'ï': case 'ī': return 'i';
            case 'ò': case 'ó': case 'ô': case 'ō': return 'o';
            case 'ù': case 'ú': case 'û': case 'ū': return 'u';
            default: return c;
        }
    }

    private static boolean vowel(char c) {
        return "aeıioöuü".indexOf(plainVowel(c)) >= 0;
    }

    private static char lastLetter(String s) {
        for (int i = s.length() - 1; i >= 0; i--) if (Character.isLetter(s.charAt(i))) return plainVowel(s.charAt(i));
        return 'a';
    }

    private static char lastVowel(String s) {
        for (int i = s.length() - 1; i >= 0; i--) {
            char c = plainVowel(s.charAt(i));
            if ("aeıioöuü".indexOf(c) >= 0) return c;
            if (c == 'y' && i == s.length() - 1 && i > 0 && !vowel(s.charAt(i - 1))) return 'i';
        }
        return 'e';
    }
}
