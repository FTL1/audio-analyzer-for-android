package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class UiPulseTest {
    @Test
    public void intervalIsBetweenFifteenAndThirtyHertz() {
        double hz = 1000.0 / UiPulse.INTERVAL_MS;
        assertTrue(hz >= 15 && hz <= 30);
        assertEquals(50, UiPulse.INTERVAL_MS);
    }
}
