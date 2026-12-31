package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

public class DspFiltersTest {
    @Test
    public void tarsosHighPassReducesDc() {
        float[] x = new float[400];
        for (int i = 0; i < x.length; i++) x[i] = 5f + (float) Math.sin(2 * Math.PI * 20 * i / 100.0);
        float[] y = DspFilters.highPass(x.clone(), 100f, 2f);
        double dcIn = 0, dcOut = 0;
        for (int i = 200; i < x.length; i++) { dcIn += x[i]; dcOut += y[i]; }
        dcIn /= 200; dcOut /= 200;
        System.out.printf("TarsosDSP high-pass DC %.3f -> %.3f%n", dcIn, dcOut);
        assertTrue(Math.abs(dcOut) < Math.abs(dcIn));
    }
}
