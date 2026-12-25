// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2026 Lewewe (HyperMusicCover-Enhanced, https://github.com/Lewewe/HyperMusicCover-Enhanced)
package com.os4.alive;

import android.graphics.Canvas;
import android.graphics.DiscretePathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathEffect;
import android.graphics.Shader;
import android.graphics.Typeface;

import com.os4.musiccover.aliveapi.AliveHost;
import com.os4.musiccover.aliveapi.AliveLyricLine;
import com.os4.musiccover.aliveapi.AliveMetaphorRenderer;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Hand-made lyric video type: huge cut letters, sky-filled shouts, and small notes to one side. */
final class DoodleLyrics implements AliveMetaphorRenderer {
    static final int HUGE = 0, SKY = 1, COLUMN = 2, NOTE = 3, CASCADE = 4, ECHO = 5, CROWD = 6, SOLO = 7;
    static final int WALL = 8, SHRINK = 9, STAMP = 10, MURMUR = 11, TINY = 12;
    static final int TWICE = 13, TOWER = 14, CORNERS = 15;
    static final int STYLES = 16;
    private static final int PART_WIDTH = 24;
    private static final int ENTER_MS = 240;
    /** How a line's letters arrive. */
    private static final int POP = 0, DROP = 1, SLAM = 2, RISE = 3, SPIN = 4, ASSEMBLE = 5, ENTRIES = 6;
    private static final int LEAVE_MS = 700;
    private static final int BOIL_MS = 250;

    private static final class Glyph {
        final Path path = new Path();   // around its own centre
        int at;
        float x, y, size, rot;          // x from the screen centre
        int look, delay;               // delay: ms after its own syllable
        boolean shown, backing;
        boolean dense;                  // too many strokes to survive being cut into blocks
        Path mosaic;                    // a big letter rebuilt out of blocks: all of them, and each
        Path[] blocks;
    }

    private final float density;
    private final AliveHost host;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface heavy = Typeface.create(Typeface.DEFAULT, 900, false);
    private final Typeface thin = Typeface.create("casual", Typeface.NORMAL);
    private final List<Glyph> glyphs = new ArrayList<>();
    private final List<Glyph> leaving = new ArrayList<>();
    private final List<Glyph> kept = new ArrayList<>();   // the line before, in the other half
    private boolean paired;
    private int half, lastFocus = -2, lastPart;
    private String lastTrack = "";
    private PathEffect[] edges;
    private Shader sky;
    private String cacheKey = "";
    private int mood;
    private int entry, style, leftAt, madeAt, lastMs, lastSlot = Integer.MIN_VALUE;
    private float pace = 1f, centreY, blockH;
    private int tint = 0xFFFFFFFF;
    private boolean plain;          // exit copies skip the cut edge: too many and too small to see it
    private float enter = 1f;       // how far the letter being painted has arrived

    DoodleLyrics(float density, AliveHost host) {
        this.density = density;
        this.host = host;
        paint.setTextAlign(Paint.Align.CENTER);
    }

    /** Which lettering a line gets; roll is below STYLES. Only short CJK lines can be written downwards. */
    static int pick(int roll, int cells, boolean cjk) {
        int[] table = cells <= 12
                ? new int[]{HUGE, SKY, COLUMN, NOTE, CASCADE, ECHO, CROWD, SOLO, WALL, SHRINK, STAMP, MURMUR, TINY, TWICE, TOWER, CORNERS}
                : new int[]{HUGE, HUGE, CASCADE, NOTE, COLUMN, ECHO, SKY, CROWD, WALL, WALL, STAMP, MURMUR, TINY, TWICE, CORNERS, HUGE};
        int style = table[roll];
        return style == COLUMN && (!cjk || cells > 18) ? HUGE : style;
    }

    /** Chinese characters, kanji included, lose their strokes when rebuilt from blocks. */
    static boolean dense(String unit) {
        for (int i = 0; i < unit.length(); i += Character.charCount(unit.codePointAt(i))) {
            if (Character.UnicodeScript.of(unit.codePointAt(i)) == Character.UnicodeScript.HAN) return true;
        }
        return false;
    }

    private static boolean halfPage(int style) {
        return style == HUGE || style == NOTE || style == CASCADE || style == ECHO
                || style >= SHRINK && style <= TINY;
    }

    /** Cuts the units into rows of about equal width; returns where each row ends. */
    static int[] split(int[] cells, int rows) {
        int total = 0;
        for (int c : cells) total += c;
        rows = Math.max(1, Math.min(rows, cells.length));
        int[] ends = new int[rows];
        int i = 0, used = 0;
        for (int row = 0; row < rows; row++) {
            int target = total * (row + 1) / rows;
            // Every row takes at least one, and leaves one for each row still to come.
            do used += cells[i++];
            while (i < cells.length - (rows - row - 1) && used + cells[i] / 2 < target);
            ends[row] = i;
        }
        ends[rows - 1] = cells.length;
        return ends;
    }

