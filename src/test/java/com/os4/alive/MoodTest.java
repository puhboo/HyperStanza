package com.os4.alive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Random;

public class MoodTest {
    @Test public void quietOrSlowIsCalmAndHeavyFastIsLoud() {
        assertEquals(Mood.EVEN, Mood.of(120, null));
        assertEquals(Mood.CALM, Mood.of(120, new float[]{.1f, .2f, .2f, .2f, .2f}));
        assertEquals(Mood.CALM, Mood.of(70, new float[]{.3f, .4f, .5f, .5f, .5f}));
        assertEquals(Mood.LOUD, Mood.of(150, new float[]{.8f, .7f, .6f, .5f, .4f}));
        assertEquals(Mood.EVEN, Mood.of(95, new float[]{.8f, .7f, .6f, .5f, .4f}));
        // Readings off a phone: a climax, and the same song going along.
        assertEquals(Mood.LOUD, Mood.of(95, new float[]{.73f, .29f, .70f, .99f, .80f}));
        assertEquals(Mood.EVEN, Mood.of(76, new float[]{.71f, .30f, .66f, 1f, .73f}));
    }

    @Test public void theRollSuitsTheMood() {
        for (int seed = 0; seed < 100; seed++) {
            int loud = Mood.pick(new Random(seed), 8, r -> r, Mood.LOUD, Mood.mask(1, 3), Mood.mask(0));
            assertTrue(loud == 1 || loud == 3);
            assertEquals(new Random(seed).nextInt(8),
                    Mood.pick(new Random(seed), 8, r -> r, Mood.EVEN, 0, 0));
        }
    }
}
