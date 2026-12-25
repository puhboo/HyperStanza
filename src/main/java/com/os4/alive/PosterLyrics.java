// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2026 Lewewe (HyperMusicCover-Enhanced, https://github.com/Lewewe/HyperMusicCover-Enhanced)
package com.os4.alive;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

import com.os4.musiccover.aliveapi.AliveHost;
import com.os4.musiccover.aliveapi.AliveLyricLine;
import com.os4.musiccover.aliveapi.AliveMetaphorRenderer;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Music-video poster type: each line is set huge at the sides, around a circle, or small and spaced. */
final class PosterLyrics implements AliveMetaphorRenderer {
    private static final int OUTLINE_MS = 120;
    private static final int LEAVE_MS = 350;
    private static final int STRESS_MS = 900;
    private static final int PART_WIDTH = 26;
    static final int SIDES = 0, ARC = 1, GIANT = 2, WALL = 3, STRIPS = 4, STAIRS = 5, HERO = 6,
            COLUMNS = 7, RING = 8;
    /** Fill, extrusion. */
    private static final int[][] INKS = {
            {0xFFFF9444, 0xFF15579E}, {0xFF3D93E6, 0xFF0D2F66},
            {0xFFEDE3EC, 0xFF1F7FD0}, {0xFF14110F, 0xFF2389DA},
            {0xFFFF6FA5, 0xFF5A1650}, {0xFFFFD23F, 0xFFB03A12},
            {0xFF46D6B0, 0xFF0E4B52}, {0xFFF2503F, 0xFF4A0F24},
            {0xFFA98BFF, 0xFF26145E}, {0xFFC9F25A, 0xFF1E5B2A}};

    private static final class Glyph {
        String text;
        int at;
        float x, y, size, rot;   // x from the screen centre, y of the glyph centre
        int ink;
        boolean shown, backing;
    }

    private final float density;
    private final AliveHost host;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<Glyph> glyphs = new ArrayList<>();
    private List<Glyph> leaving = new ArrayList<>();
    private final List<Glyph> kept = new ArrayList<>(); // the line before, left on the page
    private int lastFocus = -2, lastPart;
    private String lastTrack = "";
    private String cacheKey = "";
    // The circle a curved line bends around: radius (0 when there is none) and centre height.
    private float ring, ringY, leftRing, leftRingY;
    private float pace = 1f;
    private int ringAt;
    // The full circle of type turns; its leaving copy keeps the angle it had.
    private boolean turning, leftTurning;
    private float turn, leftTurn;
    // The wall and the label strips are drawn straight from the text, not from glyphs.
    private int flat = -1, flatAt;
    private String flatText = "";
    private float flatTop, flatH;
    private int mood;
    private int ink, leftInk, leftAt, lastMs, lastSlot = Integer.MIN_VALUE;

    /** How long the animations take against their normal length: a 3 s line rushes, a 7 s line lingers. */
    static float pace(int lineMs) {
        return .5f + .9f * Math.max(0f, Math.min(1f, (lineMs - 3000) / 4000f));
    }