    private Glyph add(String text, int at, float x, float y, float size, float rot) {
        Glyph g = new Glyph();
        paint.setTextSize(size);
        paint.getTextPath(text, 0, text.length(), 0f, -(paint.ascent() + paint.descent()) * .5f, g.path);
        g.at = at;
        g.x = x;
        g.y = y;
        g.size = size;
        g.rot = rot;
        g.look = style;
        g.dense = dense(text);
        glyphs.add(g);
        return g;
    }

    private float measure(String text, float size) {
        paint.setTextSize(size);
        return paint.measureText(text);
    }

    /** Rows of big letters, each row blown up until it spans the page. */
    private void huge(String[] units, List<Integer> at, Random random, float width, float centre, float maxH) {
        int[] cells = new int[units.length];
        int total = 0;
        for (int i = 0; i < units.length; i++) total += cells[i] = PosterLyrics.cells(units[i]);
        int[] ends = split(cells, Math.max(1, Math.min(4, Math.round((float) Math.sqrt(total / 4f)))));
        float[] sizes = new float[ends.length];
        float height = 0f;
        for (int row = 0, from = 0; row < ends.length; from = ends[row++]) {
            float wide = 0f;
            for (int i = from; i < ends[row]; i++) wide += measure(units[i], 100f) + gap(units, i, from);
            sizes[row] = Math.min(width * .92f / wide * 100f, width * .62f);
            height += sizes[row] * 1.12f;
        }
        float shrink = Math.min(1f, maxH / height);
        float y = centre - height * shrink * .5f;
        for (int row = 0, from = 0; row < ends.length; from = ends[row++]) {
            float size = sizes[row] * shrink, total2 = 0f;
            for (int i = from; i < ends[row]; i++) total2 += measure(units[i], size) + gap(units, i, from) * size / 100f;
            float x = -total2 * .5f;
            y += size * .56f;
            for (int i = from; i < ends[row]; i++) {
                float w = measure(units[i], size);
                x += gap(units, i, from) * size / 100f;
                add(units[i], at.get(i), x + w * .5f, y + (random.nextFloat() - .5f) * size * .12f,
                        size * (.92f + random.nextFloat() * .12f), random.nextFloat() * 10f - 5f);
                x += w;
            }
            y += size * .56f;
        }
        blockH = height * shrink;
    }

    /** Space before unit i at size 100: words need one, CJK characters do not. */
    private static float gap(String[] units, int i, int rowStart) {
        if (i == rowStart) return 0f;
        boolean cjk = PosterLyrics.wide(units[i].charAt(0)) && PosterLyrics.wide(units[i - 1].charAt(0));
        return cjk ? 2f : 26f;
    }

    /** Every row stretched to both edges and to its share of the height: the screen is the word. */
    private void wall(String[] units, List<Integer> at, float width, float centre, float maxH) {
        int[] cells = new int[units.length];
        int total = 0;
        for (int i = 0; i < units.length; i++) total += cells[i] = PosterLyrics.cells(units[i]);
        int[] ends = split(cells, total > 14 ? 3 : total > 4 ? 2 : 1);
        float rowH = maxH / ends.length, y = centre - maxH * .5f + rowH * .5f;
        android.graphics.Matrix stretch = new android.graphics.Matrix();
        for (int row = 0, from = 0; row < ends.length; from = ends[row++], y += rowH) {
            float wide = 0f;
            for (int i = from; i < ends[row]; i++) wide += measure(units[i], 100f) + gap(units, i, from);
            float size = Math.min(width * .96f / wide * 100f, width * .8f);
            stretch.setScale(1f, Math.max(.7f, Math.min(2.4f, rowH * .9f / size)));
            float x = -wide * size / 200f;
            for (int i = from; i < ends[row]; i++) {
                float w = measure(units[i], size);
                x += gap(units, i, from) * size / 100f;
                add(units[i], at.get(i), x + w * .5f, y, size, 0f).path.transform(stretch);
                x += w;
            }
        }
        blockH = maxH;
    }

