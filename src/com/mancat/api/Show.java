package com.mancat.api;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;

import java.util.ArrayList;
import java.util.List;

public final class Show {

    public final int id;
    public final String title;
    public final String romaji;
    public final String nativeTitle;
    public final boolean mature;
    public final int year;
    public final List<String> genres = new ArrayList<>();
    public final List<String> topics = new ArrayList<>();
    public final int total;
    public final String status;
    public String cover;
    public final String baseCover;
    public final int tmdb;
    public String poster;
    public String hero;
    public String heroLow;
    public final String backdrop;
    public final double backdropLeftLuma;
    public final String logo;
    public final boolean posterText;
    public final String logoSrc;
    public final int logoWidth;
    public final int logoHeight;
    public final String seasonLabel;
    public final boolean movie;
    public final Episode latest;
    public final int aired;
    public final String overview;
    public final boolean overviewLater;
    public final boolean light;
    public final List<Episode> episodes = new ArrayList<>();
    public final List<Related> related = new ArrayList<>();
    public final List<Season> seasons = new ArrayList<>();
    public final List<Arc> arcs = new ArrayList<>();
    public final int nextEpisode;
    public final long nextAiringAt;
    public final Info info;
    public final boolean pending;
    public final int mal;
    public final String rootRomaji;
    public final String rawTitle;
    public final String country;
    public final String format;
    public final int volumes;
    public final List<String> names = new ArrayList<>();
    public final List<String> trNames = new ArrayList<>();
    public final List<String> rawNames = new ArrayList<>();

    public static String clean(String title) {
        if (title == null) return null;
        String t = title.replaceAll("\\s*[(（]\\s*(19|20)\\d\\d\\s*[)）]\\s*$", "").trim();
        return t.isEmpty() ? title : t;
    }

    public boolean custom() {
        try {
            return com.mancat.app.App.prefs().cover(id) != null;
        } catch (Exception e) {
            return false;
        }
    }

    public String art() {
        String own = null;
        try {
            own = com.mancat.app.App.prefs().cover(id);
        } catch (Exception ignored) {
        }
        if (own != null) return own;
        return poster != null ? Api.img("w342", poster) : cover;
    }

