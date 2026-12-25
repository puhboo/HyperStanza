// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2026 Lewewe (HyperMusicCover-Enhanced, https://github.com/Lewewe/HyperMusicCover-Enhanced)
package com.os4.alive;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;

import com.os4.musiccover.aliveapi.AliveHost;
import com.os4.musiccover.aliveapi.AliveLyricLine;
import com.os4.musiccover.aliveapi.AliveMetaphorRenderer;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Ransom-note lyrics: every letter cut out of a different magazine and pasted on as it is sung. */
final class CutoutLyrics implements AliveMetaphorRenderer {
    private static final int POP_MS = 130;
    /** Stop-motion "boil": the paper is nudged 8 times a second, every 3rd frame of a 24 fps animation. */
    private static final int BOIL_MS = 125;
    private static final int LEAVE_MS = 600;
    /** The peel-off exit: letters go one by one, left to right, before the next ones are stuck on. */
    private static final int PEEL_MS = 350;
    private static final int THROW_MS = 280;
    /** A line with nothing new for this long starts to move on its own. */
    private static final int HELD_MS = 1500;
    private static final int HOP_MS = 900;
    private static final int RECUT_MS = 375;
    /** A syllable held this long is stressed: a bigger, harder paste with a halo while it rings. */
    private static final int STRESS_MS = 900;
    /** A longer line is shown in parts; wide (CJK) characters count twice. */
    private static final int PART_WIDTH = 32;
    /** Paper, ink. */
    private static final int[][] PAPERS = {
            {0xFFF4EFE2, 0xFF17140F}, {0xFF15130F, 0xFFF4EFE2}, {0xFFC4342B, 0xFFFFF6E8},
            {0xFF1F4E8C, 0xFFF4EFE2}, {0xFF1E7A6B, 0xFFF4EFE2}, {0xFFE7B33B, 0xFF231A08},
            {0xFFE99AAE, 0xFF2A0E16}, {0xFFD8CDB4, 0xFF7A1F1A}};
    private final Typeface[] faces = {
            Typeface.create("serif", Typeface.BOLD), Typeface.create("sans-serif-black", Typeface.NORMAL),
            Typeface.create("monospace", Typeface.BOLD), Typeface.create("serif", Typeface.BOLD_ITALIC),
            Typeface.create("sans-serif-condensed", Typeface.BOLD), Typeface.create("casual", Typeface.BOLD)};

    private static final class Tile {
        String text;
        int at;          // index of its first character in the line
        float x, y;      // centre
        float w, h, size, rot, ascentShift;
        int paper, ink;
        Typeface face;
        boolean shown;
        int word, wordAt;   // which word, and when its first letter is sung
        final Path shape = new Path();
    }

    private final float density;
    private final AliveHost host;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<Tile> tiles = new ArrayList<>();
    private String cacheKey = "";
    private boolean thrown;
    private int lastAt, recut;
    private float push = 1f, pushY, leftPush = 1f, leftY;
    private final List<Tile> leaving = new ArrayList<>();
    private int mood;
    private int leftAt, leaveStyle, lastMs, lastSlot = Integer.MIN_VALUE;

    CutoutLyrics(float density, AliveHost host) {
        this.density = density;
        this.host = host;
        paint.setTextAlign(Paint.Align.CENTER);
    }

    /** When the character at index i is reached: inside its syllable, or a short stagger for line timing. */
    static int charTime(int i, int length, int lineStart, int lineEnd,
                        int[] sylStart, int[] sylEnd, int[] charEnd) {
        if (sylStart != null && sylEnd != null && charEnd != null) {
            int n = Math.min(charEnd.length, Math.min(sylStart.length, sylEnd.length));
            for (int k = 0; k < n; k++) {
                if (i >= charEnd[k]) continue;
                int first = k == 0 ? 0 : charEnd[k - 1];
                return sylStart[k] + (sylEnd[k] - sylStart[k]) * Math.max(0, i - first)
                        / Math.max(1, charEnd[k] - first);
            }
            if (n > 0) return sylEnd[n - 1];
        }
        int spread = Math.min(900, Math.max(0, lineEnd - lineStart) * 2 / 5);
        return lineStart + spread * i / Math.max(1, length);
    }

