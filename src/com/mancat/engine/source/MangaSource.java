package com.mancat.engine.source;

import java.io.IOException;
import java.util.List;
import java.util.Map;

public interface MangaSource {

    boolean supportsSearch();

    MangaPage popular(int page) throws IOException;

    MangaPage search(String query, int page) throws IOException;

    default boolean relocate(String url) {
        return false;
    }

    default String alternate(String pageUrl) throws java.io.IOException {
        return null;
    }

    default String previewUrl(String pageUrl) {
        return pageUrl;
    }

    default boolean supportsTags() {
        return false;
    }

    default MangaPage tagged(String kind, String value, int page) throws IOException {
        return new MangaPage(java.util.Collections.<Manga>emptyList(), false);
    }

    default List<Manga> related(Manga manga) throws IOException {
        return java.util.Collections.emptyList();
    }

    Manga details(Manga manga) throws IOException;

    List<Chapter> chapters(Manga manga) throws IOException;

    List<String> pages(Manga manga, Chapter chapter) throws IOException;

    Map<String, String> imageHeaders(String imageUrl);

    default String image(String page) throws IOException {
        return page;
    }

    final class MangaPage {
        public final List<Manga> items;
        public final boolean hasNext;

        public MangaPage(List<Manga> items, boolean hasNext) {
            this.items = items;
            this.hasNext = hasNext;
        }
    }
}
