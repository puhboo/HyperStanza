// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2026 puhboo
package com.os4.alive;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;

import com.os4.musiccover.aliveapi.AliveCompanion;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** The chibi beat companion: a flying head with a per-song face, bobbing to the beats. */
final class MascotCompanion implements AliveCompanion {
    private static final String TAG = "HSCompanion";
    private static final String PKG = "com.puhboo.hyperstanza";
    private static final float MARGIN_DP = 16f;
    private static final float MASCOT_EM = 3.4f;
    private static final float LABEL_EM = 0.48f;
    /** The sprite strips hold their faces side by side. */
    private static final int FRAMES = 4;
    private static final int SEARCH_FRAMES = 2;
    private static final long CALM_AFTER_MS = 2600L;
    private static final long FALLBACK_GAP_MS = 480L;
    private static final long FAST_BEAT_MS = 430L;
    private static final float BEAT_SWELL = 0.095f;
    private static final float TILT_DEG = 4.2f;
    private static final float IDLE_SCALE = 0.006f;
    private static final float FLOAT_FRAC = 0.008f;
    private static final float ATTACK_MS = 95f;
    private static final float DECAY_MS = 480f;

    private final Context context;
    private final float density;
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint.FontMetrics labelMetrics = new Paint.FontMetrics();
    private final RectF pillRect = new RectF();
    private final Rect src = new Rect();
    private final RectF dst = new RectF();
    private Resources localizedResources;
    private Bitmap mascot;
    private Bitmap searchMascot;
    private String[] messages = {""};
    private String[] searchMessages = {""};

    private long stateAt;
    private boolean enabled;
    private Set<String> players = Collections.emptySet();

    // ---- per-song face
    private int seedForFace = Integer.MIN_VALUE;
    /** 0 calm, 1 alternating winks, 2 happy. */
    private int faceMode;
    private int currentFace;
    private int searchFace;
    private boolean labelLight;

    // ---- beat events
    private long lastEventAt;
    private long lastBeatInterval;
    private long fallbackBeat;
    private int tiltSide = 1;

    // ---- swell
    private long bumpAt;
    private float bumpStart;
    private float bumpTarget;
    private float bump;

    // ---- tilt
    private long tiltAt;
    private float tiltStart;
    private float tiltAngle;

    private boolean pageHitOk;
    private float hitLeft, hitTop, hitRight, hitBottom;

