// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2026 Lewewe (HyperMusicCover-Enhanced, https://github.com/Lewewe/HyperMusicCover-Enhanced)
// Modifications Copyright (C) 2026 puhboo
package com.os4.alive;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;

import com.os4.musiccover.aliveapi.AliveHost;
import com.os4.musiccover.aliveapi.AliveLyricLine;
import com.os4.musiccover.aliveapi.AlivePreview;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A self-contained looping showcase of the selected alive mode: sample lyrics animate with the
 * extension's own tuning, and Metaphor uses the real ink-film renderer. Hosted by the settings
 * UI on the host, with no dependency on live playback state.
 */
final class AlivePreviewRenderer implements AlivePreview {
    private static final int LOOP_MS = 9000;
    private static final int GLOW_MIN_MS = 1000;
    private static final int LIFT_HOLD_MS = 60;
    private static final int LIFT_RETURN_MS = 280;
    private static final float HDR_SHORT_GLOW = 0.72f;

    private final PreviewLine[] lines;

    private static PreviewLine[] sampleLines(Context context) {
        String first = "alive in every color";
        String second = "glow with the music";
        String third = "painted by the cover";
        try {
            Context extension = context.createPackageContext("com.puhboo.hyperstanza", 0);
            Resources res = extension.createConfigurationContext(context.getResources().getConfiguration())
                    .getResources();
            first = res.getString(R.string.preview_line_1);
            second = res.getString(R.string.preview_line_2);
            third = res.getString(R.string.preview_line_3);
        } catch (Exception unavailable) {
            // Preserve the English sample when the extension resources are inaccessible.
        }
        return new PreviewLine[]{
                new PreviewLine(first, 0, 2800,
                        new int[]{0, 800, 1200, 1900}, new int[]{700, 1100, 1800, 2600}),
                new PreviewLine(second, 3000, 5400,
                        new int[]{3000, 3800, 4200, 4600}, new int[]{3700, 4100, 4500, 5400}),
                new PreviewLine(third, 5600, 8300,
                        new int[]{5600, 6500, 6900, 7300}, new int[]{6400, 6800, 7200, 8300})
        };
    }

    private final Context context;
    private final float density;
    private final int mode;
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint();
    private final Paint glowPaint = new Paint();
    private final int style; // unclamped: mode folds 5 and 6 into Metaphor
    private com.os4.musiccover.aliveapi.AliveMetaphorRenderer metaphor;
    private String liveText;
    private PreviewLine liveLine;
    private int liveVersion;
    private int livePos;
    private boolean livePlaying;
    private long liveAt;

