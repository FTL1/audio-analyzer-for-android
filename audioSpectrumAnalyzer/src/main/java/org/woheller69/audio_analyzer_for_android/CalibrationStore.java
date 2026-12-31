package org.woheller69.audio_analyzer_for_android;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Dated calibration profiles stored in app preferences. */
public final class CalibrationStore {
    private CalibrationStore() {}

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("calibration_profiles", Context.MODE_PRIVATE);
    }

    public static boolean isCalibrated(Context c) {
        return prefs(c).getBoolean("calibrated", false);
    }

    public static String badge(Context c) {
        if (!isCalibrated(c)) return "UNCALIBRATED";
        return "CALIBRATED  " + prefs(c).getString("accuracy", "rating pending");
    }

    public static void save(Context c, String kind, double value, String accuracy) {
        String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date());
        prefs(c).edit()
                .putBoolean("calibrated", true)
                .putString("lastKind", kind)
                .putFloat("lastValue", (float) value)
                .putString("accuracy", accuracy)
                .putString("dated", stamp)
                .putString(kind + "_dated", stamp)
                .putFloat(kind, (float) value)
                .apply();
    }

    public static double levelOffsetDb(Context c) {
        return prefs(c).getFloat("level", 0f);
    }
}
