package com.mancat.engine.source;

import java.util.ArrayList;
import java.util.List;

public class Manga {
    public String sourceId = "";
    public String url = "";
    public String title = "";

    public String altTitle = "";
    public String thumbnailUrl = "";
    public String author = "";
    public String artist = "";
    public String description = "";
    public final List<String> genres = new ArrayList<String>();
    public final List<String> artists = new ArrayList<String>();
    public final List<String> groups = new ArrayList<String>();
    public final List<String> parodies = new ArrayList<String>();
    public Status status = Status.UNKNOWN;
    public boolean detailsLoaded;

    public String latestChapter = "";
    public long updatedAt;

    public int views;
    public int comments;

    public enum Status {
        UNKNOWN, ONGOING, COMPLETED, HIATUS, CANCELLED;

        public static Status fromTurkish(String raw) {
            if (raw == null) return UNKNOWN;
            String s = raw.toLowerCase();
            if (s.contains("devam") || s.contains("ongoing") || s.contains("güncel")
                || s.contains("guncel") || s.contains("yayında") || s.contains("yayinda")) return ONGOING;
            if (s.contains("tamamland") || s.contains("completed") || s.contains("bitti")
                || s.contains("bitmiş") || s.contains("bitmis") || s.contains("son")) return COMPLETED;
            if (s.contains("ara verildi") || s.contains("hiatus") || s.contains("durduruldu")
                || s.contains("beklemede")) return HIATUS;
            if (s.contains("iptal") || s.contains("cancel") || s.contains("bırakıldı")
                || s.contains("birakildi") || s.contains("dropped")) return CANCELLED;
            return UNKNOWN;
        }
    }

    public String key() {
        return sourceId + "|" + url;
    }

    public void copyDetailsFrom(Manga other) {
        if (!other.title.isEmpty()) title = other.title;
        if (!other.thumbnailUrl.isEmpty()) thumbnailUrl = other.thumbnailUrl;
        if (!other.author.isEmpty()) author = other.author;
        if (!other.artist.isEmpty()) artist = other.artist;
        if (!other.description.isEmpty()) description = other.description;
        if (!other.genres.isEmpty()) {
            genres.clear();
            genres.addAll(other.genres);
        }
        copy(other.artists, artists);
        copy(other.groups, groups);
        copy(other.parodies, parodies);
        if (other.status != Status.UNKNOWN) status = other.status;
        if (other.views > 0) views = other.views;
        if (other.comments > 0) comments = other.comments;
        detailsLoaded = true;
    }

    private static void copy(List<String> from, List<String> to) {
        if (from.isEmpty() || from == to) return;
        to.clear();
        to.addAll(from);
    }
}
