package com.mancat.image;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;

import com.mancat.net.Http;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class Images {

    private static LruCache<String, Bitmap> memory;
    private static File dir;
    private static File thumbs;
    private static File pinned;
    private static File heroes;
    private static final java.util.Map<String, Integer> WIDEST = new java.util.concurrent.ConcurrentHashMap<>();
    private static final ExecutorService HERO_DISK = Executors.newSingleThreadExecutor();
    private static final java.util.Set<String> ON_DISK = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static volatile boolean indexed;
    private static java.util.Set<String> lastHeroes = new java.util.HashSet<>();
    private static final ExecutorService PIN = Executors.newFixedThreadPool(2, com.mancat.app.Pools.low("img-pin"));
    private static final long THUMB_LIMIT = 40L * 1024 * 1024;
    private static final int THUMB_WIDTH = 240;
    private static final ExecutorService NET = new java.util.concurrent.ThreadPoolExecutor(6, 6, 30, java.util.concurrent.TimeUnit.SECONDS,
            new java.util.concurrent.LinkedBlockingDeque<Runnable>() {
                @Override
                public boolean offer(Runnable r) {
                    return offerFirst(r);
                }
            }, com.mancat.app.Pools.low("img-net"));
    private static final ExecutorService HERO = Executors.newFixedThreadPool(3, com.mancat.app.Pools.low("img-hero"));
    private static final java.util.Map<String, Object> LOADING = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long DISK_LIMIT = 100L * 1024 * 1024;

    private Images() {
    }

    public static void init(Context c) {
        int max = (int) Math.min(Runtime.getRuntime().maxMemory() / 4, 160L * 1024 * 1024);
        memory = new LruCache<String, Bitmap>(max) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value.getByteCount();
            }

            @Override
            protected void entryRemoved(boolean evicted, String key, Bitmap old, Bitmap now) {
                if (now != null) return;
                int at = key.lastIndexOf('#');
                if (at < 0) return;
                String url = key.substring(0, at);
                try {
                    Integer w = WIDEST.get(url);
                    if (w != null && w == Integer.parseInt(key.substring(at + 1))) WIDEST.remove(url);
                } catch (NumberFormatException ignored) {
                }
            }
        };
        dir = new File(c.getCacheDir(), "img");
        dir.mkdirs();
        thumbs = new File(c.getFilesDir(), "thumbs");
        thumbs.mkdirs();
        pinned = new File(c.getFilesDir(), "logos");
        pinned.mkdirs();
        heroes = new File(c.getFilesDir(), "hero");
        heroes.mkdirs();
        HERO_DISK.execute(() -> {
            for (File d : new File[]{dir, heroes}) {
                String[] names = d.list();
                if (names != null) for (String n : names) if (!n.endsWith(".tmp")) ON_DISK.add(n);
            }
            indexed = true;
        });
        NET.execute(() -> {
            trim(dir, DISK_LIMIT);
            trim(thumbs, THUMB_LIMIT);
        });
    }

    public static void trim(int keepPercent) {
        if (memory == null) return;
        if (keepPercent <= 0) memory.evictAll();
        else memory.trimToSize((int) (memory.maxSize() * (long) keepPercent / 100));
    }

    public static int cacheMb() {
        return memory == null ? 0 : memory.size() / (1024 * 1024);
    }

    public static int cacheMaxMb() {
        return memory == null ? 0 : memory.maxSize() / (1024 * 1024);
    }

    public interface Done {
        void loaded(Bitmap b);
    }

    public static void clearMemory() {
        if (memory != null) memory.evictAll();
        WIDEST.clear();
    }

    public static boolean cached(String url, int maxWidth) {
        if (url == null) return true;
        if (memory.get(url + "#" + maxWidth) != null) return true;
        Bitmap w = wider(url, maxWidth);
        return w != null && w.getWidth() >= maxWidth;
    }

    public static void near(ImageView view, String url, int maxWidth) {
        if (url == null || memory.get(url + "#" + maxWidth) != null) {
            load(view, url, maxWidth);
            return;
        }
        String key = url + "#" + maxWidth;
        view.setTag(key);
        view.setImageDrawable(null);
        android.util.DisplayMetrics dm = view.getResources().getDisplayMetrics();
        android.view.ViewTreeObserver.OnPreDrawListener[] hold = new android.view.ViewTreeObserver.OnPreDrawListener[1];
        hold[0] = () -> {
            if (!key.equals(view.getTag())) {
                view.getViewTreeObserver().removeOnPreDrawListener(hold[0]);
                return true;
            }
            if (!view.isAttachedToWindow() || !view.isShown()) return true;
            int[] at = new int[2];
            view.getLocationOnScreen(at);
            if (at[1] > dm.heightPixels * 2 || at[1] + view.getHeight() < -dm.heightPixels
                    || at[0] > dm.widthPixels * 2 || at[0] + view.getWidth() < -dm.widthPixels) return true;
            view.getViewTreeObserver().removeOnPreDrawListener(hold[0]);
            load(view, url, maxWidth);
            return true;
        };
        view.getViewTreeObserver().addOnPreDrawListener(hold[0]);
    }

    private static boolean near(View v) {
        if (!v.isAttachedToWindow() || !v.isShown()) return false;
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        android.util.DisplayMetrics dm = v.getResources().getDisplayMetrics();
        int w = dm.widthPixels;
        int h = dm.heightPixels;
        return at[0] + v.getWidth() > -w && at[0] < w * 2 && at[1] + v.getHeight() > -h && at[1] < h * 2;
    }

    private static void whenNear(ImageView view, String key, Runnable start) {
        if (near(view)) {
            start.run();
            return;
        }
        android.view.ViewTreeObserver.OnPreDrawListener[] hold = new android.view.ViewTreeObserver.OnPreDrawListener[1];
        hold[0] = () -> {
            if (!key.equals(view.getTag())) {
                view.getViewTreeObserver().removeOnPreDrawListener(hold[0]);
                return true;
            }
            if (near(view)) {
                view.getViewTreeObserver().removeOnPreDrawListener(hold[0]);
                start.run();
            }
            return true;
        };
        view.getViewTreeObserver().addOnPreDrawListener(hold[0]);
    }

    public static void load(ImageView view, String url, int maxWidth) {
        load(view, url, maxWidth, null);
    }

    public static void load(ImageView view, String url, int maxWidth, Done done) {
        String key = url == null ? null : url + "#" + maxWidth;
        view.setTag(key);
        if (url == null) {
            view.setImageDrawable(null);
            return;
        }
        Bitmap hit = memory.get(key);
        Bitmap near = hit == null ? wider(url, maxWidth) : null;
        Bitmap wider = near != null && near.getWidth() <= maxWidth * 2 ? near : null;
        if (hit == null && wider != null && wider.getWidth() >= maxWidth) hit = wider;
        if (hit != null) {
            view.setImageBitmap(hit);
            if (done != null) done.loaded(hit);
            return;
        }
        if (wider != null) view.setImageBitmap(wider);
        else view.setImageDrawable(null);
        boolean onDisk = wider == null && stored(url);
        Runnable task = () -> {
            if (!key.equals(view.getTag())) return;
            boolean shown = wider != null;
            if (!shown && !onDisk) {
                Bitmap small = thumb(url);
                if (small != null) {
                    shown = true;
                    MAIN.post(() -> {
                        if (key.equals(view.getTag()) && view.getDrawable() == null) view.setImageBitmap(small);
                    });
                }
            }
            Bitmap got = fetch(url, maxWidth);
            if (got == null) return;
            Bitmap b = put(key, got);
            boolean faded = shown;
            MAIN.post(() -> {
                if (!key.equals(view.getTag())) return;
                android.graphics.drawable.Drawable old = view.getDrawable();
                if (onDisk && old == null) {
                    view.setImageBitmap(b);
                } else if (faded && old != null) {
                    android.graphics.drawable.TransitionDrawable fade = new android.graphics.drawable.TransitionDrawable(new android.graphics.drawable.Drawable[]{
                            old, new android.graphics.drawable.BitmapDrawable(view.getResources(), b)});
                    fade.setCrossFadeEnabled(false);
                    view.setImageDrawable(fade);
                    fade.startTransition(220);
                } else {
                    view.setImageBitmap(b);
                    view.setAlpha(0f);
                    view.animate().alpha(1f).setDuration(220).start();
                }
                if (done != null) done.loaded(b);
            });
        };
        if (done == null && !onDisk) whenNear(view, key, () -> NET.execute(task));
        else NET.execute(task);
    }

    public static void direct(ImageView view, String url, int maxWidth) {
        direct(view, url, maxWidth, null);
    }

    public static void direct(ImageView view, String url, int maxWidth, String low) {
        String key = url + "#" + maxWidth;
        view.setTag(key);
        Bitmap hit = memory.get(key);
        if (hit == null) {
            Bitmap w = wider(url, maxWidth);
            if (w != null && w.getWidth() >= maxWidth) hit = w;
        }
        if (hit != null) {
            view.setImageBitmap(hit);
            return;
        }
        if (view.getDrawable() == null) {
            Bitmap lb = low == null ? null : memory.get(low + "#342");
            if (lb == null && low != null) lb = wider(low, 1);
            if (lb == null) lb = wider(url, 1);
            if (lb == null) lb = thumb(url);
            if (lb == null && low != null) lb = thumb(low);
            if (lb != null) view.setImageBitmap(lb);
        }
        HERO.execute(() -> {
            if (low != null && !new File(dir, hash(url)).exists() && !new File(heroes, hash(url)).exists()) {
                File f = new File(dir, hash(low));
                Bitmap lb = f.exists() ? decodeScaled(f, 342) : null;
                if (lb != null) MAIN.post(() -> {
                    if (key.equals(view.getTag()) && view.getDrawable() == null) view.setImageBitmap(lb);
                });
            }
            Bitmap got = fetch(url, maxWidth);
            if (got == null) return;
            Bitmap b = put(key, got);
            MAIN.post(() -> {
                if (key.equals(view.getTag())) view.setImageBitmap(b);
            });
        });
    }

    public static boolean seed(String url, byte[] raw) {
        if (dir == null || url == null || raw == null || !picture(raw)) return false;
        File f = new File(dir, hash(url));
        if (f.exists()) return true;
        try {
            File tmp = new File(dir, f.getName() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(raw);
            }
            return saved(tmp, f);
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    public static Bitmap now(String url, int maxWidth) {
        if (url == null) return null;
        Bitmap hit = memory.get(url + "#" + maxWidth);
        return hit != null ? hit : fetch(url, maxWidth);
    }

    public static void peek(String url, int maxWidth, Done done) {
        String key = url + "#" + maxWidth;
        Bitmap hit = memory.get(key);
        if (hit == null) {
            Bitmap w = wider(url, maxWidth);
            if (w != null && w.getWidth() >= maxWidth) hit = w;
        }
        if (hit != null) {
            done.loaded(hit);
            return;
        }
        NET.execute(() -> {
            Bitmap got = fetch(url, maxWidth);
            Bitmap b = got == null ? null : put(key, got);
            MAIN.post(() -> done.loaded(b));
        });
    }

    public static long dhash(Bitmap b) {
        if (b == null) return 0;
        Bitmap s = Bitmap.createScaledBitmap(b.getConfig() == Bitmap.Config.HARDWARE ? b.copy(Bitmap.Config.ARGB_8888, false) : b, 9, 8, true);
        long h = 0;
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                int a = s.getPixel(x, y);
                int c = s.getPixel(x + 1, y);
                int la = (a >> 16 & 0xFF) * 3 + (a >> 8 & 0xFF) * 6 + (a & 0xFF);
                int lc = (c >> 16 & 0xFF) * 3 + (c >> 8 & 0xFF) * 6 + (c & 0xFF);
                h = h << 1 | (la > lc ? 1 : 0);
            }
        }
        return h;
    }

    public static void progressive(ImageView view, String low, int lowWidth, String high, int highWidth) {
        String key = high == null ? null : high + "#" + highWidth;
        if (key == null) {
            load(view, low, lowWidth);
            return;
        }
        Bitmap hit = memory.get(key);
        if (hit == null) {
            Bitmap w = wider(high, highWidth);
            if (w != null && w.getWidth() >= highWidth) hit = w;
        }
        boolean fromDisk = hit == null && stored(high);
        if (hit != null) {
            view.animate().cancel();
            view.setAlpha(1f);
            view.setTag(key);
            view.setImageBitmap(hit);
            return;
        }
        String lowKey = low == null ? null : low + "#" + lowWidth;
        boolean[] big = {false};
        if (low != null) load(view, low, lowWidth, b -> {
            if (!big[0]) view.setTag(key);
        });
        else view.setTag(key);
        long asked = android.os.SystemClock.uptimeMillis();
        (fromDisk ? HERO_DISK : HERO).execute(() -> {
            Bitmap got = fetch(high, highWidth);
            if (got == null) return;
            Bitmap b = put(key, got);
            MAIN.post(() -> {
                Object tag = view.getTag();
                if (!key.equals(tag) && (lowKey == null || !lowKey.equals(tag))) return;
                big[0] = true;
                view.setTag(key);
                view.animate().cancel();
                view.setAlpha(1f);
                android.graphics.drawable.Drawable old = view.getDrawable();
                if (fromDisk && android.os.SystemClock.uptimeMillis() - asked < 250) {
                    view.setImageBitmap(b);
                    return;
                }
                if (old == null) {
                    view.setImageBitmap(b);
                    view.setAlpha(0f);
                    view.animate().alpha(1f).setDuration(200).start();
                    return;
                }
                android.graphics.drawable.TransitionDrawable fade = new android.graphics.drawable.TransitionDrawable(new android.graphics.drawable.Drawable[]{
                        old, new android.graphics.drawable.BitmapDrawable(view.getResources(), b)});
                fade.setCrossFadeEnabled(false);
                view.setImageDrawable(fade);
                fade.startTransition(260);
            });
        });
    }

    public static void prefetchFirst(String url, int maxWidth) {
        if (url == null || memory.get(url + "#" + maxWidth) != null || com.mancat.app.Data.saving()) return;
        HERO.execute(() -> {
            if (memory.get(url + "#" + maxWidth) != null) return;
            Bitmap b = fetch(url, maxWidth);
            if (b != null) put(url + "#" + maxWidth, b);
        });
    }

    public static void prefetch(String url, int maxWidth) {
        if (url == null || memory.get(url + "#" + maxWidth) != null || com.mancat.app.Data.saving()) return;
        NET.execute(() -> {
            Bitmap b = fetch(url, maxWidth);
            if (b != null) put(url + "#" + maxWidth, b);
        });
    }

    private static boolean stored(String url) {
        String h = hash(url);
        if (indexed) return ON_DISK.contains(h);
        return new File(dir, h).exists() || new File(heroes, h).exists();
    }

    private static boolean saved(File tmp, File f) {
        if (!tmp.renameTo(f)) return false;
        ON_DISK.add(f.getName());
        return true;
    }

    private static Bitmap put(String key, Bitmap b) {
        if (Looper.myLooper() != Looper.getMainLooper()) b.prepareToDraw();
        memory.put(key, b);
        int at = key.lastIndexOf('#');
        if (at < 0) return b;
        try {
            int w = Integer.parseInt(key.substring(at + 1));
            String url = key.substring(0, at);
            Integer old = WIDEST.get(url);
            if (old == null || old < w || memory.get(url + "#" + old) == null) WIDEST.put(url, w);
        } catch (NumberFormatException ignored) {
        }
        return b;
    }

    private static Bitmap wider(String url, int maxWidth) {
        Integer w = WIDEST.get(url);
        if (w == null || w == maxWidth) return null;
        return memory.get(url + "#" + w);
    }

    public static void heroes(java.util.List<String> urls, int width) {
        if (heroes == null) return;
        java.util.List<String> list = new java.util.ArrayList<>();
        for (String u : urls) if (u != null && !list.contains(u)) list.add(u);
        HERO_DISK.execute(() -> {
            java.util.Set<String> now = new java.util.HashSet<>();
            for (String u : list) now.add(hash(u));
            java.util.Set<String> keepSet = new java.util.HashSet<>(now);
            keepSet.addAll(lastHeroes);
            lastHeroes = now;
            File[] files = heroes.listFiles();
            if (files != null) for (File f : files) if (!keepSet.contains(f.getName())) f.delete();
            for (String u : list) {
                File h = new File(heroes, hash(u));
                if (h.exists()) continue;
                Bitmap b = fetch(u, width);
                if (b == null) continue;
                File tmp = new File(heroes, h.getName() + ".tmp");
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    b.compress(Bitmap.CompressFormat.JPEG, 90, out);
                } catch (IOException e) {
                    tmp.delete();
                    continue;
                }
                if (!saved(tmp, h)) tmp.delete();
            }
        });
    }

    private static Bitmap decodeScaled(File f, int maxWidth) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), bounds);
        if (bounds.outWidth <= 0) return null;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = 1;
        while (bounds.outWidth / (opts.inSampleSize * 2) >= maxWidth) opts.inSampleSize *= 2;
        int sampled = bounds.outWidth / opts.inSampleSize;
        if (maxWidth > 0 && sampled > maxWidth * 1.15f) {
            opts.inScaled = true;
            opts.inDensity = sampled;
            opts.inTargetDensity = maxWidth;
        }
        Bitmap out = BitmapFactory.decodeFile(f.getPath(), opts);
        if (out != null) out.setDensity(Bitmap.DENSITY_NONE);
        return out;
    }

    private static final java.util.Map<String, String> FALLBACK = new java.util.concurrent.ConcurrentHashMap<>();

    public static void fallback(String url, String alt) {
        if (url != null && alt != null && !url.equals(alt)) FALLBACK.put(url, alt);
    }

    private static Bitmap fetch(String url, int maxWidth) {
        Bitmap b = fetchOnce(url, maxWidth);
        if (b != null) return b;
        String alt = FALLBACK.get(url);
        if (alt == null) return null;
        try {
            Thread.sleep(600);
        } catch (InterruptedException e) {
            return null;
        }
        b = fetchOnce(url, maxWidth);
        return b != null ? b : fetchOnce(alt, maxWidth);
    }

    private static Bitmap fetchOnce(String url, int maxWidth) {
        try {
            File hero = heroes == null ? null : new File(heroes, hash(url));
            if (hero != null && hero.exists()) {
                Bitmap b = decodeScaled(hero, maxWidth);
                if (b != null) return b;
            }
            File f = new File(dir, hash(url));
            if (!f.exists()) {
                String lite = com.mancat.app.Data.saving() ? lite(url) : null;
                if (lite != null) {
                    File small = new File(dir, hash(lite));
                    if (small.exists() || download(lite, small)) f = small;
                }
            }
            if (f.exists()) f.setLastModified(System.currentTimeMillis());
            else if (!download(url, f)) return null;
            Bitmap out = decodeScaled(f, maxWidth);
            if (out != null) saveThumb(url, out);
            else f.delete();
            return out;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static String lite(String url) {
        if (url.startsWith("https://s4.anilist.co/") && url.contains("/cover/large/")) return url.replace("/cover/large/", "/cover/medium/");
        if (url.startsWith("https://uploads.mangadex.org/covers/") && url.endsWith(".512.jpg")) return url.substring(0, url.length() - 8) + ".256.jpg";
        return null;
    }

    private static boolean download(String url, File f) throws IOException {
        Object lock = LOADING.computeIfAbsent(f.getName(), k -> new Object());
        try {
            synchronized (lock) {
                if (f.exists()) return true;
                byte[] raw = Http.get(url);
                if (!picture(raw)) return false;
                File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(raw);
                }
                return saved(tmp, f);
            }
        } finally {
            LOADING.remove(f.getName(), lock);
        }
    }

    static boolean picture(byte[] b) {
        if (b == null || b.length < 12) return false;
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8) return true;
        if ((b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return true;
        if (b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E') return true;
        if (b[0] == 'G' && b[1] == 'I' && b[2] == 'F') return true;
        return b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p';
    }

    public static void keep(String url) {
        if (url == null || pinned == null) return;
        File f = new File(pinned, hash(url));
        if (f.exists()) return;
        PIN.execute(() -> pin(url));
    }

    private static File pin(String url) {
        File f = new File(pinned, hash(url));
        if (f.exists()) return f;
        try {
            byte[] raw = Http.get(url);
            if (!picture(raw)) return null;
            File tmp = new File(pinned, f.getName() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(raw);
            }
            return tmp.renameTo(f) ? f : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    public static void logo(ImageView view, String url, int size, Done done) {
        String key = url == null ? null : "logo:" + url + "#" + size;
        view.setTag(key);
        if (url == null) return;
        Bitmap hit = memory.get(key);
        if (hit == null) {
            File f = new File(pinned, hash(url));
            if (f.exists()) {
                hit = decode(f, size);
                if (hit != null) memory.put(key, hit);
            }
        }
        if (hit != null) {
            view.setImageBitmap(hit);
            if (done != null) done.loaded(hit);
            return;
        }
        PIN.execute(() -> {
            File f = pin(url);
            Bitmap b = f == null ? null : decode(f, size);
            if (b == null) return;
            memory.put(key, b);
            MAIN.post(() -> {
                if (!key.equals(view.getTag())) return;
                view.setImageBitmap(b);
                if (done != null) done.loaded(b);
            });
        });
    }

    private static Bitmap decode(File f, int maxWidth) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), bounds);
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = 1;
        while (bounds.outWidth / (opts.inSampleSize * 2) >= maxWidth) opts.inSampleSize *= 2;
        return BitmapFactory.decodeFile(f.getPath(), opts);
    }

    private static Bitmap thumb(String url) {
        File t = new File(thumbs, hash(url) + ".webp");
        if (!t.exists()) return null;
        t.setLastModified(System.currentTimeMillis());
        return BitmapFactory.decodeFile(t.getPath());
    }

    private static void saveThumb(String url, Bitmap b) {
        File t = new File(thumbs, hash(url) + ".webp");
        if (t.exists() || b.getWidth() <= 0) return;
        int w = Math.min(THUMB_WIDTH, b.getWidth());
        int h = Math.max(1, Math.round(b.getHeight() * (w / (float) b.getWidth())));
        Bitmap small = w == b.getWidth() ? b : Bitmap.createScaledBitmap(b, w, h, true);
        File tmp = new File(thumbs, t.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            Bitmap.CompressFormat fmt = android.os.Build.VERSION.SDK_INT >= 30 ? Bitmap.CompressFormat.WEBP_LOSSY : Bitmap.CompressFormat.WEBP;
            small.compress(fmt, 55, out);
        } catch (IOException e) {
            tmp.delete();
            return;
        } finally {
            if (small != b) small.recycle();
        }
        if (!tmp.renameTo(t)) tmp.delete();
    }

    private static void trim(File folder, long limit) {
        File[] files = folder.listFiles();
        if (files == null) return;
        long total = 0;
        for (File f : files) total += f.length();
        if (total <= limit) return;
        java.util.Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File f : files) {
            if (total <= limit * 3 / 4) break;
            total -= f.length();
            f.delete();
        }
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private static String hash(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8));
            char[] out = new char[d.length * 2];
            for (int i = 0; i < d.length; i++) {
                out[i * 2] = HEX[(d[i] >> 4) & 15];
                out[i * 2 + 1] = HEX[d[i] & 15];
            }
            return new String(out);
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }
}
