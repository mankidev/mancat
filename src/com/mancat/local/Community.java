package com.mancat.local;

import com.grack.nanojson.JsonArray;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Community {

    private static final long TTL = 7L * 86400;
    private static final Pattern PAIR = Pattern.compile("recommendations/manga/(\\d+)-(\\d+)");
    private static final Pattern BY = Pattern.compile("Recommended by [^<]*?(?:and (\\d+) users?)?\\s*\\.?\\s*</li>");
    private static final Map<String, String> PAGE = new HashMap<>();

    static {
        PAGE.put("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130 Mobile Safari/537.36");
        PAGE.put("Accept", "text/html");
    }

    private Community() {
    }

    static List<int[]> mal(Store store, int malId) {
        List<int[]> out = new ArrayList<>();
        if (malId <= 0) return out;
        String key = "malrec1:" + malId;
        Object hit = store.get(key, TTL);
        JsonArray rows;
        if (hit instanceof JsonArray) rows = (JsonArray) hit;
        else {
            rows = new JsonArray();
            try {
                String html = new String(Net.raw("https://myanimelist.net/manga/" + malId + "/x/userrecs", null, PAGE, 1, 2), StandardCharsets.UTF_8);
                String[] boxes = html.split("class=\"box-unit1\"");
                for (int i = 1; i < boxes.length && rows.size() < 25; i++) {
                    Matcher m = PAIR.matcher(boxes[i]);
                    if (!m.find()) continue;
                    int a = Integer.parseInt(m.group(1));
                    int b = Integer.parseInt(m.group(2));
                    int other = a == malId ? b : a;
                    Matcher v = BY.matcher(boxes[i]);
                    int votes = 1;
                    if (v.find() && v.group(1) != null) votes += Integer.parseInt(v.group(1));
                    JsonArray r = new JsonArray();
                    r.add(other);
                    r.add(votes);
                    rows.add(r);
                }
                store.put(key, rows);
            } catch (IOException | RuntimeException e) {
                return out;
            }
        }
        for (Object o : rows) {
            JsonArray r = (JsonArray) o;
            out.add(new int[]{r.getInt(0), r.getInt(1)});
        }
        return out;
    }

    static List<Object[]> muCategories(Store store, String oldId) {
        List<Object[]> out = new ArrayList<>();
        if (oldId == null || oldId.isEmpty()) return out;
        long id;
        try {
            id = oldId.matches("\\d{6,}") ? Long.parseLong(oldId) : Long.parseLong(oldId, 36);
        } catch (NumberFormatException e) {
            return out;
        }
        String key = "mucat1:" + id;
        Object hit = store.get(key, 7L * 86400);
        JsonArray rows;
        if (hit instanceof JsonArray) rows = (JsonArray) hit;
        else {
            rows = new JsonArray();
            try {
                Object r = com.grack.nanojson.JsonParser.any().from(new String(Net.raw("https://api.mangaupdates.com/v1/series/" + id, null, null, 4, 2), StandardCharsets.UTF_8));
                for (Object o : J.a(r, "categories")) {
                    String name = J.s(o, "category");
                    if (name == null || name.isEmpty()) continue;
                    JsonArray x = new JsonArray();
                    x.add(name);
                    x.add(J.i(o, "votes", 0));
                    rows.add(x);
                }
                store.put(key, rows);
            } catch (Exception e) {
                return out;
            }
        }
        for (Object o : rows) {
            JsonArray x = (JsonArray) o;
            out.add(new Object[]{x.getString(0), x.getInt(1)});
        }
        out.sort((a, b) -> (Integer) b[1] - (Integer) a[1]);
        return out;
    }

    static List<String> muSearch(Store store, List<String> categories, String genre, int page) {
        String key = "musearch2:" + categories + ":" + genre + ":" + page;
        Object hit = store.get(key, 3L * 86400);
        List<String> out = new ArrayList<>();
        if (hit instanceof JsonArray) {
            for (Object o : (JsonArray) hit) out.add(String.valueOf(o));
            return out;
        }
        try {
            com.grack.nanojson.JsonObject body = J.obj("category", new JsonArray(categories), "orderby", "rating", "perpage", 25, "page", page,
                    "exclude_category", new JsonArray(java.util.Arrays.asList("Shota", "Loli", "Lolicon", "Shotacon", "Child Abuse")));
            if (genre != null) body.put("genre", new JsonArray(java.util.Collections.singletonList(genre)));
            if (!"Hentai".equals(genre)) body.put("exclude_genre", new JsonArray(java.util.Collections.singletonList("Hentai")));
            Object r = com.grack.nanojson.JsonParser.any().from(new String(Net.raw("https://api.mangaupdates.com/v1/series/search", body, null, 2, 2), StandardCharsets.UTF_8));
            JsonArray titles = new JsonArray();
            for (Object o : J.a(r, "results")) {
                String t = J.s(J.o(o, "record"), "title");
                if (t != null && !t.isEmpty()) titles.add(t);
            }
            store.put(key, titles);
            for (Object o : titles) out.add(String.valueOf(o));
        } catch (Exception ignored) {
        }
        return out;
    }

    static List<Object[]> mangaUpdates(Store store, String oldId) {
        List<Object[]> out = new ArrayList<>();
        if (oldId == null || oldId.isEmpty()) return out;
        long id;
        try {
            id = oldId.matches("\\d{6,}") ? Long.parseLong(oldId) : Long.parseLong(oldId, 36);
        } catch (NumberFormatException e) {
            return out;
        }
        String key = "murec1:" + id;
        Object hit = store.get(key, TTL);
        JsonArray rows;
        if (hit instanceof JsonArray) rows = (JsonArray) hit;
        else {
            rows = new JsonArray();
            try {
                Object r = com.grack.nanojson.JsonParser.any().from(new String(Net.raw("https://api.mangaupdates.com/v1/series/" + id, null, null, 2, 2), StandardCharsets.UTF_8));
                for (Object o : J.a(r, "recommendations")) {
                    String name = J.s(o, "series_name");
                    if (name == null || name.isEmpty()) continue;
                    JsonArray x = new JsonArray();
                    x.add(name);
                    x.add(J.i(o, "weight", 1));
                    rows.add(x);
                }
                store.put(key, rows);
            } catch (Exception e) {
                return out;
            }
        }
        for (Object o : rows) {
            JsonArray x = (JsonArray) o;
            out.add(new Object[]{x.getString(0), x.getInt(1)});
        }
        return out;
    }

    private static final Pattern STACK_ID = Pattern.compile("myanimelist\\.net/stacks/(\\d+)");
    private static final Pattern STACK_TITLE = Pattern.compile("<li class=\"title\"><a [^>]*>([^<]*)</a>");
    private static final Pattern STACK_BY = Pattern.compile("by</span>\\s*(?:<a[^>]*>)?\\s*([^<]+?)\\s*(?:</a>|</li>)");
    private static final Pattern STACK_INFO = Pattern.compile("<div class=\"info\">(.*?)</div>", Pattern.DOTALL);
    private static final Pattern STACK_COUNT = Pattern.compile("(\\d+) Entries");
    private static final Pattern STACK_SAVES = Pattern.compile("data-num=\"(\\d+)\"");
    private static final Pattern STACK_COVER = Pattern.compile("<img src=\"(https://cdn\\.myanimelist\\.net/images/manga/[^\"]+)\"");
    private static final Pattern STACK_ENTRY = Pattern.compile("myanimelist\\.net/manga/(\\d+)/");
    private static final Pattern UNWANTED = Pattern.compile("\\b(sex\\w*|explicit|hentai|ecchi|smut|porn\\w*|nsfw|erotic\\w*|lewd|pervert\\w*|fan ?service|harem)\\b", Pattern.CASE_INSENSITIVE);

    static boolean adult() {
        return com.mancat.app.App.prefs().mature();
    }

    static String plain(String html) {
        return android.text.Html.fromHtml(html.replaceAll("<br\\s*/?>", " "), android.text.Html.FROM_HTML_MODE_LEGACY).toString().replaceAll("\\s+", " ").trim();
    }

    private static final Pattern STACK_USER = Pattern.compile("by</span>\\s*<a href=\"https://myanimelist\\.net/profile/([^\"]+)\"");
    private static final Pattern MAL_AVATAR = Pattern.compile("data-src=\"(https://cdn\\.myanimelist\\.net/s/common/userimages/[^\"]+)\"");

    static JsonArray stacks(Store store, int malId) {
        if (malId <= 0) return new JsonArray();
        String key = "malstk6:" + adult() + ":" + malId;
        Object hit = store.get(key, TTL);
        if (hit instanceof JsonArray) return (JsonArray) hit;
        try {
            String base = "https://myanimelist.net/manga/" + malId + "/x/stacks";
            String first = new String(Net.raw(base, null, PAGE, 1, 2), StandardCharsets.UTF_8);
            int last = 0;
            Matcher off = MAL_OFFSET.matcher(first);
            while (off.find()) last = Math.max(last, Integer.parseInt(off.group(1)));
            List<String> urls = new ArrayList<>();
            for (int o = 20; o <= Math.min(last, 20 * (MAL_PAGES - 1)); o += 20) urls.add(base + "?offset=" + o);
            JsonArray out = merge(malItems(first), more(urls, Community::malItems));
            store.put(key, out);
            return out;
        } catch (IOException | RuntimeException e) {
            return new JsonArray();
        }
    }

    private static final Pattern MAL_OFFSET = Pattern.compile("/stacks\\?offset=(\\d+)");
    private static final Pattern GR_PAGE = Pattern.compile("/list/book/\\d+[^\"]*[?&]page=(\\d+)");
    private static final int MAL_PAGES = 5;
    private static final int GR_PAGES = 3;
    private static final java.util.concurrent.ExecutorService PAGES = java.util.concurrent.Executors.newFixedThreadPool(6, r -> {
        Thread t = new Thread(r, "list-pages");
        t.setDaemon(true);
        return t;
    });

    private static List<JsonArray> more(List<String> urls, java.util.function.Function<String, JsonArray> parse) {
        List<java.util.concurrent.Future<JsonArray>> jobs = new ArrayList<>();
        for (String u : urls) jobs.add(PAGES.submit(() -> parse.apply(new String(Net.raw(u, null, PAGE, 1, 2), StandardCharsets.UTF_8))));
        List<JsonArray> out = new ArrayList<>();
        for (java.util.concurrent.Future<JsonArray> j : jobs) {
            try {
                out.add(j.get(40, java.util.concurrent.TimeUnit.SECONDS));
            } catch (Exception e) {
                j.cancel(true);
            }
        }
        return out;
    }

    private static JsonArray merge(JsonArray first, List<JsonArray> rest) {
        JsonArray out = new JsonArray();
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        List<JsonArray> all = new ArrayList<>();
        all.add(first);
        all.addAll(rest);
        for (JsonArray a : all) for (Object o : a) {
            if (o instanceof com.grack.nanojson.JsonObject && seen.add(((com.grack.nanojson.JsonObject) o).getInt("id", 0))) out.add(o);
        }
        out.sort((x, y) -> Double.compare(rank((com.grack.nanojson.JsonObject) y), rank((com.grack.nanojson.JsonObject) x)));
        return out;
    }

    private static JsonArray malItems(String html) {
        JsonArray out = new JsonArray();
        String[] items = html.split("<div class=\"column-item\">");
        for (int i = 1; i < items.length; i++) {
            String it = items[i];
            if (it.contains("class=\"tag-anime") && !it.contains("class=\"tag-manga")) continue;
            Matcher id = STACK_ID.matcher(it);
            Matcher title = STACK_TITLE.matcher(it);
            Matcher count = STACK_COUNT.matcher(it);
            if (!id.find() || !title.find() || !count.find()) continue;
            int n = Integer.parseInt(count.group(1));
            if (n < 3) continue;
            Matcher by = STACK_BY.matcher(it);
            Matcher user = STACK_USER.matcher(it);
            Matcher info = STACK_INFO.matcher(it);
            Matcher saves = STACK_SAVES.matcher(it);
            String name = plain(title.group(1));
            String about = info.find() ? plain(info.group(1)) : "";
            if (!adult() && UNWANTED.matcher(name).find()) continue;
            com.grack.nanojson.JsonObject o = new com.grack.nanojson.JsonObject();
            o.put("id", Integer.parseInt(id.group(1)));
            o.put("title", name);
            o.put("by", by.find() ? plain(by.group(1)) : "");
            o.put("user", user.find() ? "mal:" + user.group(1) : "");
            o.put("about", about);
            o.put("count", n);
            o.put("saves", saves.find() ? Integer.parseInt(saves.group(1)) : 0);
            JsonArray covers = new JsonArray();
            Matcher c = STACK_COVER.matcher(it);
            while (c.find() && covers.size() < 3) covers.add(c.group(1));
            o.put("covers", covers);
            out.add(o);
        }
        out.sort((x, y) -> Double.compare(rank((com.grack.nanojson.JsonObject) y), rank((com.grack.nanojson.JsonObject) x)));
        return out;
    }

    private static double rank(com.grack.nanojson.JsonObject o) {
        return (1 + o.getInt("saves", 0)) * 10.0 / (10 + o.getInt("count", 0));
    }

    static List<int[]> stack(Store store, int stackId) {
        List<int[]> out = new ArrayList<>();
        boolean shiki = stackId < 0;
        String key = (shiki ? "shikicol1:" : "malstk3:") + stackId;
        Object hit = store.get(key, TTL);
        JsonArray rows;
        if (hit instanceof JsonArray) rows = (JsonArray) hit;
        else {
            rows = new JsonArray();
            try {
                String url = shiki ? SHIKI + "/collections/" + -stackId : "https://myanimelist.net/stacks/" + stackId;
                String html = new String(Net.raw(url, null, PAGE, 1, 2), StandardCharsets.UTF_8);
                Matcher m = (shiki ? SHIKI_ENTRY : STACK_ENTRY).matcher(html);
                java.util.Set<Integer> seen = new java.util.LinkedHashSet<>();
                while (m.find() && seen.size() < 100) seen.add(Integer.parseInt(m.group(1)));
                rows.addAll(seen);
                store.put(key, rows);
            } catch (IOException | RuntimeException e) {
                return out;
            }
        }
        for (Object o : rows) out.add(new int[]{((Number) o).intValue(), 1});
        return out;
    }

    static volatile String lang = "tr";
    private static final String SHIKI = "https://shikimori.io";
    private static final Pattern SHIKI_ENTRY = Pattern.compile("catalog_entry:manga:(\\d+)\"");
    private static final Pattern SHIKI_NAME = Pattern.compile("<a class=\"name\" href=\"https://shikimori\\.[a-z]+/collections/(\\d+)[^\"]*\" title=\"([^\"]*)\"");
    private static final Pattern SHIKI_USER = Pattern.compile("data-user_nickname=\"([^\"]*)\"");
    private static final Pattern SHIKI_SIZE = Pattern.compile("collection-size\">(\\d+)<");
    private static final Pattern SHIKI_FOR = Pattern.compile("votes-for\">(\\d+)<");
    private static final Pattern SHIKI_TAG = Pattern.compile("collection-tag\" data-text=\"([^\"]*)\"");
    private static final Pattern SHIKI_COVER = Pattern.compile("<img src=\"(https://shikimori\\.[a-z]+/uploads/poster/mangas/[^\"]+)\"");
    private static final Pattern RU_UNWANTED = Pattern.compile("(секс|эроти|хентай|этти|порн|извращ|фансервис|гарем|18\\+)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static JsonArray shikimori(Store store, int malId) {
        if (malId <= 0) return new JsonArray();
        String key = "shikistk3:" + adult() + ":" + lang + ":" + malId;
        Object hit = store.get(key, TTL);
        if (hit instanceof JsonArray) return (JsonArray) hit;
        try {
            JsonArray out = shikiItems(new String(Net.raw(SHIKI + "/mangas/" + malId + "/collections", null, PAGE, 1, 2), StandardCharsets.UTF_8));
            store.put(key, out);
            return out;
        } catch (IOException | RuntimeException e) {
            return new JsonArray();
        }
    }

    private static JsonArray shikiItems(String html) throws IOException {
        JsonArray out = new JsonArray();
        String[] items = html.split("b-collection-topic");
        List<com.grack.nanojson.JsonObject> rows = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (int i = 1; i < items.length; i++) {
            String it = items[i];
            Matcher name = SHIKI_NAME.matcher(it);
            Matcher size = SHIKI_SIZE.matcher(it);
            if (!name.find() || !size.find()) continue;
            int n = Integer.parseInt(size.group(1));
            if (n < 3) continue;
            JsonArray covers = new JsonArray();
            Matcher c = SHIKI_COVER.matcher(it);
            while (c.find() && covers.size() < 3) covers.add(c.group(1));
            if (covers.isEmpty()) continue;
            String title = plain(name.group(2));
            StringBuilder tags = new StringBuilder(title);
            Matcher tag = SHIKI_TAG.matcher(it);
            while (tag.find()) tags.append(' ').append(tag.group(1));
            if (!adult() && RU_UNWANTED.matcher(tags).find()) continue;
            Matcher user = SHIKI_USER.matcher(it);
            Matcher votes = SHIKI_FOR.matcher(it);
            String nick = user.find() ? plain(user.group(1)) : "";
            com.grack.nanojson.JsonObject o = new com.grack.nanojson.JsonObject();
            o.put("id", -Integer.parseInt(name.group(1)));
            o.put("by", nick.isEmpty() ? "Shikimori" : nick + ", Shikimori");
            o.put("user", nick.isEmpty() ? "" : "shiki:" + nick);
            o.put("about", "");
            o.put("count", n);
            o.put("saves", votes.find() ? Integer.parseInt(votes.group(1)) : 0);
            o.put("covers", covers);
            rows.add(o);
            names.add(title);
        }
        if (names.isEmpty()) return out;
        List<String> en = Translate.google(names, "auto", "en");
        List<String> shown = "en".equals(lang) ? en : Translate.google(names, "auto", lang);
        for (int i = 0; i < rows.size(); i++) {
            if (!adult() && UNWANTED.matcher(en.get(i)).find()) continue;
            rows.get(i).put("title", shown.get(i));
            out.add(rows.get(i));
        }
        out.sort((x, y) -> Double.compare(rank((com.grack.nanojson.JsonObject) y), rank((com.grack.nanojson.JsonObject) x)));
        return out;
    }

    static com.grack.nanojson.JsonObject profile(Store store, String user) {
        String key = "profile3:" + adult() + ":" + lang + ":" + user;
        Object hit = store.get(key, TTL);
        if (hit instanceof com.grack.nanojson.JsonObject) return (com.grack.nanojson.JsonObject) hit;
        com.grack.nanojson.JsonObject o = new com.grack.nanojson.JsonObject();
        boolean shiki = user.startsWith("shiki:");
        boolean bgm = user.startsWith("bgm:");
        String name = user.substring(user.indexOf(':') + 1);
        o.put("name", name);
        o.put("source", shiki ? "Shikimori" : bgm ? "Bangumi" : "MyAnimeList");
        try {
            String enc = java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20");
            if (bgm) {
                JsonArray all = new JsonArray();
                for (int page = 1; page <= 4 && all.size() < 30; page++) {
                    String html = new String(Net.raw(BGM + "/user/" + enc + "/index" + (page > 1 ? "?page=" + page : ""), null, null, 2, 2), StandardCharsets.UTF_8);
                    all.addAll(bgmItems(html, name));
                    if (!html.contains("page=" + (page + 1))) break;
                }
                o.put("stacks", bgmFinish(all));
                try {
                    o.put("avatar", J.s(J.o(Net.json(BGM_API + "/users/" + enc, null, 2), "avatar"), "large"));
                } catch (IOException ignored) {
                }
            } else if (shiki) {
                JsonArray all = new JsonArray();
                for (int page = 1; page <= 6 && all.size() < 30; page++) {
                    String html = new String(Net.raw(SHIKI + "/" + enc + "/collections" + (page > 1 ? "/page/" + page : ""), null, PAGE, 1, 2), StandardCharsets.UTF_8);
                    all.addAll(shikiItems(html));
                    if (!html.contains("/collections/page/" + (page + 1))) break;
                }
                o.put("stacks", all);
                try {
                    com.grack.nanojson.JsonObject u = com.grack.nanojson.JsonParser.object().from(new String(Net.raw(SHIKI + "/api/users/" + enc + "?is_nickname=1", null, PAGE, 1, 2), StandardCharsets.UTF_8));
                    o.put("avatar", J.s(J.o(u, "image"), "x160"));
                } catch (com.grack.nanojson.JsonParserException ignored) {
                }
            } else {
                JsonArray all = new JsonArray();
                for (int page = 1; page <= 5 && all.size() < 30; page++) {
                    String html = new String(Net.raw("https://myanimelist.net/profile/" + enc + "/stacks" + (page > 1 ? "?p=" + page : ""), null, PAGE, 1, 2), StandardCharsets.UTF_8);
                    all.addAll(malItems(html));
                    if (!html.contains("p=" + (page + 1))) break;
                }
                o.put("stacks", all);
                Matcher a = MAL_AVATAR.matcher(new String(Net.raw("https://myanimelist.net/profile/" + enc, null, PAGE, 1, 2), StandardCharsets.UTF_8));
                if (a.find()) o.put("avatar", a.group(1));
            }
            store.put(key, o);
        } catch (IOException | RuntimeException e) {
            if (!o.containsKey("stacks")) o.put("stacks", new JsonArray());
        }
        return o;
    }

    private static final Pattern RANK_GOOD = Pattern.compile("\\b(best|top|must|essential|greatest|favou?rites?|recommend\\w*|underrated|hidden gems?|masterpieces?|goat|en iyi|tavsiye)\\b|лучш|топ|推荐|神作|必看|おすすめ", Pattern.CASE_INSENSITIVE);
    private static final Pattern RANK_KIND = Pattern.compile("\\b(manga|manhwa|manhua|webtoons?|romance|action|fantasy|isekai|horror|comedy|drama|sports?|seinen|shou?nen|shou?jo|josei|villainess|murim|regression|reincarnation)\\b|漫画|манга|манхва", Pattern.CASE_INSENSITIVE);
    private static final Pattern RANK_SELF = Pattern.compile("\\b(plan(ned)? to read|ptr|to[- ]read|reading|re-?read|dropped|on hold|completed|backlog|wish ?list|my list|currently|tbr|okunacak|okuduklar\\w*)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern RANK_YEAR = Pattern.compile("\\b(19|20)(\\d\\d)\\b");

    static JsonArray rank(JsonArray list, String query) {
        List<String> words = new ArrayList<>();
        if (query != null) for (String w : query.toLowerCase(java.util.Locale.ROOT).split("[^\\p{L}\\p{N}]+")) if (w.length() > 1) words.add(w);
        int now = java.time.LocalDate.now().getYear();
        List<Object[]> scored = new ArrayList<>();
        int i = 0;
        for (Object o : list) {
            String t = J.s(o, "title", "").toLowerCase(java.util.Locale.ROOT);
            double s = 0;
            if (RANK_GOOD.matcher(t).find()) s += 3;
            if (RANK_KIND.matcher(t).find()) s += 1;
            if (RANK_SELF.matcher(t).find()) s -= 3;
            Matcher y = RANK_YEAR.matcher(t);
            if (y.find()) {
                int year = Integer.parseInt(y.group(1) + y.group(2));
                s += year >= now - 1 ? 2 : year >= now - 4 ? 1 : 0;
            }
            int count = J.i(o, "count", 0);
            if (count > 0 && count < 3) s -= 1;
            else if (count >= 5 && count <= 150) s += 1;
            else if (count > 400) s -= 1;
            s += Math.min(3, Math.log10(1 + J.i(o, "saves", 0)));
            for (String w : words) if (t.contains(w)) s += 3;
            scored.add(new Object[]{o, s, i++});
        }
        scored.sort((x, z) -> {
            int c = Double.compare((Double) z[1], (Double) x[1]);
            return c != 0 ? c : Integer.compare((Integer) x[2], (Integer) z[2]);
        });
        JsonArray out = new JsonArray();
        for (Object[] x : scored) out.add(x[0]);
        return out;
    }

    static JsonArray mix(JsonArray... parts) {
        JsonArray out = new JsonArray();
        int most = 0;
        for (JsonArray p : parts) most = Math.max(most, p.size());
        for (int i = 0; i < most; i++) for (JsonArray p : parts) if (i < p.size()) out.add(p.get(i));
        return out;
    }

    private static final String GR = "https://www.goodreads.com";
    private static final Map<String, String> GR_DESKTOP = java.util.Collections.singletonMap("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36");
    private static final int GR_BASE = 1_000_000_000;
    private static final Pattern GR_NAME = Pattern.compile("<a class=\"listTitle\" href=\"/list/show/(\\d+)[^\"]*\">([^<]*)</a>");
    private static final Pattern GR_DETAILS = Pattern.compile("(?:out of )?([\\d,]+) books\\s*&mdash;\\s*([\\d,]+) voters");
    private static final Pattern GR_COVER = Pattern.compile("<img alt=\"([^\"]*)\"[^>]*src=\"(https://i\\.gr-assets\\.com/[^\"]+)\"");
    private static final Pattern GR_COMICS = Pattern.compile("\\b(manga|manhwa|manhua|comics?|graphic|seinen|shounen|shonen|shoujo|shojo|josei|anime|webtoons?|otaku)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern GR_SERIAL = Pattern.compile("(\\bVol\\.?\\s*\\d|\\bVolume\\s*\\d|#\\d|\\s\\d+\\s+by\\s)", Pattern.CASE_INSENSITIVE);
    private static final Pattern GR_ENTRY = Pattern.compile("(?:itemprop='name' role='heading' aria-level='4'|class=\"listBook__title\"[^>]*)>([^<]*)<");
    private static final Pattern GR_BRACKET = Pattern.compile("\\[([^\\]]+)\\]\\s*$");
    private static final Pattern GR_VOLUME = Pattern.compile("[,:]?\\s*\\b(?:Vol\\.?|Volume|Band|Omnibus|Tome|Tomo|Book|Deluxe|Master Edition|3-in-1|Collection)(?:\\b|\\s|$)", Pattern.CASE_INSENSITIVE);

    static boolean goodreads(int stackId) {
        return stackId <= -GR_BASE && stackId > -BGM_BASE;
    }

    private static final String BGM = "https://bgm.tv";
    private static final String BGM_API = "https://api.bgm.tv/v0";
    private static final int BGM_BASE = 1_500_000_000;
    private static final Pattern BGM_BOOKS = Pattern.compile("subject_type_1 ll\"><span class=\"ico ico_1\"></span><span class=\"num\">(\\d+)<");
    private static final Pattern BGM_NAME = Pattern.compile("<a href=\"/index/(\\d+)\" class=\"l\">\\s*<h3>\\s*(.*?)\\s*</h3>", Pattern.DOTALL);
    private static final Pattern BGM_USER = Pattern.compile("<a href=\"/user/([^\"]+)\" class=\"l\">([^<]*)</a>");
    private static final Pattern BGM_DESC = Pattern.compile("<span class=\"desc\">(.*?)</span>", Pattern.DOTALL);

    private static JsonArray books() {
        JsonArray a = new JsonArray();
        a.add(1);
        return a;
    }

    static JsonArray search(Store store, String query) {
        String q = query == null ? "" : query.trim();
        if (q.length() < 2) return new JsonArray();
        String key = "stksearch2:" + adult() + ":" + q.toLowerCase(java.util.Locale.ROOT);
        Object hit = store.get(key, 86400);
        if (hit instanceof JsonArray) return (JsonArray) hit;
        JsonArray mal = new JsonArray();
        JsonArray gr = new JsonArray();
        try {
            String enc = java.net.URLEncoder.encode(q, "UTF-8");
            List<String> urls = new ArrayList<>();
            for (int p = 1; p <= 3; p++) urls.add("https://myanimelist.net/stacks/search?type=manga&q=" + enc + (p > 1 ? "&p=" + p : ""));
            List<JsonArray> pages = more(urls, Community::malItems);
            if (!pages.isEmpty()) mal = merge(pages.get(0), pages.subList(1, pages.size()));
            try {
                gr = grItems(new String(Net.raw(GR + "/search?search_type=lists&q=" + enc, null, PAGE, 1, 2), StandardCharsets.UTF_8), "<td valign=\"top\" colspan=\"3\">");
            } catch (IOException | RuntimeException ignored) {
            }
        } catch (java.io.UnsupportedEncodingException e) {
            return new JsonArray();
        }
        JsonArray out = mix(mal, gr);
        if (!out.isEmpty()) store.put(key, out);
        return out;
    }

    static boolean bangumi(int stackId) {
        return stackId <= -BGM_BASE && stackId > -DB_BASE;
    }

    static boolean kitsu(int stackId) {
        return stackId <= -KITSU_BASE && stackId > -GR_BASE;
    }

    private static final String KITSU = "https://kitsu.io/api/edge";
    private static final int KITSU_BASE = 900_000_000;
    private static final Map<String, String> KITSU_HEAD = new HashMap<>();

    static {
        KITSU_HEAD.put("Accept", "application/vnd.api+json");
    }

    private static Object kitsuGet(String path) throws IOException {
        try {
            return com.grack.nanojson.JsonParser.any().from(new String(Net.raw(KITSU + path, null, KITSU_HEAD, 4, 2), StandardCharsets.UTF_8));
        } catch (com.grack.nanojson.JsonParserException e) {
            throw new IOException(e);
        }
    }

    private static String kitsuId(int anilist, int mal) throws IOException {
        String[][] tries = {{"anilist/manga", String.valueOf(anilist)}, {"myanimelist/manga", String.valueOf(mal)}};
        for (String[] t : tries) {
            if ("0".equals(t[1])) continue;
            Object got = kitsuGet("/mappings?filter%5BexternalSite%5D=" + t[0] + "&filter%5BexternalId%5D=" + t[1] + "&include=item");
            for (Object x : J.a(got, "included")) if ("manga".equals(J.s(x, "type"))) return J.s(x, "id");
        }
        return null;
    }

    static JsonArray kitsu(Store store, int anilist, int mal) {
        String key = "kitsustk1:" + anilist;
        Object hit = store.get(key, TTL);
        if (hit instanceof JsonArray) return (JsonArray) hit;
        try {
            String kid = kitsuId(anilist, mal);
            JsonArray out = new JsonArray();
            if (kid != null) {
                Object favs = kitsuGet("/favorites?filter%5BitemType%5D=Manga&filter%5BitemId%5D=" + kid + "&page%5Blimit%5D=10&include=user");
                List<String> urls = new ArrayList<>();
                Map<String, Object> users = new java.util.LinkedHashMap<>();
                for (Object u : J.a(favs, "included")) if ("users".equals(J.s(u, "type"))) users.put(J.s(u, "id"), u);
                for (String uid : users.keySet()) urls.add(KITSU + "/favorites?filter%5BuserId%5D=" + uid + "&filter%5BitemType%5D=Manga&page%5Blimit%5D=20&include=item");
                List<java.util.concurrent.Future<Object>> jobs = new ArrayList<>();
                for (String u : urls) jobs.add(PAGES.submit(() -> kitsuGet(u.substring(KITSU.length()))));
                int i = 0;
                for (String uid : users.keySet()) {
                    java.util.concurrent.Future<Object> j = jobs.get(i++);
                    Object got;
                    try {
                        got = j.get(40, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (Exception e) {
                        j.cancel(true);
                        continue;
                    }
                    JsonArray covers = new JsonArray();
                    int n = 0;
                    boolean lewd = false;
                    for (Object m : J.a(got, "included")) {
                        if (!"manga".equals(J.s(m, "type"))) continue;
                        n++;
                        Object at = J.o(m, "attributes");
                        String img = J.s(J.o(at, "posterImage"), "small");
                        if (img != null && covers.size() < 3) covers.add(img);
                        if (J.b(at, "nsfw")) lewd = true;
                    }
                    if (n < 4 || lewd && !adult()) continue;
                    Object user = users.get(uid);
                    String name = J.s(J.o(user, "attributes"), "name");
                    com.grack.nanojson.JsonObject o = new com.grack.nanojson.JsonObject();
                    o.put("id", -(KITSU_BASE + Integer.parseInt(uid)));
                    o.put("title", "♥ " + (name == null ? uid : name));
                    o.put("by", (name == null ? "" : name + ", ") + "Kitsu");
                    o.put("user", "");
                    o.put("about", "");
                    o.put("count", J.i(J.o(got, "meta"), "count", n));
                    o.put("saves", 0);
                    o.put("covers", covers);
                    out.add(o);
                }
            }
            store.put(key, out);
            return out;
        } catch (IOException | RuntimeException e) {
            return new JsonArray();
        }
    }

    static List<String> kitsuTitles(Store store, int stackId) {
        String key = "kitsulist1:" + stackId;
        Object hit = store.get(key, TTL);
        List<String> out = new ArrayList<>();
        if (hit instanceof JsonArray) {
            for (Object o : (JsonArray) hit) out.add(String.valueOf(o));
            return out;
        }
        JsonArray rows = new JsonArray();
        try {
            Object got = kitsuGet("/favorites?filter%5BuserId%5D=" + (-stackId - KITSU_BASE) + "&filter%5BitemType%5D=Manga&page%5Blimit%5D=20&include=item");
            for (Object m : J.a(got, "included")) {
                if (!"manga".equals(J.s(m, "type"))) continue;
                Object at = J.o(m, "attributes");
                Object titles = J.o(at, "titles");
                String t = J.s(titles, "en");
                if (t == null || t.isEmpty()) t = J.s(titles, "en_jp");
                if (t == null || t.isEmpty()) t = J.s(at, "canonicalTitle");
                if (t != null && !t.isEmpty() && !rows.contains(t)) rows.add(t);
            }
            if (!rows.isEmpty()) store.put(key, rows);
        } catch (IOException | RuntimeException ignored) {
        }
        for (Object o : rows) out.add(String.valueOf(o));
        return out;
    }

    static boolean douban(int stackId) {
        return stackId <= -DB_BASE;
    }

    private static final String DB = "https://book.douban.com";
    private static final int DB_BASE = 1_700_000_000;
    private static final Pattern DB_ITEM = Pattern.compile("<h3>\\s*<a href=\"https://www\\.douban\\.com/doulist/(\\d+)/\">([^<]*)</a>\\s*</h3>\\s*<div class=\"meta\">(.*?)</div>", Pattern.DOTALL);
    private static final Pattern DB_COVER = Pattern.compile("<img src=\"([^\"]+)\"");
    private static final Pattern DB_COUNT = Pattern.compile("共\\s*(\\d+)\\s*本");
    private static final Pattern DB_FOLLOW = Pattern.compile("(\\d+)人关注");
    private static final Pattern DB_OWNER = Pattern.compile("<a href=\"https://www\\.douban\\.com/people/[^\"]+/\">([^<]+)</a>");
    private static final Pattern DB_INTRO = Pattern.compile("<p class=\"intro\">([^<]*)</p>");
    private static final Pattern DB_COMIC = Pattern.compile("漫|コミック|マンガ|comic|manga|manhwa|manhua|webtoon", Pattern.CASE_INSENSITIVE);
    private static final Pattern DB_BOOK = Pattern.compile("<div class=\"title\">\\s*<a href=\"https://book\\.douban\\.com/subject/\\d+/\"[^>]*>\\s*([^<]*?)\\s*</a>");
    private static final Pattern DB_BRACKETS = Pattern.compile("[（(【〈\\[][^）)】〉\\]]*[）)】〉\\]]|[《》「」『』]");
    private static final Pattern DB_VOLUME = Pattern.compile("(?:(?:\\s+|\\s*(?:Vol\\.?|第)\\s*)[0-9０-９一二三四五六七八九十]+\\s*[巻卷册冊集話话部]?|\\s*[0-9０-９一二三四五六七八九十]+\\s*[巻卷册冊集話话])(?:\\s*[完全])?\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DB_LATIN = Pattern.compile("^([A-Za-z0-9][A-Za-z0-9 !?:'&.,-]{3,}?)\\s+[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}]");
    private static final Pattern DB_EDITION = Pattern.compile("(完全版|復刻版|复刻版|愛藏版|爱藏版|愛蔵版|新装版|新裝版|典藏版|豪華版|豪华版|珍藏版|文庫版|文库版|台版|港版|日版|漫画版|漫畫版)");
    private static final Pattern DB_TAIL = Pattern.compile("(?<=[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}])[0-9０-９]{1,3}$");

    static List<String> dbVariants(String title) {
        List<String> out = new ArrayList<>();
        String cut = DB_TAIL.matcher(title).replaceAll("").trim();
        if (!cut.isEmpty() && !cut.equals(title)) out.add(cut);
        return out;
    }

    static List<String> english(List<String> titles) {
        try {
            return Translate.google(titles, "auto", "en");
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static final Pattern DB_UNWANTED = Pattern.compile("(色情|成人|工口|18禁|里番|黄漫|エロ|R18|r18)");

    static JsonArray douban(Store store, String nativeTitle) {
        if (nativeTitle == null || nativeTitle.trim().isEmpty()) return new JsonArray();
        String key = "dbstk2:" + adult() + ":" + lang + ":" + nativeTitle;
        Object hit = store.get(key, TTL);
        if (hit instanceof JsonArray) return (JsonArray) hit;
        try {
            List<String> tries = new ArrayList<>();
            tries.add(nativeTitle);
            try {
                List<String> zh = Translate.google(java.util.Collections.singletonList(nativeTitle), "ja", "zh-CN");
                if (!zh.isEmpty() && zh.get(0) != null && !tries.contains(zh.get(0))) tries.add(zh.get(0));
            } catch (IOException | RuntimeException ignored) {
            }
            String subject = null;
            for (String q : tries) {
                Object found;
                try {
                    found = com.grack.nanojson.JsonParser.any().from(new String(Net.raw(DB + "/j/subject_suggest?q=" + java.net.URLEncoder.encode(q, "UTF-8"), null, null, 1, 2), StandardCharsets.UTF_8));
                } catch (com.grack.nanojson.JsonParserException e) {
                    continue;
                }
                if (!(found instanceof JsonArray)) continue;
                for (Object o : (JsonArray) found) {
                    String title = J.s(o, "title");
                    if (!"b".equals(J.s(o, "type")) || title == null) continue;
                    if (com.mancat.engine.source.TitleMatch.strict(q, dbTitle(title)) >= 0.85) {
                        subject = J.s(o, "id");
                        break;
                    }
                }
                if (subject != null) break;
            }
            JsonArray out = new JsonArray();
            if (subject != null) {
                String base = DB + "/subject/" + subject + "/doulists";
                String first = new String(Net.raw(base, null, PAGE, 1, 2), StandardCharsets.UTF_8);
                List<String> urls = new ArrayList<>();
                if (first.contains("doulists?start=20")) urls.add(base + "?start=20");
                out = dbFinish(merge(dbItems(first), more(urls, Community::dbItems)));
            }
            store.put(key, out);
            return out;
        } catch (IOException | RuntimeException e) {
            return new JsonArray();
        }
    }

    private static String dbTitle(String raw) {
        String t = DB_BRACKETS.matcher(plain(raw).replace('\u3000', ' ')).replaceAll(" ").trim();
        t = DB_EDITION.matcher(t).replaceAll(" ").trim();
        t = DB_VOLUME.matcher(t).replaceAll("").trim();
        Matcher latin = DB_LATIN.matcher(t);
        if (latin.find()) t = latin.group(1).trim();
        return t.replaceAll("\\s+", " ").trim();
    }

    private static JsonArray dbItems(String html) {
        JsonArray out = new JsonArray();
        String[] items = html.split("<div class=\"doulist-cover\">");
        for (int i = 1; i < items.length; i++) {
            String it = items[i];
            Matcher m = DB_ITEM.matcher(it);
            Matcher count = DB_COUNT.matcher(it);
            if (!m.find() || !count.find()) continue;
            int n = Integer.parseInt(count.group(1));
            if (n < 3 || n > 3000) continue;
            String title = plain(m.group(2));
            if (!adult() && DB_UNWANTED.matcher(title).find()) continue;
            Matcher owner = DB_OWNER.matcher(m.group(3));
            Matcher cover = DB_COVER.matcher(it);
            Matcher intro = DB_INTRO.matcher(it);
            String about = intro.find() ? plain(intro.group(1)) : "";
            intro.reset();
            if (!DB_COMIC.matcher(title + " " + about).find()) continue;
            Matcher follow = DB_FOLLOW.matcher(items[i - 1].substring(Math.max(0, items[i - 1].length() - 300)));
            com.grack.nanojson.JsonObject o = new com.grack.nanojson.JsonObject();
            o.put("id", -(DB_BASE + Integer.parseInt(m.group(1))));
            o.put("title", title);
            String who = owner.find() ? plain(owner.group(1)) : "";
            o.put("by", who.isEmpty() ? "Douban" : who + ", Douban");
            o.put("user", "");
            o.put("about", intro.find() ? plain(intro.group(1)) : "");
            o.put("count", n);
            o.put("saves", follow.find() ? Integer.parseInt(follow.group(1)) : 0);
            JsonArray covers = new JsonArray();
            if (cover.find()) covers.add(cover.group(1).replace("&amp;", "&"));
            o.put("covers", covers);
            out.add(o);
        }
        return out;
    }

    private static JsonArray dbFinish(JsonArray rows) throws IOException {
        if (rows.isEmpty()) return rows;
        JsonArray kept = new JsonArray();
        List<String> names = new ArrayList<>();
        for (Object r : rows) {
            if (kept.size() >= 24) break;
            kept.add(r);
            names.add(((com.grack.nanojson.JsonObject) r).getString("title", ""));
        }
        List<String> en = Translate.google(names, "auto", "en");
        List<String> shown = "en".equals(lang) ? en : Translate.google(names, "auto", lang);
        JsonArray out = new JsonArray();
        for (int i = 0; i < kept.size(); i++) {
            if (!adult() && UNWANTED.matcher(en.get(i)).find()) continue;
            com.grack.nanojson.JsonObject o = (com.grack.nanojson.JsonObject) kept.get(i);
            o.put("title", shown.get(i));
            out.add(o);
        }
        return out;
    }

    static List<String> doubanTitles(Store store, int stackId) {
        String key = "dblist1:" + stackId;
        Object hit = store.get(key, TTL);
        List<String> out = new ArrayList<>();
        if (hit instanceof JsonArray) {
            for (Object o : (JsonArray) hit) out.add(String.valueOf(o));
            return out;
        }
        String base = "https://www.douban.com/doulist/" + (-stackId - DB_BASE) + "/";
        List<String> urls = new ArrayList<>();
        for (int start = 0; start < 75; start += 25) urls.add(base + "?start=" + start);
        JsonArray rows = new JsonArray();
        for (JsonArray page : more(urls, html -> {
            JsonArray a = new JsonArray();
            Matcher b = DB_BOOK.matcher(html);
            while (b.find()) a.add(b.group(1));
            return a;
        })) {
            for (Object o : page) {
                String t = dbTitle(String.valueOf(o));
                if (!t.isEmpty() && !rows.contains(t)) rows.add(t);
            }
        }
        if (!rows.isEmpty()) store.put(key, rows);
        for (Object o : rows) out.add(String.valueOf(o));
        return out;
    }

    static JsonArray bangumi(Store store, String nativeTitle) {
        if (nativeTitle == null || nativeTitle.trim().isEmpty()) return new JsonArray();
        String key = "bgmstk1:" + adult() + ":" + lang + ":" + nativeTitle;
        Object hit = store.get(key, TTL);
        if (hit instanceof JsonArray) return (JsonArray) hit;
        try {
            Object found = Net.json(BGM_API + "/search/subjects?limit=5", J.obj("keyword", nativeTitle, "filter", J.obj("type", books())), 2);
            String subject = null;
            for (Object o : J.a(found, "data")) {
                String name = J.s(o, "name");
                if (name != null && com.mancat.engine.source.TitleMatch.strict(nativeTitle, name) >= 0.9) {
                    subject = String.valueOf(J.i(o, "id", 0));
                    break;
                }
            }
            JsonArray out = new JsonArray();
            if (subject != null) {
                for (int page = 1; page <= 2; page++) {
                    String html = new String(Net.raw(BGM + "/subject/" + subject + "/index" + (page > 1 ? "?page=" + page : ""), null, null, 2, 2), StandardCharsets.UTF_8);
                    out.addAll(bgmItems(html, null));
                    if (!html.contains("page=" + (page + 1))) break;
                }
                out = bgmFinish(out);
            }
            store.put(key, out);
            return out;
        } catch (IOException | RuntimeException e) {
            return new JsonArray();
        }
    }

    private static JsonArray bgmItems(String html, String owner) {
        JsonArray out = new JsonArray();
        String[] items = html.split("class=\"stats tip rr\"");
        for (int i = 1; i < items.length; i++) {
            String it = items[i];
            Matcher books = BGM_BOOKS.matcher(it);
            Matcher name = BGM_NAME.matcher(it);
            if (!books.find() || !name.find()) continue;
            int n = Integer.parseInt(books.group(1));
            if (n < 3) continue;
            Matcher user = BGM_USER.matcher(it);
            Matcher desc = BGM_DESC.matcher(it);
            String nick = owner;
            String shown = owner;
            if (nick == null && user.find()) {
                nick = user.group(1);
                shown = plain(user.group(2));
            }
            com.grack.nanojson.JsonObject o = new com.grack.nanojson.JsonObject();
            o.put("id", -(BGM_BASE + Integer.parseInt(name.group(1))));
            o.put("title", plain(name.group(2)));
            o.put("by", shown == null || shown.isEmpty() ? "Bangumi" : shown + ", Bangumi");
            o.put("user", nick == null ? "" : "bgm:" + nick);
            o.put("about", desc.find() ? plain(desc.group(1)) : "");
            o.put("count", n);
            o.put("saves", 0);
            o.put("covers", new JsonArray());
            out.add(o);
        }
        return out;
    }

    private static JsonArray bgmFinish(JsonArray rows) throws IOException {
        JsonArray kept = new JsonArray();
        List<String> names = new ArrayList<>();
        int tried = 0;
        for (Object r : rows) {
            if (kept.size() >= 12 || tried++ >= 8) break;
            com.grack.nanojson.JsonObject o = (com.grack.nanojson.JsonObject) r;
            JsonArray covers = new JsonArray();
            try {
                Object got = Net.json(BGM_API + "/indices/" + (-o.getInt("id", 0) - BGM_BASE) + "/subjects?type=1&limit=3", null, 2);
                for (Object s : J.a(got, "data")) {
                    String img = J.s(J.o(s, "images"), "common");
                    if (img != null && !img.isEmpty()) covers.add(img);
                }
            } catch (IOException e) {
                continue;
            }
            if (covers.isEmpty()) continue;
            o.put("covers", covers);
            kept.add(o);
            names.add(o.getString("title", ""));
        }
        if (names.isEmpty()) return new JsonArray();
        List<String> en = Translate.google(names, "auto", "en");
        List<String> shown = "en".equals(lang) ? en : Translate.google(names, "auto", lang);
        JsonArray out = new JsonArray();
        for (int i = 0; i < kept.size(); i++) {
            if (!adult() && UNWANTED.matcher(en.get(i)).find()) continue;
            com.grack.nanojson.JsonObject o = (com.grack.nanojson.JsonObject) kept.get(i);
            o.put("title", shown.get(i));
            out.add(o);
        }
        return out;
    }

    static List<String> bangumiTitles(Store store, int stackId) {
        String key = "bgmlist1:" + stackId;
        Object hit = store.get(key, TTL);
        List<String> out = new ArrayList<>();
        if (hit instanceof JsonArray) {
            for (Object o : (JsonArray) hit) out.add(String.valueOf(o));
            return out;
        }
        try {
            JsonArray rows = new JsonArray();
            for (int offset = 0; offset < 100; offset += 50) {
                Object got = Net.json(BGM_API + "/indices/" + (-stackId - BGM_BASE) + "/subjects?type=1&limit=50&offset=" + offset, null, 2);
                JsonArray data = J.a(got, "data");
                for (Object s : data) {
                    String name = J.s(s, "name");
                    if (name != null && !name.isEmpty() && !rows.contains(name)) rows.add(name);
                }
                if (data.size() < 50) break;
            }
            store.put(key, rows);
            for (Object o : rows) out.add(String.valueOf(o));
        } catch (IOException | RuntimeException ignored) {
        }
        return out;
    }

    static String bookTitle(String raw) {
        String t = plain(raw);
        Matcher b = GR_BRACKET.matcher(t);
        if (b.find()) t = b.group(1);
        t = t.replaceAll("\\s*\\([^)]*#[\\d.\\-]+\\)\\s*$", "");
        Matcher v = GR_VOLUME.matcher(t);
        if (v.find() && v.start() > 0) t = t.substring(0, v.start());
        else t = t.replaceAll("\\s*[/#]?\\s*\\d+\\s*$", "");
        return t.replaceAll("^[\\s,:.\\-]+|[\\s,:\\-]+$", "");
    }

    static List<String> variants(String title) {
        List<String> out = new ArrayList<>();
        out.add(title);
        int colon = title.indexOf(':');
        if (colon > 2) out.add(title.substring(0, colon).trim());
        int owner = title.indexOf("'s ");
        if (owner > 0 && owner < 30) out.add(title.substring(owner + 3).trim());
        return out;
    }

    static JsonArray goodreads(Store store, List<String> titles) {
        if (titles.isEmpty()) return new JsonArray();
        String key = "grstk3:" + adult() + ":" + titles.get(0).toLowerCase(java.util.Locale.ROOT);
        Object hit = store.get(key, TTL);
        if (hit instanceof JsonArray) return (JsonArray) hit;
        try {
            String book = null;
            for (String want : titles) {
                Object found;
                try {
                    found = com.grack.nanojson.JsonParser.any().from(new String(Net.raw(GR + "/book/auto_complete?format=json&q=" + java.net.URLEncoder.encode(want + " vol 1", "UTF-8"), null, null, 1, 2), StandardCharsets.UTF_8));
                } catch (com.grack.nanojson.JsonParserException e) {
                    continue;
                }
                if (!(found instanceof JsonArray)) continue;
                for (Object hitBook : (JsonArray) found) {
                    String id = J.s(hitBook, "bookId");
                    String name = J.s(hitBook, "title");
                    if (id == null || name == null) continue;
                    for (String got : variants(bookTitle(name))) {
                        if (com.mancat.engine.source.TitleMatch.strict(want, got) >= 0.9) {
                            book = id;
                            break;
                        }
                    }
                    if (book != null) break;
                }
                if (book != null) break;
            }
            JsonArray out = new JsonArray();
            if (book != null) {
                String first = new String(Net.raw(GR + "/list/book/" + book, null, PAGE, 1, 2), StandardCharsets.UTF_8);
                int last = 1;
                Matcher pg = GR_PAGE.matcher(first);
                while (pg.find()) last = Math.max(last, Integer.parseInt(pg.group(1)));
                List<String> urls = new ArrayList<>();
                for (int p = 2; p <= Math.min(last, GR_PAGES); p++) urls.add(GR + "/list/book/" + book + "?page=" + p);
                out = merge(grItems(first, "<div class=\"cell\">"), more(urls, h -> grItems(h, "<div class=\"cell\">")));
            }
            store.put(key, out);
            return out;
        } catch (IOException | RuntimeException e) {
            return new JsonArray();
        }
    }

    private static int number(String s) {
        return Integer.parseInt(s.replace(",", ""));
    }

    private static JsonArray grItems(String html, String split) {
        JsonArray out = new JsonArray();
        String[] items = html.split(Pattern.quote(split));
        for (int i = 1; i < items.length; i++) {
            String it = items[i];
            Matcher name = GR_NAME.matcher(it);
            Matcher details = GR_DETAILS.matcher(it);
            if (!name.find() || !details.find()) continue;
            int n = number(details.group(1));
            if (n < 3 || n > 3000) continue;
            String title = plain(name.group(2));
            if (!adult() && UNWANTED.matcher(title).find()) continue;
            JsonArray covers = new JsonArray();
            int serial = 0;
            Matcher c = GR_COVER.matcher(it.substring(0, name.start()));
            while (c.find() && covers.size() < 3) {
                if (GR_SERIAL.matcher(plain(c.group(1))).find()) serial++;
                covers.add(c.group(2).replaceAll("\\._S[XY]\\d+_", ""));
            }
            if (serial < 2 && !GR_COMICS.matcher(title).find()) continue;
            com.grack.nanojson.JsonObject o = new com.grack.nanojson.JsonObject();
            o.put("id", -(GR_BASE + Integer.parseInt(name.group(1))));
            o.put("title", title);
            o.put("by", "Goodreads");
            o.put("user", "");
            o.put("about", "");
            o.put("count", n);
            o.put("saves", number(details.group(2)));
            o.put("covers", covers);
            out.add(o);
        }
        out.sort((x, y) -> Double.compare(rank((com.grack.nanojson.JsonObject) y), rank((com.grack.nanojson.JsonObject) x)));
        return out;
    }

    static List<String> goodreadsTitles(Store store, int stackId) {
        String key = "grlist2:" + stackId;
        Object hit = store.get(key, TTL);
        List<String> out = new ArrayList<>();
        if (hit instanceof JsonArray) {
            for (Object o : (JsonArray) hit) out.add(String.valueOf(o));
            return out;
        }
        try {
            String html = new String(Net.raw(GR + "/list/show/" + (-stackId - GR_BASE), null, GR_DESKTOP, 1, 2), StandardCharsets.UTF_8);
            Matcher m = GR_ENTRY.matcher(html);
            java.util.Set<String> seen = new java.util.LinkedHashSet<>();
            while (m.find() && seen.size() < 40) {
                String t = bookTitle(m.group(1));
                if (!t.isEmpty()) seen.add(t);
            }
            JsonArray rows = new JsonArray();
            rows.addAll(seen);
            if (!seen.isEmpty()) store.put(key, rows);
            out.addAll(seen);
        } catch (IOException | RuntimeException ignored) {
        }
        return out;
    }

    static double votes(double v, double half) {
        return v <= 0 ? 0 : v / (v + half);
    }
}
