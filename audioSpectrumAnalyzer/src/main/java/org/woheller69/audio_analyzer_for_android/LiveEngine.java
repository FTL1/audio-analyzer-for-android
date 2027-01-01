package org.woheller69.audio_analyzer_for_android;

import android.annotation.SuppressLint;
import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;

import java.util.ArrayList;
import java.util.List;

/** Live mic, barometer, and accelerometer capture for the v3 shell. */
public final class LiveEngine implements SensorEventListener {
    public interface Listener { void onFrame(Frame frame); }

    public static final class Frame {
        public double[] freq = new double[0];
        public double[] db = new double[0];
        public double dbA = Double.NaN;
        public double dbG = Double.NaN;
        public String weightLabel = "dB(A)";
        public double peakHz = Double.NaN;
        public double peakDb = Double.NaN;
        public String quality = "Waiting for microphone";
        public boolean mic;
        public boolean baro;
        public boolean accel;
        public double baroHz;
        public boolean clipping;
        public boolean moved;
        public final List<SourceId.Peak> peaks = new ArrayList<>();
    }

    private final Context context;
    private final Listener listener;
    private final UiPulse ui = new UiPulse(this::deliver);
    private volatile Frame latest;
    private volatile boolean fake;
    private volatile boolean running;
    private Thread thread;
    private SensorManager sensors;
    private HandlerThread sensorThread;
    private volatile float accelMag = 9.8f;
    private volatile float accelBase = 9.8f;
    private volatile int baroCount;
    private volatile long baroFirstNs;
    private volatile long baroLastNs;
    private volatile double baroHz;
    private volatile String weighting = "Auto";

    public void setWeighting(String weighting) {
        this.weighting = weighting == null ? "Auto" : weighting;
    }

    public void setFake(boolean fake) {
        this.fake = fake;
    }