    public Show(JsonObject o) {
        id = o.getInt("id");
        rawTitle = o.getString("title", "");
        romaji = o.getString("romaji", "");
        nativeTitle = o.getString("native", "");
        mature = o.getBoolean("mature", false);
        year = o.getInt("year", 0);
        JsonArray g = o.getArray("genres");
        if (g != null) for (Object x : g) genres.add(String.valueOf(x));
        JsonArray tp = o.getArray("topics");
        if (tp != null) for (Object x : tp) topics.add(String.valueOf(x));
        total = o.getInt("total", 0);
        status = o.getString("status", "");
        String bc = o.getString("cover", null);
        if (bc != null && bc.startsWith("https://uploads.mangadex.org/covers/") && !bc.endsWith(".512.jpg") && !bc.endsWith(".256.jpg")) bc += ".512.jpg";
        baseCover = bc;
        String own = null;
        try {
            own = com.mancat.app.App.prefs().cover(id);
        } catch (Exception ignored) {
        }
        cover = own != null ? own : baseCover;
        tmdb = o.getInt("tmdb", 0);
        String p = o.getString("poster", null);
        poster = own != null || p != null && p.startsWith("md:") ? null : p;
        String h = o.getString("hero", null);
        if (own != null) hero = own.endsWith(".512.jpg") ? own.substring(0, own.length() - 8) : null;
        else hero = h == null ? null : Api.img("original", h);
        heroLow = own == null && h != null ? Api.img("w342", h) : null;
        JsonObject b = o.getObject("backdrop");
        backdrop = b == null ? null : b.getString("path", null);
        backdropLeftLuma = b == null ? 0 : b.getDouble("leftLuma", 0);
        posterText = o.getBoolean("posterText", false);
        JsonObject l = o.getObject("logo");
        logo = l == null ? null : l.getString("path", null);
        logoWidth = l == null ? 0 : l.getInt("width", 0);
        logoSrc = l == null ? null : l.getString("src", null);
        logoHeight = l == null ? 0 : l.getInt("height", 0);
        seasonLabel = o.getString("seasonLabel", null);
        movie = o.getBoolean("movie", false);
        JsonObject lt = o.getObject("latest");
        latest = lt == null ? null : new Episode(lt);
        aired = o.getInt("aired", 0);
        overview = o.getString("overview", "");
        overviewLater = o.getBoolean("overviewLater", false);
        light = o.getBoolean("light", false);
        JsonArray eps = o.getArray("episodes");
        if (eps != null) for (int i = 0; i < eps.size(); i++) episodes.add(new Episode(eps.getObject(i)));
        JsonArray rel = o.getArray("related");
        if (rel != null) for (int i = 0; i < rel.size(); i++) related.add(new Related(rel.getObject(i)));
        JsonArray se = o.getArray("seasons");
        if (se != null) for (int i = 0; i < se.size(); i++) seasons.add(new Season(se.getObject(i)));
        JsonArray ar = o.getArray("arcs");
        if (ar != null) for (int i = 0; i < ar.size(); i++) arcs.add(new Arc(ar.getObject(i)));
        JsonObject n = o.getObject("next");
        nextEpisode = n == null ? 0 : n.getInt("episode", 0);
        nextAiringAt = n == null ? 0 : n.getLong("airingAt", 0);
        JsonObject in = o.getObject("info");
        info = in == null ? null : new Info(in);
        pending = o.getBoolean("pending", false);
        mal = o.getInt("mal", 0);
        rootRomaji = o.getString("rootRomaji", null);
        country = o.getString("country", "");
        format = o.getString("format", "");
        volumes = o.getInt("volumes", 0);
        JsonArray nm = o.getArray("names");
        if (nm != null) for (Object x : nm) names.add(String.valueOf(x));
        JsonArray tn = o.getArray("trNames");
        if (tn != null) for (Object x : tn) trNames.add(String.valueOf(x));
        JsonArray rn = o.getArray("rawNames");
        if (rn != null) for (Object x : rn) rawNames.add(String.valueOf(x));
        String nat = o.getString("native", null);
        if (nat != null && !nat.trim().isEmpty() && !rawNames.contains(nat.trim())) rawNames.add(0, nat.trim());
        if (names.isEmpty()) {
            for (String x : new String[]{rawTitle, romaji, nativeTitle}) if (x != null && !x.isEmpty() && !names.contains(x)) names.add(x);
        }
        title = clean(readable(rawTitle));
    }

    private static final java.util.regex.Pattern ENGLISH = java.util.regex.Pattern.compile(
            "(?i)\\b(the|of|an?|to|my|in|and|is|with|under|for|your|from|after|who|how|when|me|you)\\b");

    public boolean romanized() {
        return "KR".equals(country) || "CN".equals(country) || "TW".equals(country) || "HK".equals(country);
    }

    private String readable(String raw) {
        if (raw == null || romaji == null || !raw.equals(romaji) || !romanized()) return raw;
        if (!trNames.isEmpty() && !com.mancat.app.L.en()) return trNames.get(0);
        for (String n : names) {
            if (n.equals(romaji) || !n.matches("[\\p{ASCII}‘’“”–—]+")) continue;
            if (ENGLISH.matcher(n).find()) return n;
        }
        return raw;
    }

    public String kind() {
        if ("KR".equals(country)) return "Manhwa";
        if ("CN".equals(country) || "TW".equals(country)) return "Manhua";
        return "Manga";
    }

    public String pickMeta() {
        StringBuilder sb = new StringBuilder();
        int count = total > 0 ? total : aired;
        sb.append(kind());
        if (count > 0) sb.append(", ").append(com.mancat.app.L.f("%s chapters", count));
        for (int i = 0; i < genres.size() && i < 2; i++) sb.append(sb.length() > 0 ? ", " : "").append(Genres.tr(genres.get(i)));
        return sb.toString();
    }

    public String meta() {
        StringBuilder sb = new StringBuilder();
        if (year > 0) sb.append(year);
        int count = total > 0 ? total : aired;
        sb.append(sb.length() > 0 ? ", " : "").append(kind());
        if (count > 0) sb.append(sb.length() > 0 ? ", " : "").append(com.mancat.app.L.f("%s chapters", count));
        if (!genres.isEmpty()) sb.append(sb.length() > 0 ? ", " : "").append(Genres.tr(genres.get(0)));
        return sb.toString();
    }

