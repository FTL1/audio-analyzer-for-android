/* Copyright 2026 Clay Lambert / FTL1 fork contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.woheller69.audio_analyzer_for_android;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * Shared capture path for accelerometer, gyroscope and barometer.
 * Registers at the fastest allowed rate, optionally high-passes slow trends,
 * measures the achieved sample rate from timestamps, and resamples onto a
 * uniform grid before the existing FFT pipeline.
 */
class SensorSampler implements SensorEventListener {
    private static final String TAG = "SensorSampler";
    static final int RATE_LIMIT_US_NO_PERMISSION = 5000; // 200 Hz, Android 12+

    enum Kind { ACCELEROMETER, GYROSCOPE, BAROMETER, MAGNETOMETER, LIGHT, TEMPERATURE }

    interface RawSampleListener {
        void onRawSample(long timestampNs, float v0, float v1, float v2, double selected);
    }

    private final Context context;
    private final Kind kind;
    private final String axis;          // x, y, z, mag (ignored for barometer)
    private final String gravityMode;   // linear, highpass (accelerometer)
    private final RawSampleListener rawListener;

    private SensorManager sensorManager;
    private Sensor sensor;
    private HandlerThread handlerThread;
    private boolean usingLinear;
    private boolean highPass;
    private int requestedPeriodUs;
    private boolean rateLimitedTo200Hz;

    private final Object lock = new Object();
    private final ArrayDeque<Double> uniformQueue = new ArrayDeque<>();
    private volatile boolean running;
    private volatile boolean failed;
    private String failReason = "";

    private UniformResampler resampler;
    private double measuredRateHz;
    private double uniformRateHz;
    private boolean rateLocked;
    private long firstTimestampNs = -1;
    private long lastTimestampNs = -1;
    private long sampleCount;
    private double sumDt;
    private int dtCount;
    private double magMean;
    private boolean magMeanInit;

    private double lp0, lp1, lp2;
    private boolean lpInit;
    private long lastFilterNs = -1;
    private boolean motionRemoval;
    private final BaroMotion.Stream motion = new BaroMotion.Stream();
    private Sensor motionAccel;
    private Sensor motionGravity;

    SensorSampler(Context context, Kind kind, String axis, String gravityMode, RawSampleListener rawListener) {
        this.context = context.getApplicationContext();
        this.kind = kind;
        this.axis = axis == null ? "z" : axis;
        this.gravityMode = gravityMode == null ? "linear" : gravityMode;
        this.rawListener = rawListener;
    }

    boolean start() {
        sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager == null) {
            fail("No SensorManager");
            return false;
        }