    AlivePreviewRenderer(Context context, float density, int mode) {
        Context app = context.getApplicationContext();
        this.context = app != null ? app : context;
        this.density = density;
        this.mode = AliveLyricsEffects.clampMode(mode);
        this.lines = sampleLines(context);
        this.style = mode;
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.LEFT);
        fillPaint.setTypeface(textPaint.getTypeface());
        bgPaint.setStyle(Paint.Style.FILL);
        glowPaint.setStyle(Paint.Style.FILL);
    }

    @Override
    public void setLiveLine(String text, int startMs, int endMs, int positionMs, boolean playing) {
        if (text == null || text.trim().isEmpty()) {
            liveText = null;
            liveLine = null;
            return;
        }
        int end = Math.max(endMs, startMs + 200);
        if (liveLine == null || !text.equals(liveText) || startMs != liveLine.aliveStart()
                || end != liveLine.aliveEnd()) {
            liveText = text;
            liveLine = PreviewLine.live(text, startMs, end);
            liveVersion++;
        }
        livePos = positionMs;
        livePlaying = playing;
        liveAt = SystemClock.uptimeMillis();
    }

    private int liveMs() {
        return livePos + (livePlaying ? (int) (SystemClock.uptimeMillis() - liveAt) : 0);
    }

    @Override
    public void draw(Canvas canvas, int width, int height, long timeMs) {
        if (width <= 0 || height <= 0) return;
        if (style >= AliveLyricsEffects.METAPHOR) {
            drawMetaphor(canvas, width, height, timeMs);
            return;
        }
        boolean live = liveLine != null;
        int ms = live ? liveMs() : (int) (timeMs % LOOP_MS);
        PreviewLine line = live ? liveLine : lines[focusAt(ms)];
        drawBackdrop(canvas, width, height, timeMs);
        drawSampleLine(canvas, width, height, ms, line);
    }

    private void drawMetaphor(Canvas canvas, int width, int height, long timeMs) {
        if (metaphor == null) {
            metaphor = style == AliveLyricsEffects.CUTOUT ? new CutoutLyrics(density, new PreviewHost())
                    : style == AliveLyricsEffects.POSTER ? new PosterLyrics(density, new PreviewHost())
                    : style == AliveLyricsEffects.DOODLE ? new DoodleLyrics(density, new PreviewHost())
                    : new MetaphorLyrics(context, density, new PreviewHost());
        }
        if (style > AliveLyricsEffects.METAPHOR) drawBackdrop(canvas, width, height, timeMs);
        if (liveLine != null) {
            List<AliveLyricLine> lines = Arrays.asList(liveLine);
            metaphor.draw(canvas, width, height, height * 0.18f, height * 0.84f,
                    lines, 0, -1, liveMs(), 1f, false, 1000 + liveVersion);
            return;
        }
        int ms = (int) (timeMs % LOOP_MS);
        int focus = focusAt(ms);
        metaphor.draw(canvas, width, height, height * 0.18f, height * 0.84f,
                Arrays.asList(lines), focus, -1, ms, 1f, false, 1);
    }

    private int focusAt(int ms) {
        int focus = 0;
        for (int i = 1; i < lines.length; i++) {
            if (ms >= lines[i].aliveStart()) focus = i;
        }
        return focus;
    }

    private void drawBackdrop(Canvas c, int w, int h, long timeMs) {
        bgPaint.setShader(new LinearGradient(0f, 0f, 0f, h,
                0xFF2C1E3D, 0xFF120F1B, Shader.TileMode.CLAMP));
        c.drawRect(0f, 0f, w, h, bgPaint);
        float t = (timeMs % 8000L) / 8000f;
        float phase = (float) (Math.PI * 2.0 * t);
        float cx = w * (0.28f + 0.44f * (0.5f - 0.5f * (float) Math.cos(phase)));
        float cy = h * (0.38f + 0.06f * (float) Math.sin(phase * 2.0));
        float radius = Math.max(w, h) * 0.62f;
        glowPaint.setShader(new RadialGradient(cx, cy, radius,
                new int[]{0x66FF7FA8, 0x00000000}, null, Shader.TileMode.CLAMP));
        c.drawRect(0f, 0f, w, h, glowPaint);
        float cx2 = w * (0.74f - 0.30f * (float) Math.sin(phase));
        glowPaint.setShader(new RadialGradient(cx2, h * 0.68f, radius * 0.8f,
                new int[]{0x558E5CF6, 0x00000000}, null, Shader.TileMode.CLAMP));
        c.drawRect(0f, 0f, w, h, glowPaint);
    }

    private void drawSampleLine(Canvas c, int w, int h, int ms, PreviewLine line) {
        String text = line.aliveText();
        float textSize = Math.max(13f * density,
                Math.min(h * 0.105f, w * 0.062f));
        textPaint.setTextSize(textSize);
        fillPaint.setTextSize(textSize);
        float[] widths = new float[text.length()];
        textPaint.getTextWidths(text, widths);
        float total = 0f;
        for (float width : widths) total += width;
        float maxW = w * 0.88f;
        if (total > maxW && total > 0f) {
            textSize *= maxW / total;
            textPaint.setTextSize(textSize);
            fillPaint.setTextSize(textSize);
            textPaint.getTextWidths(text, widths);
            total = 0f;
            for (float width : widths) total += width;
        }
        float x0 = (w - total) * 0.5f;
        float baseline = h * 0.57f;
        float sung = line.aliveSungChars(ms);
        int[] sylStart = line.aliveSylStart();
        int[] sylEnd = line.aliveSylEnd();
        int[] charEnd = line.aliveCharEnd();
        int nextSyl = -1;
        if (sylStart != null) {
            for (int k = 0; k < sylStart.length; k++) {
                if (sylStart[k] > ms) {
                    nextSyl = k;
                    break;
                }
            }
        }

        float x = x0;
        int syllable = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            float cw = widths[i];
            if (ch == ' ') {
                x += cw;
                continue;
            }
            if (charEnd != null) {
                while (syllable < charEnd.length - 1 && i >= charEnd[syllable]) syllable++;
            }
            int sylCharStart = syllable == 0 ? 0 : (charEnd == null ? 0 : charEnd[syllable - 1]);
            int s = sylStart == null ? line.aliveStart() : sylStart[syllable];
            int e = sylEnd == null ? line.aliveEnd() : sylEnd[syllable];

            boolean eyeCandy = AliveLyricsEffects.eyeCandy(mode);
            if (eyeCandy && nextSyl >= 0 && syllable > nextSyl) {
                x += cw;
                continue;
            }
            int entranceMs = AliveLyricsEffects.wordEntranceMs(mode, false);
            float riseSpan = Math.max(1f, Math.max(e - s, entranceMs));
            int charIndexInSyl = i - sylCharStart;
            float letterDelay = eyeCandy ? charIndexInSyl * Math.min(40f, entranceMs * 0.18f) : 0f;
            float riseProgress = clamp01((ms - s - letterDelay) / riseSpan);
            int completedAt = Math.round(s + letterDelay + riseSpan);
            float rise = AliveLyricsEffects.enabled(mode) && mode != AliveLyricsEffects.EYE_CANDY
                    ? letterRise(ms, riseProgress, completedAt)
                    : eyeCandy ? letterRise(ms, riseProgress, completedAt) : 0f;
            float risePx = textSize * 0.16f * rise * AliveLyricsEffects.riseScale(mode);
            // Subtle/Dramatic add a small spring on the lead token; Eye-candy stages the next
            // word with a soft pull into focus instead.
            float scale = 1f;
            float offsetX = 0f;
            float blur = 0f;
            float charAlpha = 1f;
            if (eyeCandy) {
                float t = clamp01((ms - s) / (float) entranceMs);
                float settle = smoothUnit(t);
                int seed = text.hashCode() * 31 + line.aliveStart() * 17 + syllable * 13;
                float dir = (seed & 1) == 0 ? -1f : 1f;
                offsetX = dir * AliveLyricsEffects.wordEntranceOffsetDp(mode, false)
                        * density * (1f - settle);
                scale = 1f + AliveLyricsEffects.wordEntranceScale(mode, false) * (1f - settle);
                blur = AliveLyricsEffects.wordEntranceBlurDp(mode, false) * density
                        * (1f - smoothUnit(clamp01(t / 0.55f)));
                if (syllable == nextSyl) {
                    blur = Math.max(blur, AliveLyricsEffects.wordEntranceBlurDp(mode, false)
                            * density);
                    charAlpha = 0.72f;
                }
            } else if (AliveLyricsEffects.enabled(mode)) {
                float seconds = (ms - s) * 0.001f;
                if (seconds >= 0f && seconds < 0.42f && charIndexInSyl == 0) {
                    float spring = (float) (Math.exp(-17.0 * seconds)
                            * Math.sin(38.0 * seconds));
                    scale = 1f + spring * 0.032f * AliveLyricsEffects.springScale(mode);
                }
            }

            float fill = clamp01(sung - i);
            float glow = glowAt(ms, s, e, fill);
            float widthScale = AliveLyricsEffects.glowWidthScale(mode, e - s, GLOW_MIN_MS, glow);
            float glowRadius = textSize * 0.22f * glow * widthScale;
            int shadowColor = mix(0xFFFFD9E8, 0xFFFF7FA8, clamp01(glow));
            int sungColor = Color.WHITE;

            int save = c.save();
            float cx = x + cw * 0.5f + offsetX;
            float cy = baseline - risePx;
            c.translate(cx, cy);
            c.scale(scale, scale);
            c.translate(-cx, -cy);

            if (fill <= 0.001f) {
                drawGlyph(c, ch, x, cy, unsungColor(charAlpha), blur, 0f, 0);
            } else if (fill >= 0.999f) {
                drawGlyph(c, ch, x, cy, sungColor, blur, glowRadius, shadowColor);
            } else {
                drawGlyph(c, ch, x, cy, unsungColor(charAlpha), blur, 0f, 0);
                c.save();
                c.clipRect(x - 1f, cy - textSize * 1.4f, x + cw * fill + 1f,
                        cy + textSize * 0.7f);
                drawGlyph(c, ch, x, cy, sungColor, blur, glowRadius, shadowColor);
                c.restore();
            }
            c.restoreToCount(save);
            x += cw;
        }
    }

    private float glowAt(int ms, int s, int e, float fill) {
        if (!AliveLyricsEffects.enabled(mode) || fill <= 0f) return 0f;
        int dur = Math.max(1, e - s);
        float sustained = 0f;
        if (ms >= s && ms < e) {
            float head = clamp01((ms - s) / (dur * 0.3f));
            sustained = dur >= GLOW_MIN_MS ? head : head * HDR_SHORT_GLOW;
        } else if (ms >= e && ms < e + 380) {
            float tail = 1f - clamp01((ms - e) / 380f);
            sustained = dur >= GLOW_MIN_MS ? tail : tail * HDR_SHORT_GLOW;
        }
        float trail = AliveLyricsEffects.wordTrailIntensity(mode, ms, e, dur, GLOW_MIN_MS);
        float glow = Math.max(sustained, trail);
        if (glow <= 0f) return 0f;
        float multiplier = AliveLyricsEffects.glowMultiplier(mode);
        return clamp01(glow * multiplier);
    }

    private void drawGlyph(Canvas c, char ch, float x, float baseline, int color,
                           float blur, float glowRadius, int shadowColor) {
        Paint p = glowRadius > 0.05f ? fillPaint : textPaint;
        p.setTextSize(textPaint.getTextSize());
        p.setColor(color);
        if (blur > 0.15f) p.setMaskFilter(new BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL));
        else p.setMaskFilter(null);
        if (glowRadius > 0.05f) p.setShadowLayer(glowRadius, 0f, 0f, shadowColor);
        else p.clearShadowLayer();
        c.drawText(String.valueOf(ch), x, baseline, p);
        p.setMaskFilter(null);
        p.clearShadowLayer();
    }

    private static int unsungColor(float alpha) {
        int a = Math.round(255 * 0.42f * alpha);
        return Color.argb(a, 255, 224, 236);
    }

    private static int mix(int a, int b, float t) {
        int ar = (a >> 16) & 0xff, ag = (a >> 8) & 0xff, ab = a & 0xff;
        int br = (b >> 16) & 0xff, bg = (b >> 8) & 0xff, bb = b & 0xff;
        return Color.rgb(Math.round(ar + (br - ar) * t), Math.round(ag + (bg - ag) * t),
                Math.round(ab + (bb - ab) * t));
    }

    private static float letterRise(int ms, float progress, int completedAt) {
        if (ms >= completedAt) {
            float fall = clamp01((ms - completedAt - LIFT_HOLD_MS) / (float) LIFT_RETURN_MS);
            return 1f - smoothUnit(fall);
        }
        return smoothUnit(clamp01(progress));
    }

    private static float smoothUnit(float value) {
        float t = clamp01(value);
        return t * t * (3f - 2f * t);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static final class PreviewHost implements AliveHost {
        @Override public boolean isPlaying() { return true; }
        @Override public boolean hdrEnabled() { return true; }
        @Override public String trackKey() { return "hyperstanza-preview"; }
        @Override public int coverTint() { return 0xFFFF6B9A; }
        @Override public int highlightColor() { return 0xFFFF7FA8; }
        @Override public int highlightSecondary(int base) { return 0xFFB06BFF; }
        @Override public void log(String message) { }
        @Override public void warn(String message) { }
    }

    /** Basic word-timed line for the preview; mirrors the core's sung-character progress. */
    private static final class PreviewLine implements AliveLyricLine {
        private final String text;
        private final int start, end;
        private final int[] sylStart, sylEnd, charEnd;

        PreviewLine(String text, int start, int end, int[] sylStart, int[] sylEnd) {
            this(text, start, end, sylStart, sylEnd, null);
        }

        PreviewLine(String text, int start, int end, int[] sylStart, int[] sylEnd,
                    int[] charEnd) {
            this.text = text;
            this.start = start;
            this.end = end;
            this.sylStart = sylStart;
            this.sylEnd = sylEnd;
            if (charEnd != null) {
                this.charEnd = charEnd;
                return;
            }
            this.charEnd = new int[sylStart.length];
            int at = 0;
            int word = 0;
            for (int i = 0; i < text.length() && word < this.charEnd.length; i++) {
                if (text.charAt(i) == ' ' || i == text.length() - 1) {
                    at = text.charAt(i) == ' ' ? i : i + 1;
                    this.charEnd[word++] = at;
                }
            }
            while (word < this.charEnd.length) this.charEnd[word++] = text.length();
        }

        /** Evenly paced synthetic word timing for a live lyric line (LRC gives no word times). */
        static PreviewLine live(String text, int start, int end) {
            List<Integer> ends = new ArrayList<>();
            int n = text.length();
            int i = 0;
            while (i < n) {
                while (i < n && Character.isWhitespace(text.charAt(i))) i++;
                if (i >= n) break;
                char c = text.charAt(i);
                if (c >= 0x2E80) {
                    i++;
                    ends.add(i);
                } else {
                    while (i < n && !Character.isWhitespace(text.charAt(i))
                            && text.charAt(i) < 0x2E80) i++;
                    ends.add(i);
                }
            }
            if (ends.isEmpty()) ends.add(n);
            int count = ends.size();
            int[] sylStart = new int[count], sylEnd = new int[count], charEnd = new int[count];
            int span = Math.max(200, end - start);
            for (int k = 0; k < count; k++) {
                sylStart[k] = start + (int) ((long) span * k / count);
                sylEnd[k] = k == count - 1 ? start + span
                        : start + (int) ((long) span * (k + 1) / count);
                charEnd[k] = ends.get(k);
            }
            return new PreviewLine(text, start, start + span, sylStart, sylEnd, charEnd);
        }

        @Override public String aliveText() { return text; }
        @Override public int aliveStart() { return start; }
        @Override public int aliveEnd() { return end; }
        @Override public int[] aliveSylStart() { return sylStart; }
        @Override public int[] aliveSylEnd() { return sylEnd; }
        @Override public int[] aliveCharEnd() { return charEnd; }
        @Override public boolean aliveHasWords() { return true; }
        @Override public AliveLyricLine aliveBacking() { return null; }

        @Override public float aliveSungChars(int ms) {
            int n = text.length();
            float progress = 0f;
            for (int k = 0; k < sylStart.length; k++) {
                int from = k == 0 ? 0 : charEnd[k - 1];
                int to = Math.min(n, charEnd[k]);
                if (ms < sylStart[k]) continue;
                if (sylEnd[k] <= sylStart[k]) {
                    if (ms >= sylEnd[k]) progress = Math.max(progress, to);
                    continue;
                }
                if (ms < sylEnd[k]) {
                    float f = (ms - sylStart[k]) / (float) (sylEnd[k] - sylStart[k]);
                    progress = Math.max(progress, from + f * (to - from));
                } else {
                    progress = Math.max(progress, to);
                }
            }
            return Math.min(n, progress);
        }
    }
}
