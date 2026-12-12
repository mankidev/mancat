package com.mancat.engine.html;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class Element extends Node {
    final String tag;
    final Map<String, String> attrs = new LinkedHashMap<String, String>();
    final List<Node> childNodes = new ArrayList<Node>();
    String baseUri;

    public Element(String tag) {
        this.tag = tag == null ? "" : tag.toLowerCase();
    }

    public String tagName() {
        return tag;
    }

    public List<Node> childNodes() {
        return childNodes;
    }

    public void appendChild(Node node) {
        node.parent = this;
        childNodes.add(node);
    }

    public List<Element> children() {
        List<Element> out = new ArrayList<Element>();
        for (Node n : childNodes) {
            if (n instanceof Element) out.add((Element) n);
        }
        return out;
    }

    public Element child(int index) {
        List<Element> kids = children();
        return index < kids.size() ? kids.get(index) : null;
    }

    public Element firstChild() {
        return child(0);
    }

    public Element lastChild() {
        List<Element> kids = children();
        return kids.isEmpty() ? null : kids.get(kids.size() - 1);
    }

    public Element nextSibling() {
        if (parent == null) return null;
        List<Element> sibs = parent.children();
        int i = sibs.indexOf(this);
        return i >= 0 && i + 1 < sibs.size() ? sibs.get(i + 1) : null;
    }

    public Element previousSibling() {
        if (parent == null) return null;
        List<Element> sibs = parent.children();
        int i = sibs.indexOf(this);
        return i > 0 ? sibs.get(i - 1) : null;
    }

    public Map<String, String> attributes() {
        return attrs;
    }

    public boolean hasAttr(String name) {
        return attrs.containsKey(name.toLowerCase());
    }

    public String attr(String name) {
        String v = attrs.get(name.toLowerCase());
        return v == null ? "" : v;
    }

    public void setAttr(String name, String value) {
        attrs.put(name.toLowerCase(), value);
    }

    public String id() {
        return attr("id");
    }

    public boolean hasClass(String name) {
        String cls = attr("class");
        if (cls.isEmpty()) return false;
        int len = cls.length(), n = name.length();
        for (int i = 0; i <= len - n; i++) {
            if (!cls.regionMatches(true, i, name, 0, n)) continue;
            boolean startOk = i == 0 || Character.isWhitespace(cls.charAt(i - 1));
            boolean endOk = i + n == len || Character.isWhitespace(cls.charAt(i + n));
            if (startOk && endOk) return true;
        }
        return false;
    }

    public String absUrl(String name) {
        String v = attr(name).trim();
        if (v.isEmpty()) return "";
        if (v.startsWith("http://") || v.startsWith("https://")) return v;
        String base = baseUri();
        if (base == null || base.isEmpty()) return v;
        try {
            return URI.create(base).resolve(v).toString();
        } catch (Exception e) {
            return v;
        }
    }

    public String baseUri() {
        for (Element e = this; e != null; e = e.parent) {
            if (e.baseUri != null) return e.baseUri;
        }
        return null;
    }

    public void setBaseUri(String uri) {
        this.baseUri = uri;
    }

    @Override
    public String text() {
        StringBuilder sb = new StringBuilder();
        collectText(this, sb);
        return normalise(sb.toString());
    }

    public String ownText() {
        StringBuilder sb = new StringBuilder();
        for (Node n : childNodes) {
            if (n instanceof TextNode) sb.append(n.text());
        }
        return normalise(sb.toString());
    }

    public String wholeText() {
        StringBuilder sb = new StringBuilder();
        collectBlockText(this, sb);
        String s = sb.toString().replaceAll("[ \\t\\x0B\\f\\r]+", " ");
        s = s.replaceAll(" ?\\n ?", "\n").replaceAll("\\n{3,}", "\n\n");
        return s.trim();
    }

    public String html() {
        StringBuilder sb = new StringBuilder();
        for (Node n : childNodes) {
            if (n instanceof TextNode) sb.append(n.text());
            else sb.append(((Element) n).outerHtml());
        }
        return sb.toString();
    }

    public String outerHtml() {
        StringBuilder sb = new StringBuilder();
        sb.append('<').append(tag);
        for (Map.Entry<String, String> e : attrs.entrySet()) {
            sb.append(' ').append(e.getKey()).append("=\"").append(e.getValue()).append('"');
        }
        if (HtmlParser.isVoid(tag)) {
            sb.append('>');
        } else {
            sb.append('>').append(html()).append("</").append(tag).append('>');
        }
        return sb.toString();
    }

    public List<Element> select(String query) {
        return Selector.select(query, this);
    }

    public Element selectFirst(String query) {
        return Selector.selectFirst(query, this);
    }

    public boolean is(String query) {
        return Selector.matches(query, this);
    }

    public List<Element> allElements() {
        List<Element> out = new ArrayList<Element>();
        walk(this, out);
        return out;
    }

    private static void walk(Element e, List<Element> out) {
        for (Node n : e.childNodes) {
            if (n instanceof Element) {
                out.add((Element) n);
                walk((Element) n, out);
            }
        }
    }

    private static boolean isNonRendered(String tag) {
        return tag.equals("script") || tag.equals("style") || tag.equals("noscript");
    }

    private static void collectText(Element e, StringBuilder sb) {
        for (Node n : e.childNodes) {
            if (n instanceof TextNode) {
                sb.append(n.text());
            } else {
                Element c = (Element) n;
                if (isNonRendered(c.tag)) continue;
                sb.append(' ');
                collectText(c, sb);
                sb.append(' ');
            }
        }
    }

    private static final String BLOCKS =
        ",p,div,li,tr,td,th,h1,h2,h3,h4,h5,h6,section,article,header,footer,ul,ol,table,blockquote,pre,";

    private static void collectBlockText(Element e, StringBuilder sb) {
        for (Node n : e.childNodes) {
            if (n instanceof TextNode) {
                sb.append(n.text());
                continue;
            }
            Element c = (Element) n;
            if (isNonRendered(c.tag)) continue;
            if (c.tag.equals("br")) {
                sb.append('\n');
                continue;
            }
            boolean block = BLOCKS.contains("," + c.tag + ",");
            if (block) sb.append('\n');
            collectBlockText(c, sb);
            if (block) sb.append('\n');
        }
    }

    private static String normalise(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        boolean lastWs = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ws = c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f' || c == 0x0B || c == 0xA0;
            if (ws) {
                if (!lastWs) sb.append(' ');
                lastWs = true;
            } else {
                sb.append(c);
                lastWs = false;
            }
        }
        return sb.toString().trim();
    }

    @Override
    public String toString() {
        return "<" + tag + (attrs.isEmpty() ? "" : " " + attrs) + ">";
    }
}