        usingLinear = false;
        highPass = false;
        switch (kind) {
            case GYROSCOPE:
                sensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
                highPass = true; // remove bias / slow drift
                break;
            case BAROMETER:
                sensor = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE);
                highPass = true; // remove weather / DC trend
                break;
            case MAGNETOMETER:
                sensor = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED);
                if (sensor == null) sensor = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
                highPass = true;
                break;
            case LIGHT:
                sensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);
                highPass = true;
                break;
            case TEMPERATURE:
                sensor = sensorManager.getDefaultSensor(Sensor.TYPE_AMBIENT_TEMPERATURE);
                highPass = true;
                break;
            case ACCELEROMETER:
            default:
                if ("linear".equals(gravityMode)) {
                    sensor = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
                    if (sensor != null) {
                        usingLinear = true;
                    } else {
                        Log.w(TAG, "TYPE_LINEAR_ACCELERATION unavailable, falling back to accelerometer + high-pass");
                        sensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
                        highPass = true;
                    }
                } else {
                    sensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
                    highPass = true;
                }
                break;
        }
        if (sensor == null) {
            fail("No " + kind.name().toLowerCase(Locale.US) + " on this device");
            return false;
        }

        requestedPeriodUs = SensorManager.SENSOR_DELAY_FASTEST;
        rateLimitedTo200Hz = false;
        if (Build.VERSION.SDK_INT >= 31 && kind != Kind.BAROMETER) {
            int minDelay = sensor.getMinDelay();
            // getMinDelay() is already capped at 5000 us when the permission is missing.
            if (minDelay >= RATE_LIMIT_US_NO_PERMISSION) {
                rateLimitedTo200Hz = true;
            }
        }

        handlerThread = new HandlerThread("sensor-sampler");
        handlerThread.start();
        Handler handler = new Handler(handlerThread.getLooper());

        running = true;
        boolean ok;
        try {
            ok = sensorManager.registerListener(this, sensor, requestedPeriodUs, handler);
        } catch (SecurityException e) {
            Log.w(TAG, "High sampling rate denied, falling back to 200 Hz", e);
            requestedPeriodUs = RATE_LIMIT_US_NO_PERMISSION;
            rateLimitedTo200Hz = true;
            try {
                ok = sensorManager.registerListener(this, sensor, requestedPeriodUs, handler);
            } catch (SecurityException e2) {
                fail("Sensor permission error: " + e2.getMessage());
                stop();
                return false;
            }
        }
        if (!ok) {
            fail("Failed to register " + kind.name().toLowerCase(Locale.US) + " listener");
            stop();
            return false;
        }
        motionRemoval = kind == Kind.BAROMETER && android.preference.PreferenceManager
                .getDefaultSharedPreferences(context).getBoolean("baroMotionRemoval", true);
        if (motionRemoval) {
            motionAccel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            motionGravity = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY);
            if (motionGravity == null) motionGravity = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            if (motionAccel != null) sensorManager.registerListener(this, motionAccel, SensorManager.SENSOR_DELAY_FASTEST, handler);
            if (motionGravity != null) sensorManager.registerListener(this, motionGravity, SensorManager.SENSOR_DELAY_GAME, handler);
            Sensor temp = sensorManager.getDefaultSensor(Sensor.TYPE_AMBIENT_TEMPERATURE);
            if (temp != null) sensorManager.registerListener(this, temp, SensorManager.SENSOR_DELAY_NORMAL, handler);
        }

        Log.i(TAG, String.format(Locale.US,
                "Started kind=%s sensor=%s type=%d minDelayUs=%d linear=%s highpass=%s hint=%.2f Hz limited200=%s",
                kind, sensor.getName(), sensor.getType(), sensor.getMinDelay(),
                usingLinear, highPass, guessRateHz(), rateLimitedTo200Hz));
        return true;
    }

    double guessRateHz() {
        if (sensor == null) {
            return kind == Kind.BAROMETER ? 25.0 : 200.0;
        }
        int minDelay = sensor.getMinDelay();
        if (minDelay <= 0) {
            if (kind == Kind.BAROMETER) return 25.0;
            return rateLimitedTo200Hz ? 200.0 : 400.0;
        }
        double hz = 1e6 / minDelay;
        if (rateLimitedTo200Hz && hz > 200.0) {
            hz = 200.0;
        }
        return hz;
    }

    boolean waitForRateLock(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        synchronized (lock) {
            while (running && !rateLocked && !failed) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) {
                    break;
                }
                try {
                    lock.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (!rateLocked && sampleCount >= 4 && firstTimestampNs > 0 && lastTimestampNs > firstTimestampNs) {
                lockRateLocked();
            }
            return rateLocked;
        }
    }

    /**
     * Blocking read of uniformly resampled samples in native units
     * (m/s^2, rad/s, or Pa fluctuation).
     * @return number of samples read, or -1 if stopped/failed
     */
    int read(double[] dest, int n) {
        synchronized (lock) {
            while (running && !failed && uniformQueue.size() < n) {
                try {
                    lock.wait(250);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return -1;
                }
                if (!running) {
                    break;
                }
            }
            if (failed) {
                return -1;
            }
            int got = 0;
            while (got < n && !uniformQueue.isEmpty()) {
                dest[got++] = uniformQueue.removeFirst();
            }
            if (got == 0 && !running) {
                return -1;
            }
            return got;
        }
    }

    void stop() {
        running = false;
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
        if (handlerThread != null) {
            handlerThread.quitSafely();
            handlerThread = null;
        }
        synchronized (lock) {
            lock.notifyAll();
        }
    }

    boolean isFailed() {
        return failed;
    }

    String getFailReason() {
        return failReason;
    }

    double getMeasuredRateHz() {
        return measuredRateHz;
    }

    double getUniformRateHz() {
        return uniformRateHz > 0 ? uniformRateHz : measuredRateHz;
    }

    double getNyquistHz() {
        double fs = getUniformRateHz();
        return fs > 0 ? fs / 2.0 : 0;
    }

    boolean isRateLimitedTo200Hz() {
        return rateLimitedTo200Hz;
    }

    boolean isUsingLinearAcceleration() {
        return usingLinear;
    }

    String getSensorName() {
        return sensor == null ? "unknown" : sensor.getName();
    }

    int getMinDelayUs() {
        return sensor == null ? 0 : sensor.getMinDelay();
    }

    Kind getKind() {
        return kind;
    }

    String getUnitLabel() {
        switch (kind) {
            case GYROSCOPE:
                return "rad/s";
            case BAROMETER:
                return "Pa";
            case MAGNETOMETER:
                return "uT";
            case LIGHT:
                return "lux";
            case TEMPERATURE:
                return "C";
            case ACCELEROMETER:
            default:
                return "m/s^2";
        }
    }

    String getDbReferenceLabel() {
        switch (kind) {
            case GYROSCOPE:
                return "dB re 1 rad/s";
            case BAROMETER:
                return "dB re 1 Pa";
            case MAGNETOMETER:
                return "dB re 1 uT";
            case LIGHT:
                return "dB re 1 lux";
            case TEMPERATURE:
                return "dB re 1 C";
            case ACCELEROMETER:
            default:
                return "dB re 1 m/s^2";
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!running || event == null || event.values == null || event.values.length < 1) {
            return;
        }
        long ts = event.timestamp;
        if (motionRemoval && event.sensor.getType() != Sensor.TYPE_PRESSURE) {
            int type = event.sensor.getType();
            if (type == Sensor.TYPE_GRAVITY) {
                motion.setGravity(event.values[0], event.values[1], event.values[2]);
            } else if (type == Sensor.TYPE_ROTATION_VECTOR) {
                float[] rot = new float[9];
                SensorManager.getRotationMatrixFromVector(rot, event.values);
                motion.setGravity(rot[6] * SensorManager.GRAVITY_EARTH,
                        rot[7] * SensorManager.GRAVITY_EARTH,
                        rot[8] * SensorManager.GRAVITY_EARTH);
            } else if (type == Sensor.TYPE_ACCELEROMETER) {
                motion.onAccel(ts, event.values[0], event.values[1], event.values[2]);
            } else if (type == Sensor.TYPE_AMBIENT_TEMPERATURE) {
                motion.setTemperatureC(event.values[0]);
            }
            return;
        }
        float v0 = event.values[0];
        float v1 = event.values.length > 1 ? event.values[1] : 0f;
        float v2 = event.values.length > 2 ? event.values[2] : 0f;
        if (motionRemoval && kind == Kind.BAROMETER) {
            v0 = (float) (motion.correct(v0 * 100.0) / 100.0);
        }

        float p0 = v0, p1 = v1, p2 = v2;
        if (highPass) {
            applyHighPass(ts, v0, v1, v2);
            p0 = (float) (v0 - lp0);
            p1 = (float) (v1 - lp1);
            p2 = (float) (v2 - lp2);
        }

        double selected = selectChannel(p0, p1, p2);
        if (kind == Kind.BAROMETER) {
            // TYPE_PRESSURE is hPa; display and FFT use pascals of fluctuation.
            selected *= 100.0;
        }

        if (rawListener != null) {
            rawListener.onRawSample(ts, v0, v1, v2, selected);
        }

        synchronized (lock) {
            sampleCount++;
            if (firstTimestampNs < 0) {
                firstTimestampNs = ts;
            }
            if (lastTimestampNs > 0 && ts > lastTimestampNs) {
                double dt = (ts - lastTimestampNs) * 1e-9;
                if (dt > 0 && dt < 1.0) {
                    sumDt += dt;
                    dtCount++;
                }
            }
            lastTimestampNs = ts;

            if (!rateLocked) {
                double elapsed = (ts - firstTimestampNs) * 1e-9;
                boolean imuReady = elapsed >= 0.6 && dtCount >= 20;
                boolean slowReady = elapsed >= 2.0 && dtCount >= 6;
                if (imuReady || slowReady || sampleCount >= 250) {
                    lockRateLocked();
                }
            }

            if (rateLocked && resampler != null) {
                double tSec = ts * 1e-9;
                double[] tmp = new double[32];
                int produced;
                do {
                    produced = resampler.push(tSec, selected, tmp, 0, tmp.length);
                    for (int i = 0; i < produced; i++) {
                        uniformQueue.addLast(tmp[i]);
                    }
                    int cap = Math.max(256, (int) Math.ceil(uniformRateHz * 10));
                    while (uniformQueue.size() > cap) {
                        uniformQueue.removeFirst();
                    }
                } while (produced == tmp.length);
                lock.notifyAll();
            }
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // unused
    }

    private void lockRateLocked() {
        if (dtCount > 0) {
            measuredRateHz = dtCount / sumDt;
        } else if (sampleCount >= 2 && lastTimestampNs > firstTimestampNs) {
            measuredRateHz = (sampleCount - 1) * 1e9 / (lastTimestampNs - firstTimestampNs);
        } else {
            measuredRateHz = guessRateHz();
        }
        if (measuredRateHz < 1.0) {
            measuredRateHz = 1.0;
        }
        if (measuredRateHz > 2000) {
            measuredRateHz = 2000;
        }
        uniformRateHz = measuredRateHz;
        resampler = new UniformResampler(uniformRateHz);
        rateLocked = true;
        Log.i(TAG, String.format(Locale.US, "Locked %s sample rate: measured=%.3f Hz Nyquist=%.3f Hz n=%d",
                kind, measuredRateHz, measuredRateHz / 2.0, sampleCount));
        lock.notifyAll();
    }

    private double selectChannel(float v0, float v1, float v2) {
        if (kind == Kind.BAROMETER || kind == Kind.LIGHT || kind == Kind.TEMPERATURE) {
            return v0;
        }
        switch (axis) {
            case "x":
                return v0;
            case "y":
                return v1;
            case "mag":
                double mag = Math.sqrt(v0 * v0 + v1 * v1 + v2 * v2);
                if (!magMeanInit) {
                    magMean = mag;
                    magMeanInit = true;
                } else {
                    magMean += 0.01 * (mag - magMean);
                }
                return mag - magMean;
            case "z":
            default:
                return v2;
        }
    }

    private void applyHighPass(long ts, float v0, float v1, float v2) {
        if (!lpInit) {
            lp0 = v0;
            lp1 = v1;
            lp2 = v2;
            lpInit = true;
            lastFilterNs = ts;
            return;
        }
        double dt = (ts - lastFilterNs) * 1e-9;
        lastFilterNs = ts;
        if (dt <= 0 || dt > 1.0) {
            dt = kind == Kind.BAROMETER ? 0.04 : 0.005;
        }
        // Accel/gyro: 0.25 Hz high-pass keeps 0.5 Hz vibration.
        // Barometer: 0.05 Hz high-pass removes weather drift, keeps infrasound.
        double fc = kind == Kind.BAROMETER ? 0.05 : 0.25;
        double rc = 1.0 / (2.0 * Math.PI * fc);
        double alpha = dt / (rc + dt);
        lp0 += alpha * (v0 - lp0);
        lp1 += alpha * (v1 - lp1);
        lp2 += alpha * (v2 - lp2);
    }

    private void fail(String reason) {
        failed = true;
        failReason = reason;
        Log.e(TAG, reason);
        synchronized (lock) {
            lock.notifyAll();
        }
    }
}