    /** A centred stack that starts huge and gets smaller with every row. */
    private void shrink(String[] units, List<Integer> at, Random random, float width, float centre, float maxH) {
        int[] cells = new int[units.length];
        for (int i = 0; i < units.length; i++) cells[i] = PosterLyrics.cells(units[i]);
        int[] ends = split(cells, 4);
        float[] sizes = new float[ends.length];
        float height = 0f;
        for (int row = 0, from = 0; row < ends.length; from = ends[row++]) {
            float wide = 0f;
            for (int i = from; i < ends[row]; i++) wide += measure(units[i], 100f) + gap(units, i, from);
            sizes[row] = Math.min(width * .9f / wide * 100f, width * .34f * (float) Math.pow(.68, row));
            height += sizes[row] * 1.12f;
        }
        float fit = Math.min(1f, maxH / height);
        float y = centre - height * fit * .5f;
        for (int row = 0, from = 0; row < ends.length; from = ends[row++]) {
            float size = sizes[row] * fit, total = 0f;
            for (int i = from; i < ends[row]; i++) total += measure(units[i], size) + gap(units, i, from) * size / 100f;
            float x = -total * .5f + (random.nextFloat() - .5f) * width * .08f;
            y += size * .56f;
            for (int i = from; i < ends[row]; i++) {
                float w = measure(units[i], size);
                x += gap(units, i, from) * size / 100f;
                add(units[i], at.get(i), x + w * .5f, y, size, random.nextFloat() * 8f - 4f);
                x += w;
            }
            y += size * .56f;
        }
        blockH = height * fit;
    }

    /** Tall slanted black letters, as if printed across a blanket. */
    private void stamp(String[] units, List<Integer> at, Random random, float width, float centre, float maxH) {
        int first = glyphs.size();
        huge(units, at, random, width * 1.15f, centre, maxH / 1.3f);
        android.graphics.Matrix lean = new android.graphics.Matrix();
        lean.setScale(.8f, 1.3f);
        lean.postSkew(-.18f, 0f);
        for (int i = first; i < glyphs.size(); i++) {
            Glyph g = glyphs.get(i);
            g.path.transform(lean);
            g.x *= .8f;
            g.y = centre + (g.y - centre) * 1.3f - g.x * .07f;
            g.rot = -4f;
        }
        blockH *= 1.3f;
    }

    /** The whole line big on top, and again below once it has sunk in. */
    private void twice(String[] units, List<Integer> at, long seed, float width, float bandTop, float h) {
        huge(units, at, new Random(seed), width * .94f, bandTop + h * .27f, h * .44f);
        int again = glyphs.size();
        for (int i = 0; i < again; i++) glyphs.get(i).x -= width * .025f;
        huge(units, at, new Random(seed), width * .94f, bandTop + h * .75f, h * .44f);
        for (int i = again; i < glyphs.size(); i++) {
            glyphs.get(i).x += width * .025f;
            glyphs.get(i).delay = 600;
        }
    }

    /** One unit per row, down the middle, each smaller than the one above. */
    private void tower(String[] units, List<Integer> at, Random random, float width, float centre, float maxH) {
        float sum = 0f, step = 1f;
        for (int i = 0; i < units.length; i++, step *= .82f) sum += step * 1.08f;
        float size = Math.min(width * .42f, maxH / sum);
        float y = centre - sum * size * .5f;
        for (int i = 0; i < units.length; i++) {
            float own = size * (float) Math.pow(.82, i);
            float w = measure(units[i], own);
            y += own * .54f;
            add(units[i], at.get(i), (random.nextFloat() - .5f) * own * .12f, y,
                    own * Math.min(1f, width * .9f / w), random.nextFloat() * 8f - 4f);
            y += own * .54f;
        }
    }

    /** The first word huge in one corner, the rest left small far below. */
    private void corners(String[] units, List<Integer> at, Random random, float width, float bandTop, float h) {
        int head = units.length > 2 && PosterLyrics.wide(units[0].charAt(0)) ? 2 : 1;
        if (head >= units.length) {
            huge(units, at, random, width, bandTop + h * .5f, h * .9f);
            return;
        }
        float size = Math.min(width * .4f, h * .34f), total = 0f;
        for (int i = 0; i < head; i++) total += measure(units[i], size);
        size *= Math.min(1f, width * .7f / total);
        float side = random.nextBoolean() ? 1f : -1f, x = -width * .46f;
        if (side > 0f) x = width * .46f - total * Math.min(1f, width * .7f / total);
        float y = bandTop + size * .7f;
        for (int i = 0; i < head; i++) {
            float w = measure(units[i], size);
            add(units[i], at.get(i), x + w * .5f, y + i * size * .22f, size, random.nextFloat() * 14f - 7f);
            x += w;
        }
        String[] rest = java.util.Arrays.copyOfRange(units, head, units.length);
        note(rest, at.subList(head, at.size()), random, width * .8f, bandTop + h * .84f, width * .09f);
        for (int i = head; i < glyphs.size(); i++) glyphs.get(i).x -= side * width * .08f;
    }

