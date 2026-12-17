package com.mancat.reader;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

public final class BubbleFinder {

    private static final int GRID = 260;
    private static final int TOLERANCE = 42;
    private static final int LIGHT = 150;

    private BubbleFinder() {
    }

    public static final class Region {
        public final Bitmap crop;
        final int x;
        final int y;
        public final boolean bubble;
        public Rect text;
        public String known;
        public float bottom;
        public float left;
        public float top;
        public float right;

        Region(Bitmap crop, int x, int y, boolean bubble) {
            this.crop = crop;
            this.x = x;
            this.y = y;
            this.bubble = bubble;
        }
    }

    static Region find(Tiles t, int px, int py) {
        Bitmap[] soft = new Bitmap[t.parts.size()];
        Rect bubble = bubble(t, soft, px, py);
        if (bubble != null) return new Region(crop(t, soft, bubble), px - bubble.left, py - bubble.top, true);
        int hw = Math.round(t.width * 0.45f);
        int hh = Math.round(t.width * 0.32f);
        Rect area = new Rect(Math.max(0, px - hw), Math.max(0, py - hh), Math.min(t.width, px + hw), Math.min(t.height, py + hh));
        if (area.width() < 8 || area.height() < 8) return null;
        return new Region(crop(t, soft, area), px - area.left, py - area.top, false);
    }

    private static Rect bubble(Tiles t, Bitmap[] soft, int px, int py) {
        int half = Math.round(t.width * 0.6f);
        int wx0 = Math.max(0, px - half);
        int wx1 = Math.min(t.width, px + half);
        int wy0 = Math.max(0, py - half);
        int wy1 = Math.min(t.height, py + half);
        int step = Math.max(1, Math.max(wx1 - wx0, wy1 - wy0) / GRID);
        int gw = (wx1 - wx0) / step;
        int gh = (wy1 - wy0) / step;
        if (gw < 8 || gh < 8) return null;
        int[] lum = pooled(t, soft, wx0, wy0, gw, gh, step);
        int sx = Math.min(gw - 1, (px - wx0) / step);
        int sy = Math.min(gh - 1, (py - wy0) / step);
        int r = Math.max(2, Math.round(t.width * 0.025f / step));
        int seed = -1;
        int best = -1;
        for (int y = Math.max(0, sy - r); y <= Math.min(gh - 1, sy + r); y++) {
            for (int x = Math.max(0, sx - r); x <= Math.min(gw - 1, sx + r); x++) {
                int v = lum[y * gw + x];
                if (v > best) {
                    best = v;
                    seed = y * gw + x;
                }
            }
        }
        if (seed < 0 || best < LIGHT) return null;
        boolean[] seen = new boolean[gw * gh];
        int[] queue = new int[gw * gh];
        int head = 0;
        int tail = 0;
        queue[tail++] = seed;
        seen[seed] = true;
        int minX = gw;
        int minY = gh;
        int maxX = -1;
        int maxY = -1;
        int limit = gw * gh / 2;
        while (head < tail) {
            int i = queue[head++];
            int x = i % gw;
            int y = i / gw;
            if (x < minX) minX = x;
            if (x > maxX) maxX = x;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
            if ((x == 0 && wx0 > 0) || (x == gw - 1 && wx1 < t.width) || (y == 0 && wy0 > 0) || (y == gh - 1 && wy1 < t.height)) return null;
            if (tail > limit) return null;
            for (int k = 0; k < 4; k++) {
                if (k == 0 && x == 0 || k == 1 && x == gw - 1 || k == 2 && y == 0 || k == 3 && y == gh - 1) continue;
                int n = k == 0 ? i - 1 : k == 1 ? i + 1 : k == 2 ? i - gw : i + gw;
                if (seen[n] || Math.abs(lum[n] - best) > TOLERANCE) continue;
                seen[n] = true;
                queue[tail++] = n;
            }
        }
        int bw = (maxX - minX + 1) * step;
        int bh = (maxY - minY + 1) * step;
        if (bw < t.width * 0.07f || bh < t.width * 0.04f || tail < 30) return null;
        int margin = Math.round(t.width * 0.01f);
        return new Rect(Math.max(0, wx0 + minX * step - margin), Math.max(0, wy0 + minY * step - margin),
                Math.min(t.width, wx0 + (maxX + 1) * step + margin), Math.min(t.height, wy0 + (maxY + 1) * step + margin));
    }

    private static Bitmap part(Tiles t, Bitmap[] soft, int i) {
        if (soft[i] == null) soft[i] = t.soft(i);
        return soft[i];
    }

    private static int[] pooled(Tiles t, Bitmap[] soft, int x0, int y0, int gw, int gh, int step) {
        int[] lum = new int[gw * gh];
        java.util.Arrays.fill(lum, 255);
        int w = gw * step;
        int[] row = new int[w];
        int at = 0;
        int pi = 0;
        for (int y = y0; y < y0 + gh * step; y++) {
            while (pi < t.parts.size() && y >= at + t.parts.get(pi).getHeight()) {
                at += t.parts.get(pi).getHeight();
                pi++;
            }
            if (pi >= t.parts.size()) break;
            Bitmap part = part(t, soft, pi);
            int rw = Math.min(w, part.getWidth() - x0);
            if (rw <= 0) break;
            part.getPixels(row, 0, w, x0, y - at, rw, 1);
            int base = (y - y0) / step * gw;
            for (int x = 0; x < rw; x++) {
                int g = base + x / step;
                if (g - base >= gw) break;
                int v = luma(row[x]);
                if (v < lum[g]) lum[g] = v;
            }
        }
        return lum;
    }

