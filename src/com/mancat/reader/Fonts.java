package com.mancat.reader;

import android.content.Context;
import android.graphics.Typeface;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class Fonts {
    private static final String BASE = "https://raw.githubusercontent.com/tankobon-sources/fonts/main/";
    private static final int MAX = 2 * 1024 * 1024;
    private static final Map<String, String> SHA = new HashMap<>();
    private static final CountDownLatch READY = new CountDownLatch(1);
    private static final AtomicBoolean STARTED = new AtomicBoolean();
    private static volatile File dir;

    static {
        SHA.put("anton", "8c2641eb7a389482bf10ff0247e56431e3abd258ea7f5688b0dc55fcbb5d35b4");
        SHA.put("barlowcondensed-semibold", "7b619d14bc2327509a9ef32b0890f709626f7ecc9ff61191c2a4314c5499d2d9");
        SHA.put("bigshoulders-bold", "ff0b323f68e6bc0a79931162368220f2226cc3dadc95e40258b2e47817d9a637");
        SHA.put("comicneue-tr-bold", "d5d71171a8c0c84d3a305e0294712ffc488d45a29d10304d00d6ef0da6daafa8");
        SHA.put("lettering-tr-italic", "0be337a664e70e5a85da56d8126c4fad7c161461e5c73d2dd9f3ce7eefbd22f1");
        SHA.put("lettering-tr", "75ec7b91b768b85eaf089d32d047b801ca2a06b47606808da5db55409c4448c1");
        SHA.put("notosans", "d6b476d8f48dee7f34da70ed8128b6890cd33c2c63e1dc5ac895e082102031f8");
        SHA.put("oranienbaum", "d0c2527f106ddaf53bebce08e903b585d1fd1d830eddd23ed723c313b4fe2c6c");
        SHA.put("sriracha", "575017098d0944d24f6e93dadd997f57798fa3ae6805d51abaf37b53edcd8771");
    }

    private Fonts() {
    }

    public static void start(Context c) {
        if (!STARTED.compareAndSet(false, true)) return;
        dir = new File(c.getFilesDir(), "fonts");
        Thread t = new Thread(() -> {
            try {
                fetch();
            } finally {
                Typesetter.faces = load();
                READY.countDown();
            }
        }, "fonts");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    static void await(long ms) {
        if (!STARTED.get()) return;
        try {
            READY.await(ms, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void fetch() {
        File d = dir;
        if (d == null || !d.isDirectory() && !d.mkdirs()) return;
        for (Map.Entry<String, String> e : SHA.entrySet()) {
            File f = new File(d, e.getKey() + ".ttf");
            if (f.isFile() && e.getValue().equals(sha(read(f)))) continue;
            try {
                byte[] b = download(BASE + e.getKey() + ".ttf");
                if (!e.getValue().equals(sha(b))) {
                    com.mancat.app.AppLog.add("fonts: " + e.getKey() + " hash mismatch, skipped");
                    continue;
                }
                File tmp = new File(d, e.getKey() + ".part");
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(b);
                }
                if (!tmp.renameTo(f)) tmp.delete();
            } catch (IOException ex) {
                com.mancat.app.AppLog.add("fonts: " + e.getKey() + " download failed: " + ex.getMessage());
            }
        }
    }

    private static Typeface[] load() {
        String[] names = Typesetter.FONTS;
        Typeface[] fs = new Typeface[names.length];
        File d = dir;
        for (int i = 0; i < names.length; i++) {
            File f = d == null ? null : new File(d, names[i] + ".ttf");
            if (f == null || !f.isFile()) continue;
            try {
                fs[i] = Typeface.createFromFile(f);
            } catch (RuntimeException e) {
                f.delete();
            }
        }
        if (fs[0] == null) fs[0] = Typeface.DEFAULT_BOLD;
        return fs;
    }

    private static byte[] read(File f) {
        if (f.length() > MAX) return new byte[0];
        try (InputStream in = new java.io.FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        } catch (IOException e) {
            return new byte[0];
        }
    }

    private static byte[] download(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX) throw new IOException("too large");
                }
                return out.toByteArray();
            }
        } finally {
            c.disconnect();
        }
    }

    private static String sha(byte[] b) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(b);
            StringBuilder s = new StringBuilder();
            for (byte x : h) s.append(String.format("%02x", x));
            return s.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            return "";
        }
    }
}