    /** Rows stepping down to the left, each led by one oversized letter. */
    private void cascade(String[] units, List<Integer> at, Random random, float width, float centre, float maxH) {
        List<int[]> rows = new ArrayList<>();
        int first = 0, used = 0;
        for (int i = 0; i < units.length; i++) {
            int cells = PosterLyrics.cells(units[i]);
            if (i > first && used + cells > 7) {
                rows.add(new int[]{first, i});
                first = i;
                used = 0;
            }
            used += cells;
        }
        rows.add(new int[]{first, units.length});
        float size = Math.min(width * .2f, maxH / (rows.size() * 1.35f));
        float y = centre - (rows.size() - 1) * size * .65f;
        for (int k = 0; k < rows.size(); k++, y += size * 1.3f) {
            int from = rows.get(k)[0], to = rows.get(k)[1];
            float total = 0f;
            for (int i = from; i < to; i++) total += measure(units[i], size * (i == from ? 1.4f : 1f)) + size * .1f;
            float fit = Math.min(1f, width * .82f / total);
            total *= fit;
            float slide = rows.size() == 1 ? .5f : 1f - k / (float) (rows.size() - 1);
            float x = -width * .46f + (width * .92f - total) * slide;
            for (int i = from; i < to; i++) {
                float own = size * fit * (i == from ? 1.4f : 1f);
                float w = measure(units[i], own);
                add(units[i], at.get(i), x + w * .5f, y + (i - from) * size * .14f, own,
                        random.nextFloat() * 14f - 7f);
                x += w + size * fit * .1f;
            }
        }
        blockH = rows.size() * size * 1.3f;
    }

    /** A handwritten copy of the whole line, arriving a little after it. */
    private void scribble(String[] units, List<Integer> at, Random random, float width, float y, float size,
                          int delay) {
        int first = glyphs.size();
        paint.setTypeface(thin);
        note(units, at, random, width, y, size);
        for (int i = first; i < glyphs.size(); i++) {
            glyphs.get(i).look = NOTE;
            glyphs.get(i).delay = delay;
        }
        paint.setTypeface(heavy);
    }

    private void column(String[] units, List<Integer> at, Random random, float width, float centre, float maxH) {
        float size = Math.min(width * .26f, maxH / (units.length * 1.02f));
        float y = centre - (units.length - 1) * size * .51f;
        for (int i = 0; i < units.length; i++, y += size * 1.02f) {
            float w = measure(units[i], size);
            add(units[i], at.get(i), (random.nextFloat() - .5f) * size * .14f, y,
                    w > size * 1.2f ? size * size * 1.2f / w : size, random.nextFloat() * 8f - 4f);
        }
    }

    /** A small note off to one side, as if scribbled beside the picture. */
    private void note(String[] units, List<Integer> at, Random random, float width, float centreY, float size) {
        float total = -size * .3f;
        for (String unit : units) {
            boolean cjk = PosterLyrics.wide(unit.charAt(0));
            total += measure(unit, size) + size * (cjk ? .06f : .3f);
        }
        float fit = Math.min(1f, width * .9f / total);
        size *= fit;
        total *= fit;
        float spare = width * .9f - total;
        float x = -width * .45f + (random.nextBoolean() ? spare * .1f : spare * .9f);
        for (int i = 0; i < units.length; i++) {
            float w = measure(units[i], size);
            add(units[i], at.get(i), x + w * .5f, centreY + (random.nextFloat() - .5f) * size * .25f, size,
                    random.nextFloat() * 8f - 4f);
            x += w + size * (PosterLyrics.wide(units[i].charAt(0)) ? .06f : .3f);
        }
    }

