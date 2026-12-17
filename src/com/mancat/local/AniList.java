package com.mancat.local;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class AniList {

    static final String URL = "https://graphql.anilist.co";

    static final String NODE = "id type format status title { romaji english native } synonyms startDate { year month day } tags { name }";

    static final String FIELDS = "id idMal format status chapters volumes isAdult genres countryOfOrigin"
            + " title { romaji english native } synonyms startDate { year month day }"
            + " coverImage { extraLarge color } bannerImage description(asHtml:false) tags { name rank isMediaSpoiler isGeneralSpoiler isAdult }"
            + " relations { edges { relationType node { " + NODE + " } } }";

    static final String FORMATS = "format_in:[MANGA,ONE_SHOT],tag_not_in:[\"Boys' Love\"]";
    static final String ONE_SHOT = "One-Shot";
    private static final String ONE_SHOT_FORMATS = "format_in:[ONE_SHOT],tag_not_in:[\"Boys' Love\"]";


    static {
        Net.perMinuteLimit("graphql.anilist.co");
    }

    private AniList() {
    }

    static JsonObject query(String q, JsonObject variables) throws IOException {
        Object r = Net.json(URL, J.obj("query", q, "variables", variables), 0.5);
        JsonArray errors = J.a(r, "errors");
        if (!errors.isEmpty()) throw new IOException(J.s(errors.get(0), "message", "anilist error"));
        JsonObject data = J.oe(r, "data");
        dropBoysLove(data);
        return data;
    }

    static boolean boysLove(Object o) {
        if (!(o instanceof JsonObject)) return false;
        for (Object t : J.a((JsonObject) o, "tags")) {
            String n = t instanceof JsonObject ? J.s((JsonObject) t, "name") : String.valueOf(t);
            if ("Boys' Love".equals(n)) return true;
        }
        return false;
    }

    private static boolean wrapsBoysLove(Object o) {
        if (!(o instanceof JsonObject)) return false;
        for (Object v : ((JsonObject) o).values()) if (boysLove(v)) return true;
        return false;
    }

    private static void dropBoysLove(Object node) {
        if (node instanceof JsonObject) {
            for (Object v : ((JsonObject) node).values()) dropBoysLove(v);
        } else if (node instanceof JsonArray) {
            JsonArray a = (JsonArray) node;
            for (int i = a.size() - 1; i >= 0; i--) {
                Object e = a.get(i);
                if (boysLove(e) || wrapsBoysLove(e)) a.remove(i);
                else dropBoysLove(e);
            }
        }
    }

    static long[] key(JsonObject d) {
        return new long[]{J.i(d, "year", 9999), J.i(d, "month", 12), J.i(d, "day", 31)};
    }

    static int cmp(long[] a, long[] b) {
        for (int i = 0; i < 3; i++) if (a[i] != b[i]) return Long.compare(a[i], b[i]);
        return 0;
    }

    static boolean mature(JsonObject m) {
        if (J.b(m, "isAdult")) return true;
        for (Object g : J.a(m, "genres")) if ("Hentai".equals(g) || "Ecchi".equals(g)) return true;
        return false;
    }

    static boolean hasGenre(JsonObject m, String g) {
        return J.a(m, "genres").contains(g);
    }

    static JsonObject adaptation(JsonObject m) {
        JsonObject best = null;
        for (Object e : J.a(J.o(m, "relations"), "edges")) {
            JsonObject n = J.oe(e, "node");
            if (!"ANIME".equals(J.s(n, "type"))) continue;
            String f = J.s(n, "format");
            if (!"TV".equals(f) && !"ONA".equals(f) && !"TV_SHORT".equals(f)) continue;
            if ("NOT_YET_RELEASED".equals(J.s(n, "status"))) continue;
            if (!"ADAPTATION".equals(J.s(e, "relationType")) && best != null) continue;
            if (best == null || AniList.cmp(key(J.o(n, "startDate")), key(J.o(best, "startDate"))) < 0) best = n;
        }
        return best;
    }

    static JsonArray hidden() throws IOException {
        int since = (java.time.LocalDate.now().getYear() - 6) * 10000;
        String q = "query($p:Int,$s:FuzzyDateInt){Page(page:$p,perPage:50){media(type:MANGA,status:RELEASING,isAdult:false," + FORMATS
                + ",startDate_greater:$s,popularity_lesser:25000,sort:TRENDING_DESC){" + FIELDS + " description(asHtml:false)}}}";
        JsonArray out = new JsonArray();
        for (int p = 1; p <= 2; p++) out.addAll(J.a(J.o(query(q, J.obj("p", p, "s", since)), "Page"), "media"));
        return out;
    }

    static JsonArray releasing(int pages) throws IOException {
        String q = "query($p:Int){Page(page:$p,perPage:50){media(type:MANGA,status:RELEASING,isAdult:false," + FORMATS + ",sort:TRENDING_DESC){" + FIELDS + " description(asHtml:false)}}}";
        JsonArray out = new JsonArray();
        for (int p = 1; p <= pages; p++) out.addAll(J.a(J.o(query(q, J.obj("p", p)), "Page"), "media"));
        return out;
    }

    static final Map<String, String[]> TAGS = new HashMap<>();
    static final java.util.Set<String> ADULT = new java.util.HashSet<>(Arrays.asList("Ahegao", "Amputation", "Anal Sex", "Armpits",
            "Ashikoki", "Asphyxiation", "Bondage", "Boobjob", "Cervix Penetration", "Cumflation", "Cunnilingus", "DILF", "Deepthroat",
            "Defloration", "Double Penetration", "Erotic Piercings", "Exhibitionism", "Facial", "Feet", "Fellatio", "Femdom", "Fingering",
            "Fisting", "Group Sex", "Hair Pulling", "Handjob", "Human Pet", "Hypersexuality", "Irrumatio", "Lactation", "Large Breasts",
            "MILF", "Masochism", "Masturbation", "Mating Press", "Nakadashi", "Netorare", "Netorase", "Netori", "Oyakodon", "Pet Play",
            "Prostitution", "Public Sex", "Rape", "Rimjob", "Sadism", "Scat", "Sex Toys", "Shimaidon", "Sixty-nine", "Squirting",
            "Strap-on", "Sumata", "Swapping", "Sweat", "Tentacles", "Threesome", "Virginity", "Vore", "Voyeur", "Watersports",
            "Futanari", "Male Pregnancy", "Omegaverse", "Scissoring", "Flat Chest", "Zoophilia"));
    private static final Map<String, Integer> SEEN = new HashMap<>();

    static {
        Object[] seen = {
            "g:Romance", 791, "g:Drama", 585, "Male Protagonist", 557, "Full Color", 490, "Nudity", 460, "Boys' Love", 439,
            "g:Hentai", 342, "Primarily Adult Cast", 265, "g:Comedy", 259, "Heterosexual", 238, "Female Harem", 218,
            "Large Breasts", 176, "g:Fantasy", 175, "Rape", 161, "g:Ecchi", 160, "Anal Sex", 139, "Fellatio", 135,
            "Primarily Male Cast", 131, "Female Protagonist", 123, "g:Supernatural", 120, "Love Triangle", 119, "Age Gap", 110,
            "Work", 108, "g:Slice of Life", 102, "Nakadashi", 101, "Seinen", 100, "Long Strip", 100, "College", 100, "School", 96,
            "Defloration", 92, "LGBTQ+ Themes", 91, "g:Action", 89, "MILF", 88, "Masturbation", 74, "g:Psychological", 72,
            "Yandere", 66, "Virginity", 65, "Threesome", 64, "Primarily Female Cast", 63, "Sadism", 62, "Revenge", 60,
            "Cunnilingus", 60, "Tragedy", 59, "Bisexual", 56, "Isekai", 56, "Netori", 55, "Omegaverse", 55, "Ahegao", 52,
            "Tsundere", 49, "Masochism", 48, "Netorare", 47, "g:Adventure", 47, "Yuri", 47, "Polyamorous", 46, "Public Sex", 46,
            "Group Sex", 42, "Magic", 40, "Bondage", 40, "Femdom", 40, "Prostitution", 39, "Teacher", 39, "Bullying", 37,
            "Crime", 36, "Urban", 35, "Slavery", 34, "Gore", 32, "Demons", 32, "Boobjob", 31, "Sex Toys", 31, "Historical", 30,
            "Inseki", 30, "Foreign", 30, "Deepthroat", 29, "Human Pet", 28, "Incest", 27, "Tanned Skin", 27, "Blackmail", 26,
            "Squirting", 25, "Exhibitionism", 25, "Super Power", 25, "Office Lady", 25, "Time Skip", 24, "g:Horror", 24,
            "g:Mystery", 24, "Kemonomimi", 24, "Handjob", 23, "Office", 23, "Succubus", 22, "g:Sci-Fi", 20, "Acting", 20,
            "Anthology", 20, "g:Thriller", 19, "Primarily Teen Cast", 19, "Anti-Hero", 19, "Crossdressing", 19, "Drugs", 19,
            "Amnesia", 18, "Yakuza", 18, "Elf", 18, "Rural", 16, "Pregnancy", 16, "Family Life", 16, "Cohabitation", 16,
            "Coming of Age", 15, "Reincarnation", 15, "Fingering", 15, "Drawing", 15, "DILF", 15, "Monster Girl", 15, "Chibi", 15,
            "Torture", 14, "Suicide", 14, "Hypersexuality", 14, "Gyaru", 14, "Delinquents", 14, "g:Sports", 14, "Gangs", 14,
            "Twins", 14, "Mafia", 14, "Facial", 14, "Unrequited Love", 13, "Ensemble Cast", 13, "Tomboy", 13, "Maids", 13,
            "Urban Fantasy", 13, "Shapeshifting", 13, "Assassins", 12, "Time Manipulation", 12, "Body Horror", 12, "Kuudere", 12,
            "School Club", 12, "Vampire", 12, "Ghost", 12, "Disability", 11, "Feet", 11, "Surreal Comedy", 11,
            "Male Pregnancy", 11, "Idol", 11, "Photography", 11, "Ero Guro", 10, "Gods", 10, "Military", 10, "Netorase", 10,
            "Scissoring", 10, "Josei", 10, "Video Games", 10, "Tentacles", 10
        };
        for (int i = 0; i < seen.length; i += 2) SEEN.put((String) seen[i], (Integer) seen[i + 1]);
    }

    static double idf(String key) {
        Integer n = SEEN.get(key);
        return Math.log(1000.0 / ((n == null ? 5 : n) + 1));
    }

    static {
        for (String t : new String[]{"Isekai", "School", "Shounen", "Shoujo", "Seinen", "Josei", "Military", "Historical", "Martial Arts",
                "Super Power", "Vampire", "Time Loop", "Time Manipulation", "Survival", "Magic", "Gore", "Idol", "Iyashikei", "Zombie",
                "Detective", "Revenge", "Villainess", "Video Games", "Food", "Samurai", "Ninja", "Demons", "Space", "Post-Apocalyptic",
                "Dungeon", "Tragedy", "Reincarnation", "Murim", "Cultivation", "Full Color", "Long Strip"}) TAGS.put(t, new String[]{t});
        TAGS.put("Harem", new String[]{"Female Harem"});
        TAGS.put("Reverse Harem", new String[]{"Male Harem"});
    }

    static final java.util.Set<String> GENRES = new java.util.HashSet<>(Arrays.asList("Action", "Adventure", "Comedy", "Drama", "Ecchi",
            "Fantasy", "Hentai", "Horror", "Mahou Shoujo", "Mecha", "Music", "Mystery", "Psychological", "Romance", "Sci-Fi",
            "Slice of Life", "Sports", "Supernatural", "Thriller"));

    static final java.util.Set<String> GENERAL = new java.util.HashSet<>(Arrays.asList("Male Protagonist", "Female Protagonist",
            "Primarily Adult Cast", "Primarily Teen Cast", "Primarily Child Cast", "Primarily Male Cast", "Primarily Female Cast",
            "Ensemble Cast", "Full Color", "Long Strip", "Episodic", "Anthology", "Award Winning", "Web Manga", "Web Comic", "Official Colored",
            "Fan Colored", "Adaptation", "User Created", "Self-Published", "Oneshot", "Sexual Violence"));

    static final java.util.Set<String> KEEP = new java.util.HashSet<>(Arrays.asList("Ecchi", "Tomboy", "Isekai", "Henshin",
            "Iyashikei", "Kuudere", "Tsundere", "Yandere", "Chuunibyou", "Gyaru", "Ojou-sama", "Kemonomimi", "Otaku Culture", "Idol",
            "Shounen", "Seinen", "Shoujo", "Josei", "Mahou Shoujo", "Mecha", "Cultivation", "Murim", "Wuxia", "Yakuza", "Ninja",
            "Samurai", "Maids", "Harem", "Female Harem", "Male Harem", "Mixed Gender Harem", "Reverse Harem", "Villainess", "Kaiju",
            "Tokusatsu", "Super Robot", "Real Robot", "Shogi", "Go", "Mahjong", "Karuta", "Otome Game", "Femboy", "Femdom", "Cosplay",
            "Bishounen", "Battle Royale", "Gender Bending", "Crossdressing", "Yuri", "Boys' Love", "Shounen Ai", "Shoujo Ai", "Kabuki",
            "Rakugo", "Ero Guro", "Oiran", "Onsen", "Youkai", "Ojou", "Fujoshi", "Lolita Fashion",
            "Manhwa", "Manhua", "Webtoon", "Light Novel", "Visual Novel", "Esports",
            "Sumo"));

    static boolean flagged(JsonObject m) {
        JsonArray t = J.a(m, "tags");
        return t.isEmpty() || !(t.get(0) instanceof JsonObject) || ((JsonObject) t.get(0)).containsKey("isMediaSpoiler");
    }

    static List<String> topics(JsonObject m) {
        List<JsonObject> keep = new ArrayList<>();
        List<JsonObject> weak = new ArrayList<>();
        boolean adult = mature(m);
        for (Object o : J.a(m, "tags")) {
            if (!(o instanceof JsonObject)) continue;
            JsonObject t = (JsonObject) o;
            String n = t.getString("name", null);
            if (n == null || "Heterosexual".equals(n) || !t.containsKey("isMediaSpoiler") || t.getBoolean("isMediaSpoiler", true) || t.getBoolean("isGeneralSpoiler", false)) continue;
            if (t.getBoolean("isAdult", true) && !(adult && ADULT.contains(n))) continue;
            if (GENERAL.contains(n) || t.getInt("rank", 0) < 20) continue;
            if (t.getInt("rank", 0) < 50) weak.add(t);
            else keep.add(t);
        }
        keep.sort((a, b) -> b.getInt("rank", 0) - a.getInt("rank", 0));
        if (keep.size() < 3) {
            weak.sort((a, b) -> b.getInt("rank", 0) - a.getInt("rank", 0));
            for (JsonObject t : weak) if (keep.size() < 4) keep.add(t);
        }
        List<String> out = new ArrayList<>();
        for (JsonObject t : keep) if (out.size() < 16) out.add(t.getString("name"));
        if (!out.contains(FEMDOM_SAFE) && dominant(m)) out.add(Math.min(out.size(), 3), FEMDOM_SAFE);
        return out;
    }

    static final String FEMDOM_SAFE = "Female Domination";
    private static final java.util.regex.Pattern BOSSY = java.util.regex.Pattern.compile(
            "(?i)\\b(possessive|domineering|bossy|dominan(t|ce)|dominat(e|es|ed|ing)|won'?t let (him|me) go|take responsibility|claim(ed|s)? him|(her|their) (pet|property|toy|plaything)|under her thumb|at (her|their) mercy|wrapped around her finger|push(es|ed)? (him|me) around|(dote|doting) on (him|me) (obsessively|possessively)|lock(s|ed)? (him|me) (up|away)|confine(s|d)? (him|me))\\b");

    static boolean dominant(JsonObject m) {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (Object o : J.a(m, "tags")) {
            if (o instanceof JsonObject) {
                JsonObject t = (JsonObject) o;
                if (t.getInt("rank", 100) >= 20 && !t.getBoolean("isMediaSpoiler", false)) names.add(t.getString("name", ""));
            } else if (o != null) names.add(String.valueOf(o));
        }
        for (Object o : J.a(m, "topics")) names.add(String.valueOf(o));
        if (!names.contains("Male Protagonist") || names.contains("Boys' Love") || !(names.contains("Female Harem") || names.contains("Primarily Female Cast") || names.contains("Yandere"))) return false;
        String d = J.s(m, "description");
        return d != null && BOSSY.matcher(d).find();
    }

    static final Map<String, String> COUNTRY = new HashMap<>();

    static {
        COUNTRY.put("Manga", "JP");
        COUNTRY.put("Manhwa", "KR");
        COUNTRY.put("Manhua", "CN");
    }

    static JsonObject staffWorks(int page, String who) throws IOException {
        boolean byId = who.startsWith("id:");
        String q = "query($p:Int," + (byId ? "$i:Int" : "$s:String") + "){Staff(" + (byId ? "id:$i" : "search:$s")
                + "){staffMedia(type:MANGA,sort:POPULARITY_DESC,page:$p,perPage:30){pageInfo{hasNextPage} nodes{" + FIELDS + " popularity}}}}";
        JsonObject vars = J.obj("p", page);
        if (byId) vars.put("i", Integer.parseInt(who.substring(3)));
        else vars.put("s", who);
        JsonObject sm = J.oe(J.oe(query(q, vars), "Staff"), "staffMedia");
        JsonArray media = new JsonArray();
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        for (Object o : J.a(sm, "nodes")) {
            String f = J.s(o, "format");
            if (!"MANGA".equals(f) && !"ONE_SHOT".equals(f)) continue;
            if (!seen.add(J.i(o, "id", 0))) continue;
            media.add(o);
        }
        return J.obj("pageInfo", J.oe(sm, "pageInfo"), "media", media);
    }

    static JsonObject browse(int page, String query, String genre, String sort) throws IOException {
        if (genre.startsWith("staff:")) return staffWorks(page, genre.substring(6));
        JsonObject vars = J.obj("p", page);
        StringBuilder head = new StringBuilder("$p:Int");
        String args = args("", query, genre, sort, head, vars);
        String q = "query(" + head + "){Page(page:$p,perPage:30){pageInfo{hasNextPage} media(" + args + "){" + FIELDS + " popularity}}}";
        return J.oe(query(q, vars), "Page");
    }

    static Map<Integer, JsonArray> findTitles(List<String> titles) throws IOException {
        Map<Integer, JsonArray> out = new HashMap<>();
        if (titles.isEmpty()) return out;
        JsonObject vars = new JsonObject();
        StringBuilder head = new StringBuilder();
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < titles.size(); i++) {
            head.append(i == 0 ? "" : ",").append("$t").append(i).append(":String");
            vars.put("t" + i, titles.get(i));
            body.append(" a").append(i).append(":Page(perPage:3){media(search:$t").append(i)
                    .append(",type:MANGA){id title{romaji english native} synonyms}}");
        }
        JsonObject data = query("query(" + head + "){" + body + "}", vars);
        for (int i = 0; i < titles.size(); i++) out.put(i, J.a(J.o(data, "a" + i), "media"));
        return out;
    }

    static JsonObject browseMany(List<String[]> asks) throws IOException {
        JsonObject vars = new JsonObject();
        StringBuilder head = new StringBuilder();
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < asks.size(); i++) {
            StringBuilder h = new StringBuilder();
            String args = args(String.valueOf(i), "", asks.get(i)[0], asks.get(i)[1], h, vars);
            head.append(h);
            body.append(" a").append(i).append(":Page(page:1,perPage:30){pageInfo{hasNextPage} media(").append(args).append("){").append(FIELDS).append(" popularity}}");
        }
        String q = (head.length() > 0 ? "query(" + head.substring(1) + "){" : "query{") + body + "}";
        return query(q, vars);
    }

    private static String many(String n, String query, String genre, String order, StringBuilder head, JsonObject vars) {
        List<String> parts = Arrays.asList(genre.split("\\|"));
        boolean adult = false;
        boolean ecchi = false;
        for (String p : parts) {
            if ("Hentai".equals(p) || ADULT.contains(p)) adult = true;
            if ("Ecchi".equals(p)) ecchi = true;
        }
        String filter = adult ? "isAdult:true" : ecchi ? "isAdult:false,genre_not_in:[\"Hentai\"]" : "isAdult:false,genre_not_in:[\"Hentai\",\"Ecchi\"]";
        StringBuilder args = new StringBuilder("type:MANGA," + filter + "," + (parts.contains(ONE_SHOT) ? ONE_SHOT_FORMATS : FORMATS) + ",sort:" + order);
        if ("START_DATE_DESC".equals(order)) args.append(",startDate_lesser:").append(new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT).format(new java.util.Date(System.currentTimeMillis() + 86400000L)));
        JsonArray genres = new JsonArray();
        JsonArray tags = new JsonArray();
        String country = null;
        String status = null;
        for (String p : parts) {
            if (ONE_SHOT.equals(p)) continue;
            if (p.startsWith("status:")) status = p.substring(7);
            else if (COUNTRY.containsKey(p)) country = COUNTRY.get(p);
            else if (GENRES.contains(p)) genres.add(p);
            else if (TAGS.containsKey(p)) tags.add(TAGS.get(p)[0]);
            else if (!p.isEmpty()) tags.add(p);
        }
        if (!query.isEmpty()) {
            args.append(",search:$q").append(n);
            head.append(",$q").append(n).append(":String");
            vars.put("q" + n, query);
        }
        if (status != null) {
            args.append(",status:$s").append(n);
            head.append(",$s").append(n).append(":MediaStatus");
            vars.put("s" + n, status);
        }
        if (country != null) {
            args.append(",countryOfOrigin:$c").append(n);
            head.append(",$c").append(n).append(":CountryCode");
            vars.put("c" + n, country);
        }
        if (!genres.isEmpty()) {
            args.append(",genre_in:$g").append(n);
            head.append(",$g").append(n).append(":[String]");
            vars.put("g" + n, genres);
        }
        if (!tags.isEmpty()) {
            args.append(",tag_in:$t").append(n).append(",minimumTagRank:60");
            head.append(",$t").append(n).append(":[String]");
            vars.put("t" + n, tags);
        }
        return args.toString();
    }

    private static String args(String n, String query, String genre, String sort, StringBuilder head, JsonObject vars) {
        String order;
        if (!query.isEmpty() && sort.isEmpty()) order = "POPULARITY_DESC";
        else if ("score".equals(sort)) order = "SCORE_DESC";
        else if ("title".equals(sort)) order = "TITLE_ROMAJI";
        else if ("popular".equals(sort)) order = "POPULARITY_DESC";
        else if ("new".equals(sort)) order = "START_DATE_DESC";
        else order = "TRENDING_DESC";
        if (genre.contains("|") || genre.startsWith("status:")) return many(n, query, genre, order, head, vars);
        String filter = "Hentai".equals(genre) || ADULT.contains(genre) ? "isAdult:true" : "Ecchi".equals(genre) ? "isAdult:false,genre_not_in:[\"Hentai\"]" : !query.isEmpty() && genre.isEmpty() ? "" : "isAdult:false,genre_not_in:[\"Hentai\",\"Ecchi\"]";
        StringBuilder args = new StringBuilder("type:MANGA," + (filter.isEmpty() ? "" : filter + ",") + (ONE_SHOT.equals(genre) ? ONE_SHOT_FORMATS : FORMATS) + ",sort:" + order);
        if (ONE_SHOT.equals(genre)) genre = "";
        if ("new".equals(sort) && query.isEmpty()) {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT);
            long now = System.currentTimeMillis();
            if (genre.isEmpty()) args.append(",startDate_greater:").append(f.format(new java.util.Date(now - 365L * 86400000L)));
            args.append(",startDate_lesser:").append(f.format(new java.util.Date(now + 86400000L)));
            if (genre.isEmpty()) args.append(",popularity_greater:300");
        }
        if (!query.isEmpty()) {
            args.append(",search:$q").append(n);
            head.append(",$q").append(n).append(":String");
            vars.put("q" + n, query);
        }
        if (COUNTRY.containsKey(genre)) {
            args.append(",countryOfOrigin:$c").append(n);
            head.append(",$c").append(n).append(":CountryCode");
            vars.put("c" + n, COUNTRY.get(genre));
        } else if (TAGS.containsKey(genre)) {
            args.append(",tag_in:$g").append(n).append(",minimumTagRank:75");
            head.append(",$g").append(n).append(":[String]");
            JsonArray g = new JsonArray();
            g.addAll(Arrays.asList(TAGS.get(genre)));
            vars.put("g" + n, g);
        } else if (!genre.isEmpty() && !GENRES.contains(genre)) {
            args.append(",tag_in:$g").append(n).append(",minimumTagRank:60");
            head.append(",$g").append(n).append(":[String]");
            JsonArray g = new JsonArray();
            g.add(genre);
            vars.put("g" + n, g);
        } else if (!genre.isEmpty()) {
            args.append(",genre:$g").append(n);
            head.append(",$g").append(n).append(":String");
            vars.put("g" + n, genre);
        }
        return args.toString();
    }

    static JsonArray recommendations(List<Integer> ids) throws IOException {
        return recommendations(ids, 12);
    }

    static JsonArray genrePopular(List<String> genres, boolean adult) throws IOException {
        String args = "type:MANGA," + (adult ? "" : "isAdult:false,genre_not_in:[\"Hentai\"],") + "genre_in:$g," + FORMATS + ",sort:POPULARITY_DESC";
        String q = "query($g:[String]){Page(perPage:40){media(" + args + "){id format status isAdult genres tags{name}}}}";
        JsonArray g = new JsonArray();
        g.addAll(genres);
        return J.a(J.o(query(q, J.obj("g", g)), "Page"), "media");
    }

    static JsonArray hentaiLike(List<String> tags) throws IOException {
        String head = tags.isEmpty() ? "" : "($t:[String])";
        String args = "type:MANGA,isAdult:true,genre_in:[\"Hentai\"]," + (tags.isEmpty() ? "" : "tag_in:$t,") + FORMATS + ",sort:POPULARITY_DESC";
        String q = "query" + head + "{Page(perPage:50){media(" + args + "){id format status isAdult genres tags{name rank}}}}";
        JsonArray t = new JsonArray();
        t.addAll(tags);
        return J.a(J.o(query(q, tags.isEmpty() ? new JsonObject() : J.obj("t", t)), "Page"), "media");
    }

    static JsonArray recommendations(List<Integer> ids, int per) throws IOException {
        String q = "query($ids:[Int]){Page(perPage:50){media(id_in:$ids,type:MANGA){id isAdult genres tags{name rank} recommendations(sort:RATING_DESC,perPage:" + per + "){nodes{rating "
                + "mediaRecommendation{id type format isAdult genres status tags{name}}}}}}}";
        return J.a(J.o(query(q, J.obj("ids", ints(ids))), "Page"), "media");
    }

    static String description(int id) throws IOException {
        String q = "query($id:Int){Media(id:$id,type:MANGA){description(asHtml:false)}}";
        return J.s(J.oe(query(q, J.obj("id", id)), "Media"), "description", "");
    }

    static JsonObject details(int id) throws IOException {
        String q = "query($id:Int){Media(id:$id,type:MANGA){description(asHtml:false) genres countryOfOrigin averageScore chapters volumes startDate { year month day } endDate { year month day }"
                + " idMal staff(sort: [RELEVANCE], perPage: 6) { edges { role node { id name { full native } image { large } } } }"
                + " characters(sort: [ROLE, RELEVANCE], perPage: 18) { edges { role node { name { full native alternative } image { large } } } }"
                + " recommendations(sort: [RATING_DESC], perPage: 18) { nodes { rating mediaRecommendation { id idMal type format status chapters volumes isAdult genres countryOfOrigin"
                + " title { romaji english native } synonyms startDate { year month day } coverImage { extraLarge color } tags { name } } } }}}";
        return J.oe(query(q, J.obj("id", id)), "Media");
    }

    static JsonArray adultTagged(List<String> tags, int page) throws IOException {
        String q = "query($t:[String]){Page(page:" + Math.max(1, page) + ",perPage:50){media(type:MANGA,isAdult:true,tag_in:$t,minimumTagRank:50," + FORMATS + ",sort:POPULARITY_DESC){id idMal type format status chapters volumes isAdult genres countryOfOrigin"
                + " title { romaji english native } synonyms startDate { year month day } coverImage { extraLarge color } tags { name rank }}}}";
        JsonArray t = new JsonArray();
        t.addAll(tags);
        return J.a(J.oe(query(q, J.obj("t", t)), "Page"), "media");
    }

    static JsonArray adultGenres(JsonArray genres, String country) throws IOException {
        JsonArray g = new JsonArray();
        for (Object x : genres) if (g.size() < 2 && !"Hentai".equals(x)) g.add(x);
        JsonObject vars = new JsonObject();
        StringBuilder head = new StringBuilder();
        StringBuilder args = new StringBuilder("type:MANGA,isAdult:true," + FORMATS + ",sort:POPULARITY_DESC");
        if (!g.isEmpty()) {
            head.append(",$g:[String]");
            args.append(",genre_in:$g");
            vars.put("g", g);
        }
        if (country != null && !country.isEmpty()) {
            head.append(",$c:CountryCode");
            args.append(",countryOfOrigin:$c");
            vars.put("c", country);
        }
        String q = (head.length() > 0 ? "query(" + head.substring(1) + ")" : "query") + "{Page(page:1,perPage:50){media(" + args
                + "){id idMal type format status chapters volumes isAdult genres countryOfOrigin title { romaji english native } synonyms startDate { year month day } coverImage { extraLarge color } tags { name rank }}}}";
        return J.a(J.oe(query(q, vars), "Page"), "media");
    }

    static JsonArray alike(JsonArray genres, String country) throws IOException {
        return alike(genres, country, 1);
    }

    static JsonArray alike(JsonArray genres, String country, int page) throws IOException {
        boolean ecchi = genres.contains("Ecchi");
        JsonArray g = new JsonArray();
        if (ecchi) g.add("Ecchi");
        for (Object x : genres) if (g.size() < 2 && !"Hentai".equals(x) && !"Ecchi".equals(x)) g.add(x);
        JsonObject vars = J.obj("g", g);
        String head = "$g:[String]";
        String args = "type:MANGA,isAdult:false,genre_not_in:" + (ecchi ? "[\"Hentai\"]" : "[\"Hentai\",\"Ecchi\"]") + ",genre_in:$g," + FORMATS + ",sort:POPULARITY_DESC";
        if (country != null && !country.isEmpty()) {
            head += ",$c:CountryCode";
            args += ",countryOfOrigin:$c";
            vars.put("c", country);
        }
        String q = "query(" + head + "){Page(page:" + Math.max(1, page) + ",perPage:30){media(" + args + "){id idMal type format status chapters volumes isAdult genres countryOfOrigin"
                + " title { romaji english native } synonyms startDate { year month day } coverImage { extraLarge color } tags { name }}}}";
        return J.a(J.oe(query(q, vars), "Page"), "media");
    }

    static JsonArray popular() throws IOException {
        String q = "query{Page(perPage:30){media(type:MANGA,isAdult:false,genre_not_in:[\"Hentai\",\"Ecchi\"]," + FORMATS + ",sort:POPULARITY_DESC){" + FIELDS + "}}}";
        return J.a(J.o(query(q, new JsonObject()), "Page"), "media");
    }

    static List<Integer> ecchiPopular() throws IOException {
        String q = "query{Page(perPage:30){media(type:MANGA,isAdult:false,genre:\"Ecchi\",genre_not_in:[\"Hentai\"]," + FORMATS + ",sort:TRENDING_DESC){id genres}}}";
        List<Integer> out = new java.util.ArrayList<>();
        for (Object m : J.a(J.o(query(q, new JsonObject()), "Page"), "media")) if (!hasGenre((JsonObject) m, "Hentai")) out.add(J.i(m, "id", 0));
        return out;
    }

    static Map<Integer, JsonObject> media(List<Integer> ids) throws IOException {
        Map<Integer, JsonObject> out = new HashMap<>();
        for (int k = 0; k < ids.size(); k += 50) {
            String q = "query($ids:[Int]){Page(perPage:50){media(id_in:$ids,type:MANGA){" + FIELDS + "}}}";
            for (Object m : J.a(J.o(query(q, J.obj("ids", ints(ids.subList(k, Math.min(ids.size(), k + 50))))), "Page"), "media")) {
                out.put(J.i(m, "id", 0), (JsonObject) m);
            }
        }
        return out;
    }

    static Map<Integer, JsonObject> byMal(List<Integer> mal) throws IOException {
        Map<Integer, JsonObject> out = new HashMap<>();
        for (int k = 0; k < mal.size(); k += 50) {
            String q = "query($ids:[Int]){Page(perPage:50){media(idMal_in:$ids,type:MANGA){" + FIELDS + "}}}";
            for (Object m : J.a(J.o(query(q, J.obj("ids", ints(mal.subList(k, Math.min(mal.size(), k + 50))))), "Page"), "media")) {
                int key = J.i(m, "idMal", 0);
                if (key > 0) out.put(key, (JsonObject) m);
            }
        }
        return out;
    }

    static JsonArray byIds(List<Integer> ids) throws IOException {
        JsonArray a = new JsonArray();
        a.addAll(ids);
        String q = "query($ids:[Int]){Page(perPage:25){media(id_in:$ids,type:MANGA," + FORMATS + "){" + FIELDS + "}}}";
        JsonArray got = J.a(J.o(query(q, J.obj("ids", a)), "Page"), "media");
        JsonArray out = new JsonArray();
        for (Integer id : ids) for (Object o : got) if (J.i(o, "id", 0) == id) out.add(o);
        return out;
    }

    static JsonArray search(String text, int perPage) throws IOException {
        String q = "query($q:String){Page(perPage:" + perPage + "){media(type:MANGA,search:$q,sort:SEARCH_MATCH," + FORMATS + "){" + FIELDS + " popularity}}}";
        return J.a(J.o(query(q, J.obj("q", text)), "Page"), "media");
    }

    static LocalDate startDate(JsonObject m) {
        JsonObject d = J.o(m, "startDate");
        if (J.n(d, "year") == null) return null;
        try {
            return LocalDate.of(J.i(d, "year", 1), J.i(d, "month", 1), J.i(d, "day", 1));
        } catch (Exception e) {
            return null;
        }
    }

    private static JsonArray ints(List<Integer> ids) {
        JsonArray a = new JsonArray();
        a.addAll(ids);
        return a;
    }
}
