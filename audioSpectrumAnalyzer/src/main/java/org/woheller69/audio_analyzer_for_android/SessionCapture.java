package org.woheller69.audio_analyzer_for_android;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import java.util.ArrayDeque;

/**
 * Captures every Sensors-toggle channel enabled on this phone and keeps a
 * short GPS-time-stamped window for the mesh session.
 */
class SessionCapture implements MultiChannelCapture.RawListener {
    private final Context context;
    private MultiChannelCapture capture;
    private final ArrayDeque<double[]> rows = new ArrayDeque<>();
    private final ArrayDeque<Long> times = new ArrayDeque<>();
    private boolean[] enabled;
    private double rateHz = 100;
    private volatile double lastTempC = 20;

    SessionCapture(Context context) {
        this.context = context.getApplicationContext();
    }

    boolean start() {
        SharedPreferences p = PreferenceManager.getDefaultSharedPreferences(context);
        SensorChannelPrefs.migrate(context);
        enabled = SensorChannelPrefs.loadChannels(p);
        boolean usb = p.getBoolean("fusionUsbMic", false);
        boolean camera = enabled[MultiChannelCapture.CH_CAMERA];
        capture = new MultiChannelCapture(context, enabled, "linear", this, false, usb, camera);
        if (!capture.start()) return false;
        rateHz = capture.getSharedRateHz();
        return true;
    }

    void stop() {
        if (capture != null) capture.stop();
        capture = null;
    }

    boolean[] enabled() { return enabled; }
    double rateHz() { return rateHz; }
    double lastTempC() { return lastTempC; }
    String failReason() { return capture == null ? "not started" : capture.getFailReason(); }

    @Override
    public void onAlignedSample(long elapsedNs, double[] values) {
        if (enabled != null && enabled[MultiChannelCapture.CH_TEMP]) {
            // Temperature channel is detrended; keep a coarse absolute proxy from the latest raw-ish value.
            lastTempC = 20 + values[MultiChannelCapture.CH_TEMP];
        }
        synchronized (rows) {
            rows.addLast(values.clone());
            times.addLast(elapsedNs);
            int keep = (int) Math.max(64, rateHz * 4);
            while (rows.size() > keep) {
                rows.removeFirst();
                times.removeFirst();
            }
        }
    }

    /** Copy the latest n samples of one channel. Returns GPS-ready elapsed start via startElapsed[0]. */
    double[] latest(int channel, int n, long[] startElapsed) {
        synchronized (rows) {
            if (rows.size() < 16) return null;
            int take = Math.min(n, rows.size());
            double[] out = new double[take];
            int skip = rows.size() - take;
            int i = 0;
            int idx = 0;
            Long start = null;
            for (double[] row : rows) {
                if (i++ < skip) continue;
                if (start == null) {
                    int t = 0;
                    for (Long ts : times) {
                        if (t++ == skip) { start = ts; break; }
                    }
                }
                out[idx++] = row[channel];
            }
            if (startElapsed != null && startElapsed.length > 0 && start != null) startElapsed[0] = start;
            return out;
        }
    }
}
