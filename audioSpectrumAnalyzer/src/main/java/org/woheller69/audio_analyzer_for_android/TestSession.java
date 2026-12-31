package org.woheller69.audio_analyzer_for_android;

import java.util.Locale;

/** One calibration test. Sensor and audio samples are injected; no Android UI. */
public final class TestSession {
    public final String id;
    public volatile String state = "Ready";
    public volatile String result = "";
    public volatile boolean paused;
    public volatile boolean done;
    public volatile float ring;
    private double zero = Double.NaN;
    private double smooth = Double.NaN;
    private double lastPa = Double.NaN;
    private double turn;
    private long lastNs;
    private int samples;
    private double accelMin = Double.POSITIVE_INFINITY;
    private double accelMax = Double.NEGATIVE_INFINITY;
    private double magMin = Double.POSITIVE_INFINITY;
    private double magMax = Double.NEGATIVE_INFINITY;
    private final long durationMs;

    public TestSession(String id) {
        this(id, false);
    }

    public TestSession(String id, boolean fast) {
        this.id = id == null ? "noise" : id;
        if (fast) this.durationMs = 1500;
        else if ("noise".equals(this.id)) this.durationMs = 10000;
        else if ("clap".equals(this.id)) this.durationMs = 4000;
        else if ("lift".equals(this.id) || "sweep".equals(this.id) || "pressure".equals(this.id)) this.durationMs = 20000;
        else if ("figure8".equals(this.id)) this.durationMs = 12000;
        else this.durationMs = 8000;
    }

    public String title() {
        if ("sweep".equals(id)) return "Tone sweep";
        if ("pressure".equals(id)) return "Slow pressure";
        if ("lift".equals(id)) return "Barometer 1 m lift";
        if ("clap".equals(id)) return "Clap timing";
        if ("gravity".equals(id)) return "Accelerometer gravity flip";
        if ("gyro".equals(id)) return "Gyro turn";
        if ("figure8".equals(id)) return "Compass figure-8";
        return "Noise floor";
    }

    public String instructions() {
        if ("lift".equals(id)) return "1. Hold the phone still.\n2. Press Start to zero the barometer.\n3. Lift exactly 1 m, hold, then lower.\nThe ring fills during the check. The readout stays blank until Start.";
        if ("noise".equals(id)) return "Stay quiet for 10 seconds after Start. The ring fills until Done.";
        if ("sweep".equals(id)) return "Play the 20 Hz to 24 kHz sweep after Start. Keep the phone still.";
        if ("pressure".equals(id)) return "After Start, close a door or squeeze a sealed bag for the length of the ring.";
        if ("clap".equals(id)) return "Press Start, then clap once when the ring starts filling.";
        if ("gravity".equals(id)) return "Press Start, flip the phone, and hold until the ring fills.";
        if ("gyro".equals(id)) return "Press Start, turn the phone about 90 degrees, then hold.";
        if ("figure8".equals(id)) return "Press Start and move the phone in a figure-8 until the ring fills.";
        return "Press Start.";
    }

    public synchronized void start() {
        paused = false;
        done = false;
        zero = Double.NaN;
        smooth = Double.NaN;
        lastPa = Double.NaN;
        turn = 0;
        lastNs = 0;
        samples = 0;
        ring = 0;
        accelMin = Double.POSITIVE_INFINITY;
        accelMax = Double.NEGATIVE_INFINITY;
        magMin = Double.POSITIVE_INFINITY;
        magMax = Double.NEGATIVE_INFINITY;
        state = "Running";
        result = "lift".equals(id) ? "Zeroed. Lift 1 m when ready." : "Running";
    }

    public synchronized void pause() {
        if (!"Running".equals(state) && !"Paused".equals(state)) return;
        paused = !paused;
        state = paused ? "Paused" : "Running";
    }

    public synchronized void stop() {
        if (done) return;
        if (samples > 0) {
            state = "Partial";
            result = "Partial. Stopped before completion.";
        } else {
            state = "Stopped";
            result = "Stopped before completion.";
        }
        paused = false;
    }

    public synchronized void onPressure(double pa) {
        if (!active() || (!"lift".equals(id) && !"pressure".equals(id))) return;
        if (Double.isNaN(smooth)) smooth = pa;
        else smooth += 0.2 * (pa - smooth);
        if (Double.isNaN(zero)) zero = smooth;
        lastPa = smooth;
        samples++;
        result = String.format(Locale.US, "Change from zero %.1f Pa", smooth - zero);
    }

    public synchronized void onTurnRate(long ns, double radPerSec) {
        if (!active() || !"gyro".equals(id)) return;
        if (lastNs > 0) turn += Math.toDegrees(radPerSec * (ns - lastNs) * 1e-9);
        lastNs = ns;
        samples++;
        result = String.format(Locale.US, "Turn %.1f deg", turn);
    }

    public synchronized void onAccel(double mag) {
        if (!active() || !"gravity".equals(id)) return;
        accelMin = Math.min(accelMin, mag);
        accelMax = Math.max(accelMax, mag);
        samples++;
        result = String.format(Locale.US, "%.3f m/s2", mag);
    }

    public synchronized void onMag(double mag) {
        if (!active() || !"figure8".equals(id)) return;
        magMin = Math.min(magMin, mag);
        magMax = Math.max(magMax, mag);
        samples++;
        result = String.format(Locale.US, "Field %.1f uT. Move in a figure-8.", mag);
    }

    public synchronized void onSample() {
        if (!active()) return;
        samples++;
    }

    public synchronized void tick(long elapsedMs) {
        if (!active()) return;
        ring = Math.min(1f, elapsedMs / (float) durationMs);
        if (elapsedMs >= durationMs) finish();
    }

    public synchronized void finish() {
        finish(null);
    }

    public synchronized void finish(String report) {
        if (done) return;
        done = true;
        ring = 1f;
        paused = false;
        boolean enough = samples > 0 || report != null;
        if ("lift".equals(id)) {
            if (!enough || Double.isNaN(lastPa) || Double.isNaN(zero)) {
                state = "Failed";
                result = "Failed. No barometer samples.";
            } else if (Math.abs(lastPa - zero) < 5) {
                state = "Partial";
                result = String.format(Locale.US, "Partial. Change from zero %.1f Pa. Expected about 11.8 Pa.", lastPa - zero);
            } else {
                state = "Done";
                result = String.format(Locale.US, "Done. Change from zero %.1f Pa. Expected about 11.8 Pa.", lastPa - zero);
            }
        } else if ("gyro".equals(id)) {
            state = Math.abs(turn) >= 45 ? "Done" : samples > 0 ? "Partial" : "Failed";
            result = String.format(Locale.US, "%s. Turn %.1f deg.", state, turn);
        } else if ("gravity".equals(id)) {
            state = (accelMax - accelMin) > 10 ? "Done" : samples > 0 ? "Partial" : "Failed";
            result = String.format(Locale.US, "%s. Gravity span %.2f m/s2.", state, Math.max(0, accelMax - accelMin));
        } else if ("figure8".equals(id)) {
            state = (magMax - magMin) > 5 ? "Done" : samples > 0 ? "Partial" : "Failed";
            result = String.format(Locale.US, "%s. Field span %.1f uT.", state, Math.max(0, magMax - magMin));
        } else if (enough) {
            state = "Done";
            result = report == null ? "Done. " + id + " saved." : "Done.\n" + report;
        } else {
            state = "Failed";
            result = "Failed. No samples.";
        }
    }

    public long durationMs() { return durationMs; }

    private boolean active() {
        return "Running".equals(state) && !paused;
    }
}
