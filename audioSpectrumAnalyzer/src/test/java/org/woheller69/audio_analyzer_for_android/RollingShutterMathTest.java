package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class RollingShutterMathTest {
    @Test
    public void stripedFrameYieldsLineTone() {
        int w = 32, h = 64;
        byte[] y = new byte[w * h];
        double lineHz = 480;
        double tone = 60;
        for (int r = 0; r < h; r++) {
            double t = r / lineHz;
            int v = (int) (128 + 40 * Math.sin(2 * Math.PI * tone * t));
            for (int x = 0; x < w; x++) y[r * w + x] = (byte) v;
        }
        double[] rows = RollingShutterMath.rowMeans(y, w, h, w, 0, w);
        double found = RollingShutterMath.dominantHz(rows, lineHz);
        System.out.printf("rolling shutter tone found %.2f Hz, expected %.2f%n", found, tone);
        assertEquals(tone, found, lineHz / h + 0.1);
        assertTrue(RollingShutterMath.lineRateHz(30, h, 2_000_000L) > 1000);
    }
}
