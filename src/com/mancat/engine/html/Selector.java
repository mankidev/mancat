package com.mancat.engine.html;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public final class Selector {
    private static final Map<String, List<Chain>> CACHE = new ConcurrentHashMap<String, List<Chain>>();

    private Selector() {
    }

    public static List<Element> select(String query, Element root) {
        List<Chain> chains = compile(query);
        LinkedHashSet<Element> out = new LinkedHashSet<Element>();
        for (Element el : root.allElements()) {
            for (Chain c : chains) {
                if (c.matches(el)) {
                    out.add(el);
                    break;
                }
            }
        }
        return new ArrayList<Element>(out);
    }

    public static Element selectFirst(String query, Element root) {
        List<Chain> chains = compile(query);
        for (Element el : root.allElements()) {
            for (Chain c : chains) {
                if (c.matches(el)) return el;
            }
        }
        return null;
    }

    public static boolean matches(String query, Element el) {
        for (Chain c : compile(query)) {
            if (c.matches(el)) return true;
        }
        return false;
    }

    static List<Chain> compile(String query) {
        List<Chain> cached = CACHE.get(query);
        if (cached != null) return cached;
        List<Chain> chains = new ArrayList<Chain>();
        for (String part : splitTop(query, ',')) {
            String p = part.trim();
            if (!p.isEmpty()) chains.add(new Chain(p));
        }
        if (chains.isEmpty()) chains.add(new Chain("*"));
        CACHE.put(query, chains);
        return chains;
    }

    static List<String> splitTop(String s, char delim) {
        List<String> out = new ArrayList<String>();
        int depth = 0;
        char quote = 0;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                sb.append(c);
                if (c == quote) quote = 0;
                continue;
            }
            if (c == '"' || c == '\'') {
                quote = c;
                sb.append(c);
                continue;
            }
            if (c == '(' || c == '[') depth++;
            else if (c == ')' || c == ']') depth--;
            if (c == delim && depth == 0) {
                out.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        out.add(sb.toString());
        return out;
    }

    static final class Chain {
        final List<Simple> steps = new ArrayList<Simple>();
        final List<Character> combinators = new ArrayList<Character>();

        Chain(String query) {
            int i = 0;
            char pendingCombinator = 0;
            int n = query.length();
            while (i < n) {
                while (i < n && Character.isWhitespace(query.charAt(i))) {
                    if (!steps.isEmpty() && pendingCombinator == 0) pendingCombinator = ' ';
                    i++;
                }
                if (i >= n) break;
                char c = query.charAt(i);
                if (c == '>' || c == '+' || c == '~') {
                    pendingCombinator = c;
                    i++;
                    continue;
                }
                int start = i;
                int depth = 0;
                char quote = 0;
                while (i < n) {
                    char d = query.charAt(i);
                    if (quote != 0) {
                        if (d == quote) quote = 0;
                        i++;
                        continue;
                    }
                    if (d == '"' || d == '\'') {
                        quote = d;
                        i++;
                        continue;
                    }
                    if (d == '(' || d == '[') depth++;
                    else if (d == ')' || d == ']') depth--;
                    else if (depth == 0 && (Character.isWhitespace(d) || d == '>' || d == '+' || d == '~')) break;
                    i++;
                }
                steps.add(new Simple(query.substring(start, i)));
                combinators.add(steps.size() == 1 ? 0 : pendingCombinator);
                pendingCombinator = 0;
            }
            if (steps.isEmpty()) steps.add(new Simple("*"));
            if (combinators.isEmpty()) combinators.add((char) 0);
        }

        boolean matches(Element el) {
            return matchAt(el, steps.size() - 1);
        }

        private boolean matchAt(Element el, int index) {
            if (el == null || !steps.get(index).matches(el)) return false;
            if (index == 0) return true;
            char comb = combinators.get(index);
            switch (comb) {
                case '>':
                    return matchAt(el.parent(), index - 1);
                case '+':
                    return matchAt(el.previousSibling(), index - 1);
                case '~':
                    for (Element s = el.previousSibling(); s != null; s = s.previousSibling()) {
                        if (matchAt(s, index - 1)) return true;
                    }
                    return false;
                default:
                    for (Element a = el.parent(); a != null; a = a.parent()) {
                        if (matchAt(a, index - 1)) return true;
                    }
                    return false;
            }
        }
    }

    static final class Simple {
        String tag;
        String id;
        final List<String> classes = new ArrayList<String>();
        final List<AttrCond> attrs = new ArrayList<AttrCond>();
        final List<Pseudo> pseudos = new ArrayList<Pseudo>();

        Simple(String s) {
            int i = 0;
            int n = s.length();
            if (i < n && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '*')) {
                int start = i;
                while (i < n && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '*'
                    || s.charAt(i) == '-' || s.charAt(i) == '_' || s.charAt(i) == '|')) i++;
                String t = s.substring(start, i);
                if (!t.equals("*")) tag = t.toLowerCase();
            }
            while (i < n) {
                char c = s.charAt(i);
                if (c == '#') {
                    int start = ++i;
                    while (i < n && isIdentChar(s.charAt(i))) i++;
                    id = s.substring(start, i);
                } else if (c == '.') {
                    int start = ++i;
                    while (i < n && isIdentChar(s.charAt(i))) i++;
                    classes.add(s.substring(start, i));
                } else if (c == '[') {
                    int end = matchingClose(s, i, '[', ']');
                    attrs.add(new AttrCond(s.substring(i + 1, end)));
                    i = end + 1;
                } else if (c == ':') {
                    int start = ++i;
                    while (i < n && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '-')) i++;
                    String name = s.substring(start, i).toLowerCase();
                    String arg = null;
                    if (i < n && s.charAt(i) == '(') {
                        int end = matchingClose(s, i, '(', ')');
                        arg = s.substring(i + 1, end);
                        i = end + 1;
                    }
                    pseudos.add(new Pseudo(name, arg));
                } else {
                    i++;
                }
            }
        }

        boolean matches(Element el) {
            if (tag != null && !tag.equals(el.tagName())) return false;
            if (id != null && !id.equals(el.id())) return false;
            for (String cls : classes) {
                if (!el.hasClass(cls)) return false;
            }
            for (AttrCond a : attrs) {
                if (!a.matches(el)) return false;
            }
            for (Pseudo p : pseudos) {
                if (!p.matches(el)) return false;
            }
            return true;
        }

        private static boolean isIdentChar(char c) {
            return Character.isLetterOrDigit(c) || c == '-' || c == '_';
        }
    }

    static int matchingClose(String s, int open, char oc, char cc) {
        int depth = 0;
        char quote = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
                continue;
            }
            if (c == '"' || c == '\'') {
                quote = c;
                continue;
            }
            if (c == oc) depth++;
            else if (c == cc && --depth == 0) return i;
        }
        return s.length() - 1;
    }

    static final class AttrCond {
        String name;
        String op = "";
        String value = "";
        boolean namePrefix;
        boolean hasValue;

        AttrCond(String body) {
            body = body.trim();
            if (body.startsWith("^")) {
                namePrefix = true;
                name = body.substring(1).trim().toLowerCase();
                return;
            }
            int i = 0;
            while (i < body.length() && "=^$*~!|".indexOf(body.charAt(i)) < 0) i++;
            name = body.substring(0, i).trim().toLowerCase();
            if (i < body.length()) {
                hasValue = true;
                int opStart = i;
                while (i < body.length() && body.charAt(i) != '=') i++;
                op = body.substring(opStart, i);
                String v = i + 1 <= body.length() ? body.substring(Math.min(i + 1, body.length())) : "";
                v = v.trim();
                if (v.length() >= 2 && (v.charAt(0) == '"' || v.charAt(0) == '\'')
                    && v.charAt(v.length() - 1) == v.charAt(0)) {
                    v = v.substring(1, v.length() - 1);
                }
                value = v;
            }
        }

        boolean matches(Element el) {
            if (namePrefix) {
                for (String k : el.attributes().keySet()) {
                    if (k.startsWith(name)) return true;
                }
                return false;
            }
            if (!el.hasAttr(name)) return op.equals("!");
            String actual = el.attr(name);
            if (!hasValue) return true;
            if (op.isEmpty()) return actual.equalsIgnoreCase(value);
            if (op.equals("^")) return actual.toLowerCase().startsWith(value.toLowerCase());
            if (op.equals("$")) return actual.toLowerCase().endsWith(value.toLowerCase());
            if (op.equals("*")) return actual.toLowerCase().contains(value.toLowerCase());
            if (op.equals("!")) return !actual.equalsIgnoreCase(value);
            if (op.equals("~")) return Pattern.compile(value, Pattern.CASE_INSENSITIVE).matcher(actual).find();
            if (op.equals("|")) {
                String a = actual.toLowerCase(), v = value.toLowerCase();
                return a.equals(v) || a.startsWith(v + "-");
            }
            return actual.equalsIgnoreCase(value);
        }
    }

    static final class Pseudo {
        final String name;
        final String arg;

        Pseudo(String name, String arg) {
            this.name = name;
            this.arg = arg == null ? null : arg.trim();
        }

        boolean matches(Element el) {
            if (name.equals("first-child")) return el.previousSibling() == null;
            if (name.equals("last-child")) return el.nextSibling() == null;
            if (name.equals("only-child")) return el.previousSibling() == null && el.nextSibling() == null;
            if (name.equals("root")) return el.parent() == null || el.parent().tagName().equals("#root");
            if (name.equals("empty")) return el.childNodes().isEmpty();
            if (name.equals("not")) return !Selector.matches(arg, el);
            if (name.equals("has")) return !Selector.select(arg, el).isEmpty();
            if (name.equals("contains")) return containsText(el.text(), arg);
            if (name.equals("containsown")) return containsText(el.ownText(), arg);
            if (name.equals("matches")) return regex(arg).matcher(el.text()).find();
            if (name.equals("matchesown")) return regex(arg).matcher(el.ownText()).find();
            if (name.equals("first-of-type")) return typeIndex(el) == 0;
            if (name.equals("last-of-type")) return lastOfType(el);
            if (name.equals("nth-of-type")) return nth(arg, typeIndex(el) + 1);
            if (name.equals("nth-child")) return nth(arg, index(el) + 1);
            if (name.equals("nth-last-child")) return nth(arg, siblingCount(el) - index(el));
            if (name.equals("eq")) return index(el) == parseInt(arg, -1);
            if (name.equals("gt")) return index(el) > parseInt(arg, Integer.MAX_VALUE);
            if (name.equals("lt")) return index(el) < parseInt(arg, -1);
            return true;
        }

        private static boolean containsText(String haystack, String needle) {
            String n = needle;
            if (n.length() >= 2 && (n.charAt(0) == '"' || n.charAt(0) == '\'')
                && n.charAt(n.length() - 1) == n.charAt(0)) {
                n = n.substring(1, n.length() - 1);
            }
            return haystack.toLowerCase().contains(n.toLowerCase());
        }

        private static Pattern regex(String p) {
            return Pattern.compile(p, Pattern.CASE_INSENSITIVE);
        }

        private static int index(Element el) {
            Element p = el.parent();
            if (p == null) return 0;
            return p.children().indexOf(el);
        }

        private static int siblingCount(Element el) {
            Element p = el.parent();
            return p == null ? 1 : p.children().size();
        }

        private static int typeIndex(Element el) {
            Element p = el.parent();
            if (p == null) return 0;
            int i = 0;
            for (Element s : p.children()) {
                if (s == el) return i;
                if (s.tagName().equals(el.tagName())) i++;
            }
            return i;
        }

        private static boolean lastOfType(Element el) {
            for (Element s = el.nextSibling(); s != null; s = s.nextSibling()) {
                if (s.tagName().equals(el.tagName())) return false;
            }
            return true;
        }

        private static boolean nth(String expr, int oneBased) {
            if (expr == null) return false;
            String e = expr.replace(" ", "").toLowerCase();
            if (e.equals("odd")) e = "2n+1";
            if (e.equals("even")) e = "2n";
            int nPos = e.indexOf('n');
            if (nPos < 0) return oneBased == parseInt(e, -1);
            String aPart = e.substring(0, nPos);
            String bPart = e.substring(nPos + 1);
            int a = aPart.isEmpty() ? 1 : aPart.equals("-") ? -1 : parseInt(aPart, 1);
            int b = bPart.isEmpty() ? 0 : parseInt(bPart.startsWith("+") ? bPart.substring(1) : bPart, 0);
            if (a == 0) return oneBased == b;
            int diff = oneBased - b;
            return diff % a == 0 && diff / a >= 0;
        }

        private static int parseInt(String s, int fallback) {
            try {
                return Integer.parseInt(s.trim());
            } catch (Exception e) {
                return fallback;
            }
        }
    }
}
