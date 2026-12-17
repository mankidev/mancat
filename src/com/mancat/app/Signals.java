package com.mancat.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonWriter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class Signals {

    private static final class Mark {
        int visits;
        long dwell;
        int chapters;
        int alike;
        int searched;
        int bounces;
        int led;
        long at;
    }

    private static final long DAY = 86400000L;
    private static final int KEEP = 400;
    private static final Map<Integer, Mark> marks = new HashMap<>();
    private static final List<String> queries = new ArrayList<>();
    private static boolean loaded;
    private static int version;

    private Signals() {
    }

    private static boolean on() {
        return App.prefs().history();
    }

    private static SharedPreferences sp() {
        return App.get().getSharedPreferences("signals", Context.MODE_PRIVATE);
    }

    private static void load() {
        if (loaded) return;
        loaded = true;
        marks.clear();
        queries.clear();
        SharedPreferences p = sp();
        try {
            JsonObject o = JsonParser.object().from(p.getString("marks", "{}"));
            for (String k : o.keySet()) {
                JsonArray a = o.getArray(k);
                Mark m = new Mark();
                m.visits = a.getInt(0);
                m.dwell = a.getLong(1);
                m.chapters = a.getInt(2);
                m.alike = a.getInt(3);
                m.searched = a.getInt(4);
                m.bounces = a.getInt(5);
                m.led = a.getInt(6);
                m.at = a.getLong(7);
                marks.put(Integer.parseInt(k), m);
            }
            JsonArray q = JsonParser.array().from(p.getString("queries", "[]"));
            for (int i = 0; i < q.size(); i++) queries.add(q.getString(i));
        } catch (Exception ignored) {
        }
    }

    private static void save() {
        version++;
        if (marks.size() > KEEP) {
            List<Integer> ids = new ArrayList<>(marks.keySet());
            ids.sort((x, y) -> Long.compare(marks.get(x).at, marks.get(y).at));
            for (int i = 0; i < ids.size() - KEEP; i++) marks.remove(ids.get(i));
        }
        JsonObject o = new JsonObject();
        for (Map.Entry<Integer, Mark> e : marks.entrySet()) {
            Mark m = e.getValue();
            JsonArray a = new JsonArray();
            a.add(m.visits);
            a.add(m.dwell);
            a.add(m.chapters);
            a.add(m.alike);
            a.add(m.searched);
            a.add(m.bounces);
            a.add(m.led);
            a.add(m.at);
            o.put(String.valueOf(e.getKey()), a);
        }
        JsonArray q = new JsonArray();
        q.addAll(queries);
        sp().edit().putString("marks", JsonWriter.string(o)).putString("queries", JsonWriter.string(q)).apply();
    }

    private static Mark mark(int id) {
        Mark m = marks.get(id);
        if (m == null) {
            m = new Mark();
            marks.put(id, m);
        }
        m.at = System.currentTimeMillis();
        return m;
    }

    public static synchronized void visit(int id, long ms) {
        if (id <= 0 || !on()) return;
        load();
        Mark m = mark(id);
        m.visits++;
        m.dwell += Math.max(0, ms);
        if (ms < 4000 && m.chapters == 0) m.bounces++;
        save();
    }

    public static synchronized void chapter(int id) {
        if (id <= 0 || !on()) return;
        load();
        mark(id).chapters++;
        save();
    }

    public static synchronized void alike(int from, int to) {
        if (to <= 0 || !on()) return;
        load();
        mark(to).alike++;
        if (from > 0 && from != to) mark(from).led++;
        save();
    }

    public static synchronized void searched(String query, int id) {
        if (!on()) return;
        load();
        if (query != null && !query.trim().isEmpty()) {
            String q = query.trim().toLowerCase(java.util.Locale.ROOT);
            queries.remove(q);
            queries.add(0, q);
            while (queries.size() > 40) queries.remove(queries.size() - 1);
        }
        if (id > 0) mark(id).searched++;
        save();
    }

    public static synchronized double score(int id) {
        if (!on()) return 0;
        load();
        Mark m = marks.get(id);
        if (m == null) return 0;
        double age = Math.max(0, System.currentTimeMillis() - m.at) / (double) DAY;
        double fade = Math.pow(0.5, age / 21.0);
        double v = 0.3 * Math.min(m.visits, 5)
                + 0.5 * Math.min(m.dwell / 60000.0, 4)
                + 1.5 * Math.min(m.chapters, 4)
                + 0.8 * Math.min(m.alike, 3)
                + 0.8 * Math.min(m.searched, 3)
                + 0.3 * Math.min(m.led, 3)
                - 0.6 * Math.min(m.bounces, 4);
        return v * fade;
    }

    public static synchronized List<Integer> top(int n) {
        List<Integer> out = new ArrayList<>();
        if (!on()) return out;
        load();
        Map<Integer, Double> s = new HashMap<>();
        for (int id : marks.keySet()) {
            double v = score(id);
            if (v > 0.5) s.put(id, v);
        }
        out.addAll(s.keySet());
        out.sort((x, y) -> Double.compare(s.get(y), s.get(x)));
        return out.size() > n ? new ArrayList<>(out.subList(0, n)) : out;
    }

    public static synchronized Set<Integer> cold() {
        Set<Integer> out = new HashSet<>();
        if (!on()) return out;
        load();
        for (Map.Entry<Integer, Mark> e : marks.entrySet()) {
            Mark m = e.getValue();
            if (m.bounces > 0 && m.chapters == 0 && score(e.getKey()) < 0) out.add(e.getKey());
        }
        return out;
    }
}
