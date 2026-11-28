package com.brouken.player;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ZoomMathTest {
    private static final float EPS = 0.001f;

    @Test
    public void pivotAtCenterKeepsTranslation() {
        assertEquals(0f, Utils.pivotTranslation(0f, 0f, 1f, 2f), EPS);
    }

    @Test
    public void pivotKeepsFocusedContentPointFixed() {
        // screen = scale * q + t (relative to center); q under focus must stay the same
        float focus = 300f, t = 40f, s0 = 1.2f, s1 = 1.8f;
        float q = (focus - t) / s0;
        float t1 = Utils.pivotTranslation(t, focus, s0, s1);
        assertEquals(focus, s1 * q + t1, EPS);
    }

    @Test
    public void clampLimitsToContentOverhang() {
        assertEquals(100f, Utils.clampTranslation(500f, 1200f, 1000f), EPS);
        assertEquals(-100f, Utils.clampTranslation(-500f, 1200f, 1000f), EPS);
        assertEquals(30f, Utils.clampTranslation(30f, 1200f, 1000f), EPS);
    }

    @Test
    public void clampBlocksPanWhenContentFitsView() {
        assertEquals(0f, Utils.clampTranslation(50f, 1000f, 1000f), EPS);
        assertEquals(0f, Utils.clampTranslation(-50f, 800f, 1000f), EPS);
    }
}
