package com.mancat.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.Handler;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.PathInterpolator;

import com.mancat.R;

final class Intro extends View {

    private static final long APPEAR = 420;
    private static final long SOUND_AT = 600;
    private static volatile SoundPool pool;
    private static final long GLINT_AT = 260;
    private static final long GLINT = 1300;
    private static final long PEAK = 300;
    private static final long TURN_AT = 1650;
    private static final long TURN = 1400;
    private static final long END = TURN_AT + TURN + 120;
    private static final long FADE_AT = TURN_AT + 420;
    private static final long EXIT = 880;
    private static final float FROM_YAW = 27f;
    private static final float FROM_PITCH = 19f;
    private static final float TO_YAW = -21f;
    private static final float TO_PITCH = -15f;
    private static final float CAMERA = 3.0f;
    private static final float STROKE = 16f;
    private static final float BAND = 0.24f;

    private final PathInterpolator appear = new PathInterpolator(0.2f, 0f, 0f, 1f);
    private final PathInterpolator sweep = new PathInterpolator(0.45f, 0.05f, 0.55f, 0.95f);
    private final PathInterpolator turn = new PathInterpolator(0.65f, 0f, 0.35f, 1f);
    private final PathInterpolator glide = new PathInterpolator(0.4f, 0f, 0.2f, 1f);
    private final Path logo = new Path();
    private final RectF box = new RectF();
    private final Paint face = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix plane = new Matrix();
    private final Matrix band = new Matrix();
    private final float[] src = new float[8];
    private final float[] dst = new float[8];
    private final LinearGradient core;
    private final float diag;
    private final long start = SystemClock.uptimeMillis();
    private long leaving = -1;
    private SoundPool mine;
    private volatile long audioZero = -1;
    private Runnable gone;

