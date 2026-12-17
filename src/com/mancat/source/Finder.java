package com.mancat.source;

import android.content.Context;
import android.content.SharedPreferences;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonWriter;
import com.mancat.api.Show;
import com.mancat.app.Sources;
import com.mancat.engine.source.Chapter;
import com.mancat.engine.source.Manga;
import com.mancat.engine.source.MangaSource;
import com.mancat.engine.source.SourceInfo;
import com.mancat.engine.source.TitleMatch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public final class Finder {

    private static final double ACCEPT = 0.88;
    private static final long MATCH_TTL = 3L * 86400 * 1000;
    private static final long KEEP_TTL = 30L * 86400 * 1000;
    private static final long CHAPTER_TTL = 20L * 60 * 1000;
    private static final int BASE = 10;
    private static final java.util.concurrent.ThreadPoolExecutor POOL = new java.util.concurrent.ThreadPoolExecutor(BASE, BASE, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
            new java.util.concurrent.PriorityBlockingQueue<>(), r -> {
        Thread t = new Thread(r, "finder");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static final ExecutorService PROBE = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "finder-probe");
        t.setDaemon(true);
        return t;
    });
    private static final java.util.concurrent.atomic.AtomicLong RANK = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong ORDER = new java.util.concurrent.atomic.AtomicLong();
    private static final ThreadLocal<Long> SLOT = new ThreadLocal<>();

    private static final class Task implements Runnable, Comparable<Task> {
        final long rank;
        final long order;
        final Runnable r;
        final Job owner;

        Task(Job owner, long rank, Runnable r) {
            this.owner = owner;
            this.rank = rank;
            Long own = SLOT.get();
            this.order = own != null ? own : ORDER.incrementAndGet();
            this.r = r;
        }

        @Override
        public void run() {
            SLOT.set(order);
            waitQuiet();
            RUNNING.put(Thread.currentThread(), owner);
            try {
                r.run();
            } finally {
                SLOT.remove();
                RUNNING.remove(Thread.currentThread());
                fit();
            }
        }

        @Override
        public int compareTo(Task o) {
            if (rank != o.rank) return rank > o.rank ? -1 : 1;
            return Long.compare(order, o.order);
        }
    }
    private static final Map<Thread, Job> RUNNING = new ConcurrentHashMap<>();
    private static volatile long quietUntil;

    public static void quiet(long ms) {
        quietUntil = ms <= 0 ? 0 : System.currentTimeMillis() + ms;
    }

    private static void waitQuiet() {
        while (true) {
            long q = quietUntil - System.currentTimeMillis();
            if (q <= 0) return;
            try {
                Thread.sleep(Math.min(q, 100));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static synchronized void fit() {
        int stale = 0;
        for (Job j : RUNNING.values()) if (j.idle()) stale++;
        int want = BASE + Math.min(stale, BASE);
        if (want > POOL.getMaximumPoolSize()) {
            POOL.setMaximumPoolSize(want);
            POOL.setCorePoolSize(want);
        } else if (want < POOL.getCorePoolSize()) {
            POOL.setCorePoolSize(want);
            POOL.setMaximumPoolSize(want);
        }
    }

    private static final Map<Integer, Job> JOBS = new ConcurrentHashMap<>();
    private static final Map<String, Object[]> CHAPTERS = new ConcurrentHashMap<>();
    private static SharedPreferences sp;
    private static final java.util.Set<String> BROKEN = ConcurrentHashMap.newKeySet();
    private static final long SETTLE_MS = 15000;
    private static final long EARLY_MS = 4000;
    private static final java.util.concurrent.ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "finder-timer");
        t.setDaemon(true);
        return t;
    });

    public static Entry rawEntry(int show, Entry e) {
        Job j = JOBS.get(show);
        if (j == null || e == null) return null;
        Entry out = new Entry(e.key, e.number);
        out.title = e.title;
        synchronized (j) {
            for (Map.Entry<String, List<Chapter>> l : j.lists.entrySet()) {
                SourceInfo info = Sources.info(l.getKey());
                Match m = j.matches.get(l.getKey());
                if (info == null || m == null || !isRaw(info.lang)) continue;
                for (Chapter c : l.getValue()) {
                    if (!e.key.equals(Chapter.key(c))) continue;
                    out.options.add(new Option(l.getKey(), info.lang, m.manga, c, Sources.quality(l.getKey())));
                    break;
                }
            }
        }
        return out.options.isEmpty() ? null : out;
    }

    public static void languageChanged() {
        JOBS.clear();
    }

    public static void clearCache() {
        JOBS.clear();
        CHAPTERS.clear();
    }

    public static void broken(String source) {
        BROKEN.add(source);
    }

    private Finder() {
    }

    private static java.io.File shelf;
    private static final Map<String, Integer> SPEED = new ConcurrentHashMap<>();

    private static final Map<String, long[]> CARD = new ConcurrentHashMap<>();
    private static final long REST_MS = 12L * 3600 * 1000;
    private static final long BAR_MS = 6L * 3600 * 1000;
    private static final long HOLD_MS = 1500;
    private static final Map<String, Long> BARRED = new ConcurrentHashMap<>();
    private static final Map<String, Long> BARRED_HOST = new ConcurrentHashMap<>();
    private static volatile String netKey = "other";
    private static volatile long netAt;
    private static final int FIRST_PREFERRED = 12;
    private static final int FIRST_OTHER = 8;

    public static void init(Context c) {
        sp = c.getSharedPreferences("finder", Context.MODE_PRIVATE);
        java.io.File old = new java.io.File(c.getCacheDir(), "chapters1");
        shelf = new java.io.File(c.getFilesDir(), "chapters1");
        if (!shelf.exists() && old.isDirectory()) old.renameTo(shelf);
        shelf.mkdirs();
        java.io.File dir = shelf;
        new Thread(() -> {
            java.io.File[] all = dir.listFiles();
            if (all == null) return;
            long cut = System.currentTimeMillis() - 14L * 86400 * 1000;
            for (java.io.File f : all) if (f.lastModified() < cut) f.delete();
        }, "shelf-trim").start();
        for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            if (e.getKey().startsWith("speed:") && e.getValue() instanceof Integer) SPEED.put(e.getKey().substring(6), (Integer) e.getValue());
            if (e.getKey().startsWith("bar:") && e.getValue() instanceof Long && (Long) e.getValue() > System.currentTimeMillis()) BARRED.put(e.getKey().substring(4), (Long) e.getValue());
            if (e.getKey().startsWith("barh:") && e.getValue() instanceof Long && (Long) e.getValue() > System.currentTimeMillis()) BARRED_HOST.put(e.getKey().substring(5), (Long) e.getValue());
            if (e.getKey().startsWith("card:") && e.getValue() instanceof String) {
                String[] p = ((String) e.getValue()).split(",");
                if (p.length == 4) {
                    try {
                        CARD.put(e.getKey().substring(5), new long[]{Long.parseLong(p[0]), Long.parseLong(p[1]), Long.parseLong(p[2]), Long.parseLong(p[3])});
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
    }

    private static long[] card(String id) {
        return CARD.computeIfAbsent(id, k -> new long[4]);
    }

    private static void scored(String id, boolean failed, boolean hit) {
        long[] c = card(id);
        String v;
        synchronized (c) {
            if (failed) {
                c[2]++;
                if (c[2] >= 3) c[3] = System.currentTimeMillis() + REST_MS;
            } else {
                c[0]++;
                if (hit) c[1]++;
                c[2] = 0;
                c[3] = 0;
            }
            v = c[0] + "," + c[1] + "," + c[2] + "," + c[3];
        }
        later("card:" + id, v);
    }

    private static final Map<String, Object> DIRTY = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicBoolean FLUSHING = new java.util.concurrent.atomic.AtomicBoolean();

    private static void later(String key, Object value) {
        if (sp == null) return;
        DIRTY.put(key, value);
        if (FLUSHING.compareAndSet(false, true)) TIMER.schedule(Finder::flush, 4, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static void flush() {
        FLUSHING.set(false);
        if (DIRTY.isEmpty()) return;
        SharedPreferences.Editor ed = sp.edit();
        for (String k : new ArrayList<>(DIRTY.keySet())) {
            Object v = DIRTY.remove(k);
            if (v instanceof Integer) ed.putInt(k, (Integer) v);
            else if (v instanceof Long) ed.putLong(k, (Long) v);
            else if (v != null) ed.putString(k, String.valueOf(v));
        }
        ed.commit();
    }

    private static boolean resting(String id) {
        long[] c = CARD.get(id);
        return c != null && c[3] > System.currentTimeMillis();
    }

    private static double hitRate(String id) {
        long[] c = CARD.get(id);
        if (c == null) return 0.1;
        return (c[1] + 0.5) / (c[0] + 5.0);
    }

    private static String net() {
        long now = android.os.SystemClock.uptimeMillis();
        if (now - netAt < 3000) return netKey;
        netKey = netNow();
        netAt = now;
        return netKey;
    }

    private static String bare(String host) {
        String h = host == null ? "" : host.toLowerCase(java.util.Locale.ROOT);
        return h.startsWith("www.") ? h.substring(4) : h;
    }

    public static boolean barredHost(String host) {
        if (host == null || BARRED_HOST.isEmpty()) return false;
        Long t = BARRED_HOST.get(net() + ":" + bare(host));
        return t != null && t > System.currentTimeMillis();
    }

    public static String network() {
        return net();
    }

    private static String mode(SourceInfo s) {
        String h = s.host();
        if (barredHost(h) && !com.mancat.app.Split.failed(h)) return "split";
        return "direct";
    }

    private static boolean reachable(SourceInfo s) {
        return s != null && !com.mancat.app.Split.failed(s.host());
    }

    private static boolean escalate(SourceInfo s, Exception e, String was) {
        if (s == null || s.nsfw || !unreachable(e)) return false;
        if (!barred(s.id)) bar(s.id);
        String now = mode(s);
        return !now.equals(was) || "split".equals(now);
    }

    private static String netNow() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) com.mancat.app.App.get().getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.Network n = cm == null ? null : cm.getActiveNetwork();
            android.net.NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            if (nc == null) return "none";
            if (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) return "vpn";
            if (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) {
                StringBuilder k = new StringBuilder();
                android.net.LinkProperties lp = cm.getLinkProperties(n);
                if (lp != null) {
                    for (java.net.InetAddress a : lp.getDnsServers()) k.append(a.getHostAddress()).append(',');
                    for (android.net.RouteInfo r : lp.getRoutes()) if (r.isDefaultRoute() && r.getGateway() != null) k.append(r.getGateway().getHostAddress()).append(',');
                    if (lp.getDomains() != null) k.append(lp.getDomains());
                }
                return "wifi-" + Integer.toHexString(k.toString().hashCode());
            }
            if (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)) return "cell";
            return "other";
        } catch (Exception e) {
            return "other";
        }
    }

    private static boolean barred(String id) {
        Long t = BARRED.get(net() + ":" + id);
        return t != null && t > System.currentTimeMillis();
    }

    private static boolean unreachable(Throwable e) {
        if (com.mancat.engine.net.Http.blocked(e)) return true;
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof java.net.UnknownHostException) return true;
            if (t.getCause() == t) break;
        }
        return false;
    }

    private static void bar(String id) {
        String key = net() + ":" + id;
        long until = System.currentTimeMillis() + BAR_MS;
        BARRED.put(key, until);
        SourceInfo s = Sources.info(id);
        String hk = s == null ? null : net() + ":" + bare(s.host());
        if (hk != null) BARRED_HOST.put(hk, until);
        later("bar:" + key, until);
        if (hk != null) later("barh:" + hk, until);
        trace("marked blocked (" + key + "), split for 6 hours");
    }

    private static boolean dex(SourceInfo s) {
        String h = bare(s.host());
        return h.equals("mangadex.org") || h.endsWith(".mangadex.org");
    }

    private static int rank(SourceInfo s) {
        return speed(s.id) - Sources.quality(s.id) * 20 - (int) (hitRate(s.id) * 30000);
    }

    private static int speed(String id) {
        Integer v = SPEED.get(id);
        return v == null ? 4000 : v;
    }

    private static void timed(String id, long ms) {
        int now = (int) Math.min(20000, ms);
        Integer old = SPEED.get(id);
        int v = old == null ? now : (old * 2 + now) / 3;
        SPEED.put(id, v);
        later("speed:" + id, v);
    }

    private static java.io.File shelved(String key) {
        if (shelf == null) return null;
        return new java.io.File(shelf, Integer.toHexString(key.hashCode()) + "-" + Integer.toHexString(key.length() * 31 + key.charAt(key.length() / 2)) + ".json");
    }

    private static final Map<String, java.util.Set<String>> LOCKS = new ConcurrentHashMap<>();
    private static final java.util.Set<String> PROBING = ConcurrentHashMap.newKeySet();
    private static final long LOCK_TTL = 86400L * 1000;
    private static final ExecutorService LOCK_POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "finder-lock");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private static java.util.Set<String> lockState(String key) {
        java.util.Set<String> got = LOCKS.get(key);
        if (got != null) return got;
        java.io.File f = shelved("lock|" + key);
        if (f == null || !f.exists() || System.currentTimeMillis() - f.lastModified() > LOCK_TTL) return null;
        try {
            String text = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
            String[] lines = text.split("\n");
            if (lines.length == 0 || !key.equals(lines[0])) return null;
            got = ConcurrentHashMap.newKeySet();
            for (int i = 1; i < lines.length; i++) if (!lines[i].isEmpty()) got.add(lines[i]);
        } catch (Exception e) {
            return null;
        }
        LOCKS.put(key, got);
        return got;
    }

    public static void lockedChapter(Option o) {
        if (o == null || o.manga == null || o.chapter == null) return;
        LOCKS.computeIfAbsent(o.source + "|" + o.manga.url, k -> ConcurrentHashMap.newKeySet()).add(o.chapter.url);
    }

    private static Boolean probeOne(MangaSource src, Manga m, Chapter c) {
        try {
            src.pages(m, c);
            return false;
        } catch (com.mancat.engine.source.SourceException e) {
            return e.reason == com.mancat.engine.source.SourceException.Reason.LOGIN_REQUIRED ? Boolean.TRUE : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static int probeLocks(String id, Manga m, List<Chapter> list) {
        String key = id + "|" + m.url;
        if (lockState(key) != null) return -1;
        SourceInfo info = Sources.info(id);
        MangaSource src = Sources.get(id);
        if (info == null || src == null || list.isEmpty() || !preferred().equals(info.lang)) return -1;
        if (!PROBING.add(key)) return -1;
        try {
            List<Chapter> sorted = new ArrayList<>();
            for (Chapter c : list) if (Chapter.numberOf(c) >= 0 && c.url != null && !c.url.isEmpty()) sorted.add(c);
            if (sorted.isEmpty()) return -1;
            sorted.sort((a, b) -> Float.compare(Chapter.numberOf(a), Chapter.numberOf(b)));
            int n = sorted.size();
            Boolean first = probeOne(src, m, sorted.get(0));
            if (first == null) return -1;
            Boolean last = n == 1 ? first : probeOne(src, m, sorted.get(n - 1));
            if (last == null) return -1;
            int lo = 0;
            int hi = n - 1;
            if (first.booleanValue() != last.booleanValue()) {
                while (hi - lo > 1) {
                    int mid = (lo + hi) >>> 1;
                    Boolean at = probeOne(src, m, sorted.get(mid));
                    if (at == null) return -1;
                    if (at.booleanValue() == first.booleanValue()) lo = mid;
                    else hi = mid;
                }
            }
            java.util.Set<String> locked = ConcurrentHashMap.newKeySet();
            for (int i = 0; i < n; i++) {
                boolean state = first.booleanValue() == last.booleanValue() ? first : i <= lo ? first : last;
                if (state) locked.add(sorted.get(i).url);
            }
            java.util.Set<String> seen = LOCKS.get(key);
            if (seen != null) locked.addAll(seen);
            LOCKS.put(key, locked);
            java.io.File f = shelved("lock|" + key);
            if (f != null) {
                try {
                    java.nio.file.Files.write(f.toPath(), (key + "\n" + String.join("\n", locked)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                } catch (Exception ignored) {
                }
            }
            return locked.size();
        } finally {
            PROBING.remove(key);
        }
    }

    private static final Map<String, java.util.concurrent.FutureTask<List<Chapter>>> FLIGHT = new java.util.concurrent.ConcurrentHashMap<>();

    private static List<Chapter> fetchChapters(String id, Manga m, String[] via) throws Exception {
        MangaSource src = Sources.get(id);
        SourceInfo si = Sources.info(id);
        String was = si == null ? "" : mode(si);
        for (int tries = 0; ; tries++) {
            try {
                return src == null ? Collections.<Chapter>emptyList() : src.chapters(m);
            } catch (Exception first) {
                if (tries >= 3 || !escalate(si, first, was)) throw first;
                String now = mode(si);
                trace("chapters " + id + ": " + was + " blocked, retrying " + now);
                was = now;
                via[0] = now;
            }
        }
    }

    private static List<Chapter> unshelve(String key) {
        java.io.File f = shelved(key);
        if (f == null || !f.exists() || System.currentTimeMillis() - f.lastModified() > 14L * 86400 * 1000) return null;
        try {
            String text = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
            com.grack.nanojson.JsonObject o = com.grack.nanojson.JsonParser.object().from(text);
            if (!key.equals(o.getString("key", ""))) return null;
            com.grack.nanojson.JsonArray a = o.getArray("list");
            List<Chapter> out = new ArrayList<>();
            for (int i = 0; i < a.size(); i++) {
                com.grack.nanojson.JsonArray r = a.getArray(i);
                Chapter c = new Chapter();
                c.url = r.getString(0, "");
                c.name = r.getString(1, "");
                c.scanlator = r.getString(2, "");
                c.dateUploaded = r.getLong(3, 0);
                c.number = (float) r.getDouble(4, -1);
                out.add(c);
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private static void shelve(String key, List<Chapter> list) {
        java.io.File f = shelved(key);
        if (f == null) return;
        try {
            com.grack.nanojson.JsonArray a = new com.grack.nanojson.JsonArray();
            for (Chapter c : list) {
                com.grack.nanojson.JsonArray r = new com.grack.nanojson.JsonArray();
                r.add(c.url);
                r.add(c.name);
                r.add(c.scanlator);
                r.add(c.dateUploaded);
                r.add((double) c.number);
                a.add(r);
            }
            com.grack.nanojson.JsonObject o = new com.grack.nanojson.JsonObject();
            o.put("key", key);
            o.put("list", a);
            java.io.File tmp = new java.io.File(f.getPath() + ".tmp");
            java.nio.file.Files.write(tmp.toPath(), com.grack.nanojson.JsonWriter.string(o).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            tmp.renameTo(f);
        } catch (Exception ignored) {
        }
    }

    public static final class Option {
        public final String source;
        public final String lang;
        public final Manga manga;
        public final Chapter chapter;
        public final int quality;

        Option(String source, String lang, Manga manga, Chapter chapter, int quality) {
            this.source = source;
            this.lang = lang;
            this.manga = manga;
            this.chapter = chapter;
            this.quality = quality;
        }

        public MangaSource engine() {
            return Sources.get(source);
        }
    }

    public static final class Entry {
        public final String key;
        public final float number;
        public String title = "";
        public long date;
        public final List<Option> options = new ArrayList<>();

        Entry(String key, float number) {
            this.key = key;
            this.number = number;
        }

        public Option best() {
            if (options.isEmpty()) return null;
            String lang = preferred();
            for (Option o : options) if (lang.equals(o.lang) && !BROKEN.contains(o.source)) return o;
            return options.get(0);
        }

        public boolean turkish() {
            for (Option o : options) if ("tr".equals(o.lang)) return true;
            return false;
        }

        public boolean raw() {
            for (Option o : options) if (!isRaw(o.lang)) return false;
            return !options.isEmpty();
        }

        public boolean preferredLang() {
            String lang = preferred();
            for (Option o : options) if (lang.equals(o.lang)) return true;
            return false;
        }

        public String label() {
            return com.mancat.app.L.f("Chapter %s", key);
        }
    }

    public static final class Result {
        public final List<Entry> entries;
        public final int searched;
        public final int total;
        public final boolean done;
        public int blocked;
        public List<String> elsewhere;

        Result(List<Entry> entries, int searched, int total, boolean done) {
            this.entries = entries;
            this.searched = searched;
            this.total = total;
            this.done = done;
        }

        public Entry first() {
            for (Entry e : entries) if (e.number >= 1) return e;
            return entries.isEmpty() ? null : entries.get(0);
        }

        public Entry find(String key) {
            for (Entry e : entries) if (e.key.equals(key)) return e;
            return null;
        }

        public Entry after(String key) {
            for (int i = 0; i < entries.size() - 1; i++) if (entries.get(i).key.equals(key)) return entries.get(i + 1);
            return null;
        }

        public Entry before(String key) {
            for (int i = 1; i < entries.size(); i++) if (entries.get(i).key.equals(key)) return entries.get(i - 1);
            return null;
        }
    }

    public interface Listener {
        void update(Result r);
    }

    public static Result last(int show) {
        Job j = JOBS.get(show);
        return j == null ? null : j.snapshot();
    }

    private static void trim() {
        long now = System.currentTimeMillis();
        CHAPTERS.values().removeIf(v -> now - (Long) v[0] > CHAPTER_TTL);
        while (CHAPTERS.size() > 60) {
            String oldest = null;
            long at = Long.MAX_VALUE;
            for (Map.Entry<String, Object[]> e : CHAPTERS.entrySet()) {
                long t = (Long) e.getValue()[0];
                if (t < at) {
                    at = t;
                    oldest = e.getKey();
                }
            }
            if (oldest == null) break;
            CHAPTERS.remove(oldest);
        }
        JOBS.values().removeIf(Job::expired);
        while (JOBS.size() >= 10) {
            Job oldest = null;
            for (Job o : JOBS.values()) if (o.idle() && (oldest == null || o.started < oldest.started)) oldest = o;
            if (oldest == null) break;
            JOBS.values().remove(oldest);
        }
    }

    public static void find(Show show, Listener l) {
        Job j = JOBS.get(show.id);
        Job old = null;
        if (j != null && j.vpn == com.mancat.app.Region.vpn() && !j.expired() && j.richer(show) && j.enrich(show)) {
            j.listen(l);
            for (Job o : JOBS.values()) if (o != j) o.park();
            return;
        }
        if (j != null && (j.richer(show) || j.vpn != com.mancat.app.Region.vpn())) {
            trace("finder (" + show.id + "): restarting search, " + (j.vpn != com.mancat.app.Region.vpn() ? "network changed" : "richer names") + ", old job done=" + j.done);
            j.retire();
            if (j.vpn == com.mancat.app.Region.vpn() && !j.done) old = j;
            j = null;
        }
        if (j == null || j.expired()) {
            trim();
            j = new Job(show);
            if (old != null) old.heir = j;
            JOBS.put(show.id, j);
            j.listen(l);
            TIMER.execute(j::start);
        } else {
            j.listen(l);
        }
        for (Job o : JOBS.values()) if (o != j) o.park();
        fit();
    }

    public static volatile java.util.function.Consumer<String> TRACE;

    public static void note(String text) {
        trace(text);
    }

    static void trace(String text) {
        java.util.function.Consumer<String> t = TRACE;
        if (t != null) t.accept(text);
    }

    private static String via(SourceInfo s) {
        String m = mode(s);
        return (s.nsfw ? "+18 " : "") + s.lang + ("split".equals(m) ? " SPLIT" : "");
    }

    public static void seed(int show, String source, Manga m) {
        if (sp == null || sp.contains("m:" + show)) return;
        JsonObject e = new JsonObject();
        e.put("s", source);
        e.put("u", m.url);
        e.put("t", m.title);
        JsonArray a = new JsonArray();
        a.add(e);
        JsonObject o = new JsonObject();
        o.put("at", System.currentTimeMillis() - MATCH_TTL - 60000);
        o.put("sources", Sources.count());
        o.put("list", a);
        sp.edit().putString("m:" + show, JsonWriter.string(o)).apply();
    }

    public static void again(Show show, Listener l) {
        Job j = JOBS.remove(show.id);
        if (j != null) j.retire();
        find(show, l);
    }

    public static void park(int show) {
        Job j = JOBS.get(show);
        if (j != null) j.park();
    }

    public static void forget(Listener l) {
        for (Job j : JOBS.values()) j.unlisten(l);
    }

    private static final class Match {
        final String source;
        final Manga manga;

        Match(String source, Manga manga) {
            this.source = source;
            this.manga = manga;
        }
    }

    private static final class Job {
        volatile Show show;
        final long started = System.currentTimeMillis();
        final List<Listener> listeners = new ArrayList<>();
        final Map<String, Match> matches = new LinkedHashMap<>();
        final Map<String, List<Chapter>> lists = new LinkedHashMap<>();
        final AtomicInteger pending = new AtomicInteger();
        volatile Job heir;
        int searched;
        int total;
        boolean done;
        Result result = new Result(Collections.emptyList(), 0, 0, false);

        final boolean vpn = com.mancat.app.Region.vpn();

        Job(Show show) {
            this.show = show;
        }

        boolean richer(Show s) {
            synchronized (this) {
                if (!lists.isEmpty() || !matches.isEmpty()) return false;
            }
            return s.trNames.size() > show.trNames.size() || s.names.size() > show.names.size() || s.rawNames.size() > show.rawNames.size();
        }

        private volatile boolean retired;

        synchronized void retire() {
            retired = true;
            listeners.clear();
        }

        void hand(String id, List<Chapter> list) {
            Job h = heir;
            if (h == null || list == null || list.isEmpty()) return;
            Match m;
            synchronized (this) {
                m = matches.get(id);
            }
            if (m != null) h.adopt(id, m, list);
        }

        void adopt(String id, Match m, List<Chapter> list) {
            boolean fin;
            synchronized (this) {
                if (lists.containsKey(id)) return;
                matches.putIfAbsent(id, m);
                lists.put(id, list);
                fin = done;
            }
            trace("chapters " + id + ": reused from previous search, " + list.size() + " chapters");
            publish(fin);
            if (fin) saveMatches();
            hand(id, list);
        }

        synchronized boolean idle() {
            return listeners.isEmpty();
        }

        boolean expired() {
            return done && System.currentTimeMillis() - started > CHAPTER_TTL;
        }

        private volatile long rank = RANK.incrementAndGet();
        private boolean parked;
        private final List<Runnable> parkedWork = new ArrayList<>();
        volatile List<String> elsewhere;
        final Map<String, Integer> blank = new ConcurrentHashMap<>();
        final Map<String, Manga> droppedOnly = new ConcurrentHashMap<>();

        private void work(Runnable r) {
            POOL.execute(new Task(this, rank, () -> {
                synchronized (this) {
                    if (parked) {
                        parkedWork.add(r);
                        return;
                    }
                }
                r.run();
            }));
        }

        final Map<String, java.util.Set<String>> asked = new ConcurrentHashMap<>();

        boolean enrich(Show s) {
            List<Object[]> extra = new ArrayList<>();
            synchronized (this) {
                if (done || retired) return false;
                show = s;
                for (SourceInfo info : plan) {
                    java.util.Set<String> was = asked.get(info.id);
                    if (was == null || matches.containsKey(info.id) || failed.contains(info.id)) continue;
                    List<String> qs = new ArrayList<>(baseQueries(info));
                    qs.removeAll(was);
                    if (!qs.isEmpty()) extra.add(new Object[]{info, qs});
                }
                total += extra.size();
                pending.addAndGet(extra.size());
            }
            trace("finder (" + s.id + "): richer names, search kept, " + extra.size() + " sites get the new names");
            for (Object[] e : extra) {
                SourceInfo info = (SourceInfo) e[0];
                @SuppressWarnings("unchecked") List<String> qs = (List<String>) e[1];
                work(() -> step(info, qs, 0, new java.util.HashSet<>(), false));
            }
            return true;
        }

        synchronized void park() {
            if (parked || done || retired || !listeners.isEmpty()) return;
            parked = true;
            trace("finder (" + show.id + "): paused, another series opened, searched " + searched + "/" + total);
            savePartial();
        }

        synchronized void listen(Listener l) {
            rank = RANK.incrementAndGet();
            if (parked) {
                parked = false;
                trace("finder (" + show.id + "): resumed, " + parkedWork.size() + " waiting steps");
                for (Runnable r : parkedWork) POOL.execute(new Task(this, rank, r));
                parkedWork.clear();
                if (settleLater) {
                    settleLater = false;
                    TIMER.schedule(this::settle, SETTLE_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
                }
            }
            if (!listeners.contains(l)) listeners.add(l);
            Result r = result;
            trace("finder (" + show.id + "): listener attached, " + listeners.size() + " listening, searched " + r.searched + "/" + r.total + ", " + r.entries.size() + " chapters, retired=" + retired);
            if (r.searched > 0 || r.done || !r.entries.isEmpty()) l.update(r);
        }

        synchronized void unlisten(Listener l) {
            listeners.remove(l);
        }

        synchronized Result snapshot() {
            return result;
        }

        private boolean settleLater;

        private void settle() {
            synchronized (this) {
                if (parked) {
                    settleLater = true;
                    return;
                }
                if (done || lists.isEmpty()) return;
                done = true;
            }
            savePartial();
            publish(true);
        }

        void start() {
            TIMER.schedule(this::settle, SETTLE_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
            List<SourceInfo> all = Sources.all();
            boolean mature = com.mancat.app.App.prefs().mature();
            Map<String, Manga> cached = readMatches();
            List<SourceInfo> todo = new ArrayList<>();
            boolean hentai = hentai();
            boolean adult = hentai || show.mature;
            int skipped = 0;
            int rested = 0;
            List<SourceInfo> tired = new ArrayList<>();
            for (SourceInfo s : all) {
                if (s.nsfw && (!mature || !adult) || hentai && !s.nsfw) continue;
                if (resting(s.id) && !(s.nsfw && vpn)) {
                    rested++;
                    tired.add(s);
                    continue;
                }
                if (barred(s.id)) {
                    skipped++;
                    if (!reachable(s)) continue;
                }
                todo.add(s);
            }
            trace("finder (" + show.id + "): network " + net() + ", pack has " + all.size() + " sites, blocked on this network " + skipped + " (split search)" + ", resting " + rested);
            synchronized (this) {
                total = todo.size();
            }
            todo.sort((a, b) -> {
                int da = dex(a) ? 1 : 0;
                int db = dex(b) ? 1 : 0;
                if (da != db) return db - da;
                int ra = isRaw(a.lang) ? 1 : 0;
                int rb = isRaw(b.lang) ? 1 : 0;
                if (ra != rb) return rb - ra;
                int pa = preferred().equals(a.lang) ? 1 : 0;
                int pb = preferred().equals(b.lang) ? 1 : 0;
                if (pa != pb) return pb - pa;
                return Integer.compare(rank(a), rank(b));
            });
            if (!tired.isEmpty()) {
                StringBuilder names = new StringBuilder();
                for (SourceInfo s : tired) names.append(names.length() == 0 ? "" : ", ").append(s.id);
                trace("finder (" + show.id + "): resting sites go last: " + names);
                todo.addAll(tired);
                synchronized (this) {
                    total = todo.size();
                }
            }
            Map<String, Manga> valid = new LinkedHashMap<>();
            if (cached != null) for (Map.Entry<String, Manga> e : cached.entrySet()) {
                SourceInfo ci = Sources.info(e.getKey());
                if (Sources.get(e.getKey()) == null || ci == null || hentai && !ci.nsfw || ci.nsfw && (!mature || !adult) || barred(e.getKey()) && !reachable(ci)) continue;
                valid.put(e.getKey(), e.getValue());
            }
            plan = todo;
            if (!valid.isEmpty()) {
                fromCache = true;
                List<SourceInfo> extra = new ArrayList<>();
                boolean save = com.mancat.app.Data.saving();
                if (recheck && !save) {
                    int own = 0;
                    int other = 0;
                    for (SourceInfo s : todo) {
                        if (valid.containsKey(s.id)) continue;
                        if (isRaw(s.lang) || dex(s) || (preferred().equals(s.lang) ? own++ < FIRST_PREFERRED : other++ < FIRST_OTHER)) extra.add(s);
                        else later.add(s);
                    }
                }
                synchronized (this) {
                    searched = total - extra.size() - later.size();
                    for (Map.Entry<String, Manga> e : valid.entrySet()) matches.put(e.getKey(), new Match(e.getKey(), e.getValue()));
                }
                pending.set(valid.size() + extra.size());
                trace("finder (" + show.id + "): cached " + valid.size() + " site matches" + (recheck ? ", recheck " + extra.size() + " sites, then " + later.size() : "") + ", candidates " + todo.size());
                for (Map.Entry<String, Manga> e : valid.entrySet()) work(() -> chapters(e.getKey(), e.getValue()));
                if (!extra.isEmpty()) {
                    synchronized (this) {
                        held = () -> {
                            trace("finder (" + show.id + "): recheck starting, " + extra.size() + " site");
                            for (SourceInfo s : extra) work(() -> search(s));
                        };
                    }
                    TIMER.schedule(this::release, HOLD_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
                }
                return;
            }
            if (todo.isEmpty()) {
                finish();
                return;
            }
            List<SourceInfo> first = new ArrayList<>();
            int own = 0;
            int other = 0;
            boolean save = com.mancat.app.Data.saving();
            int ownMost = save ? FIRST_PREFERRED / 2 : FIRST_PREFERRED;
            int otherMost = save ? FIRST_OTHER / 2 : FIRST_OTHER;
            for (SourceInfo s : todo) {
                if (isRaw(s.lang) || dex(s)) first.add(s);
                else if (preferred().equals(s.lang) ? own++ < ownMost : other++ < otherMost) first.add(s);
                else later.add(s);
            }
            synchronized (this) {
                total = first.size();
            }
            pending.set(first.size());
            if (save) trace("finder (" + show.id + "): data saver on, smaller first wave, second wave only without results");
            trace("finder (" + show.id + "): no cache, first wave " + first.size() + " sites, then " + later.size() + " site");
            if (show.id > 0 && !hentai()) PROBE.execute(this::probe);
            for (SourceInfo s : first) work(() -> search(s));
            if (!later.isEmpty() && !save) TIMER.schedule(this::early, EARLY_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        }

        private void probe() {
            List<String> titles = new ArrayList<>();
            if (show.title != null) titles.add(show.title);
            titles.addAll(show.names);
            List<String> langs = com.mancat.local.MangaDex.languages(show.id, titles);
            if (langs == null) {
                trace("finder (" + show.id + "): mangadex language check found nothing");
                return;
            }
            String want = preferred();
            boolean own = false;
            for (String l : langs) own |= l.equals(want) || l.startsWith(want + "-");
            if (!own && !"en".equals(want) && !com.mancat.app.Data.saving()) {
                trace("finder (" + show.id + "): mangadex has no " + want + ", second wave starts now");
                early();
            }
            for (String l : langs) if (l.equals(want) || l.startsWith(want + "-") || "en".equals(l)) {
                trace("finder (" + show.id + "): mangadex has " + langs);
                return;
            }
            elsewhere = langs;
            trace("finder (" + show.id + "): mangadex has only " + langs + ", no " + want + " or en");
            boolean d;
            synchronized (this) {
                d = done;
            }
            publish(d);
        }

        private void early() {
            List<SourceInfo> next;
            synchronized (this) {
                if (retired || done || later.isEmpty() || enough()) return;
                next = new ArrayList<>(later);
                later.clear();
                total += next.size();
                pending.addAndGet(next.size());
            }
            for (SourceInfo s : next) work(() -> search(s));
        }

        private final List<SourceInfo> later = new ArrayList<>();
        private Runnable held;

        private void release() {
            Runnable h;
            synchronized (this) {
                h = held;
                held = null;
            }
            if (h != null && !retired) h.run();
        }

        private boolean enough() {
            int own = 0;
            int other = 0;
            synchronized (this) {
                for (Map.Entry<String, List<Chapter>> e : lists.entrySet()) {
                    SourceInfo info = Sources.info(e.getKey());
                    if (info == null || e.getValue().isEmpty() || isRaw(info.lang)) continue;
                    if (preferred().equals(info.lang)) own++;
                    else other++;
                }
            }
            return "en".equals(preferred()) ? own >= 2 : own >= 1 && other >= 1;
        }

        private final java.util.Set<String> GENERIC = new java.util.HashSet<>(java.util.Arrays.asList(
                "isekai", "tensei", "tensai", "sekai", "kimi", "boku", "watashi", "ore", "the", "level", "solo", "return", "regression",
                "reincarnated", "reincarnation", "villainess", "murim", "martial", "master", "dungeon", "hunter", "legend", "heavenly",
                "akuyaku", "maou", "yuusha", "saikyou", "kono", "ano", "sono", "ichiban", "shin", "kami", "otome", "seijo", "my", "how", "when"));

        private List<String> queries(SourceInfo s) {
            return deep ? extraQueries(s) : baseQueries(s);
        }

        private List<String> extraQueries(SourceInfo s) {
            List<String> base = baseQueries(s);
            List<String> out = new ArrayList<>();
            for (String t : show.names) {
                if (out.size() >= 3) break;
                if (t == null || t.isEmpty() || base.contains(t) || out.contains(t) || !t.matches(".*[A-Za-z].*")) continue;
                out.add(t);
            }
            return out;
        }

        private List<String> baseQueries(SourceInfo s) {
            List<String> out = new ArrayList<>();
            if (isRaw(s.lang)) {
                for (String t : show.rawNames) {
                    if (out.size() >= 2) break;
                    if (t != null && !t.trim().isEmpty() && !out.contains(t.trim()) && !t.matches(".*[A-Za-z].*")) out.add(t.trim());
                }
                return out;
            }
            if ("tr".equals(s.lang)) for (String t : show.trNames) if (out.size() < 2 && !out.contains(t)) out.add(t);
            int latin = 0;
            List<String> order = new ArrayList<>(show.names);
            if (show.romanized() && show.romaji != null && order.remove(show.romaji)) order.add(show.romaji);
            for (String t : order) {
                if (latin >= 3) break;
                if (t == null || t.isEmpty() || out.contains(t)) continue;
                if (!t.matches(".*[A-Za-z].*")) continue;
                out.add(t);
                latin++;
            }
            int cap = "tr".equals(s.lang) ? 3 : 2;
            if (out.size() < cap) for (String t : show.names) {
                String b = brief(t);
                if (b != null && !out.contains(b)) {
                    out.add(b);
                    break;
                }
            }
            return out.size() > cap ? new ArrayList<>(out.subList(0, cap)) : out;
        }

        private String brief(String t) {
            if (t == null) return null;
            String[] words = t.trim().split("[^\\p{L}\\p{N}']+");
            if (words.length < 4) return null;
            String w = words[0];
            if (w.length() < 5 || !w.matches("[A-Za-z]+") || GENERIC.contains(w.toLowerCase(java.util.Locale.ROOT))) return null;
            return w;
        }

        private double loose(String n, String t) {
            double s = TitleMatch.strict(n, t);
            if (s >= ACCEPT) return s;
            java.util.regex.Matcher m = SUB.matcher(t);
            if (m.find() && descriptive(t.substring(m.end())) && TitleMatch.strict(n, t.substring(0, m.start())) >= 0.95) return ACCEPT;
            m = SUB.matcher(n);
            if (m.find() && descriptive(n.substring(m.end())) && TitleMatch.strict(n.substring(0, m.start()), t) >= 0.95) return ACCEPT;
            return s;
        }

        private double altScore(String alt) {
            List<String> names = new ArrayList<>(show.names);
            names.addAll(show.trNames);
            double best = 0;
            for (String piece : alt.split("[;,/|\\n]")) {
                String x = piece.trim();
                if (x.isEmpty()) continue;
                for (String n : names) best = Math.max(best, loose(n, x));
            }
            return best;
        }

        private boolean exact(Manga m) {
            String t = m.title == null ? "" : m.title.trim();
            for (String n : show.names) if (t.equalsIgnoreCase(n.trim())) return true;
            for (String n : show.rawNames) if (t.equals(n.trim())) return true;
            return false;
        }

        private double score(Manga m) {
            double best = 0;
            List<String> names = new ArrayList<>(show.names);
            names.addAll(show.trNames);
            names.addAll(show.rawNames);
            for (String n : names) {
                best = Math.max(best, loose(n, m.title));
                if (m.title != null) for (String part : m.title.split("\\s*\\|\\s*")) {
                    String x = part.trim();
                    if (x.isEmpty()) continue;
                    if (m.title.contains("|")) best = Math.max(best, loose(n, x));
                    String bare = doujin(x);
                    if (!bare.isEmpty() && !bare.equals(x)) best = Math.max(best, loose(n, bare));
                }
                if (!m.altTitle.isEmpty()) for (String alt : m.altTitle.split("[;,/|]")) best = Math.max(best, loose(n, alt.trim()));
            }
            return variant(m.title) ? Math.min(best, ACCEPT - 0.01) : best;
        }

        private String doujin(String t) {
            String x = t.replaceAll("^\\s*(\\([^)]*\\)\\s*)?(\\[[^\\]]*\\]\\s*)+", "");
            x = x.replaceAll("(\\s*(\\[[^\\]]*\\]|\\([^)]*\\)|\\{[^}]*\\}))+\\s*$", "");
            return x.trim();
        }

        private boolean variant(String title) {
            if (!edition(title)) return false;
            for (String n : show.names) if (edition(n)) return false;
            return true;
        }

        private void search(SourceInfo s) {
            step(s, null, 0, null, !deep && !isRaw(s.lang));
        }

        private void step(SourceInfo s, List<String> qs, int qi, java.util.Set<String> looked, boolean wide) {
            com.mancat.engine.net.Http.QUICK.set(8000);
            try {
                searchNow(s, qs, qi, looked, wide);
            } finally {
                com.mancat.engine.net.Http.QUICK.remove();
            }
        }

        private void searchNow(SourceInfo s, List<String> qs, int qi, java.util.Set<String> looked, boolean wide) {
            boolean again = false;
            try {
                MangaSource src = Sources.get(s.id);
                if (retired || src == null || !src.supportsSearch()) return;
                if (qs == null) {
                    qs = new ArrayList<>(queries(s));
                    looked = new java.util.HashSet<>();
                }
                int outcome = 0;
                body:
                if (qi < qs.size()) {
                    if (retired) return;
                    String q = qs.get(qi);
                    synchronized (this) {
                        if (matches.containsKey(s.id)) {
                            outcome = 3;
                            break body;
                        }
                    }
                    java.util.Set<String> mine = asked.computeIfAbsent(s.id, k -> ConcurrentHashMap.newKeySet());
                    if (mine.contains(q) && !(qi + 1 >= qs.size() && droppedOnly.containsKey(s.id))) {
                        if (qi + 1 < qs.size()) {
                            List<String> nq = qs;
                            java.util.Set<String> nl = looked;
                            boolean nw = wide;
                            int next = qi + 1;
                            again = true;
                            work(() -> step(s, nq, next, nl, nw));
                            return;
                        }
                        outcome = 3;
                        break body;
                    }
                    List<Manga> found;
                    long t0 = System.currentTimeMillis();
                    try {
                        String was = mode(s);
                        for (int tries = 0; ; tries++) {
                            try {
                                found = src.search(q, 1).items;
                                break;
                            } catch (Exception first) {
                                if (tries >= 3 || !escalate(s, first, was)) throw first;
                                String now = mode(s);
                                trace("search " + s.id + ": " + was + " blocked, retrying " + now);
                                was = now;
                                t0 = System.currentTimeMillis();
                            }
                        }
                        timed(s.id, System.currentTimeMillis() - t0);
                        mine.add(q);
                        if (found.isEmpty()) blank.merge(s.id, 1, Integer::sum);
                        trace("search " + s.id + " (" + via(s) + "): " + (System.currentTimeMillis() - t0) + " ms, " + found.size() + " results");
                    } catch (Exception e) {
                        trace("search " + s.id + " (" + via(s) + "): ERROR " + (System.currentTimeMillis() - t0) + " ms, " + e.getClass().getSimpleName() + ": " + e.getMessage());
                        if (unreachable(e) && !s.nsfw && !barred(s.id)) bar(s.id);
                        timed(s.id, 20000);
                        failed.add(s.id);
                        if (com.mancat.engine.net.Http.blocked(e)) blocked.add(s.id);
                        else if (!unreachable(e)) scored(s.id, true, false);
                        outcome = 2;
                        break body;
                    }
                    Manga pick = null;
                    double top = 0;
                    for (Manga m : found) {
                        double sc = score(m);
                        boolean better;
                        if (pick == null) better = sc > top;
                        else if (dropped(pick) != dropped(m) && Math.abs(sc - top) <= 0.05) better = sc > 0 && !dropped(m);
                        else better = sc > top || sc == top && sc > 0 && !exact(pick) && exact(m);
                        if (better) {
                            top = sc;
                            pick = m;
                        }
                    }
                    if ((pick == null || top < ACCEPT) && "tr".equals(s.lang)) {
                        int tried = 0;
                        for (Manga m : found) {
                            if (tried >= 2 || looked.size() >= 3) break;
                            if (m.url == null || NOVEL.matcher(m.title).find() || variant(m.title) || !looked.add(m.url)) continue;
                            tried++;
                            try {
                                Manga d = src.details(m);
                                String alt = d == null ? null : d.altTitle;
                                if (alt == null || alt.isEmpty()) continue;
                                double sc = altScore(alt);
                                if (sc >= ACCEPT) {
                                    pick = m;
                                    top = sc;
                                    break;
                                }
                            } catch (Exception ignored) {
                            }
                        }
                    }
                    if (pick != null && top >= ACCEPT && dropped(pick) && qi + 1 < qs.size()) {
                        droppedOnly.putIfAbsent(s.id, pick);
                        trace("search " + s.id + ": only a dropped entry so far, trying the next name");
                        pick = null;
                    }
                    if (pick == null && qi + 1 >= qs.size()) {
                        Manga kept = droppedOnly.remove(s.id);
                        if (kept != null) {
                            pick = kept;
                            top = ACCEPT;
                        }
                    }
                    if (pick != null && top >= ACCEPT) {
                        droppedOnly.remove(s.id);
                        pick.sourceId = s.id;
                        synchronized (this) {
                            if (matches.containsKey(s.id)) {
                                outcome = 3;
                                break body;
                            }
                            matches.put(s.id, new Match(s.id, pick));
                        }
                        outcome = 1;
                        trace("matched " + s.id + ": " + pick.title);
                        pending.incrementAndGet();
                        chapters(s.id, pick);
                        break body;
                    }
                    if (wide && qi == qs.size() - 1 && elsewhere != null && blank.getOrDefault(s.id, 0) >= qs.size()) {
                        wide = false;
                        trace("search " + s.id + ": no results for any name and no translation on mangadex, extra names skipped");
                    }
                    if (wide && qi == qs.size() - 1) {
                        wide = false;
                        boolean none;
                        synchronized (this) {
                            none = matches.isEmpty();
                        }
                        if (none) {
                            List<String> more = extraQueries(s);
                            more.removeAll(qs);
                            if (!more.isEmpty()) {
                                widened.add(s.id);
                                qs.addAll(more);
                            }
                        }
                    }
                    if (qi + 1 < qs.size()) {
                        List<String> nq = qs;
                        java.util.Set<String> nl = looked;
                        boolean nw = wide;
                        int next = qi + 1;
                        again = true;
                        work(() -> step(s, nq, next, nl, nw));
                        return;
                    }
                }
                if (outcome == 1 || outcome == 0 && !deep) scored(s.id, false, outcome == 1);
            } finally {
                if (!again) {
                    synchronized (this) {
                        searched++;
                    }
                    if (pending.decrementAndGet() == 0) finish();
                    else publish(done);
                }
            }
        }

        private void chapters(String id, Manga m) {
            long t0 = System.currentTimeMillis();
            String how = "net";
            int got = -1;
            try {
                String key = id + "|" + m.url;
                lockState(key);
                Object[] hit = CHAPTERS.get(key);
                List<Chapter> list;
                if (hit != null && System.currentTimeMillis() - (Long) hit[0] < CHAPTER_TTL) {
                    @SuppressWarnings("unchecked") List<Chapter> l = (List<Chapter>) hit[1];
                    list = l;
                    how = "bellek";
                } else {
                    List<Chapter> kept = unshelve(key);
                    if (kept != null && !kept.isEmpty()) {
                        synchronized (this) {
                            lists.put(id, kept);
                        }
                        hand(id, kept);
                        trace("chapters " + id + ": shelf " + kept.size() + " chapters, " + (System.currentTimeMillis() - t0) + " ms");
                        publish(done);
                    }
                    String[] via = {how};
                    try {
                        java.util.concurrent.FutureTask<List<Chapter>> mine = new java.util.concurrent.FutureTask<>(() -> fetchChapters(id, m, via));
                        java.util.concurrent.FutureTask<List<Chapter>> f = FLIGHT.putIfAbsent(key, mine);
                        if (f == null) {
                            f = mine;
                            try {
                                mine.run();
                            } finally {
                                FLIGHT.remove(key, mine);
                            }
                        } else {
                            via[0] = "shared request";
                        }
                        try {
                            list = f.get();
                        } catch (java.util.concurrent.ExecutionException ee) {
                            Throwable cause = ee.getCause();
                            throw cause instanceof Exception ? (Exception) cause : new Exception(cause);
                        }
                    } catch (Exception e) {
                        if (kept == null) throw e;
                        list = kept;
                    }
                    how = via[0];
                    CHAPTERS.put(key, new Object[]{System.currentTimeMillis(), list});
                    if (!list.isEmpty()) shelve(key, list);
                }
                if (!list.isEmpty()) {
                    synchronized (this) {
                        lists.put(id, list);
                    }
                    hand(id, list);
                    List<Chapter> probe = list;
                    LOCK_POOL.execute(() -> {
                        int locked = probeLocks(id, m, probe);
                        if (locked < 0) return;
                        trace("chapters " + id + ": " + locked + "/" + probe.size() + " locked behind login");
                        if (locked > 0) publish(done);
                    });
                }
                got = list.size();
            } catch (Exception e) {
                how = "ERROR " + e.getClass().getSimpleName() + ": " + e.getMessage();
                SourceInfo bad = Sources.info(id);
                if (unreachable(e) && bad != null && !bad.nsfw && !barred(id)) bar(id);
            } finally {
                release();
                SourceInfo si = Sources.info(id);
                trace("chapters " + id + (si == null ? "" : " (" + via(si) + ")") + ": " + how + ", " + (System.currentTimeMillis() - t0) + " ms" + (got >= 0 ? ", " + got + " chapters" : ""));
                if (pending.decrementAndGet() == 0) finish();
                else publish(done);
            }
        }

        private void finish() {
            List<SourceInfo> next = null;
            synchronized (this) {
                if (retired) {
                    done = true;
                    return;
                }
                if (!later.isEmpty() && !enough()) {
                    next = new ArrayList<>(later);
                    total += next.size();
                    pending.set(next.size());
                }
                later.clear();
            }
            if (next != null) {
                for (SourceInfo s : next) work(() -> search(s));
                return;
            }
            boolean empty;
            synchronized (this) {
                empty = lists.isEmpty();
            }
            if (empty && !retried && (fromCache || !failed.isEmpty())) {
                retried = true;
                List<SourceInfo> again = new ArrayList<>();
                for (SourceInfo s : plan) if ((fromCache || failed.contains(s.id)) && (!barred(s.id) || reachable(s))) again.add(s);
                if (fromCache && sp != null) sp.edit().remove("m:" + show.id).apply();
                fromCache = false;
                failed.clear();
                if (!again.isEmpty()) {
                    synchronized (this) {
                        matches.clear();
                        searched = total - again.size();
                    }
                    pending.set(again.size());
                    for (SourceInfo s : again) work(() -> search(s));
                    return;
                }
            }
            if (empty && !deep) {
                List<SourceInfo> again = new ArrayList<>();
                for (SourceInfo s : plan) if (!isRaw(s.lang) && !failed.contains(s.id) && !widened.contains(s.id) && (elsewhere == null || blank.getOrDefault(s.id, 0) < Math.max(1, baseQueries(s).size()))) again.add(s);
                deep = true;
                if (!again.isEmpty() && !queries(again.get(0)).isEmpty()) {
                    synchronized (this) {
                        matches.clear();
                        searched = total - again.size();
                    }
                    pending.set(again.size());
                    for (SourceInfo s : again) work(() -> search(s));
                    return;
                }
            }
            if (!fromCache || recheck) saveMatches();
            synchronized (this) {
                done = true;
            }
            publish(true);
        }

        private long publishSeq;
        private long shownSeq;

        private void publish(boolean last) {
            Map<String, List<Chapter>> lists0;
            Map<String, Match> matches0;
            int searched0;
            int total0;
            long seq;
            synchronized (this) {
                lists0 = new LinkedHashMap<>(lists);
                matches0 = new LinkedHashMap<>(matches);
                searched0 = searched;
                total0 = total;
                seq = ++publishSeq;
            }
            for (Map.Entry<String, List<Chapter>> le : lists0.entrySet()) {
                Match mm = matches0.get(le.getKey());
                java.util.Set<String> locked = mm == null || mm.manga == null ? null : LOCKS.get(le.getKey() + "|" + mm.manga.url);
                if (locked == null || locked.isEmpty()) continue;
                List<Chapter> open = new ArrayList<>();
                for (Chapter c : le.getValue()) if (!locked.contains(c.url)) open.add(c);
                le.setValue(open);
            }
            Result r = new Result(merge(lists0, matches0), searched0, total0, last);
            r.blocked = blocked.size();
            r.elsewhere = elsewhere;
            List<Listener> ls;
            synchronized (this) {
                if (seq < shownSeq) return;
                shownSeq = seq;
                result = r;
                ls = new ArrayList<>(listeners);
            }
            for (Listener l : ls) l.update(r);
        }

        private boolean hentai() {
            return show.genres.contains("Hentai");
        }

        private List<String> seriesNames(Manga site) {
            List<String> out = new ArrayList<>();
            if (show.title != null) out.add(show.title);
            out.addAll(show.names);
            out.addAll(show.trNames);
            if (site != null && site.title != null) out.add(site.title);
            return out;
        }

        private List<Entry> merge(Map<String, List<Chapter>> lists, Map<String, Match> matches) {
            Map<String, Entry> by = new HashMap<>();
            boolean hentai = hentai();
            boolean general = false;
            for (String id : lists.keySet()) {
                SourceInfo info = Sources.info(id);
                if (info != null && !info.nsfw && matches.get(id) != null && !lists.get(id).isEmpty()) general = true;
            }
            float told = -1f;
            long toldAt = 0;
            for (Map.Entry<String, List<Chapter>> e : lists.entrySet()) {
                SourceInfo info = Sources.info(e.getKey());
                if (matches.get(e.getKey()) == null || info == null || isRaw(info.lang)) continue;
                if (hentai ? !info.nsfw : info.nsfw && general) continue;
                for (Chapter c : e.getValue()) {
                    float n = Chapter.numberOf(c);
                    if (n > told && n < 5000) {
                        told = n;
                        toldAt = c.dateUploaded;
                    }
                }
            }
            for (Map.Entry<String, List<Chapter>> e : lists.entrySet()) {
                String id = e.getKey();
                Match m = matches.get(id);
                SourceInfo info = Sources.info(id);
                if (m == null || info == null) continue;
                if (hentai ? !info.nsfw : info.nsfw && general) continue;
                boolean raw = isRaw(info.lang) && told >= 0;
                if (raw && !inStep(e.getValue(), told, toldAt)) continue;
                int q = Sources.quality(id);
                boolean english = "en".equals(info.lang);
                List<String> names = english ? seriesNames(m.manga) : null;
                java.util.Set<String> norms = new java.util.HashSet<>();
                if (english) for (String n : names) if (n != null) norms.add(com.mancat.engine.source.TitleMatch.normalize(n));
                for (Chapter c : e.getValue()) {
                    String k = Chapter.key(c);
                    if (k == null) continue;
                    if (raw && Chapter.numberOf(c) <= told) continue;
                    Entry en = by.get(k);
                    if (en == null) {
                        en = new Entry(k, Chapter.numberOf(c));
                        by.put(k, en);
                    }
                    boolean dup = false;
                    for (Option o : en.options) if (o.source.equals(id)) dup = true;
                    if (dup) continue;
                    en.options.add(new Option(id, info.lang, m.manga, c, q));
                    if (c.dateUploaded > en.date) en.date = c.dateUploaded;
                    if (!english || !en.title.isEmpty()) continue;
                    String t = cleanTitle(c.name, k, names, norms);
                    if (!t.isEmpty()) en.title = t;
                }
            }
            List<Entry> out = new ArrayList<>(by.values());
            for (Entry en : out) en.options.sort((a, b) -> {
                boolean ba = BROKEN.contains(a.source);
                boolean bb = BROKEN.contains(b.source);
                if (ba != bb) return ba ? 1 : -1;
                String lang = preferred();
                int la = lang.equals(a.lang) ? 0 : isRaw(a.lang) ? 2 : 1;
                int lb = lang.equals(b.lang) ? 0 : isRaw(b.lang) ? 2 : 1;
                if (la != lb) return Integer.compare(la, lb);
                return Integer.compare(b.quality, a.quality);
            });
            out.sort((a, b) -> Float.compare(a.number, b.number));
            return out;
        }

        private boolean inStep(List<Chapter> list, float told, long toldAt) {
            float top = -1f;
            long at = 0;
            for (Chapter c : list) {
                float n = Chapter.numberOf(c);
                if (n > top && n < 5000) {
                    top = n;
                    at = c.dateUploaded;
                }
            }
            if (top <= told) return true;
            long week = 7L * 86400 * 1000;
            long rawAt = at > 0 ? at : System.currentTimeMillis();
            long ahead = toldAt > 0 ? Math.max(0, rawAt - toldAt) / week : 10;
            return top - told <= 3 + ahead;
        }

        private boolean recheck;
        private boolean fromCache;
        private boolean retried;
        private boolean deep;
        private final java.util.Set<String> widened = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private List<SourceInfo> plan = new ArrayList<>();
        private final java.util.Set<String> failed = ConcurrentHashMap.newKeySet();
        private final java.util.Set<String> blocked = ConcurrentHashMap.newKeySet();

        private Map<String, Manga> readMatches() {
            if (sp == null) return null;
            String raw = sp.getString("m:" + show.id, null);
            if (raw == null) return null;
            try {
                JsonObject o = JsonParser.object().from(raw);
                long age = System.currentTimeMillis() - o.getLong("at", 0);
                if (age > KEEP_TTL) return null;
                recheck = age > MATCH_TTL || o.getInt("sources", 0) != Sources.count() || o.getBoolean("partial", false);
                Map<String, Manga> out = new LinkedHashMap<>();
                JsonArray a = o.getArray("list");
                for (int i = 0; i < a.size(); i++) {
                    JsonObject m = a.getObject(i);
                    Manga mg = new Manga();
                    mg.sourceId = m.getString("s", "");
                    mg.url = m.getString("u", "");
                    mg.title = m.getString("t", "");
                    if (variant(mg.title) || dropped(mg)) return null;
                    out.put(mg.sourceId, mg);
                }
                if (out.isEmpty()) return null;
                boolean own = false;
                for (String id : out.keySet()) {
                    SourceInfo info = Sources.info(id);
                    if (info != null && preferred().equals(info.lang)) own = true;
                }
                if (!own && age > 6 * 3600L * 1000) recheck = true;
                return out;
            } catch (Exception e) {
                return null;
            }
        }

        private void savePartial() {
            boolean save;
            synchronized (this) {
                save = !fromCache || recheck;
            }
            if (save) saveMatches(true);
        }

        private void saveMatches() {
            saveMatches(false);
        }

        private void saveMatches(boolean partial) {
            if (sp == null) return;
            synchronized (this) {
                if (lists.isEmpty()) return;
            }
            JsonArray a = new JsonArray();
            synchronized (this) {
                for (Match m : matches.values()) {
                    JsonObject o = new JsonObject();
                    o.put("s", m.source);
                    o.put("u", m.manga.url);
                    o.put("t", m.manga.title);
                    a.add(o);
                }
            }
            JsonObject o = new JsonObject();
            o.put("at", System.currentTimeMillis());
            o.put("sources", Sources.count());
            if (partial) o.put("partial", true);
            o.put("list", a);
            sp.edit().putString("m:" + show.id, JsonWriter.string(o)).apply();
        }
    }

    static String preferred() {
        return "tr".equals(com.mancat.app.L.code()) ? "tr" : "en";
    }

    public static boolean isRaw(String lang) {
        return lang != null && !"tr".equals(lang) && !"en".equals(lang);
    }

    private static final java.util.regex.Pattern DROPPED = java.util.regex.Pattern.compile(
            "[\\[(]\\s*(b[ıi]rak[ıi]ld[ıi]|dropped|[iİ]ptal|cancell?ed)\\s*[\\])]|-b[ıi]rak[ıi]ld[ıi]/?$",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

    static boolean dropped(Manga m) {
        return m.title != null && DROPPED.matcher(m.title).find() || m.url != null && DROPPED.matcher(m.url).find();
    }

    private static final java.util.regex.Pattern NOVEL = java.util.regex.Pattern.compile("(?i)\\b(web ?novel|novel|roman)\\b");
    private static final java.util.regex.Pattern SUB = java.util.regex.Pattern.compile("\\s+[–—-]\\s+|:\\s+|\\s*~");
    private static final java.util.regex.Pattern SIDE = java.util.regex.Pattern.compile(
            "(?i)\\b(side ?stor(y|ies)|spin-?off|dj|doujin(shi)?|novel|anthology|gaiden|after ?story|extras?|specials?|season|part|vol(ume)?|chapter|prequel|sequel|remake|one ?shot|pilot|official|fan ?book|4-?koma)\\b");

    private static final java.util.regex.Pattern EDITION = java.util.regex.Pattern.compile(
            "(?i)\\b(official|(full|fan|digital)?\\s*colou?red|full\\s*colou?r|web\\s*comic|webtoon\\s*edition)\\b");

    private static boolean edition(String title) {
        return title != null && EDITION.matcher(title).find();
    }

    private static boolean descriptive(String sub) {
        int words = 0;
        for (String w : sub.trim().split("[\\s~]+")) if (w.matches(".*\\p{L}.*")) words++;
        return words >= 4 && !SIDE.matcher(sub).find();
    }

    private static final java.util.regex.Pattern PLAIN = java.util.regex.Pattern.compile(
            "(?i)^\\s*(vol(ume)?\\.?\\s*\\d+\\s*)?(chapter|ch\\.?|bölüm|bolum|episode|ep\\.?)?\\s*[0-9]+([.,][0-9]+)?\\s*[:\\-–]?\\s*");

    private static final java.util.Set<String> NUMBERED = new java.util.HashSet<>(java.util.Arrays.asList(
            "chapter", "ch", "chap", "episode", "ep", "bölüm", "bolum", "capítulo", "capitulo", "cap", "chapitre", "kapitel",
            "глава", "розділ", "ตอนที่", "ตอน", "第话", "第話", "第章", "第回", "话", "話", "章", "回", "集", "第集", "회", "화", "장", "제화", "제장", "chương", "tập",
            "bab", "rozdział", "rozdzial", "capitolo", "hoofdstuk", "فصل", "الفصل", "פרק", "अध्याय", "partie", "part", "vol", "volume"));

    private static final java.util.regex.Pattern EDGE = java.util.regex.Pattern.compile("^[\\s\\-–—:|,.]+|[\\s\\-–—:|,]+$");

    private static final java.util.regex.Pattern DASHED = java.util.regex.Pattern.compile("^\\s*[\\-–—:|].*");
    private static final java.util.regex.Pattern BARE = java.util.regex.Pattern.compile("[\\p{N}\\p{P}\\p{S}\\s]+");

    static String cleanTitle(String name, String key, List<String> series, java.util.Set<String> norms) {
        if (name == null) return "";
        String t = name.trim();
        String low = t.toLowerCase(java.util.Locale.ROOT);
        int cut = 0;
        for (String n : series) {
            if (n == null || n.trim().length() < 3) continue;
            String nl = n.trim().toLowerCase(java.util.Locale.ROOT);
            if (low.startsWith(nl) && nl.length() > cut && (low.length() == nl.length() || !Character.isLetterOrDigit(low.charAt(nl.length())))) cut = nl.length();
        }
        if (cut > 0) {
            String after = t.substring(cut);
            String rest = EDGE.matcher(after).replaceAll("");
            java.util.regex.Matcher pm = PLAIN.matcher(rest);
            if (rest.isEmpty() || pm.lookingAt() && pm.end() > 0 || DASHED.matcher(after).matches()) t = rest;
        }
        t = PLAIN.matcher(t).replaceFirst("").trim();
        t = EDGE.matcher(t).replaceAll("");
        if (t.equals(key)) return "";
        String norm = com.mancat.engine.source.TitleMatch.normalize(t);
        if (!norm.isEmpty() && norms.contains(norm)) return "";
        String rest = BARE.matcher(t.toLowerCase(java.util.Locale.ROOT)).replaceAll("");
        if (rest.isEmpty() || NUMBERED.contains(rest)) return "";
        return t;
    }

    public static List<String> dropAds(List<String> pages) {
        if (pages == null || pages.size() < 4) return pages;
        java.util.Map<String, Integer> hosts = new java.util.HashMap<>();
        for (String u : pages) hosts.merge(host(u), 1, Integer::sum);
        String main = null;
        int best = 0;
        for (java.util.Map.Entry<String, Integer> e : hosts.entrySet()) if (e.getValue() > best) {
            best = e.getValue();
            main = e.getKey();
        }
        int lo = 0;
        int hi = pages.size();
        while (lo < hi && !host(pages.get(lo)).equals(main)) lo++;
        while (hi > lo && !host(pages.get(hi - 1)).equals(main)) hi--;
        if (lo == 0 && hi == pages.size()) return pages;
        for (int i = lo; i < hi; i++) if (!host(pages.get(i)).equals(main)) return pages;
        if (hi - lo < 3) return pages;
        return new java.util.ArrayList<>(pages.subList(lo, hi));
    }

    private static String host(String url) {
        try {
            String h = android.net.Uri.parse(url).getHost();
            return h == null ? "" : h;
        } catch (RuntimeException e) {
            return "";
        }
    }
}
