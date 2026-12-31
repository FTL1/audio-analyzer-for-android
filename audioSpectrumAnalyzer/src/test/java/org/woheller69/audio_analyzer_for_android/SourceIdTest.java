package org.woheller69.audio_analyzer_for_android;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SourceIdTest {
    @Test
    public void fanFamily() {
        List<SourceId.Peak> peaks = SourceId.peaksOf(
                new double[] {40, 160, 200, 240, 400},
                new double[] {18, 10, 22, 11, 8});
        SourceId.Result r = SourceId.classify(peaks, 60, false, true);
        System.out.printf("fan label=%s conf=%.2f rpm=%.0f blades=%d bpf=%.1f%n",
                r.label, r.confidence, r.rpm, r.blades, r.bpfHz);
        assertEquals("fan or drone", r.label);
        assertEquals(5, r.blades);
        assertEquals(2400, r.rpm, 1);
        assertTrue(r.confidence >= 0.7);
    }

    @Test
    public void transformerFamily() {
        List<SourceId.Peak> peaks = SourceId.peaksOf(
                new double[] {120, 240, 360},
                new double[] {20, 16, 12});
        SourceId.Result r = SourceId.classify(peaks, 60, true, false);
        System.out.printf("transformer label=%s conf=%.2f%n", r.label, r.confidence);
        assertEquals("transformer", r.label);
        assertTrue(r.confidence >= 0.7);
    }

    @Test
    public void pumpFamily() {
        List<SourceId.Peak> peaks = SourceId.peaksOf(
                new double[] {48, 288},
                new double[] {16, 14});
        SourceId.Result r = SourceId.classify(peaks, 60, false, false);
        System.out.printf("pump label=%s conf=%.2f%n", r.label, r.confidence);
        assertEquals("pump or motor", r.label);
        assertTrue(r.confidence >= 0.55);
    }

    @Test
    public void combinedMotorHum() {
        List<SourceId.Peak> peaks = SourceId.peaksOf(
                new double[] {48, 120, 240, 288},
                new double[] {16, 18, 14, 13});
        SourceId.Result r = SourceId.classify(peaks, 60, true, false);
        System.out.printf("combo label=%s conf=%.2f%n", r.label, r.confidence);
        assertEquals("motor-driven pump with electrical hum", r.label);
    }

    @Test
    public void ambiguousSingleTone() {
        List<SourceId.Peak> peaks = SourceId.peaksOf(new double[] {50}, new double[] {20});
        SourceId.Result r = SourceId.classify(peaks, 60, false, false);
        System.out.printf("ambiguous label=%s conf=%.2f%n", r.label, r.confidence);
        assertEquals("ambiguous", r.label);
        assertTrue(r.confidence < 0.45);
    }
}
