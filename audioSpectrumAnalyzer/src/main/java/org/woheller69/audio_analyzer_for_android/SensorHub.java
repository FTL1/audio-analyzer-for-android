package org.woheller69.audio_analyzer_for_android;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.HandlerThread;

/** Registers sensors on a background thread and always unregisters on stop. */
public final class SensorHub {
    private HandlerThread thread;
    private SensorManager sensors;
    private SensorEventListener listener;

    public synchronized void start(Context context, SensorEventListener listener, int... types) {
        stop();
        this.listener = listener;
        sensors = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        if (sensors == null || listener == null) return;
        thread = new HandlerThread("sensor-hub");
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        for (int type : types) {
            Sensor sensor = sensors.getDefaultSensor(type);
            if (sensor != null) {
                sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME, handler);
            }
        }
    }

    public synchronized void stop() {
        if (sensors != null && listener != null) sensors.unregisterListener(listener);
        if (thread != null) thread.quitSafely();
        thread = null;
        listener = null;
    }
}
