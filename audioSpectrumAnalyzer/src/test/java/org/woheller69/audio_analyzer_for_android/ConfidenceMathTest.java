package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ConfidenceMathTest {
    @Test
    public void threeCoherentChannelsScoreAboveOneChannel() {
        ConfidenceMath.Rates r = new ConfidenceMath.Rates();
        ConfidenceMath.Score three = ConfidenceMath.score(3, 0.92, 14.0, 7.0, r, false, false);
        ConfidenceMath.Score one = ConfidenceMath.score(1, 0.20, 14.0, 7.0, r, false, false);
        System.out.printf("confidence 3ch=%.3f (%s)  1ch=%.3f (%s)%n",
                three.confidence, three.badge, one.confidence, one.badge);
        assertTrue(three.confidence > one.confidence);
        assertEquals("high", three.badge);
        assertEquals("low", one.badge);
    }

    @Test
    public void zoneBoundariesFollowMeasuredRates() {
        ConfidenceMath.Rates r = new ConfidenceMath.Rates();
        r.baroHz = 20;
        r.accelHz = 400;
        r.gyroHz = 400;
        r.micHz = 48000;
        ConfidenceMath.Zone[] z = ConfidenceMath.zones(r);
        System.out.printf("zones: %s %.2f-%.2f; %s %.2f-%.2f; %s %.2f-%.2f; %s %.2f-%.2f%n",
                z[0].name, z[0].f0, z[0].f1, z[1].name, z[1].f0, z[1].f1,
                z[2].name, z[2].f0, z[2].f1, z[3].name, z[3].f0, z[3].f1);
        assertEquals(1.0, z[0].f1, 1e-9);
        assertEquals(20.0, z[1].f1, 1e-9);
        assertEquals(200.0, z[2].f1, 1e-9);
        assertEquals("sub-1 Hz", ConfidenceMath.zoneFor(0.4, r));
        assertEquals("1-20 Hz", ConfidenceMath.zoneFor(7.0, r));
        assertEquals("20 Hz-IMU Nyquist", ConfidenceMath.zoneFor(80.0, r));
        assertEquals("above IMU Nyquist", ConfidenceMath.zoneFor(500.0, r));
    }

    @Test
    public void frequencyUncertaintyIncludesResolution() {
        ConfidenceMath.Rates r = new ConfidenceMath.Rates();
        r.gridHz = 200;
        r.fftLen = 1024;
        r.jitterSec = 0.001;
        double u = ConfidenceMath.uncertaintyHz(7.0, r);
        double res = 200.0 / 1024.0;
        System.out.printf("uncertainty at 7 Hz = %.4f Hz, resolution = %.4f Hz%n", u, res);
        assertTrue(u > res);
        assertTrue(u < res + 0.2);
    }

    @Test
    public void magnetometerTagsMainsWhenItSeesTheLine() {
        String tagged = ConfidenceMath.artefactTag(50.0, true, false);
        String untagged = ConfidenceMath.artefactTag(50.0, false, false);
        String flicker = ConfidenceMath.artefactTag(120.0, false, true);
        System.out.println("mains+mag: " + tagged);
        System.out.println("mains only: " + untagged);
        System.out.println("flicker+light: " + flicker);
        assertTrue(tagged.contains("magnetometer supports mains/motor field"));
        assertTrue(untagged.contains("TBD heuristic"));
        assertTrue(flicker.contains("light sensor supports 2x mains flicker"));
    }
}
