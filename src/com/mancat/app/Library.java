package com.mancat.app;

import android.content.Context;
import android.content.SharedPreferences;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;

import java.util.List;

public final class Library {

    private static Prefs prefs;
    private static int version;

    private Library() {
    }

    static void init(Context c, Prefs p) {
        prefs = p;
        migrate(c);
    }

    private static void migrate(Context c) {
        SharedPreferences old = c.getSharedPreferences("anilist", Context.MODE_PRIVATE);
        if (old.getAll().isEmpty()) return;
        try {
            JsonArray a = JsonParser.object().from(old.getString("cache", "{}")).getArray("entries");
            if (a != null) for (int i = 0; i < a.size(); i++) {
                JsonObject o = a.getObject(i);
                int id = o.getInt("mediaId", 0);
                if (id <= 0) continue;
                String status = o.getString("status", "");
                if (status.equals("CURRENT") || status.equals("PLANNING") || status.equals("REPEATING") || status.equals("PAUSED")) {
                    prefs.setFollow(id, true);
                }
                int progress = o.getInt("progress", 0);
                if (progress > prefs.progress(id)) prefs.setProgress(id, progress);
            }
        } catch (Exception ignored) {
        }
        old.edit().clear().commit();
        c.deleteSharedPreferences("anilist");
    }

    public static int version() {
        return version;
    }

    public static boolean follows(int id) {
        return prefs.follows(id);
    }

    public static List<Integer> followIds() {
        return prefs.follows();
    }

    public static int progress(int id) {
        return prefs.progress(id);
    }

    public static void setFollow(int id, boolean on) {
        prefs.setFollow(id, on);
        if (on) prefs.setSecret(id, false);
        version++;
    }

    public static boolean likesUser(String user) {
        return prefs.users(false).contains(user);
    }

    public static boolean secretUser(String user) {
        return prefs.users(true).contains(user);
    }

    public static List<String> users(boolean secret) {
        return prefs.users(secret);
    }

    public static void setUser(String user, boolean on) {
        prefs.setUser(user, false, on);
        if (on) prefs.setUser(user, true, false);
        version++;
    }

    public static void setSecretUser(String user, boolean on) {
        prefs.setUser(user, true, on);
        if (on) prefs.setUser(user, false, false);
        version++;
    }

    public static String avatar(String user) {
        return prefs.avatar(user);
    }

    public static void setAvatar(String user, String url) {
        prefs.setAvatar(user, url);
    }

    public static boolean secret(int id) {
        return prefs.secrets().contains(id);
    }

    public static List<Integer> secretIds() {
        return prefs.secrets();
    }

    public static void setSecret(int id, boolean on) {
        prefs.setSecret(id, on);
        if (on) prefs.setFollow(id, false);
        version++;
    }

    public static void watched(int id, int episode) {
        if (episode <= 0) return;
        if (episode > prefs.progress(id)) prefs.setProgress(id, episode);
        version++;
    }

    public static int readCount(int id) {
        return prefs.readKeys(id).size();
    }

    public static boolean read(int id, String key) {
        return prefs.readKeys(id).contains(key);
    }

    public static void markRead(int id, String key, float number) {
        java.util.Set<String> keys = new java.util.HashSet<>(prefs.readKeys(id));
        if (!keys.add(key)) return;
        prefs.setReadKeys(id, keys);
        if ((int) number > prefs.progress(id)) prefs.setProgress(id, (int) number);
        version++;
    }
}
