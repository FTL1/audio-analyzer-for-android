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
    static final int CH_MX = 10;
    static final int CH_MY = 11;
    static final int CH_MZ = 12;
    static final int CH_MMAG = 13;
    static final int CH_UAX = 14;
    static final int CH_UAY = 15;
    static final int CH_UAZ = 16;
    static final int CH_UAMAG = 17;
    static final int CH_UGX = 18;
    static final int CH_UGY = 19;
    static final int CH_UGZ = 20;
    static final int CH_UGMAG = 21;
    static final int CH_TEMP = 22;
    static final int CH_LIGHT = 23;
    static final int CH_MIC_R = 24;
    static final int CH_MIC_DIFF = 25;
    static final int CH_CAMERA = 26;
    static final int CH_SHAKE = 27;
    static final int CH_UMX = 28;
    static final int CH_UMY = 29;
    static final int CH_UMZ = 30;
    static final int CH_UMMAG = 31;
    static final int N_CH = 32;

    static final String[] NAMES = {
            "mic", "accel_x", "accel_y", "accel_z", "accel_mag",
            "gyro_x", "gyro_y", "gyro_z", "gyro_mag", "baro",
            "mag_x", "mag_y", "mag_z", "mag_mag",
            "accel_uncal_x", "accel_uncal_y", "accel_uncal_z", "accel_uncal_mag",
            "gyro_uncal_x", "gyro_uncal_y", "gyro_uncal_z", "gyro_uncal_mag",
            "temp", "light", "mic_r", "mic_diff", "camera", "shake",
            "mag_uncal_x", "mag_uncal_y", "mag_uncal_z", "mag_uncal_mag"
    };
    static final String[] UNITS = {
            "FS", "m/s^2", "m/s^2", "m/s^2", "m/s^2",
            "rad/s", "rad/s", "rad/s", "rad/s", "Pa",
            "uT", "uT", "uT", "uT",
            "m/s^2", "m/s^2", "m/s^2", "m/s^2",
            "rad/s", "rad/s", "rad/s", "rad/s",
            "C", "lux", "FS", "FS", "px", "counts",
            "uT", "uT", "uT", "uT"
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
    private final SensorTimebase timebase = new SensorTimebase();
    private com.kircherelectronics.fsensor.filter.gyroscope.fusion.complementary.OrientationFusedComplementary orientationFusion;
    private com.kircherelectronics.fsensor.linearacceleration.LinearAccelerationFusion linearFusion;
    private final float[] fusionAccel = new float[3];
    private final float[] fusionMag = new float[3];
    private final float[] fusionGyro = new float[3];

    private double lpAx, lpAy, lpAz, lpGx, lpGy, lpGz, lpBaro;
    private double lpMx, lpMy, lpMz, lpUMx, lpUMy, lpUMz, lpTemp, lpLight;
    private double magUMMean;
    private boolean lpInit;
    private long lastFilterNs = -1;
    private double magAMean, magGMean, magMMean, magUAMean, magUGMean;
    private boolean magInit;
    private boolean tempCompensate;
    private boolean motionRemoval;
    private final BaroMotion.Stream motion = new BaroMotion.Stream();
    private boolean motionAccelRegistered;
    private boolean useUsbMic;
    private boolean stereoMic;
    private int micChannels = 1;
    private String micInfo = "";
    private String lightNote = "";
    private String tempNote = "temperature unavailable";
    private final double[] channelRateHz = new double[N_CH];
    private final double[] channelJitterSec = new double[N_CH];
    private final long[] channelLastNs = new long[N_CH];
    private final int[] channelCount = new int[N_CH];
    private final double[] channelSumDt = new double[N_CH];
    private final double[] channelSumDt2 = new double[N_CH];
    private android.content.BroadcastReceiver batteryReceiver;
    private CameraVibeCapture cameraCapture;

    private double[] micNative = new double[0];
    private int micNativeCount;
    private long micNativeStartNs = -1;

    MultiChannelCapture(Context context, boolean[] enabled, String gravityMode, RawListener rawListener) {
        this(context, enabled, gravityMode, rawListener, false, false, false);
    }

    MultiChannelCapture(Context context, boolean[] enabled, String gravityMode, RawListener rawListener,
                        boolean tempCompensate, boolean useUsbMic, boolean cameraEnabled) {
        this.context = context.getApplicationContext();
        this.enabled = enabled;
        this.gravityMode = gravityMode == null ? "linear" : gravityMode;
        this.rawListener = rawListener;
        this.tempCompensate = tempCompensate;
        this.useUsbMic = useUsbMic;
        this.cameraEnabled = cameraEnabled;
    }

    private boolean cameraEnabled;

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
            // FSensor complementary fusion needs gyro and magnetometer even if those channels are off.
            Sensor gyroForFusion = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
            Sensor magForFusion = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
            if (gyroForFusion != null) register(gyroForFusion, handler);
            if (magForFusion != null) register(magForFusion, handler);
            orientationFusion = new com.kircherelectronics.fsensor.filter.gyroscope.fusion.complementary.OrientationFusedComplementary();
            linearFusion = new com.kircherelectronics.fsensor.linearacceleration.LinearAccelerationFusion(orientationFusion);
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
            motionRemoval = android.preference.PreferenceManager
                    .getDefaultSharedPreferences(context).getBoolean("baroMotionRemoval", true);
            if (motionRemoval) {
                Sensor rawAccel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
                if (rawAccel != null) {
                    register(rawAccel, handler);
                    motionAccelRegistered = true;
                }
                Sensor grav = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY);
                if (grav == null) grav = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
                if (grav != null) register(grav, handler);
                Sensor tempForRho = sensorManager.getDefaultSensor(Sensor.TYPE_AMBIENT_TEMPERATURE);
                if (tempForRho != null) register(tempForRho, handler);
            }
        }
        if (anyEnabled(CH_MX, CH_MY, CH_MZ, CH_MMAG)) {
            Sensor mag = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
            if (mag != null) {
                register(mag, handler);
                anySensor = true;
            }
        }
        if (anyEnabled(CH_UMX, CH_UMY, CH_UMZ, CH_UMMAG)) {
            Sensor um = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED);
            if (um != null) {
                register(um, handler);
                anySensor = true;
            }
        }
        if (anyEnabled(CH_UAX, CH_UAY, CH_UAZ, CH_UAMAG)) {
            Sensor ua = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER_UNCALIBRATED);
            if (ua != null) {
                register(ua, handler);
                anySensor = true;
            }
        }
        if (anyEnabled(CH_UGX, CH_UGY, CH_UGZ, CH_UGMAG)) {
            Sensor ug = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE_UNCALIBRATED);
            if (ug != null) {
                register(ug, handler);
                anySensor = true;
            }
        }
        if (enabled[CH_TEMP] || tempCompensate) {
            Sensor temp = sensorManager.getDefaultSensor(Sensor.TYPE_AMBIENT_TEMPERATURE);
            if (temp != null) {
                register(temp, handler);
                tempNote = "ambient temperature UNCALIBRATED";
                anySensor = true;
            } else {
                startBatteryTempProxy();
                tempNote = "battery temperature proxy, not ambient";
                anySensor = true;
            }
        }
        if (enabled[CH_LIGHT]) {
            Sensor light = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);
            if (light != null) {
                register(light, handler);
                anySensor = true;
                if (light.getReportingMode() != Sensor.REPORTING_MODE_CONTINUOUS) {
                    lightNote = "Light sensor is on-change/low rate; 100/120 Hz flicker may be invisible.";
                } else if (light.getMinDelay() > 10000) {
                    lightNote = String.format(Locale.US,
                            "Light sensor max ~%.1f Hz; 100/120 Hz flicker may be invisible.",
                            1e6 / light.getMinDelay());
                } else {
                    lightNote = "Light sensor continuous.";
                }
            }
        }
        if (cameraEnabled && enabled[CH_CAMERA]) {
            cameraCapture = new CameraVibeCapture(context, new CameraVibeCapture.Listener() {
                @Override
                public void onCameraSample(long elapsedNs, double value) {
                    noteRate(CH_CAMERA, elapsedNs);
                    pushChannel(CH_CAMERA, elapsedNs, value);
                }
            });
            if (!cameraCapture.start()) {
                Log.w(TAG, "Camera vibration capture failed: " + cameraCapture.getFailReason());
            } else {
                anySensor = true;
            }
        }
        if (enabled[CH_MIC] || enabled[CH_MIC_R] || enabled[CH_MIC_DIFF]) {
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
        int rate = highestSupportedRate();
        int channelMask = AudioFormat.CHANNEL_IN_MONO;
        stereoMic = false;
        if (enabled[CH_MIC_R] || enabled[CH_MIC_DIFF]) {
            int stereoBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            if (stereoBuf > 0) {
                channelMask = AudioFormat.CHANNEL_IN_STEREO;
                stereoMic = true;
            }
        }
        int minBuf = AudioRecord.getMinBufferSize(rate, channelMask, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) {
            failReason = "Mic buffer error";
            return false;
        }
        int[] sources = new int[] {
                Build.VERSION.SDK_INT >= 24 ? MediaRecorder.AudioSource.UNPROCESSED : MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC
        };
        recorder = null;
        for (int src : sources) {
            try {
                AudioRecord rec = new AudioRecord(src, rate, channelMask, AudioFormat.ENCODING_PCM_16BIT, minBuf * 4);
                if (rec.getState() == AudioRecord.STATE_INITIALIZED) {
                    recorder = rec;
                    micInfo = "source=" + src + " rate=" + rec.getSampleRate()
                            + " ch=" + (stereoMic ? 2 : 1);
                    break;
                }
                rec.release();
            } catch (Exception ignored) {
            }
        }
        if (recorder == null) {
            failReason = "Mic init failed";
            return false;
        }
        if (useUsbMic && Build.VERSION.SDK_INT >= 23) {
            android.media.AudioDeviceInfo usb = findUsbInput();
            if (usb != null) {
                recorder.setPreferredDevice(usb);
                micInfo += " usb=" + usb.getProductName();
            } else {
                micInfo += " usb=none";
            }
        }
        micChannels = stereoMic ? 2 : 1;
        micRateHz = recorder.getSampleRate();
        recorder.startRecording();
        micThread = new Thread(this::micLoop, "fusion-mic");
        micThread.start();
        return true;
    }

    static int highestSupportedRate() {
        int[] rates = {192000, 96000, 48000, 44100, 22050, 16000, 11025, 8000};
        for (int rate : rates) {
            int buf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (buf > 0) return rate;
        }
        return 16000;
    }

    static String supportedRatesText() {
        StringBuilder sb = new StringBuilder();
        int[] rates = {8000, 11025, 16000, 22050, 32000, 44100, 48000, 96000, 192000};
        for (int rate : rates) {
            int buf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (buf > 0) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(rate);
            }
        }
        return sb.toString();
    }

    private android.media.AudioDeviceInfo findUsbInput() {
        if (Build.VERSION.SDK_INT < 23) return null;
        android.media.AudioManager am = (android.media.AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return null;
        for (android.media.AudioDeviceInfo d : am.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS)) {
            int t = d.getType();
            if (t == android.media.AudioDeviceInfo.TYPE_USB_DEVICE
                    || t == android.media.AudioDeviceInfo.TYPE_USB_HEADSET
                    || t == android.media.AudioDeviceInfo.TYPE_USB_ACCESSORY) {
                return d;
            }
        }
        return null;
    }

    private void micLoop() {
        short[] buf = new short[512 * Math.max(1, micChannels)];
        AudioTimestamp ts = Build.VERSION.SDK_INT >= 24 ? new AudioTimestamp() : null;
        long frames = 0;
        long startElapsed = SystemClock.elapsedRealtimeNanos();
        while (running && recorder != null) {
            int n = recorder.read(buf, 0, buf.length);
            if (n <= 0) continue;
            int framesRead = n / Math.max(1, micChannels);
            long chunkStartNs;
            if (ts != null && recorder.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                long elapsed = ts.nanoTime + elapsedMinusNano;
                long framesAgo = frames + framesRead - ts.framePosition;
                chunkStartNs = elapsed - (long) (framesAgo * 1e9 / micRateHz);
            } else {
                chunkStartNs = startElapsed + (long) (frames * 1e9 / micRateHz);
            }
            frames += framesRead;
            double[] left = new double[framesRead];
            double[] right = new double[framesRead];
            for (int i = 0; i < framesRead; i++) {
                if (micChannels == 2) {
                    left[i] = buf[2 * i] / 32768.0;
                    right[i] = buf[2 * i + 1] / 32768.0;
                } else {
                    left[i] = buf[i] / 32768.0;
                    right[i] = left[i];
                }
            }
            ingestMic(chunkStartNs, left, right);
        }
    }

    private double[] micNativeR = new double[0];

    private synchronized void ingestMic(long startNs, double[] left, double[] right) {
        if (micNativeCount + left.length > micNative.length) {
            double[] nbuf = new double[Math.max(micNative.length * 2, micNativeCount + left.length + 16)];
            double[] rbuf = new double[nbuf.length];
            System.arraycopy(micNative, 0, nbuf, 0, micNativeCount);
            System.arraycopy(micNativeR, 0, rbuf, 0, micNativeCount);
            micNative = nbuf;
            micNativeR = rbuf;
        }
        if (micNativeStartNs < 0) micNativeStartNs = startNs;
        System.arraycopy(left, 0, micNative, micNativeCount, left.length);
        System.arraycopy(right, 0, micNativeR, micNativeCount, right.length);
        micNativeCount += left.length;
        int factor = Math.max(1, (int) Math.round(micRateHz / sharedRateHz));
        if (micNativeCount >= factor * 8 + 64) {
            double[] decL = FusionMath.decimate(copyMic(), factor, 0.45 / factor);
            double[] decR = FusionMath.decimate(copyMicR(), factor, 0.45 / factor);
            long t0 = micNativeStartNs;
            int keep = Math.min(micNativeCount, 64);
            System.arraycopy(micNative, micNativeCount - keep, micNative, 0, keep);
            System.arraycopy(micNativeR, micNativeCount - keep, micNativeR, 0, keep);
            micNativeStartNs = micNativeStartNs + (long) ((micNativeCount - keep) * 1e9 / micRateHz);
            micNativeCount = keep;
            double dt = factor / micRateHz;
            for (int i = 0; i < decL.length; i++) {
                long t = t0 + (long) (i * dt * 1e9);
                noteRate(CH_MIC, t);
                pushChannel(CH_MIC, t, decL[i]);
                if (i < decR.length) {
                    pushChannel(CH_MIC_R, t, decR[i]);
                    pushChannel(CH_MIC_DIFF, t, decL[i] - decR[i]);
                }
            }
        }
    }

    private double[] copyMicR() {
        double[] c = new double[micNativeCount];
        System.arraycopy(micNativeR, 0, c, 0, Math.min(micNativeR.length, micNativeCount));
        return c;
    }

    private double[] copyMic() {
        double[] c = new double[micNativeCount];
        System.arraycopy(micNative, 0, c, 0, micNativeCount);
        return c;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!running || event == null || event.values == null) return;
        long ts = timebase.toElapsedRealtimeNanos(event.timestamp);
        int type = event.sensor.getType();
        if (type == Sensor.TYPE_GRAVITY) {
            motion.setGravity(event.values[0], event.values[1], event.values[2]);
            return;
        }
        if (type == Sensor.TYPE_ROTATION_VECTOR && motionRemoval) {
            float[] rot = new float[9];
            SensorManager.getRotationMatrixFromVector(rot, event.values);
            motion.setGravity(rot[6] * SensorManager.GRAVITY_EARTH,
                    rot[7] * SensorManager.GRAVITY_EARTH,
                    rot[8] * SensorManager.GRAVITY_EARTH);
            return;
        }
        if (type == Sensor.TYPE_PRESSURE) {
            float hpa = event.values[0];
            if (motionRemoval) hpa = (float) (motion.correct(hpa * 100.0) / 100.0);
            highPassBaro(ts, hpa);
            double pa = (hpa - lpBaro) * 100.0;
            if (tempCompensate) {
                pa -= 12.0 * lpTemp; // simple linear temp compensation, UNCALIBRATED
            }
            noteRate(CH_BARO, ts);
            pushChannel(CH_BARO, ts, pa);
            return;
        }
        if (type == Sensor.TYPE_AMBIENT_TEMPERATURE) {
            float c = event.values[0];
            if (motionRemoval) motion.setTemperatureC(c);
            double dt = filterDt(ts);
            double alpha = dt / (1.0 / (2 * Math.PI * 0.02) + dt);
            lpTemp += alpha * (c - lpTemp);
            noteRate(CH_TEMP, ts);
            pushChannel(CH_TEMP, ts, c - lpTemp);
            return;
        }
        if (type == Sensor.TYPE_LIGHT) {
            float lux = event.values[0];
            double dt = filterDt(ts);
            double alpha = dt / (1.0 / (2 * Math.PI * 0.5) + dt);
            lpLight += alpha * (lux - lpLight);
            noteRate(CH_LIGHT, ts);
            pushChannel(CH_LIGHT, ts, lux - lpLight);
            return;
        }
        float x = event.values[0];
        float y = event.values.length > 1 ? event.values[1] : 0;
        float z = event.values.length > 2 ? event.values[2] : 0;
        if (type == Sensor.TYPE_MAGNETIC_FIELD) {
            highPass3(ts, x, y, z, true);
            x -= lpMx; y -= lpMy; z -= lpMz;
            noteRate(CH_MX, ts);
            pushChannel(CH_MX, ts, x);
            pushChannel(CH_MY, ts, y);
            pushChannel(CH_MZ, ts, z);
            double mag = Math.sqrt(x * x + y * y + z * z);
            magMMean += 0.01 * (mag - magMMean);
            pushChannel(CH_MMAG, ts, mag - magMMean);
            return;
        }
        if (type == Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED) {
            double dt = filterDt(ts);
            double alpha = dt / (1.0 / (2 * Math.PI * 0.25) + dt);
            lpUMx += alpha * (x - lpUMx);
            lpUMy += alpha * (y - lpUMy);
            lpUMz += alpha * (z - lpUMz);
            x -= lpUMx; y -= lpUMy; z -= lpUMz;
            noteRate(CH_UMX, ts);
            pushChannel(CH_UMX, ts, x);
            pushChannel(CH_UMY, ts, y);
            pushChannel(CH_UMZ, ts, z);
            double mag = Math.sqrt(x * x + y * y + z * z);
            magUMMean += 0.01 * (mag - magUMMean);
            pushChannel(CH_UMMAG, ts, mag - magUMMean);
            return;
        }
        if (type == Sensor.TYPE_GYROSCOPE_UNCALIBRATED) {
            noteRate(CH_UGX, ts);
            pushChannel(CH_UGX, ts, x);
            pushChannel(CH_UGY, ts, y);
            pushChannel(CH_UGZ, ts, z);
            double mag = Math.sqrt(x * x + y * y + z * z);
            magUGMean += 0.01 * (mag - magUGMean);
            pushChannel(CH_UGMAG, ts, mag - magUGMean);
            return;
        }
        if (type == Sensor.TYPE_ACCELEROMETER_UNCALIBRATED) {
            noteRate(CH_UAX, ts);
            pushChannel(CH_UAX, ts, x);
            pushChannel(CH_UAY, ts, y);
            pushChannel(CH_UAZ, ts, z);
            double mag = Math.sqrt(x * x + y * y + z * z);
            magUAMean += 0.01 * (mag - magUAMean);
            pushChannel(CH_UAMAG, ts, mag - magUAMean);
            return;
        }
        if (type == Sensor.TYPE_MAGNETIC_FIELD && orientationFusion != null) {
            fusionMag[0] = event.values[0];
            fusionMag[1] = event.values[1];
            fusionMag[2] = event.values[2];
            // Magnetometer is applied on the next gyroscope fusion step.
        }
        if (type == Sensor.TYPE_GYROSCOPE && orientationFusion != null) {
            fusionGyro[0] = event.values[0];
            fusionGyro[1] = event.values[1];
            fusionGyro[2] = event.values[2];
            orientationFusion.calculateFusedOrientation(fusionGyro, ts, fusionAccel, fusionMag);
        }
        if (type == Sensor.TYPE_GYROSCOPE) {
            highPassGyro(ts, x, y, z);
            x -= lpGx; y -= lpGy; z -= lpGz;
            noteRate(CH_GX, ts);
            pushChannel(CH_GX, ts, x);
            pushChannel(CH_GY, ts, y);
            pushChannel(CH_GZ, ts, z);
            double mag = Math.sqrt(x * x + y * y + z * z);
            if (!magInit) { magGMean = mag; magInit = true; }
            magGMean += 0.01 * (mag - magGMean);
            pushChannel(CH_GMAG, ts, mag - magGMean);
        } else if (type == Sensor.TYPE_ACCELEROMETER || type == Sensor.TYPE_LINEAR_ACCELERATION) {
            if (motionRemoval && type == Sensor.TYPE_ACCELEROMETER) {
                motion.onAccel(ts, event.values[0], event.values[1], event.values[2]);
            }
            boolean fusionAccelOn = enabled[CH_AX] || enabled[CH_AY] || enabled[CH_AZ] || enabled[CH_AMAG];
            if (!fusionAccelOn) return;
            if ("linear".equals(gravityMode) && type == Sensor.TYPE_ACCELEROMETER
                    && linearFusion == null
                    && sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) != null) {
                return;
            }
            if (linearFusion != null && type == Sensor.TYPE_ACCELEROMETER) {
                fusionAccel[0] = x; fusionAccel[1] = y; fusionAccel[2] = z;
                // Orientation is updated on the gyroscope sample.
                float[] lin = linearFusion.filter(fusionAccel);
                if (lin != null && lin.length >= 3) {
                    x = lin[0]; y = lin[1]; z = lin[2];
                }
            } else if (!"linear".equals(gravityMode) || type == Sensor.TYPE_ACCELEROMETER) {
                highPassAccel(ts, x, y, z);
                x -= lpAx; y -= lpAy; z -= lpAz;
            }
            noteRate(CH_AX, ts);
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
        if (cameraCapture != null) {
            cameraCapture.stop();
            cameraCapture = null;
        }
        if (batteryReceiver != null) {
            try { context.unregisterReceiver(batteryReceiver); } catch (Exception ignored) {}
            batteryReceiver = null;
        }
        synchronized (lock) { lock.notifyAll(); }
    }

    double getSharedRateHz() { return sharedRateHz; }
    String getFailReason() { return failReason; }
    String getMicInfo() { return micInfo; }
    String getLightNote() { return lightNote; }
    String getTempNote() { return tempNote; }
    double[] getChannelRateHz() { return channelRateHz.clone(); }
    double[] getChannelJitterSec() { return channelJitterSec.clone(); }

    private boolean anyEnabled(int a, int b, int c, int d) {
        return enabled[a] || enabled[b] || enabled[c] || enabled[d];
    }

    private void noteRate(int ch, long ts) {
        if (channelLastNs[ch] > 0 && ts > channelLastNs[ch]) {
            double dt = (ts - channelLastNs[ch]) * 1e-9;
            if (dt > 0 && dt < 1) {
                channelCount[ch]++;
                channelSumDt[ch] += dt;
                channelSumDt2[ch] += dt * dt;
                channelRateHz[ch] = channelCount[ch] / channelSumDt[ch];
                double mean = channelSumDt[ch] / channelCount[ch];
                double var = channelSumDt2[ch] / channelCount[ch] - mean * mean;
                channelJitterSec[ch] = var > 0 ? Math.sqrt(var) : 0;
            }
        }
        channelLastNs[ch] = ts;
    }

    private void startBatteryTempProxy() {
        batteryReceiver = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(android.content.Context c, android.content.Intent intent) {
                int t = intent.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                if (t == Integer.MIN_VALUE) return;
                double tempC = t / 10.0;
                long ts = SystemClock.elapsedRealtimeNanos();
                lpTemp += 0.05 * (tempC - lpTemp);
                noteRate(CH_TEMP, ts);
                pushChannel(CH_TEMP, ts, tempC - lpTemp);
            }
        };
        context.registerReceiver(batteryReceiver, new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
    }

    private void highPass3(long ts, float x, float y, float z, boolean mag) {
        double dt = filterDt(ts);
        double alpha = dt / (1.0 / (2 * Math.PI * 0.25) + dt);
        lpMx += alpha * (x - lpMx);
        lpMy += alpha * (y - lpMy);
        lpMz += alpha * (z - lpMz);
    }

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
