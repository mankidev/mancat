package com.mancat.local;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class MuTags {

    private static final Map<String, String> OVERRIDE = new HashMap<>();
    private static final Map<String, String> BACK = new ConcurrentHashMap<>();
    private static final java.util.regex.Pattern PLURAL = java.util.regex.Pattern.compile("/(s|es|ies|ren|ves|men)$");

    static {
        OVERRIDE.put("Femdom / Female Dominance", "Female Domination");
        OVERRIDE.put("Tall Female Lead", "Tall Girl");
        OVERRIDE.put("Tall Female Character/s", "Tall Girl");
        BACK.put("Female Domination", "Femdom / Female Dominance");
        BACK.put("Tall Girl", "Tall Female Lead");
    }

    private static volatile boolean ready;
    private static volatile boolean loading;
    private static final List<String> names = new ArrayList<>();
    private static final Map<String, Integer> usage = new HashMap<>();
    private static final Set<String> spicy = new HashSet<>();
    private static final Map<Integer, List<String>> shown = new ConcurrentHashMap<>();
    private static final Map<Integer, Set<String>> live = new ConcurrentHashMap<>();
    private static final Set<String> seen = ConcurrentHashMap.newKeySet();
    private static volatile Set<String> anilist = Collections.emptySet();
    private static volatile boolean shownLoaded;

    private MuTags() {
    }

    public static String labelOf(String mu) {
        String o = OVERRIDE.get(mu);
        if (o != null) return o;
        if (mu == null) return null;
        return PLURAL.matcher(mu).replaceFirst("");
    }

    static List<String> same(String mu) {
        List<String> out = new ArrayList<>();
        out.add(mu);
        String label = labelOf(mu);
        for (Map.Entry<String, String> e : OVERRIDE.entrySet()) if (e.getValue().equals(label) && !out.contains(e.getKey())) out.add(e.getKey());
        return out;
    }

    static String mu(String label) {
        String b = BACK.get(label);
        if (b == null && !ready) {
            asset();
            b = BACK.get(label);
        }
        return b != null ? b : label;
    }

    static void anilist(Collection<String> taken) {
        Set<String> s = new HashSet<>();
        for (String t : taken) s.add(t.toLowerCase(java.util.Locale.ROOT));
        anilist = s;
    }

    private static void kick() {
        if (ready || loading) return;
        loading = true;
        Thread t = new Thread(MuTags::asset, "mutags");
        t.setDaemon(true);
        t.start();
    }

    static void asset() {
        if (ready) return;
        synchronized (names) {
            if (ready) return;
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                    com.mancat.app.App.get().getAssets().open("mucats.txt"), java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    String[] f = line.split("\t");
                    if (f.length < 3) continue;
                    String label = labelOf(f[0]);
                    if (!label.equals(f[0])) BACK.putIfAbsent(label, f[0]);
                    int u = Integer.parseInt(f[2]);
                    if (usage.containsKey(label)) {
                        usage.put(label, usage.get(label) + u);
                        continue;
                    }
                    names.add(label);
                    usage.put(label, u);
                    if ("1".equals(f[1])) spicy.add(label);
                }
            } catch (Exception ignored) {
            }
            ready = true;
        }
    }

    public static boolean has(String label) {
        if (label == null) return false;
        if (anilist.contains(label.toLowerCase(java.util.Locale.ROOT))) return false;
        if (BACK.containsKey(label) || seen.contains(label)) return true;
        if (!ready) {
            kick();
            return false;
        }
        return usage.containsKey(label);
    }

    public static List<String> labels(boolean mature) {
        asset();
        List<String> out = new ArrayList<>();
        for (String n : names) if ((mature || !spicy.contains(n)) && !anilist.contains(n.toLowerCase(java.util.Locale.ROOT))) out.add(n);
        return out;
    }

    static int usage(String label) {
        asset();
        Integer u = usage.get(label);
        return u == null ? 0 : u;
    }

    static double rarity(String label) {
        int u = usage(label);
        return u <= 0 ? 0 : Math.max(0, Math.log(60000.0 / (u + 1)));
    }

    static Set<String> broad() {
        asset();
        Set<String> out = new HashSet<>();
        for (Map.Entry<String, Integer> e : usage.entrySet()) if (e.getValue() > 3000) out.add(e.getKey());
        return out;
    }

    static List<String> shown(int id) {
        List<String> l = shown.get(id);
        return l == null ? Collections.emptyList() : l;
    }

    static List<String> of(int id) {
        Set<String> l = live.get(id);
        if (l == null) return shown(id);
        Set<String> out = new LinkedHashSet<>(shown(id));
        out.addAll(l);
        return new ArrayList<>(out);
    }

    static void member(int id, Collection<String> labels) {
        if (id == 0 || labels.isEmpty()) return;
        live.computeIfAbsent(id, k -> ConcurrentHashMap.newKeySet()).addAll(labels);
    }

    static void load(Store store) {
        kick();
        if (shownLoaded) return;
        synchronized (shown) {
            if (shownLoaded) return;
            Object o = store.get("mutagall3", 0);
            if (o instanceof JsonObject) for (Map.Entry<String, Object> e : ((JsonObject) o).entrySet()) {
                try {
                    List<String> l = new ArrayList<>();
                    for (Object x : (JsonArray) e.getValue()) {
                        String v = labelOf(String.valueOf(x));
                        if (!l.contains(v)) l.add(v);
                    }
                    shown.put(Integer.parseInt(e.getKey()), Collections.unmodifiableList(l));
                    seen.addAll(l);
                } catch (Exception ignored) {
                }
            }
            shownLoaded = true;
        }
    }

    static void putShown(Store store, int id, List<String> labels) {
        if (id == 0) return;
        load(store);
        synchronized (shown) {
            if (labels.equals(shown(id))) return;
            shown.put(id, Collections.unmodifiableList(new ArrayList<>(labels)));
            seen.addAll(labels);
            JsonObject all = new JsonObject();
            for (Map.Entry<Integer, List<String>> e : shown.entrySet()) {
                JsonArray a = new JsonArray();
                a.addAll(e.getValue());
                all.put(String.valueOf(e.getKey()), a);
            }
            store.put("mutagall3", all);
        }
    }
}
