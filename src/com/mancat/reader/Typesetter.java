package com.mancat.reader;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

public final class Typesetter {

    private static final java.util.concurrent.ExecutorService WORK = java.util.concurrent.Executors.newFixedThreadPool(
            Math.max(1, Math.min(3, Runtime.getRuntime().availableProcessors() - 1)), r -> {
                Thread th = new Thread(() -> {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                    r.run();
                }, "typeset");
                th.setDaemon(true);
                return th;
            });

    private interface Task<T> {
        void run(T item);
    }

    private static <T> void each(List<T> items, Task<T> task) {
        if (items.size() <= 1) {
            for (T it : items) task.run(it);
            return;
        }
        List<java.util.concurrent.Future<?>> waits = new ArrayList<>();
        for (T it : items) waits.add(WORK.submit(() -> task.run(it)));
        Throwable fail = null;
        for (java.util.concurrent.Future<?> f : waits) {
            try {
                f.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                fail = e;
            } catch (java.util.concurrent.ExecutionException e) {
                if (fail == null) fail = e.getCause();
            }
        }
        if (fail instanceof Error) throw (Error) fail;
        if (fail instanceof RuntimeException) throw (RuntimeException) fail;
        if (fail != null) throw new RuntimeException(fail);
    }

    private static final float INF = 1e9f;
    private static final String VOWELS = "aeıioöuüâîûAEIİOÖUÜÂÎÛ";

    public static final String[] FONTS = {"lettering-tr", "lettering-tr", "lettering-tr-italic", "lettering-tr-italic",
            "sriracha", "anton", "notosans", "barlowcondensed-semibold", "oranienbaum", "bigshoulders-bold", "notosans", "patrickhand"};
    static float[][] STATS = {
            {1.014f, 0.159f, 0.939f, 0.151f, 0f},
            {1.017f, 0.101f, 0.887f, 0.090f, 0f},
            {1.016f, 0.161f, 0.942f, 0.144f, 9.9f},
            {1.019f, 0.100f, 0.685f, 0.088f, 9.4f},
            {0.895f, 0.182f, 0.857f, 0.144f, 0f},
            {0.552f, 0.200f, 0.743f, 0.194f, 0f}};

    private static final int ANTON = 5;
    private static final int WILD_LAST = 3;
    private static final int SAFE = 6;

    private static boolean drawable(Paint paint, Job j) {
        for (Cell c : j.cells) {
            if (c.piece.keep || c.text == null) continue;
            for (int i = 0; i < c.text.length(); ) {
                int cp = c.text.codePointAt(i);
                int n = Character.charCount(cp);
                if (Character.isLetter(cp) && !paint.hasGlyph(c.text.substring(i, i + n))) return false;
                i += n;
            }
        }
        return true;
    }

    private static java.util.Locale lang(BubbleTranslator.Spot s) {
        String l = s == null ? "" : s.lang;
        return l == null || l.isEmpty() ? com.mancat.app.L.locale() : java.util.Locale.forLanguageTag(l);
    }
    private static final int LOUD = 2;
    private static final int SRIRACHA = 4;
    private static final int HAND = 11;
    private static final float BIG = 1.5f;

    public static volatile Typeface[] faces;

    private Typesetter() {
    }

    private static final class Bubble {
        int ox;
        int oy;
        int w;
        int h;
        int[] px;
        int[] g;
        boolean[] filled;
        boolean[] holes;
        int bg;
        boolean dark;

        boolean contains(int x, int y) {
            int lx = x - ox;
            int ly = y - oy;
            return lx >= 0 && ly >= 0 && lx < w && ly < h && filled[ly * w + lx];
        }
    }

    private static final class Piece {
        BubbleTranslator.Spot spot;
        boolean keep;
        String source = "";
        String text;
        final List<Rect> boxes = new ArrayList<>();
        final List<Integer> lens = new ArrayList<>();
    }

    private static final class Job {
        Bubble b;
        final List<Piece> pieces = new ArrayList<>();
        final List<Cell> cells = new ArrayList<>();
        int ink;
        int ink2;
        int grad;
        int halo = 0xFFFFFFFF;
        float haloR = -1;
        int face;
        int plainFace;
        boolean heavy;
        boolean slant;
        boolean bad;
        boolean free;
        boolean outline;
        boolean locked;
        boolean matched;
    }

    private static final class Cell {
        Piece piece;
        String text;
        boolean[] area;
        boolean[] open;
        final List<int[]> glyphs = new ArrayList<>();
        float cap = 14;
        float pitch;
        int tx0;
        int ty0;
        int tx1;
        int ty1;
        int s0;
        Lay lay;
    }