    /** Where each part of a long line starts: even parts, cut between words, commas preferred. */
    static int[] parts(String text, int max) {
        int[] upTo = new int[text.length() + 1];
        for (int i = 0; i < text.length(); i++) upTo[i + 1] = upTo[i] + (wide(text.charAt(i)) ? 2 : 1);
        int total = upTo[text.length()], n = (total + max - 1) / max;
        int[] starts = new int[Math.max(1, n)];
        int count = 1;
        for (int k = 1; k < n; k++) {
            int best = -1, bestCost = Integer.MAX_VALUE;
            for (int p = starts[count - 1] + 1; p < text.length(); p++) {
                char before = text.charAt(p - 1), here = text.charAt(p);
                if (Character.isWhitespace(here)) continue;
                if (!Character.isWhitespace(before) && before != '-' && !wide(before) && !wide(here)) continue;
                int end = p - 1;
                while (end > 0 && Character.isWhitespace(text.charAt(end))) end--;
                int cost = Math.abs(upTo[p] - total * k / n)
                        - (",.;:!?\u3001\u3002\uff0c".indexOf(text.charAt(end)) >= 0 ? max / 5 : 0);
                if (cost < bestCost) { bestCost = cost; best = p; }
            }
            if (best < 0) break;
            starts[count++] = best;
        }
        return java.util.Arrays.copyOf(starts, count);
    }

    /** A value in -1..1 that holds for one boil step, then jumps. */
    static float jitter(int ms, int tile, int channel) {
        int h = (ms / BOIL_MS) * 73856093 ^ tile * 19349663 ^ channel * 83492791;
        h ^= h >>> 13;
        h *= 0x5bd1e995;
        h ^= h >>> 15;
        return (h & 0xffff) / 32767.5f - 1f;
    }

    /** How long the syllable holding character i is sung; 0 without word timing. */
    static int holdMs(int i, int[] sylStart, int[] sylEnd, int[] charEnd) {
        if (sylStart == null || sylEnd == null || charEnd == null) return 0;
        int n = Math.min(charEnd.length, Math.min(sylStart.length, sylEnd.length));
        for (int k = 0; k < n; k++) if (i < charEnd[k]) return sylEnd[k] - sylStart[k];
        return 0;
    }

    /** Letters of these scripts stand alone; others (Arabic, Thai, Indic) are cut out a word at a time. */
    static boolean separable(String word) {
        for (int i = 0; i < word.length(); i += Character.charCount(word.codePointAt(i))) {
            Character.UnicodeScript s = Character.UnicodeScript.of(word.codePointAt(i));
            if (s != Character.UnicodeScript.LATIN && s != Character.UnicodeScript.CYRILLIC
                    && s != Character.UnicodeScript.GREEK && s != Character.UnicodeScript.HAN
                    && s != Character.UnicodeScript.HIRAGANA && s != Character.UnicodeScript.KATAKANA
                    && s != Character.UnicodeScript.HANGUL && s != Character.UnicodeScript.COMMON
                    && s != Character.UnicodeScript.INHERITED) return false;
        }
        return true;
    }

    private static boolean wide(int cp) {
        Character.UnicodeScript s = Character.UnicodeScript.of(cp);
        return s == Character.UnicodeScript.HAN || s == Character.UnicodeScript.HIRAGANA
                || s == Character.UnicodeScript.KATAKANA;
    }

