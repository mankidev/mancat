package com.mancat.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.LinearInterpolator;

final class Spinner extends View {

    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final ValueAnimator spin = ValueAnimator.ofFloat(0f, 1f);
    private final float stroke;
    private float phase;

    Spinner(Context c, float strokeDp) {
        super(c);
        stroke = strokeDp * c.getResources().getDisplayMetrics().density;
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeCap(Paint.Cap.ROUND);
        ring.setStrokeWidth(stroke);
        ring.setColor(0xFFFFFFFF);
        spin.setDuration(1400);
        spin.setRepeatCount(ValueAnimator.INFINITE);
        spin.setInterpolator(new LinearInterpolator());
        spin.addUpdateListener(a -> {
            phase = (float) a.getAnimatedValue();
            invalidate();
        });
    }

    @Override
    protected void onVisibilityChanged(View v, int visibility) {
        super.onVisibilityChanged(v, visibility);
        if (isShown()) {
            if (!spin.isStarted()) spin.start();
        } else {
            spin.cancel();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        spin.cancel();
    }

    @Override
    protected void onDraw(Canvas c) {
        float half = stroke / 2f + 1f;
        oval.set(half, half, getWidth() - half, getHeight() - half);
        float wave = (float) (0.5 - 0.5 * Math.cos(phase * 2 * Math.PI));
        float sweep = 30f + 240f * wave;
        float head = phase * 720f;
        c.drawArc(oval, head - sweep / 2f, sweep, false, ring);
    }
}
