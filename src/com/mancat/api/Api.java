package com.mancat.api;

import com.mancat.app.Prefs;
import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class Api {

    public static final String IMG = "https://image.tmdb.org/t/p/";
    private final Prefs prefs;

    public Api(Prefs prefs) {
        this.prefs = prefs;
    }

    public static String img(String size, String path) {
        if (path == null) return null;
        if (path.startsWith("md:")) return com.mancat.local.MangaDex.url(size, path);
        return IMG + size + path;
    }

    public List<Show> home() throws IOException {
        JsonObject o = local(() -> cat().dress(cat().home()));
        homePartial = o.getBoolean("partial", false);
        List<Show> out = new ArrayList<>();
        JsonArray a = o.getArray("shows");
        if (a != null) for (int i = 0; i < a.size(); i++) out.add(new Show(a.getObject(i)));
        return out;
    }

    public volatile boolean homePartial;

    public String overviewLater(int id) {
        try {
            return cat().overviewLater(id);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public String overview(int id) {
        try {
            return cat().overview(id);
        } catch (RuntimeException e) {
            return "";
        }
    }

    public void whenHomeReady(Runnable r) {
        cat().whenHomeReady(r);
    }

    public static final class Page {
        public final List<Show> shows = new ArrayList<>();
        public boolean next;
        public boolean later;
    }

    public boolean hiddenReal() {
        try {
            return cat().hiddenReal();
        } catch (RuntimeException e) {
            return true;
        }
    }

    public List<Show> hidden() {
        List<Show> out = new ArrayList<>();
        try {
            JsonArray a = local(() -> cat().dress(cat().hidden())).getArray("shows");
            if (a != null) for (int i = 0; i < a.size(); i++) out.add(new Show(a.getObject(i)));
        } catch (IOException ignored) {
        }
        return out;
    }

    public List<Show> popular() throws IOException {
        List<Show> out = new ArrayList<>();
        JsonArray a = local(() -> cat().dress(cat().popular())).getArray("shows");
        if (a != null) for (int i = 0; i < a.size(); i++) out.add(new Show(a.getObject(i)));
        return out;
    }

    public List<Show> recommendPage(List<Integer> ids, java.util.Set<Integer> skip, boolean[] more) throws IOException {
        List<Show> out = new ArrayList<>();
        more[0] = false;
        if (ids.isEmpty()) return out;
        JsonObject r = local(() -> cat().dress(cat().recommendPage(ids, prefs.mature(), skip)));
        JsonArray a = r.getArray("shows");
        if (a != null) for (int i = 0; i < a.size(); i++) out.add(new Show(a.getObject(i)));
        more[0] = r.getBoolean("next", false);
        return out;
    }

    public java.util.List<com.mancat.local.Trace.Entry> simPool(int id) {
        try {
            return cat().simPool(id);
        } catch (RuntimeException e) {
            return new java.util.ArrayList<>();
        }
    }

    public void dress(java.util.List<com.mancat.local.Trace.Entry> list) {
        try {
            cat().dress(list);
        } catch (RuntimeException ignored) {
        }
    }

    public List<String> muLate(int id) {
        try {
            return cat().muLate(id);
        } catch (RuntimeException e) {
            return new ArrayList<>();
        }
    }

    public java.util.List<String[]> weightLog(int id) {
        try {
            return cat().weightLog(id);
        } catch (RuntimeException e) {
            return new java.util.ArrayList<>();
        }
    }

    public java.util.List<String[]> tasteLog(int id) {
        try {
            return cat().tasteLog(id);
        } catch (RuntimeException e) {
            return new java.util.ArrayList<>();
        }
    }

    public int anilistOfMu(int id, boolean network) {
        try {
            return cat().anilistOfMu(id, network);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    public List<String> allTags() {
        try {
            return cat().allTags();
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public List<String> taste() {
        try {
            return cat().taste();
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public List<Show> recommendLast() throws IOException {
        List<Show> out = new ArrayList<>();
        JsonArray a = local(() -> cat().dress(cat().recommendLast(prefs.mature()))).getArray("shows");
        if (a != null) for (int i = 0; i < a.size(); i++) out.add(new Show(a.getObject(i)));
        return out;
    }

    public List<Show> recommend(List<Integer> ids) throws IOException {
        List<Show> out = new ArrayList<>();
        if (ids.isEmpty()) return out;
        StringBuilder q = new StringBuilder();
        for (int id : ids) {
            if (q.length() > 0) q.append(',');
            q.append(id);
        }
        JsonArray a = local(() -> cat().dress(cat().recommend(ids, prefs.mature()))).getArray("shows");
        if (a != null) for (int i = 0; i < a.size(); i++) out.add(new Show(a.getObject(i)));
        return out;
    }

    public List<Show> secretAlike(List<Integer> ids, java.util.Map<Integer, Integer> reads) throws IOException {
        List<Show> out = new ArrayList<>();
        if (ids.isEmpty()) return out;
        JsonArray a = local(() -> cat().dress(cat().secretAlike(ids, reads, prefs.mature()))).getArray("shows");
        if (a != null) for (int i = 0; i < a.size(); i++) out.add(new Show(a.getObject(i)));
        return out;
    }

    public List<Show> moreSimilar(int id, int page, boolean now) throws IOException {
        List<Show> out = new ArrayList<>();
        JsonArray a = local(() -> cat().dress(now ? cat().moreSimilarNow(id, page) : cat().moreSimilar(id, page))).getArray("shows");
        if (a != null) for (int i = 0; i < a.size(); i++) out.add(new Show(a.getObject(i)));
        return out;
    }

    private final java.util.Map<Integer, Object> similarLocks = new java.util.concurrent.ConcurrentHashMap<>();

    public void similar(Show s) throws IOException {
        if (s.info == null || !s.info.later) return;
        synchronized (similarLocks.computeIfAbsent(s.id, k -> new Object())) {
            similarNow(s);
        }
    }

    public List<Show> similarSites(int id) throws IOException {
        JsonObject o = local(() -> cat().similarSites(id));
        List<Show> out = new ArrayList<>();
        JsonArray a = o == null ? null : o.getArray("similar");
        if (a != null) for (int i = 0; i < a.size(); i++) out.add(new Show(a.getObject(i)));
        return out;
    }

    public List<String> staleCovers(int id) {
        List<String> out = new ArrayList<>();
        try {
            JsonArray a = local(() -> cat().staleCovers(id)).getArray("covers");
            if (a != null) for (Object o : a) out.add(String.valueOf(o));
        } catch (IOException ignored) {
        }
        return out;
    }

    public void warmSimilar(int id) {
        synchronized (similarLocks.computeIfAbsent(id, k -> new Object())) {
            try {
                local(() -> {
                    cat().warmSimilar(id);
                    return null;
                });
            } catch (Exception ignored) {
            }
        }
    }

    private void similarNow(Show s) throws IOException {
        if (s.info == null || !s.info.later) return;
        JsonObject o = local(() -> cat().similar(s.id));
        List<Show> near = new ArrayList<>();
        List<Show> wide = new ArrayList<>();
        JsonArray a = o.getArray("similar");
        if (a != null) for (int i = 0; i < a.size(); i++) near.add(new Show(a.getObject(i)));
        a = o.getArray("more");
        if (a != null) for (int i = 0; i < a.size(); i++) wide.add(new Show(a.getObject(i)));
        s.info.similarTrace = o.getString("trace", null);
        s.info.sitesLater = o.getBoolean("sitesLater", false);
        s.info.fill(near, wide);
        com.mancat.ui.Details.warm(near);
    }

    public static final class Stack {
        public final int id;
        public final String title;
        public final String by;
        public final String about;
        public final String user;
        public final int count;
        public final int saves;
        public final List<String> covers = new ArrayList<>();

        Stack(JsonObject o) {
            id = o.getInt("id", 0);
            title = o.getString("title", "");
            by = o.getString("by", "");
            about = o.getString("about", "");
            user = o.getString("user", "");
            count = o.getInt("count", 0);
            saves = o.getInt("saves", 0);
            JsonArray c = o.getArray("covers");
            if (c != null) for (Object x : c) covers.add(String.valueOf(x));
        }
    }

    public static final class Profile {
        public String name = "";
        public String source = "";
        public String avatar;
        public final List<Stack> stacks = new ArrayList<>();
    }

    public Profile profile(String user) throws IOException {
        JsonObject o = local(() -> cat().profile(user));
        Profile p = new Profile();
        p.name = o.getString("name", "");
        p.source = o.getString("source", "");
        p.avatar = o.getString("avatar", null);
        JsonArray a = o.getArray("stacks");
        if (a != null) for (int i = 0; i < a.size(); i++) p.stacks.add(new Stack(a.getObject(i)));
        return p;
    }

    public List<Stack> searchStacks(String query) throws IOException {
        List<Stack> out = new ArrayList<>();
        JsonArray a = local(() -> cat().searchStacks(query)).getArray("stacks");
        if (a != null) for (int i = 0; i < a.size(); i++) out.add(new Stack(a.getObject(i)));
        return out;
    }

    public List<Stack> stacks(int id) throws IOException {
        return stacks(id, 0, null);
    }

    public List<Stack> stacks(int id, long wait, boolean[] later) throws IOException {
        List<Stack> out = new ArrayList<>();
        JsonObject o = local(() -> cat().stacks(id, wait));
        if (later != null) later[0] = o.getBoolean("later", false);
        JsonArray a = o.getArray("stacks");
        if (a != null) for (int i = 0; i < a.size(); i++) out.add(new Stack(a.getObject(i)));
        return out;
    }

    public List<Show> stack(int stackId) throws IOException {
        List<Show> out = new ArrayList<>();
        JsonArray a = local(() -> cat().dress(cat().stack(stackId))).getArray("shows");
        if (a != null) for (int i = 0; i < a.size(); i++) out.add(new Show(a.getObject(i)));
        return out;
    }

    public String[] tagInfo(String name) throws IOException {
        JsonObject o = local(() -> cat().tagInfo(name));
        return new String[]{o.getString("description", ""), o.getString("icon", "tag")};
    }

    public List<String> labels(List<String> names) throws IOException {
        JsonArray in = new JsonArray();
        in.addAll(names);
        List<String> out = new ArrayList<>();
        JsonArray a = local(() -> cat().labels(in)).getArray("labels");
        if (a != null) for (Object x : a) out.add(String.valueOf(x));
        return out.size() == names.size() ? out : names;
    }

    public List<String> listTitles(List<String> names, boolean adult) {
        List<String> out = new ArrayList<>();
        try {
            JsonArray n = new JsonArray();
            n.addAll(names);
            JsonArray a = cat().listTitles(n, adult).getArray("titles");
            if (a != null) for (Object o : a) out.add(String.valueOf(o));
        } catch (RuntimeException e) {
            return names;
        }
        return out;
    }

    public List<String> covers(int id) throws IOException {
        List<String> out = new ArrayList<>();
        JsonArray a = local(() -> cat().covers(id)).getArray("covers");
        if (a != null) for (Object o : a) out.add(String.valueOf(o));
        return out;
    }

    public void warmBrowse(List<String[]> asks) {
        cat().warmBrowse(asks);
    }

    public void clearCache() {
        cat().clearCache();
    }

    public Page browse(int page, String query, String genre, String sort) throws IOException {
        return browse(page, query, genre, sort, false);
    }

    public Page browse(int page, String query, String genre, String sort, boolean front) throws IOException {
        JsonObject o = local(() -> cat().dress(cat().browse(page, query, genre, sort, front)));
        Page p = new Page();
        JsonArray a = o.getArray("shows");
        if (a != null) for (int i = 0; i < a.size(); i++) p.shows.add(new Show(a.getObject(i)));
        p.next = o.getBoolean("next", false);
        p.later = o.getBoolean("later", false);
        return p;
    }

    public Page browseRest(int page, String query, String genre, String sort) throws IOException {
        JsonObject o = local(() -> cat().dress(cat().browseRest(page, query, genre, sort)));
        Page p = new Page();
        JsonArray a = o.getArray("shows");
        if (a != null) for (int i = 0; i < a.size(); i++) p.shows.add(new Show(a.getObject(i)));
        p.next = o.getBoolean("next", false);
        return p;
    }

    public List<Show> suggest(String query) throws IOException {
        List<Show> out = new ArrayList<>();
        JsonArray a = local(() -> cat().dress(cat().suggest(query))).getArray("shows");
        if (a != null) for (int i = 0; i < a.size(); i++) out.add(new Show(a.getObject(i)));
        return out;
    }

    public List<Show> shows(List<Integer> ids) throws IOException {
        List<Show> out = new ArrayList<>();
        if (ids.isEmpty()) return out;
        StringBuilder q = new StringBuilder();
        for (int id : ids) {
            if (q.length() > 0) q.append(',');
            q.append(id);
        }
        JsonArray a = local(() -> cat().dress(cat().many(ids))).getArray("shows");
        if (a != null) for (int i = 0; i < a.size(); i++) out.add(new Show(a.getObject(i)));
        return out;
    }

    public Show show(int id, boolean urgent) throws IOException {
        return new Show(local(() -> cat().dressOne(cat().show(id, urgent))));
    }

    private interface Job {
        JsonObject run() throws Exception;
    }

    private static com.mancat.local.Catalog cat() {
        return com.mancat.local.Catalog.get(com.mancat.app.App.get());
    }

    private static JsonObject local(Job job) throws IOException {
        try {
            return job.run();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e);
        }
    }

}