    /**
     * Lays text out in centred rows around centreY, at most maxH tall. Words stay whole; CJK
     * may break between any two characters.
     */
    private void layout(List<Tile> out, String text, long seed, float width, float centreY,
                        float maxH, float size) {
        List<List<Tile>> words = new ArrayList<>();
        float gap = 0f;
        float base = size;
        for (int attempt = 0; attempt < 8; attempt++) {
            words.clear();
            Random random = new Random(seed);
            BreakIterator clusters = BreakIterator.getCharacterInstance();
            int i = 0;
            while (i < text.length()) {
                if (Character.isWhitespace(text.charAt(i))) { i++; continue; }
                int end = i;
                while (end < text.length() && !Character.isWhitespace(text.charAt(end))) end++;
                String word = text.substring(i, end);
                List<Tile> group = new ArrayList<>();
                if (separable(word)) {
                    clusters.setText(word);
                    for (int a = clusters.first(), b = clusters.next(); b != BreakIterator.DONE;
                            a = b, b = clusters.next()) {
                        if (wide(word.codePointAt(a)) && !group.isEmpty()) {
                            words.add(group);
                            group = new ArrayList<>();
                        }
                        group.add(tile(word.substring(a, b), i + a, size, random, true));
                    }
                } else {
                    group.add(tile(word, i, size, random, false));
                }
                words.add(group);
                i = end;
            }
            gap = size * .34f;
            // A very long word (la-la-la...) breaks rather than shrink the whole line to nothing.
            if (size < base * .75f) words = breakLong(words, width);
            float widest = 0f;
            for (List<Tile> word : words) widest = Math.max(widest, rowWidth(word));
            int rows = rows(words, width, gap).size();
            if (widest <= width && rows * size * 1.45f <= maxH) break;
            size *= .86f;
        }
        List<List<List<Tile>>> rows = rows(words, width, gap);
        // The page has room to spare: rows drift apart and each line settles somewhere new in it.
        Random place = new Random(seed * 1103515245L + 12345);
        float step = size * 1.45f;
        float spare = Math.max(0f, maxH - rows.size() * step);
        float apart = Math.min(spare / rows.size(), size * .8f) * (.4f + .6f * place.nextFloat());
        step += apart;
        spare -= apart * rows.size();
        float y = centreY - (rows.size() - 1) * step * .5f + (place.nextFloat() - .5f) * spare * .9f;
        int index = out.size();
        for (List<List<Tile>> row : rows) {
            float total = -gap;
            for (List<Tile> word : row) total += rowWidth(word) + gap;
            // Only the leftover of the 90% width: the held push-in still needs the margin.
            float x = -total * .5f + (place.nextFloat() - .5f) * Math.max(0f, width - total);
            for (List<Tile> word : row) {
                index++;
                float bob = (place.nextFloat() - .5f) * Math.min(apart, size * .5f);
                for (Tile t : word) {
                    t.word = index;
                    t.wordAt = word.get(0).at;
                    t.x = x + t.w * .5f;
                    t.y += y + bob;
                    out.add(t);
                    x += t.w * 1.02f;
                }
                x += gap;
            }
            y += step;
        }
    }

    private static List<List<Tile>> breakLong(List<List<Tile>> words, float width) {
        List<List<Tile>> out = new ArrayList<>();
        for (List<Tile> word : words) {
            while (word.size() > 1 && rowWidth(word) > width) {
                String[] text = new String[word.size()];
                float[] widths = new float[word.size()];
                for (int i = 0; i < word.size(); i++) {
                    text[i] = word.get(i).text;
                    widths[i] = word.get(i).w * 1.02f;
                }
                int n = breakAt(text, widths, width);
                out.add(word.subList(0, n));
                word = word.subList(n, word.size());
            }
            out.add(word);
        }
        return out;
    }

    /** How many leading letters go on this row: up to the last hyphen that fits, else all that fit. */
    static int breakAt(String[] text, float[] widths, float max) {
        float used = 0f;
        int fit = 0, hyphen = 0;
        while (fit < text.length && used + widths[fit] <= max) {
            used += widths[fit];
            if (text[fit++].equals("-")) hyphen = fit;
        }
        return hyphen > 0 ? hyphen : Math.max(1, fit);
    }

    private static float rowWidth(List<Tile> word) {
        float total = 0f;
        for (Tile t : word) total += t.w * 1.02f;
        return total;
    }

    private static List<List<List<Tile>>> rows(List<List<Tile>> words, float width, float gap) {
        List<List<List<Tile>>> rows = new ArrayList<>();
        List<List<Tile>> row = new ArrayList<>();
        float used = 0f;
        for (List<Tile> word : words) {
            float w = rowWidth(word);
            if (!row.isEmpty() && used + gap + w > width) {
                rows.add(row);
                row = new ArrayList<>();
                used = 0f;
            }
            used += (row.isEmpty() ? 0f : gap) + w;
            row.add(word);
        }
        if (!row.isEmpty()) rows.add(row);
        return rows;
    }

