package org.woheller69.audio_analyzer_for_android;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.util.Locale;

/** Runs one calibration or probe test, with pause, restart, and stop. */
public class SingleTestActivity extends AppCompatActivity implements SensorEventListener {
    private String test;
    private TextView status;
    private Ring ring;
    private volatile boolean running;
    private volatile boolean paused;
    private Thread worker;
    private SensorManager sensors;
    private float accel = Float.NaN;
    private float gyro;
    private float mag;
    private double turn;
    private long lastNs;
    private Double zeroPa;
    private double smoothPa = Double.NaN;
    private final BaroMotion.Stream motion = new BaroMotion.Stream();

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        test = getIntent().getStringExtra("test");
        if (test == null) test = "noise";
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        root.addView(Ui.text(this, title(), 22, Ui.TEXT, false));
        status = Ui.text(this, "Ready", 16, Ui.TEXT, true);
        root.addView(status);
        ring = new Ring();
        ring.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 120), Ui.dp(this, 120)));
        root.addView(ring);
        LinearLayout row = new LinearLayout(this);
        row.addView(btn("Start", this::startTest));
        row.addView(btn("Pause", () -> paused = !paused));
        row.addView(btn("Restart", () -> { stopTest(); startTest(); }));
        row.addView(btn("Stop", this::stopTest));
        root.addView(row);
        setContentView(root);
        AppVersion.attach(this);
    }

    private android.widget.Button btn(String label, Runnable action) {
        android.widget.Button b = Ui.button(this, label, "Start".equals(label));
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private String title() {
        if ("sweep".equals(test)) return "Tone sweep";
        if ("pressure".equals(test)) return "Slow pressure";
        if ("lift".equals(test)) return "Barometer 1 m lift";
        if ("clap".equals(test)) return "Clap timing";
        if ("gravity".equals(test)) return "Accelerometer gravity flip";
        if ("gyro".equals(test)) return "Gyro turn";
        if ("figure8".equals(test)) return "Compass figure-8";
        return "Noise floor";
    }

    private void startTest() {
        stopTest();
        running = true;
        paused = false;
        zeroPa = null;
        smoothPa = Double.NaN;
        turn = 0;
        status.setText("Running");
        sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensors != null) {
            register(Sensor.TYPE_ACCELEROMETER);
            register(Sensor.TYPE_GYROSCOPE);
            register(Sensor.TYPE_MAGNETIC_FIELD);
            register(Sensor.TYPE_PRESSURE);
            register(Sensor.TYPE_GRAVITY);
        }
        if ("noise".equals(test) || "sweep".equals(test) || "pressure".equals(test) || "clap".equals(test)) {
            worker = new Thread(this::runAudio, "single-test");
            worker.start();
        } else if ("lift".equals(test)) {
            status.setText("Zeroed. Lift 1 m when ready.");
        }
    }

    private void register(int type) {
        Sensor s = sensors.getDefaultSensor(type);
        if (s != null) sensors.registerListener(this, s, SensorManager.SENSOR_DELAY_FASTEST);
    }

    private void stopTest() {
        running = false;
        if (worker != null) worker.interrupt();
        if (sensors != null) sensors.unregisterListener(this);
    }

    private void runAudio() {
        try {
            MicChannelProbe.Attempt cfg = new MicChannelProbe.Attempt();
            cfg.sampleRate = 48000;
            cfg.channels = 1;
            cfg.mask = android.media.AudioFormat.CHANNEL_IN_MONO;
            cfg.source = MediaRecorder.AudioSource.MIC;
            cfg.name = "single";
            int seconds = "noise".equals(test) ? 10 : "clap".equals(test) ? 4 : 20;
            long end = System.currentTimeMillis() + seconds * 1000L;
            while (running && System.currentTimeMillis() < end) {
                if (paused) { Thread.sleep(50); end += 50; continue; }
                final int left = (int) Math.max(0, (end - System.currentTimeMillis() + 999) / 1000);
                runOnUiThread(() -> {
                    ring.setProgress(1f - left / (float) seconds);
                    status.setText(left + " s left");
                });
                Thread.sleep(200);
            }
            if (!running) return;
            short[] pcm = MicChannelProbe.record(cfg, Math.min(1000, seconds * 1000));
            String report = "noise".equals(test) ? ProbeBands.noiseReport(pcm, 1, 48000)
                    : title() + " captured " + pcm.length + " samples.\n";
            runOnUiThread(() -> {
                ring.setProgress(1f);
                status.setText("Saved.\n" + report);
            });
            CalibrationStore.save(this, test, pcm.length, title() + " done");
        } catch (Exception e) {
            runOnUiThread(() -> status.setText("Stopped: " + e.getMessage()));
        }
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (!running || paused) return;
        int type = event.sensor.getType();
        if (type == Sensor.TYPE_GRAVITY) motion.setGravity(event.values[0], event.values[1], event.values[2]);
        if (type == Sensor.TYPE_ACCELEROMETER) {
            accel = (float) Math.sqrt(event.values[0] * event.values[0] + event.values[1] * event.values[1] + event.values[2] * event.values[2]);
            motion.onAccel(event.timestamp, event.values[0], event.values[1], event.values[2]);
            if ("gravity".equals(test)) status.setText(String.format(Locale.US, "%.3f m/s2", accel));
        } else if (type == Sensor.TYPE_GYROSCOPE) {
            gyro = event.values[2];
            if (lastNs > 0) turn += Math.toDegrees(gyro * (event.timestamp - lastNs) * 1e-9);
            lastNs = event.timestamp;
            if ("gyro".equals(test)) status.setText(String.format(Locale.US, "%.1f deg", turn));
        } else if (type == Sensor.TYPE_MAGNETIC_FIELD) {
            mag = (float) Math.sqrt(event.values[0] * event.values[0] + event.values[1] * event.values[1] + event.values[2] * event.values[2]);
            if ("figure8".equals(test)) status.setText(String.format(Locale.US, "Field %.1f uT. Move in a figure-8.", mag));
        } else if (type == Sensor.TYPE_PRESSURE && "lift".equals(test)) {
            double pa = motion.correct(event.values[0] * 100.0);
            if (Double.isNaN(smoothPa)) smoothPa = pa;
            else smoothPa += 0.2 * (pa - smoothPa);
            if (zeroPa == null) zeroPa = smoothPa;
            status.setText(String.format(Locale.US, "Change from zero %.1f Pa", smoothPa - zeroPa));
        }
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override protected void onDestroy() {
        stopTest();
        super.onDestroy();
    }

    private final class Ring extends View {
        private float progress;
        Ring() { super(SingleTestActivity.this); }
        void setProgress(float p) { progress = Math.max(0, Math.min(1, p)); invalidate(); }
        @Override protected void onDraw(Canvas c) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(10);
            p.setColor(Ui.LINE);
            c.drawCircle(getWidth() / 2f, getHeight() / 2f, getWidth() / 2f - 12, p);
            p.setColor(Ui.ACCENT);
            c.drawArc(12, 12, getWidth() - 12, getHeight() - 12, -90, 360 * progress, false, p);
        }
    }
}
