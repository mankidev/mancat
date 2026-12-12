package com.mancat.engine.html;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class HtmlParser {
    private static final Set<String> VOID = new HashSet<String>(Arrays.asList(
        "area", "base", "br", "col", "embed", "hr", "img", "input", "link",
        "meta", "param", "source", "track", "wbr", "basefont", "frame", "keygen"));

    private static final Set<String> RAW_TEXT = new HashSet<String>(Arrays.asList(
        "script", "style", "textarea", "title", "noscript"));

    private static final Set<String> BLOCK_CLOSES_P = new HashSet<String>(Arrays.asList(
        "address", "article", "aside", "blockquote", "details", "div", "dl", "fieldset",
        "figcaption", "figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6",
        "header", "hr", "main", "menu", "nav", "ol", "p", "pre", "section", "table", "ul"));

    public static boolean isVoid(String tag) {
        return VOID.contains(tag);
    }

    private final String input;
    private int pos;
    private final List<Element> stack = new ArrayList<Element>();
    private final Element root;

    private HtmlParser(String input, String baseUri) {
        this.input = input;
        this.root = new Element("#root");
        this.root.setBaseUri(baseUri);
        stack.add(root);
    }

    public static Element parse(String html) {
        return parse(html, null);
    }

    public static Element parse(String html, String baseUri) {
        if (html == null) html = "";
        return new HtmlParser(html, baseUri).run();
    }

    private Element run() {
        while (pos < input.length()) {
            int lt = input.indexOf('<', pos);
            if (lt < 0) {
                addText(input.substring(pos));
                break;
            }
            if (lt > pos) addText(input.substring(pos, lt));
            pos = lt;
            if (!consumeTag()) {
                addText("<");
                pos++;
            }
        }
        return root;
    }

    private void addText(String raw) {
        if (raw.isEmpty()) return;
        current().appendChild(new TextNode(unescape(raw)));
    }

    private Element current() {
        return stack.get(stack.size() - 1);
    }

    private boolean consumeTag() {
        if (input.startsWith("<!--", pos)) {
            int end = input.indexOf("-->", pos + 4);
            pos = end < 0 ? input.length() : end + 3;
            return true;
        }
        if (input.startsWith("<![CDATA[", pos)) {
            int end = input.indexOf("]]>", pos);
            String data = input.substring(pos + 9, end < 0 ? input.length() : end);
            current().appendChild(new TextNode(data));
            pos = end < 0 ? input.length() : end + 3;
            return true;
        }
        if (input.startsWith("<!", pos) || input.startsWith("<?", pos)) {
            int end = input.indexOf('>', pos);
            pos = end < 0 ? input.length() : end + 1;
            return true;
        }
        if (input.startsWith("</", pos)) {
            int p = pos + 2;
            int nameEnd = p;
            while (nameEnd < input.length() && isNameChar(input.charAt(nameEnd))) nameEnd++;
            if (nameEnd == p) return false;
            String name = input.substring(p, nameEnd).toLowerCase();
            int end = input.indexOf('>', nameEnd);
            pos = end < 0 ? input.length() : end + 1;
            closeTag(name);
            return true;
        }
        int p = pos + 1;
        int nameEnd = p;
        while (nameEnd < input.length() && isNameChar(input.charAt(nameEnd))) nameEnd++;
        if (nameEnd == p) return false;
        String name = input.substring(p, nameEnd).toLowerCase();

        Element el = new Element(name);
        pos = nameEnd;
        boolean selfClosing = parseAttributes(el);

        implicitClose(name);
        current().appendChild(el);

        if (selfClosing || VOID.contains(name)) return true;

        if (RAW_TEXT.contains(name)) {
            consumeRawText(el, name);
            return true;
        }
        stack.add(el);
        return true;
    }

    private boolean parseAttributes(Element el) {
        boolean selfClosing = false;
        while (pos < input.length()) {
            char c = input.charAt(pos);
            if (Character.isWhitespace(c)) {
                pos++;
                continue;
            }
            if (c == '>') {
                pos++;
                break;
            }
            if (c == '/') {
                selfClosing = true;
                pos++;
                continue;
            }
            int nameStart = pos;
            while (pos < input.length()) {
                char n = input.charAt(pos);
                if (Character.isWhitespace(n) || n == '=' || n == '>' || n == '/') break;
                pos++;
            }
            if (pos == nameStart) {
                pos++;
                continue;
            }
            String attrName = input.substring(nameStart, pos).toLowerCase();
            while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) pos++;
            String value = "";
            if (pos < input.length() && input.charAt(pos) == '=') {
                pos++;
                while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) pos++;
                if (pos < input.length()) {
                    char q = input.charAt(pos);
                    if (q == '"' || q == '\'') {
                        int end = input.indexOf(q, pos + 1);
                        if (end < 0) end = input.length();
                        value = input.substring(pos + 1, end);
                        pos = Math.min(end + 1, input.length());
                    } else {
                        int start = pos;
                        while (pos < input.length()) {
                            char n = input.charAt(pos);
                            if (Character.isWhitespace(n) || n == '>') break;
                            pos++;
                        }
                        value = input.substring(start, pos);
                    }
                }
            }
            if (!el.attrs.containsKey(attrName)) el.attrs.put(attrName, unescape(value));
        }
        return selfClosing;
    }

    private void consumeRawText(Element el, String name) {
        String close = "</" + name;
        int idx = indexOfIgnoreCase(input, close, pos);
        String data = input.substring(pos, idx < 0 ? input.length() : idx);
        if (!data.isEmpty()) {
            boolean raw = name.equals("script") || name.equals("style");
            el.appendChild(new TextNode(raw ? data : unescape(data)));
        }
        if (idx < 0) {
            pos = input.length();
        } else {
            int end = input.indexOf('>', idx);
            pos = end < 0 ? input.length() : end + 1;
        }
    }

    private void implicitClose(String opening) {
        String top = current().tag;
        if (opening.equals("li")) {
            while (current().tag.equals("li")) pop();
        } else if (opening.equals("dd") || opening.equals("dt")) {
            while (current().tag.equals("dd") || current().tag.equals("dt")) pop();
        } else if (opening.equals("tr")) {
            while (current().tag.equals("td") || current().tag.equals("th") || current().tag.equals("tr")) pop();
        } else if (opening.equals("td") || opening.equals("th")) {
            while (current().tag.equals("td") || current().tag.equals("th")) pop();
        } else if (opening.equals("option")) {
            while (current().tag.equals("option")) pop();
        } else if (opening.equals("thead") || opening.equals("tbody") || opening.equals("tfoot")) {
            while (current().tag.equals("thead") || current().tag.equals("tbody")
                || current().tag.equals("tfoot") || current().tag.equals("tr")
                || current().tag.equals("td") || current().tag.equals("th")) pop();
        } else if (BLOCK_CLOSES_P.contains(opening) && top.equals("p")) {
            pop();
        }
    }

    private void pop() {
        if (stack.size() > 1) stack.remove(stack.size() - 1);
    }

    private void closeTag(String name) {
        for (int i = stack.size() - 1; i > 0; i--) {
            if (stack.get(i).tag.equals(name)) {
                while (stack.size() > i) stack.remove(stack.size() - 1);
                return;
            }
        }
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '-' || c == '_' || c == ':';
    }

    private static int indexOfIgnoreCase(String s, String needle, int from) {
        int n = needle.length();
        for (int i = from; i <= s.length() - n; i++) {
            if (s.regionMatches(true, i, needle, 0, n)) return i;
        }
        return -1;
    }

    private static final Map<String, String> ENTITIES = new HashMap<String, String>();

    static {
        String[][] e = {
            {"amp", "&"}, {"lt", "<"}, {"gt", ">"}, {"quot", "\""}, {"apos", "'"},
            {"nbsp", "\u00a0"}, {"hellip", "\u2026"}, {"mdash", "\u2014"}, {"ndash", "\u2013"},
            {"lsquo", "\u2018"}, {"rsquo", "\u2019"}, {"ldquo", "\u201c"}, {"rdquo", "\u201d"},
            {"laquo", "\u00ab"}, {"raquo", "\u00bb"}, {"bull", "\u2022"}, {"middot", "\u00b7"},
            {"times", "\u00d7"}, {"copy", "\u00a9"}, {"reg", "\u00ae"}, {"trade", "\u2122"},
            {"deg", "\u00b0"}, {"euro", "\u20ac"}, {"pound", "\u00a3"}, {"sect", "\u00a7"},
            {"para", "\u00b6"}, {"dagger", "\u2020"}, {"permil", "\u2030"}, {"prime", "\u2032"},
            {"agrave", "\u00e0"}, {"aacute", "\u00e1"}, {"acirc", "\u00e2"}, {"atilde", "\u00e3"},
            {"auml", "\u00e4"}, {"aring", "\u00e5"}, {"aelig", "\u00e6"}, {"ccedil", "\u00e7"},
            {"egrave", "\u00e8"}, {"eacute", "\u00e9"}, {"ecirc", "\u00ea"}, {"euml", "\u00eb"},
            {"igrave", "\u00ec"}, {"iacute", "\u00ed"}, {"icirc", "\u00ee"}, {"iuml", "\u00ef"},
            {"ntilde", "\u00f1"}, {"ograve", "\u00f2"}, {"oacute", "\u00f3"}, {"ocirc", "\u00f4"},
            {"otilde", "\u00f5"}, {"ouml", "\u00f6"}, {"oslash", "\u00f8"}, {"ugrave", "\u00f9"},
            {"uacute", "\u00fa"}, {"ucirc", "\u00fb"}, {"uuml", "\u00fc"}, {"yuml", "\u00ff"},
            {"szlig", "\u00df"}, {"Ccedil", "\u00c7"}, {"Ouml", "\u00d6"}, {"Uuml", "\u00dc"},
            {"Auml", "\u00c4"}, {"Aacute", "\u00c1"}, {"Eacute", "\u00c9"},
        };
        for (String[] pair : e) ENTITIES.put(pair[0], pair[1]);
    }

    public static String unescape(String s) {
        if (s == null) return "";
        int amp = s.indexOf('&');
        if (amp < 0) return s;
        StringBuilder sb = new StringBuilder(s.length());
        sb.append(s, 0, amp);
        int i = amp;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c != '&') {
                sb.append(c);
                i++;
                continue;
            }
            int semi = s.indexOf(';', i + 1);
            if (semi < 0 || semi - i > 12) {
                sb.append(c);
                i++;
                continue;
            }
            String name = s.substring(i + 1, semi);
            String rep = null;
            if (name.startsWith("#")) {
                try {
                    int cp = name.startsWith("#x") || name.startsWith("#X")
                        ? Integer.parseInt(name.substring(2), 16)
                        : Integer.parseInt(name.substring(1));
                    if (cp > 0 && cp <= 0x10FFFF) rep = new String(Character.toChars(cp));
                } catch (Exception ignored) {
                }
            } else {
                rep = ENTITIES.get(name);
                if (rep == null) rep = ENTITIES.get(name.toLowerCase());
            }
            if (rep == null) {
                sb.append(c);
                i++;
            } else {
                sb.append(rep);
                i = semi + 1;
            }
        }
        return sb.toString();
    }
}