    PosterLyrics(float density, AliveHost host) {
        this.density = density;
        this.host = host;
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, 900, false));
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    /** How many leading units make up the first half by width; at least one stays on each side. */
    static int half(String[] units) {
        int total = 0;
        for (String u : units) total += cells(u);
        int used = 0, n = 0;
        while (n < units.length - 1 && used + cells(units[n]) / 2 < total / 2) used += cells(units[n++]);
        return Math.max(1, n);
    }

    static int cells(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) n += wide(s.charAt(i)) ? 2 : 1;
        return n;
    }

    static boolean wide(int c) {
        Character.UnicodeScript s = Character.UnicodeScript.of(c);
        return s == Character.UnicodeScript.HAN || s == Character.UnicodeScript.HIRAGANA
                || s == Character.UnicodeScript.KATAKANA;
    }

    /** Words, with CJK split into single characters; offsets go to at. */
    static String[] units(String text, List<Integer> at) {
        List<String> out = new ArrayList<>();
        int start = -1;
        for (int i = 0; i <= text.length(); i++) {
            boolean space = i == text.length() || Character.isWhitespace(text.charAt(i));
            boolean single = !space && wide(text.charAt(i));
            if (start >= 0 && (space || single)) {
                out.add(text.substring(start, i));
                at.add(start);
                start = -1;
            }
            if (single) {
                out.add(text.substring(i, i + 1));
                at.add(i);
            } else if (!space && start < 0) {
                start = i;
            }
        }
        return out.toArray(new String[0]);
    }

    private Glyph add(String text, int at, float x, float y, float size, float rot) {
        Glyph g = new Glyph();
        g.text = text;
        g.at = at;
        g.x = x;
        g.y = y;
        g.size = size;
        g.rot = rot;
        g.ink = ink;
        glyphs.add(g);
        return g;
    }

    private float measure(String text, float size) {
        paint.setTextSize(size);
        return paint.measureText(text);
    }

    /** Two stacks at the screen edges: CJK runs downwards, other words take a row each. */
    private void sides(String[] units, List<Integer> at, Random random, float width, float top, float h) {
        int cut = half(units);
        for (int side = 0; side < 2; side++) {
            int from = side == 0 ? 0 : cut, to = side == 0 ? cut : units.length;
            if (from >= to) continue;
            // The first unit of a stack is the big one.
            float size = Math.min(width * .3f, h * .9f / (.4f + .92f * (to - from)));
            // Short stacks open up to fill the page from top to bottom.
            float air = Math.min(size * .9f, Math.max(0f, h * .88f - size * (.4f + .92f * (to - from)))
                    / Math.max(1, to - from - 1));
            float y = top + h * (side == 0 ? .02f : .1f);
            if (side == 1 && random.nextBoolean()) ink = (ink + 1 + random.nextInt(INKS.length - 1)) % INKS.length;
            for (int i = from; i < to; i++) {
                float s = i == from ? size * 1.35f : size * (.82f + random.nextFloat() * .16f);
                float w = measure(units[i], s);
                if (w > width * .48f) {
                    s *= width * .48f / w;
                    w = width * .48f;
                }
                float inset = width * (.04f + random.nextFloat() * .05f) + w * .5f;
                add(units[i], at.get(i), side == 0 ? inset - width * .5f : width * .5f - inset,
                        y + s * .5f, s, random.nextFloat() * 12f - 6f);
                y += s * 1.02f + air;
            }
        }
    }

    /** Which layout a line gets; roll is 0..7. */
    static int pick(int roll, int cells, int units, boolean cjk, boolean separable) {
        if (cells <= 14) {
            int[] table = {GIANT, SIDES, WALL, HERO, STAIRS, GIANT, WALL, HERO};
            int style = table[roll];
            return units < 2 && (style == SIDES || style == HERO || style == STAIRS) ? GIANT : style;
        }
        int[] table = {GIANT, ARC, STRIPS, SIDES, STAIRS, HERO, COLUMNS, RING};
        int style = table[roll];
        // Only scripts whose letters stand alone can bend; only CJK is written downwards.
        if (!separable && (style == ARC || style == RING)) return SIDES;
        return !cjk && style == COLUMNS ? STAIRS : style;
    }

    /** Short steps going down to the right, all on the same slant. */
    private void stairs(String[] units, List<Integer> at, float width, float top, float h) {
        List<int[]> steps = new ArrayList<>();
        int first = 0, used = 0;
        for (int i = 0; i < units.length; i++) {
            if (i > first && used + cells(units[i]) > 8) {
                steps.add(new int[]{first, i});
                first = i;
                used = 0;
            }
            used += cells(units[i]);
        }
        steps.add(new int[]{first, units.length});
        float size = Math.min(width * .17f, h * .7f / (steps.size() * 1.3f));
        float step = Math.min(size * 2.1f, h * .8f / steps.size());
        float y = top + h * .5f - step * (steps.size() - 1) * .5f;
        for (int k = 0; k < steps.size(); k++, y += step) {
            float total = 0f, fit = size;
            for (int i = steps.get(k)[0]; i < steps.get(k)[1]; i++) total += measure(units[i], size) + size * .1f;
            if (total > width * .8f) {
                fit *= width * .8f / total;
                total = width * .8f;
            }
            float slide = steps.size() == 1 ? .5f : k / (float) (steps.size() - 1);
            float x = -width * .46f + (width * .92f - total) * slide;
            for (int i = steps.get(k)[0]; i < steps.get(k)[1]; i++) {
                float w = measure(units[i], fit) + fit * .1f;
                add(units[i], at.get(i), x + w * .5f, y - (x + w * .5f) * .14f, fit, -8f);
                x += w;
            }
        }
    }

    /** One part of the line enormous, what comes before it above and what follows below. */
    private void hero(String[] units, List<Integer> at, float width, float top, float h) {
        int from = 0, to = 1;
        if (wide(units[0].charAt(0))) {
            to = units.length;
            from = Math.max(0, to - 3);
        } else {
            for (int i = 1; i < units.length; i++) if (cells(units[i]) > cells(units[from])) from = i;
            to = from + 1;
        }
        part(units, at, from, to, width * .96f, top + h * .5f, h * .4f, width * .42f);
        part(units, at, 0, from, width * .8f, top + h * .15f, h * .24f, width * .12f);
        part(units, at, to, units.length, width * .8f, top + h * .85f, h * .24f, width * .12f);
    }

    private void part(String[] units, List<Integer> at, int from, int to, float width, float centreY,
                      float maxH, float size) {
        if (from >= to) return;
        rows(java.util.Arrays.copyOfRange(units, from, to), at.subList(from, to), width, centreY, maxH,
                size, false);
    }

    /** Vertical writing: columns of up to six, read right to left, each starting a little lower. */
    private void columns(String[] units, List<Integer> at, Random random, float width, float top, float h) {
        int per = Math.max(4, (units.length + 2) / 3);
        int count = (units.length + per - 1) / per;
        float size = Math.min(width * .2f, h * .84f / (per * 1.04f));
        float drop = count < 2 ? 0f : (h * .94f - per * size * 1.04f) / (count - 1);
        float gap = width * .9f / count;
        for (int i = 0; i < units.length; i++) {
            int column = i / per;
            float x = width * .45f - gap * (column + .5f);
            float y = top + h * .03f + drop * column + (i % per + .5f) * size * 1.04f;
            float w = measure(units[i], size);
            add(units[i], at.get(i), x, y, w > gap ? size * gap / w : size, random.nextFloat() * 6f - 3f);
        }
    }

    /** The whole line round a circle that slowly turns. */
    private void circle(String text, float width, float centreY, float h) {
        float radius = Math.min(width * .37f, h * .4f);
        ring = radius;
        ringY = centreY;
        turning = true;
        float size = width * .11f;
        float length = measure(text, size) * 1.08f + size;   // one em of air where it starts over
        float room = (float) (Math.PI * 2.0) * radius;
        if (length > room) size *= room / length;
        float spread = Math.max(1f, room / Math.max(1f, Math.min(length, room)));
        BreakIterator clusters = BreakIterator.getCharacterInstance();
        clusters.setText(text);
        float pos = 0f;
        for (int a = clusters.first(), b = clusters.next(); b != BreakIterator.DONE; a = b, b = clusters.next()) {
            String c = text.substring(a, b);
            float w = measure(c, size) * 1.08f * spread;
            double angle = (pos + w * .5f) / radius;
            pos += w;
            if (c.trim().isEmpty()) continue;
            add(c, a, radius * (float) Math.sin(angle), centreY - radius * (float) Math.cos(angle), size,
                    (float) Math.toDegrees(angle));
        }
    }

    /** Half the line over the top of a circle, half under it. */
    private void arc(String text, float width, float centreY, float h) {
        float radius = Math.min(width * .36f, h * .4f);
        ring = radius;
        ringY = centreY;
        String[] units = units(text, new ArrayList<>());
        int cut = units.length < 2 ? text.length() : text.indexOf(units[half(units)],
                units[0].length());
        BreakIterator clusters = BreakIterator.getCharacterInstance();
        for (int side = 0; side < 2; side++) {
            int from = side == 0 ? 0 : cut, to = side == 0 ? cut : text.length();
            String run = text.substring(from, to).trim();
            if (run.isEmpty()) continue;
            int skip = text.indexOf(run, from);
            float size = width * .11f;
            float length = measure(run, size) * 1.08f;
            float room = (float) Math.PI * radius * .9f;
            if (length > room) {
                size *= room / length;
                length = room;
            }
            clusters.setText(run);
            float pos = -length * .5f;
            for (int a = clusters.first(), b = clusters.next(); b != BreakIterator.DONE;
                    a = b, b = clusters.next()) {
                String c = run.substring(a, b);
                float w = measure(c, size) * 1.08f;
                double angle = (pos + w * .5f) / radius;
                pos += w;
                if (c.trim().isEmpty()) continue;
                float x = radius * (float) Math.sin(angle);
                float y = radius * (float) Math.cos(angle);
                float deg = (float) Math.toDegrees(angle);
                add(c, skip + a, x, centreY + (side == 0 ? -y : y), size, side == 0 ? deg : -deg);
            }
        }
    }

    /** Centred rows: huge for a short shout, or small and spaced out for a quiet line. */
    private void rows(String[] units, List<Integer> at, float width, float centreY, float maxH,
                      float size, boolean spaced) {
        List<int[]> rows = new ArrayList<>();
        float space = 0f, gap = 0f;
        for (int attempt = 0; attempt < 12; attempt++) {
            space = size * (spaced ? .5f : .06f);
            gap = spaced ? size * .28f : 0f;
            rows.clear();
            int first = 0;
            float used = 0f, widest = 0f;
            for (int i = 0; i < units.length; i++) {
                float w = measure(units[i], size) + gap;
                widest = Math.max(widest, w);
                boolean joined = i > first && !(wide(units[i].charAt(0)) && wide(units[i - 1].charAt(0)));
                float more = (i > first && joined ? space : 0f) + w;
                if (i > first && used + more > width) {
                    rows.add(new int[]{first, i});
                    first = i;
                    used = w;
                } else {
                    used += more;
                }
            }
            rows.add(new int[]{first, units.length});
            if (widest <= width && rows.size() * size * 1.15f <= maxH) break;
            size *= .86f;
        }
        float y = centreY - (rows.size() - 1) * size * .575f;
        for (int[] row : rows) {
            float total = -space;
            for (int i = row[0]; i < row[1]; i++) {
                boolean cjk = i > row[0] && wide(units[i].charAt(0)) && wide(units[i - 1].charAt(0));
                total += measure(units[i], size) + gap + (cjk ? 0f : space);
            }
            float x = -total * .5f;
            for (int i = row[0]; i < row[1]; i++) {
                boolean cjk = i > row[0] && wide(units[i].charAt(0)) && wide(units[i - 1].charAt(0));
                if (i > row[0] && !cjk) x += space;
                float w = measure(units[i], size) + gap;
                add(units[i], at.get(i), x + w * .5f, y, size, 0f);
                x += w;
            }
            y += size * 1.15f;
        }
    }

    private void set(String text, long seed, float width, float bandTop, float bandH, float backingRoom) {
        List<Integer> at = new ArrayList<>();
        String[] units = units(text, at);
        if (units.length == 0) return;
        Random random = new Random(seed);
        float h = bandH - backingRoom, centre = bandTop + h * .5f;
        int cells = cells(text);
        boolean cjk = wide(units[0].charAt(0)), separable = CutoutLyrics.separable(text);
        int style = Mood.pick(random, 8, roll -> pick(roll, cells, units.length, cjk, separable), mood,
                Mood.mask(GIANT, WALL, HERO, STRIPS, STAIRS), Mood.mask(SIDES, ARC, COLUMNS, RING));
        if (style == WALL || style == STRIPS) {
            flat = style;
            flatText = text;
            flatTop = bandTop;
            flatH = h;
        } else if (style == STAIRS) stairs(units, at, width, bandTop, h);
        else if (style == HERO) hero(units, at, width, bandTop, h);
        else if (style == COLUMNS) columns(units, at, random, width, bandTop, h);
        else if (style == RING) circle(text, width, centre, h);
        else if (style == SIDES) sides(units, at, random, width, bandTop, h);
        else if (style == ARC) arc(text, width, centre, h);
        else rows(units, at, width * .94f, centre, h * .9f, width * .42f, false);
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
        if (!key.equals(cacheKey)) {
            int slot = interlude ? -1 - dotsFor : focus * 64 + part;
            if (slot != lastSlot) mood = Mood.read(host);
            leaving = new ArrayList<>();
            boolean moved = !still && slot != lastSlot && Math.abs(ms - lastMs) < 500;
            // Some pairs of lines share the page: the first sits high and stays while the second lands low.
            String track = host.trackKey();
            boolean pair = !interlude && backing == null && part == 0 && from == 0
                    && to == line.aliveText().length() && Math.floorMod((track + (focus / 2)).hashCode() * 31, 3) == 0;
            boolean second = pair && (focus & 1) == 1;
            boolean stay = second && moved && focus == lastFocus + 1 && lastPart == 0 && track.equals(lastTrack)
                    && lines.get(lastFocus).aliveBacking() == null;
            if (stay) kept.addAll(glyphs);
            else if (moved) leaving.addAll(kept);
            if (!stay) kept.clear();
            lastFocus = interlude ? -2 : focus;
            lastPart = part;
            lastTrack = track;
            if (moved) {
                if (!stay) for (Glyph g : glyphs) if (g.shown) leaving.add(g);
                leftAt = ms;
                leftRing = ring;
                leftTurning = turning;
                leftTurn = turn;
                leftInk = ink;
                leftRingY = ringY;
            } else {
                leftRing = 0f;
            }
            float before = ring;
            pace = pace(interlude ? 5000 : partEnd - partStart);
            ring = 0f;
            flat = -1;
            turning = false;
            lastSlot = slot;
            cacheKey = key;
            glyphs.clear();
            long seed = (host.trackKey() + focus + '.' + part).hashCode() * 2654435761L;
            ink = Math.floorMod((host.trackKey() + slot).hashCode() * 0x9E3779B1 >>> 8, INKS.length);
            if (interlude) {
                rows(new String[]{"\u266A", "\u266A", "\u266A"}, java.util.Arrays.asList(0, 0, 0),
                        width * .9f, bandTop + bandH * .5f, bandH, width * .09f, true);
            } else {
                if (pair) {
                    List<Integer> at = new ArrayList<>();
                    String[] units = units(line.aliveText(), at);
                    if (units.length > 0) {
                        rows(units, at, width * .94f, bandTop + bandH * (second ? .75f : .25f), bandH * .46f,
                                width * .3f, false);
                    }
                } else {
                    set(line.aliveText().substring(from, to), seed, width, bandTop, bandH,
                            backing == null ? 0f : bandH * .2f);
                }
                for (Glyph g : glyphs) g.at += from;
                if (backing != null) {
                    int first = glyphs.size();
                    List<Integer> at = new ArrayList<>();
                    String[] units = units(backing.aliveText(), at);
                    if (units.length > 0) {
                        rows(units, at, width * .86f, bandTop + bandH * .9f, bandH * .18f,
                                width * .055f, true);
                    }
                    for (int i = first; i < glyphs.size(); i++) glyphs.get(i).backing = true;
                }
            }
            flatAt = ms;
            // A circle that stays between two curved lines does not fade in again.
            if (before == 0f || ring == 0f) ringAt = ms;
        }
        lastMs = ms;
        float a = Math.min(1f, alpha);
        float gone = (ms - leftAt) / (LEAVE_MS * pace);
        if (gone >= 0f && gone < 1f) {
            if (leftRing > 0f && ring == 0f) disc(canvas, width, leftRing, leftRingY, leftInk, a * (1f - gone));
            for (int i = 0; i < leaving.size(); i++) {
                Glyph g = leaving.get(i);
                int save = canvas.save();
                if (leftTurning) canvas.rotate(leftTurn, width * .5f, leftRingY);
                glyph(canvas, g, width, -gone * gone * bandH * .08f, 1f + .06f * gone,
                        a * (1f - gone), g.ink, true);
                canvas.restoreToCount(save);
            }
        }
        for (int i = 0; i < kept.size(); i++) {
            Glyph g = kept.get(i);
            glyph(canvas, g, width, 0f, 1f, a * .85f, g.ink, false);
        }
        float in = still ? 1f : Math.max(0f, Math.min(1f, (ms - ringAt) / 300f));
        if (!still && line != null) passing(canvas, width, line, ms, from, to, partStart, partEnd,
                bandTop + bandH * .5f, a);
        if (flat >= 0 && line != null) {
            int sung = from;
            while (sung < to && (still || timeOf(line, sung, from, to, partStart, partEnd) <= ms)) sung++;
            if (flat == WALL) wall(canvas, width, sung - from, ms, still, a);
            else strips(canvas, width, sung - from, ms, still, a);
        }
        if (ring > 0f) disc(canvas, width, ring, ringY, ink, a * in);
        turn = turning && !still ? -(ms - flatAt) * .006f / pace : 0f;
        for (int i = 0; i < glyphs.size(); i++) {
            Glyph g = glyphs.get(i);
            float outlineMs = OUTLINE_MS * pace;
            float since = outlineMs * 2, scale = 1f;
            if (!still && line != null) {
                AliveLyricLine of = g.backing ? backing : line;
                // Line-timed words stagger within their own part, not from the start of the line.
                int at = of == line && !of.aliveHasWords()
                        ? CutoutLyrics.charTime(g.at - from, to - from, partStart, partEnd, null, null, null)
                        : CutoutLyrics.charTime(g.at, of.aliveText().length(), of.aliveStart(), of.aliveEnd(),
                                of.aliveSylStart(), of.aliveSylEnd(), of.aliveCharEnd());
                g.shown = ms >= at;
                if (!g.shown) continue;
                since = ms - at;
                int hold = CutoutLyrics.holdMs(g.at, of.aliveSylStart(), of.aliveSylEnd(), of.aliveCharEnd());
                if (hold >= STRESS_MS && since < hold) scale = 1.1f + .03f * (float) Math.sin(since / 90f);
            } else {
                g.shown = true;
            }
            boolean outline = since < outlineMs;
            // Arrives as a large outline, then lands solid.
            float land = Math.max(0f, 1f - since / (outlineMs * 2f));
            float sway = still ? 0f : (float) Math.sin(ms / (420f * pace) + i * 1.7f) * g.size * .012f;
            int save = canvas.save();
            if (turning && !g.backing) canvas.rotate(turn, width * .5f, ringY);
            glyph(canvas, g, width, sway, scale * (1f + .3f * land * land), a, g.ink, outline);
            canvas.restoreToCount(save);
        }
        // Inside the circle: one letter, on the beat.
        if (ring > 0f && line != null) {
            echo(canvas, width, line, ms, still, from, to, partStart, partEnd, a * in);
        }
    }

    /** When character i of the line is sung; line-timed words stagger within their own part. */
    private static int timeOf(AliveLyricLine line, int i, int from, int to, int partStart, int partEnd) {
        return line.aliveHasWords()
                ? CutoutLyrics.charTime(i, line.aliveText().length(), line.aliveStart(), line.aliveEnd(),
                        line.aliveSylStart(), line.aliveSylEnd(), line.aliveCharEnd())
                : CutoutLyrics.charTime(i - from, to - from, partStart, partEnd, null, null, null);
    }

    /** While a note is held its letter drifts across the page, larger than the screen is wide. */
    private void passing(Canvas canvas, int width, AliveLyricLine line, int ms, int from, int to,
                         int partStart, int partEnd, float centreY, float a) {
        String text = line.aliveText();
        for (int i = from; i < to; i++) {
            int hold = CutoutLyrics.holdMs(i, line.aliveSylStart(), line.aliveSylEnd(), line.aliveCharEnd());
            if (hold < STRESS_MS || Character.isWhitespace(text.charAt(i))
                    || Character.isLowSurrogate(text.charAt(i))) continue;
            float t = (ms - timeOf(line, i, from, to, partStart, partEnd)) / (float) hold;
            if (t < 0f || t >= 1f) continue;
            paint.setTextSize(width * 1.1f);
            text(canvas, new String(Character.toChars(text.codePointAt(i))), width * (1.2f - 1.4f * t),
                    centreY - (paint.ascent() + paint.descent()) * .5f, INKS[ink][0],
                    a * .3f * Math.min(1f, Math.min(t, 1f - t) * 6f));
            return;
        }
    }

    /** One short line repeated until it covers the page, rows sliding opposite ways. */
    private void wall(Canvas canvas, int width, int sung, int ms, boolean still, float a) {
        float size = width * .15f;
        float unit = measure(flatText, size);
        if (unit > width * .9f) {
            size *= width * .9f / unit;
            unit = width * .9f;
        }
        unit += size * .5f;
        String shown = flatText.substring(0, Math.min(sung, flatText.length()));
        if (shown.isEmpty()) return;
        paint.setTextSize(size);
        paint.setTextAlign(Paint.Align.LEFT);
        int rows = Math.max(1, (int) (flatH / (size * 1.25f)));
        float top = flatTop + (flatH - rows * size * 1.25f) * .5f;
        float slide = still ? 0f : (ms - flatAt) * .025f * density / pace;
        int[] colors = INKS[ink];
        for (int row = 0; row < rows; row++) {
            float y = top + (row + .5f) * size * 1.25f - (paint.ascent() + paint.descent()) * .5f;
            float x = ((row % 2 == 0 ? slide : -slide) + row * unit * .4f) % unit - unit;
            for (; x < width; x += unit) {
                if (row % 2 == 0) {
                    text(canvas, shown, x - size * .04f, y + size * .04f, colors[1], a);
                    text(canvas, shown, x, y, colors[0], a);
                } else {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(1.2f * density);
                    text(canvas, shown, x, y, colors[0], a * .8f);
                    paint.setStyle(Paint.Style.FILL);
                }
            }
        }
        paint.setTextAlign(Paint.Align.CENTER);
    }

    /** A quiet line on two offset labels that slide in from the sides. */
    private void strips(Canvas canvas, int width, int sung, int ms, boolean still, float a) {
        List<Integer> at = new ArrayList<>();
        String[] units = units(flatText, at);
        if (units.length == 0) return;
        int cut = units.length < 2 ? flatText.length() : at.get(half(units));
        int[] colors = INKS[ink];
        paint.setTextAlign(Paint.Align.LEFT);
        for (int side = 0; side < 2; side++) {
            int from = side == 0 ? 0 : cut, to = side == 0 ? cut : flatText.length();
            if (from >= to || sung <= from) continue;
            String whole = flatText.substring(from, to).trim();
            float size = width * .085f;
            float w = measure(whole, size);
            if (w > width * .82f) {
                size *= width * .82f / w;
                w = width * .82f;
            }
            float pad = size * .45f, box = w + pad * 2f;
            float in = still ? 1f : Math.min(1f, (ms - flatAt) / (260f * pace));
            float away = (1f - in) * (1f - in) * width;
            float x = side == 0 ? width * .04f - away : width * .96f - box + away;
            float y = flatTop + flatH * (side == 0 ? .34f : .54f);
            paint.setColor(colors[1]);
            paint.setAlpha((int) (255 * a));
            canvas.drawRect(x - size * .18f, y + size * .18f, x + box - size * .18f, y + size * 1.9f, paint);
            paint.setColor(colors[0]);
            paint.setAlpha((int) (255 * a));
            canvas.drawRect(x, y, x + box, y + size * 1.72f, paint);
            paint.setTextSize(size);
            text(canvas, flatText.substring(from, Math.min(sung, to)).trim(), x + pad,
                    y + size * .86f - (paint.ascent() + paint.descent()) * .5f, colors[1], a);
        }
        paint.setTextAlign(Paint.Align.CENTER);
    }

    /** The solid circle a curved line bends around. */
    private void disc(Canvas canvas, int width, float radius, float centreY, int inkIndex, float a) {
        float cx = width * .5f, type = width * .11f;
        paint.setColor(INKS[inkIndex][1]);
        paint.setAlpha((int) (225 * a));
        canvas.drawCircle(cx, centreY, radius - type * .8f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3.5f * density);
        paint.setColor(INKS[inkIndex][0]);
        paint.setAlpha((int) (255 * a));
        canvas.drawCircle(cx, centreY, radius - type * .8f, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    /** Inside the circle: the letter being sung, popping in as fast as the singing moves. */
    private void echo(Canvas canvas, int width, AliveLyricLine line, int ms, boolean still, int from, int to,
                      int partStart, int partEnd, float a) {
        String text = line.aliveText();
        int current = -1, since = 0, gap = Integer.MAX_VALUE;
        for (int i = from; i < to; i++) {
            if (Character.isWhitespace(text.charAt(i)) || Character.isLowSurrogate(text.charAt(i))) continue;
            int at = timeOf(line, i, from, to, partStart, partEnd);
            if (!still && at > ms) {
                if (current >= 0) gap = at - (ms - since);
                break;
            }
            current = i;
            since = ms - at;
        }
        if (current < 0) return;
        // Scripts whose letters join keep the whole word.
        int start = current, end = current + Character.charCount(text.codePointAt(current));
        if (!CutoutLyrics.separable(text)) {
            while (start > 0 && !Character.isWhitespace(text.charAt(start - 1))) start--;
            while (end < text.length() && !Character.isWhitespace(text.charAt(end))) end++;
        }
        String letter = text.substring(start, end);
        float inner = ring - width * .11f * .8f;
        float size = inner * 1.1f;
        float w = measure(letter, size);
        if (w > inner * 1.6f) size *= inner * 1.6f / w;
        float pop = still ? 1f : Math.min(1f, since / Math.max(40f, Math.min(240f * pace, gap * .7f)));
        paint.setTextSize(size * (1f + .35f * (1f - pop) * (1f - pop)));
        text(canvas, letter, width * .5f, ringY - (paint.ascent() + paint.descent()) * .5f, INKS[ink][0], a);
    }

    private void glyph(Canvas canvas, Glyph g, int width, float dy, float scale, float a, int inkIndex,
                       boolean outline) {
        int save = canvas.save();
        canvas.translate(width * .5f + g.x, g.y + dy);
        canvas.rotate(g.rot);
        canvas.scale(scale, scale);
        paint.setTextSize(g.size);
        float base = -(paint.ascent() + paint.descent()) * .5f;
        int[] colors = INKS[inkIndex];
        if (outline) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f * density);
            text(canvas, g.text, 0f, base, colors[0], a);
            paint.setStyle(Paint.Style.FILL);
        } else {
            // A flat extrusion down and to the left, as printed type: two copies, no blur.
            float d = g.size * .045f;
            text(canvas, g.text, -d, base + d, colors[1], a);
            text(canvas, g.text, -d * .5f, base + d * .5f, colors[1], a);
            text(canvas, g.text, 0f, base, colors[0], a);
        }
        canvas.restoreToCount(save);
    }

    private void text(Canvas canvas, String s, float x, float y, int color, float a) {
        paint.setColor(color);
        paint.setAlpha((int) (255 * a));
        canvas.drawText(s, x, y, paint);
    }

    @Override
    public void drawHdr(Canvas canvas, int width, int height, float bandTop, float bandBottom,
                        List<? extends AliveLyricLine> lines, int focus, int dotsFor, int ms,
                        float alpha, int linesVersion) {
        // No HDR pass: flat print colours.
    }
}
