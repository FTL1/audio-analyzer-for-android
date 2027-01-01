package org.woheller69.audio_analyzer_for_android;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StrictMode;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

/** One calibration test. Sensors, audio, and DSP stay off the UI thread. */
public class SingleTestActivity extends AppCompatActivity implements SensorEventListener {
    private TestSession session;
    private TextView status;
    private Ring ring;
    private final SensorHub hub = new SensorHub();
    private TextToSpeech tts;
    private Thread worker;
    private Thread fake;
    private volatile boolean alive;
    private long startedAt;
    private long pausedAccum;
    private long pauseStarted;
    private boolean fakeMode;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (session == null || session.done) return;
            if ("Stopped".equals(session.state) || "Partial".equals(session.state) && !alive) return;
            if ("Running".equals(session.state) || "Paused".equals(session.state)) {
                if (audioTest() && !fakeMode && !session.paused) {
                    session.ring = Math.min(0.99f, elapsed() / (float) session.durationMs());
                } else {
                    session.tick(elapsed());
                }
                render();
                if (session.done) finishSave();
                else ui.postDelayed(this, 100);
            }
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        StrictMode.setThreadPolicy(new StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build());
        fakeMode = TestHooks.fake(this, getIntent());
        session = new TestSession(getIntent().getStringExtra("test"), TestHooks.fast(this, getIntent()));
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        root.addView(Ui.text(this, session.title(), 22, Ui.TEXT, false));
        root.addView(Ui.text(this, session.instructions(), 15, Ui.MUTED, false));
        status = Ui.text(this, "Ready", 16, Ui.TEXT, true);
        status.setContentDescription("test-status");
        root.addView(status);
        ring = new Ring();
        ring.setContentDescription("progress-ring");
        ring.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 120), Ui.dp(this, 120)));
        root.addView(ring);
        root.addView(btn("Start", this::startTest));
        root.addView(btn("Pause", () -> {
            if ("Running".equals(session.state)) pauseStarted = SystemClock.elapsedRealtime();
            else if ("Paused".equals(session.state) && pauseStarted > 0) {
                pausedAccum += SystemClock.elapsedRealtime() - pauseStarted;
                pauseStarted = 0;
            }
            session.pause();
            render();
        }));
        root.addView(btn("Restart", () -> { release(false); startTest(); }));
        root.addView(btn("Stop", () -> { session.stop(); release(false); render(); saveStatus(); }));
        scroll.addView(root);
        setContentView(scroll);
        AppVersion.attach(this);
        tts = new TextToSpeech(this, s -> {});
        render();
    }

    private android.widget.Button btn(String label, Runnable action) {
        android.widget.Button b = Ui.button(this, label, "Start".equals(label));
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void startTest() {
        release(false);
        session.start();
        alive = true;
        startedAt = SystemClock.elapsedRealtime();
        pausedAccum = 0;
        pauseStarted = 0;
        if (tts != null && getSharedPreferences("ui_v3", MODE_PRIVATE).getBoolean("voicePrompts", true)) {
            tts.speak(session.instructions().replace('\n', ' '), TextToSpeech.QUEUE_FLUSH, null, "test");
        }
        if (fakeMode) startFake();
        else {
            hub.start(this, this, Sensor.TYPE_PRESSURE, Sensor.TYPE_GYROSCOPE,
                    Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_MAGNETIC_FIELD, Sensor.TYPE_GRAVITY);
            if (audioTest()) {
                worker = new Thread(this::runAudio, "single-test-audio");
                worker.start();
            }
        }
        render();
        ui.post(tick);
    }

    private boolean audioTest() {
        return "noise".equals(session.id) || "sweep".equals(session.id)
                || "pressure".equals(session.id) || "clap".equals(session.id);
    }

    private void startFake() {
        fake = new Thread(() -> {
            while (alive && !session.done) {
                if (!session.paused) FakeCapture.drive(session, elapsed());
                try { Thread.sleep(50); } catch (InterruptedException e) { return; }
            }
            if (alive && audioTest() && !session.done) {
                short[] pcm = FakeCapture.pcm(session.id, 48000, 400);
                session.onSample();
                String report = "noise".equals(session.id) ? ProbeBands.noiseReport(pcm, 1, 48000)
                        : session.title() + " captured " + pcm.length + " fake samples.";
                session.finish(report);
                ui.post(this::finishSave);
            }
        }, "single-test-fake");
        fake.start();
    }

    private void runAudio() {
        try {
            MicChannelProbe.Attempt cfg = new MicChannelProbe.Attempt();
            cfg.sampleRate = 48000;
            cfg.channels = 1;
            cfg.mask = android.media.AudioFormat.CHANNEL_IN_MONO;
            cfg.source = android.media.MediaRecorder.AudioSource.MIC;
            cfg.name = "single";
            int millis = (int) session.durationMs();
            short[] pcm = MicChannelProbe.record(cfg, millis);
            if (!alive) return;
            session.onSample();
            String report = "noise".equals(session.id) ? ProbeBands.noiseReport(pcm, 1, 48000)
                    : session.title() + " captured " + pcm.length + " samples.";
            session.finish(report);
            ui.post(this::finishSave);
        } catch (Exception e) {
            session.finish();
            ui.post(() -> {
                if (!session.done) session.finish();
                status.setText("Failed\n" + e.getMessage());
                saveStatus();
            });
        }
    }

    private long elapsed() {
        long now = SystemClock.elapsedRealtime();
        long paused = pausedAccum + ("Paused".equals(session.state) && pauseStarted > 0 ? now - pauseStarted : 0);
        return Math.max(0, now - startedAt - paused);
    }

    private void finishSave() {
        if (!session.done) return;
        alive = false;
        release(false);
        saveStatus();
        render();
    }

    private void saveStatus() {
        getSharedPreferences("ui_v3", MODE_PRIVATE).edit()
                .putString("test_" + session.id, session.state)
                .putString("result_" + session.id, session.result)
                .apply();
        CalibrationStore.saveTest(this, session.id, session.state, session.result);
    }

    private void render() {
        if ("Ready".equals(session.state)) status.setText("Ready");
        else status.setText(session.state + "\n" + session.result);
        ring.setProgress(session.ring);
        ring.setContentDescription("progress-ring " + Math.round(session.ring * 100));
    }

    private void release(boolean partial) {
        alive = false;
        ui.removeCallbacks(tick);
        hub.stop();
        if (worker != null) worker.interrupt();
        if (fake != null) fake.interrupt();
        worker = null;
        fake = null;
        if (partial && ("Running".equals(session.state) || "Paused".equals(session.state))) {
            session.stop();
            saveStatus();
        }
    }

    @Override public void onSensorChanged(SensorEvent event) {
        int type = event.sensor.getType();
        if (type == Sensor.TYPE_PRESSURE) session.onPressure(event.values[0] * 100.0);
        else if (type == Sensor.TYPE_GYROSCOPE) session.onTurnRate(event.timestamp, event.values[2]);
        else if (type == Sensor.TYPE_ACCELEROMETER || type == Sensor.TYPE_GRAVITY) {
            float mag = (float) Math.sqrt(event.values[0] * event.values[0]
                    + event.values[1] * event.values[1] + event.values[2] * event.values[2]);
            session.onAccel(mag);
        } else if (type == Sensor.TYPE_MAGNETIC_FIELD) {
            float mag = (float) Math.sqrt(event.values[0] * event.values[0]
                    + event.values[1] * event.values[1] + event.values[2] * event.values[2]);
            session.onMag(mag);
        } else session.onSample();
    }

    @Override public void onAccuracyChanged(android.hardware.Sensor sensor, int accuracy) {}

    @Override protected void onPause() {
        release(true);
        super.onPause();
    }

    @Override protected void onDestroy() {
        release(false);
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }

    private final class Ring extends android.view.View {
        private float progress;
        Ring() { super(SingleTestActivity.this); }
        void setProgress(float p) { progress = p; postInvalidate(); }
        @Override protected void onDraw(Canvas c) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(10);
            p.setColor(Ui.LINE);
            c.drawCircle(getWidth() / 2f, getHeight() / 2f, Math.max(8, getWidth() / 2f - 12), p);
            p.setColor(Ui.ACCENT);
            c.drawArc(12, 12, getWidth() - 12, getHeight() - 12, -90, 360 * progress, false, p);
        }
    }
}
