package com.mancat.engine.source;

import com.mancat.engine.net.Json;

import java.util.LinkedHashMap;
import java.util.Map;

public final class SourceInfo {
    public String id = "";
    public String name = "";
    public String baseUrl = "";
    public String theme = "";
    public String lang = "";
    public boolean nsfw;
    public int rateLimitPermits;
    public long rateLimitPeriodMs;
    public final Map<String, String> config = new LinkedHashMap<String, String>();

    public String cfg(String key, String fallback) {
        String v = config.get(key);
        return v == null || v.isEmpty() ? fallback : v;
    }

    public boolean flag(String key, boolean fallback) {
        String v = config.get(key);
        return v == null ? fallback : Boolean.parseBoolean(v);
    }

    public String host() {
        String s = baseUrl;
        int i = s.indexOf("://");
        if (i >= 0) s = s.substring(i + 3);
        int slash = s.indexOf('/');
        return slash >= 0 ? s.substring(0, slash) : s;
    }

    public static SourceInfo fromJson(Json j) {
        SourceInfo s = new SourceInfo();
        s.id = j.get("id").str();
        s.name = j.get("name").str();
        s.baseUrl = j.get("url").str();
        s.theme = j.get("theme").str();
        s.lang = j.get("lang").str();
        s.nsfw = j.get("nsfw").bool(false);
        s.rateLimitPermits = (int) j.get("rateLimitPermits").num(0);
        s.rateLimitPeriodMs = j.get("rateLimitPeriodMs").num(0);
        Json cfg = j.get("config");
        for (String k : cfg.keys()) s.config.put(k, cfg.get(k).str());
        return s;
    }
}
