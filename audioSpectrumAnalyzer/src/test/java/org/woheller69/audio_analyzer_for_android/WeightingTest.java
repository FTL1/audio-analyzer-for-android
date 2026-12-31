package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class WeightingTest {
    @Test
    public void aAndCMatchIecTable() {
        assertEquals(0.0, Weighting.aDb(1000), 0.15);
        assertEquals(-19.1, Weighting.aDb(100), 0.3);
        assertEquals(-3.2, Weighting.aDb(500), 0.2);
        assertEquals(1.2, Weighting.aDb(2000), 0.2);
        assertEquals(-2.5, Weighting.aDb(10000), 0.3);
        assertEquals(-70.4, Weighting.aDb(10), 0.3);
        assertEquals(0.0, Weighting.cDb(1000), 0.15);
        assertEquals(-0.2, Weighting.cDb(125), 0.2);
        assertEquals(-3.0, Weighting.cDb(31.5), 0.3);
        assertEquals(-14.3, Weighting.cDb(10), 0.3);
        assertEquals("dB(A)", Weighting.unit("A"));
        assertEquals("dB(Z)", Weighting.unit("Z"));
        assertEquals("Z", Weighting.effective("A", 1, 40));
        assertEquals("A", Weighting.effective("A", 20, 8000));
        assertEquals("Z", Weighting.effective("C", 20, 24000));
    }

    @Test
    public void gMatchesIso7196Table() {
        assertEquals(0.0, Weighting.gDb(10), 0.15);
        assertEquals(-43.0, Weighting.gDb(1), 0.4);
        assertEquals(-12.0, Weighting.gDb(5), 0.4);
        assertEquals(9.0, Weighting.gDb(20), 0.4);
        assertEquals(-4.0, Weighting.gDb(31.5), 0.5);
        assertEquals(-44.0, Weighting.gDb(100), 0.6);
        assertTrue(Weighting.gDb(0.25) < -80);
    }
}