    private Tile tile(String text, int at, float size, Random random, boolean mixCase) {
        Tile t = new Tile();
        t.text = mixCase && text.length() == 1 && random.nextInt(5) < 2 ? text.toUpperCase() : text;
        t.at = at;
        t.size = size * (.86f + random.nextFloat() * .3f);
        t.face = faces[random.nextInt(faces.length)];
        int[] paper = PAPERS[random.nextInt(PAPERS.length)];
        t.paper = paper[0];
        t.ink = paper[1];
        t.rot = random.nextFloat() * 16f - 8f;
        paint.setTypeface(t.face);
        paint.setTextSize(t.size);
        t.w = paint.measureText(t.text) + t.size * .22f;
        t.h = size * (1.08f + random.nextFloat() * .2f);
        Paint.FontMetrics fm = paint.getFontMetrics();
        t.ascentShift = -(fm.ascent + fm.descent) * .5f;
        t.y = (random.nextFloat() - .5f) * size * .14f;
        // Scissors never cut square: each corner lands a little off.
        float hw = t.w * .5f, hh = t.h * .5f, j = size * .08f;
        t.shape.moveTo(-hw + random.nextFloat() * j, -hh + random.nextFloat() * j);
        t.shape.lineTo(hw - random.nextFloat() * j, -hh - random.nextFloat() * j);
        t.shape.lineTo(hw + random.nextFloat() * j * .5f, hh - random.nextFloat() * j);
        t.shape.lineTo(-hw - random.nextFloat() * j * .5f, hh + random.nextFloat() * j * .5f);
        t.shape.close();
        return t;
    }

