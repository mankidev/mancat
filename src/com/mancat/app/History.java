package com.mancat.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.mancat.api.Api;
import com.mancat.api.Show;
import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonWriter;

import java.util.ArrayList;
import java.util.List;

public final class History {

    public static final class Item {
        public int show;
        public int owner;
        public String key = "";
        public String title;
        public String label;
        public String image;
        public String poster;
        public long pos;
        public long dur;
        public long at;
        public boolean done;
        public boolean quiet;
        public String nextKey;
        public String nextLabel;

        public boolean resumable() {
            return !done || nextKey != null;
        }

        public String playKey() {
            return done && nextKey != null ? nextKey : key;
        }

        public String playLabel() {
            return done && nextLabel != null ? nextLabel : label;
        }

        public String playImage() {
            return image;
        }

        public float fraction() {
            if (done || dur <= 0) return 0f;
            return Math.max(0f, Math.min(1f, (pos + 1) / (float) dur));
        }

        public String remaining() {
            if (done) return com.mancat.app.L.t("Up next");
            if (dur <= 0) return com.mancat.app.L.t("Resume");
            long left = Math.max(1, dur - pos - 1);
            return L.f("%s pages left", left);
        }

        JsonObject json() {
            JsonObject o = new JsonObject();
            o.put("show", show);
            o.put("key", key);
            o.put("title", title);
            o.put("label", label);
            o.put("image", image);
            o.put("poster", poster);
            o.put("pos", pos);
            o.put("dur", dur);
            o.put("at", at);
            o.put("done", done);
            o.put("quiet", quiet);
            o.put("nextKey", nextKey);
            o.put("nextLabel", nextLabel);
            return o;
        }

        static Item from(JsonObject o) {
            Item i = new Item();
            i.show = o.getInt("show", 0);
            i.owner = i.show;
            i.key = o.getString("key", "");
            i.title = com.mancat.api.Show.clean(o.getString("title", ""));
            i.label = o.getString("label", "");
            i.image = o.getString("image", null);
            i.poster = o.getString("poster", null);
            i.pos = o.getLong("pos", 0);
            i.dur = o.getLong("dur", 0);
            i.at = o.getLong("at", 0);
            i.done = o.getBoolean("done", false);
            i.quiet = o.getBoolean("quiet", false);
            i.nextKey = o.getString("nextKey", null);
            i.nextLabel = o.getString("nextLabel", null);
            return i;
        }
    }

    private static final int MAX = 80;
    private static SharedPreferences sp;
    private static final List<Item> items = new ArrayList<>();
    private static int version;

    static void init(Context c) {
        sp = c.getSharedPreferences("history2", Context.MODE_PRIVATE);
        try {
            JsonArray a = JsonParser.array().from(sp.getString("items", "[]"));
            for (int i = 0; i < a.size(); i++) items.add(Item.from(a.getObject(i)));
        } catch (Exception ignored) {
        }
    }

    public static synchronized int version() {
        return version;
    }

    private static boolean on() {
        return App.prefs().history();
    }

    public static synchronized List<Item> all() {
        List<Item> out = new ArrayList<>();
        if (!on()) return out;
        for (Item i : items) if (!i.quiet) out.add(i);
        return out;
    }

    public static synchronized List<Item> secret() {
        return new ArrayList<>(items);
    }

    public static synchronized List<Item> resumable() {
        List<Item> out = new ArrayList<>();
        if (!on()) return out;
        for (Item i : items) if (i.resumable() && !i.quiet) out.add(i);
        return out;
    }

    public static synchronized void remove(int show) {
        for (int i = items.size() - 1; i >= 0; i--) if (items.get(i).show == show) items.remove(i);
        version++;
        persist();
    }

    public static synchronized void clear() {
        items.clear();
        version++;
        persist();
    }

    public static synchronized Item of(int show) {
        if (!on()) return null;
        for (Item i : items) if (i.show == show && !i.quiet) return i;
        return null;
    }

    public static synchronized void record(Show show, String key, String label, int page, int pages, String nextKey, String nextLabel) {
        if (show == null || key == null) return;
        Item i = null;
        for (int k = 0; k < items.size(); k++) {
            if (items.get(k).show == show.id) {
                i = items.remove(k);
                break;
            }
        }
        if (i == null) i = new Item();
        i.show = show.id;
        i.owner = show.id;
        i.key = key;
        i.title = show.title;
        i.label = label;
        i.image = show.backdrop != null ? Api.img("w780", show.backdrop) : show.poster != null ? Api.img("w342", show.poster) : show.cover;
        i.poster = show.art();
        i.pos = page;
        i.dur = pages;
        i.at = System.currentTimeMillis();
        i.done = pages > 0 && page >= pages - 1;
        i.nextKey = nextKey;
        i.nextLabel = nextLabel;
        i.quiet = !on();
        items.add(0, i);
        while (items.size() > MAX) items.remove(items.size() - 1);
        version++;
        persist();
    }

    private static void persist() {
        JsonArray a = new JsonArray();
        for (Item i : items) a.add(i.json());
        sp.edit().putString("items", JsonWriter.string(a)).apply();
    }
}