    Intro(Context c, boolean sound) {
        super(c);
        setBackgroundColor(0xFF000000);
        setClickable(true);
        if (sound) {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            SoundPool sp = new SoundPool.Builder().setMaxStreams(1).setAudioAttributes(attrs).build();
            if (pool != null) pool.release();
            pool = sp;
            mine = sp;
            android.os.HandlerThread worker = new android.os.HandlerThread("intro-sound");
            worker.start();
            Handler bg = new Handler(worker.getLooper());
            long due = start + SOUND_AT;
            sp.setOnLoadCompleteListener((p, id, status) -> bg.postAtTime(() -> {
                if (pool != p || status != 0) {
                    if (status != 0) done(p);
                    worker.quitSafely();
                    return;
                }
                long now = SystemClock.uptimeMillis();
                if (now - due > 900 || p.play(id, 0.85f, 0.85f, 1, 0, 1f) == 0) {
                    done(p);
                    worker.quitSafely();
                    return;
                }
                audioZero = now;
                bg.postDelayed(() -> {
                    done(p);
                    worker.quitSafely();
                }, 4000);
            }, due));
            bg.postAtTime(worker::quitSafely, due + 6000);
            sp.load(c, R.raw.intro_shine, 1);
        }
        logo.moveTo(209.202f, 314f);
        logo.cubicTo(295.069f, 302.118f, 353.793f, 218.418f, 308.045f, 135.024f);
        logo.cubicTo(251.513f, 31.9842f, 61.8269f, 106.438f, 76.8437f, 219.371f);
        logo.cubicTo(86.6957f, 293.444f, 213.097f, 315.568f, 234.512f, 236.857f);
        logo.cubicTo(238.297f, 222.936f, 236.714f, 157.821f, 218.141f, 153.168f);
        logo.cubicTo(216.406f, 152.73f, 194.202f, 175.825f, 184.417f, 175.825f);
        logo.cubicTo(176.731f, 175.825f, 159.616f, 137.959f, 141.484f, 175.825f);
        logo.computeBounds(box, true);
        box.inset(-STROKE / 2f, -STROKE / 2f);
        src[0] = box.left;
        src[1] = box.top;
        src[2] = box.right;
        src[3] = box.top;
        src[4] = box.right;
        src[5] = box.bottom;
        src[6] = box.left;
        src[7] = box.bottom;
        diag = (float) Math.hypot(box.width(), box.height());
        for (Paint p : new Paint[]{face, shine}) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(STROKE);
        }
        face.setColor(0xFFD4D4D4);
        float d = (float) Math.sqrt(0.5);
        float w = diag * BAND;
        core = new LinearGradient(-w * d, -w * d, w * d, w * d,
                new int[]{0x00FFFFFF, 0xB0FFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.1f, 0.2f, 0.3f, 0.52f, 0.76f, 1f}, Shader.TileMode.CLAMP);
    }

    private static void done(SoundPool p) {
        if (pool == p) pool = null;
        p.release();
    }

    void leave(Runnable done) {
        gone = done;
        if (leaving < 0) leaving = Math.max(SystemClock.uptimeMillis(), start + FADE_AT);
        postInvalidateOnAnimation();
    }

    private static float clamp(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private void project(float yaw, float pitch, float z, float scale) {
        float cx = box.centerX();
        float cy = box.centerY();
        float k = Math.min(getWidth(), getHeight()) * 0.2f / Math.max(box.width(), box.height()) * scale;
        double a = Math.toRadians(yaw);
        double b = Math.toRadians(pitch);
        float ca = (float) Math.cos(a);
        float sa = (float) Math.sin(a);
        float cb = (float) Math.cos(b);
        float sb = (float) Math.sin(b);
        float cam = CAMERA * Math.max(box.width(), box.height()) * k;
        for (int i = 0; i < 8; i += 2) {
            float x = (src[i] - cx) * k;
            float y = (src[i + 1] - cy) * k;
            float zz = z * k;
            float x1 = x * ca + zz * sa;
            float z1 = -x * sa + zz * ca;
            float y2 = y * cb + z1 * sb;
            float z2 = -y * sb + z1 * cb;
            float s = cam / (cam - z2);
            dst[i] = getWidth() / 2f + x1 * s;
            dst[i + 1] = getHeight() / 2f + y2 * s;
        }
        plane.setPolyToPoly(src, 0, dst, 0, 4);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        if (leaving >= 0 && now >= leaving) {
            float k = clamp((now - leaving) / (float) EXIT);
            float e = glide.getInterpolation(k);
            setAlpha(1f - e);
            if (k >= 1f) {
                Runnable g = gone;
                gone = null;
                if (g != null) post(g);
                return;
            }
        }
        long t = now - start;
        float in = appear.getInterpolation(clamp(t / (float) APPEAR));
        float r = turn.getInterpolation(clamp((t - TURN_AT) / (float) TURN));
        float yaw = FROM_YAW + (TO_YAW - FROM_YAW) * r;
        float pitch = FROM_PITCH + (TO_PITCH - FROM_PITCH) * r;
        float scale = 0.9f + 0.1f * in;
        int alpha = Math.round(255 * in);

        project(yaw, pitch, 0f, scale);
        canvas.save();
        canvas.concat(plane);
        face.setAlpha(alpha);
        canvas.drawPath(logo, face);

        boolean live = mine != null && pool == mine;
        float gt;
        if (audioZero >= 0) gt = (now - audioZero - PEAK) / (float) GLINT + 0.5f;
        else if (live && t < SOUND_AT + 900) gt = -1f;
        else gt = (t - GLINT_AT) / (float) GLINT;
        if (gt > 0f && gt < 1f) {
            float pos = -0.42f + 1.84f * sweep.getInterpolation(gt);
            float level = clamp(gt / 0.1f) * (1f - turn.getInterpolation(clamp((gt - 0.6f) / 0.4f)));
            if (audioZero >= 0) level *= clamp((now - audioZero) / 100f);
            float d = (float) Math.sqrt(0.5);
            float along = -diag / 2f + diag * pos;
            band.setTranslate(box.centerX() + along * d, box.centerY() + along * d);
            core.setLocalMatrix(band);
            shine.setShader(core);
            shine.setAlpha(Math.round(255 * level));
            canvas.drawPath(logo, shine);
        }
        canvas.restore();

        if (t < END || leaving >= 0) postInvalidateOnAnimation();
    }
}
