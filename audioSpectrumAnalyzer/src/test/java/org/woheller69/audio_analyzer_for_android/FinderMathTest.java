package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FinderMathTest {
    @Test
    public void coneHasTwoEndsAndSixDbDoublesDistance() {
        double[] c = FinderMath.cone(42);
        assertEquals(42, c[0], 1e-6);
        assertEquals(222, c[1], 1e-6);
        assertEquals(2.0, FinderMath.distanceRatio(6.02), 0.02);
        assertTrue(FinderMath.crossed(42, 120));
    }
}
