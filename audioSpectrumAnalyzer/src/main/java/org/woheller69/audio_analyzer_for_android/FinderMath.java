package org.woheller69.audio_analyzer_for_android;

/** Single-phone finder geometry. Unknowns stay unset rather than guessed. */
public final class FinderMath {
    private FinderMath() {}

    /** Two headings 180 degrees apart, because the three mics lie near one line. */
    public static double[] cone(double headingDeg) {
        double a = wrap(headingDeg);
        return new double[] {a, wrap(a + 180)};
    }

    public static double wrap(double deg) {
        double d = deg % 360;
        return d < 0 ? d + 360 : d;
    }

    /** Distance ratio from a level change. About 6 dB per doubling. */
    public static double distanceRatio(double deltaDb) {
        return Math.pow(10, deltaDb / 20.0);
    }

    public static boolean crossed(double bearingA, double bearingB) {
        double d = Math.abs(wrap(bearingA) - wrap(bearingB));
        if (d > 180) d = 360 - d;
        return d > 15 && d < 165;
    }
}
