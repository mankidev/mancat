package com.mancat.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

public final class Prefs {

    private final SharedPreferences sp;
    private final SharedPreferences pages;

    Prefs(Context c) {
        sp = c.getSharedPreferences("mancat", Context.MODE_PRIVATE);
        pages = c.getSharedPreferences("pages", Context.MODE_PRIVATE);
    }

    public String cover(int id) {
        return sp.getString("cover:" + id, null);
    }

    private static int coverVersion;

    public static int coverVersion() {
        return coverVersion;
    }

    public void cover(int id, String url) {
        if (java.util.Objects.equals(cover(id), url)) return;
        coverVersion++;
        if (url == null) sp.edit().remove("cover:" + id).apply();
        else sp.edit().putString("cover:" + id, url).apply();
    }

    public String sourceRepo() {
        return sp.getString("sourceRepo", "");
    }

    public void setSourceRepo(String url) {
        sp.edit().putString("sourceRepo", url).apply();
    }

    public java.util.List<String> sourceRepos() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String r : sourceRepo().split("\n")) if (!r.trim().isEmpty() && !out.contains(r.trim())) out.add(r.trim());
        return out;
    }

    public void setSourceRepos(java.util.List<String> repos) {
        setSourceRepo(String.join("\n", repos));
    }

    public String geminiKey() {
        return sp.getString("geminiKey", "");
    }

    public void setGeminiKey(String key) {
        sp.edit().putString("geminiKey", key == null ? "" : key.trim()).apply();
    }

    public int downloadHeight() {
        return sp.getInt("dlHeight", 1080);
    }

    public void setDownloadHeight(int h) {
        sp.edit().putInt("dlHeight", h).apply();
    }

    public String downloadLang() {
        return sp.getString("dlLang", L.code());
    }

    public void setDownloadLang(String lang) {
        sp.edit().putString("dlLang", lang).apply();
    }

    public synchronized java.util.Map<Integer, Integer> endShown() {
        java.util.Map<Integer, Integer> out = new java.util.LinkedHashMap<>();
        for (String part : sp.getString("endShown", "").split(",")) {
            int c = part.indexOf(':');
            if (c <= 0) continue;
            try {
                out.put(Integer.parseInt(part.substring(0, c)), Integer.parseInt(part.substring(c + 1)));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    public synchronized void addEndShown(java.util.Collection<Integer> ids) {
        java.util.Map<Integer, Integer> m = endShown();
        for (int id : ids) {
            Integer n = m.remove(id);
            m.put(id, n == null ? 1 : n + 1);
        }
        java.util.List<Integer> keys = new java.util.ArrayList<>(m.keySet());
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(0, keys.size() - 400); i < keys.size(); i++) {
            if (b.length() > 0) b.append(',');
            b.append(keys.get(i)).append(':').append(m.get(keys.get(i)));
        }
        sp.edit().putString("endShown", b.toString()).apply();
    }

    public String uiLang() {
        return sp.getString("uiLang", "auto");
    }

    public void setUiLang(String mode) {
        sp.edit().putString("uiLang", mode).apply();
    }

    public boolean ost() {
        return sp.getBoolean("ost", true);
    }

    public void setOst(boolean on) {
        sp.edit().putBoolean("ost", on).apply();
    }

    public boolean history() {
        return sp.getBoolean("history", true);
    }

    public void setHistory(boolean on) {
        sp.edit().putBoolean("history", on).apply();
    }

    public boolean dev() {
        return sp.getBoolean("dev", false);
    }

    public void setDev(boolean on) {
        sp.edit().putBoolean("dev", on).apply();
        com.mancat.reader.Trace.on = on;
        if (!on) com.mancat.reader.Trace.clear();
    }


    public boolean saver() {
        return sp.getBoolean("saver", true);
    }

    public void setSaver(boolean on) {
        sp.edit().putBoolean("saver", on).apply();
    }

    public boolean mature() {
        return sp.getBoolean("mature", false);
    }

    public void setMature(boolean on) {
        sp.edit().putBoolean("mature", on).apply();
    }

    public int page(int show, String key) {
        if (key == null) return 0;
        return pages.getInt(show + ":" + key, 0);
    }

    public int getPage(int show, String key) {
        if (key == null) return 0;
        return pages.getInt(show + ":" + key, 0);
    }

    public void setPage(int show, String key, int page, int total) {
        if (key == null) return;
        if (page <= 0 || total > 0 && page >= total - 1) pages.edit().remove(show + ":" + key).apply();
        else pages.edit().putInt(show + ":" + key, page).apply();
    }

    public int progress(int id) {
        return sp.getInt("progress:" + id, 0);
    }

    public void setProgress(int id, int episode) {
        sp.edit().putInt("progress:" + id, episode).apply();
    }

    public java.util.Set<String> readKeys(int id) {
        return sp.getStringSet("read:" + id, java.util.Collections.emptySet());
    }

    public void setReadKeys(int id, java.util.Set<String> keys) {
        sp.edit().putStringSet("read:" + id, keys).apply();
    }

    public List<Integer> interests() {
        List<Integer> out = new ArrayList<>();
        for (String x : sp.getString("interests", "").split(",")) {
            try {
                if (!x.isEmpty()) out.add(Integer.parseInt(x));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    public void addInterest(int id) {
        List<Integer> list = interests();
        list.remove((Integer) id);
        list.add(0, id);
        while (list.size() > 30) list.remove(list.size() - 1);
        StringBuilder b = new StringBuilder();
        for (int x : list) {
            if (b.length() > 0) b.append(',');
            b.append(x);
        }
        sp.edit().putString("interests", b.toString()).apply();
    }

    public Map<Integer, Integer> readShows() {
        Map<Integer, Integer> out = new java.util.HashMap<>();
        for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            if (!e.getKey().startsWith("read:") || !(e.getValue() instanceof java.util.Set) || ((java.util.Set<?>) e.getValue()).isEmpty()) continue;
            try {
                out.put(Integer.parseInt(e.getKey().substring(5)), ((java.util.Set<?>) e.getValue()).size());
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    public List<Integer> watched() {
        List<Integer> out = new ArrayList<>();
        for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            if (!e.getKey().startsWith("progress:") || !(e.getValue() instanceof Integer) || (Integer) e.getValue() <= 0) continue;
            try {
                out.add(Integer.parseInt(e.getKey().substring(9)));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    public List<Integer> follows() {
        return idList("follows");
    }

    public List<String> users(boolean secret) {
        List<String> out = new ArrayList<>();
        for (String s : sp.getString(secret ? "secretUsers" : "users", "").split("\n")) if (!s.isEmpty()) out.add(s);
        return out;
    }

    public void setUser(String user, boolean secret, boolean on) {
        LinkedHashSet<String> set = new LinkedHashSet<>(users(secret));
        if (on) set.add(user); else set.remove(user);
        sp.edit().putString(secret ? "secretUsers" : "users", String.join("\n", set)).apply();
    }

    public String avatar(String user) {
        return sp.getString("avatar:" + user, null);
    }

    public void setAvatar(String user, String url) {
        if (url != null && !url.isEmpty()) sp.edit().putString("avatar:" + user, url).apply();
    }

    public List<Integer> secrets() {
        return idList("secret");
    }

    public void setSecret(int id, boolean on) {
        LinkedHashSet<Integer> set = new LinkedHashSet<>(secrets());
        if (on) set.add(id); else set.remove(id);
        saveIds("secret", set);
    }

    private List<Integer> idList(String key) {
        List<Integer> out = new ArrayList<>();
        for (String s : sp.getString(key, "").split(",")) {
            if (!s.isEmpty()) out.add(Integer.parseInt(s));
        }
        return out;
    }

    private void saveIds(String key, java.util.Collection<Integer> ids) {
        StringBuilder sb = new StringBuilder();
        for (int i : ids) {
            if (sb.length() > 0) sb.append(',');
            sb.append(i);
        }
        sp.edit().putString(key, sb.toString()).apply();
    }

    public boolean follows(int id) {
        return follows().contains(id);
    }

    public void setFollow(int id, boolean on) {
        LinkedHashSet<Integer> set = new LinkedHashSet<>(follows());
        if (on) set.add(id); else set.remove(id);
        saveIds("follows", set);
    }
}
