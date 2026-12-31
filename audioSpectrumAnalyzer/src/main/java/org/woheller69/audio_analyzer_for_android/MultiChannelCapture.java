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

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTimestamp;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;

import androidx.core.app.ActivityCompat;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * Simultaneous mic + accelerometer + gyroscope + barometer capture.
 * Sensor timestamps and AudioRecord timestamps are mapped onto
 * elapsedRealtimeNanos, then each channel is resampled onto a shared
 * low-rate analysis grid after anti-alias decimation of the mic.
 */
class MultiChannelCapture implements SensorEventListener {
    private static final String TAG = "MultiChannelCapture";

    static final int CH_MIC = 0;
    static final int CH_AX = 1;
    static final int CH_AY = 2;
    static final int CH_AZ = 3;
    static final int CH_AMAG = 4;
    static final int CH_GX = 5;
    static final int CH_GY = 6;
    static final int CH_GZ = 7;
    static final int CH_GMAG = 8;
    static final int CH_BARO = 9;
    static final int N_CH = 10;

    static final String[] NAMES = {
            "mic", "accel_x", "accel_y", "accel_z", "accel_mag",
            "gyro_x", "gyro_y", "gyro_z", "gyro_mag", "baro"
    };
    static final String[] UNITS = {
            "FS", "m/s^2", "m/s^2", "m/s^2", "m/s^2",
            "rad/s", "rad/s", "rad/s", "rad/s", "Pa"
    };

    interface RawListener {
        void onAlignedSample(long elapsedNs, double[] values);
    }

    private final Context context;
    private final boolean[] enabled;
    private final String gravityMode;
    private final RawListener rawListener;

    private SensorManager sensorManager;
    private HandlerThread sensorThread;
    private AudioRecord recorder;
    private Thread micThread;
    private volatile boolean running;
    private String failReason = "";

    private final UniformResampler[] nativeResamplers = new UniformResampler[N_CH];
    private final ArrayDeque<double[]> gridQueue = new ArrayDeque<>();
    private final Object lock = new Object();

    private double sharedRateHz = 100;
    private double micRateHz = 16000;
    private double[] latest = new double[N_CH];
    private boolean[] have = new boolean[N_CH];
    private long nextGridNs = -1;
    private long elapsedMinusNano;

    private double lpAx, lpAy, lpAz, lpGx, lpGy, lpGz, lpBaro;
    private boolean lpInit;
    private long lastFilterNs = -1;
    private double magAMean, magGMean;
    private boolean magInit;

    private double[] micNative = new double[0];
    private int micNativeCount;
    private long micNativeStartNs = -1;

    MultiChannelCapture(Context context, boolean[] enabled, String gravityMode, RawListener rawListener) {
        this.context = context.getApplicationContext();
        this.enabled = enabled;
        this.gravityMode = gravityMode == null ? "linear" : gravityMode;
        this.rawListener = rawListener;
    }

    boolean start() {
        elapsedMinusNano = SystemClock.elapsedRealtimeNanos() - System.nanoTime();
        sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager == null) {
            failReason = "No SensorManager";
            return false;
        }
        sensorThread = new HandlerThread("fusion-sensors");
        sensorThread.start();
        Handler handler = new Handler(sensorThread.getLooper());
        running = true;

