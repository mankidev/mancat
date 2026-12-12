package com.mancat.ui;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

final class LogoView extends ImageView {

    private final int boxW;
    private final int boxH;

    LogoView(Context c, int boxW, int boxH) {
        super(c);
        this.boxW = boxW;
        this.boxH = boxH;
        setScaleType(ScaleType.FIT_START);
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        Drawable d = getDrawable();
        int maxW = MeasureSpec.getMode(wSpec) == MeasureSpec.UNSPECIFIED ? boxW : Math.min(boxW, MeasureSpec.getSize(wSpec));
        if (d == null || d.getIntrinsicWidth() <= 0 || d.getIntrinsicHeight() <= 0) {
            setMeasuredDimension(maxW, boxH);
            return;
        }
        float aspect = d.getIntrinsicWidth() / (float) d.getIntrinsicHeight();
        int w = Math.min(maxW, Math.round(boxH * aspect));
        int h = Math.round(w / aspect);
        setMeasuredDimension(w, h);
    }
}
