package com.mancat.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.widget.ImageView;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

final class Blurred extends ImageView {

    private static final int WIDTH = 40;
    private static final Map<Bitmap, Boolean> DONE = Collections.synchronizedMap(new WeakHashMap<>());

    Blurred(Context c) {
        super(c);
    }

    @Override
    public void setImageDrawable(Drawable d) {
        if (d instanceof BitmapDrawable) {
            Bitmap b = ((BitmapDrawable) d).getBitmap();
            Bitmap s = blur(b);
            if (s != b) d = new BitmapDrawable(getResources(), s);
        } else if (d instanceof LayerDrawable) {
            LayerDrawable l = (LayerDrawable) d;
            for (int i = 0; i < l.getNumberOfLayers(); i++) {
                Drawable x = l.getDrawable(i);
                if (!(x instanceof BitmapDrawable)) continue;
                Bitmap b = ((BitmapDrawable) x).getBitmap();
                Bitmap s = blur(b);
                if (s != b) l.setDrawable(i, new BitmapDrawable(getResources(), s));
            }
        }
        super.setImageDrawable(d);
    }

    static Bitmap blur(Bitmap src) {
        if (src == null || DONE.containsKey(src) || src.getWidth() <= 0 || src.getHeight() <= 0) return src;
        try {
            Bitmap soft = src.getConfig() == Bitmap.Config.HARDWARE ? src.copy(Bitmap.Config.ARGB_8888, false) : src;
            int w = WIDTH;
            int h = Math.max(1, Math.round(src.getHeight() * (float) w / src.getWidth()));
            Bitmap small = Bitmap.createScaledBitmap(soft, w, h, true);
            int[] px = new int[w * h];
            small.getPixels(px, 0, w, 0, 0, w, h);
            int[] tmp = new int[w * h];
            for (int pass = 0; pass < 3; pass++) {
                box(px, tmp, w, h, 2, true);
                box(tmp, px, w, h, 2, false);
            }
            Bitmap out = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
            DONE.put(out, Boolean.TRUE);
            return out;
        } catch (RuntimeException e) {
            return src;
        }
    }

    private static void box(int[] in, int[] out, int w, int h, int r, boolean across) {
        int lines = across ? h : w;
        int len = across ? w : h;
        for (int line = 0; line < lines; line++) {
            for (int i = 0; i < len; i++) {
                int a = 0, rr = 0, g = 0, b = 0, n = 0;
                for (int k = Math.max(0, i - r); k <= Math.min(len - 1, i + r); k++) {
                    int c = in[across ? line * w + k : k * w + line];
                    a += c >>> 24;
                    rr += c >> 16 & 0xFF;
                    g += c >> 8 & 0xFF;
                    b += c & 0xFF;
                    n++;
                }
                out[across ? line * w + i : i * w + line] = (a / n) << 24 | (rr / n) << 16 | (g / n) << 8 | b / n;
            }
        }
    }
}
