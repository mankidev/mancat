package com.mancat.local;

import android.content.Context;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class Similar {

    private static volatile Similar current;
    private static volatile Similar co;
    private static final long CHECK = 24 * 3600L * 1000;

    private final byte[] body;
    private final Map<Integer, Integer> at;
    private final String[] uuids;
    private final Map<String, Integer> uuidIndex;
    final int stamp;

    private Similar(byte[] body, Map<Integer, Integer> at, String[] uuids, int stamp) {
        this.body = body;
        this.at = at;
        this.uuids = uuids;
        this.stamp = stamp;
        uuidIndex = new HashMap<>();
        for (int i = 0; i < uuids.length; i++) uuidIndex.put(uuids[i], i);
    }

    static Similar get() {
        return current;
    }

    static Similar coread() {
        return co;
    }

    static int version() {
        Similar s = current;
        Similar c = co;
        return 31 * (s == null ? 0 : s.stamp) + (c == null ? 0 : c.stamp);
    }

    static void init(Context c, java.util.concurrent.ExecutorService pool) {
        Context app = c.getApplicationContext();
        pool.execute(() -> load(app, "similar", "checked"));
        pool.execute(() -> load(app, "coread", "checked_coread"));
    }

    private static Similar slot(String name) {
        return "coread".equals(name) ? co : current;
    }

    private static void put(String name, Similar s) {
        if ("coread".equals(name)) co = s;
        else current = s;
    }

    private static void load(Context app, String name, String checkedKey) {
        File bin = new File(app.getFilesDir(), name + ".bin");
        File sha = new File(app.getFilesDir(), name + ".sha");
        String known = null;
        try {
            if (bin.exists() && sha.exists()) {
                put(name, parse(gunzip(Files.readAllBytes(bin.toPath()))));
                known = new String(Files.readAllBytes(sha.toPath()), StandardCharsets.UTF_8).trim();
            }
        } catch (Exception ignored) {
        }
        if (slot(name) == null) {
            try (InputStream b = app.getAssets().open(name + ".bin"); InputStream h = app.getAssets().open(name + ".sha")) {
                put(name, parse(gunzip(read(b))));
                known = new String(read(h), StandardCharsets.UTF_8).trim();
            } catch (Exception ignored) {
            }
        }
        android.content.SharedPreferences sp = app.getSharedPreferences("similar", Context.MODE_PRIVATE);
        if (System.currentTimeMillis() - sp.getLong(checkedKey, 0) < CHECK) return;
        sp.edit().putLong(checkedKey, System.currentTimeMillis()).apply();
        try {
            String h = com.mancat.net.Http.getText(REMOTE + name + ".sha").trim();
            Similar now = slot(name);
            if (now != null && h.equals(known)) return;
            byte[] data = com.mancat.net.Http.get(REMOTE + name + ".bin");
            if (!h.equals(hex(java.security.MessageDigest.getInstance("SHA-256").digest(data)))) return;
            Similar fresh = parse(gunzip(data));
            if (now != null && fresh.stamp <= now.stamp) return;
            Files.write(new File(bin.getPath() + ".tmp").toPath(), data);
            Files.write(sha.toPath(), h.getBytes(StandardCharsets.UTF_8));
            new File(bin.getPath() + ".tmp").renameTo(bin);
            put(name, fresh);
        } catch (Exception ignored) {
        }
    }

    private static final String REMOTE = "https://raw.githubusercontent.com/mankidev/mancat/main/assets/";

    private static String hex(byte[] b) {
        StringBuilder out = new StringBuilder();
        for (byte x : b) out.append(String.format(java.util.Locale.ROOT, "%02x", x));
        return out.toString();
    }

    private static byte[] gunzip(byte[] gz) throws IOException {
        try (java.util.zip.GZIPInputStream in = new java.util.zip.GZIPInputStream(new ByteArrayInputStream(gz))) {
            return read(in);
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    static Similar parse(byte[] raw) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw));
        byte[] magic = new byte[4];
        in.readFully(magic);
        if (!"MSIM".equals(new String(magic, StandardCharsets.US_ASCII)) || in.readUnsignedByte() != 1) throw new IOException("bad index");
        int stamp = in.readInt();
        int u = in.readInt();
        String[] uuids = new String[u];
        for (int i = 0; i < u; i++) {
            long hi = in.readLong();
            long lo = in.readLong();
            uuids[i] = new java.util.UUID(hi, lo).toString();
        }
        int n = in.readInt();
        int start = 4 + 1 + 4 + 4 + u * 16 + 4;
        byte[] body = new byte[raw.length - start];
        System.arraycopy(raw, start, body, 0, body.length);
        Map<Integer, Integer> at = new HashMap<>(n * 2);
        int p = 0;
        for (int i = 0; i < n && p + 6 <= body.length; i++) {
            int key = intAt(body, p);
            int count = body[p + 5] & 0xff;
            at.put(key, p);
            p += 6 + count * 5;
        }
        return new Similar(body, at, uuids, stamp);
    }

    private static int intAt(byte[] b, int p) {
        return (b[p] & 0xff) << 24 | (b[p + 1] & 0xff) << 16 | (b[p + 2] & 0xff) << 8 | (b[p + 3] & 0xff);
    }

    int keyOf(String uuid) {
        Integer i = uuid == null ? null : uuidIndex.get(uuid);
        return i == null ? 0 : -(i + 1);
    }

    String uuidOf(int key) {
        int i = -key - 1;
        return key < 0 && i < uuids.length ? uuids[i] : null;
    }

    int flags(int key) {
        Integer p = at.get(key);
        return p == null ? -1 : body[p + 4] & 0xff;
    }

    List<int[]> near(int key) {
        List<int[]> out = new ArrayList<>();
        Integer p = at.get(key);
        if (p == null) return out;
        int count = body[p + 5] & 0xff;
        for (int k = 0; k < count; k++) {
            int q = p + 6 + k * 5;
            out.add(new int[]{intAt(body, q), body[q + 4] & 0xff});
        }
        return out;
    }
}