    public LiveEngine(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    @SuppressLint("MissingPermission")
    public void start() {
        if (running) return;
        running = true;
        sensors = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        sensorThread = new HandlerThread("live-sensors");
        sensorThread.start();
        Handler sensorHandler = new Handler(sensorThread.getLooper());
        if (sensors != null) {
            Sensor a = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            Sensor p = sensors.getDefaultSensor(Sensor.TYPE_PRESSURE);
            if (a != null) sensors.registerListener(this, a, SensorManager.SENSOR_DELAY_GAME, sensorHandler);
            if (p != null) sensors.registerListener(this, p, SensorManager.SENSOR_DELAY_GAME, sensorHandler);
        }
        thread = new Thread(this::loop, "live-engine");
        thread.start();
    }

    public void stop() {
        running = false;
        ui.cancel();
        if (sensors != null) sensors.unregisterListener(this);
        if (sensorThread != null) sensorThread.quitSafely();
        sensorThread = null;
        if (thread != null) thread.interrupt();
    }

    public boolean isRunning() {
        return running;
    }

    private void publish(Frame frame) {
        latest = frame;
        ui.request();
    }

    private void deliver() {
        Frame frame = latest;
        if (running && frame != null) listener.onFrame(frame);
    }

    private void loop() {
        int rate = 48000;
        int n = 4096;
        if (fake) {
            fakeLoop(rate, n);
            return;
        }
        int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord rec = null;
        try {
            int source = Build.VERSION.SDK_INT >= 24 ? MediaRecorder.AudioSource.UNPROCESSED : MediaRecorder.AudioSource.MIC;
            rec = new AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, n * 2));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                rec.release();
                rec = new AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, n * 2));
            }
            rec.startRecording();
            short[] buf = new short[n];
            while (running) {
                int got = 0;
                while (running && got < n) {
                    int r = rec.read(buf, got, n - got);
                    if (r <= 0) break;
                    got += r;
                }
                if (got < n) continue;
                publish(analyze(buf, rate));
            }
        } catch (Exception e) {
            Frame frame = new Frame();
            frame.quality = "Microphone unavailable: " + e.getMessage();
            publish(frame);
        } finally {
            if (rec != null) {
                try { rec.stop(); } catch (Exception ignored) {}
                rec.release();
            }
        }
    }

    private void fakeLoop(int rate, int n) {
        short[] buf = new short[n];
        int phase = 0;
        while (running) {
            for (int i = 0; i < n; i++) {
                buf[i] = (short) (800 * Math.sin(2 * Math.PI * 7 * (phase + i) / rate));
            }
            phase += n;
            publish(analyze(buf, rate));
            try { Thread.sleep(20); } catch (InterruptedException e) { return; }
        }
    }

    private Frame analyze(short[] buf, int rate) {
        Frame f = new Frame();
        f.mic = true;
        f.baro = baroCount > 2;
        f.accel = true;
        f.baroHz = baroHz;
        int n = buf.length;
        double[] re = new double[n];
        double[] im = new double[n];
        double[] win = FusionMath.hann(n);
        double peak = 0;
        for (int i = 0; i < n; i++) {
            re[i] = buf[i] * win[i];
            peak = Math.max(peak, Math.abs(buf[i]));
        }
        FusionMath.fft(re, im);
        int bins = n / 2;
        f.freq = new double[bins];
        f.db = new double[bins];
        double powA = 0, powG = 0;
        double best = -999;
        int bestK = 1;
        for (int k = 1; k < bins; k++) {
            double mag = Math.hypot(re[k], im[k]) / (n / 2.0);
            double db = 20 * Math.log10(Math.max(mag, 1e-9) / 32768.0);
            f.freq[k] = k * rate / (double) n;
            f.db[k] = db;
            double lin = mag * mag;
            powA += lin * Math.pow(10, Weighting.apply("A", f.freq[k]) / 10.0);
            if (f.freq[k] >= 0.1 && f.freq[k] <= 20) {
                powG += lin * Math.pow(10, Weighting.apply("G", Math.max(f.freq[k], 1)) / 10.0);
            }
            if (db > best && f.freq[k] >= 0.1) {
                best = db;
                bestK = k;
            }
            if (k > 2 && k < bins - 2 && db > f.db[k - 1] && db >= -70) {
                // filled after loop for local peaks
            }
        }
        for (int k = 3; k < bins - 3; k++) {
            if (f.db[k] > f.db[k - 1] && f.db[k] >= f.db[k + 1] && f.db[k] > best - 25 && f.db[k] > -75) {
                f.peaks.add(new SourceId.Peak(f.freq[k], f.db[k]));
            }
        }
        f.peakHz = f.freq[bestK];
        f.peakDb = f.db[bestK];
        f.weightLabel = "Auto".equals(weighting) ? "dB(A)" : Weighting.unit(weighting);
        f.dbA = 20 * Math.log10(Math.sqrt(Math.max(powA, 1e-18)) / 32768.0);
        f.dbG = 20 * Math.log10(Math.sqrt(Math.max(powG, 1e-18)) / 32768.0);
        if (!"Auto".equals(weighting) && !"G".equals(weighting)) {
            double pow = 0;
            for (int k = 1; k < bins; k++) {
                double mag = Math.pow(10, f.db[k] / 20.0) * 32768.0;
                pow += mag * mag * Math.pow(10, Weighting.apply(weighting, Math.max(f.freq[k], 1)) / 10.0);
            }
            f.dbA = 20 * Math.log10(Math.sqrt(Math.max(pow, 1e-18)) / 32768.0);
        }
        f.clipping = peak > 32000;
        f.moved = Math.abs(accelMag - accelBase) > 1.6f;
        if (f.clipping) f.quality = "Quality: clipping";
        else if (f.moved) f.quality = "Quality: phone moved";
        else f.quality = "Quality: Good";
        accelBase += 0.05f * (accelMag - accelBase);
        return f;
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            float x = event.values[0], y = event.values[1], z = event.values[2];
            accelMag = (float) Math.sqrt(x * x + y * y + z * z);
        } else if (event.sensor.getType() == Sensor.TYPE_PRESSURE) {
            long now = event.timestamp;
            if (baroFirstNs == 0) baroFirstNs = now;
            baroLastNs = now;
            baroCount++;
            if (baroCount > 4 && baroLastNs > baroFirstNs) {
                baroHz = (baroCount - 1) * 1e9 / (baroLastNs - baroFirstNs);
            }
        }
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
