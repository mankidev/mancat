package com.mancat.engine.source;

import com.mancat.engine.net.Json;
import com.mancat.engine.theme.InitMangaSource;
import com.mancat.engine.theme.MadaraSource;
import com.mancat.engine.theme.MangaThemesiaSource;
import com.mancat.engine.theme.SeriesApiSource;
import com.mancat.engine.theme.SvelteExploreSource;
import com.mancat.engine.theme.SvelteMangaSource;
import com.mancat.engine.theme.ZeistMangaSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Catalog {
    private final List<SourceInfo> infos = new ArrayList<SourceInfo>();
    private final Map<String, SourceInfo> byId = new LinkedHashMap<String, SourceInfo>();
    private final Map<String, MangaSource> sources = new LinkedHashMap<String, MangaSource>();

    private Catalog() {
    }

    public static Catalog parse(String json) {
        Catalog c = new Catalog();
        Json root = Json.parse(json);
        Json list = root.isArray() ? root : root.get("sources");
        for (Json entry : list.array()) {
            SourceInfo info = SourceInfo.fromJson(entry);
            if (info.id.isEmpty() || info.baseUrl.isEmpty()) continue;
            c.infos.add(info);
            c.byId.put(info.id, info);
        }
        return c;
    }

    public List<SourceInfo> all() {
        return Collections.unmodifiableList(infos);
    }

    public SourceInfo info(String id) {
        return byId.get(id);
    }

    public MangaSource source(String id) {
        MangaSource cached = sources.get(id);
        if (cached != null) return cached;

        SourceInfo info = byId.get(id);
        if (info == null) return null;

        MangaSource made = engine(info);
        if (made == null) return null;
        sources.put(id, made);
        return made;
    }

    private static MangaSource engine(SourceInfo info) {
        String theme = info.theme == null ? "" : info.theme.toLowerCase();
        if (theme.equals("madara")) return new MadaraSource(info);
        if (theme.equals("liliana")) return new com.mancat.engine.theme.LilianaSource(info);
        if (theme.equals("mangathemesia")) return new MangaThemesiaSource(info);
        if (theme.equals("svelte-manga")) return new SvelteMangaSource(info);
        if (theme.equals("initmanga")) return new InitMangaSource(info);
        if (theme.equals("zeistmanga")) return new ZeistMangaSource(info);
        if (theme.equals("svelte-explore")) return new SvelteExploreSource(info);
        if (theme.equals("series-api")) return new SeriesApiSource(info);
        if (theme.equals("feed-api")) return new com.mancat.engine.theme.FeedApiSource(info);
        if (theme.equals("gallery-api")) return new com.mancat.engine.theme.GalleryApiSource(info);
        if (theme.equals("gallery-fox")) return new com.mancat.engine.theme.GalleryFoxSource(info);
        if (theme.equals("town")) return new com.mancat.engine.theme.TownSource(info);
        if (theme.equals("webtoon-cc")) return new com.mancat.engine.theme.WebtoonCcSource(info);
        return null;
    }
}
