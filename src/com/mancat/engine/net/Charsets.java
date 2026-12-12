package com.mancat.engine.net;

import java.nio.charset.Charset;

public final class Charsets {
    public static final Charset UTF_8 = Charset.forName("UTF-8");

    private Charsets() {
    }

    public static String decode(byte[] body, String contentType) {
        Charset cs = fromContentType(contentType);
        if (cs == null) cs = fromMetaTag(body);
        if (cs == null) cs = UTF_8;
        return new String(body, cs);
    }

    private static Charset fromContentType(String contentType) {
        if (contentType == null) return null;
        int i = contentType.toLowerCase().indexOf("charset=");
        if (i < 0) return null;
        String name = contentType.substring(i + 8).trim();
        int semi = name.indexOf(';');
        if (semi >= 0) name = name.substring(0, semi);
        name = name.replace("\"", "").replace("'", "").trim();
        return lookup(name);
    }

    private static Charset fromMetaTag(byte[] body) {
        int limit = Math.min(body.length, 4096);
        String head = new String(body, 0, limit, UTF_8).toLowerCase();
        int i = head.indexOf("charset=");
        if (i < 0) return null;
        int start = i + 8;
        while (start < head.length() && (head.charAt(start) == '"' || head.charAt(start) == '\'')) start++;
        int end = start;
        while (end < head.length()) {
            char c = head.charAt(end);
            if (c == '"' || c == '\'' || c == '>' || c == ' ' || c == ';' || c == '/') break;
            end++;
        }
        return lookup(head.substring(start, end));
    }

    private static Charset lookup(String name) {
        try {
            return Charset.isSupported(name) ? Charset.forName(name) : null;
        } catch (Exception e) {
            return null;
        }
    }
}
