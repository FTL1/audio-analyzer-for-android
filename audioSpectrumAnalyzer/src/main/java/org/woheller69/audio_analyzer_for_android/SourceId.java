package org.woheller69.audio_analyzer_for_android;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Harmonic-family source labels. Custom classifier: no maintained library
 * identifies fan, transformer, and pump families from phone spectra.
 * TarsosDSP remains the pitch/FFT helper already in the app.
 */
public final class SourceId {
    private SourceId() {}

    public static final class Peak {
        public double hz;
        public double db;
        public Peak(double hz, double db) { this.hz = hz; this.db = db; }
    }

    public static final class Result {
        public String label;
        public double confidence;
        public String evidence;
        public double rpm;
        public int blades;
        public double bpfHz;
        public double shaftHz;
    }

    public static Result classify(List<Peak> peaks, double gridHz, boolean magAtGrid, boolean imuShaft) {
        Result r = new Result();
        if (peaks == null || peaks.isEmpty()) {
            r.label = "unclassified";
            r.confidence = 0;
            r.evidence = "no peaks";
            return r;
        }
        Result transformer = transformer(peaks, gridHz, magAtGrid);
        Result fan = fan(peaks, imuShaft, gridHz);
        Result pump = pump(peaks, gridHz);
        Result best = transformer;
        if (fan.confidence > best.confidence) best = fan;
        if (pump.confidence > best.confidence) best = pump;
        if (pump.confidence > 0.45 && near(peaks, 2 * gridHz, 0.8) != null) {
            best = pump;
            best.label = "motor-driven pump with electrical hum";
            best.evidence = pump.evidence + "; " + transformer.evidence;
            best.confidence = pump.confidence;
        } else if (best.confidence < 0.45) {
            best.label = "ambiguous";
            best.evidence = "no class reached the confidence floor";
        }
        return best;
    }

    private static Result transformer(List<Peak> peaks, double gridHz, boolean magAtGrid) {
        Result r = new Result();
        r.label = "transformer";
        int hits = 0;
        for (int k = 2; k <= 6; k += 2) {
            if (near(peaks, k * gridHz, 0.6) != null) hits++;
        }
        boolean shaft = strongestLow(peaks, 8, 80, gridHz) != null && near(peaks, 2 * gridHz, 0.6) == null;
        r.confidence = hits >= 2 && !shaft ? 0.55 + 0.1 * hits + (magAtGrid ? 0.15 : 0) : 0.1;
        if (r.confidence > 0.95) r.confidence = 0.95;
        r.evidence = String.format(Locale.US, "%d grid-multiple lines at %.0f Hz grid%s",
                hits, gridHz, magAtGrid ? ", magnetometer coherent at grid" : "");
        return r;
    }

    private static Result fan(List<Peak> peaks, boolean imuShaft, double gridHz) {
        Result r = new Result();
        r.label = "fan or drone";
        Peak shaft = strongestLow(peaks, 8, 120, gridHz);
        if (shaft == null) {
            r.confidence = 0.05;
            r.evidence = "no shaft line";
            return r;
        }
        int bestB = 0;
        double bestDb = -999;
        for (int b = 3; b <= 12; b++) {
            Peak bpf = near(peaks, b * shaft.hz, 1.0);
            if (bpf != null && bpf.db > bestDb) {
                bestDb = bpf.db;
                bestB = b;
            }
        }
        r.shaftHz = shaft.hz;
        r.blades = bestB;
        r.bpfHz = bestB * shaft.hz;
        r.rpm = 60 * shaft.hz;
        boolean side = near(peaks, r.bpfHz + shaft.hz, 1.2) != null || near(peaks, r.bpfHz - shaft.hz, 1.2) != null;
        r.confidence = bestB > 0 ? 0.55 + (side ? 0.15 : 0) + (imuShaft ? 0.15 : 0) : 0.15;
        r.evidence = String.format(Locale.US, "shaft %.2f Hz, RPM %.0f, blades %d, BPF %.2f Hz%s",
                shaft.hz, r.rpm, bestB, r.bpfHz, imuShaft ? ", IMU 1x shaft" : "");
        return r;
    }

    private static Result pump(List<Peak> peaks, double gridHz) {
        Result r = new Result();
        r.label = "pump or motor";
        Peak shaft = strongestLow(peaks, 8, 80, gridHz);
        if (shaft == null) {
            r.confidence = 0.05;
            r.evidence = "no shaft line";
            return r;
        }
        double sync = gridHz; // 1x electrical for a 2-pole machine is not assumed; slip is shaft below a nearby line
        Peak vane = null;
        int vanes = 0;
        for (int v = 3; v <= 12; v++) {
            Peak p = near(peaks, v * shaft.hz, 1.0);
            if (p != null) { vane = p; vanes = v; break; }
        }
        boolean electrical = near(peaks, 2 * gridHz, 0.8) != null;
        r.shaftHz = shaft.hz;
        r.rpm = 60 * shaft.hz;
        r.blades = vanes;
        r.bpfHz = vanes * shaft.hz;
        r.confidence = vane != null ? 0.6 : 0.25;
        if (shaft.hz < sync * 0.98 && shaft.hz > sync * 0.7) r.confidence += 0.05;
        r.evidence = String.format(Locale.US, "shaft %.2f Hz%s%s",
                shaft.hz, vane != null ? ", vane/piston pass " + vanes : "",
                electrical ? ", 2x line hum present" : "");
        if (vane == null && electrical) {
            r.label = "VFD or motor, blade structure not resolved";
            r.confidence = 0.35;
        }
        return r;
    }

    private static Peak near(List<Peak> peaks, double hz, double tol) {
        Peak best = null;
        for (Peak p : peaks) {
            if (Math.abs(p.hz - hz) <= tol && (best == null || p.db > best.db)) best = p;
        }
        return best;
    }

    private static Peak strongestLow(List<Peak> peaks, double lo, double hi, double gridHz) {
        Peak best = null;
        for (Peak p : peaks) {
            if (gridHz > 0 && ConfidenceMath.nearMultiple(p.hz, gridHz)) continue;
            if (p.hz >= lo && p.hz <= hi && (best == null || p.db > best.db)) best = p;
        }
        return best;
    }

    public static List<Peak> peaksOf(double[] hz, double[] db) {
        List<Peak> out = new ArrayList<>();
        for (int i = 0; i < hz.length; i++) out.add(new Peak(hz[i], db[i]));
        return out;
    }
}
