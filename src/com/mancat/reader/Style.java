package com.mancat.reader;


public final class Style {
    public static final Style MANGA = new Style("manga", 1.6f, 0.25f);
    public static final Style WEBTOON = new Style("webtoon", 1.6f, 0.45f);

    public final String id;
    public final float span;
    public final float overlap;

    private Style(String id, float span, float overlap) {
        this.id = id;
        this.span = span;
        this.overlap = overlap;
    }

    public static Style of(String country, int width, int height) {
        if (width > 0 && height > width * 2.2f) return WEBTOON;
        if ("JP".equals(country)) return MANGA;
        if ("KR".equals(country) || "CN".equals(country) || "TW".equals(country) || "HK".equals(country)) return WEBTOON;
        return MANGA;
    }

    public boolean webtoon() {
        return this == WEBTOON;
    }

    static String raw(String from) {
        if (from == null) return null;
        if (from.startsWith("ja")) return "Japanese";
        if (from.startsWith("ko")) return "Korean";
        if (from.startsWith("zh")) return "Chinese";
        return null;
    }
}
