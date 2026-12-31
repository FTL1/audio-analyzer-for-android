package org.woheller69.audio_analyzer_for_android;

/**
 * Frequency weightings. A and C follow IEC 61672-1 Annex E, the same
 * analytical expressions used by python-acoustics. G follows ISO 7196
 * pole-zero coordinates, normalized to 0 dB at 10 Hz. No maintained
 * Android library covered A, C, and G together, so the standard
 * expressions are evaluated here.
 */
public final class Weighting {
    private Weighting() {}

    public static double aDb(double f) {
        if (f <= 0) return -200;
        double f1 = 20.60, f2 = 107.7, f3 = 737.9, f4 = 12194.0;
        double num = (f4 * f4) * (f * f * f * f);
        double den = (f * f + f1 * f1) * Math.sqrt(f * f + f2 * f2) * Math.sqrt(f * f + f3 * f3) * (f * f + f4 * f4);
        return 20.0 * Math.log10(num / den) + 2.000;
    }

    public static double cDb(double f) {
        if (f <= 0) return -200;
        double f1 = 20.60, f4 = 12194.0;
        double num = (f4 * f4) * (f * f);
        double den = (f * f + f1 * f1) * (f * f + f4 * f4);
        return 20.0 * Math.log10(num / den) + 0.062;
    }

    public static double gDb(double f) {
        if (f <= 0) return -200;
        return 20.0 * Math.log10(gMag(f) / gMag(10.0));
    }

    private static double gMag(double f) {
        double[][] poles = {
                {-0.707, 0.707}, {-0.707, -0.707},
                {-19.27, 5.16}, {-19.27, -5.16},
                {-14.11, 14.11}, {-14.11, -14.11},
                {-5.16, 19.27}, {-5.16, -19.27}
        };
        double w = 2 * Math.PI * f;
        double mag = Math.pow(w, 4); // four zeros at origin, |jw|^4
        for (double[] p : poles) {
            double pr = 2 * Math.PI * p[0];
            double pi = 2 * Math.PI * p[1];
            mag /= Math.hypot(-pr, w - pi);
        }
        return mag;
    }

    public static String unit(String weighting) {
        if ("A".equals(weighting)) return "dB(A)";
        if ("C".equals(weighting)) return "dB(C)";
        if ("G".equals(weighting)) return "dB(G)";
        return "dB(Z)";
    }

    /** A and C fall back to Z when the analysed band is outside 10 Hz to 20 kHz. */
    public static String effective(String requested, double bandLowHz, double bandHighHz) {
        if (("A".equals(requested) || "C".equals(requested)) && (bandLowHz < 10 || bandHighHz > 20000)) {
            return "Z";
        }
        return requested;
    }

    public static double apply(String weighting, double freqHz) {
        if ("A".equals(weighting)) return aDb(freqHz);
        if ("C".equals(weighting)) return cDb(freqHz);
        if ("G".equals(weighting)) return gDb(freqHz);
        return 0;
    }
}
