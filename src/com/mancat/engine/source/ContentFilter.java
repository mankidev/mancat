package com.mancat.engine.source;

import java.util.List;
import java.util.regex.Pattern;

public final class ContentFilter {

    private static final Pattern BLOCKED = Pattern.compile(
        "\\b(yaoi|yuri|shounen[ -]?ai|shonen[ -]?ai|shoujo[ -]?ai|shojo[ -]?ai|boys?'? ?love|girls?'? ?love|bl|gl|lgbt\\w*|"
            + "gay|gey|lesbian\\w*|lezbiyen\\w*|lez|eşcinsel\\w*|escinsel\\w*|homo\\w*|queer|bisexual|biseksüel|"
            + "trans|transgender|transseksüel|omegaverse|omega ?verse|danmei|baihe|tanbi|bara|"
            + "erkek ?erkeğe|erkek ?erkege|kız ?kıza|kiz ?kiza|men'?s ?love|bromance|josou ?seme)\\b",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern BLOCKED_TITLE = Pattern.compile(
        "\\b(yaoi|yuri|bl|gl|boys?'? ?love|girls?'? ?love|gay|lesbian|lezbiyen|eşcinsel|omegaverse|danmei)\\b",
        Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private ContentFilter() {
    }

    public static boolean blocked(Manga m) {
        if (m == null) return false;
        if (blockedGenres(m.genres)) return true;
        if (m.title != null && BLOCKED_TITLE.matcher(m.title).find()) return true;
        return m.altTitle != null && BLOCKED_TITLE.matcher(m.altTitle).find();
    }

    public static boolean blockedGenres(List<String> genres) {
        if (genres == null) return false;
        for (String g : genres) if (g != null && BLOCKED.matcher(g.trim()).find()) return true;
        return false;
    }
}