        boolean anySensor = false;
        if (enabled[CH_AX] || enabled[CH_AY] || enabled[CH_AZ] || enabled[CH_AMAG]) {
            Sensor accel = null;
            if ("linear".equals(gravityMode)) {
                accel = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
            }
            if (accel == null) {
                accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            }
            if (accel != null) {
                register(accel, handler);
                anySensor = true;
            }
        }
        if (enabled[CH_GX] || enabled[CH_GY] || enabled[CH_GZ] || enabled[CH_GMAG]) {
            Sensor gyro = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
            if (gyro != null) {
                register(gyro, handler);
                anySensor = true;
            }
        }
        if (enabled[CH_BARO]) {
            Sensor baro = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE);
            if (baro != null) {
                register(baro, handler);
                anySensor = true;
            }
        }
        if (enabled[CH_MIC]) {
            if (!startMic()) {
                stop();
                return false;
            }
        } else if (!anySensor) {
            failReason = "No fusion channels enabled or available";
            stop();
            return false;
        }
        Log.i(TAG, "Fusion capture started, shared grid " + sharedRateHz + " Hz");
        return true;
    }

    private void register(Sensor sensor, Handler handler) {
        int period = SensorManager.SENSOR_DELAY_FASTEST;
        try {
            sensorManager.registerListener(this, sensor, period, handler);
        } catch (SecurityException e) {
            Log.w(TAG, "High rate denied for " + sensor.getName() + ", using 200 Hz", e);
            sensorManager.registerListener(this, sensor, 5000, handler);
        }
        int minDelay = sensor.getMinDelay();
        if (minDelay > 0 && sensor.getType() != Sensor.TYPE_PRESSURE) {
            double hz = Math.min(200.0, 1e6 / minDelay);
            if (sharedRateHz <= 0 || hz < sharedRateHz || sharedRateHz == 100) {
                sharedRateHz = hz;
            }
        }
    }

    private boolean startMic() {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            failReason = "Microphone permission required for fusion mic channel";
            return false;
        }
        int rate = 16000;
        int minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) {
            failReason = "Mic buffer error";
            return false;
        }
        try {
            recorder = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 4);
        } catch (Exception e) {
            failReason = "Mic init failed";
            return false;
        }
        if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
            failReason = "Mic uninitialized";
            return false;
        }
        micRateHz = recorder.getSampleRate();
        recorder.startRecording();
        micThread = new Thread(this::micLoop, "fusion-mic");
        micThread.start();
        return true;
    }

    private void micLoop() {
        short[] buf = new short[512];
        AudioTimestamp ts = Build.VERSION.SDK_INT >= 24 ? new AudioTimestamp() : null;
        long frames = 0;
        long startElapsed = SystemClock.elapsedRealtimeNanos();
        while (running && recorder != null) {
            int n = recorder.read(buf, 0, buf.length);
            if (n <= 0) continue;
            long chunkStartNs;
            if (ts != null && recorder.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                long elapsed = ts.nanoTime + elapsedMinusNano;
                long framesAgo = frames + n - ts.framePosition;
                chunkStartNs = elapsed - (long) (framesAgo * 1e9 / micRateHz);
            } else {
                chunkStartNs = startElapsed + (long) (frames * 1e9 / micRateHz);
            }
            frames += n;
            double[] nativeChunk = new double[n];
            for (int i = 0; i < n; i++) {
                nativeChunk[i] = buf[i] / 32768.0;
            }
            ingestMic(chunkStartNs, nativeChunk);
        }
    }

    private synchronized void ingestMic(long startNs, double[] samples) {
        if (micNativeCount + samples.length > micNative.length) {
            double[] nbuf = new double[Math.max(micNative.length * 2, micNativeCount + samples.length + 16)];
            System.arraycopy(micNative, 0, nbuf, 0, micNativeCount);
            micNative = nbuf;
        }
        if (micNativeStartNs < 0) micNativeStartNs = startNs;
        System.arraycopy(samples, 0, micNative, micNativeCount, samples.length);
        micNativeCount += samples.length;
        int factor = Math.max(1, (int) Math.round(micRateHz / sharedRateHz));
        if (micNativeCount >= factor * 8 + 64) {
            double[] dec = FusionMath.decimate(copyMic(), factor, 0.45 / factor);
            long t0 = micNativeStartNs;
            // Keep a tail for the next FIR overlap.
            int keep = Math.min(micNativeCount, 64);
            System.arraycopy(micNative, micNativeCount - keep, micNative, 0, keep);
            micNativeStartNs = micNativeStartNs + (long) ((micNativeCount - keep) * 1e9 / micRateHz);
            micNativeCount = keep;
            double dt = factor / micRateHz;
            for (int i = 0; i < dec.length; i++) {
                long t = t0 + (long) (i * dt * 1e9);
                pushChannel(CH_MIC, t, dec[i]);
            }
        }
    }

    private double[] copyMic() {
        double[] c = new double[micNativeCount];
        System.arraycopy(micNative, 0, c, 0, micNativeCount);
        return c;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!running || event == null || event.values == null) return;
        long ts = event.timestamp; // elapsedRealtimeNanos
        int type = event.sensor.getType();
        if (type == Sensor.TYPE_PRESSURE) {
            float hpa = event.values[0];
            highPassBaro(ts, hpa);
            pushChannel(CH_BARO, ts, (hpa - lpBaro) * 100.0);
            return;
        }
        float x = event.values[0];
        float y = event.values.length > 1 ? event.values[1] : 0;
        float z = event.values.length > 2 ? event.values[2] : 0;
        if (type == Sensor.TYPE_GYROSCOPE) {
            highPassGyro(ts, x, y, z);
            x -= lpGx; y -= lpGy; z -= lpGz;
            pushChannel(CH_GX, ts, x);
            pushChannel(CH_GY, ts, y);
            pushChannel(CH_GZ, ts, z);
            double mag = Math.sqrt(x * x + y * y + z * z);
            if (!magInit) { magGMean = mag; magInit = true; }
            magGMean += 0.01 * (mag - magGMean);
            pushChannel(CH_GMAG, ts, mag - magGMean);
        } else {
            if (!"linear".equals(gravityMode) || event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
                highPassAccel(ts, x, y, z);
                x -= lpAx; y -= lpAy; z -= lpAz;
            }
            pushChannel(CH_AX, ts, x);
            pushChannel(CH_AY, ts, y);
            pushChannel(CH_AZ, ts, z);
            double mag = Math.sqrt(x * x + y * y + z * z);
            if (!magInit) { magAMean = mag; magInit = true; }
            magAMean += 0.01 * (mag - magAMean);
            pushChannel(CH_AMAG, ts, mag - magAMean);
        }
    }

    private void pushChannel(int ch, long ts, double value) {
        if (!enabled[ch]) return;
        latest[ch] = value;
        have[ch] = true;
        emitGrid(ts);
    }

    private void emitGrid(long ts) {
        if (nextGridNs < 0) {
            nextGridNs = ts;
            return;
        }
        long step = (long) (1e9 / sharedRateHz);
        double[] snapshot = null;
        synchronized (lock) {
            while (nextGridNs <= ts) {
                boolean ready = true;
                for (int c = 0; c < N_CH; c++) {
                    if (enabled[c] && !have[c]) ready = false;
                }
                if (!ready) break;
                snapshot = latest.clone();
                gridQueue.addLast(snapshot);
                while (gridQueue.size() > (int) (sharedRateHz * 12)) {
                    gridQueue.removeFirst();
                }
                nextGridNs += step;
            }
            lock.notifyAll();
        }
        if (rawListener != null && snapshot != null) {
            rawListener.onAlignedSample(ts, snapshot);
        }
    }

    int readGrid(double[][] dest, int n) {
        synchronized (lock) {
            long deadline = System.currentTimeMillis() + 500;
            while (running && gridQueue.size() < n && System.currentTimeMillis() < deadline) {
                try {
                    lock.wait(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return -1;
                }
            }
            int got = 0;
            while (got < n && !gridQueue.isEmpty()) {
                double[] row = gridQueue.removeFirst();
                for (int c = 0; c < N_CH; c++) {
                    dest[c][got] = row[c];
                }
                got++;
            }
            if (got == 0 && !running) return -1;
            return got;
        }
    }

    void stop() {
        running = false;
        if (sensorManager != null) sensorManager.unregisterListener(this);
        if (sensorThread != null) {
            sensorThread.quitSafely();
            sensorThread = null;
        }
        if (recorder != null) {
            try { recorder.stop(); } catch (Exception ignored) {}
            recorder.release();
            recorder = null;
        }
        synchronized (lock) { lock.notifyAll(); }
    }

    double getSharedRateHz() { return sharedRateHz; }
    String getFailReason() { return failReason; }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private void highPassAccel(long ts, float x, float y, float z) {
        double dt = filterDt(ts);
        double alpha = dt / (1.0 / (2 * Math.PI * 0.25) + dt);
        if (!lpInit) { lpAx = x; lpAy = y; lpAz = z; lpInit = true; return; }
        lpAx += alpha * (x - lpAx);
        lpAy += alpha * (y - lpAy);
        lpAz += alpha * (z - lpAz);
    }

    private void highPassGyro(long ts, float x, float y, float z) {
        double dt = filterDt(ts);
        double alpha = dt / (1.0 / (2 * Math.PI * 0.25) + dt);
        lpGx += alpha * (x - lpGx);
        lpGy += alpha * (y - lpGy);
        lpGz += alpha * (z - lpGz);
    }

    private void highPassBaro(long ts, float hpa) {
        double dt = filterDt(ts);
        double alpha = dt / (1.0 / (2 * Math.PI * 0.05) + dt);
        if (lpBaro == 0 && hpa != 0) lpBaro = hpa;
        lpBaro += alpha * (hpa - lpBaro);
    }

    private double filterDt(long ts) {
        double dt = lastFilterNs < 0 ? 0.005 : (ts - lastFilterNs) * 1e-9;
        lastFilterNs = ts;
        if (dt <= 0 || dt > 1) dt = 0.005;
        return dt;
    }
}
