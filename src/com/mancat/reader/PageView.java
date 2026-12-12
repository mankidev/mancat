package com.mancat.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.Path;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;



public final class PageView extends View {

    private static final float PLACEHOLDER_ASPECT = 1.4f;

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF target = new RectF();
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Tiles tiles;
    private boolean failed;
    private int attempts;
    private float aspect = PLACEHOLDER_ASPECT;
    private String url;
    private boolean fit;
    private java.util.List<BubbleTranslator.Spot> spots;
    private final Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.text.TextPaint ink = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
    public static android.graphics.Typeface font;
    public static java.util.function.Consumer<PageView> shown;
    public static float veil = 1f;

    public Tiles tiles() {
        return tiles;
    }

    public void setSpots(java.util.List<BubbleTranslator.Spot> list) {
        if (spots == list) return;
        spots = list;
        laid = null;
        synchronized (patches) {
            for (Bitmap b : patches.values()) if (b != null) b.recycle();
            patches.clear();
        }
        int w = getWidth();
        if (list != null && tiles != null && !fit && w > 0) {
            final java.util.List<BubbleTranslator.Spot> ref = list;
            final float scale = (float) w / tiles.width;
            PRE.execute(() -> {
                java.util.List<Drawn> pre;
                try {
                    pre = lay(0, 0, scale);
                } catch (RuntimeException e) {
                    return;
                }
                for (BubbleTranslator.Spot sp : ref) {
                    for (byte[] png : sp.patches) {
                        if (patches.containsKey(png)) continue;
                        Bitmap bm = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.length);
                        patches.put(png, bm);
                    }
                }
                post(() -> {
                    if (spots != ref) return;
                    laid = pre;
                    laidFor = ref;
                    laidWidth = w;
                    laidScale = scale;
                    invalidate();
                });
            });
        }
        invalidate();
    }

    public BubbleTranslator.Spot spotAt(float vx, float vy, java.util.List<BubbleTranslator.Spot> done) {
        if (done == null || tiles == null || getWidth() == 0) return null;
        float[] m = mapping();
        int px = Math.round((vx - m[1]) / m[0]);
        int py = Math.round((vy - m[2]) / m[0]);
        int pad = Math.round(tiles.width * 0.02f);
        BubbleTranslator.Spot best = null;
        long bestD = Long.MAX_VALUE;
        for (BubbleTranslator.Spot sp : done) {
            if (sp.box == null) continue;
            long dx = Math.max(0, Math.max(sp.box.left - pad - px, px - sp.box.right - pad));
            long dy = Math.max(0, Math.max(sp.box.top - pad - py, py - sp.box.bottom - pad));
            if (dx > 0 || dy > 0) continue;
            long d = (long) (sp.box.centerX() - px) * (sp.box.centerX() - px) + (long) (sp.box.centerY() - py) * (sp.box.centerY() - py);
            if (d < bestD) {
                bestD = d;
                best = sp;
            }
        }
        return best;
    }

    public android.graphics.RectF viewRect(android.graphics.Rect box) {
        float[] m = mapping();
        return new android.graphics.RectF(m[1] + box.left * m[0], m[2] + box.top * m[0], m[1] + box.right * m[0], m[2] + box.bottom * m[0]);
    }

    public float viewBottom(android.graphics.Rect box) {
        float[] m = mapping();
        return m[2] + box.bottom * m[0];
    }

    private float[] mapping() {
        float scale = (float) getWidth() / tiles.width;
        float x0 = 0;
        float y0 = 0;
        if (fit) {
            scale = Math.min((float) getWidth() / tiles.width, (float) getHeight() / tiles.height);
            x0 = (getWidth() - tiles.width * scale) / 2f;
            y0 = (getHeight() - tiles.height * scale) / 2f;
        }
        return new float[]{scale, x0, y0};
    }

    public String sourceAt(float vx, float vy, java.util.List<BubbleTranslator.Spot> pre) {
        if (pre == null || tiles == null || getWidth() == 0) return null;
        float scale = (float) getWidth() / tiles.width;
        float x0 = 0;
        float y0 = 0;
        if (fit) {
            scale = Math.min((float) getWidth() / tiles.width, (float) getHeight() / tiles.height);
            x0 = (getWidth() - tiles.width * scale) / 2f;
            y0 = (getHeight() - tiles.height * scale) / 2f;
        }
        int px = Math.round((vx - x0) / scale);
        int py = Math.round((vy - y0) / scale);
        for (BubbleTranslator.Spot sp : pre) if (sp.box.contains(px, py)) return sp.source;
        return null;
    }

    public android.graphics.RectF sourceBox(float vx, float vy, java.util.List<BubbleTranslator.Spot> pre) {
        if (pre == null || tiles == null || getWidth() == 0) return null;
        float[] m = mapping();
        int px = Math.round((vx - m[1]) / m[0]);
        int py = Math.round((vy - m[2]) / m[0]);
        for (BubbleTranslator.Spot sp : pre) if (sp.box != null && sp.box.contains(px, py)) return viewRect(sp.box);
        return null;
    }

    public BubbleFinder.Region bubbleAt(float vx, float vy, java.util.List<BubbleTranslator.Spot> pre) {
        if (tiles == null || getWidth() == 0) return null;
        float scale = (float) getWidth() / tiles.width;
        float x0 = 0;
        float y0 = 0;
        if (fit) {
            scale = Math.min((float) getWidth() / tiles.width, (float) getHeight() / tiles.height);
            x0 = (getWidth() - tiles.width * scale) / 2f;
            y0 = (getHeight() - tiles.height * scale) / 2f;
        }
        int px = Math.round((vx - x0) / scale);
        int py = Math.round((vy - y0) / scale);
        if (px < 0 || py < 0 || px >= tiles.width || py >= tiles.height) return null;
        BubbleFinder.Region r = BubbleFinder.find(tiles, px, py);
        if (r != null && pre != null) r = narrow(r, px, py, pre);
        if (r != null) {
            r.bottom = y0 + (py - r.y + r.crop.getHeight()) * scale;
            r.top = y0 + (py - r.y) * scale;
            r.left = x0 + (px - r.x) * scale;
            r.right = r.left + r.crop.getWidth() * scale;
        }
        return r;
    }

    private BubbleFinder.Region narrow(BubbleFinder.Region r, int px, int py, java.util.List<BubbleTranslator.Spot> pre) {
        int ax = px - r.x;
        int ay = py - r.y;
        android.graphics.Rect area = new android.graphics.Rect(ax, ay, ax + r.crop.getWidth(), ay + r.crop.getHeight());
        java.util.List<BubbleTranslator.Spot> inside = new java.util.ArrayList<>();
        for (BubbleTranslator.Spot sp : pre) if (area.contains(sp.box.centerX(), sp.box.centerY())) inside.add(sp);
        if (inside.size() < 2) return r;
        BubbleTranslator.Spot pick = null;
        long best = Long.MAX_VALUE;
        for (BubbleTranslator.Spot sp : inside) {
            long dx = Math.max(0, Math.max(sp.box.left - px, px - sp.box.right));
            long dy = Math.max(0, Math.max(sp.box.top - py, py - sp.box.bottom));
            long d = dx * dx + dy * dy;
            if (d < best) {
                best = d;
                pick = sp;
            }
        }
        if (pick == null) return r;
        java.util.List<BubbleTranslator.Spot> group = new java.util.ArrayList<>();
        group.add(pick);
        android.graphics.Rect span = new android.graphics.Rect(pick.box);
        int reachPad = r.bubble ? Math.round(tiles.width * 0.15f) : Math.max(Math.round(tiles.width * 0.035f), Math.round(pick.box.height() * 1.2f));
        boolean grew = true;
        while (grew) {
            grew = false;
            android.graphics.Rect reach = new android.graphics.Rect(span.left - reachPad, span.top - reachPad, span.right + reachPad, span.bottom + reachPad);
            for (BubbleTranslator.Spot sp : inside) {
                if (group.contains(sp) || !android.graphics.Rect.intersects(reach, sp.box)) continue;
                if (!r.bubble && Math.min(span.right, sp.box.right) - Math.max(span.left, sp.box.left) < Math.min(span.width(), sp.box.width()) / 3) continue;
                group.add(sp);
                span.union(sp.box);
                grew = true;
            }
        }
        java.util.Collections.sort(group, (a, b) -> Integer.compare(a.box.top, b.box.top));
        int pad = Math.round(tiles.width * 0.03f);
        android.graphics.Rect cut = new android.graphics.Rect(span.left - pad, span.top - pad, span.right + pad, span.bottom + pad);
        for (BubbleTranslator.Spot sp : inside) {
            if (group.contains(sp) || !android.graphics.Rect.intersects(cut, sp.box)) continue;
            if (sp.box.centerY() > span.bottom) cut.bottom = Math.max(span.bottom + 2, sp.box.top - 2);
            else if (sp.box.centerY() < span.top) cut.top = Math.min(span.top - 2, sp.box.bottom + 2);
            else if (sp.box.centerX() > span.right) cut.right = Math.max(span.right + 2, sp.box.left - 2);
            else if (sp.box.centerX() < span.left) cut.left = Math.min(span.left - 2, sp.box.right + 2);
        }
        if (!cut.intersect(area) || cut.width() < 8 || cut.height() < 8) return r;
        android.graphics.Bitmap part = android.graphics.Bitmap.createBitmap(r.crop, cut.left - ax, cut.top - ay, cut.width(), cut.height());
        BubbleFinder.Region out = new BubbleFinder.Region(part, px - cut.left, py - cut.top, r.bubble);
        StringBuilder joined = new StringBuilder();
        for (BubbleTranslator.Spot sp : group) {
            if (sp.source == null || sp.source.trim().isEmpty()) continue;
            if (joined.length() > 0) joined.append(' ');
            joined.append(sp.source.trim());
        }
        if (joined.length() > 0) out.known = joined.toString();
        out.text = new android.graphics.Rect(span.left - cut.left, span.top - cut.top, span.right - cut.left, span.bottom - cut.top);
        return out;
    }

    public void setFit(boolean on) {
        fit = on;
        requestLayout();
    }

    public PageView(Context context) {
        super(context);
        setBackgroundColor(0xFF141414);
        label.setColor(0xFF9A9A9A);
        label.setTextAlign(Paint.Align.CENTER);
        label.setTextSize(15 * context.getResources().getDisplayMetrics().scaledDensity);
    }

    public String url() {
        return url;
    }

    public static Bitmap render(Context context, Tiles t, java.util.List<BubbleTranslator.Spot> list) {
        Bitmap out = Bitmap.createBitmap(t.width, t.height, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(0xFFFFFFFF);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        int y = 0;
        for (int i = 0; i < t.parts.size(); i++) {
            Bitmap part = t.soft(i);
            int h = Math.round(part.getHeight() * (float) t.width / part.getWidth());
            c.drawBitmap(part, null, new Rect(0, y, t.width, y + h), p);
            if (part != t.parts.get(i)) part.recycle();
            y += h;
        }
        if (list == null || list.isEmpty()) return out;
        PageView v = new PageView(context);
        v.tiles = t;
        v.spots = list;
        v.layout(0, 0, t.width, t.height);
        try {
            v.drawSpots(c, 0, 0, 1f);
        } finally {
            for (Bitmap b : v.patches.values()) if (b != null) b.recycle();
            v.patches.clear();
        }
        return out;
    }

    public void bind(String url, float knownAspect) {
        if (!url.equals(this.url)) attempts = 0;
        this.url = url;
        tiles = null;
        spots = null;
        for (Bitmap b : patches.values()) if (b != null) b.recycle();
        patches.clear();
        failed = false;
        setAspect(knownAspect > 0 ? knownAspect : PLACEHOLDER_ASPECT);
        invalidate();
    }

    public void show(Tiles loaded) {
        tiles = loaded;
        failed = false;
        setBackground(null);
        setAspect(loaded.aspect());
        invalidate();
        if (shown != null) shown.accept(this);
    }

    public boolean hasImage() {
        return tiles != null;
    }

    public int nextAttempt() {
        return attempts++;
    }

    public void resetAttempts() {
        attempts = 0;
    }

    public void fail() {
        failed = true;
        invalidate();
    }

    public boolean failed() {
        return failed && tiles == null;
    }

    private void setAspect(float value) {
        if (tiles == null) setBackgroundColor(0xFF141414);
        if (value == aspect) return;
        aspect = value;
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        if (fit) {
            setMeasuredDimension(width, MeasureSpec.getSize(heightSpec));
            return;
        }
        setMeasuredDimension(width, Math.round(width * aspect));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (tiles == null) {
            if (failed) {
                canvas.drawText(com.mancat.app.L.t("Try again"), getWidth() / 2f, getHeight() / 2f, label);
            }
            return;
        }
        float scale = (float) getWidth() / tiles.width;
        float x0 = 0;
        float y = 0;
        if (fit) {
            scale = Math.min((float) getWidth() / tiles.width, (float) getHeight() / tiles.height);
            x0 = (getWidth() - tiles.width * scale) / 2f;
            y = (getHeight() - tiles.height * scale) / 2f;
        }
        float right = x0 + tiles.width * scale;
        for (Bitmap part : tiles.parts) {
            float h = part.getHeight() * scale;
            target.set(Math.round(x0), Math.round(y), Math.round(right), Math.round(y + h));
            canvas.drawBitmap(part, null, target, paint);
            y += h;
        }
        if (spots != null && veil > 0f) drawSpots(canvas, x0, y - tiles.height * scale, scale);
    }

    private static boolean splits(android.text.Layout lay, String text) {
        for (int i = 0; i < lay.getLineCount() - 1; i++) {
            int end = lay.getLineEnd(i);
            if (end <= 0 || end >= text.length()) continue;
            if (Character.isLetterOrDigit(text.charAt(end - 1)) && Character.isLetterOrDigit(text.charAt(end))) return true;
        }
        return false;
    }

    private static final class Drawn {
        final RectF r = new RectF();
        float[] quad;
        String text;
        boolean whole;
        android.text.StaticLayout lay;
    }

    private java.util.List<Drawn> laid;
    private final java.util.Map<byte[], Bitmap> patches = java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<byte[], Bitmap>());
    private static final java.util.concurrent.ExecutorService PRE = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "spot-layout");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private final RectF patchTarget = new RectF();
    private java.util.List<BubbleTranslator.Spot> laidFor;
    private int laidWidth;
    private float laidScale;

    private void drawSpots(Canvas canvas, float x0, float y0, float scale) {
        if (laid == null || laidFor != spots || laidWidth != getWidth() || laidScale != scale) {
            laid = lay(x0, y0, scale);
            laidFor = spots;
            laidWidth = getWidth();
            laidScale = scale;
        }
        float d = getResources().getDisplayMetrics().density;
        float pad = 5 * d;
        shade.setColor(0xFF141414);
        int layer = veil < 1f ? canvas.saveLayerAlpha(0, 0, getWidth(), getHeight(), Math.round(veil * 255)) : -1;
        for (BubbleTranslator.Spot s : spots) {
            for (int k = 0; k < s.patches.size(); k++) {
                byte[] png = s.patches.get(k);
                Rect at = s.patchAts.get(k);
                Bitmap bm;
                synchronized (patches) {
                    bm = patches.get(png);
                    if (bm == null && !patches.containsKey(png)) {
                        bm = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.length);
                        patches.put(png, bm);
                    }
                }
                if (bm == null) continue;
                patchTarget.set(x0 + at.left * scale, y0 + at.top * scale, x0 + at.right * scale, y0 + at.bottom * scale);
                canvas.drawBitmap(bm, null, patchTarget, paint);
            }
        }
        for (Drawn b : laid) {
            if (b.quad != null) {
                drawWarped(canvas, b, pad);
                continue;
            }
            canvas.drawRoundRect(b.r, 7 * d, 7 * d, shade);
            canvas.save();
            canvas.translate(b.r.left + pad, b.r.top + (b.r.height() - b.lay.getHeight()) / 2f);
            b.lay.draw(canvas);
            canvas.restore();
        }
        if (layer >= 0) canvas.restoreToCount(layer);
    }

    private void drawWarped(Canvas canvas, Drawn b, float pad) {
        int bw = Math.max(1, Math.round(b.r.width()));
        int bh = Math.max(1, Math.round(b.r.height()));
        Path path = new Path();
        path.moveTo(b.quad[0], b.quad[1]);
        path.lineTo(b.quad[2], b.quad[3]);
        path.lineTo(b.quad[4], b.quad[5]);
        path.lineTo(b.quad[6], b.quad[7]);
        path.close();
        canvas.drawPath(path, shade);
        Bitmap tb = null;
        try {
            tb = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas tc = new Canvas(tb);
            tc.translate(pad, (bh - b.lay.getHeight()) / 2f);
            b.lay.draw(tc);
            Matrix m = new Matrix();
            float[] src = {0, 0, bw, 0, bw, bh, 0, bh};
            if (m.setPolyToPoly(src, 0, b.quad, 0, 4)) canvas.drawBitmap(tb, m, paint);
        } catch (RuntimeException ignored) {
        } finally {
            if (tb != null) tb.recycle();
        }
    }

    private java.util.List<Drawn> lay(float x0, float y0, float scale) {
        float d = getResources().getDisplayMetrics().density;
        float pad = 5 * d;
        float gap = 2 * d;
        java.util.List<Drawn> out = new java.util.ArrayList<>();
        for (BubbleTranslator.Spot s : spots) {
            if (s.placed || s.keep) continue;
            Drawn b = new Drawn();
            float l = x0 + s.box.left * scale - pad;
            float r = x0 + s.box.right * scale + pad;
            float minW = 44 * d;
            if (r - l < minW) {
                float c = (l + r) / 2;
                l = c - minW / 2;
                r = c + minW / 2;
            }
            b.r.set(Math.max(0, l), y0 + s.box.top * scale - pad, Math.min(getWidth(), r), y0 + s.box.bottom * scale + pad);
            b.text = s.text;
            b.whole = s.whole;
            if (s.quad != null) {
                b.quad = new float[8];
                for (int qi = 0; qi < 4; qi++) {
                    b.quad[qi * 2] = x0 + s.quad[qi * 2] * scale;
                    b.quad[qi * 2 + 1] = y0 + s.quad[qi * 2 + 1] * scale;
                }
            }
            out.add(b);
        }
        merge(out, gap);
        for (Drawn b : out) {
            float word = longest(b.text) + pad * 2 + 2;
            if (b.r.width() < word) widen(b, word);
            int inner = Math.max(1, Math.round(b.r.width() - pad * 2));
            b.lay = fit(b.text, inner, b.r.height() - pad * 2);
            float need = b.lay.getHeight() + pad * 2;
            if (b.r.height() >= need) continue;
            float wide = Math.min(getWidth(), b.r.width() * 1.35f);
            if (wide > b.r.width() + 1) {
                widen(b, wide);
                b.lay = fit(b.text, Math.max(1, Math.round(b.r.width() - pad * 2)), b.r.height() - pad * 2);
                need = b.lay.getHeight() + pad * 2;
            }
            if (b.r.height() < need) {
                float c = b.r.centerY();
                b.r.top = c - need / 2;
                b.r.bottom = c + need / 2;
            }
        }
        for (int round = 0; round < 12 && overlapping(out, gap); round++) spread(out, gap);
        return out;
    }

    private void widen(Drawn b, float width) {
        float c = b.r.centerX();
        float half = Math.min(getWidth(), width) / 2f;
        c = Math.max(half, Math.min(getWidth() - half, c));
        b.r.left = c - half;
        b.r.right = c + half;
        b.lay = null;
    }

    private void spread(java.util.List<Drawn> list, float gap) {
        for (int i = 0; i < list.size(); i++) {
            for (int j = i + 1; j < list.size(); j++) {
                RectF a = list.get(i).r;
                RectF b = list.get(j).r;
                if (!touch(a, b, gap)) continue;
                float ox = Math.min(a.right, b.right) - Math.max(a.left, b.left) + gap;
                float oy = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top) + gap;
                boolean aLeft = a.centerX() <= b.centerX();
                boolean roomX = aLeft ? a.left >= ox / 2 && b.right + ox / 2 <= getWidth() : b.left >= ox / 2 && a.right + ox / 2 <= getWidth();
                if (oy <= ox || !roomX) {
                    float m = oy / 2f;
                    boolean aUp = a.centerY() <= b.centerY();
                    a.offset(0, aUp ? -m : m);
                    b.offset(0, aUp ? m : -m);
                } else {
                    float m = ox / 2f;
                    a.offset(aLeft ? -m : m, 0);
                    b.offset(aLeft ? m : -m, 0);
                }
            }
        }
    }

    private static boolean overlapping(java.util.List<Drawn> list, float gap) {
        for (int i = 0; i < list.size(); i++) {
            for (int j = i + 1; j < list.size(); j++) if (touch(list.get(i).r, list.get(j).r, gap)) return true;
        }
        return false;
    }

    private static boolean touch(RectF a, RectF b, float gap) {
        return a.left < b.right + gap && b.left < a.right + gap && a.top < b.bottom + gap && b.top < a.bottom + gap;
    }

    private static void merge(java.util.List<Drawn> list, float gap) {
        boolean again = true;
        while (again) {
            again = false;
            outer:
            for (int i = 0; i < list.size(); i++) {
                for (int j = i + 1; j < list.size(); j++) {
                    Drawn a = list.get(i);
                    Drawn b = list.get(j);
                    if (a.whole || b.whole) continue;
                    if (!touch(a.r, b.r, gap)) continue;
                    boolean aFirst = a.r.top < b.r.top - 4 || Math.abs(a.r.top - b.r.top) <= 4 && a.r.left <= b.r.left;
                    a.text = aFirst ? a.text + "\n" + b.text : b.text + "\n" + a.text;
                    a.r.union(b.r);
                    a.lay = null;
                    list.remove(j);
                    again = true;
                    break outer;
                }
            }
        }
    }

    private android.text.TextPaint pen(float size) {
        android.text.TextPaint own = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
        own.setColor(0xFFFFFFFF);
        own.setTypeface(font != null ? font : android.graphics.Typeface.DEFAULT_BOLD);
        own.setTextSize(size);
        own.setTextLocale(com.mancat.app.L.locale());
        return own;
    }

    private float longest(String text) {
        float sp = getResources().getDisplayMetrics().scaledDensity;
        android.text.TextPaint own = pen(7 * sp);
        float most = 0;
        for (String w : text.split("\\s+")) most = Math.max(most, own.measureText(w));
        return most;
    }

    private android.text.StaticLayout fit(String text, int inner, float room) {
        float sp = getResources().getDisplayMetrics().scaledDensity;
        float size = 14 * sp;
        android.text.StaticLayout lay;
        while (true) {
            android.text.TextPaint own = pen(size);
            lay = android.text.StaticLayout.Builder.obtain(text, 0, text.length(), own, inner)
                    .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER)
                    .setLineSpacing(0, 1.12f)
                    .setIncludePad(false)
                    .setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE)
                    .setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE)
                    .build();
            if (lay.getHeight() <= room && !splits(lay, text) || size <= 7 * sp) break;
            size -= sp * 0.5f;
        }
        return lay;
    }
}