    static List<BubbleTranslator.Spot> apply(Tiles t, List<BubbleTranslator.Spot> spots) {
        if (faces == null) Fonts.await(20000);
        Typeface[] fs = faces;
        if (fs == null || spots.isEmpty()) return spots;
        Bitmap[] soft = new Bitmap[t.parts.size()];
        for (int i = 0; i < soft.length; i++) soft[i] = t.soft(i);
        List<Rect> wanted = new ArrayList<>();
        for (BubbleTranslator.Spot s : spots) {
            String text = s.text == null ? "" : s.text.trim();
            if (text.isEmpty() && !s.keep) continue;
            boolean many = s.parts.size() >= 2 && s.parts.size() == s.partTexts.size();
            wanted.addAll(many ? s.parts : java.util.Collections.singletonList(s.box));
        }
        Map<Rect, Bubble> pre = java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());
        each(wanted, box -> {
            Bubble b;
            try {
                b = find(t, soft, box);
            } catch (OutOfMemoryError e) {
                b = null;
            }
            if (b != null) pre.put(box, b);
        });
        List<Job> jobs = new ArrayList<>();
        for (Rect box : wanted) {
            Bubble b = pre.get(box);
            if (b != null) locate(jobs, b, box);
        }
        for (BubbleTranslator.Spot s : spots) {
            String text = s.text == null ? "" : s.text.trim();
            if (text.isEmpty() && !s.keep) continue;
            boolean many = s.parts.size() >= 2 && s.parts.size() == s.partTexts.size();
            List<Rect> parts = many ? s.parts : java.util.Collections.singletonList(s.box);
            java.util.LinkedHashMap<Job, List<Integer>> groups = new java.util.LinkedHashMap<>();
            for (int i = 0; i < parts.size(); i++) {
                Job j = locate(jobs, pre.get(parts.get(i)), parts.get(i));
                if (j == null) continue;
                List<Integer> g = groups.get(j);
                if (g == null) groups.put(j, g = new ArrayList<>());
                g.add(i);
            }
            if (groups.isEmpty()) continue;
            List<String> texts;
            if (groups.size() == 1 || s.keep) {
                texts = new ArrayList<>();
                for (int g = 0; g < groups.size(); g++) texts.add(g == 0 ? text : "");
            }
            else {
                float[] shares = new float[groups.size()];
                int k = 0;
                for (List<Integer> g : groups.values()) {
                    for (int i : g) shares[k] += s.partTexts.get(i).length();
                    k++;
                }
                texts = split(text, shares);
            }
            int k = 0;
            for (java.util.Map.Entry<Job, List<Integer>> e : groups.entrySet()) {
                String part = texts.get(k++);
                if (part.trim().isEmpty() && !s.keep) continue;
                Piece p = new Piece();
                p.spot = s;
                for (int i : e.getValue()) p.source += (many ? s.partTexts.get(i) : s.source) + " ";
                p.keep = s.keep;
                p.text = part.trim();
                for (int i : e.getValue()) {
                    p.boxes.add(parts.get(i));
                    p.lens.add(many ? s.partTexts.get(i).length() : text.length());
                }
                e.getKey().pieces.add(p);
            }
        }
        List<Job> ready = new ArrayList<>();
        for (Job j : jobs) {
            boolean any = false;
            for (Piece p : j.pieces) if (!p.keep) any = true;
            if (any) ready.add(j);
        }
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        float[] capRatio = new float[fs.length];
        Rect hb = new Rect();
        for (int f = 0; f < fs.length; f++) {
            face(paint, fs, f, false);
            paint.setTextSize(100);
            paint.getTextBounds("H", 0, 1, hb);
            capRatio[f] = Math.max(1, hb.height());
        }
        List<Job> fresh = new ArrayList<>();
        for (Job j : ready) if (!j.free) fresh.add(j);
        each(fresh, Typesetter::prepare);
        List<Integer> sizes = new ArrayList<>();
        for (Job j : ready) {
            if (j.bad) continue;
            noWild(j);
            for (Cell c : j.cells) {
                if (c.piece.keep) continue;
                c.s0 = c.cap > 0 ? Math.round(c.cap / capRatio[j.face] * 100) : -1;
                if (c.s0 > 0) sizes.add(c.s0);
            }
        }
        java.util.Collections.sort(sizes);
        int ref = sizes.isEmpty() ? Math.max(12, Math.round(t.width * 0.03f)) : sizes.get(sizes.size() / 2);
        ref = Math.max(ref, Math.round(t.width * 0.022f));
        for (Job j : ready) {
            if (j.bad) continue;
            int top = 0;
            for (Cell c : j.cells) top = Math.max(top, c.s0);
            if (j.locked) continue;
            int face = top >= ref * BIG && j.heavy ? LOUD : j.face == ANTON ? j.plainFace : j.face;
            if (narrow(face)) face = narrow(j.plainFace) ? 0 : j.plainFace;
            if (narrow(j.plainFace)) j.plainFace = 0;
            if (face == j.face) continue;
            for (Cell c : j.cells) if (c.cap > 0) c.s0 = Math.round(c.s0 * capRatio[j.face] / capRatio[face]);
            j.face = face;
        }
        java.util.Set<BubbleTranslator.Spot> placed = new java.util.HashSet<>();
        List<Job> done = new ArrayList<>();
        int bad = 0;
        for (Job j : ready) if (j.bad) bad++;
        Trace.log("TYPESET: %d bubbles, %d boxes, %d balloons found, %d jobs (%d ready, %d broken), reference size %d", spots.size(), wanted.size(), pre.size(), jobs.size(), ready.size(), bad, ref);
        java.util.Set<BubbleTranslator.Spot> failed = new java.util.HashSet<>();
        long p0 = System.currentTimeMillis();
        for (Job j : ready) if (place(j, fs, paint, ref, placed)) done.add(j);
        else {
            for (Piece p : j.pieces) if (p.spot != null) failed.add(p.spot);
            if (Trace.active()) Trace.log("  typeset job did not fit or draw (broken=%s, free=%s): %s", j.bad, j.free, j.pieces.isEmpty() ? "-" : Trace.q(j.pieces.get(0).text));
        }
        Trace.log("  balloon jobs drawn: %d jobs, %d ms", ready.size(), System.currentTimeMillis() - p0);
        for (BubbleTranslator.Spot s : spots) {
            if (placed.contains(s) || s.keep || s.text == null || s.text.trim().isEmpty() || !s.patches.isEmpty()) continue;
            if (s.source.trim().split("\\s+").length < 2 && !s.whole && !failed.contains(s)) continue;
            Job fj;
            long f0 = System.currentTimeMillis();
            try {
                fj = free(t, soft, s, s.text.trim(), ref, done);
            } catch (OutOfMemoryError e) {
                fj = null;
            }
            long f1 = System.currentTimeMillis();
            boolean ok = fj != null && place(fj, fs, paint, ref, placed);
            Trace.log("  free placement without balloon %s (prepare %d ms, draw %d ms): %s", ok ? "OK" : fj == null ? "no space found" : "did not fit", f1 - f0, System.currentTimeMillis() - f1, Trace.q(s.text));
            if (ok) done.add(fj);
        }
        List<BubbleTranslator.Spot> kept = new ArrayList<>();
        for (BubbleTranslator.Spot s : spots) if (placed.contains(s)) {
            s.placed = true;
            kept.add(s);
            Trace.log("  typeset PLACED %s, %d patches: %s", Trace.r(s.box), s.patches.size(), Trace.q(s.text));
        } else {
            String why = s.keep ? "original text kept (keep)" : s.text == null || s.text.trim().isEmpty() ? "empty translation" : "no balloon or space, or did not fit";
            Trace.log("  typeset SKIPPED %s (%s): %s => %s", Trace.r(s.box), why, Trace.q(s.source), Trace.q(s.text));
        }
        return kept;
    }

    private static boolean place(Job j, Typeface[] fs, Paint paint, int ref, java.util.Set<BubbleTranslator.Spot> placed) {
        if (j.bad) return false;
        noWild(j);
        for (Cell c : j.cells) if (!c.piece.keep && c.text != null && "tr".equals(lang(c.piece.spot).getLanguage())) c.text = BubbleTranslator.abi(c.text);
        for (Cell c : j.cells) if (!c.piece.keep && j.face <= WILD_LAST && c.text != null) c.text = c.text.toUpperCase(lang(c.piece.spot));
        face(paint, fs, j.face, j.slant);
        if (!drawable(paint, j) && j.face != SAFE) {
            j.face = SAFE;
            face(paint, fs, j.face, j.slant);
        }
        boolean ok = !j.cells.isEmpty();
        long t0 = System.currentTimeMillis();
        for (Cell c : j.cells) {
            if (c.piece.keep) continue;
            if (c.s0 <= 0) c.s0 = ref;
            int top = j.free ? Math.max(Math.round(ref * 0.6f), Math.min(c.s0, Math.round(ref * 2.2f))) : c.s0 >= ref * 1.4f ? Math.min(Math.round(c.s0 * 0.95f), Math.round(ref * 2.2f)) : Math.max(ref, Math.min(c.s0, Math.round(ref * 1.15f)));
            int low = Math.max(6, Math.round(top * 0.7f));
            c.lay = layout(j.b, c, c.text, paint, top, low, c.pitch > 0 ? c.pitch / Math.max(1, c.s0) : 0);
            if (c.lay == null) c.lay = layout(j.b, c, c.text, paint, low - 1, Math.max(6, Math.round(top * 0.5f)), c.pitch > 0 ? c.pitch / Math.max(1, c.s0) : 0);
            if (c.lay == null && c.open != null) {
                c.area = c.open;
                c.open = null;
                c.lay = layout(j.b, c, c.text, paint, top, low, c.pitch > 0 ? c.pitch / Math.max(1, c.s0) : 0);
                if (c.lay == null) c.lay = layout(j.b, c, c.text, paint, low - 1, Math.max(6, Math.round(top * 0.5f)), c.pitch > 0 ? c.pitch / Math.max(1, c.s0) : 0);
            }
            if (c.lay == null) {
                ok = false;
                break;
            }
        }
        long t1 = System.currentTimeMillis();
        if (!ok) {
            if (t1 - t0 > 300 && Trace.active()) Trace.log("  typeset time: layout %d ms (did not fit), %d cells: %s", t1 - t0, j.cells.size(), j.pieces.isEmpty() ? "-" : Trace.q(j.pieces.get(0).text));
            return false;
        }
        balance(j, paint);
        long t2 = System.currentTimeMillis();
        byte[] png = render(j, paint);
        long t3 = System.currentTimeMillis();
        if (t3 - t0 > 300 && Trace.active()) Trace.log("  typeset time: layout %d ms, balance %d ms, draw %d ms, %d cells, area %dx%d: %s", t1 - t0, t2 - t1, t3 - t2, j.cells.size(), j.b == null ? 0 : j.b.w, j.b == null ? 0 : j.b.h, j.pieces.isEmpty() ? "-" : Trace.q(j.pieces.get(0).text));
        if (png == null) return false;
        BubbleTranslator.Spot lead = j.pieces.get(0).spot;
        for (Piece p : j.pieces) if (!p.keep && p.spot != null) {
            lead = p.spot;
            break;
        }
        lead.patches.add(png);
        lead.patchAts.add(new Rect(j.b.ox, j.b.oy, j.b.ox + j.b.w, j.b.oy + j.b.h));
        for (Piece p : j.pieces) if (!p.keep) placed.add(p.spot);
        return true;
    }

    private static void balance(Job j, Paint paint) {
        List<Cell> live = new ArrayList<>();
        for (Cell c : j.cells) if (!c.piece.keep && c.lay != null) live.add(c);
        if (live.size() < 2) return;
        int most = 0;
        for (Cell c : live) most = Math.max(most, c.lay.size);
        for (Cell c : live) {
            if (c.lay.size >= most * 0.8f) continue;
            Lay up = layout(j.b, c, c.text, paint, most, c.lay.size + 1, c.pitch > 0 ? c.pitch / Math.max(1, c.s0) : 0);
            if (up != null && up.size > c.lay.size) c.lay = up;
        }
        int least = Integer.MAX_VALUE;
        for (Cell c : live) least = Math.min(least, c.lay.size);
        int cap = Math.round(least * 1.15f);
        for (Cell c : live) {
            if (c.lay.size <= cap) continue;
            Lay down = layout(j.b, c, c.text, paint, cap, Math.max(6, least), c.pitch > 0 ? c.pitch / Math.max(1, c.s0) : 0);
            if (down != null) c.lay = down;
        }
    }

    private static boolean taken(List<Job> done, int x, int y) {
        for (Job j : done) if (j.b.contains(x, y)) return true;
        return false;
    }

    private static List<int[]> textOf(List<int[]> all, List<int[]> wide) {
        List<int[]> hs = new ArrayList<>();
        long tot = 0;
        for (int[] q : all) if (q[4] >= 6) {
            hs.add(new int[]{q[3] - q[1] + 1, q[4]});
            tot += q[4];
        }
        if (hs.isEmpty()) return new ArrayList<>();
        hs.sort((a, b) -> a[0] - b[0]);
        List<List<int[]>> bl = null;
        List<int[]> main = null;
        long best = -1;
        for (float qt : new float[]{0.2f, 0.35f, 0.5f, 0.7f, 0.85f, 0.95f}) {
            float lh = hs.get(hs.size() - 1)[0];
            long acc = 0;
            for (int[] e : hs) {
                acc += e[1];
                if (acc >= qt * tot) {
                    lh = e[0];
                    break;
                }
            }
            List<int[]> ls = new ArrayList<>();
            for (int[] q : all) {
                int gw = q[2] - q[0] + 1;
                int gh = q[3] - q[1] + 1;
                if (q[4] < 6 || gh < lh * 0.6f || gh > lh * 1.4f || q[4] < gw * gh * 0.12f) continue;
                ls.add(q);
            }
            List<List<int[]>> cand = group(ls, lh);
            for (List<int[]> k : cand) {
                if (k.size() < 2) continue;
                long ink = 0;
                for (int[] q : k) ink += q[4];
                if (ink > best) {
                    best = ink;
                    main = k;
                    bl = cand;
                }
            }
        }
        if (main == null) return new ArrayList<>();
        float lh = Math.max(4, letterHeight(main));
        int[] r = {Integer.MAX_VALUE, Integer.MAX_VALUE, -1, -1};
        for (int[] q : main) grow(r, q);
        boolean[] used = new boolean[bl.size()];
        boolean more = true;
        while (more) {
            more = false;
            for (int k = 0; k < bl.size(); k++) {
                if (used[k] || bl.get(k) == main) continue;
                int[] e = {Integer.MAX_VALUE, Integer.MAX_VALUE, -1, -1};
                for (int[] q : bl.get(k)) grow(e, q);
                float gap = lh * 0.9f;
                if (e[0] > r[2] + gap || e[2] < r[0] - gap || e[1] > r[3] + gap || e[3] < r[1] - gap) continue;
                used[k] = true;
                grow(r, e);
                more = true;
            }
        }
        float m = lh * 0.35f;
        List<int[]> out = new ArrayList<>();
        for (int[] q : wide) {
            if (q[3] - q[1] + 1 > lh * 1.6f) continue;
            if (q[0] < r[0] - m || q[2] > r[2] + m || q[1] < r[1] - m || q[3] > r[3] + m) continue;
            out.add(q);
        }
        return out;
    }

    private static List<List<int[]>> group(List<int[]> glyphs, float cap) {
        int n = glyphs.size();
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) parent[i] = i;
        for (int i = 0; i < n; i++) {
            int[] a = glyphs.get(i);
            for (int k = i + 1; k < n; k++) {
                int[] b = glyphs.get(k);
                int dx = Math.max(0, Math.max(a[0] - b[2], b[0] - a[2]));
                int dy = Math.max(0, Math.max(a[1] - b[3], b[1] - a[3]));
                if (dy == 0 && dx <= cap || dx == 0 && dy <= cap * 0.9f) {
                    int ra = root(parent, i);
                    int rb = root(parent, k);
                    if (ra != rb) parent[ra] = rb;
                }
            }
        }
        Map<Integer, List<int[]>> m = new java.util.LinkedHashMap<>();
        for (int i = 0; i < n; i++) m.computeIfAbsent(root(parent, i), z -> new ArrayList<>()).add(glyphs.get(i));
        return new ArrayList<>(m.values());
    }

    private static void grow(int[] r, int[] q) {
        r[0] = Math.min(r[0], q[0]);
        r[1] = Math.min(r[1], q[1]);
        r[2] = Math.max(r[2], q[2]);
        r[3] = Math.max(r[3], q[3]);
    }

    private static int sat(int c) {
        int r = c >> 16 & 255;
        int gg = c >> 8 & 255;
        int bb = c & 255;
        return Math.max(r, Math.max(gg, bb)) - Math.min(r, Math.min(gg, bb));
    }

    private static Job free(Tiles t, Bitmap[] soft, BubbleTranslator.Spot s, String text, int ref, List<Job> done) {
        int grow0 = Math.round(t.width * 0.02f);
        Rect box = new Rect(Math.max(0, s.box.left - grow0), Math.max(0, s.box.top - grow0), Math.min(t.width, s.box.right + grow0), Math.min(t.height, s.box.bottom + grow0));
        int w = box.width();
        int h = box.height();
        if (w < 12 || h < 12 || (long) w * h > (long) t.width * t.width) return null;
        Rect sc = new Rect(Math.max(0, box.left - grow0 * 2), Math.max(0, box.top - grow0 * 2), Math.min(t.width, box.right + grow0 * 2), Math.min(t.height, box.bottom + grow0 * 2));
        int sw = sc.width();
        int sh = sc.height();
        int ox = box.left - sc.left;
        int oy = box.top - sc.top;
        int n = sw * sh;
        boolean[] inBox = new boolean[n];
        int[] px = pixels(t, soft, sc);
        int[] g = new int[n];
        int[] hist = new int[256];
        for (int i = 0; i < n; i++) {
            g[i] = luma(px[i]);
            int x = i % sw;
            int y = i / sw;
            inBox[i] = x >= ox && x < ox + w && y >= oy && y < oy + h;
            if (inBox[i]) hist[g[i]]++;
        }
        int bg = percentile(hist, w * h, 0.85f);
        int mid = percentile(hist, w * h, 0.5f);
        boolean dark = bg < 110;
        int lightCut = mid + 90;
        if (!dark) {
            int mode = 0;
            int best = -1;
            for (int v = 0; v < 256; v++) {
                int c = 0;
                for (int k = Math.max(0, v - 4); k <= Math.min(255, v + 4); k++) c += hist[k];
                if (c > best) {
                    best = c;
                    mode = v;
                }
            }
            if (mode >= 90 && mode <= 215) {
                int cut = Math.max(mode + 60, (mode + 250) / 2);
                int lightN = 0;
                int darkN = 0;
                for (int i = 0; i < n; i++) if (inBox[i]) {
                    if (g[i] > cut) lightN++;
                    else if (g[i] < mode - 60) darkN++;
                }
                if (lightN > w * h * 0.03f && lightN < w * h * 0.45f && lightN > darkN * 2) {
                    dark = true;
                    lightCut = cut;
                }
            }
        }
        int[] satHist = new int[256];
        int satN = 0;
        for (int i = 0; i < n; i++) if (inBox[i] && g[i] >= bg - 10) {
            satHist[sat(px[i])]++;
            satN++;
        }
        int bgSat = satN > 0 ? percentile(satHist, satN, 0.5f) : 0;
        boolean[] ink = new boolean[n];
        for (int i = 0; i < n; i++) ink[i] = dark ? g[i] > lightCut : g[i] < bg - 90 || g[i] < bg - 40 && sat(px[i]) - bgSat > 55;
        int[] lab = new int[n];
        int cnt = label8(ink, sw, sh, lab, 3);
        int[][] bb = new int[cnt + 1][];
        for (int i = 0; i < n; i++) {
            int l = lab[i];
            if (l <= 0) continue;
            int x = i % sw;
            int y = i / sw;
            if (bb[l] == null) bb[l] = new int[]{x, y, x, y, 0, l, 0};
            int[] q = bb[l];
            q[0] = Math.min(q[0], x);
            q[1] = Math.min(q[1], y);
            q[2] = Math.max(q[2], x);
            q[3] = Math.max(q[3], y);
            q[4]++;
            q[6]++;
        }
        List<int[]> glyphs = new ArrayList<>();
        List<int[]> wide = new ArrayList<>();
        boolean[] text0 = new boolean[cnt + 1];
        for (int l = 1; l <= cnt; l++) {
            int[] q = bb[l];
            if (q == null) continue;
            if (q[3] - q[1] + 1 > h * 0.7f || q[2] - q[0] + 1 > w * 0.9f) continue;
            if (q[2] + sc.left < box.left || q[0] + sc.left >= box.right || q[3] + sc.top < box.top || q[1] + sc.top >= box.bottom) continue;
            if (taken(done, (q[0] + q[2]) / 2 + sc.left, (q[1] + q[3]) / 2 + sc.top)) continue;
            wide.add(q);
            if (q[2] + sc.left < s.box.left || q[0] + sc.left >= s.box.right || q[3] + sc.top < s.box.top || q[1] + sc.top >= s.box.bottom) continue;
            glyphs.add(q);
        }
        glyphs = textOf(glyphs, wide);
        if (glyphs.isEmpty()) return null;
        for (int[] q : glyphs) text0[q[5]] = true;
        boolean[] keep = new boolean[n];
        int x0 = sw, y0 = sh, x1 = -1, y1 = -1;
        long sum = 0;
        int rest = 0;
        List<Integer> rs = new ArrayList<>();
        List<Integer> gs = new ArrayList<>();
        List<Integer> bs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (lab[i] > 0 && text0[lab[i]]) {
                keep[i] = true;
                int x = i % sw;
                int y = i / sw;
                x0 = Math.min(x0, x);
                x1 = Math.max(x1, x);
                y0 = Math.min(y0, y);
                y1 = Math.max(y1, y);
                rs.add(px[i] >> 16 & 0xFF);
                gs.add(px[i] >> 8 & 0xFF);
                bs.add(px[i] & 0xFF);
            } else if (!ink[i] && inBox[i]) {
                sum += g[i];
                rest++;
            }
        }
        float mean = rest > 0 ? (float) sum / rest : bg;
        int chars = Math.max(1, s.source.replaceAll("\\s+", "").length());
        float cap = (float) Math.sqrt((float) w * h / (chars * 1.35f)) * 0.8f;
        float lh = letterHeight(glyphs);
        if (glyphs.size() >= 4 && lh > 0) cap = Math.min(cap, lh * 1.1f);
        cap = Math.max(ref * 0.45f, Math.min(ref * 1.6f, cap));
        Job j = new Job();
        j.free = true;
        Piece p = new Piece();
        p.spot = s;
        p.text = text;
        p.source = s.source;
        p.boxes.add(s.box);
        p.lens.add(text.length());
        j.pieces.add(p);
        int[] st = style(keep, sw, sh, glyphs, s.source);
        j.face = st[0] < faceCount() ? st[0] : 0;
        j.plainFace = st[1] < faceCount() ? st[1] : 0;
        j.heavy = st[2] > 0;
        j.slant = st[3] > 0;
        j.matched = st.length > 4 && st[4] > 0;
        Cell c = new Cell();
        c.piece = p;
        c.text = text;
        c.cap = -1;
        c.s0 = Math.round(cap * 1.45f);
        j.cells.add(c);
        j.face = c.s0 >= ref * BIG && j.heavy ? LOUD : j.face == ANTON ? j.plainFace : j.face;
        if (narrow(j.plainFace)) j.plainFace = 0;
        if (narrow(j.face)) j.face = j.plainFace;
        lock(j, s.font, s.source, features(keep, sw, sh, glyphs, s.source));
        if (dark) j.ink = rs.isEmpty() ? 0xFFFFFFFF : 0xFF000000 | Math.max(200, median(rs)) << 16 | Math.max(200, median(gs)) << 8 | Math.max(200, median(bs));
        else j.ink = rs.isEmpty() ? 0xFF141414 : 0xFF000000 | Math.min(60, median(rs)) << 16 | Math.min(60, median(gs)) << 8 | Math.min(60, median(bs));
        Bubble b = new Bubble();
        j.b = b;
        int pad = Math.max(4, Math.round(cap * 0.3f));
        Rect win = new Rect(Math.max(0, Math.min(box.left, x0 + sc.left) - pad), Math.max(0, Math.min(box.top, y0 + sc.top) - pad), Math.min(t.width, Math.max(box.right, x1 + 1 + sc.left) + pad), Math.min(t.height, Math.max(box.bottom, y1 + 1 + sc.top) + pad));
        if (!dark) win.union(sc);
        b.ox = win.left;
        b.oy = win.top;
        b.w = win.width();
        b.h = win.height();
        int bn = b.w * b.h;
        b.px = pixels(t, soft, win);
        b.g = new int[bn];
        for (int i = 0; i < bn; i++) b.g[i] = luma(b.px[i]);
        b.filled = new boolean[bn];
        Arrays.fill(b.filled, true);
        b.holes = new boolean[bn];
        b.bg = dark ? mid : bg;
        boolean[] mark = new boolean[bn];
        for (int y = 0; y < sh; y++) for (int x = 0; x < sw; x++) if (keep[y * sw + x]) mark[(y + sc.top - b.oy) * b.w + x + sc.left - b.ox] = true;
        float[] d = dist2(mark, true, b.w, b.h, false);
        float rad = 2.5f;
        if (!dark) {
            int hi = Math.max(200, Math.min(245, Math.round(mean) - 12));
            for (int k = 3; k <= Math.max(4, Math.round(cap * 0.3f)); k++) {
                int all = 0;
                int lit = 0;
                for (int i = 0; i < bn; i++) {
                    if (d[i] <= (k - 1) * (k - 1) || d[i] > k * k) continue;
                    all++;
                    if (b.g[i] >= hi) lit++;
                }
                if (all == 0 || lit < all * 0.45f) break;
                rad = k + 1.5f;
            }
        }
        float r2 = rad * rad;
        boolean[] mask = new boolean[bn];
        for (int i = 0; i < bn; i++) mask[i] = d[i] <= r2 && !taken(done, i % b.w + b.ox, i / b.w + b.oy);
        erase(b, mask);
        b.filled = mask;
        c.area = new boolean[bn];
        for (int y = 0; y < b.h; y++) for (int x = 0; x < b.w; x++) {
            int gx = x + b.ox;
            int gy = y + b.oy;
            c.area[y * b.w + x] = gx >= box.left && gx < box.right && gy >= box.top && gy < box.bottom && !taken(done, gx, gy);
        }
        if (!dark) {
            int lt = Math.max(150, bg - 45);
            boolean[] seen = new boolean[bn];
            int[] q = new int[bn];
            int qh = 0;
            int qt = 0;
            int base = 0;
            for (int i = 0; i < bn; i++) if (c.area[i]) {
                base++;
                if (b.g[i] >= lt || mask[i]) {
                    seen[i] = true;
                    q[qt++] = i;
                }
            }
            while (qh < qt) {
                int i = q[qh++];
                int x = i % b.w;
                int y = i / b.w;
                for (int k = 0; k < 4; k++) {
                    int nx = x + (k == 0 ? 1 : k == 1 ? -1 : 0);
                    int ny = y + (k == 2 ? 1 : k == 3 ? -1 : 0);
                    if (nx < 0 || ny < 0 || nx >= b.w || ny >= b.h) continue;
                    int ni = ny * b.w + nx;
                    if (seen[ni]) continue;
                    int gx = nx + b.ox;
                    int gy = ny + b.oy;
                    if (gx < sc.left || gy < sc.top || gx >= sc.right || gy >= sc.bottom) continue;
                    if (b.g[ni] < lt && !mask[ni] || taken(done, gx, gy)) continue;
                    seen[ni] = true;
                    q[qt++] = ni;
                }
            }
            if (qt > base) c.area = seen;
        }
        if (!dark) {
            float reach = cap * 1.5f;
            boolean[] walled = c.area.clone();
            int cut = 0;
            for (int y = 0; y < b.h; y++) for (int x = 0; x < b.w; x++) {
                int i = y * b.w + x;
                if (!walled[i]) continue;
                int lx = x + b.ox - sc.left;
                int ly = y + b.oy - sc.top;
                if (lx < 0 || ly < 0 || lx >= sw || ly >= sh) continue;
                int l = lab[ly * sw + lx];
                if (l <= 0 || text0[l] || bb[l] == null) continue;
                int[] q = bb[l];
                if (q[2] - q[0] + 1 < reach && q[3] - q[1] + 1 < reach) continue;
                walled[i] = false;
                cut++;
            }
            if (cut > 0) {
                c.open = c.area;
                c.area = walled;
            }
        }
        c.tx0 = x0 + sc.left - b.ox;
        c.tx1 = x1 + 1 + sc.left - b.ox;
        c.ty0 = y0 + sc.top - b.oy;
        c.ty1 = y1 + 1 + sc.top - b.oy;
        j.outline = !dark;
        look(j, px, keep, ink, null, sw, sh, bg);
        return j;
    }

    private static Job locate(List<Job> jobs, Bubble b, Rect box) {
        int cx = box.centerX();
        int cy = box.centerY();
        for (Job j : jobs) if (j.b.contains(cx, cy)) return j;
        if (b == null) return null;
        for (Job j : jobs) if (j.b.ox == b.ox && j.b.oy == b.oy && j.b.w == b.w && j.b.h == b.h) return j;
        Job j = new Job();
        j.b = b;
        jobs.add(j);
        return j;
    }

    static List<String> split(String text, float[] shares) {
        List<String> out = new ArrayList<>();
        String[] words = text.trim().split("\\s+");
        int n = shares.length;
        if (n <= 1 || words.length < n) {
            out.add(text.trim());
            for (int i = 1; i < n; i++) out.add("");
            return out;
        }
        float sum = 0;
        for (float v : shares) sum += Math.max(0.01f, v);
        int[] end = new int[words.length];
        int acc = 0;
        for (int i = 0; i < words.length; i++) {
            acc += words[i].length() + (i > 0 ? 1 : 0);
            end[i] = acc;
        }
        float total = acc;
        int prev = 0;
        float cum = 0;
        for (int p = 0; p < n - 1; p++) {
            cum += Math.max(0.01f, shares[p]) / sum;
            float target = cum * total;
            int best = -1;
            float bestScore = Float.MAX_VALUE;
            for (int g = prev + 1; g <= words.length - (n - 1 - p); g++) {
                float score = Math.abs(end[g - 1] - target) / total;
                char last = words[g - 1].charAt(words[g - 1].length() - 1);
                if (".,!?…;:-—".indexOf(last) >= 0) score -= 0.12f;
                if (score < bestScore) {
                    bestScore = score;
                    best = g;
                }
            }
            StringBuilder b = new StringBuilder();
            for (int i = prev; i < best; i++) {
                if (b.length() > 0) b.append(' ');
                b.append(words[i]);
            }
            out.add(b.toString());
            prev = best;
        }
        StringBuilder b = new StringBuilder();
        for (int i = prev; i < words.length; i++) {
            if (b.length() > 0) b.append(' ');
            b.append(words[i]);
        }
        out.add(b.toString());
        return out;
    }

    private static Bubble find(Tiles t, Bitmap[] soft, Rect box) {
        int m1 = Math.max(Math.max(box.width(), box.height()), Math.round(t.width * 0.1f));
        int m2 = Math.round(t.width * 0.6f);
        Bubble b = bubble(t, soft, box, m1, m2 > m1 * 1.3f);
        if (b == null && m2 > m1 * 1.3f) b = bubble(t, soft, box, m2, false);
        if (b == null || b.w < box.width() * 0.8f || b.h < box.height() * 0.8f) return null;
        return b;
    }

    private static int[] pixels(Tiles t, Bitmap[] soft, Rect r) {
        Bitmap crop = BubbleFinder.crop(t, soft, r);
        int[] px = new int[r.width() * r.height()];
        crop.getPixels(px, 0, r.width(), 0, 0, r.width(), r.height());
        crop.recycle();
        return px;
    }

    private static int luma(int c) {
        return ((c >> 16 & 0xFF) * 299 + (c >> 8 & 0xFF) * 587 + (c & 0xFF) * 114) / 1000;
    }

    private static Bubble bubble(Tiles t, Bitmap[] soft, Rect box, int m, boolean quick) {
        int W = t.width;
        int H = t.height;
        int wx0 = Math.max(0, box.left - m);
        int wy0 = Math.max(0, box.top - m);
        int wx1 = Math.min(W, box.right + m);
        int wy1 = Math.min(H, box.bottom + m);
        int w = wx1 - wx0;
        int h = wy1 - wy0;
        if (w < 8 || h < 8) return null;
        int n = w * h;
        int[] px = pixels(t, soft, new Rect(wx0, wy0, wx1, wy1));
        int[] g = new int[n];
        for (int i = 0; i < n; i++) g[i] = luma(px[i]);
        int bx0 = Math.max(0, box.left - wx0);
        int by0 = Math.max(0, box.top - wy0);
        int bx1 = Math.min(w, box.right - wx0);
        int by1 = Math.min(h, box.bottom - wy0);
        if (bx1 <= bx0 || by1 <= by0) return null;
        int[] hist = new int[256];
        int total = 0;
        for (int y = by0; y < by1; y++) for (int x = bx0; x < bx1; x++) {
            hist[g[y * w + x]]++;
            total++;
        }
        int bg = percentile(hist, total, 0.85f);
        int peak = 0;
        int peakN = -1;
        for (int v = 0; v < 256; v++) {
            int c = 0;
            for (int k = Math.max(0, v - 4); k <= Math.min(255, v + 4); k++) c += hist[k];
            if (c > peakN) {
                peakN = c;
                peak = v;
            }
        }
        if (peak >= 150 && peak < bg - 30 && peakN >= total * 0.3f) bg = peak;
        int rp = Math.max(4, Math.min(bx1 - bx0, by1 - by0) / 5);
        int[] around = new int[256];
        int an = 0;
        for (int y = Math.max(0, by0 - rp); y < Math.min(h, by1 + rp); y++) for (int x = Math.max(0, bx0 - rp); x < Math.min(w, bx1 + rp); x++) {
            if (x >= bx0 && x < bx1 && y >= by0 && y < by1) continue;
            around[g[y * w + x]]++;
            an++;
        }
        int aPeak = 0;
        int aN = -1;
        for (int v = 0; v < 256; v++) {
            int c = 0;
            for (int k = Math.max(0, v - 4); k <= Math.min(255, v + 4); k++) c += around[k];
            if (c > aN) {
                aN = c;
                aPeak = v;
            }
        }
        if (an > 0 && aPeak >= 150 && Math.abs(aPeak - bg) > 30 && aN >= an * 0.6f) bg = aPeak;
        boolean darkBox = false;
        if (bg >= 150 && percentile(hist, total, 0.5f) < 100) {
            int pad = Math.max(3, Math.min(bx1 - bx0, by1 - by0) / 6);
            int rx0 = Math.max(0, bx0 - pad);
            int ry0 = Math.max(0, by0 - pad);
            int rx1 = Math.min(w, bx1 + pad);
            int ry1 = Math.min(h, by1 + pad);
            int[] ring = new int[256];
            int rn = 0;
            for (int y = ry0; y < ry1; y++) for (int x = rx0; x < rx1; x++) {
                if (x >= bx0 && x < bx1 && y >= by0 && y < by1) continue;
                ring[g[y * w + x]]++;
                rn++;
            }
            darkBox = rn > 0 && percentile(ring, rn, 0.5f) < 100;
        }
        boolean inverted = bg < 150 || darkBox;
        if (inverted) {
            int dk = percentile(hist, total, 0.15f);
            if (dk > 90) return null;
            for (int i = 0; i < n; i++) g[i] = 255 - g[i];
            bg = 255 - dk;
        }
        int tol = Math.max(28, (int) ((255 - bg) * 0.6f) + 22);
        boolean[] near0 = new boolean[n];
        for (int i = 0; i < n; i++) near0[i] = Math.abs(g[i] - bg) <= tol;
        near0 = open2(near0, w, h);
        boolean cutL = wx0 > 0;
        boolean cutT = wy0 > 0;
        boolean cutR = wx1 < W;
        boolean cutB = wy1 < H;
        float[] wall = null;
        boolean[] region = null;
        int[] lab = new int[n];
        int[] queue = new int[n];
        for (int k : quick ? new int[]{0} : new int[]{0, 3, 6, 10, 15}) {
            boolean[] near;
            if (k == 0) near = near0;
            else {
                if (wall == null) wall = dist2(near0, false, w, h, false);
                near = new boolean[n];
                float kk = k * k;
                for (int i = 0; i < n; i++) near[i] = wall[i] > kk;
            }
            boolean[] reg = biggest(near, w, h, lab, queue, bx0, by0, bx1, by1);
            if (reg == null) continue;
            int minX = w;
            int minY = h;
            int maxX = -1;
            int maxY = -1;
            int size = 0;
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) if (reg[y * w + x]) {
                size++;
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
            }
            if (minY == 0 && cutT || minX == 0 && cutL || maxY == h - 1 && cutB || maxX == w - 1 && cutR) continue;
            if (size > n * 0.6f) continue;
            if (k > 0) {
                boolean[] fk = fill(reg, w, h);
                float[] d = dist2(fk, true, w, h, false);
                float r = (k + 1) * (k + 1);
                boolean[] grown = new boolean[n];
                for (int i = 0; i < n; i++) grown[i] = d[i] <= r && near0[i];
                reg = biggest(grown, w, h, lab, queue, bx0, by0, bx1, by1);
                if (reg == null) continue;
            }
            region = reg;
            break;
        }
        if (region == null) return null;
        boolean[] filled = fill(region, w, h);
        int minX = w;
        int minY = h;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) if (filled[y * w + x]) {
            if (x < minX) minX = x;
            if (x > maxX) maxX = x;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
        }
        if (maxX < 0) return null;
        int fcount = 0;
        int hcount = 0;
        for (int i = 0; i < n; i++) if (filled[i]) {
            fcount++;
            if (!region[i]) hcount++;
        }
        if (hcount > fcount * 0.45f) return null;
        if (fcount < hull(filled, w, minX, minY, maxX, maxY) * 0.6f) return null;
        minX = Math.max(0, minX - 2);
        minY = Math.max(0, minY - 2);
        maxX = Math.min(w - 1, maxX + 2);
        maxY = Math.min(h - 1, maxY + 2);
        Bubble b = new Bubble();
        b.ox = wx0 + minX;
        b.oy = wy0 + minY;
        b.w = maxX - minX + 1;
        b.h = maxY - minY + 1;
        int cn = b.w * b.h;
        b.px = new int[cn];
        b.g = new int[cn];
        b.filled = new boolean[cn];
        b.holes = new boolean[cn];
        b.bg = bg;
        b.dark = inverted;
        for (int y = 0; y < b.h; y++) {
            for (int x = 0; x < b.w; x++) {
                int s = (y + minY) * w + x + minX;
                int i = y * b.w + x;
                b.px[i] = px[s];
                b.g[i] = g[s];
                b.filled[i] = filled[s];
                b.holes[i] = filled[s] && !region[s];
            }
        }
        return b;
    }

    private static double hull(boolean[] filled, int w, int minX, int minY, int maxX, int maxY) {
        List<long[]> pts = new ArrayList<>();
        for (int y = minY; y <= maxY; y++) {
            int l = -1;
            int r = -1;
            for (int x = minX; x <= maxX; x++) if (filled[y * w + x]) {
                if (l < 0) l = x;
                r = x;
            }
            if (l < 0) continue;
            pts.add(new long[]{l, y});
            pts.add(new long[]{l, y + 1});
            pts.add(new long[]{r + 1, y});
            pts.add(new long[]{r + 1, y + 1});
        }
        if (pts.size() < 3) return 0;
        pts.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        int k = 0;
        long[][] hp = new long[pts.size() * 2][];
        for (long[] p : pts) {
            while (k >= 2 && cross(hp[k - 2], hp[k - 1], p) <= 0) k--;
            hp[k++] = p;
        }
        for (int i = pts.size() - 2, lo = k + 1; i >= 0; i--) {
            long[] p = pts.get(i);
            while (k >= lo && cross(hp[k - 2], hp[k - 1], p) <= 0) k--;
            hp[k++] = p;
        }
        double area = 0;
        for (int i = 0; i < k - 1; i++) area += hp[i][0] * hp[i + 1][1] - hp[i + 1][0] * hp[i][1];
        return Math.abs(area) / 2;
    }

    private static long cross(long[] o, long[] a, long[] b) {
        return (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0]);
    }

    private static int percentile(int[] hist, int total, float q) {
        float want = q * (total - 1);
        int acc = 0;
        for (int v = 0; v < 256; v++) {
            acc += hist[v];
            if (acc > want) return v;
        }
        return 255;
    }

    private static boolean[] open2(boolean[] a, int w, int h) {
        boolean[] e = new boolean[a.length];
        for (int y = 0; y < h - 1; y++) for (int x = 0; x < w - 1; x++) {
            int i = y * w + x;
            e[i] = a[i] && a[i + 1] && a[i + w] && a[i + w + 1];
        }
        boolean[] o = new boolean[a.length];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int i = y * w + x;
            o[i] = e[i] || x > 0 && e[i - 1] || y > 0 && e[i - w] || x > 0 && y > 0 && e[i - w - 1];
        }
        return o;
    }

    private static boolean[] biggest(boolean[] m, int w, int h, int[] lab, int[] queue, int bx0, int by0, int bx1, int by1) {
        Arrays.fill(lab, 0);
        int count = 0;
        Map<Integer, Integer> inBox = new HashMap<>();
        for (int y = by0; y < by1; y++) for (int x = bx0; x < bx1; x++) {
            int s = y * w + x;
            if (!m[s]) continue;
            if (lab[s] == 0) {
                count++;
                int head = 0;
                int tail = 0;
                queue[tail++] = s;
                lab[s] = count;
                while (head < tail) {
                    int i = queue[head++];
                    int cx = i % w;
                    int cy = i / w;
                    if (cx > 0 && m[i - 1] && lab[i - 1] == 0) {
                        lab[i - 1] = count;
                        queue[tail++] = i - 1;
                    }
                    if (cx < w - 1 && m[i + 1] && lab[i + 1] == 0) {
                        lab[i + 1] = count;
                        queue[tail++] = i + 1;
                    }
                    if (cy > 0 && m[i - w] && lab[i - w] == 0) {
                        lab[i - w] = count;
                        queue[tail++] = i - w;
                    }
                    if (cy < h - 1 && m[i + w] && lab[i + w] == 0) {
                        lab[i + w] = count;
                        queue[tail++] = i + w;
                    }
                }
            }
            inBox.merge(lab[s], 1, Integer::sum);
        }
        int best = 0;
        int most = 0;
        for (Map.Entry<Integer, Integer> e : inBox.entrySet()) if (e.getValue() > most) {
            most = e.getValue();
            best = e.getKey();
        }
        if (best == 0) return null;
        boolean[] out = new boolean[m.length];
        for (int i = 0; i < m.length; i++) out[i] = lab[i] == best;
        return out;
    }

    private static boolean[] fill(boolean[] region, int w, int h) {
        boolean[] outside = new boolean[region.length];
        int[] queue = new int[region.length];
        int tail = 0;
        for (int x = 0; x < w; x++) {
            tail = seed(region, outside, queue, tail, x);
            tail = seed(region, outside, queue, tail, (h - 1) * w + x);
        }
        for (int y = 0; y < h; y++) {
            tail = seed(region, outside, queue, tail, y * w);
            tail = seed(region, outside, queue, tail, y * w + w - 1);
        }
        int head = 0;
        while (head < tail) {
            int i = queue[head++];
            int x = i % w;
            int y = i / w;
            if (x > 0) tail = seed(region, outside, queue, tail, i - 1);
            if (x < w - 1) tail = seed(region, outside, queue, tail, i + 1);
            if (y > 0) tail = seed(region, outside, queue, tail, i - w);
            if (y < h - 1) tail = seed(region, outside, queue, tail, i + w);
        }
        boolean[] filled = new boolean[region.length];
        for (int i = 0; i < region.length; i++) filled[i] = !outside[i];
        return filled;
    }

    private static int seed(boolean[] region, boolean[] outside, int[] queue, int tail, int i) {
        if (region[i] || outside[i]) return tail;
        outside[i] = true;
        queue[tail] = i;
        return tail + 1;
    }

    private static float[] dist2(boolean[] a, boolean target, int w, int h, boolean edge) {
        int o = edge ? 1 : 0;
        int pw = w + 2 * o;
        int ph = h + 2 * o;
        float[] f = new float[pw * ph];
        if (edge) Arrays.fill(f, 0f);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) f[(y + o) * pw + x + o] = a[y * w + x] == target ? 0f : INF;
        int len = Math.max(pw, ph);
        float[] line = new float[len];
        float[] out = new float[len];
        int[] v = new int[len];
        float[] z = new float[len + 1];
        for (int x = 0; x < pw; x++) {
            for (int y = 0; y < ph; y++) line[y] = f[y * pw + x];
            dt(line, ph, out, v, z);
            for (int y = 0; y < ph; y++) f[y * pw + x] = out[y];
        }
        for (int y = 0; y < ph; y++) {
            System.arraycopy(f, y * pw, line, 0, pw);
            dt(line, pw, out, v, z);
            System.arraycopy(out, 0, f, y * pw, pw);
        }
        if (!edge) return f;
        float[] r = new float[w * h];
        for (int y = 0; y < h; y++) System.arraycopy(f, (y + 1) * pw + 1, r, y * w, w);
        return r;
    }

    private static void dt(float[] f, int n, float[] d, int[] v, float[] z) {
        int k = 0;
        v[0] = 0;
        z[0] = -Float.MAX_VALUE;
        z[1] = Float.MAX_VALUE;
        for (int q = 1; q < n; q++) {
            float s = ((f[q] + q * q) - (f[v[k]] + v[k] * v[k])) / (2f * q - 2f * v[k]);
            while (s <= z[k]) {
                k--;
                s = ((f[q] + q * q) - (f[v[k]] + v[k] * v[k])) / (2f * q - 2f * v[k]);
            }
            k++;
            v[k] = q;
            z[k] = s;
            z[k + 1] = Float.MAX_VALUE;
        }
        k = 0;
        for (int q = 0; q < n; q++) {
            while (z[k + 1] < q) k++;
            float dq = q - v[k];
            d[q] = dq * dq + f[v[k]];
        }
    }

    private static boolean soft(Bubble b) {
        int w = b.w;
        int h = b.h;
        int edge = 0;
        int line = 0;
        for (int y = 1; y < h - 1; y++) for (int x = 1; x < w - 1; x++) {
            int i = y * w + x;
            if (!b.filled[i]) continue;
            int[] nb = {i - 1, i + 1, i - w, i + w};
            for (int m : nb) if (!b.filled[m]) {
                edge++;
                boolean dark = false;
                int mx = m % w;
                int my = m / w;
                int dx = mx - x;
                int dy = my - y;
                for (int k = 0; k < 6 && !dark; k++) {
                    int qx = mx + dx * k;
                    int qy = my + dy * k;
                    if (qx < 0 || qy < 0 || qx >= w || qy >= h) break;
                    if (b.g[qy * w + qx] < b.bg - 60) dark = true;
                }
                if (dark) line++;
                break;
            }
        }
        return edge > 0 && line < edge * 0.15f;
    }

    private static void prepare(Job j) {
        Bubble b = j.b;
        int w = b.w;
        int h = b.h;
        int n = w * h;
        if (soft(b)) {
            j.bad = true;
            return;
        }
        int area = 0;
        for (boolean f : b.filled) if (f) area++;
        int[] lab = new int[n];
        int[] queue = new int[n];
        List<int[]> comps = new ArrayList<>();
        for (int s = 0; s < n; s++) {
            if (!b.holes[s] || lab[s] != 0) continue;
            int id = comps.size() + 1;
            int head = 0;
            int tail = 0;
            queue[tail++] = s;
            lab[s] = id;
            int x0 = w;
            int y0 = h;
            int x1 = -1;
            int y1 = -1;
            while (head < tail) {
                int i = queue[head++];
                int x = i % w;
                int y = i / w;
                if (x < x0) x0 = x;
                if (x > x1) x1 = x;
                if (y < y0) y0 = y;
                if (y > y1) y1 = y;
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int nx = x + dx;
                    int ny = y + dy;
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                    int m = ny * w + nx;
                    if (b.holes[m] && lab[m] == 0) {
                        lab[m] = id;
                        queue[tail++] = m;
                    }
                }
            }
            int dark = 0;
            int lim = Math.round(b.bg * 0.45f);
            for (int q = 0; q < tail; q++) if (b.g[queue[q]] < lim) dark++;
            comps.add(new int[]{x0, y0, x1, y1, tail, id, dark});
        }
        boolean[] keep = new boolean[n];
        boolean[] glyph = new boolean[comps.size() + 1];
        int np = j.pieces.size();
        List<List<int[]>> own = new ArrayList<>();
        for (int k = 0; k < np; k++) own.add(new ArrayList<>());
        List<int[]> all = new ArrayList<>();
        for (int c = 0; c < comps.size(); c++) {
            int[] st = comps.get(c);
            if (st[4] > area * 0.25f) continue;
            glyph[c + 1] = true;
            if (st[4] < 3) continue;
            all.add(st);
            float gx = (st[0] + st[2] + 1) / 2f + b.ox;
            float gy = (st[1] + st[3] + 1) / 2f + b.oy;
            int bestK = 0;
            float bestD = Float.MAX_VALUE;
            for (int k = 0; k < np; k++) {
                for (Rect r : j.pieces.get(k).boxes) {
                    float dx = Math.max(0, Math.max(r.left - gx, gx - r.right));
                    float dy = Math.max(0, Math.max(r.top - gy, gy - r.bottom));
                    float d = dx * dx + dy * dy;
                    if (d < bestD) {
                        bestD = d;
                        bestK = k;
                    }
                }
            }
            own.get(bestK).add(st);
        }
        List<Integer> gh = new ArrayList<>();
        for (int[] st : comps) if (st[4] >= 6 && st[4] <= area * 0.25f) gh.add(st[3] - st[1] + 1);
        if (gh.isEmpty()) {
            j.bad = true;
            return;
        }
        java.util.Collections.sort(gh);
        float mh = gh.get(gh.size() / 2);
        int odd = 0;
        int holePx = 0;
        int gx0 = w;
        int gy0 = h;
        int gx1 = -1;
        int gy1 = -1;
        for (int[] st : comps) {
            holePx += st[4];
            int bw = st[2] - st[0] + 1;
            int bh = st[3] - st[1] + 1;
            boolean wide = bw > w * 0.6f && (bh > mh * 1.6f || st[4] < bw * bh * 0.25f);
            if (st[4] > area * 0.25f || bh > mh * 3.5f || wide) odd += st[4];
            else if (st[4] >= 3) {
                gx0 = Math.min(gx0, st[0]);
                gy0 = Math.min(gy0, st[1]);
                gx1 = Math.max(gx1, st[2] + 1);
                gy1 = Math.max(gy1, st[3] + 1);
            }
        }
        float textArea = gx1 > gx0 ? (float) (gx1 - gx0) * (gy1 - gy0) : 0;
        if (odd > holePx * 0.3f || area > 40f * Math.max(textArea, mh * mh * 4)) {
            j.bad = true;
            return;
        }
        boolean[] guard = new boolean[comps.size() + 1];
        for (int k = 0; k < np; k++) if (j.pieces.get(k).keep) for (int[] st : own.get(k)) guard[st[5]] = true;
        boolean[] kept = new boolean[n];
        for (int i = 0; i < n; i++) {
            keep[i] = lab[i] > 0 && glyph[lab[i]] && !guard[lab[i]];
            kept[i] = lab[i] > 0 && guard[lab[i]];
        }
        StringBuilder src = new StringBuilder();
        for (Piece p : j.pieces) src.append(p.source).append(' ');
        boolean[] dark = new boolean[n];
        for (int i = 0; i < n; i++) dark[i] = Math.abs(b.g[i] - b.bg) > 90;
        int[] st = style(keep, dark, w, h, all, src.toString());
        j.face = st[0] < faceCount() ? st[0] : 0;
        j.plainFace = st[1] < faceCount() ? st[1] : 0;
        j.heavy = st[2] > 0;
        j.slant = st[3] > 0;
        j.matched = st.length > 4 && st[4] > 0;
        float sol = solidity(j.b);
        if (LOUD < faceCount() && sol < SPIKY) {
            j.face = LOUD;
            j.plainFace = LOUD;
            j.heavy = false;
            j.locked = true;
        }
        lock(j, j.pieces.isEmpty() || j.pieces.get(0).spot == null ? "" : j.pieces.get(0).spot.font, src.toString(), features(keep, w, h, all, src.toString()));
        List<Cell> base = new ArrayList<>();
        for (int k = 0; k < np; k++) {
            Cell c = new Cell();
            c.piece = j.pieces.get(k);
            c.text = c.piece.text;
            c.glyphs.addAll(own.get(k));
            measure(c, b);
            base.add(c);
        }
        if (base.size() == 1) base.get(0).area = b.filled;
        else {
            for (Cell c : base) c.area = new boolean[n];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int i = y * w + x;
                    if (!b.filled[i]) continue;
                    Cell best = null;
                    long bd = Long.MAX_VALUE;
                    for (Cell c : base) {
                        long dx = Math.max(0, Math.max(c.tx0 - x, x - c.tx1));
                        long dy = Math.max(0, Math.max(c.ty0 - y, y - c.ty1));
                        long d = dx * dx + dy * dy;
                        if (d < bd) {
                            bd = d;
                            best = c;
                        }
                    }
                    best.area[i] = true;
                }
            }
        }
        for (Cell c : base) {
            if (c.piece.keep) j.cells.add(c);
            else j.cells.addAll(lobes(b, c));
        }
        j.ink = inkColor(b);
        boolean[] inkMask = new boolean[b.g.length];
        for (int i = 0; i < inkMask.length; i++) inkMask[i] = b.holes[i] && Math.abs(b.g[i] - b.bg) > 60;
        look(j, b.px, inkMask, inkMask, b.filled, b.w, b.h, b.bg);
        if (b.dark) {
            j.ink = lift(j.ink);
            j.ink2 = lift(j.ink2);
        }
        float[] toGuard = dist2(kept, true, w, h, false);
        for (int i = 0; i < n; i++) if (b.filled[i] && b.g[i] < b.bg - 18 && toGuard[i] > 16f) keep[i] = true;
        float[] inner = dist2(b.filled, false, w, h, true);
        float[] toKeep = dist2(keep, true, w, h, false);
        boolean[] mask = new boolean[n];
        for (int i = 0; i < n; i++) {
            boolean grow = toKeep[i] <= 9f;
            boolean halo = toKeep[i] <= 25f && b.g[i] < b.bg - 6;
            mask[i] = ((grow || halo) && inner[i] > 6.25f || keep[i] && inner[i] > 1.44f) && toGuard[i] > 4f;
        }
        erase(b, mask);
    }

    private static void measure(Cell c, Bubble b) {
        int w = b.w;
        int h = b.h;
        List<int[]> big = new ArrayList<>();
        for (int[] st : c.glyphs) if (st[4] >= 6) big.add(st);
        if (c.glyphs.isEmpty()) {
            c.tx0 = w;
            c.ty0 = h;
            c.tx1 = 0;
            c.ty1 = 0;
            for (Rect r : c.piece.boxes) {
                c.tx0 = Math.min(c.tx0, Math.max(0, r.left - b.ox));
                c.ty0 = Math.min(c.ty0, Math.max(0, r.top - b.oy));
                c.tx1 = Math.max(c.tx1, Math.min(w, r.right - b.ox));
                c.ty1 = Math.max(c.ty1, Math.min(h, r.bottom - b.oy));
            }
            if (c.tx1 <= c.tx0 || c.ty1 <= c.ty0) {
                c.tx0 = w / 2 - 5;
                c.tx1 = w / 2 + 5;
                c.ty0 = h / 2 - 5;
                c.ty1 = h / 2 + 5;
            }
            c.cap = -1;
            return;
        }
        c.tx0 = w;
        c.ty0 = h;
        c.tx1 = -1;
        c.ty1 = -1;
        for (int[] st : c.glyphs) {
            c.tx0 = Math.min(c.tx0, st[0]);
            c.ty0 = Math.min(c.ty0, st[1]);
            c.tx1 = Math.max(c.tx1, st[2] + 1);
            c.ty1 = Math.max(c.ty1, st[3] + 1);
        }
        if (!c.piece.boxes.isEmpty()) {
            int ox0 = w, oy0 = h, ox1 = 0, oy1 = 0;
            for (Rect r : c.piece.boxes) {
                ox0 = Math.min(ox0, Math.max(0, r.left - b.ox));
                oy0 = Math.min(oy0, Math.max(0, r.top - b.oy));
                ox1 = Math.max(ox1, Math.min(w, r.right - b.ox));
                oy1 = Math.max(oy1, Math.min(h, r.bottom - b.oy));
            }
            if (ox1 > ox0 && oy1 > oy0) {
                int padY = Math.max(4, (oy1 - oy0) / 4);
                int padX = Math.max(4, (ox1 - ox0) / 4);
                if (c.ty0 < oy0 - padY) c.ty0 = oy0;
                if (c.ty1 > oy1 + padY) c.ty1 = oy1;
                if (c.tx0 < ox0 - padX) c.tx0 = ox0;
                if (c.tx1 > ox1 + padX) c.tx1 = ox1;
            }
        }
        if (big.isEmpty()) {
            c.cap = -1;
            return;
        }
        List<Integer> hs = new ArrayList<>();
        for (int[] st : big) hs.add(st[3] - st[1] + 1);
        java.util.Collections.sort(hs);
        c.cap = hs.get(Math.min(hs.size() - 1, Math.round(0.9f * (hs.size() - 1))));
        int mid = hs.get(hs.size() / 2);
        if (hs.size() >= 6 && c.cap > mid * 1.6f) {
            float was = c.cap;
            c.cap = Math.round(mid * 1.15f);
            if (Trace.active()) Trace.log("  letter size fixed (lines may touch): %.0f -> %.0f px: %s", was, (float) c.cap, Trace.q(c.piece.text));
        }
        big.sort((p, q) -> Integer.compare(p[1] + p[3], q[1] + q[3]));
        List<Float> rows = new ArrayList<>();
        List<Integer> counts = new ArrayList<>();
        for (int[] st : big) {
            float cy = (st[1] + st[3] + 1) / 2f;
            int last = rows.size() - 1;
            if (last >= 0 && Math.abs(cy - rows.get(last)) < c.cap * 0.6f) {
                int k = counts.get(last) + 1;
                rows.set(last, rows.get(last) + (cy - rows.get(last)) / k);
                counts.set(last, k);
            } else {
                rows.add(cy);
                counts.add(1);
            }
        }
        if (rows.size() >= 2) {
            List<Float> gaps = new ArrayList<>();
            for (int i = 1; i < rows.size(); i++) gaps.add(rows.get(i) - rows.get(i - 1));
            java.util.Collections.sort(gaps);
            float pitch = gaps.get(gaps.size() / 2);
            if (pitch >= c.cap * 1.0f && pitch <= c.cap * 2.6f) c.pitch = pitch;
        }
    }

    private static final float SPIKY = 0.8f;

    private static float solidity(Bubble b) {
        int[] lx = new int[b.h];
        int[] rx = new int[b.h];
        long area = 0;
        int rows = 0;
        for (int y = 0; y < b.h; y++) {
            lx[y] = -1;
            for (int x = 0; x < b.w; x++) {
                if (!b.filled[y * b.w + x]) continue;
                area++;
                if (lx[y] < 0) lx[y] = x;
                rx[y] = x;
            }
            if (lx[y] >= 0) rows++;
        }
        if (rows < 3 || area == 0) return 1;
        long[][] pts = new long[rows * 2][];
        int k = 0;
        for (int y = 0; y < b.h; y++) {
            if (lx[y] < 0) continue;
            pts[k++] = new long[]{lx[y], y};
            pts[k++] = new long[]{rx[y] + 1, y};
        }
        java.util.Arrays.sort(pts, (p, q) -> p[0] != q[0] ? Long.compare(p[0], q[0]) : Long.compare(p[1], q[1]));
        long[][] hull = new long[pts.length * 2][];
        int m = 0;
        for (int pass = 0; pass < 2; pass++) {
            int start = m;
            for (int i = 0; i < pts.length; i++) {
                long[] p = pts[pass == 0 ? i : pts.length - 1 - i];
                while (m >= start + 2 && (hull[m - 1][0] - hull[m - 2][0]) * (p[1] - hull[m - 2][1]) - (hull[m - 1][1] - hull[m - 2][1]) * (p[0] - hull[m - 2][0]) <= 0) m--;
                hull[m++] = p;
            }
            m--;
        }
        long twice = 0;
        for (int i = 0; i < m; i++) {
            long[] p = hull[i];
            long[] q = hull[(i + 1) % m];
            twice += p[0] * q[1] - q[0] * p[1];
        }
        float hullArea = Math.abs(twice) / 2f + rows;
        return hullArea <= 0 ? 1 : Math.min(1, area / hullArea);
    }

    private static void lock(Job j, String cls, String source, float[] ft) {
        if (j.locked || j.heavy && j.face == LOUD) return;
        if (!latin(source)) ft = null;
        boolean italic = ft != null && ft[2] > 3.5f;
        int letters = 0;
        int caps = 0;
        for (int i = 0; i < source.length(); i++) {
            char ch = source.charAt(i);
            if (!Character.isLetter(ch)) continue;
            letters++;
            if (Character.isUpperCase(ch)) caps++;
        }
        boolean upper = ft != null ? ft[4] > 0 : letters < 4 || caps >= letters * 0.6f;
        if (italic) cls = "comic".equals(cls) || "condensed".equals(cls) ? "italic" : cls;
        boolean wide = ft != null && ft[6] >= 6 && ft[5] >= 0.6f;
        if (j.matched && (cls == null || cls.isEmpty()) && !(source.trim().startsWith("[") && source.trim().endsWith("]"))) return;
        if (j.matched) wide = false;
        if (!italic && wide && "condensed".equals(cls)) cls = "comic";
        if ("comic".equals(cls) && !upper) cls = "rounded";
        String t = source.trim();
        if (t.startsWith("[") && t.endsWith("]")) cls = "condensed";
        String name = "italic".equals(cls) ? "lettering-tr-italic"
                : "condensed".equals(cls) ? "bigshoulders-bold" : "serif".equals(cls) && strip ? "oranienbaum" : null;
        if (name == null) return;
        int f = Arrays.asList(FONTS).indexOf(name);
        if (f < 0 || f >= faceCount()) return;
        j.face = f;
        j.plainFace = f;
        j.heavy = false;
        j.slant = "italic".equals(cls);
        j.locked = true;
    }

    private static void face(Paint paint, Typeface[] fs, int f, boolean slant) {
        paint.setTypeface(fs[f]);
        paint.setTextSkewX(f == SRIRACHA && !slant ? 0.21f : f == HAND && slant ? -0.2f : 0f);
    }

    public static volatile boolean strip;

    private static void noWild(Job j) {
        j.face = allowed(j.face, j.slant);
        j.plainFace = allowed(j.plainFace, j.slant);
    }

    private static int allowed(int f, boolean slant) {
        if (f == SRIRACHA && !strip && hand()) return HAND;
        if (f == SRIRACHA) return slant ? WILD_LAST : strip ? 0 : SAFE;
        if (f == HAND && strip) return 0;
        if (f == 1 || f == LOUD && !slant) return 0;
        return f;
    }

    private static boolean hand() {
        Typeface[] fs = faces;
        return fs != null && HAND < fs.length && fs[HAND] != null;
    }

    private static int faceCount() {
        Typeface[] fs = faces;
        return fs == null ? 0 : fs.length;
    }

    static float[] features(boolean[] keep, int w, int h, List<int[]> glyphs, String source) {
        return features(keep, null, w, h, glyphs, source);
    }

    static float[] features(boolean[] keep, boolean[] dark, int w, int h, List<int[]> glyphs, String source) {
        if (glyphs.size() < 4) return null;
        int chars = 0;
        int letters = 0;
        int upper = 0;
        for (int i = 0; i < source.length(); i++) {
            char ch = source.charAt(i);
            if (!Character.isWhitespace(ch)) chars++;
            if (Character.isLetter(ch)) {
                letters++;
                if (Character.isUpperCase(ch)) upper++;
            }
        }
        boolean caps = upper >= letters * 0.8f;
        int x0 = w;
        int y0 = h;
        int x1 = -1;
        int y1 = -1;
        List<Integer> hs = new ArrayList<>();
        for (int[] st : glyphs) {
            x0 = Math.min(x0, st[0]);
            y0 = Math.min(y0, st[1]);
            x1 = Math.max(x1, st[2]);
            y1 = Math.max(y1, st[3]);
            if (st[4] >= 6) hs.add(st[3] - st[1] + 1);
        }
        if (hs.isEmpty()) return null;
        java.util.Collections.sort(hs);
        float cap = hs.get(Math.min(hs.size() - 1, Math.round(0.9f * (hs.size() - 1))));
        x0 = Math.max(0, x0 - 4);
        y0 = Math.max(0, y0 - 4);
        x1 = Math.min(w - 1, x1 + 4);
        y1 = Math.min(h - 1, y1 + 4);
        int cw = x1 - x0 + 1;
        int ch = y1 - y0 + 1;
        float[] m = new float[cw * ch];
        boolean[] letter = new boolean[cw * ch];
        for (int[] st : glyphs) {
            int gh = st[3] - st[1] + 1;
            if (gh < cap * 0.45f || gh > cap * 1.3f || st[2] - st[0] + 1 > cap * 1.6f) continue;
            for (int y = Math.max(st[1], y0); y <= Math.min(st[3], y1); y++)
                for (int x = Math.max(st[0], x0); x <= Math.min(st[2], x1); x++) letter[(y - y0) * cw + x - x0] = true;
        }
        int ink = 0;
        int edge = 0;
        for (int y = 0; y < ch; y++) {
            for (int x = 0; x < cw; x++) {
                int s = (y + y0) * w + x + x0;
                if (letter[y * cw + x] && (dark != null ? dark[s] : keep[s])) m[y * cw + x] = 1f;
                if (!keep[s]) continue;
                ink++;
                boolean e = false;
                for (int k = 0; k < 4 && !e; k++) {
                    int nx = x + (k == 0 ? -1 : k == 1 ? 1 : 0);
                    int ny = y + (k == 2 ? -1 : k == 3 ? 1 : 0);
                    if (nx < 0 || ny < 0 || nx >= cw || ny >= ch || !keep[(ny + y0) * w + nx + x0]) e = true;
                }
                if (e) edge++;
            }
        }
        float lean = lean(m, cw, ch);
        float weight = 2f * ink / Math.max(1, edge) / cap;
        List<int[]> sorted = new ArrayList<>();
        for (int[] st : glyphs) if (st[4] >= 6 && st[3] - st[1] + 1 >= cap * 0.5f) sorted.add(st);
        sorted.sort((p, q) -> Integer.compare(p[1] + p[3], q[1] + q[3]));
        float span = 0;
        int rx0 = 0;
        int rx1 = -1;
        float rcy = -1e9f;
        int rn = 0;
        int rows = 0;
        for (int[] st : sorted) {
            float cy = (st[1] + st[3]) / 2f;
            if (rx1 >= 0 && Math.abs(cy - rcy) < cap * 0.6f) {
                rx0 = Math.min(rx0, st[0]);
                rx1 = Math.max(rx1, st[2] + 1);
                rn++;
                rcy += (cy - rcy) / rn;
            } else {
                if (rx1 >= 0) span += rx1 - rx0;
                rx0 = st[0];
                rx1 = st[2] + 1;
                rcy = cy;
                rn = 1;
                rows++;
            }
        }
        if (rx1 >= 0) span += rx1 - rx0;
        float width = chars > 0 ? span / chars / cap : 0.9f;
        List<Float> aspects = new ArrayList<>();
        for (int[] st : glyphs) {
            int gh = st[3] - st[1] + 1;
            if (st[4] >= 6 && gh >= cap * 0.75f && gh <= cap * 1.15f) aspects.add((st[2] - st[0] + 1f) / gh);
        }
        java.util.Collections.sort(aspects);
        float narrow = aspects.isEmpty() ? 1f : aspects.get(aspects.size() / 4);
        return new float[]{width, weight, lean, cap, caps ? 1 : 0, narrow, aspects.size(), rows};
    }

    private static final String[] CANDIDATES = {"lettering-tr", "lettering-tr-italic", "bigshoulders-bold",
            "oranienbaum", "anton", "barlowcondensed-semibold", "notosans"};

    static float[] sample(Typeface face, String source, int cap, int rows) {
        String text = source.replace('\n', ' ').replaceAll("\\s+", " ").trim();
        if (text.isEmpty() || cap < 4) return null;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(face);
        p.setTextSize(100);
        Rect hb = new Rect();
        p.getTextBounds("H", 0, 1, hb);
        if (hb.height() <= 0) return null;
        float size = cap * 100f / hb.height();
        p.setTextSize(size);
        String[] words = text.split(" ");
        List<String> lines = new ArrayList<>();
        float per = (float) text.length() / Math.max(1, rows);
        StringBuilder cur = new StringBuilder();
        int used = 0;
        for (String wd : words) {
            String t = cur.length() == 0 ? wd : cur + " " + wd;
            if (cur.length() > 0 && used + t.length() > per * (lines.size() + 1) + per * 0.3f) {
                lines.add(cur.toString());
                used += cur.length() + 1;
                cur = new StringBuilder(wd);
            } else cur = new StringBuilder(t);
        }
        lines.add(cur.toString());
        int lh = Math.round(size * 1.15f);
        float widest = 0;
        for (String l : lines) widest = Math.max(widest, p.measureText(l));
        int bw = Math.round(widest) + 20;
        int bh = lh * lines.size() + 20;
        if ((long) bw * bh > 4_000_000L) return null;
        Bitmap bm = Bitmap.createBitmap(bw, bh, Bitmap.Config.ALPHA_8);
        Canvas c = new Canvas(bm);
        for (int i = 0; i < lines.size(); i++) c.drawText(lines.get(i), (bw - p.measureText(lines.get(i))) / 2f, 10 - p.getFontMetrics().ascent + i * lh, p);
        byte[] a = new byte[bw * bh];
        bm.copyPixelsToBuffer(java.nio.ByteBuffer.wrap(a));
        bm.recycle();
        boolean[] m = new boolean[bw * bh];
        for (int i = 0; i < m.length; i++) m[i] = (a[i] & 0xFF) >= 128;
        int[] lab = new int[m.length];
        int n = label8(m, bw, bh, lab, 3);
        int[][] bb = new int[n + 1][];
        for (int i = 0; i < m.length; i++) {
            int l = lab[i];
            if (l <= 0) continue;
            int x = i % bw;
            int y = i / bw;
            if (bb[l] == null) bb[l] = new int[]{x, y, x, y, 0};
            int[] q = bb[l];
            q[0] = Math.min(q[0], x);
            q[1] = Math.min(q[1], y);
            q[2] = Math.max(q[2], x);
            q[3] = Math.max(q[3], y);
            q[4]++;
        }
        List<int[]> gs = new ArrayList<>();
        for (int l = 1; l <= n; l++) if (bb[l] != null) gs.add(bb[l]);
        return features(m, bw, bh, gs, source);
    }

    static int match(float[] ft, String source) {
        Typeface[] fs = faces;
        if (fs == null || ft == null) return -1;
        int letters = 0;
        for (int i = 0; i < source.length(); i++) {
            char ch = source.charAt(i);
            if (!Character.isLetter(ch)) continue;
            if (ch > 0x24F) return -1;
            letters++;
        }
        if (letters < 4) return -1;
        if (ft[2] > 3.5f) {
            if (Trace.active()) Trace.log("  font match: italic (slant %.1f°): %s", ft[2], Trace.q(source));
            return WILD_LAST;
        }
        int cap = Math.round(ft[3]);
        int rows = Math.max(1, Math.round(ft[7]));
        int best = -1;
        float bestD = Float.MAX_VALUE;
        float home = Float.MAX_VALUE;
        for (String name : CANDIDATES) {
            int f = Arrays.asList(FONTS).indexOf(name);
            if (f < 0 || f >= fs.length || fs[f] == null) continue;
            if (name.equals("notosans") && ft[4] > 0) continue;
            if (name.equals("oranienbaum") && !strip) continue;
            float[] s;
            try {
                s = sample(fs[f], source, cap, rows);
            } catch (RuntimeException | OutOfMemoryError e) {
                s = null;
            }
            if (s == null || s[0] <= 0 || ft[0] <= 0) continue;
            float d = (float) (Math.abs(Math.log(ft[0] / s[0])) / 0.08 + Math.abs(ft[1] - s[1]) / 0.02 + Math.abs(ft[2] - s[2]) / 3 + Math.abs(ft[5] - s[5]) / 0.2);
            if (f == 0) home = d;
            if (d < bestD) {
                bestD = d;
                best = f;
            }
        }
        if (best > 0 && home - bestD < 1f) best = 0;
        if (Trace.active() && best >= 0) Trace.log("  font match: %s (diff %.2f, home %.2f): %s", FONTS[best], bestD, home, Trace.q(source));
        return best;
    }

    private static int[] style(boolean[] keep, int w, int h, List<int[]> glyphs, String source) {
        return style(keep, null, w, h, glyphs, source);
    }

    private static boolean narrow(int f) {
        if (f < 0 || f >= FONTS.length) return false;
        String n = FONTS[f];
        return n.equals("anton") || n.equals("barlowcondensed-semibold") || n.equals("bigshoulders-bold");
    }

    static boolean latin(String source) {
        int letters = 0;
        for (int i = 0; i < source.length(); i++) {
            char ch = source.charAt(i);
            if (!Character.isLetter(ch)) continue;
            if (ch > 0x24F) return false;
            letters++;
        }
        return letters > 0;
    }

    private static int[] style(boolean[] keep, boolean[] ink, int w, int h, List<int[]> glyphs, String source) {
        if (!latin(source)) return new int[]{0, 0, 0, 0};
        float[] ft = features(keep, ink, w, h, glyphs, source);
        if (ft == null) return new int[]{0, 0, 0, 0};
        int m = match(ft, source);
        if (m >= 0) {
            boolean caps = ft[4] > 0;
            boolean slant = m == WILD_LAST;
            int plain = m == ANTON ? Arrays.asList(FONTS).indexOf("bigshoulders-bold") : m;
            if (plain < 0 || plain >= faceCount()) plain = 0;
            return new int[]{m, plain, m == 0 && caps && ft[2] <= 3.5f && ft[1] >= 0.14f ? 1 : 0, slant ? 1 : 0, 1};
        }
        if (ft[2] > 3.5f) {
            if (Trace.active()) Trace.log("  font: italic (slant %.1f°): %s", ft[2], Trace.q(source));
            return new int[]{WILD_LAST, WILD_LAST, 0, 1};
        }
        float width = ft[0];
        float weight = ft[1];
        float lean = ft[2];
        float cap = ft[3];
        boolean caps = ft[4] > 0;
        int n = Math.min(STATS.length, faceCount());
        int best = 0;
        float bestD = Float.MAX_VALUE;
        int plain = 0;
        float plainD = Float.MAX_VALUE;
        float homeD = Float.MAX_VALUE;
        for (int f = 0; f < n; f++) {
            if (f == ANTON && !caps || f == 2 || f == 3) continue;
            float[] st = STATS[f];
            float fw = caps ? st[0] : st[2];
            float fwt = caps ? st[1] : st[3];
            float d = Math.abs(width - fw) / 0.08f + Math.abs(weight - fwt) / (cap < 18 ? 0.08f : 0.025f) + Math.abs(lean - st[4]) / 4f;
            if ((lean > 3.5f) != (st[4] > 3.5f)) d += 2f;
            if (f > 3) d += 0.4f;
            if (f == 0) homeD = d;
            if (d < bestD) {
                bestD = d;
                best = f;
            }
            if (f != ANTON && d < plainD) {
                plainD = d;
                plain = f;
            }
        }
        float stay = 2.2f;
        if (best != 0 && homeD - bestD < stay) best = 0;
        if (plain != 0 && homeD - plainD < stay) plain = 0;
        return new int[]{best, plain, caps && lean <= 3.5f && weight >= 0.14f ? 1 : 0, 0};
    }

    private static float lean(float[] m, int w, int h) {
        float[] k = new float[5];
        float ks = 0;
        for (int i = 0; i < 5; i++) {
            k[i] = (float) Math.exp(-((i - 2) * (i - 2)) / (2 * 1.2 * 1.2));
            ks += k[i];
        }
        for (int i = 0; i < 5; i++) k[i] /= ks;
        float[] t = new float[w * h];
        float[] b = new float[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            float v = 0;
            for (int i = -2; i <= 2; i++) v += k[i + 2] * m[y * w + Math.max(0, Math.min(w - 1, x + i))];
            t[y * w + x] = v;
        }
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            float v = 0;
            for (int i = -2; i <= 2; i++) v += k[i + 2] * t[Math.max(0, Math.min(h - 1, y + i)) * w + x];
            b[y * w + x] = v;
        }
        List<float[]> sel = new ArrayList<>();
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                float gx = (b[(y - 1) * w + x + 1] + 2 * b[y * w + x + 1] + b[(y + 1) * w + x + 1]) - (b[(y - 1) * w + x - 1] + 2 * b[y * w + x - 1] + b[(y + 1) * w + x - 1]);
                float gy = (b[(y + 1) * w + x - 1] + 2 * b[(y + 1) * w + x] + b[(y + 1) * w + x + 1]) - (b[(y - 1) * w + x - 1] + 2 * b[(y - 1) * w + x] + b[(y - 1) * w + x + 1]);
                float mag = (float) Math.hypot(gx, gy);
                if (mag > 0.25f && Math.abs(gx) > 2.2f * Math.abs(gy)) sel.add(new float[]{(float) Math.toDegrees(Math.atan(gy / gx)), mag});
            }
        }
        if (sel.size() < 30) return 0;
        sel.sort((p, q) -> Float.compare(p[0], q[0]));
        float total = 0;
        for (float[] v : sel) total += v[1];
        float acc = 0;
        for (float[] v : sel) {
            acc += v[1];
            if (acc >= total / 2) return v[0];
        }
        return sel.get(sel.size() - 1)[0];
    }

    private static int label8(boolean[] m, int w, int h, int[] lab, int minSize) {
        Arrays.fill(lab, 0);
        int[] queue = new int[m.length];
        int count = 0;
        for (int s = 0; s < m.length; s++) {
            if (!m[s] || lab[s] != 0) continue;
            int id = ++count;
            int head = 0;
            int tail = 0;
            queue[tail++] = s;
            lab[s] = id;
            while (head < tail) {
                int i = queue[head++];
                int x = i % w;
                int y = i / w;
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int nx = x + dx;
                    int ny = y + dy;
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                    int q = ny * w + nx;
                    if (m[q] && lab[q] == 0) {
                        lab[q] = id;
                        queue[tail++] = q;
                    }
                }
            }
            if (tail < minSize) {
                for (int k = 0; k < tail; k++) lab[queue[k]] = -1;
                count--;
            }
        }
        int[] remap = new int[m.length + 2];
        int next = 0;
        for (int i = 0; i < m.length; i++) {
            if (lab[i] <= 0) {
                lab[i] = 0;
                continue;
            }
            if (remap[lab[i]] == 0) remap[lab[i]] = ++next;
            lab[i] = remap[lab[i]];
        }
        return next;
    }

    private static void expand(int[] lab, boolean[] area, int w, int h) {
        int[] queue = new int[lab.length];
        int tail = 0;
        for (int i = 0; i < lab.length; i++) {
            if (!area[i]) lab[i] = 0;
            else if (lab[i] > 0) queue[tail++] = i;
        }
        int head = 0;
        while (head < tail) {
            int i = queue[head++];
            int x = i % w;
            int y = i / w;
            for (int k = 0; k < 4; k++) {
                if (k == 0 && x == 0 || k == 1 && x == w - 1 || k == 2 && y == 0 || k == 3 && y == h - 1) continue;
                int q = k == 0 ? i - 1 : k == 1 ? i + 1 : k == 2 ? i - w : i + w;
                if (area[q] && lab[q] == 0) {
                    lab[q] = lab[i];
                    queue[tail++] = q;
                }
            }
        }
    }

    private static int labelAt(int[] lab, int w, int h, float x, float y) {
        int ix = Math.round(x);
        int iy = Math.round(y);
        if (ix < 0 || iy < 0 || ix >= w || iy >= h) return 0;
        return lab[iy * w + ix];
    }

    private static boolean oneColumn(Bubble b, Cell c, int[] lab, int w, int h) {
        List<Rect> rs = new ArrayList<>(c.piece.boxes);
        if (rs.size() < 2) return false;
        rs.sort((p, q) -> Integer.compare(p.top, q.top));
        List<Integer> gaps = new ArrayList<>();
        for (int i = 1; i < rs.size(); i++) gaps.add(rs.get(i).top - rs.get(i - 1).bottom);
        List<Integer> sorted = new ArrayList<>(gaps);
        java.util.Collections.sort(sorted);
        int usual = Math.max(2, sorted.get(sorted.size() / 2));
        for (int i = 1; i < rs.size(); i++) {
            Rect a = rs.get(i - 1);
            Rect z = rs.get(i);
            int la = labelAt(lab, w, h, a.exactCenterX() - b.ox, a.exactCenterY() - b.oy);
            int lz = labelAt(lab, w, h, z.exactCenterX() - b.ox, z.exactCenterY() - b.oy);
            if (la <= 0 || lz <= 0 || la == lz) continue;
            int shared = Math.min(a.right, z.right) - Math.max(a.left, z.left);
            if (shared < Math.min(a.width(), z.width()) / 2) return false;
            if (gaps.get(i - 1) > usual * 1.8f + Math.min(a.height(), z.height()) * 0.3f) return false;
        }
        Trace.log("  lobes not split, text runs as one column: %s", Trace.q(c.piece.text));
        return true;
    }

    private static List<Cell> lobes(Bubble b, Cell c) {
        List<Cell> one = java.util.Collections.singletonList(c);
        int w = b.w;
        int h = b.h;
        int n = w * h;
        boolean byParts = c.piece.boxes.size() >= 2;
        if (!byParts && c.glyphs.size() < 6) return one;
        float[] d2 = dist2(c.area, false, w, h, true);
        float most = 0;
        for (float v : d2) if (v > most) most = v;
        float maxd = (float) Math.sqrt(most);
        if (maxd < 8) return one;
        int[] lab = new int[n];
        for (float f : new float[]{0.35f, 0.45f, 0.55f, 0.65f, 0.75f}) {
            float r2 = f * maxd * f * maxd;
            boolean[] core = new boolean[n];
            for (int i = 0; i < n; i++) core[i] = d2[i] > r2;
            int cnt = label8(core, w, h, lab, 12);
            if (cnt < 2) continue;
            int[] coreLab = lab.clone();
            expand(lab, c.area, w, h);
            List<Integer> chosen = new ArrayList<>();
            List<Float> shares = new ArrayList<>();
            if (byParts) {
                for (int i = 0; i < c.piece.boxes.size(); i++) {
                    Rect r = c.piece.boxes.get(i);
                    int l = labelAt(lab, w, h, r.exactCenterX() - b.ox, r.exactCenterY() - b.oy);
                    if (l <= 0) continue;
                    int at = chosen.indexOf(l);
                    if (at < 0) {
                        chosen.add(l);
                        shares.add((float) c.piece.lens.get(i));
                    } else shares.set(at, shares.get(at) + c.piece.lens.get(i));
                }
                if (chosen.size() < 2) continue;
                if (oneColumn(b, c, lab, w, h)) continue;
            } else {
                int[] per = new int[cnt + 1];
                int[] topY = new int[cnt + 1];
                int[] cx = new int[cnt + 1];
                Arrays.fill(topY, Integer.MAX_VALUE);
                for (int[] st : c.glyphs) {
                    int l = labelAt(lab, w, h, (st[0] + st[2]) / 2f, (st[1] + st[3]) / 2f);
                    if (l <= 0) continue;
                    per[l]++;
                    topY[l] = Math.min(topY[l], st[1]);
                    cx[l] += (st[0] + st[2]) / 2;
                }
                int total = c.glyphs.size();
                for (int l = 1; l <= cnt; l++) if (per[l] >= Math.max(3, total * 0.2f)) chosen.add(l);
                if (chosen.size() < 2) continue;
                float cap = Math.max(4, c.cap);
                chosen.sort((p, q) -> {
                    if (Math.abs(topY[p] - topY[q]) > cap * 2) return Integer.compare(topY[p], topY[q]);
                    return Float.compare((float) cx[q] / per[q], (float) cx[p] / per[p]);
                });
                for (int l : chosen) shares.add((float) per[l]);
            }
            for (int i = 0; i < n; i++) lab[i] = coreLab[i] > 0 && chosen.contains(coreLab[i]) ? coreLab[i] : 0;
            expand(lab, c.area, w, h);
            if (!byParts && mixed(c, lab, w, h, chosen)) continue;
            float[] sh = new float[shares.size()];
            for (int i = 0; i < sh.length; i++) sh[i] = shares.get(i);
            List<String> texts = split(c.text, sh);
            List<Cell> out = new ArrayList<>();
            for (int k = 0; k < chosen.size(); k++) {
                int l = chosen.get(k);
                String part = texts.get(k).trim();
                if (part.isEmpty()) continue;
                Cell sc = new Cell();
                sc.piece = c.piece;
                sc.text = part;
                sc.area = new boolean[n];
                for (int i = 0; i < n; i++) sc.area[i] = lab[i] == l;
                for (int[] st : c.glyphs) if (labelAt(lab, w, h, (st[0] + st[2]) / 2f, (st[1] + st[3]) / 2f) == l) sc.glyphs.add(st);
                measure(sc, b);
                if (sc.cap <= 0) sc.cap = c.cap;
                if (sc.pitch <= 0) sc.pitch = c.pitch;
                out.add(sc);
            }
            if (out.size() >= 2 && even(out)) return out;
        }
        if (byParts) return one;
        List<List<int[]>> groups = blocks(c.glyphs, Math.max(4, c.cap));
        float total = letters(c.glyphs).size();
        List<List<int[]>> big = new ArrayList<>();
        for (List<int[]> g : groups) if (g.size() >= Math.max(3, total * 0.2f)) big.add(g);
        if (big.size() < 2 || big.size() > 3) return one;
        float cap = Math.max(4, c.cap);
        List<int[]> boxes = new ArrayList<>();
        for (List<int[]> g : big) {
            int[] bb = {w, h, -1, -1, g.size()};
            for (int[] st : g) {
                bb[0] = Math.min(bb[0], st[0]);
                bb[1] = Math.min(bb[1], st[1]);
                bb[2] = Math.max(bb[2], st[2]);
                bb[3] = Math.max(bb[3], st[3]);
            }
            boxes.add(bb);
        }
        java.util.Collections.sort(boxes, (p, q) -> {
            if (Math.abs(p[1] - q[1]) > cap * 2 && (p[3] < q[1] || q[3] < p[1])) return Integer.compare(p[1], q[1]);
            return Integer.compare(q[0] + q[2], p[0] + p[2]);
        });
        float[] sh = new float[boxes.size()];
        for (int k = 0; k < sh.length; k++) sh[k] = boxes.get(k)[4];
        List<String> texts = split(c.text, sh);
        List<Cell> out = new ArrayList<>();
        for (int k = 0; k < boxes.size(); k++) {
            Cell sc = new Cell();
            sc.piece = c.piece;
            sc.text = texts.get(k).trim();
            sc.area = new boolean[n];
            out.add(sc);
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (!c.area[i]) continue;
                int best = 0;
                long bd = Long.MAX_VALUE;
                for (int k = 0; k < boxes.size(); k++) {
                    int[] bb = boxes.get(k);
                    long dx = Math.max(0, Math.max(bb[0] - x, x - bb[2]));
                    long dy = Math.max(0, Math.max(bb[1] - y, y - bb[3]));
                    long d = dx * dx + dy * dy;
                    if (d < bd) {
                        bd = d;
                        best = k;
                    }
                }
                out.get(best).area[i] = true;
            }
        }
        List<Cell> kept = new ArrayList<>();
        for (int k = 0; k < out.size(); k++) {
            Cell sc = out.get(k);
            if (sc.text.isEmpty()) continue;
            int[] bb = boxes.get(k);
            for (int[] st : c.glyphs) {
                float gx = (st[0] + st[2]) / 2f;
                float gy = (st[1] + st[3]) / 2f;
                int x = Math.round(gx);
                int y = Math.round(gy);
                if (x >= 0 && y >= 0 && x < w && y < h && sc.area[y * w + x]) sc.glyphs.add(st);
            }
            measure(sc, b);
            if (sc.cap <= 0) sc.cap = c.cap;
            if (sc.pitch <= 0) sc.pitch = c.pitch;
            kept.add(sc);
        }
        return kept.size() >= 2 && even(kept) ? kept : one;
    }

    private static boolean even(List<Cell> cells) {
        int all = 0;
        for (Cell c : cells) all += c.text.replaceAll("[^\\p{L}]", "").length();
        for (Cell c : cells) {
            String t = c.text.trim();
            if (t.split("\\s+").length < 2) return false;
            if (t.replaceAll("[^\\p{L}]", "").length() * 4 < all) return false;
        }
        for (int a = 0; a < cells.size(); a++) for (int b = a + 1; b < cells.size(); b++) {
            Rect p = extent(cells.get(a));
            Rect q = extent(cells.get(b));
            if (p == null || q == null) continue;
            int over = Math.min(p.bottom, q.bottom) - Math.max(p.top, q.top);
            if (over > Math.min(p.height(), q.height()) * 0.5f && Math.min(p.width(), q.width()) * 3 < Math.max(p.width(), q.width())) return false;
        }
        return true;
    }

    private static Rect extent(Cell c) {
        if (c.glyphs.isEmpty()) return null;
        Rect r = new Rect(Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE);
        for (int[] st : c.glyphs) r.union(st[0], st[1], st[2], st[3]);
        return r;
    }

    private static float letterHeight(List<int[]> glyphs) {
        List<int[]> hs = new ArrayList<>();
        long tot = 0;
        for (int[] st : glyphs) if (st[4] >= 6) {
            hs.add(new int[]{st[3] - st[1] + 1, st[4]});
            tot += st[4];
        }
        if (hs.isEmpty()) return 0;
        hs.sort((a, b) -> a[0] - b[0]);
        long acc = 0;
        for (int[] e : hs) {
            acc += e[1];
            if (acc * 2 >= tot) return e[0];
        }
        return hs.get(hs.size() - 1)[0];
    }

    private static List<int[]> letters(List<int[]> glyphs) {
        float lh = letterHeight(glyphs);
        List<int[]> out = new ArrayList<>();
        if (lh <= 0) return out;
        for (int[] st : glyphs) {
            int gw = st[2] - st[0] + 1;
            int gh = st[3] - st[1] + 1;
            if (st[4] < 6 || gh < lh * 0.5f || gh > lh * 1.4f) continue;
            if (st[4] < gw * gh * 0.12f || st.length > 6 && st[6] < st[4] * 0.3f) continue;
            out.add(st);
        }
        return out;
    }

    private static List<List<int[]>> blocks(List<int[]> all, float ignored) {
        List<int[]> glyphs = letters(all);
        return group(glyphs, Math.max(4, letterHeight(glyphs)));
    }

    private static int root(int[] parent, int i) {
        while (parent[i] != i) i = parent[i] = parent[parent[i]];
        return i;
    }

    private static boolean mixed(Cell c, int[] lab, int w, int h, List<Integer> chosen) {
        for (List<int[]> g : blocks(c.glyphs, Math.max(4, c.cap))) {
            Map<Integer, Integer> count = new HashMap<>();
            for (int[] st : g) {
                int l = labelAt(lab, w, h, (st[0] + st[2]) / 2f, (st[1] + st[3]) / 2f);
                if (chosen.contains(l)) count.merge(l, 1, Integer::sum);
            }
            int strong = 0;
            for (int v : count.values()) if (v >= 2) strong++;
            if (strong >= 2) return true;
        }
        List<int[]> lt = letters(c.glyphs);
        for (int l : chosen) {
            int k = 0;
            for (int[] st : lt) if (labelAt(lab, w, h, (st[0] + st[2]) / 2f, (st[1] + st[3]) / 2f) == l) k++;
            if (k < Math.max(3, lt.size() * 0.15f)) return true;
        }
        return false;
    }

    private static void look(Job j, int[] px, boolean[] mask, boolean[] other, boolean[] within, int w, int h, int bg) {
        int n = w * h;
        int[] lab = new int[n];
        int cnt = label8(mask, w, h, lab, 3);
        if (cnt == 0) return;
        int[] top = new int[cnt + 1];
        int[] bot = new int[cnt + 1];
        Arrays.fill(top, Integer.MAX_VALUE);
        Arrays.fill(bot, -1);
        int by0 = h, by1 = -1;
        for (int i = 0; i < n; i++) {
            int l = lab[i];
            if (l <= 0) continue;
            int y = i / w;
            top[l] = Math.min(top[l], y);
            bot[l] = Math.max(bot[l], y);
            by0 = Math.min(by0, y);
            by1 = Math.max(by1, y);
        }
        List<Integer> heights = new ArrayList<>();
        for (int l = 1; l <= cnt; l++) if (bot[l] >= 0) heights.add(bot[l] - top[l] + 1);
        if (heights.isEmpty()) return;
        float letter = median(heights);
        int[] contrast = new int[256];
        int marked = 0;
        for (int i = 0; i < n; i++) if (lab[i] > 0) {
            contrast[Math.min(255, Math.abs(luma(px[i]) - bg))]++;
            marked++;
        }
        int strong = Math.round(percentile(contrast, marked, 0.9f) * 0.6f);
        List<Integer> all = new ArrayList<>();
        List<Integer> lt = new ArrayList<>();
        List<Integer> lb = new ArrayList<>();
        List<Integer> kt = new ArrayList<>();
        List<Integer> kb = new ArrayList<>();
        for (int pass = 0; pass < 2 && all.size() < 30; pass++) {
            all.clear();
            lt.clear();
            lb.clear();
            kt.clear();
            kb.clear();
            for (int i = 0; i < n; i++) {
                int l = lab[i];
                if (l <= 0) continue;
                int x = i % w;
                int y = i / w;
                if (pass == 0 && (x == 0 || y == 0 || x == w - 1 || y == h - 1 || !mask[i - 1] || !mask[i + 1] || !mask[i - w] || !mask[i + w])) continue;
                int c = px[i];
                if (Math.abs(luma(c) - bg) < strong) continue;
                all.add(c);
                float hl = bot[l] - top[l];
                if (hl >= 6) {
                    float r = (y - top[l]) / hl;
                    if (r < 0.34f) lt.add(c);
                    else if (r > 0.66f) lb.add(c);
                }
                float hb = by1 - by0;
                if (hb >= letter * 1.6f) {
                    float r = (y - by0) / hb;
                    if (r < 0.25f) kt.add(c);
                    else if (r > 0.75f) kb.add(c);
                }
            }
        }
        if (all.size() < 12) return;
        int flat = medianColor(all);
        if (Math.abs(luma(flat) - bg) >= 70) {
            j.ink = flat;
            j.ink2 = flat;
            j.grad = 0;
            int dl = lt.size() >= 8 && lb.size() >= 8 ? colorDist(medianColor(lt), medianColor(lb)) : 0;
            int dk = kt.size() >= 8 && kb.size() >= 8 ? colorDist(medianColor(kt), medianColor(kb)) : 0;
            if (Math.max(dl, dk) >= 80) {
                boolean line = dl >= dk;
                j.ink = medianColor(line ? lt : kt);
                j.ink2 = medianColor(line ? lb : kb);
                j.grad = line ? 1 : 2;
            }
        }
        int far = 12;
        int[] dist = new int[n];
        Arrays.fill(dist, -1);
        int[] queue = new int[n];
        int qh = 0, qt = 0;
        for (int i = 0; i < n; i++) if (mask[i]) {
            dist[i] = 0;
            queue[qt++] = i;
        }
        while (qh < qt) {
            int i = queue[qh++];
            int d = dist[i];
            if (d >= far) continue;
            int x = i % w;
            int y = i / w;
            for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                int nx = x + dx;
                int ny = y + dy;
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                int m = ny * w + nx;
                if (dist[m] >= 0) continue;
                dist[m] = d + 1;
                queue[qt++] = m;
            }
        }
        List<List<Integer>> rings = new ArrayList<>();
        for (int d = 0; d <= far; d++) rings.add(new ArrayList<>());
        for (int i = 0; i < n; i++) {
            int d = dist[i];
            if (d <= 0 || other[i] || (within != null && !within[i])) continue;
            rings.get(d).add(px[i]);
        }
        List<Integer> back = new ArrayList<>();
        for (int d = 9; d <= far; d++) back.addAll(rings.get(d));
        if (back.size() < 20 || rings.get(2).size() < 20) return;
        int bgc = medianColor(back);
        int hc = medianColor(rings.get(2));
        int side = (luma(hc) - luma(bgc)) * (luma(j.ink) - luma(bgc));
        if (side >= 0 || Math.abs(luma(hc) - luma(bgc)) < 14 || Math.abs(luma(hc) - luma(j.ink)) < 70) {
            if (within != null) j.outline = false;
            return;
        }
        int width = 2;
        for (int d = 3; d <= 8; d++) {
            if (rings.get(d).size() < 10) break;
            int c = medianColor(rings.get(d));
            if (colorDist(c, hc) < colorDist(c, bgc)) width = d;
            else break;
        }
        j.outline = true;
        j.halo = hc;
        j.haloR = (width - 0.5f) / Math.max(4f, letter);
    }

    private static int lift(int c) {
        int r = c >> 16 & 0xFF;
        int g = c >> 8 & 0xFF;
        int b = c & 0xFF;
        int hi = Math.max(r, Math.max(g, b));
        int lo = Math.min(r, Math.min(g, b));
        if (hi - lo < 48) return 0xFFFFFFFF;
        float k = 255f / Math.max(1, hi);
        return 0xFF000000 | Math.min(255, (int) (r * k)) << 16 | Math.min(255, (int) (g * k)) << 8 | Math.min(255, (int) (b * k));
    }

    private static int medianColor(List<Integer> cs) {
        List<Integer> r = new ArrayList<>();
        List<Integer> g = new ArrayList<>();
        List<Integer> b = new ArrayList<>();
        for (int c : cs) {
            r.add(c >> 16 & 0xFF);
            g.add(c >> 8 & 0xFF);
            b.add(c & 0xFF);
        }
        return 0xFF000000 | median(r) << 16 | median(g) << 8 | median(b);
    }

    private static int colorDist(int a, int b) {
        int dr = (a >> 16 & 0xFF) - (b >> 16 & 0xFF);
        int dg = (a >> 8 & 0xFF) - (b >> 8 & 0xFF);
        int db = (a & 0xFF) - (b & 0xFF);
        return (int) Math.sqrt(dr * dr + dg * dg + db * db);
    }

    private static int inkColor(Bubble b) {
        int[] hist = new int[256];
        int total = 0;
        for (int i = 0; i < b.g.length; i++) if (b.holes[i]) {
            hist[b.g[i]]++;
            total++;
        }
        if (total == 0) return 0xFF141414;
        int lim = percentile(hist, total, 0.3f) + 1;
        List<Integer> rs = new ArrayList<>();
        List<Integer> gs = new ArrayList<>();
        List<Integer> bs = new ArrayList<>();
        for (int i = 0; i < b.g.length; i++) if (b.holes[i] && b.g[i] < lim) {
            int c = b.px[i];
            rs.add(c >> 16 & 0xFF);
            gs.add(c >> 8 & 0xFF);
            bs.add(c & 0xFF);
        }
        if (rs.isEmpty()) return 0xFF141414;
        return 0xFF000000 | median(rs) << 16 | median(gs) << 8 | median(bs);
    }

    private static int median(List<Integer> v) {
        java.util.Collections.sort(v);
        return v.get(v.size() / 2);
    }

    private static void erase(Bubble b, boolean[] mask) {
        int w = b.w;
        int h = b.h;
        mask = fill(mask, w, h);
        int mx0 = w;
        int my0 = h;
        int mx1 = -1;
        int my1 = -1;
        int count = 0;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) if (mask[y * w + x]) {
            count++;
            if (x < mx0) mx0 = x;
            if (x > mx1) mx1 = x;
            if (y < my0) my0 = y;
            if (y > my1) my1 = y;
        }
        if (count == 0) return;
        int cx0 = Math.max(0, mx0 - 24);
        int cy0 = Math.max(0, my0 - 24);
        int cx1 = Math.min(w, mx1 + 25);
        int cy1 = Math.min(h, my1 + 25);
        int cw = cx1 - cx0;
        int ch = cy1 - cy0;
        int cn = cw * ch;
        float[] img = new float[cn * 3];
        float[] wt = new float[cn];
        boolean[] mk = new boolean[cn];
        for (int y = 0; y < ch; y++) for (int x = 0; x < cw; x++) mk[y * cw + x] = mask[(y + cy0) * w + x + cx0];
        for (int y = 0; y < ch; y++) {
            for (int x = 0; x < cw; x++) {
                int i = y * cw + x;
                int s = (y + cy0) * w + x + cx0;
                int c = b.px[s];
                img[i * 3] = c >> 16 & 0xFF;
                img[i * 3 + 1] = c >> 8 & 0xFF;
                img[i * 3 + 2] = c & 0xFF;
                boolean near = false;
                for (int dy = -2; dy <= 2 && !near; dy++) for (int dx = -2; dx <= 2; dx++) {
                    int nx = x + dx;
                    int ny = y + dy;
                    if (nx >= 0 && ny >= 0 && nx < cw && ny < ch && mk[ny * cw + nx]) {
                        near = true;
                        break;
                    }
                }
                wt[i] = b.filled[s] && !near ? 1f : 0f;
            }
        }
        int seen = 0;
        int light = 0;
        float lr = 0;
        float lg = 0;
        float lb = 0;
        for (int i = 0; i < cn; i++) if (wt[i] > 0) {
            seen++;
            float r = img[i * 3];
            float g = img[i * 3 + 1];
            float bl = img[i * 3 + 2];
            if (Math.min(r, Math.min(g, bl)) >= 215 && Math.max(r, Math.max(g, bl)) - Math.min(r, Math.min(g, bl)) <= 24) {
                light++;
                lr += r;
                lg += g;
                lb += bl;
            }
        }
        if (seen >= 50 && light >= seen * 0.92f) {
            int paper = 0xFF000000 | byteOf(lr / light) << 16 | byteOf(lg / light) << 8 | byteOf(lb / light);
            for (int y = 0; y < ch; y++) for (int x = 0; x < cw; x++) if (mk[y * cw + x]) b.px[(y + cy0) * w + x + cx0] = paper;
            return;
        }
        float[] fill = pushPull(img, wt, cw, ch);
        List<float[]> resid = new ArrayList<>();
        for (int i = 0; i < cn; i++) if (wt[i] > 0) {
            resid.add(new float[]{clip(img[i * 3] - fill[i * 3]), clip(img[i * 3 + 1] - fill[i * 3 + 1]), clip(img[i * 3 + 2] - fill[i * 3 + 2])});
        }
        Random rnd = new Random(1);
        for (int y = 0; y < ch; y++) {
            for (int x = 0; x < cw; x++) {
                int i = y * cw + x;
                if (!mk[i]) continue;
                float[] r = resid.isEmpty() ? new float[3] : resid.get(rnd.nextInt(resid.size()));
                int rr = byteOf(fill[i * 3] + r[0]);
                int gg = byteOf(fill[i * 3 + 1] + r[1]);
                int bb = byteOf(fill[i * 3 + 2] + r[2]);
                int s = (y + cy0) * w + x + cx0;
                b.px[s] = 0xFF000000 | rr << 16 | gg << 8 | bb;
            }
        }
    }

    private static float clip(float v) {
        return Math.max(-6f, Math.min(6f, v));
    }

    private static int byteOf(float v) {
        return Math.max(0, Math.min(255, Math.round(v)));
    }

    private static float[] pushPull(float[] img, float[] wt, int w, int h) {
        List<float[]> cs = new ArrayList<>();
        List<float[]> ws = new ArrayList<>();
        List<int[]> dims = new ArrayList<>();
        float[] cur = new float[img.length];
        for (int i = 0; i < wt.length; i++) for (int c = 0; c < 3; c++) cur[i * 3 + c] = img[i * 3 + c] * wt[i];
        float[] cw = wt.clone();
        int cwid = w;
        int chei = h;
        while (Math.min(cwid, chei) > 2) {
            cs.add(cur);
            ws.add(cw);
            dims.add(new int[]{cwid, chei});
            int nw = (cwid + 1) / 2;
            int nh = (chei + 1) / 2;
            float[] nc = new float[nw * nh * 3];
            float[] nwt = new float[nw * nh];
            for (int y = 0; y < nh; y++) {
                for (int x = 0; x < nw; x++) {
                    int cnt = 0;
                    float a0 = 0;
                    float a1 = 0;
                    float a2 = 0;
                    float aw = 0;
                    for (int dy = 0; dy < 2; dy++) for (int dx = 0; dx < 2; dx++) {
                        int sx = 2 * x + dx;
                        int sy = 2 * y + dy;
                        if (sx >= cwid || sy >= chei) continue;
                        int s = sy * cwid + sx;
                        a0 += cur[s * 3];
                        a1 += cur[s * 3 + 1];
                        a2 += cur[s * 3 + 2];
                        aw += cw[s];
                        cnt++;
                    }
                    int d = y * nw + x;
                    nc[d * 3] = a0 / cnt;
                    nc[d * 3 + 1] = a1 / cnt;
                    nc[d * 3 + 2] = a2 / cnt;
                    nwt[d] = aw / cnt;
                }
            }
            cur = nc;
            cw = nwt;
            cwid = nw;
            chei = nh;
        }
        float[] val = new float[cur.length];
        for (int i = 0; i < cw.length; i++) {
            float d = Math.max(cw[i], 1e-6f);
            for (int c = 0; c < 3; c++) val[i * 3 + c] = cur[i * 3 + c] / d;
        }
        int vw = cwid;
        int vh = chei;
        for (int l = cs.size() - 1; l >= 0; l--) {
            float[] c0 = cs.get(l);
            float[] w0 = ws.get(l);
            int lw = dims.get(l)[0];
            int lh = dims.get(l)[1];
            float[] up = resize(val, vw, vh, lw, lh);
            float[] nv = new float[lw * lh * 3];
            for (int i = 0; i < lw * lh; i++) {
                float wv = Math.min(1f, Math.max(0f, w0[i] * 4));
                float d = Math.max(w0[i], 1e-6f);
                for (int c = 0; c < 3; c++) nv[i * 3 + c] = c0[i * 3 + c] / d * wv + up[i * 3 + c] * (1 - wv);
            }
            val = nv;
            vw = lw;
            vh = lh;
        }
        return val;
    }

    private static float[] resize(float[] src, int sw, int sh, int dw, int dh) {
        float[] out = new float[dw * dh * 3];
        float fx = (float) sw / dw;
        float fy = (float) sh / dh;
        for (int y = 0; y < dh; y++) {
            float sy = Math.max(0, Math.min(sh - 1, (y + 0.5f) * fy - 0.5f));
            int y0 = (int) sy;
            int y1 = Math.min(sh - 1, y0 + 1);
            float ty = sy - y0;
            for (int x = 0; x < dw; x++) {
                float sx = Math.max(0, Math.min(sw - 1, (x + 0.5f) * fx - 0.5f));
                int x0 = (int) sx;
                int x1 = Math.min(sw - 1, x0 + 1);
                float tx = sx - x0;
                for (int c = 0; c < 3; c++) {
                    float a = src[(y0 * sw + x0) * 3 + c] * (1 - tx) + src[(y0 * sw + x1) * 3 + c] * tx;
                    float bb = src[(y1 * sw + x0) * 3 + c] * (1 - tx) + src[(y1 * sw + x1) * 3 + c] * tx;
                    out[(y * dw + x) * 3 + c] = a * (1 - ty) + bb * ty;
                }
            }
        }
        return out;
    }

    private static final class Tok {
        final String p;
        final boolean first;
        final boolean last;

        Tok(String p, boolean first, boolean last) {
            this.p = p;
            this.first = first;
            this.last = last;
        }
    }

    private static final class Lay {
        int size;
        List<String> lines;
        int top;
        float[] centers;
        int lh;
        float asc;
        float desc;
        double cost;
    }

    private static boolean caps(String text) {
        int up = 0;
        int al = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isLetter(c)) continue;
            al++;
            if (Character.isUpperCase(c)) up++;
        }
        return up > 0.7f * Math.max(1, al);
    }

    private static int letterCount(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (Character.isLetter(s.charAt(i))) n++;
        return n;
    }

    private static boolean vowel(char c) {
        return VOWELS.indexOf(c) >= 0;
    }

    private static List<String> syllables(String word) {
        List<String> out = new ArrayList<>();
        if (letterCount(word) < 8) {
            out.add(word);
            return out;
        }
        int last = 0;
        for (int i = 1; i < word.length() - 1; i++) {
            char c = word.charAt(i);
            char nx = word.charAt(i + 1);
            if (!Character.isLetter(c) || vowel(c) || !vowel(nx)) continue;
            boolean before = false;
            for (int k = 0; k < i; k++) if (vowel(word.charAt(k))) {
                before = true;
                break;
            }
            if (!before) continue;
            if (letterCount(word.substring(0, i)) < 2 || letterCount(word.substring(i)) < 3) continue;
            if (word.charAt(i - 1) == '-' || c == '-') continue;
            out.add(word.substring(last, i));
            last = i;
        }
        out.add(word.substring(last));
        return out;
    }

    private static List<Tok> tokens(String text, boolean hyphen) {
        List<Tok> out = new ArrayList<>();
        boolean caps = caps(text);
        for (String w : text.trim().split("\\s+")) {
            if (w.isEmpty()) continue;
            String core = w.replaceAll("^-+|-+$", "");
            boolean name = w.indexOf('\'') >= 0 || w.indexOf('’') >= 0 || core.indexOf('-') >= 0
                    || !caps && Character.isUpperCase(w.charAt(0)) && !out.isEmpty();
            List<String> parts;
            String[] joints = core.indexOf('-') > 0 ? w.split("(?<=\\p{L}-)(?=\\p{L})") : null;
            if (joints != null && joints.length > 1) parts = new ArrayList<>(Arrays.asList(joints));
            else if (hyphen && !name) parts = syllables(w);
            else {
                parts = new ArrayList<>();
                parts.add(w);
            }
            for (int k = 0; k < parts.size(); k++) out.add(new Tok(parts.get(k), k == 0, k == parts.size() - 1));
        }
        return out;
    }

    private static boolean joint(List<String> lines, int i, java.util.Set<String> joints) {
        String l = lines.get(i);
        return joints.contains(l.substring(l.lastIndexOf(' ') + 1));
    }

    private static final java.util.Set<String> HOLD_END = new java.util.HashSet<>(Arrays.asList(
            "bir", "bu", "şu", "o", "en", "çok", "daha", "hiç", "ve", "her", "tüm", "hem", "the", "a", "an", "to", "of"));
    private static final java.util.Set<String> HOLD_START = new java.util.HashSet<>(Arrays.asList(
            "de", "da", "te", "ta", "mi", "mı", "mu", "mü", "ki", "gibi", "için", "kadar", "ile", "değil"));
    private static final java.util.Locale TR = java.util.Locale.forLanguageTag("tr");

    private static String wordAt(List<Tok> toks, int end, boolean back) {
        StringBuilder b = new StringBuilder();
        if (back) {
            int k = end;
            while (k > 0 && !toks.get(k).first) k--;
            for (int q = k; q <= end; q++) b.append(toks.get(q).p);
        } else {
            for (int q = end; q < toks.size(); q++) {
                b.append(toks.get(q).p);
                if (toks.get(q).last) break;
            }
        }
        return b.toString();
    }

    private static double breakAfter(List<Tok> toks, int j) {
        String before = wordAt(toks, j - 1, true).trim();
        if (before.matches(".*[.!?…]$")) return 0;
        if (before.matches(".*[,;:—–]$")) return 0.02;
        String a = before.toLowerCase(TR).replaceAll("[^\\p{L}]", "");
        String n = wordAt(toks, j, false).toLowerCase(TR).replaceAll("[^\\p{L}]", "");
        if (HOLD_END.contains(a) || HOLD_START.contains(n)) return 0.3;
        return 0.1;
    }

    private static String lineText(List<Tok> toks, int i, int j) {
        StringBuilder s = new StringBuilder();
        for (int k = i; k < j; k++) {
            Tok t = toks.get(k);
            if (k > i && t.first) s.append(' ');
            s.append(t.p);
        }
        if (!toks.get(j - 1).last && !toks.get(j - 1).p.endsWith("-")) s.append('-');
        return s.toString();
    }

    private static Object[] wrap(List<Tok> toks, float[] widths, Paint paint, Map<Long, Float> cache) {
        int n = widths.length;
        int T = toks.size();
        double[][] best = new double[n + 1][T + 1];
        int[][] back = new int[n + 1][T + 1];
        for (double[] r : best) Arrays.fill(r, Double.MAX_VALUE);
        best[0][0] = 0;
        double[] pen = new double[T + 1];
        for (int j = 1; j < T; j++) pen[j] = toks.get(j - 1).last ? breakAfter(toks, j) : 1.2;
        for (int li = 0; li < n; li++) {
            float avail = widths[li];
            for (int i = 0; i <= T; i++) {
                if (best[li][i] == Double.MAX_VALUE) continue;
                for (int j = i + 1; j <= T; j++) {
                    long key = (long) i * 4096 + j;
                    Float used = cache.get(key);
                    if (used == null) {
                        used = textWidth(paint, lineText(toks, i, j));
                        cache.put(key, used);
                    }
                    if (used > avail) break;
                    double slack = 1 - used / avail;
                    double c = best[li][i] + slack * slack + pen[j];
                    if (c < best[li + 1][j]) {
                        best[li + 1][j] = c;
                        back[li + 1][j] = i;
                    }
                }
            }
        }
        if (best[n][T] == Double.MAX_VALUE) return null;
        String[] lines = new String[n];
        int j = T;
        for (int li = n; li > 0; li--) {
            int i = back[li][j];
            lines[li - 1] = lineText(toks, i, j);
            j = i;
        }
        return new Object[]{best[n][T], Arrays.asList(lines)};
    }

    private static int[] span(float[] dist, int w, int h, float m2, int y0, int y1, int cx) {
        if (y0 < 0 || y1 > h || y1 <= y0) return null;
        boolean[] ok = new boolean[w];
        Arrays.fill(ok, true);
        for (int y = y0; y < y1; y++) for (int x = 0; x < w; x++) if (dist[y * w + x] < m2) ok[x] = false;
        if (cx < 0 || cx >= w) return null;
        if (!ok[cx]) {
            int bestX = -1;
            for (int x = 0; x < w; x++) if (ok[x] && (bestX < 0 || Math.abs(x - cx) < Math.abs(bestX - cx))) bestX = x;
            if (bestX < 0) return null;
            cx = bestX;
        }
        int l = cx;
        while (l > 0 && ok[l - 1]) l--;
        int r = cx;
        while (r < w - 1 && ok[r + 1]) r++;
        return new int[]{l, r + 1};
    }

    @SuppressWarnings("unchecked")
    private static Lay fitAt(float[] dist, int w, int h, String text, Paint paint, int size, int cx, int cy, boolean hyphen, float pitch, float room, float air, float wide) {
        paint.setTextSize(size);
        Paint.FontMetrics fm = paint.getFontMetrics();
        String ink = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replaceAll("[\\p{M}\\s]+", "");
        Rect ib = new Rect();
        if (!ink.isEmpty()) paint.getTextBounds(ink, 0, ink.length(), ib);
        float asc = Math.min(-fm.ascent, Math.max(size * 0.5f, -ib.top));
        float desc = Math.min(fm.descent, Math.max(0f, ib.bottom));
        float full = -fm.ascent + fm.descent;
        int lh = (pitch > 0 ? Math.max(Math.round((asc + desc) * 1.18f), Math.round(pitch * size)) : Math.round(Math.min(full * 0.98f, (asc + desc) * 1.15f))) + 1;
        if (lh < 2) return null;
        float margin = Math.max(Math.max(2f, size * 0.12f + 1), Math.min(room * 0.85f, size * 0.8f));
        float m2 = margin * margin;
        List<Tok> toks = tokens(text, hyphen);
        if (toks.isEmpty()) return null;
        int longest = 0;
        for (String wd : text.trim().split("\\s+|(?<=\\p{L}-)(?=\\p{L})")) longest = Math.max(longest, wd.length());
        Map<Long, Float> cache = new HashMap<>();
        Lay best = null;
        int off = Math.max(0, Math.round((lh - asc - desc) / 2f));
        int inkH = Math.max(1, Math.round(asc + desc));
        float widest = 0;
        java.util.Set<String> joints = new java.util.HashSet<>();
        for (String wd : text.trim().split("\\s+|(?<=\\p{L}-)(?=\\p{L})")) {
            widest = Math.max(widest, textWidth(paint, wd));
            if (wd.length() > 1 && wd.endsWith("-") && Character.isLetter(wd.charAt(wd.length() - 2))) joints.add(wd);
        }
        float shape = Math.max(widest * 1.05f, Math.max((float) Math.sqrt(3.0 * textWidth(paint, text.trim()) * lh), wide));
        for (int pass = 0; pass < 2 && best == null; pass++)
        for (int n = 1; n < 16; n++) {
            int top = cy - Math.floorDiv(n * lh, 2);
            float[] widths = new float[n];
            float[] centers = new float[n];
            float[] sl = new float[n];
            float[] sr = new float[n];
            boolean ok = true;
            for (int k = 0; k < n; k++) {
                int[] sp = span(dist, w, h, m2, top + k * lh + off, top + k * lh + off + inkH, cx);
                if (sp == null) {
                    ok = false;
                    break;
                }
                widths[k] = pass == 0 ? Math.min(sp[1] - sp[0], shape) : sp[1] - sp[0];
                centers[k] = (sp[0] + sp[1]) / 2f;
                sl[k] = sp[0];
                sr[k] = sp[1];
            }
            int gap = Math.round(lh * air);
            if (ok && gap > 0) {
                int a0 = top + off;
                int b1 = top + (n - 1) * lh + off + inkH;
                if (span(dist, w, h, m2, a0 - gap, a0, cx) == null || span(dist, w, h, m2, b1, b1 + gap, cx) == null) ok = false;
            }
            if (!ok) {
                if (n > toks.size()) break;
                continue;
            }
            Object[] got = wrap(toks, widths, paint, cache);
            if (got == null) continue;
            List<String> lines = (List<String>) got[1];
            int hy = 0;
            boolean twice = false;
            for (int i = 0; i < lines.size(); i++) {
                boolean e = lines.get(i).endsWith("-") && !lines.get(i).endsWith("--") && !joint(lines, i, joints);
                if (e) hy++;
                if (e && i + 1 < lines.size() && lines.get(i + 1).endsWith("-") && !lines.get(i + 1).endsWith("--")) twice = true;
            }
            if (hy > (longest >= 15 ? 3 : longest >= 10 ? 2 : 1) || twice && longest < 12) continue;
            double cost = (double) got[0] + 0.15 * n;
            if (best == null || cost < best.cost) {
                best = new Lay();
                best.cost = cost;
                best.lines = lines;
                best.top = top;
                best.centers = align(lines, paint, sl, sr, centers, cx);
                best.lh = lh;
            }
        }
        if (best == null) return null;
        best.size = size;
        best.asc = asc;
        best.desc = desc;
        return best;
    }

    private static float[] align(List<String> lines, Paint paint, float[] sl, float[] sr, float[] centers, int cx) {
        int n = Math.min(lines.size(), centers.length);
        float[] lo = new float[n];
        float[] hi = new float[n];
        float a = -INF;
        float z = INF;
        for (int k = 0; k < n; k++) {
            float half = textWidth(paint, lines.get(k)) / 2f;
            lo[k] = sl[k] + half;
            hi[k] = sr[k] - half;
            if (lo[k] > hi[k]) lo[k] = hi[k] = centers[k];
            a = Math.max(a, lo[k]);
            z = Math.min(z, hi[k]);
        }
        float c;
        if (a <= z) c = Math.max(a, Math.min(z, cx));
        else {
            float[] mid = new float[n];
            for (int k = 0; k < n; k++) mid[k] = (lo[k] + hi[k]) / 2f;
            Arrays.sort(mid);
            c = n == 0 ? cx : mid[n / 2];
        }
        float[] out = centers.clone();
        for (int k = 0; k < n; k++) out[k] = Math.max(lo[k], Math.min(hi[k], c));
        return out;
    }

    private static Lay layout(Bubble b, Cell j, String text, Paint paint, int topSize, int lowSize, float pitch) {
        if (text.trim().isEmpty()) return null;
        int w = b.w;
        int h = b.h;
        float[] dist = dist2(j.area, false, w, h, true);
        long sx = 0;
        long sy = 0;
        int cnt = 0;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) if (j.area[y * w + x]) {
            sx += x;
            sy += y;
            cnt++;
        }
        if (cnt == 0) return null;
        float room = INF;
        for (int[] g : j.glyphs) {
            int gx0 = Math.max(0, Math.min(w - 1, g[0]));
            int gy0 = Math.max(0, Math.min(h - 1, g[1]));
            int gx1 = Math.max(0, Math.min(w - 1, g[2]));
            int gy1 = Math.max(0, Math.min(h - 1, g[3]));
            int mx = (gx0 + gx1) / 2;
            int my = (gy0 + gy1) / 2;
            int[] xs = {gx0, mx, gx1};
            int[] ys = {gy0, my, gy1};
            for (int yy : ys) for (int xx : xs) room = Math.min(room, dist[yy * w + xx]);
        }
        room = room >= INF ? 0 : (float) Math.sqrt(room);
        int cx = Math.round((j.tx0 + j.tx1) / 2f * 0.5f + (float) sx / cnt * 0.5f);
        int cy = Math.round((j.ty0 + j.ty1) / 2f * 0.5f + (float) sy / cnt * 0.5f);
        int ty = Math.max(0, Math.min(h - 1, Math.round((j.ty0 + j.ty1) / 2f)));
        int reach = Math.max(1, (j.tx1 - j.tx0) / 4);
        List<Float> mids = new ArrayList<>();
        for (int x = cx - reach; x <= cx + reach; x += Math.max(1, reach / 4)) {
            if (x < 0 || x >= w || !j.area[ty * w + x]) continue;
            int a = ty;
            int z = ty;
            while (a > 0 && j.area[(a - 1) * w + x]) a--;
            while (z < h - 1 && j.area[(z + 1) * w + x]) z++;
            mids.add((a + z) / 2f);
        }
        if (!mids.isEmpty()) {
            java.util.Collections.sort(mids);
            cy = Math.round(mids.get(mids.size() / 2));
        }
        int oy = Math.round((j.ty0 + j.ty1) / 2f);
        if (j.ty1 - j.ty0 > 10 && oy >= 0 && oy < h && cx >= 0 && cx < w && j.area[oy * w + cx]) cy = oy;
        Lay got = fitBoth(dist, w, h, text, paint, topSize, lowSize, cx, cy, pitch, room, j.tx1 - j.tx0);
        if (!(room <= 0 || got != null && got.size >= topSize * 0.9f)) {
            Lay wider = fitBoth(dist, w, h, text, paint, topSize, lowSize, cx, cy, pitch, room * 0.5f, j.tx1 - j.tx0);
            if (wider != null && (got == null || wider.size >= got.size * 1.08f)) got = wider;
        }
        if (got != null) {
            int a0 = h;
            int z0 = -1;
            if (cx >= 0 && cx < w) for (int y = 0; y < h; y++) if (j.area[y * w + cx]) {
                a0 = Math.min(a0, y);
                z0 = y;
            }
            float inkTop = got.top + Math.round((got.lh - got.asc - got.desc) / 2f);
            float inkBot = got.top + (got.lines.size() - 1) * got.lh + Math.round((got.lh - got.asc - got.desc) / 2f) + got.asc + got.desc;
            Trace.log("  center y: text %.0f-%.0f (mid %.0f), area %d-%d (mid %d), original %d-%d, chosen %d, %d lines: %s", inkTop, inkBot, (inkTop + inkBot) / 2f, a0, z0, (a0 + z0) / 2, j.ty0, j.ty1, cy, got.lines.size(), Trace.q(text));
        }
        return got;
    }

    private static final float AIR = 0.35f;

    private static Lay fitRange(float[] dist, int w, int h, String text, Paint paint, int topSize, int lowSize, int cx, int cy, boolean hyphen, float pitch, float room, float wide) {
        Lay got = fitRange(dist, w, h, text, paint, topSize, lowSize, cx, cy, hyphen, pitch, room, AIR, wide);
        return got != null ? got : fitRange(dist, w, h, text, paint, topSize, lowSize, cx, cy, hyphen, pitch, room, 0f, wide);
    }

    private static Lay fitRange(float[] dist, int w, int h, String text, Paint paint, int topSize, int lowSize, int cx, int cy, boolean hyphen, float pitch, float room, float air, float wide) {
        if (lowSize > topSize) return null;
        Lay got = fitAt(dist, w, h, text, paint, topSize, cx, cy, hyphen, pitch, room, air, wide);
        if (got != null || lowSize == topSize) return got;
        got = fitAt(dist, w, h, text, paint, lowSize, cx, cy, hyphen, pitch, room, air, wide);
        if (got == null) return null;
        int lo = lowSize;
        int hi = topSize;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            Lay t = fitAt(dist, w, h, text, paint, mid, cx, cy, hyphen, pitch, room, air, wide);
            if (t != null) {
                lo = mid;
                got = t;
            } else hi = mid;
        }
        paint.setTextSize(lo);
        return got;
    }

    private static Lay fitBoth(float[] dist, int w, int h, String text, Paint paint, int topSize, int lowSize, int cx, int cy, float pitch, float room, float wide) {
        Lay plain = fitRange(dist, w, h, text, paint, topSize, lowSize, cx, cy, false, pitch, room, wide);
        if (plain != null && (plain.size >= topSize * 0.85f || !text.trim().contains(" "))) return plain;
        Lay hy = fitRange(dist, w, h, text, paint, topSize, lowSize, cx, cy, true, pitch, room, wide);
        if (hy != null && (plain == null || hy.size > plain.size * 1.18f)) return hy;
        return plain != null ? plain : hy;
    }

    private static int symbol(int cp) {
        switch (cp) {
            case 0x2665: case 0x2764: case 0x1F495: case 0x1F496: case 0x1F497: case 0x1F493: case 0x1F49E: case 0x1F498:
                return 1;
            case 0x2661: case 0x1F90D:
                return 2;
            case 0x2605: case 0x2B50: case 0x1F31F:
                return 3;
            case 0x2606:
                return 4;
            case 0x266A: case 0x266B: case 0x1F3B5: case 0x1F3B6:
                return 5;
            default:
                return 0;
        }
    }

    private static float symbolWidth(int kind, float size) {
        return kind == 5 ? size * 0.62f : size * 0.86f;
    }

    static float textWidth(Paint paint, String s) {
        float w = 0;
        int run = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            int n = Character.charCount(cp);
            int kind = symbol(cp);
            if (kind > 0 || cp == 0xFE0F) {
                if (i > run) w += paint.measureText(s.substring(run, i));
                if (kind > 0) w += symbolWidth(kind, paint.getTextSize());
                run = i + n;
            }
            i += n;
        }
        if (run < s.length()) w += paint.measureText(s.substring(run));
        return w;
    }

    private static void drawLine(Canvas c, String s, float x, float y, Paint paint) {
        int run = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            int n = Character.charCount(cp);
            int kind = symbol(cp);
            if (kind > 0 || cp == 0xFE0F) {
                if (i > run) {
                    String part = s.substring(run, i);
                    c.drawText(part, x, y, paint);
                    x += paint.measureText(part);
                }
                if (kind > 0) {
                    float size = paint.getTextSize();
                    drawSymbol(c, kind, x + size * 0.06f, y, size, paint);
                    x += symbolWidth(kind, size);
                }
                run = i + n;
            }
            i += n;
        }
        if (run < s.length()) c.drawText(s.substring(run), x, y, paint);
    }

    private static void drawSymbol(Canvas c, int kind, float x, float base, float size, Paint paint) {
        boolean outlined = paint.getStyle() == Paint.Style.STROKE;
        Path p = new Path();
        float w = size * 0.74f;
        float top = base - size * 0.7f;
        float h = size * 0.7f;
        if (kind <= 2) {
            float cx = x + w * 0.52f;
            p.moveTo(cx, base);
            p.cubicTo(cx - w * 0.14f, base - h * 0.16f, x - w * 0.04f, base - h * 0.42f, x + w * 0.03f, top + h * 0.3f);
            p.cubicTo(x + w * 0.08f, top + h * 0.02f, cx - w * 0.16f, top - h * 0.06f, cx + w * 0.01f, top + h * 0.22f);
            p.cubicTo(cx + w * 0.17f, top - h * 0.08f, x + w * 1.04f, top + h * 0.01f, x + w * 0.98f, top + h * 0.33f);
            p.cubicTo(x + w * 0.94f, base - h * 0.38f, cx + w * 0.12f, base - h * 0.18f, cx, base);
            p.close();
        } else if (kind <= 4) {
            float cx = x + w / 2f;
            float cy = top + h * 0.55f;
            float r1 = h * 0.58f;
            float r2 = r1 * 0.45f;
            float[] wob = {1f, 0.94f, 1.05f, 0.97f, 1.02f};
            for (int k = 0; k < 10; k++) {
                double a = -Math.PI / 2 + k * Math.PI / 5;
                float r = (k % 2 == 0 ? r1 * wob[k / 2] : r2);
                float px = cx + (float) Math.cos(a) * r;
                float py = cy + (float) Math.sin(a) * r;
                if (k == 0) p.moveTo(px, py);
                else p.lineTo(px, py);
            }
            p.close();
        } else {
            float hx = x + size * 0.18f;
            float hy = base - size * 0.1f;
            float rx = size * 0.16f;
            float ry = size * 0.11f;
            p.moveTo(hx - rx, hy + ry * 0.2f);
            p.cubicTo(hx - rx, hy - ry * 1.3f, hx + rx * 1.2f, hy - ry * 1.4f, hx + rx, hy - ry * 0.1f);
            p.cubicTo(hx + rx * 0.9f, hy + ry * 1.2f, hx - rx * 1.1f, hy + ry * 1.5f, hx - rx, hy + ry * 0.2f);
            p.close();
            Paint.Style old = paint.getStyle();
            float oldW = paint.getStrokeWidth();
            if (!outlined) paint.setStyle(Paint.Style.FILL);
            c.drawPath(p, paint);
            Path stem = new Path();
            float sx = hx + rx * 0.92f;
            stem.moveTo(sx, hy - ry * 0.2f);
            stem.lineTo(sx + size * 0.01f, top - size * 0.02f);
            stem.cubicTo(sx + size * 0.12f, top + size * 0.08f, sx + size * 0.26f, top + size * 0.12f, sx + size * 0.2f, top + size * 0.34f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(outlined ? oldW + size * 0.07f : Math.max(1.2f, size * 0.07f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            c.drawPath(stem, paint);
            paint.setStyle(old);
            paint.setStrokeWidth(oldW);
            return;
        }
        boolean hollow = kind == 2 || kind == 4;
        if (outlined) {
            c.drawPath(p, paint);
            return;
        }
        paint.setStyle(hollow ? Paint.Style.STROKE : Paint.Style.FILL);
        if (hollow) {
            paint.setStrokeWidth(Math.max(1.2f, size * 0.075f));
            paint.setStrokeJoin(Paint.Join.ROUND);
        }
        c.drawPath(p, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private static byte[] render(Job j, Paint paint) {
        Bubble b = j.b;
        int[] px = b.px.clone();
        for (int i = 0; i < px.length; i++) if (!b.filled[i]) px[i] = 0;
        Bitmap bm = Bitmap.createBitmap(b.w, b.h, Bitmap.Config.ARGB_8888);
        try {
            bm.setPixels(px, 0, b.w, 0, 0, b.w, b.h);
            Canvas c = new Canvas(bm);
            for (int pass = j.outline ? 0 : 1; pass < 2; pass++) {
                paint.setColor(pass == 0 ? j.halo : j.ink);
                for (Cell cell : j.cells) {
                    Lay lay = cell.lay;
                    if (lay == null) continue;
                    paint.setTextSize(lay.size);
                    if (pass == 0) {
                        paint.setStyle(Paint.Style.STROKE);
                        float sw = j.haloR > 0 ? Math.max(1.5f, Math.min(lay.size * 0.3f, 2f * j.haloR * lay.size * 0.62f)) : Math.max(3f, lay.size * 0.22f);
                        paint.setStrokeWidth(sw);
                        paint.setStrokeJoin(Paint.Join.ROUND);
                    }
                    int lines = lay.lines.size();
                    float first = lay.top + (lay.lh - (lay.asc + lay.desc)) / 2f;
                    for (int k = 0; k < lines; k++) {
                        String line = lay.lines.get(k);
                        float lw = textWidth(paint, line);
                        float ty = lay.top + k * lay.lh + (lay.lh - (lay.asc + lay.desc)) / 2f;
                        if (pass == 1 && j.grad == 1) paint.setShader(new LinearGradient(0, ty + lay.asc * 0.25f, 0, ty + lay.asc, j.ink, j.ink2, Shader.TileMode.CLAMP));
                        else if (pass == 1 && j.grad == 2) paint.setShader(new LinearGradient(0, first + lay.asc * 0.25f, 0, first + (lines - 1) * lay.lh + lay.asc, j.ink, j.ink2, Shader.TileMode.CLAMP));
                        drawLine(c, line, lay.centers[k] - lw / 2f, ty + lay.asc, paint);
                        paint.setShader(null);
                    }
                    paint.setStyle(Paint.Style.FILL);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!bm.compress(Bitmap.CompressFormat.PNG, 100, out)) return null;
            return out.toByteArray();
        } finally {
            bm.recycle();
        }
    }
}
