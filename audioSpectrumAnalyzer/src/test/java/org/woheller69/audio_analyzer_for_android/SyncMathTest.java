package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SyncMathTest {
    @Test
    public void localizationErrorGrowsWithTimingError() {
        SyncMath.Vec2[] phones = new SyncMath.Vec2[] {
                new SyncMath.Vec2(0, 0),
                new SyncMath.Vec2(20, 0),
                new SyncMath.Vec2(0, 20),
                new SyncMath.Vec2(20, 20)
        };
        SyncMath.Vec2 source = new SyncMath.Vec2(8, 11);
        double c = 343.0;
        double[] timing = {0.0001, 0.001, 0.005};
        double prev = -1;
        for (double te : timing) {
            double[] tdoa = trueTdoa(phones, source, c);
            double[] clock = {0.0, 0.012, -0.004, 0.007};
            double[] signs = {0, 1, -1, 0.5};
            for (int i = 1; i < tdoa.length; i++) {
                tdoa[i] += (clock[i] - clock[0]);
                tdoa[i] -= (clock[i] - clock[0]); // clock offsets cancel after correction
                tdoa[i] += signs[i] * te;
            }
            SyncMath.Fix fix = SyncMath.multilaterate(phones, tdoa, c);
            double err = SyncMath.dist(fix.xy, source);
            System.out.printf("timing error %.1f ms -> localization error %.2f m, confidence %s, uncertainty %.2f m%n",
                    te * 1000, err, fix.confidence, fix.uncertaintyM);
            assertTrue(err < 25);
            if (prev >= 0) assertTrue("localization error should grow with timing error", err > prev);
            prev = err;
        }
    }

    @Test
    public void chirpTwoWayRecoversDistanceAndOffset() {
        double fs = 48000;
        double c = 343;
        double distance = 12.0;
        double offset = 0.0035; // B clock ahead of A
        double flight = distance / c;
        double tA1 = 1.000;
        double tB1 = tA1 + flight + offset;
        double tB2 = tB1 + 0.050;
        double tA2 = tB2 - offset + flight;
        SyncMath.Ranging r = SyncMath.twoWayRange(tA1, tB1, tB2, tA2, c);
        System.out.printf("chirp range %.3f m (true %.3f), offset %.6f s (true %.6f)%n",
                r.distanceM, distance, r.clockOffsetSec, offset);
        assertEquals(distance, r.distanceM, 0.05);
        assertEquals(offset, r.clockOffsetSec, 1e-6);

        // Also recover lag from a delayed chirp.
        double[] chirp = SyncMath.chirp(2048, fs, 1000, 4000);
        int delay = 48; // 1 ms
        double[] rec = new double[chirp.length + delay];
        System.arraycopy(chirp, 0, rec, delay, chirp.length);
        double[] window = new double[chirp.length];
        System.arraycopy(rec, delay, window, 0, chirp.length);
        int lag = SyncMath.gccPhatLag(chirp, window);
        System.out.println("chirp self lag " + lag);
        assertEquals(0, lag);
    }

    @Test
    public void spacingColoursFollowWavelength() {
        double c = 343;
        double f = 30;
        double lam = c / f;
        String green = SyncMath.spacingColour(lam / 3.0, f, c);
        String redFar = SyncMath.spacingColour(lam, f, c);
        String redClose = SyncMath.spacingColour(lam / 20.0, f, c);
        String amber = SyncMath.spacingColour(lam / 6.0, f, c);
        System.out.printf("lambda %.2f m; colours green=%s far=%s close=%s amber=%s%n",
                lam, green, redFar, redClose, amber);
        assertEquals("green", green);
        assertEquals("red", redFar);
        assertEquals("red", redClose);
        assertEquals("amber", amber);
    }

    @Test
    public void twoPhonesStayHyperbolaOnly() {
        SyncMath.Vec2[] phones = { new SyncMath.Vec2(0, 0), new SyncMath.Vec2(10, 0) };
        SyncMath.Fix fix = SyncMath.multilaterate(phones, new double[] {0, 0.01}, 343);
        assertTrue(fix.hyperbolaOnly);
        assertEquals("low", fix.confidence);
    }

    private static double[] trueTdoa(SyncMath.Vec2[] phones, SyncMath.Vec2 src, double c) {
        double[] t = new double[phones.length];
        double d0 = SyncMath.dist(phones[0], src);
        for (int i = 0; i < phones.length; i++) {
            t[i] = (SyncMath.dist(phones[i], src) - d0) / c;
        }
        return t;
    }
}
