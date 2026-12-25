// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (C) 2026 Lewewe
package com.os4.alive;

import com.os4.musiccover.aliveapi.AliveHost;

import java.util.Random;
import java.util.function.IntUnaryOperator;

/** How the music feels, from the host's tempo and spectrum; styles are drawn to suit it. */
final class Mood {
    static final int CALM = -1, EVEN = 0, LOUD = 1;

    private Mood() {
    }

    /** levels are five bands, bass first, each 0..1; null when nothing is heard. */
    static int of(int bpm, float[] levels) {
        if (levels == null) return EVEN;
        float all = 0f;
        for (float level : levels) all += level / levels.length;
        // Set from readings on a phone: a playing song sits around .68, so only its peaks are loud.
        // The tempo estimate is often half the real one, so a slow reading alone does not calm.
        if (all < .5f || bpm > 0 && bpm < 90 && all < .6f) return CALM;
        boolean heavy = all >= .7f && levels[0] >= .65f;
        return heavy || bpm >= 130 && all > .55f ? LOUD : EVEN;
    }

    static int read(AliveHost host) {
        try {
            float[] levels = new float[5];
            int bpm = host.bpm();
            boolean heard = host.spectrum(levels);
            int mood = of(bpm, heard ? levels : null);
            if (heard) {
                host.log("HyperStanza mood " + mood + " bpm=" + bpm
                        + " bands=" + java.util.Arrays.toString(levels));
            }
            return mood;
        } catch (NoSuchMethodError | AbstractMethodError older) {
            return EVEN; // A host from before it could hear for us.
        }
    }

    /**
     * Rolls until the style suits the mood; loud and calm are bit masks of the styles for each.
     * An even mood takes the first roll, as does a picker that never offers a fitting one.
     */
    static int pick(Random random, int rolls, IntUnaryOperator style, int mood, int loud, int calm) {
        int picked = style.applyAsInt(random.nextInt(rolls));
        for (int i = 0; i < 40 && mood != EVEN && ((mood == LOUD ? loud : calm) & 1 << picked) == 0; i++) {
            picked = style.applyAsInt(random.nextInt(rolls));
        }
        return picked;
    }

    static int mask(int... styles) {
        int mask = 0;
        for (int style : styles) mask |= 1 << style;
        return mask;
    }
}