    @Override
    public void draw(Canvas canvas, int width, int height, float bandTop, float bandBottom,
                     List<? extends AliveLyricLine> lines, int focus, int dotsFor, int ms, float alpha,
                     boolean still, int linesVersion) {
        if (width <= 0 || bandBottom <= bandTop + 8f || alpha <= .003f) return;
        boolean interlude = dotsFor >= 0 && dotsFor < lines.size();
        if (!interlude && (focus < 0 || focus >= lines.size())) return;
        AliveLyricLine line = interlude ? null : lines.get(focus);
        AliveLyricLine backing = line == null ? null : line.aliveBacking();
        float bandH = bandBottom - bandTop;
        // Which part of a long line is being sung, and its own stretch of time.
        int part = 0, from = 0, to = 0, partStart = 0, partEnd = 0;
        if (line != null) {
            String text = line.aliveText();
            int[] starts = parts(text, PART_WIDTH);
            while (part + 1 < starts.length && ms >= partTime(line, starts[part + 1])) part++;
            from = starts[part];
            to = part + 1 < starts.length ? starts[part + 1] : text.length();
            partStart = partTime(line, from);
            partEnd = part + 1 < starts.length ? partTime(line, to) : line.aliveEnd();
        }
        String key = host.trackKey() + '|' + linesVersion + '|' + (interlude ? -1 : focus) + '.' + part + '|'
                + width + '|' + (int) bandTop + '|' + (int) bandBottom;
        if (!key.equals(cacheKey)) {
            int slot = interlude ? -1 - dotsFor : focus * 64 + part;
            if (slot != lastSlot) mood = Mood.read(host);
            // The old line flies off only when the song moves on, not on a seek or a resize.
            leaving.clear();
            if (!still && slot != lastSlot && Math.abs(ms - lastMs) < 500) {
                for (Tile t : tiles) if (t.shown) leaving.add(t);
                leftAt = ms;
                leftPush = push;
                leftY = pushY;
                // Loud: scatter or blow sideways. Calm: fall or peel.
                leaveStyle = Mood.pick(new Random((host.trackKey() + slot).hashCode() * 31L), 4, r -> r, mood,
                        Mood.mask(1, 2), Mood.mask(0, 3));
            }
            lastSlot = slot;
            cacheKey = key;
            tiles.clear();
            backingFrom = 0;
            thrown = false;
            lastAt = ms;
            long seed = (host.trackKey() + focus + '.' + part).hashCode();
            float size = Math.min(width * .14f, bandH * .2f);
            if (interlude) {
                layout(tiles, "\u266A \u266A \u266A", seed, width * .9f, bandTop + bandH * .5f, bandH, size);
            } else {
                boolean two = backing != null;
                layout(tiles, line.aliveText().substring(from, to), seed, width * .9f,
                        bandTop + bandH * (two ? .4f : .5f), bandH * (two ? .62f : .9f), size);
                for (Tile t : tiles) {
                    t.at += from;
                    t.wordAt += from;
                }
                // Now and then each word is thrown in whole, from its own direction.
                thrown = mood == Mood.LOUD || mood == Mood.EVEN && Math.floorMod(seed * 31, 3) == 0;
                backingFrom = tiles.size();
                if (two) layout(tiles, backing.aliveText(), seed + 1, width * .9f,
                        bandTop + bandH * .82f, bandH * .28f, size * .6f);
            }
        }
        lastMs = ms;
        float gone = (ms - leftAt) / (float) LEAVE_MS;
        if (gone >= 1f || gone < 0f) leaving.clear();
        int leftSave = canvas.save();
        canvas.scale(leftPush, leftPush, width * .5f, leftY);
        for (int i = 0; i < leaving.size(); i++) {
            Tile t = leaving.get(i);
            float dx, dy, spin, grow = 1f;
            float r = jitter(leftAt, i, 7), q = jitter(leftAt, i, 8);
            if (leaveStyle == 3) {          // peel off in reading order
                if (i >= (ms - leftAt) * leaving.size() / PEEL_MS) {
                    paste(canvas, t, width * .5f + t.x, t.y, t.rot, 1f, Math.min(1f, alpha), 0f);
                }
                continue;
            } else if (leaveStyle == 0) {   // fall off the page
                dx = r * width * .12f * gone;
                dy = gone * gone * bandH * (.6f + .3f * q);
                spin = r * 140f * gone;
            } else if (leaveStyle == 1) {   // fly every which way
                dx = (t.x * .8f + r * width * .45f) * gone;
                dy = q * bandH * .55f * gone;
                spin = q * 360f * gone;
                grow = 1f + .5f * r * gone;
            } else {                        // blown off sideways
                dx = gone * gone * width * (1f + .3f * r);
                dy = q * bandH * .12f * gone;
                spin = (60f + 60f * r) * gone;
            }
            paste(canvas, t, width * .5f + t.x + dx, t.y + dy, t.rot + spin, grow,
                    Math.min(1f, alpha) * (1f - gone * gone), 0f);
        }
        canvas.restoreToCount(leftSave);
        int count = tiles.size();
        // Held: the page creeps closer, words take turns hopping, letters get re-cut from other paper.
        int held = still ? 0 : Math.max(0, ms - lastAt - HELD_MS);
        int hop = -1;
        float lift = 0f;
        push = 1f + Math.min(.07f, held * .000025f);
        pushY = 0f;
        for (Tile t : tiles) pushY += t.y / count;
        if (held > 0 && count > 0) {
            int words = tiles.get(count - 1).word;
            hop = 1 + Math.floorMod((held / HOP_MS) * 0x9E3779B1 >>> 8, Math.max(1, words));
            int phase = held % HOP_MS;
            if (phase < 320) lift = (float) Math.sin(Math.PI * phase / 320f);
            if (held / RECUT_MS != recut) {
                recut = held / RECUT_MS;
                Random random = new Random(cacheKey.hashCode() * 31L + recut);
                for (int k = 0; k <= count / 16; k++) {
                    Tile t = tiles.get(random.nextInt(count));
                    int[] paper = PAPERS[random.nextInt(PAPERS.length)];
                    t.paper = paper[0];
                    t.ink = paper[1];
                }
            }
        }
        int latest = line == null ? lastAt : Integer.MIN_VALUE;
        int pushSave = canvas.save();
        canvas.scale(push, push, width * .5f, pushY);
        for (int i = 0; i < count; i++) {
            Tile t = tiles.get(i);
            float pop = 1f, glow = 0f, inX = 0f, inY = 0f;
            boolean stress = false;
            boolean flung = thrown && i < backingFrom;
            int index = flung ? t.wordAt : t.at;
            if (!still && line != null) {
                AliveLyricLine of = i < backingFrom ? line : backing;
                // Line-timed words stagger within their own part, not from the start of the line.
                int at = of == line && !of.aliveHasWords()
                        ? charTime(index - from, to - from, partStart, partEnd, null, null, null)
                        : charTime(index, of.aliveText().length(), of.aliveStart(), of.aliveEnd(),
                                of.aliveSylStart(), of.aliveSylEnd(), of.aliveCharEnd());
                if (leaveStyle == 3 && !leaving.isEmpty()) at = Math.max(at, leftAt + PEEL_MS);
                latest = Math.max(latest, at);
                t.shown = ms >= at;
                if (!t.shown) continue;
                int hold = holdMs(t.at, of.aliveSylStart(), of.aliveSylEnd(), of.aliveCharEnd());
                stress = hold >= STRESS_MS;
                pop = Math.min(1f, (ms - at) / (float) (stress ? POP_MS * 2 : POP_MS));
                if (flung && !still) {
                    float left = 1f - Math.min(1f, (ms - at) / (float) THROW_MS);
                    double way = jitter(0, t.word, cacheKey.hashCode()) * Math.PI;
                    float far = width * .7f * left * left * left;
                    inX = (float) Math.cos(way) * far;
                    inY = (float) Math.sin(way) * far;
                }
                // Full while the note is held, then gone in a quarter second.
                if (stress) glow = Math.max(0f, Math.min(1f, 1f - (ms - at - hold) / 250f));
            } else {
                t.shown = true;
            }
            float boil = still ? 0f : 1f;
            float up = t.word == hop ? lift : 0f;
            // Slapped down: arrives big and settles.
            paste(canvas, t, width * .5f + t.x + inX + boil * jitter(ms, i, 0) * t.size * .035f,
                    t.y + inY + boil * jitter(ms, i, 1) * t.size * .035f,
                    t.rot + boil * jitter(ms, i, 2) * 4f + up * jitter(ms, i, 3) * 9f,
                    (1f + .2f * up) * (stress ? 1.12f : 1f) * (1f + (stress ? .6f : .35f) * (1f - pop) * (1f - pop)),
                    Math.min(1f, alpha) * Math.min(1f, .4f + pop * 2f), glow);
        }
        canvas.restoreToCount(pushSave);
        lastAt = latest == Integer.MIN_VALUE ? ms : latest;
    }

