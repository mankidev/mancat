package com.mancat.engine.source;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public final class ContentFilter {

    public interface Store {
        boolean hidden(String sourceId, String url);

        void remember(String key);
    }

    private static final Pattern BLOCKED = Pattern.compile(
        "\\b(yaoi|yuri|shounen[ -]?ai|shonen[ -]?ai|shoujo[ -]?ai|shojo[ -]?ai|boys?'? ?love|girls?'? ?love|bl|gl|lgbt\\w*|"
            + "gay|gey|lesbian\\w*|lezbiyen\\w*|lez|eşcinsel\\w*|escinsel\\w*|homo\\w*|queer|bisexual|biseksüel|"
            + "trans|transgender|transseksüel|omegaverse|omega ?verse|danmei|baihe|tanbi|bara|"
            + "erkek ?erkeğe|erkek ?erkege|kız ?kıza|kiz ?kiza|men'?s ?love|bromance|josou ?seme)\\b",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern BLOCKED_TITLE = Pattern.compile(
        "\\b(yaoi|yuri|bl|gl|boys?'? ?love|girls?'? ?love|gay|lesbian|lezbiyen|eşcinsel|omegaverse|danmei)\\b",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Set<String> learned = ConcurrentHashMap.newKeySet();
    private static volatile Store store;

    private ContentFilter() {
    }

    public static void install(Store s) {
        store = s;
    }

    public static void learn(String key) {
        learned.add(key);
    }

    public static void hide(String sourceId, String url) {
        String key = sourceId + "|" + url;
        if (!learned.add(key)) return;
        Store s = store;
        if (s != null) s.remember(key);
    }

    public static boolean hidden(String sourceId, String url) {
        if (sourceId == null || url == null) return false;
        if (learned.contains(sourceId + "|" + url)) return true;
        Store s = store;
        return s != null && s.hidden(sourceId, url);
    }

    public static boolean blocked(Manga m) {
        if (m == null) return false;
        if (blockedGenres(m.genres)) return true;
        if (m.title != null && BLOCKED_TITLE.matcher(m.title).find()) return true;
        if (m.altTitle != null && BLOCKED_TITLE.matcher(m.altTitle).find()) return true;
        return hidden(m.sourceId, m.url);
    }

    public static boolean blockedGenres(List<String> genres) {
        if (genres == null) return false;
        for (String g : genres) if (g != null && BLOCKED.matcher(g.trim()).find()) return true;
        return false;
    }

    public static List<Manga> clean(List<Manga> items) {
        List<Manga> out = new ArrayList<Manga>(items.size());
        for (Manga m : items) if (!blocked(m)) out.add(m);
        return out;
    }
}