    private void set(String text, long seed, float width, float bandTop, float h) {
        List<Integer> at = new ArrayList<>();
        String[] units = PosterLyrics.units(text, at);
        if (units.length == 0) return;
        Random random = new Random(seed);
        int cells = PosterLyrics.cells(text);
        boolean cjk = PosterLyrics.wide(units[0].charAt(0));
        style = Mood.pick(random, STYLES, roll -> pick(roll, cells, cjk), mood,
                Mood.mask(HUGE, WALL, STAMP, CROWD, TOWER, TWICE, SHRINK, COLUMN),
                Mood.mask(NOTE, SOLO, TINY, MURMUR, CORNERS, ECHO, CASCADE, SKY));
        // Big rows and notes leave room for the line before; the sky and the column take the page.
        if (halfPage(style)) {
            h *= .49f;
            bandTop += half * h * 1.04f;
        }
        centreY = bandTop + h * .5f;
        blockH = h * .5f;
        if (style == NOTE) {
            paint.setTypeface(thin);
            note(units, at, random, width, bandTop + h * (.18f + .64f * random.nextFloat()), width * .075f);
            return;
        }
        if (style == MURMUR) {
            // Said large by hand, then again under the breath.
            paint.setTypeface(thin);
            note(units, at, random, width, bandTop + h * .4f, width * .13f);
            for (Glyph g : glyphs) g.look = NOTE;
            scribble(units, at, new Random(seed + 1), width, bandTop + h * .72f, width * .05f, 450);
            return;
        }
        paint.setTypeface(heavy);
        if (style == TINY) {
            note(units, at, random, width, centreY, width * .065f);
            for (Glyph g : glyphs) g.look = HUGE;
        } else if (style == TWICE) twice(units, at, seed, width, bandTop, h);
        else if (style == TOWER) tower(units, at, random, width, centreY, h * .94f);
        else if (style == CORNERS) corners(units, at, random, width, bandTop, h);
        else if (style == WALL) wall(units, at, width, centreY, h * .94f);
        else if (style == SHRINK) shrink(units, at, random, width, centreY, h * .94f);
        else if (style == STAMP) stamp(units, at, random, width, centreY, h * .9f);
        else if (style == COLUMN) column(units, at, random, width, centreY, h * .92f);
        else if (style == CASCADE) cascade(units, at, random, width, centreY, h * .94f);
        else if (style == ECHO) {
            huge(units, at, random, width, bandTop + h * .38f, h * .68f);
            scribble(units, at, random, width, bandTop + h * .86f, width * .06f, 320);
        } else if (style == CROWD) {
            huge(units, at, random, width * .9f, centreY, h * .3f);
            float[] rows = {.06f, .93f, .2f, .79f};
            for (int copy = 0; copy < rows.length; copy++) {
                scribble(units, at, new Random(seed + copy), width, bandTop + h * rows[copy], width * .055f,
                        140 * (copy + 1));
            }
        } else if (style == SOLO) {
            for (int i = 0; i < units.length; i++) {
                float w = measure(units[i], width * .7f);
                add(units[i], at.get(i), (random.nextFloat() - .5f) * width * .1f, centreY,
                        width * .7f * Math.min(1f, width * .88f / w), random.nextFloat() * 10f - 5f);
            }
        }
        // The sky grows while it is sung, so it starts with room to grow into.
        else huge(units, at, random, style == SKY ? width * .86f : width, centreY, h * (style == SKY ? .7f : .92f));
        if (style == SKY) {
            sky = new LinearGradient(0f, centreY - blockH * .5f, 0f, centreY + blockH * .5f,
                    0xFF0B5FC4, 0xFF86C6FF, Shader.TileMode.CLAMP);
        }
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
        int part = 0, from = 0, to = 0, partStart = 0, partEnd = 0;
        if (line != null) {
            String text = line.aliveText();
            int[] starts = CutoutLyrics.parts(text, PART_WIDTH);
            while (part + 1 < starts.length && ms >= CutoutLyrics.partTime(line, starts[part + 1])) part++;
            from = starts[part];
            to = part + 1 < starts.length ? starts[part + 1] : text.length();
            partStart = CutoutLyrics.partTime(line, from);
            partEnd = part + 1 < starts.length ? CutoutLyrics.partTime(line, to) : line.aliveEnd();
        }
        String key = host.trackKey() + '|' + linesVersion + '|' + (interlude ? -1 : focus) + '.' + part + '|'
                + width + '|' + (int) bandTop + '|' + (int) bandBottom;
        if (edges == null) {
            // Two slightly different scissor edges, swapped to make the paper tremble.
            edges = new PathEffect[]{new DiscretePathEffect(7f * density, 1.3f * density),
                    new DiscretePathEffect(9f * density, 1.3f * density)};
        }
        if (!key.equals(cacheKey)) {
            int slot = interlude ? -1 - dotsFor : focus * 64 + part;
            if (slot != lastSlot) mood = Mood.read(host);
            leaving.clear();
            boolean moved = !still && slot != lastSlot && Math.abs(ms - lastMs) < 500;
            List<Glyph> before = new ArrayList<>(glyphs);
            String track = host.trackKey();
            boolean next = moved && track.equals(lastTrack) && backing == null && !interlude
                    && (focus == lastFocus + 1 && part == 0 || focus == lastFocus && part == lastPart + 1);
            boolean may = next && paired;
            half = may ? 1 - half : 0;
            lastFocus = interlude ? -2 : focus;
            lastPart = part;
            lastTrack = track;
            lastSlot = slot;
            cacheKey = key;
            glyphs.clear();
            madeAt = ms;
            pace = PosterLyrics.pace(interlude ? 5000 : partEnd - partStart);
            entry = Mood.pick(new Random(focus * 31L + part + host.trackKey().hashCode()), ENTRIES, r -> r, mood,
                    Mood.mask(DROP, SLAM, SPIN), Mood.mask(POP, RISE, ASSEMBLE));
            long seed = (host.trackKey() + focus + '.' + part).hashCode() * 2654435761L;
            if (interlude) {
                style = NOTE;
                paint.setTypeface(thin);
                note(new String[]{"\u266A", "\u266A", "\u266A"}, java.util.Arrays.asList(0, 0, 0),
                        new Random(seed), width, bandTop + bandH * .5f, width * .09f);
                paired = false;
            } else {
                set(line.aliveText().substring(from, to), seed, width, bandTop,
                        bandH * (backing == null ? 1f : .8f));
                for (Glyph g : glyphs) g.at += from;
                paired = backing == null && halfPage(style);
                if (backing != null) {
                    int first = glyphs.size();
                    List<Integer> at = new ArrayList<>();
                    String[] units = PosterLyrics.units(backing.aliveText(), at);
                    paint.setTypeface(thin);
                    if (units.length > 0) {
                        note(units, at, new Random(seed + 1), width, bandTop + bandH * .9f, width * .055f);
                    }
                    for (int i = first; i < glyphs.size(); i++) glyphs.get(i).backing = true;
                }
            }
            boolean stay = may && paired;
            if (moved) {
                if (!stay) for (Glyph g : before) if (g.shown) leaving.add(g);
                leaving.addAll(kept);
                leftAt = ms;
            }
            kept.clear();
            if (stay) for (Glyph g : before) if (g.shown) kept.add(g);
        }
        lastMs = ms;
        float a = Math.min(1f, alpha);
        int boil = still ? 0 : Math.floorMod(ms / BOIL_MS, 2);
        for (int i = 0; i < kept.size(); i++) paintGlyph(canvas, kept.get(i), width, 1f, a * .8f, boil, kept.get(i).look);
        float gone = (ms - leftAt) / (LEAVE_MS * pace);
        if (gone >= 0f && gone < 1f && !leaving.isEmpty()) leave(canvas, width, bandTop, bandH, gone, a);
        int frame = still ? 0 : Math.floorMod(ms / BOIL_MS, 2);
        int save = canvas.save();
        if (style == SKY && !still) {
            float grow = 1f + .14f * Math.min(1f, Math.max(0f, ms - madeAt) / (3000f * pace));
            canvas.scale(grow, grow, width * .5f, centreY);
        }
        Glyph solo = null;
        float soloPop = 1f;
        for (int i = 0; i < glyphs.size(); i++) {
            Glyph g = glyphs.get(i);
            float pop = 1f;
            if (!still && line != null) {
                AliveLyricLine of = g.backing ? backing : line;
                int at = of == line && !of.aliveHasWords()
                        ? CutoutLyrics.charTime(g.at - from, to - from, partStart, partEnd, null, null, null)
                        : CutoutLyrics.charTime(g.at, of.aliveText().length(), of.aliveStart(), of.aliveEnd(),
                                of.aliveSylStart(), of.aliveSylEnd(), of.aliveCharEnd());
                at += (int) (g.delay * pace);
                g.shown = ms >= at;
                if (!g.shown) continue;
                pop = Math.min(1f, (ms - at) / (ENTER_MS * pace));
            } else {
                g.shown = true;
            }
            if (g.look == SOLO && !g.backing) {
                // One letter at a time: the newest takes the place of the one before.
                if (solo != null) solo.shown = false;
                solo = g;
                soloPop = pop;
                continue;
            }
            arrive(canvas, g, width, pop, a, frame, g.backing ? NOTE : g.look);
        }
        if (solo != null) arrive(canvas, solo, width, soloPop, a, frame, SOLO);
        canvas.restoreToCount(save);
    }

