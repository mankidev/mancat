package com.mancat.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

final class TopCrop extends ImageView {

    private final float focusY;
    private final int fadeTop;
    private final Paint mask = new Paint(Paint.ANTI_ALIAS_FLAG);

    TopCrop(Context c, float focusY, int fadeTop) {
        super(c);
        this.focusY = focusY;
        this.fadeTop = fadeTop;
        setScaleType(ScaleType.MATRIX);
        if (fadeTop > 0) setLayerType(LAYER_TYPE_HARDWARE, null);
        mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        if (fadeTop > 0) {
            int[] colors = new int[8];
            float[] stops = new float[8];
            for (int i = 0; i < 8; i++) {
                float t = i / 7f;
                float s = t * t * (3 - 2 * t);
                colors[i] = ((int) (s * 255) << 24);
                stops[i] = t;
            }
            mask.setShader(new LinearGradient(0, 0, 0, fadeTop, colors, stops, Shader.TileMode.CLAMP));
        }
    }

    @Override
    protected boolean setFrame(int l, int t, int r, int b) {
        boolean changed = super.setFrame(l, t, r, b);
        fit();
        return changed;
    }

    @Override
    public void setImageDrawable(Drawable d) {
        super.setImageDrawable(d);
        fit();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (fadeTop <= 0) {
            super.onDraw(canvas);
            return;
        }
        int save = canvas.saveLayer(0, 0, getWidth(), getHeight(), null);
        super.onDraw(canvas);
        canvas.drawRect(0, 0, getWidth(), fadeTop + 1, mask);
        canvas.restoreToCount(save);
    }

    private void fit() {
        Drawable d = getDrawable();
        int w = getWidth();
        int h = getHeight();
        if (d == null || w == 0 || h == 0 || d.getIntrinsicWidth() <= 0) return;
        float scale = Math.max(w / (float) d.getIntrinsicWidth(), h / (float) d.getIntrinsicHeight());
        float dx = (w - d.getIntrinsicWidth() * scale) / 2f;
        float dy = (h - d.getIntrinsicHeight() * scale) * focusY;
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        m.postTranslate(dx, dy);
        setImageMatrix(m);
    }
}
