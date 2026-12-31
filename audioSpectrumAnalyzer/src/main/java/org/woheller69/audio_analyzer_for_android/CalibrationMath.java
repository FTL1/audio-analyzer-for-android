package org.woheller69.audio_analyzer_for_android;

/** Calibration arithmetic. Custom because profiles are specific to this app's inputs. */
public final class CalibrationMath {
    private CalibrationMath() {}

    public static double levelOffsetDb(double referenceDb, double measuredDb) {
        return referenceDb - measuredDb;
    }

    /** Pressure change for a lift. About 11.8 Pa per metre near 15 C. */
    public static double liftPa(double heightM, double tempC) {
        return 11.8 * heightM * (288.15 / (273.15 + tempC));
    }

    public static double gravityError(double measuredMag, double g) {
        return measuredMag - g;
    }

    public static double turnErrorDeg(double integratedDeg, double knownDeg) {
        return integratedDeg - knownDeg;
    }

    public static double matchOffsetDb(double referencePhoneDb, double otherPhoneDb) {
        return referencePhoneDb - otherPhoneDb;
    }
}