    private void arrive(Canvas canvas, Glyph g, int width, float pop, float a, int frame, int look) {
        float left = (1f - pop) * (1f - pop), x = width * .5f + g.x, scale = 1f;
        int save = canvas.save();
        switch (entry) {
            case DROP:
                canvas.translate(0f, -left * g.size * 1.5f);
                break;
            case SLAM:
                scale = 1f + 1.4f * left;
                a *= pop;
                break;
            case RISE:
                canvas.scale(1f, Math.max(.02f, 1f - left), x, g.y + g.size * .5f);
                break;
            case SPIN:
                canvas.rotate(-110f * left, x, g.y);
                scale = 1f - .8f * left;
                break;
            case ASSEMBLE:
                enter = pop;
                break;
            default:
                scale = 1f + .5f * left;
        }
        paintGlyph(canvas, g, width, scale, a, frame, look);
        enter = 1f;
        canvas.restoreToCount(save);
    }

    private static final int GRID = 64;

    /** Traces a big letter onto a grid and builds it again out of shapes. */
    private void build(Glyph g) {
        android.graphics.RectF box = new android.graphics.RectF();
        g.path.computeBounds(box, true);
        float cell = Math.max(1f, Math.max(box.width(), box.height())) / (GRID - 4);
        float left = box.centerX() - GRID * cell * .5f, top = box.centerY() - GRID * cell * .5f;
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(GRID, GRID,
                android.graphics.Bitmap.Config.ALPHA_8);
        Canvas draw = new Canvas(bitmap);
        draw.scale(1f / cell, 1f / cell);
        draw.translate(-left, -top);
        fill(draw, g.path, 0f, 0xFF000000, 1f);
        boolean[][] ink = new boolean[GRID][GRID];
        for (int y = 0; y < GRID; y++) {
            for (int x = 0; x < GRID; x++) ink[y][x] = android.graphics.Color.alpha(bitmap.getPixel(x, y)) > 110;
        }
        bitmap.recycle();
        if (g.dense) {
            slit(g, ink, cell, left, top);
            return;
        }
        List<float[]> shapes = ShapeLetters.shapes(ink, (long) (g.x * 31f + g.y));
        android.graphics.Matrix place = new android.graphics.Matrix();
        place.setScale(cell, cell);
        place.postTranslate(left, top);
        Paint slit = new Paint();
        slit.setStyle(Paint.Style.STROKE);
        slit.setStrokeWidth(1.3f * cell);
        g.mosaic = new Path();
        g.blocks = new Path[shapes.size()];
        Path taken = new Path();
        for (int i = 0; i < g.blocks.length; i++) {
            float[] p = shapes.get(i);
            Path block = new Path();
            block.moveTo(p[0], p[1]);
            for (int k = 2; k < p.length; k += 2) block.lineTo(p[k], p[k + 1]);
            block.close();
            block.transform(place);
            // Trimmed back from the blocks already down, so a slit shows between them.
            Path free = new Path(block);
            free.op(taken, Path.Op.DIFFERENCE);
            Path edge = new Path();
            slit.getFillPath(block, edge);
            taken.op(block, Path.Op.UNION);
            taken.op(edge, Path.Op.UNION);
            g.blocks[i] = free;
            g.mosaic.addPath(free);
        }
    }