    private void paste(Canvas canvas, Tile t, float x, float y, float rot, float scale, float a,
                       float glow) {
        int save = canvas.save();
        canvas.translate(x, y);
        canvas.rotate(rot);
        canvas.scale(scale, scale);
        paint.setColor(t.paper);
        paint.setAlpha((int) (255 * a));
        if (glow > 0f) {
            paint.setShadowLayer(14f * density, 0f, 0f, ((int) (210 * a * glow) << 24) | 0xFFF2D0);
        } else {
            paint.setShadowLayer(3f * density, 1f * density, 2f * density, (int) (90 * a) << 24);
        }
        canvas.drawPath(t.shape, paint);
        paint.clearShadowLayer();
        paint.setColor(t.ink);
        paint.setAlpha((int) (255 * a));
        paint.setTypeface(t.face);
        paint.setTextSize(t.size);
        canvas.drawText(t.text, 0f, t.ascentShift, paint);
        canvas.restoreToCount(save);
    }

    private int backingFrom;

    static int partTime(AliveLyricLine line, int i) {
        int length = line.aliveText().length();
        if (!line.aliveHasWords()) {
            return line.aliveStart() + (int) ((long) (line.aliveEnd() - line.aliveStart()) * i / Math.max(1, length));
        }
        return charTime(i, length, line.aliveStart(), line.aliveEnd(),
                line.aliveSylStart(), line.aliveSylEnd(), line.aliveCharEnd());
    }

    @Override
    public void drawHdr(Canvas canvas, int width, int height, float bandTop, float bandBottom,
                        List<? extends AliveLyricLine> lines, int focus, int dotsFor, int ms,
                        float alpha, int linesVersion) {
        // No HDR pass: the halo on a held note is drawn in the normal one.
    }
}
