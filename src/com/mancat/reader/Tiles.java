package com.mancat.reader;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Rect;


import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class Tiles {

    private static final int MAX_TILE_HEIGHT = 2048;

    public final List<Bitmap> parts;
    public final int width;
    public final int height;

    private Tiles(List<Bitmap> parts, int width, int height) {
        this.parts = parts;
        this.width = width;
        this.height = height;
    }

    public float aspect() {
        return (float) height / width;
    }

    public int byteCount() {
        int total = 0;
        for (Bitmap b : parts) total += b.getByteCount();
        return total;
    }

    public Bitmap soft(int index) {
        Bitmap b = parts.get(index);
        if (android.os.Build.VERSION.SDK_INT >= 26 && b.getConfig() == Bitmap.Config.HARDWARE) {
            Bitmap c = b.copy(Bitmap.Config.ARGB_8888, false);
            if (c != null) return c;
        }
        return b;
    }

    public static float aspectOf(byte[] bytes) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return 0f;
        return (float) bounds.outHeight / bounds.outWidth;
    }

    public static Tiles decode(byte[] bytes, int targetWidth) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("not an image");

        int sample = 1;
        while (targetWidth > 0 && bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2;
        if (bounds.outHeight / sample <= MAX_TILE_HEIGHT) return single(bytes, sample, targetWidth);

        BitmapRegionDecoder regions;
        try {
            regions = BitmapRegionDecoder.newInstance(bytes, 0, bytes.length, false);
        } catch (IOException unsupported) {
            while (bounds.outHeight / sample > MAX_TILE_HEIGHT * 2) sample *= 2;
            return single(bytes, sample, targetWidth);
        }
        try {
            BitmapFactory.Options options = options(sample);
            List<Bitmap> parts = new ArrayList<Bitmap>();
            int step = MAX_TILE_HEIGHT * sample;
            int width = 0;
            int height = 0;
            for (int top = 0; top < bounds.outHeight; top += step) {
                int bottom = Math.min(bounds.outHeight, top + step);
                Bitmap part = regions.decodeRegion(new Rect(0, top, bounds.outWidth, bottom), options);
                if (part == null) throw new IOException("region decode failed");
                part = fit(part, targetWidth);
                parts.add(part);
                width = part.getWidth();
                height += part.getHeight();
            }
            return new Tiles(parts, width, height);
        } finally {
            regions.recycle();
        }
    }

    private static Tiles single(byte[] bytes, int sample, int targetWidth) throws IOException {
        Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options(sample));
        if (bitmap == null) throw new IOException("decode failed");
        bitmap = fit(bitmap, targetWidth);
        return new Tiles(Collections.singletonList(bitmap), bitmap.getWidth(), bitmap.getHeight());
    }

    private static Bitmap fit(Bitmap bitmap, int targetWidth) {
        if (targetWidth > 0 && bitmap.getWidth() > targetWidth) {
            int height = Math.max(1, Math.round((float) bitmap.getHeight() * targetWidth / bitmap.getWidth()));
            Bitmap scaled = Bitmap.createScaledBitmap(bitmap, targetWidth, height, true);
            if (scaled != bitmap) bitmap.recycle();
            bitmap = scaled;
        }
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            Bitmap hw = bitmap.copy(Bitmap.Config.HARDWARE, false);
            if (hw != null) {
                bitmap.recycle();
                return hw;
            }
        }
        bitmap.prepareToDraw();
        return bitmap;
    }

    private static BitmapFactory.Options options(int sample) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        return options;
    }
}