    MascotCompanion(Context context, float density) {
        this.context = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        this.density = density;
        bitmapPaint.setFilterBitmap(true);
        labelPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.NORMAL));
        labelPaint.setTextAlign(Paint.Align.CENTER);
        loadResources(context);
    }

    private void loadResources(Context displayContext) {
        try {
            // This is rendered in SystemUI. Resolve the extension resources for the
            // display context's locale, not the extension provider's process.
            Resources res;
            try {
                res = displayContext.createPackageContext(PKG, 0)
                        .createConfigurationContext(displayContext.getResources().getConfiguration())
                        .getResources();
            } catch (Exception unavailable) {
                res = context.getPackageManager().getResourcesForApplication(PKG);
            }
            localizedResources = res;
            mascot = loadBitmap(res, R.drawable.stanza_mascot);
            searchMascot = loadBitmap(res, R.drawable.stanza_mascot_search);
            messages = new String[]{
                    res.getString(R.string.companion_message_0),
                    res.getString(R.string.companion_message_1),
                    res.getString(R.string.companion_message_2),
                    res.getString(R.string.companion_message_3),
                    res.getString(R.string.companion_message_4)
            };
            searchMessages = new String[]{
                    res.getString(R.string.companion_search_message_0),
                    res.getString(R.string.companion_search_message_1),
                    res.getString(R.string.companion_search_message_2)
            };
        } catch (Throwable t) {
            Log.w(TAG, "mascot resources unavailable: " + t);
            localizedResources = null;
            mascot = null;
            searchMascot = null;
            messages = new String[]{""};
            searchMessages = messages;
        }
    }

    private static Bitmap loadBitmap(Resources res, int id) {
        Drawable d = res.getDrawable(id, null);
        if (d instanceof BitmapDrawable) return ((BitmapDrawable) d).getBitmap();
        if (d == null) return null;
        int w = Math.max(1, d.getIntrinsicWidth());
        int h = Math.max(1, d.getIntrinsicHeight());
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        d.setBounds(0, 0, w, h);
        d.draw(c);
        return b;
    }

    private void refreshState() {
        if (stateAt != 0L) return;
        stateAt = SystemClock.uptimeMillis();
        try {
            Bundle b = context.getContentResolver().call(AliveProvider.URI, "query", null, null);
            enabled = b != null && b.getBoolean("companion", false);
            ArrayList<String> list = b == null ? null : b.getStringArrayList("companionPlayers");
            players = list == null || list.isEmpty()
                    ? Collections.emptySet() : new HashSet<>(list);
        } catch (Throwable t) {
            enabled = false;
            players = Collections.emptySet();
        }
    }

    @Override public boolean enabled() {
        refreshState();
        return enabled;
    }

    @Override public boolean allowsPlayer(String packageName) {
        refreshState();
        if (packageName == null) return false;
        return players.isEmpty() || players.contains(packageName);
    }

    @Override public void invalidate() {
        stateAt = 0L;
    }

    @Override public void drawPage(Canvas canvas, int width, float bandTop, float bandBottom,
                                  float textPx, int seed, float alpha, boolean searching,
                                  boolean still, long nowMs, long bassAt, float bassStrength,
                                  long beatAt, long beatCount, int backgroundTint) {
        drawPageImpl(canvas, canvas, width, bandTop, bandBottom, textPx, seed, alpha, searching,
                still, nowMs, bassAt, bassStrength, beatAt, beatCount, backgroundTint);
    }

    @Override public boolean splitsPageText() {
        return true;
    }

    @Override public void drawPageMascot(Canvas canvas, int width, float bandTop, float bandBottom,
                                         float textPx, int seed, float alpha, boolean searching,
                                         boolean still, long nowMs, long bassAt, float bassStrength,
                                         long beatAt, long beatCount, int backgroundTint) {
        drawPageImpl(canvas, null, width, bandTop, bandBottom, textPx, seed, alpha, searching,
                still, nowMs, bassAt, bassStrength, beatAt, beatCount, backgroundTint);
    }

    @Override public void drawPageText(Canvas canvas, int width, float bandTop, float bandBottom,
                                       float textPx, int seed, float alpha, boolean searching,
                                       boolean still, long nowMs, long bassAt, float bassStrength,
                                       long beatAt, long beatCount, int backgroundTint) {
        drawPageImpl(null, canvas, width, bandTop, bandBottom, textPx, seed, alpha, searching,
                still, nowMs, bassAt, bassStrength, beatAt, beatCount, backgroundTint);
    }

    private void drawPageImpl(Canvas mascotCanvas, Canvas textCanvas, int width, float bandTop,
                              float bandBottom, float textPx, int seed, float alpha,
                              boolean searching, boolean still, long nowMs, long bassAt,
                              float bassStrength, long beatAt, long beatCount,
                              int backgroundTint) {
        pageHitOk = false;
        if (mascot == null || width <= 0 || bandBottom <= bandTop || alpha <= 0.003f) return;
        String message = pick(searching ? searchMessages : messages, seed);
        updateLabelColor(backgroundTint);
        float mascotPx = textPx * MASCOT_EM;
        float labelPx = textPx * LABEL_EM;
        labelPaint.setTextSize(labelPx);
        labelPaint.getFontMetrics(labelMetrics);
        float labelW = labelPaint.measureText(message);
        float labelH = labelMetrics.descent - labelMetrics.ascent;
        float gap = textPx * 0.18f;
        float contentW = Math.max(mascotPx, labelW);
        float contentH = mascotPx + gap + labelH;
        float margin = MARGIN_DP * density;
        float availW = Math.max(1f, width - 2f * margin);
        float availH = Math.max(1f, bandBottom - bandTop);
        float fit = Math.min(1f, Math.min(availW / contentW, availH / contentH));
        if (!(fit > 0f) || !Float.isFinite(fit)) return;

        float cx = width * 0.5f;
        float top = (bandTop + bandBottom - contentH * fit) * 0.5f;
        float hitPad = 16f * density;
        hitLeft = cx - contentW * fit * 0.5f - hitPad;
        hitRight = cx + contentW * fit * 0.5f + hitPad;
        hitTop = top - hitPad;
        hitBottom = top + contentH * fit + hitPad;
        pageHitOk = true;

        if (mascotCanvas != null) {
            int save = mascotCanvas.save();
            mascotCanvas.translate(cx, top);
            mascotCanvas.scale(fit, fit);
            drawMascot(mascotCanvas, 0f, mascotPx, mascotPx, alpha * 0.96f, still, searching, seed,
                    nowMs, bassAt, bassStrength, beatAt, beatCount);
            mascotCanvas.restoreToCount(save);
        }
        if (textCanvas != null) {
            int save = textCanvas.save();
            textCanvas.translate(cx, top);
            textCanvas.scale(fit, fit);
            float baseline = mascotPx + gap - labelMetrics.ascent;
            float padX = 10f * density;
            float padY = 4f * density;
            pillRect.set(-labelW * 0.5f - padX, baseline + labelMetrics.ascent - padY,
                    labelW * 0.5f + padX, baseline + labelMetrics.descent + padY);
            int baseAlpha = (int) (255f * clamp01(alpha));
            pillPaint.setAlpha((int) (baseAlpha * (labelLight ? 0.50f : 0.36f)));
            float radius = pillRect.height() * 0.5f;
            textCanvas.drawRoundRect(pillRect, radius, radius, pillPaint);
            labelPaint.setAlpha((int) (baseAlpha * 0.92f));
            textCanvas.drawText(message, 0f, baseline, labelPaint);
            textCanvas.restoreToCount(save);
        }
    }

    @Override public void drawInterlude(Canvas canvas, float cx, float top, float size, int seed,
                                        long remainingMs, int bpm, int backgroundTint,
                                        float textPx, float alpha, boolean focused,
                                        boolean still, long nowMs, long bassAt,
                                        float bassStrength, long beatAt, long beatCount) {
        if (mascot == null || size <= 0f || alpha <= 0.003f) return;
        updateLabelColor(backgroundTint);
        String label = interludeLabel(remainingMs, bpm);
        labelPaint.setTextSize(Math.min(size * 0.17f, textPx * 0.42f));
        labelPaint.getFontMetrics(labelMetrics);
        float labelH = labelMetrics.descent - labelMetrics.ascent;
        float mascotSize = Math.max(1f, size - labelH - size * 0.012f);
        drawMascot(canvas, cx, top + mascotSize, mascotSize, alpha, still, false, seed,
                nowMs, bassAt, bassStrength, beatAt, beatCount);
        if (!focused) return;
        labelPaint.setAlpha((int) (255f * clamp01(alpha) * 0.86f));
        canvas.drawText(label, cx, top + size - labelMetrics.descent, labelPaint);
    }

    /** Bars (groups of four beats) left when the tempo is known, otherwise seconds. */
    private String interludeLabel(long remainingMs, int bpm) {
        long ms = Math.max(0L, remainingMs);
        if (bpm > 0) {
            double beats = ms * bpm / 60000.0;
            int bars = Math.min(99, Math.max(1, (int) Math.ceil(beats / 4.0 - 0.05)));
            return localizedResources != null
                    ? localizedResources.getQuantityString(R.plurals.companion_bars, bars, bars)
                    : (bars == 1 ? "1 bar" : bars + " bars");
        }
        int secs = Math.max(1, (int) Math.ceil(ms / 1000.0));
        return localizedResources != null
                ? localizedResources.getString(R.string.companion_seconds, secs)
                : secs + "s";
    }

    @Override public boolean pageHit(float x, float y) {
        return pageHitOk && x >= hitLeft && x <= hitRight && y >= hitTop && y <= hitBottom;
    }

    /** Draws the mascot in a square box whose bottom centre is (cx, bottom). */
    private void drawMascot(Canvas canvas, float cx, float bottom, float size, float alpha,
                            boolean still, boolean searching, int seed, long nowMs, long bassAt,
                            float bassStrength, long beatAt, long beatCount) {
        selectFace(seed);
        if (still) {
            bump = 0f;
            tiltAngle = 0f;
        } else {
            handleBeatEvent(nowMs, bassAt, bassStrength, beatAt, beatCount);
            updateBump(nowMs);
            updateTilt(nowMs);
        }

        float idle = still ? 0f : IDLE_SCALE * (float) Math.sin(nowMs / 1500.0);
        float floatY = still ? 0f : size * FLOAT_FRAC * (float) Math.sin(nowMs / 1200.0);
        float scale = 1f + BEAT_SWELL * bump + idle;
        float cy = bottom - size * 0.5f + floatY;

        int save = canvas.save();
        canvas.translate(cx, cy);
        canvas.rotate(tiltAngle);
        canvas.scale(scale, scale);
        if (searching && searchMascot != null) {
            drawFrame(canvas, searchMascot, SEARCH_FRAMES, searchFace, alpha, size);
        } else {
            drawFrame(canvas, mascot, FRAMES, currentFace, alpha, size);
        }
        canvas.restoreToCount(save);
    }

    private void selectFace(int seed) {
        if (seed == seedForFace) return;
        seedForFace = seed;
        faceMode = Math.floorMod(seed, 3);
        currentFace = faceMode == 0 ? 0 : faceMode == 2 ? 3 : 1;
        searchFace = Math.floorMod(seed, SEARCH_FRAMES);
    }

    /** Fill and its soft pill both contrast with the backdrop luminance. */
    private void updateLabelColor(int tint) {
        labelLight = false;
        if (tint != 0) {
            float r = ((tint >> 16) & 255) / 255f;
            float g = ((tint >> 8) & 255) / 255f;
            float b = (tint & 255) / 255f;
            float lum = 0.2126f * r + 0.7152f * g + 0.0722f * b;
            labelLight = lum > 0.58f;
        }
        labelPaint.setColor(labelLight ? 0xFF1C1C1E : 0xFFFFFFFF);
        pillPaint.setColor(labelLight ? 0xFFFFFFFF : 0xFF000000);
    }

    private void drawFrame(Canvas canvas, Bitmap bmp, int frames, int frame, float alpha,
                           float size) {
        if (bmp == null) return;
        int fw = Math.max(1, bmp.getWidth() / frames);
        int fh = Math.max(1, bmp.getHeight());
        int f = Math.max(0, Math.min(frames - 1, frame));
        src.set(f * fw, 0, (f + 1) * fw, fh);
        dst.set(-size * 0.5f, -size * 0.5f, size * 0.5f, size * 0.5f);
        bitmapPaint.setAlpha((int) (255f * clamp01(alpha)));
        canvas.drawBitmap(bmp, src, dst, bitmapPaint);
    }

    /** Each detected beat starts one swell and flips the tilt; the wink song changes face too. */
    private void handleBeatEvent(long nowMs, long bassAt, float bassStrength, long beatAt,
                                 long beatCount) {
        boolean detected = beatAt > 0L && beatCount >= 0L;
        long eventAt = detected ? beatAt : bassAt;
        if (eventAt <= 0L || eventAt == lastEventAt) return;
        long previous = lastEventAt;
        if (!detected) {
            if (previous > 0L && eventAt - previous < FALLBACK_GAP_MS) return;
        }
        lastEventAt = eventAt;
        if (previous > 0L) {
            long interval = eventAt - previous;
            if (interval >= 150L && interval <= 1500L) {
                lastBeatInterval = lastBeatInterval == 0L
                        ? interval : (lastBeatInterval * 3L + interval) / 4L;
            } else if (interval > 1500L) {
                lastBeatInterval = 0L;
            }
        }
        bumpStart = bump;
        bumpAt = nowMs;
        // Kick/bass strength sets the accent size; timing stays on the beat.
        float intensity = clamp01((clamp01(bassStrength) - 0.5f) / 0.5f);
        bumpTarget = 0.40f + 0.60f * intensity;
        tiltStart = tiltAngle;
        tiltAt = nowMs;

        long beatNumber = detected ? beatCount : ++fallbackBeat;
        tiltSide = (beatNumber & 1L) == 0L ? 1 : -1;

        if (faceMode == 0) {
            currentFace = 0;
        } else if (faceMode == 2) {
            currentFace = 3;
        } else if (detected) {
            // Faces turn on the beat grid only; kicks drive the swell and tilt accents.
            long every = lastBeatInterval > 0L && lastBeatInterval < FAST_BEAT_MS ? 2L : 1L;
            long group = Math.floorDiv(beatNumber, every);
            currentFace = 1 + (int) Math.floorMod(group, 2L);
        }
    }

    private void updateBump(long nowMs) {
        if (bumpAt == 0L) {
            bump = 0f;
            return;
        }
        float dt = Math.max(0f, nowMs - bumpAt);
        if (dt < ATTACK_MS) {
            float u = dt / ATTACK_MS;
            float eased = u * u * (3f - 2f * u);
            bump = bumpStart + (bumpTarget - bumpStart) * eased;
        } else {
            bump = bumpTarget * (float) Math.exp(-(dt - ATTACK_MS) / DECAY_MS);
        }
    }

    private void updateTilt(long nowMs) {
        if (tiltAt == 0L) {
            tiltAngle = 0f;
            return;
        }
        float target = TILT_DEG * tiltSide * bump;
        float dt = Math.max(0f, nowMs - tiltAt);
        if (dt < ATTACK_MS) {
            float u = dt / ATTACK_MS;
            float eased = u * u * (3f - 2f * u);
            tiltAngle = tiltStart + (target - tiltStart) * eased;
        } else {
            tiltAngle = target;
        }
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static String pick(String[] values, int seed) {
        if (values == null || values.length == 0) return "";
        return values[Math.floorMod(seed, values.length)];
    }
}
