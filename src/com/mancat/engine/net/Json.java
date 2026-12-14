package com.mancat.engine.net;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Json {
    private static final Json EMPTY = new Json(null);

    private final Object value;

    private Json(Object value) {
        this.value = value;
    }

    public static Json parse(String text) {
        try {
            Parser p = new Parser(text);
            Object v = p.readValue();
            p.skipWhitespace();
            return new Json(v);
        } catch (Exception e) {
            return EMPTY;
        }
    }

    public boolean exists() {
        return value != null;
    }

    public boolean isArray() {
        return value instanceof List;
    }

    public boolean isObject() {
        return value instanceof Map;
    }

    @SuppressWarnings("unchecked")
    public Json get(String key) {
        if (!(value instanceof Map)) return EMPTY;
        Object v = ((Map<String, Object>) value).get(key);
        return v == null ? EMPTY : new Json(v);
    }

    public Json path(String... keys) {
        Json cur = this;
        for (String k : keys) cur = cur.get(k);
        return cur;
    }

    public Json at(int index) {
        if (!(value instanceof List)) return EMPTY;
        List<?> list = (List<?>) value;
        return index >= 0 && index < list.size() ? new Json(list.get(index)) : EMPTY;
    }

    public int size() {
        if (value instanceof List) return ((List<?>) value).size();
        if (value instanceof Map) return ((Map<?, ?>) value).size();
        return 0;
    }

    public List<Json> array() {
        if (!(value instanceof List)) return Collections.emptyList();
        List<Json> out = new ArrayList<Json>();
        for (Object o : (List<?>) value) out.add(new Json(o));
        return out;
    }

    @SuppressWarnings("unchecked")
    public List<String> keys() {
        if (!(value instanceof Map)) return Collections.emptyList();
        return new ArrayList<String>(((Map<String, Object>) value).keySet());
    }

    public String str() {
        return str("");
    }

    public String str(String fallback) {
        if (value == null) return fallback;
        if (value instanceof String) return (String) value;
        if (value instanceof Double) {
            double d = (Double) value;
            if (d == Math.floor(d) && !Double.isInfinite(d)) return String.valueOf((long) d);
        }
        return String.valueOf(value);
    }

    public long num(long fallback) {
        if (value instanceof Double) return (long) (double) (Double) value;
        if (value instanceof String) {
            try {
                return Long.parseLong(((String) value).trim());
            } catch (NumberFormatException e) {
                return fallback;
            }
        }
        return fallback;
    }

    public double dbl(double fallback) {
        if (value instanceof Double) return (Double) value;
        if (value instanceof String) {
            try {
                return Double.parseDouble(((String) value).trim());
            } catch (NumberFormatException e) {
                return fallback;
            }
        }
        return fallback;
    }

    public boolean bool(boolean fallback) {
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof String) return Boolean.parseBoolean((String) value);
        return fallback;
    }

    @Override
    public String toString() {
        return String.valueOf(value);
    }

    private static final class Parser {
        private final String s;
        private int i;

        Parser(String s) {
            this.s = s == null ? "" : s;
        }

        void skipWhitespace() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }

        Object readValue() {
            skipWhitespace();
            if (i >= s.length()) throw new IllegalStateException("empty");
            char c = s.charAt(i);
            switch (c) {
                case '{':
                    return readObject();
                case '[':
                    return readArray();
                case '"':
                    return readString();
                case 't':
                    expect("true");
                    return Boolean.TRUE;
                case 'f':
                    expect("false");
                    return Boolean.FALSE;
                case 'n':
                    expect("null");
                    return null;
                default:
                    return readNumber();
            }
        }

        private void expect(String word) {
            if (!s.startsWith(word, i)) throw new IllegalStateException("expected: " + word);
            i += word.length();
        }

        private Map<String, Object> readObject() {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            i++;
            skipWhitespace();
            if (i < s.length() && s.charAt(i) == '}') {
                i++;
                return map;
            }
            while (i < s.length()) {
                skipWhitespace();
                String key = readString();
                skipWhitespace();
                if (i >= s.length() || s.charAt(i) != ':') throw new IllegalStateException("missing ':'");
                i++;
                map.put(key, readValue());
                skipWhitespace();
                if (i >= s.length()) break;
                char c = s.charAt(i++);
                if (c == '}') return map;
                if (c != ',') throw new IllegalStateException("missing ','");
            }
            return map;
        }

        private List<Object> readArray() {
            List<Object> list = new ArrayList<Object>();
            i++;
            skipWhitespace();
            if (i < s.length() && s.charAt(i) == ']') {
                i++;
                return list;
            }
            while (i < s.length()) {
                list.add(readValue());
                skipWhitespace();
                if (i >= s.length()) break;
                char c = s.charAt(i++);
                if (c == ']') return list;
                if (c != ',') throw new IllegalStateException("missing ','");
            }
            return list;
        }

        private String readString() {
            if (s.charAt(i) != '"') throw new IllegalStateException("missing '\"'");
            i++;
            StringBuilder sb = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return sb.toString();
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                char e = s.charAt(i++);
                switch (e) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case 'r': sb.append('\r'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'u':
                        sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                        break;
                    default: sb.append(e);
                }
            }
            return sb.toString();
        }

        private Double readNumber() {
            int start = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            if (start == i) throw new IllegalStateException("sayi degil: " + s.charAt(i));
            return Double.valueOf(s.substring(start, i));
        }
    }

    public static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.toString();
    }
}