    /** A dense character keeps its own shape, slit where its strokes meet so it still reads. */
    private void slit(Glyph g, boolean[][] ink, float cell, float left, float top) {
        paint.setStyle(Paint.Style.FILL_AND_STROKE);
        paint.setStrokeWidth(g.size * .02f);
        g.mosaic = new Path();
        paint.getFillPath(g.path, g.mosaic);
        paint.setStyle(Paint.Style.FILL);
        for (float[] j : ShapeLetters.joints(ink)) {
            float d = Math.max(.001f, (float) Math.hypot(j[2], j[3]));
            float ax = j[2] / d * .5f, ay = j[3] / d * .5f;           // half the gap, along the stroke
            float bx = -j[3] / d * j[4], by = j[2] / d * j[4];        // half the cut, across it
            Path gap = new Path();
            gap.moveTo(left + (j[0] - ax - bx) * cell, top + (j[1] - ay - by) * cell);
            gap.lineTo(left + (j[0] + ax - bx) * cell, top + (j[1] + ay - by) * cell);
            gap.lineTo(left + (j[0] + ax + bx) * cell, top + (j[1] + ay + by) * cell);
            gap.lineTo(left + (j[0] - ax + bx) * cell, top + (j[1] - ay + by) * cell);
            gap.close();
            g.mosaic.op(gap, Path.Op.DIFFERENCE);
        }
        g.blocks = new Path[]{g.mosaic};
    }

    private void chunk(Canvas canvas, Path path, float grow, float a, int frame) {
        paint.setPathEffect(plain ? null : edges[frame]);
        canvas.translate(2f * density, 4f * density);
        fill(canvas, path, grow, 0xFF101C36, a * .45f);
        canvas.translate(-2f * density, -4f * density);
        fill(canvas, path, grow, tint, a);
        paint.setPathEffect(null);
    }

    /** The ways the video throws a line away; which one follows from when it left. */
    private void leave(Canvas canvas, int width, float bandTop, float bandH, float gone, float a) {
        Random random = new Random(leftAt * 2654435761L);
        float cx = width * .5f, cy = bandTop + bandH * .5f;
        plain = true;
        // Loud: scatter, rain, flood. Calm: wash, suck in, scroll off.
        switch (Mood.pick(random, 6, r -> r, mood, Mood.mask(0, 1, 3), Mood.mask(2, 4, 5))) {
            case 0: // little copies scattered over the page
                for (int copy = 0; copy < 6; copy++) {
                    ghost(canvas, width, (random.nextFloat() - .5f) * width * .7f,
                            (random.nextFloat() - .5f) * bandH * .8f, .3f, cy, a * .7f * (1f - gone));
                }
                break;
            case 1: // a shower of tiny copies falling away
                for (int copy = 0; copy < 16; copy++) {
                    float fall = gone * gone * bandH * (.3f + random.nextFloat() * .5f);
                    ghost(canvas, width, (random.nextFloat() - .5f) * width * .9f,
                            (random.nextFloat() - .7f) * bandH * .8f + fall, .22f, cy, a * .8f * (1f - gone));
                }
                break;
            case 2: // washed out in pastel light
                int[] wash = {0xFFBFFFE8, 0xFFFFF6B0, 0xFFFFC2EE, 0xFFD6E4FF};
                tint = wash[(int) (gone * 8f) % wash.length];
                ghost(canvas, width, 0f, 0f, 1f + .15f * gone, cy, a * (1f - gone));
                tint = 0xFFFFFFFF;
                break;
            case 3: // rows of copies flooding across from one side
                float side = random.nextBoolean() ? 1f : -1f;
                for (int row = 0; row < 5; row++) {
                    float run = side * width * (1.3f - 2.6f * gone + .12f * (row % 2));
                    for (int column = -1; column <= 1; column++) {
                        ghost(canvas, width, run + column * width * .3f, (row - 2) * bandH * .19f, .28f, cy,
                                a * .85f);
                    }
                }
                break;
            case 4: // sucked into the middle
                ghost(canvas, width, 0f, 0f, 1f - gone * gone, cy, a * (1f - .5f * gone));
                break;
            default: // scrolled off the top
                ghost(canvas, width, 0f, -gone * gone * bandH, 1f, cy, a * (1f - gone));
        }
        plain = false;
    }

