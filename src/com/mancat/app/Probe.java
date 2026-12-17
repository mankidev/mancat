package com.mancat.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;

public final class Probe extends ContentProvider {

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] p, String sel, String[] args, String sort) {
        MatrixCursor out = new MatrixCursor(new String[]{"result"});
        String key = uri.getLastPathSegment();
        if (key == null) key = "";
        if (!AppLog.on()) {
            out.addRow(new Object[]{"ignored: log recording is off"});
            return out;
        }
        if (key.matches("-?\\d{1,10}")) {
            enqueue(getContext().getApplicationContext(), Integer.parseInt(key), null);
        } else if (key.matches("[0-9a-f-]{36}")) {
            enqueue(getContext().getApplicationContext(), 0, key);
        } else {
            out.addRow(new Object[]{"bad key"});
            return out;
        }
        out.addRow(new Object[]{"queued " + key});
        return out;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues v) {
        return null;
    }

    @Override
    public int delete(Uri uri, String sel, String[] args) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues v, String sel, String[] args) {
        return 0;
    }

    private static final int[] SET = {103612, 154074, 136652, 134754, 158684, 30164, 31675, 103146, 163827};

    public static int runSet(Context app) {
        if (LEFT.get() > 0) return -1;
        AppLog.add("probe set started from settings");
        synchronized (REPORT) {
            REPORT.clear();
            for (int id : SET) REPORT.put(id, id + ": " + L.t("waiting"));
        }
        LEFT.set(SET.length);
        for (int id : SET) enqueue(app, id, null);
        return SET.length;
    }

    private static void enqueue(Context app, int given, String md) {
        AppLog.add("probe queued: " + (given != 0 ? given : md));
        QUEUE.execute(() -> {
            long wait = System.currentTimeMillis() + 15L * 60 * 1000;
            while (AppLog.front <= 0 && System.currentTimeMillis() < wait) {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    break;
                }
            }
            long t0 = System.currentTimeMillis();
            try {
                if (AppLog.front <= 0) throw new IllegalStateException("app stayed in background");
                com.mancat.local.Catalog cat = com.mancat.local.Catalog.get(app);
                int id = given;
                if (id == 0 && md != null) id = cat.idOfMd(md);
                if (id < 0) {
                    int al = cat.anilistOfMu(id, true);
                    if (al > 0) {
                        AppLog.add("probe: " + id + " links to anilist " + al);
                        id = al;
                    }
                }
                put(given, given + ": " + L.t("running") + "...");
                JsonObject page = cat.show(id);
                AppLog.add("probe: series " + id + " \"" + page.getString("title", "?") + "\" genres " + page.getArray("genres") + " topics " + topics(page));
                JsonObject r = cat.similar(id);
                long took = System.currentTimeMillis() - t0;
                AppLog.add("probe similar " + id + " in " + took + " ms\n" + r.getString("trace", "no trace"));
                put(given, summary(page.getString("title", String.valueOf(id)), took, r.getString("trace", "")));
            } catch (Exception e) {
                AppLog.add("probe failed: " + e);
                put(given, given + ": " + L.t("failed") + " (" + e.getMessage() + ")");
            } finally {
                if (LEFT.get() > 0 && LEFT.decrementAndGet() == 0) {
                    AppLog.add("probe set finished");
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> android.widget.Toast.makeText(app, L.t("Test finished"), android.widget.Toast.LENGTH_LONG).show());
                }
            }
        });
    }

    private static final java.util.Map<Integer, String> REPORT = new java.util.LinkedHashMap<>();

    private static void put(int id, String text) {
        synchronized (REPORT) {
            if (REPORT.containsKey(id)) REPORT.put(id, text);
        }
    }

    public static boolean running() {
        return LEFT.get() > 0;
    }

    public static String report() {
        StringBuilder b = new StringBuilder();
        synchronized (REPORT) {
            if (REPORT.isEmpty()) return L.t("No test run yet");
            int done = 0;
            for (String v : REPORT.values()) if (v.contains("\n")) done++;
            b.append(running() ? L.t("Running") : L.t("Test finished")).append(" ").append(done).append("/").append(REPORT.size()).append("\n\n");
            for (String v : REPORT.values()) b.append(v).append("\n\n");
        }
        return b.toString().trim();
    }

    private static String summary(String title, long took, String trace) {
        StringBuilder b = new StringBuilder(title).append(" (").append(took / 1000.0).append(" s)\n");
        int n = 0;
        for (String line : trace.split("\n")) {
            java.util.regex.Matcher m = ROW.matcher(line);
            if (!m.find()) continue;
            String why = m.group(3).split(";")[0].trim().replaceFirst("^[A-Za-z]+\\|", "");
            if (why.length() > 48) why = why.substring(0, 48) + "...";
            b.append(m.group(1)).append(". ").append(m.group(2).length() > 40 ? m.group(2).substring(0, 40) + "..." : m.group(2)).append(" - ").append(why).append("\n");
            if (++n >= 15) break;
        }
        if (n == 0) b.append(L.t("no similar series")).append("\n");
        return b.toString().trim();
    }

    private static final java.util.regex.Pattern ROW = java.util.regex.Pattern.compile("^\\s+(\\d+)\\. \\[[a-z]+\\] (.+?)  <- (.*)$");

    private static final java.util.concurrent.atomic.AtomicInteger LEFT = new java.util.concurrent.atomic.AtomicInteger();

    private static final java.util.concurrent.ExecutorService QUEUE = java.util.concurrent.Executors.newFixedThreadPool(3, r -> new Thread(r, "probe"));

    private static String topics(JsonObject page) {
        JsonArray a = page.getArray("topics");
        if (a == null) return "[]";
        return a.size() > 12 ? new JsonArray(a.subList(0, 12)).toString() : a.toString();
    }
}