    static Bitmap crop(Tiles t, Bitmap[] soft, Rect box) {
        Bitmap out = Bitmap.createBitmap(box.width(), box.height(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(0xFFFFFFFF);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        int at = 0;
        for (int i = 0; i < t.parts.size(); i++) {
            Bitmap part = t.parts.get(i);
            int top = at;
            int bottom = at + part.getHeight();
            at = bottom;
            if (bottom <= box.top || top >= box.bottom) continue;
            int sy0 = Math.max(box.top, top) - top;
            int sy1 = Math.min(box.bottom, bottom) - top;
            part = part(t, soft, i);
            Rect src = new Rect(box.left, sy0, box.right, sy1);
            Rect dst = new Rect(0, sy0 + top - box.top, box.width(), sy1 + top - box.top);
            c.drawBitmap(part, src, dst, p);
        }
        return out;
    }

    static int column(java.util.List<java.util.List<Rect>> rows) {
        java.util.List<Rect> all = new java.util.ArrayList<>();
        for (java.util.List<Rect> r : rows) all.addAll(r);
        if (rows.size() < 3 || all.size() < 4) return -1;
        int[] hs = new int[all.size()];
        int lo = Integer.MAX_VALUE;
        int hi = Integer.MIN_VALUE;
        for (int i = 0; i < all.size(); i++) {
            Rect e = all.get(i);
            hs[i] = e.height();
            lo = Math.min(lo, e.left);
            hi = Math.max(hi, e.right);
        }
        java.util.Arrays.sort(hs);
        int h = Math.max(1, hs[hs.length / 2]);
        int t = Math.round(h * 0.2f);
        int best = 0;
        int from = -1;
        int to = -1;
        for (int x = lo + h; x <= hi - h; x++) {
            boolean free = true;
            for (Rect e : all) if (e.left < x - t && e.right > x + t) {
                free = false;
                break;
            }
            if (!free) continue;
            int left = 0;
            int right = 0;
            int lTop = Integer.MAX_VALUE, lBottom = Integer.MIN_VALUE, rTop = Integer.MAX_VALUE, rBottom = Integer.MIN_VALUE;
            for (java.util.List<Rect> row : rows) {
                boolean l = false;
                boolean r = false;
                for (Rect e : row) {
                    if (e.centerX() < x) {
                        l = true;
                        lTop = Math.min(lTop, e.top);
                        lBottom = Math.max(lBottom, e.bottom);
                    } else {
                        r = true;
                        rTop = Math.min(rTop, e.top);
                        rBottom = Math.max(rBottom, e.bottom);
                    }
                }
                if (l) left++;
                if (r) right++;
            }
            if (left < 2 || right < 2) continue;
            int shared = Math.min(lBottom, rBottom) - Math.max(lTop, rTop);
            if (shared < Math.min(lBottom - lTop, rBottom - rTop) / 2) continue;
            if (!centered(rows, x, true, h) && !centered(rows, x, false, h)) continue;
            int score = Math.min(left, right);
            if (score > best) {
                best = score;
                from = x;
                to = x;
            } else if (score == best && x == to + 1) {
                to = x;
            }
        }
        if (from < 0 || to - from < h * 1.2f) return -1;
        return (from + to) / 2;
    }

    static int gap(java.util.List<java.util.List<Rect>> rows, java.util.function.BiPredicate<Rect, Rect> wall) {
        java.util.List<Integer> hs = new java.util.ArrayList<>();
        for (java.util.List<Rect> r : rows) for (Rect e : r) hs.add(e.height());
        if (hs.size() < 2) return -1;
        java.util.Collections.sort(hs);
        int h = Math.max(1, hs.get(hs.size() / 2));
        int best = -1;
        int widest = 0;
        for (java.util.List<Rect> r : rows) {
            java.util.List<Rect> row = new java.util.ArrayList<>(r);
            row.sort((p, q) -> Integer.compare(p.left, q.left));
            for (int i = 1; i < row.size(); i++) {
                int g = row.get(i).left - row.get(i - 1).right;
                int ha = row.get(i - 1).height();
                int hb = row.get(i).height();
                boolean sized = Math.max(ha, hb) >= Math.min(ha, hb) * 1.6f && g >= Math.min(ha, hb) * 0.6f;
                if (g > widest && (g >= h * 1.5f || sized || g >= 3 && wall != null && wall.test(row.get(i - 1), row.get(i)))) {
                    widest = g;
                    best = (row.get(i).left + row.get(i - 1).right) / 2;
                }
            }
        }
        if (best < 0) return -1;
        for (java.util.List<Rect> r : rows) for (Rect e : r) if (e.left < best && e.right > best) return -1;
        return best;
    }

    private static boolean centered(java.util.List<java.util.List<Rect>> rows, int x, boolean left, int h) {
        int eLo = Integer.MAX_VALUE, eHi = Integer.MIN_VALUE, cLo = Integer.MAX_VALUE, cHi = Integer.MIN_VALUE;
        int n = 0;
        for (java.util.List<Rect> row : rows) {
            int a = Integer.MAX_VALUE;
            int b = Integer.MIN_VALUE;
            for (Rect e : row) if ((e.centerX() < x) == left) {
                a = Math.min(a, e.left);
                b = Math.max(b, e.right);
            }
            if (a > b) continue;
            n++;
            int edge = left ? b : a;
            int c = (a + b) / 2;
            eLo = Math.min(eLo, edge);
            eHi = Math.max(eHi, edge);
            cLo = Math.min(cLo, c);
            cHi = Math.max(cHi, c);
        }
        if (n < 2) return false;
        int edges = eHi - eLo;
        return edges >= h * 0.4f && (cHi - cLo) * 2 < edges;
    }

    private static int luma(int c) {
        return ((c >> 16 & 0xFF) * 299 + (c >> 8 & 0xFF) * 587 + (c & 0xFF) * 114) / 1000;
    }
}