    private void ghost(Canvas canvas, int width, float dx, float dy, float scale, float cy, float a) {
        if (scale <= .01f) return;
        int save = canvas.save();
        canvas.translate(dx, dy);
        canvas.scale(scale, scale, width * .5f, cy);
        for (int i = 0; i < leaving.size(); i++) {
            Glyph old = leaving.get(i);
            paintGlyph(canvas, old, width, 1f, a, 0, old.look == SKY ? HUGE : old.look);
        }
        canvas.restoreToCount(save);
    }

    private void paintGlyph(Canvas canvas, Glyph g, int width, float scale, float a, int frame, int look) {
        int save = canvas.save();
        float x = width * .5f + g.x;
        if (look == SKY) {
            // Placed by moving the path, not the canvas, so one sky runs through every letter.
            Path placed = new Path(g.path);
            android.graphics.Matrix m = new android.graphics.Matrix();

            m.postScale(scale, scale);
            m.postRotate(g.rot);
            m.postTranslate(x, g.y);
            placed.transform(m);
            paint.setPathEffect(plain ? null : edges[frame]);
            fill(canvas, placed, g.size * .09f, 0xFFF4FAFF, a);
            paint.setShader(sky);
            fill(canvas, placed, g.size * .02f, 0xFF000000, a);
            paint.setShader(null);
            paint.setPathEffect(null);
            canvas.clipPath(placed);
            Random random = new Random((long) (x * 31 + g.y));
            paint.setColor(0xFFFFFFFF);
            paint.setAlpha((int) (235 * a));
            for (int cloud = 0; cloud < 2; cloud++) {
                float cx = x + (random.nextFloat() - .5f) * g.size, cy = g.y + (random.nextFloat() - .5f) * g.size * .9f;
                for (int puff = -1; puff <= 1; puff++) {
                    canvas.drawCircle(cx + puff * g.size * .11f, cy - (puff == 0 ? g.size * .05f : 0f),
                            g.size * (puff == 0 ? .12f : .085f), paint);
                }
            }
        } else {
            canvas.translate(x, g.y);
            canvas.rotate(g.rot);
            canvas.scale(scale, scale);
            if (look == NOTE) {
                canvas.translate(0f, frame * .8f * density);
                fill(canvas, g.path, .6f * density, tint, a);
            } else if (look == STAMP) {
                paint.setPathEffect(plain ? null : edges[frame]);
                fill(canvas, g.path, g.size * .13f, tint, a);
                fill(canvas, g.path, g.size * .045f, 0xFF101014, a);
                paint.setPathEffect(null);
            } else if (g.size < 56f * density) {
                // Too small for blocks to read: solid letters.
                chunk(canvas, g.path, g.size * .07f, a, frame);
            } else {
                if (g.mosaic == null) build(g);
                if (enter >= 1f) {
                    chunk(canvas, g.mosaic, 0f, a, frame);
                } else {
                    // Assembling: every block flies in from its own direction.
                    float loose = (1f - enter) * (1f - enter) * g.size;
                    Random random = new Random((long) (g.x * 31f + g.y));
                    for (Path piece : g.blocks) {
                        int moved = canvas.save();
                        canvas.translate((random.nextFloat() - .5f) * loose * 1.6f,
                                (random.nextFloat() - .5f) * loose * 1.6f);
                        chunk(canvas, piece, 0f, a, frame);
                        canvas.restoreToCount(moved);
                    }
                }
            }
        }
        canvas.restoreToCount(save);
    }

    /** Fill plus a stroke of the same colour: the stroke is what makes the letters chunky. */
    private void fill(Canvas canvas, Path path, float grow, int color, float a) {
        paint.setStyle(Paint.Style.FILL_AND_STROKE);
        paint.setStrokeWidth(grow);
        paint.setColor(color);
        paint.setAlpha((int) (255 * a));
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    @Override
    public void drawHdr(Canvas canvas, int width, int height, float bandTop, float bandBottom,
                        List<? extends AliveLyricLine> lines, int focus, int dotsFor, int ms,
                        float alpha, int linesVersion) {
        // No HDR pass: flat paper colours.
    }
}
