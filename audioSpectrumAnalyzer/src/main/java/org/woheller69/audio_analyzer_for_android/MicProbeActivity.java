package org.woheller69.audio_analyzer_for_android;

import android.Manifest;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Guided mic probe with paced claps, channel mapping, and a saved report. */
public class MicProbeActivity extends AppCompatActivity implements SensorEventListener {
    private static final int REQ = 91;
    private static final int CLAPS = 5;
    private static final String PLACE =
            "Lay the phone SCREEN-DOWN on a folded towel or soft cloth so the rear camera-bar mic faces open air and table vibration is damped.";
    private static final String[] CLAP_WHERE = {
            "Clap about 1 m away, off the bottom end by the USB-C port.",
            "Clap about 1 m away, off the top end.",
            "Clap about 1 m away, off the side."
    };
    private static final String[] MAP_WHERE = {
            "Tap or scratch lightly right next to Mic1, the bottom edge by USB-C.",
            "Tap or scratch lightly right next to Mic2, the back mic in the camera bar.",
            "Tap or scratch lightly right next to Mic3, the top edge."
    };

    private TextView status;
    private TextView body;
    private ProgressBar progress;
    private Button start;
    private Button share;
    private String text = "";
    private String json = "";
    private List<MicChannelProbe.Attempt> attempts;
    private volatile boolean running;
    private final Object goLock = new Object();
    private volatile boolean goPressed;
    private volatile boolean waitingForGo;
    private SensorManager sensors;
    private volatile float accelPeak;
    private volatile float accelBase = 9.8f;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(24 + bars.left, 24 + bars.top, 24 + bars.right, 24 + bars.bottom);
            return insets;
        });

        TextView title = new TextView(this);
        title.setText("Mic channel probe");
        title.setTextColor(Color.WHITE);
        title.setTextSize(22);
        root.addView(title);

        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setPadding(0, 16, 0, 8);
        status.setText("Press Start. " + PLACE);
        root.addView(status);

        progress = new ProgressBar(this);
        progress.setVisibility(View.GONE);
        root.addView(progress);

        start = new Button(this);
        start.setText("Start");
        start.setTextSize(20);
        start.setOnClickListener(v -> onMainButton());
        root.addView(start);

        share = new Button(this);
        share.setText("Share report");
        share.setVisibility(View.GONE);
        share.setOnClickListener(v -> share());
        root.addView(share);

        body = new TextView(this);
        body.setTextColor(Color.WHITE);
        body.setTextIsSelectable(true);
        body.setPadding(0, 16, 0, 16);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        ViewCompat.requestApplyInsets(root);
    }

    private void onMainButton() {
        if (waitingForGo) {
            synchronized (goLock) {
                goPressed = true;
                goLock.notifyAll();
            }
            return;
        }
        begin();
    }

    private void begin() {
        if (running) return;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, REQ);
            return;
        }
        running = true;
        start.setEnabled(false);
        share.setVisibility(View.GONE);
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(false);
        progress.setMax(100);
        body.setText("");
        new Thread(this::runFlow, "mic-probe-flow").start();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) begin();
        else if (requestCode == REQ) status.setText("Microphone permission is required for the probe.");
    }

    private void runFlow() {
        try {
            ui("Listing microphones", 2);
            String inv = MicChannelProbe.inventory(this);
            attempts = MicChannelProbe.runAttempts((index, total, name) ->
                    ui("Testing " + name, total <= 0 ? 0 : (index * 40) / total));
            MicChannelProbe.Attempt unprocessed = MicChannelProbe.clapConfig(attempts, MediaRecorder.AudioSource.UNPROCESSED);
            MicChannelProbe.Attempt voice = MicChannelProbe.clapConfig(attempts, MediaRecorder.AudioSource.VOICE_RECOGNITION);
            StringBuilder detail = new StringBuilder();
            if (unprocessed == null) {
                finishWith(inv, "UNPROCESSED index 0xf or 0x7 did not open.", detail.toString());
                return;
            }
            detail.append(runClaps("UNPROCESSED", unprocessed));
            detail.append(runMapping(unprocessed));
            if (voice != null) detail.append(runClaps("VOICE_RECOGNITION", voice));
            else detail.append("VOICE_RECOGNITION index 0xf or 0x7 did not open for comparison.\n");
            finishWith(inv, summary(unprocessed, detail.toString()), detail.toString());
        } catch (Exception e) {
            ui("Probe failed: " + e.getMessage(), 0);
            runOnUiThread(() -> {
                running = false;
                start.setEnabled(true);
                start.setText("Start");
                progress.setVisibility(View.GONE);
            });
        }
    }

    private String runClaps(String sourceLabel, MicChannelProbe.Attempt cfg) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("Clap source ").append(sourceLabel).append("  ").append(cfg.name)
                .append("  channels=").append(cfg.channels).append('\n');
        for (int pos = 0; pos < CLAP_WHERE.length; pos++) {
            waitForGo(PLACE + "\n" + CLAP_WHERE[pos] + "\nPress Go, then wait for the countdown. After that, clap "
                    + CLAPS + " times.");
            settleCountdown();
            List<short[]> windows = new ArrayList<>();
            int tries = 0;
            while (windows.size() < CLAPS && tries < CLAPS * 3) {
                tries++;
                final int got = windows.size();
                final int where = pos + 1;
                ui(sourceLabel + " clap " + where + "/3: " + got + " of " + CLAPS, 45 + pos * 8);
                short[] pcm = listen(cfg, 4000);
                if (pcm == null) {
                    runOnUiThread(() -> body.setText("Phone moved or no clap. Stay still and clap again."));
                    continue;
                }
                windows.add(pcm);
                final int now = windows.size();
                runOnUiThread(() -> status.setText("Captured clap " + now + " of " + CLAPS));
            }
            sb.append(pairSummary(cfg, CLAP_WHERE[pos], windows));
        }
        return sb.toString();
    }

    private String runMapping(MicChannelProbe.Attempt cfg) throws Exception {
        StringBuilder sb = new StringBuilder("Channel mapping on ").append(cfg.name).append('\n');
        for (int mic = 0; mic < MAP_WHERE.length; mic++) {
            waitForGo(MAP_WHERE[mic] + "\nPress Go, wait for the countdown, then tap.");
            settleCountdown();
            short[] pcm = null;
            for (int retry = 0; retry < 3 && pcm == null; retry++) {
                ui("Listening for mic " + (mic + 1) + " tap", 80);
                pcm = listen(cfg, 4000);
            }
            if (pcm == null) {
                sb.append("Mic").append(mic + 1).append(" tap not captured.\n");
                continue;
            }
            int frames = pcm.length / Math.max(1, cfg.channels);
            int loud = MicProbeMath.loudestChannel(pcm, cfg.channels, frames);
            int early = MicProbeMath.earliestChannel(pcm, cfg.channels, frames, cfg.sampleRate);
            sb.append(String.format(Locale.US, "Mic%d loudest ch%d, earliest ch%d\n", mic + 1, loud, early));
        }
        if (cfg.channels >= 4) {
            sb.append("Duplicate check uses the probe correlations in the attempt list. ch3 near 0 us versus ch0 means a copy.\n");
        }
        return sb.toString();
    }

    private String pairSummary(MicChannelProbe.Attempt cfg, String where, List<short[]> windows) {
        StringBuilder sb = new StringBuilder(where).append("  captured ").append(windows.size()).append('\n');
        if (windows.isEmpty()) return sb.append("  no usable claps\n").toString();
        int ch = cfg.channels;
        for (int c = 1; c < ch; c++) {
            double[] limited = new double[windows.size()];
            double[] wide = new double[windows.size()];
            for (int i = 0; i < windows.size(); i++) {
                short[] w = windows.get(i);
                int frames = w.length / ch;
                double[] ref = MicProbeMath.toDouble(w, 0, ch, frames);
                double[] other = MicProbeMath.toDouble(w, c, ch, frames);
                limited[i] = MicProbeMath.delayMicros(MicProbeMath.delaySecondsLimited(ref, other, cfg.sampleRate, 0.0006));
                wide[i] = MicProbeMath.delayMicros(MicProbeMath.delaySeconds(ref, other, cfg.sampleRate));
            }
            double[] kept = MicProbeMath.rejectOutliers(limited);
            double med = MicProbeMath.median(kept);
            double spread = MicProbeMath.mad(kept);
            double wideMed = MicProbeMath.median(wide);
            double wideMad = MicProbeMath.mad(wide);
            String stability = wideMad < 200 ? "stable fixed offset" : "not stable";
            sb.append(String.format(Locale.US,
                    "  ch0-ch%d limited median %.1f us (%.1f mm)  MAD %.1f us  kept %d/%d\n",
                    c, med, MicProbeMath.pathMm(med / 1e6), spread, kept.length, limited.length));
            sb.append(String.format(Locale.US,
                    "  ch0-ch%d wide median %.1f us  MAD %.1f us  %s\n",
                    c, wideMed, wideMad, stability));
        }
        return sb.toString();
    }

    private short[] listen(MicChannelProbe.Attempt cfg, int millis) throws Exception {
        startAccel();
        short[] pcm = MicChannelProbe.record(cfg, millis);
        stopAccel();
        if (accelPeak - accelBase > 1.8f) return null;
        int at = MicProbeMath.findClapFrame(pcm, cfg.channels, cfg.sampleRate);
        if (at < 0) return null;
        return MicProbeMath.windowAround(pcm, cfg.channels, at, cfg.sampleRate);
    }

    private void waitForGo(String instruction) throws InterruptedException {
        waitingForGo = true;
        goPressed = false;
        runOnUiThread(() -> {
            body.setText(instruction);
            status.setText("Waiting for Go");
            start.setText("Go");
            start.setEnabled(true);
            progress.setVisibility(View.GONE);
        });
        synchronized (goLock) {
            while (!goPressed) goLock.wait();
        }
        waitingForGo = false;
        runOnUiThread(() -> start.setEnabled(false));
    }

    private void settleCountdown() throws InterruptedException {
        runOnUiThread(() -> {
            progress.setVisibility(View.VISIBLE);
            progress.setMax(30);
        });
        for (int i = 30; i >= 0; i--) {
            final int left = i;
            runOnUiThread(() -> {
                progress.setProgress(30 - left);
                status.setText(String.format(Locale.US, "Settle: %.1f s", left / 10.0));
            });
            Thread.sleep(100);
        }
    }

    private void startAccel() {
        accelPeak = 0;
        accelBase = 9.8f;
        if (sensors == null) return;
        Sensor a = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (a != null) sensors.registerListener(this, a, SensorManager.SENSOR_DELAY_GAME);
    }

    private void stopAccel() {
        if (sensors != null) sensors.unregisterListener(this);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        float mag = (float) Math.sqrt(event.values[0] * event.values[0]
                + event.values[1] * event.values[1] + event.values[2] * event.values[2]);
        if (accelPeak == 0) accelBase = mag;
        if (mag > accelPeak) accelPeak = mag;
        float dip = accelBase - mag;
        if (dip > accelPeak - accelBase) accelPeak = accelBase + dip;
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private String summary(MicChannelProbe.Attempt cfg, String detail) {
        return "Clap tests used " + cfg.name + ".\n"
                + "A normal app opened " + cfg.channels + " channels with that config.\n"
                + detail;
    }

    private void finishWith(String inv, String summary, String clap) {
        StringBuilder sb = new StringBuilder(inv);
        sb.append("\nCapture attempts\n");
        if (attempts != null) {
            for (MicChannelProbe.Attempt a : attempts) {
                sb.append(a.ok ? "OK  " : "FAIL  ").append(a.name).append("  ").append(a.detail).append('\n');
            }
        }
        sb.append('\n').append(summary);
        text = sb.toString();
        json = MicChannelProbe.toJson(inv, attempts, clap);
        String savedPath = saveReports();
        runOnUiThread(() -> {
            running = false;
            waitingForGo = false;
            progress.setVisibility(View.GONE);
            status.setText("Done. Report saved to " + savedPath);
            body.setText(summary + "\nSaved: " + savedPath);
            start.setEnabled(true);
            start.setText("Start again");
            share.setVisibility(View.VISIBLE);
        });
    }

    private String saveReports() {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        String txtName = "mic-probe-" + stamp + ".txt";
        String jsonName = "mic-probe-" + stamp + ".json";
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                writeMedia(txtName, "text/plain", text);
                writeMedia(jsonName, "application/json", json);
                return "Documents/InfraharmonicDetector/" + txtName;
            }
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "InfraharmonicDetector");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("mkdir");
            writeFile(new File(dir, txtName), text);
            writeFile(new File(dir, jsonName), json);
            return dir.getAbsolutePath() + "/" + txtName;
        } catch (Exception e) {
            try {
                File dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
                writeFile(new File(dir, txtName), text);
                writeFile(new File(dir, jsonName), json);
                return dir.getAbsolutePath() + "/" + txtName;
            } catch (Exception ignored) {
                return "save failed: " + e.getMessage();
            }
        }
    }

    private void writeMedia(String name, String mime, String content) throws Exception {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS + "/InfraharmonicDetector");
        Uri uri = getContentResolver().insert(MediaStore.Files.getContentUri("external"), values);
        if (uri == null) throw new Exception("MediaStore insert failed");
        OutputStream out = getContentResolver().openOutputStream(uri);
        if (out == null) throw new Exception("open failed");
        out.write(content.getBytes("UTF-8"));
        out.close();
    }

    private static void writeFile(File file, String content) throws Exception {
        FileOutputStream out = new FileOutputStream(file);
        out.write(content.getBytes("UTF-8"));
        out.close();
    }

    private void ui(String line, int pct) {
        runOnUiThread(() -> {
            status.setText(line);
            progress.setVisibility(View.VISIBLE);
            progress.setProgress(pct);
        });
    }

    private void share() {
        if (text.length() == 0) {
            Toast.makeText(this, "Run the probe first.", Toast.LENGTH_LONG).show();
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "Mic channel probe");
        send.putExtra(Intent.EXTRA_TEXT, text + "\n\nJSON\n" + json);
        startActivity(Intent.createChooser(send, "Share mic probe report"));
    }

    @Override
    protected void onDestroy() {
        stopAccel();
        super.onDestroy();
    }
}