    public static final class Info {
        public final String source;
        public final int score;
        public final int duration;
        public final String start;
        public final String end;
        public final List<String> studios = new ArrayList<>();
        public final List<Cast> cast = new ArrayList<>();
        public final List<Staff> staff = new ArrayList<>();
        public final int chapters;
        public final int volumes;
        public final List<Show> similar = new ArrayList<>();
        public final List<Show> more = new ArrayList<>();

        public volatile boolean later;
        public volatile String similarTrace;
        public volatile boolean sitesLater;

        public synchronized void fill(List<Show> near, List<Show> wide) {
            if (!later) return;
            similar.addAll(near);
            more.addAll(wide);
            later = false;
        }

        Info(JsonObject o) {
            later = o.getBoolean("later", false);
            similarTrace = o.getString("similarTrace", null);
            JsonArray extra = o.getArray("more");
            if (extra != null) for (int i = 0; i < extra.size(); i++) {
                try {
                    more.add(new Show(extra.getObject(i)));
                } catch (RuntimeException ignored) {
                }
            }
            JsonArray sim = o.getArray("similar");
            if (sim != null) for (int i = 0; i < sim.size(); i++) {
                try {
                    similar.add(new Show(sim.getObject(i)));
                } catch (RuntimeException ignored) {
                }
            }
            source = o.getString("source", null);
            score = o.getInt("score", 0);
            duration = o.getInt("duration", 0);
            start = o.getString("start", null);
            end = o.getString("end", null);
            JsonArray st = o.getArray("studios");
            if (st != null) for (Object x : st) studios.add(String.valueOf(x));
            JsonArray c = o.getArray("cast");
            if (c != null) for (int i = 0; i < c.size(); i++) cast.add(new Cast(c.getObject(i)));
            JsonArray sf = o.getArray("staff");
            if (sf != null) for (int i = 0; i < sf.size(); i++) staff.add(new Staff(sf.getObject(i)));
            chapters = o.getInt("chapters", 0);
            volumes = o.getInt("volumes", 0);
        }
    }

    public static final class Staff {
        public final String name;
        public final String role;
        public final String image;
        public final int aid;

        Staff(JsonObject o) {
            aid = o.getInt("aid", 0);
            name = o.getString("name", "");
            role = o.getString("role", "");
            image = o.getString("image", null);
        }
    }

    public static final class Cast {
        public final String character;
        public final String characterImage;
        public final String characterNative;
        public final List<String> characterAlt = new ArrayList<>();
        public final boolean main;
        public final String actor;
        public final String actorNative;
        public final String actorImage;

        Cast(JsonObject o) {
            character = o.getString("character", "");
            characterImage = o.getString("characterImage", null);
            characterNative = o.getString("characterNative", null);
            JsonArray alt = o.getArray("characterAlt");
            if (alt != null) for (Object x : alt) if (x instanceof String && !((String) x).trim().isEmpty()) characterAlt.add((String) x);
            main = o.getBoolean("main", false);
            actor = o.getString("actor", null);
            actorNative = o.getString("actorNative", null);
            actorImage = o.getString("actorImage", null);
        }
    }

    public static final class Related {
        public final int id;
        public final boolean sequel;
        public final String title;
        public final int year;

        Related(JsonObject o) {
            id = o.getInt("id");
            sequel = "SEQUEL".equals(o.getString("relation", ""));
            title = clean(o.getString("title", ""));
            year = o.getInt("year", 0);
        }
    }

    public static final class Arc {
        public final String name;
        public final int from;
        public final int to;

        Arc(JsonObject o) {
            name = o.getString("name", "");
            from = o.getInt("from", 0);
            to = o.getInt("to", 0);
        }
    }

    public static final class Season {
        public final int id;
        public final String label;
        public final int year;
        public final boolean current;
        public final boolean movie;
        public final String poster;

        Season(JsonObject o) {
            movie = o.getBoolean("movie", false);
            poster = o.getString("poster", null);
            id = o.getInt("id");
            label = o.getString("label", "");
            year = o.getInt("year", 0);
            current = o.getBoolean("current", false);
        }
    }

    public String logoUrl(String size) {
        return Api.img(size, logo);
    }
}
