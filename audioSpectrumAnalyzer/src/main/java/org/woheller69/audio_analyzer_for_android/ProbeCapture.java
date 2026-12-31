package org.woheller69.audio_analyzer_for_android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.HandlerThread;

import java.util.ArrayList;
import java.util.List;

/** Records UNPROCESSED mics together with barometer, accelerometer, gravity, and temperature. */
public final class ProbeCapture {
    private ProbeCapture() {}

    public static final class Result {
        public short[] pcm;
        public int channels;
        public int sampleRate;
        public double[] baroPa;
        public double[] baroT;
        public double baroHz;
        public double[] ax, ay, az, at;
        public double[] gx, gy, gz, gt;
        public double tempC = Double.NaN;
        public String sensorNote = "";
    }

    public static Result recordSensors(Context context, int millis) throws Exception {
        return record(context, null, millis);
    }

    @SuppressLint("MissingPermission")
    public static Result record(Context context, MicChannelProbe.Attempt cfg, int millis) throws Exception {
        final Result r = new Result();
        r.channels = cfg == null ? 0 : Math.max(1, cfg.channels);
        r.sampleRate = cfg == null ? 0 : cfg.sampleRate;
        final List<Double> baro = new ArrayList<>();
        final List<Double> baroT = new ArrayList<>();
        final List<double[]> accel = new ArrayList<>();
        final List<double[]> grav = new ArrayList<>();
        final double[] temp = {Double.NaN};
        final long t0 = System.nanoTime();
        SensorManager sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        SensorEventListener listener = new SensorEventListener() {
            @Override public void onSensorChanged(SensorEvent event) {
                double t = (System.nanoTime() - t0) * 1e-9;
                int type = event.sensor.getType();
                if (type == Sensor.TYPE_PRESSURE) {
                    baro.add(event.values[0] * 100.0);
                    baroT.add(t);
                } else if (type == Sensor.TYPE_ACCELEROMETER) {
                    accel.add(new double[] {t, event.values[0], event.values[1], event.values[2]});
                } else if (type == Sensor.TYPE_GRAVITY || type == Sensor.TYPE_ROTATION_VECTOR) {
                    if (type == Sensor.TYPE_GRAVITY) {
                        grav.add(new double[] {t, event.values[0], event.values[1], event.values[2]});
                    } else {
                        float[] rot = new float[9];
                        float[] g = new float[3];
                        SensorManager.getRotationMatrixFromVector(rot, event.values);
                        // Device Z in world. Gravity in device frame is the third row times g.
                        g[0] = rot[6] * SensorManager.GRAVITY_EARTH;
                        g[1] = rot[7] * SensorManager.GRAVITY_EARTH;
                        g[2] = rot[8] * SensorManager.GRAVITY_EARTH;
                        grav.add(new double[] {t, g[0], g[1], g[2]});
                    }
                } else if (type == Sensor.TYPE_AMBIENT_TEMPERATURE) {
                    temp[0] = event.values[0];
                }
            }
            @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
        };
        boolean baroOk = false;
        HandlerThread sensorThread = new HandlerThread("probe-sensors");
        sensorThread.start();
        Handler sensorHandler = new Handler(sensorThread.getLooper());
        if (sm != null) {
            Sensor p = sm.getDefaultSensor(Sensor.TYPE_PRESSURE);
            Sensor a = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            Sensor g = sm.getDefaultSensor(Sensor.TYPE_GRAVITY);
            if (g == null) g = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            Sensor tempSensor = sm.getDefaultSensor(Sensor.TYPE_AMBIENT_TEMPERATURE);
            if (p != null) baroOk = sm.registerListener(listener, p, SensorManager.SENSOR_DELAY_FASTEST, sensorHandler);
            if (a != null) sm.registerListener(listener, a, SensorManager.SENSOR_DELAY_FASTEST, sensorHandler);
            if (g != null) sm.registerListener(listener, g, SensorManager.SENSOR_DELAY_GAME, sensorHandler);
            if (tempSensor != null) sm.registerListener(listener, tempSensor, SensorManager.SENSOR_DELAY_NORMAL, sensorHandler);
            r.sensorNote = "barometer requested SENSOR_DELAY_FASTEST"
                    + (p == null ? "; no pressure sensor" : "; minDelayUs=" + p.getMinDelay())
                    + (g == null ? "; no gravity or rotation vector" : "; gravity from " + g.getName());
        }
        try {
            if (cfg != null) r.pcm = MicChannelProbe.record(cfg, millis);
            else Thread.sleep(millis);
        } finally {
            if (sm != null) sm.unregisterListener(listener);
            sensorThread.quitSafely();
        }
        r.baroPa = toArray(baro);
        r.baroT = toArray(baroT);
        if (r.baroT.length >= 2) {
            r.baroHz = (r.baroT.length - 1) / Math.max(1e-6, r.baroT[r.baroT.length - 1] - r.baroT[0]);
        }
        split(accel, r, true);
        split(grav, r, false);
        r.tempC = temp[0];
        if (!baroOk) r.sensorNote += "; barometer did not register";
        return r;
    }

    private static void split(List<double[]> rows, Result r, boolean accel) {
        int n = rows.size();
        double[] t = new double[n], x = new double[n], y = new double[n], z = new double[n];
        for (int i = 0; i < n; i++) {
            t[i] = rows.get(i)[0];
            x[i] = rows.get(i)[1];
            y[i] = rows.get(i)[2];
            z[i] = rows.get(i)[3];
        }
        if (accel) {
            r.at = t; r.ax = x; r.ay = y; r.az = z;
        } else {
            r.gt = t; r.gx = x; r.gy = y; r.gz = z;
        }
    }

    private static double[] toArray(List<Double> v) {
        double[] out = new double[v.size()];
        for (int i = 0; i < out.length; i++) out[i] = v.get(i);
        return out;
    }
}
