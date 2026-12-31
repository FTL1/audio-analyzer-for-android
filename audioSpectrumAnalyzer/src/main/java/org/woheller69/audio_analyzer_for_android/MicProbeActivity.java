package org.woheller69.audio_analyzer_for_android;

import android.Manifest;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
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
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Guided mic probe: one Start button, automatic clap steps, saved report. */
public class MicProbeActivity extends AppCompatActivity {
    private static final int REQ = 91;
    private static final String[] CLAP_STEPS = {
            "Place the phone flat on a table. Clap once about 1 m away, off the bottom end by the USB-C port.",
            "Keep the phone flat. Clap once about 1 m away, off the top end.",
            "Keep the phone flat. Clap once about 1 m away, off the side."
    };

    private TextView status;
    private TextView body;
    private ProgressBar progress;
    private Button start;
    private Button share;
    private String text = "";
    private String json = "";
    private String savedPath = "";
    private MicChannelProbe.Attempt best;
    private List<MicChannelProbe.Attempt> attempts;
    private volatile boolean running;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        root.setPadding(24, 24, 24, 24);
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
        status.setText("Press Start. The phone will test mic configurations, then guide three claps.");
        root.addView(status);

        progress = new ProgressBar(this);
        progress.setVisibility(View.GONE);
        root.addView(progress);

        start = new Button(this);
        start.setText("Start");
        start.setTextSize(20);
        start.setOnClickListener(v -> begin());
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
        progress.setProgress(0);
        body.setText("");
        new Thread(this::runFlow, "mic-probe-flow").start();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            begin();
        } else if (requestCode == REQ) {
            status.setText("Microphone permission is required for the probe.");
        }
    }

    private void runFlow() {
        try {
            ui("Listing microphones", 2);
            String inv = MicChannelProbe.inventory(this);
            attempts = MicChannelProbe.runAttempts((index, total, name) -> {
                int pct = total <= 0 ? 0 : (index * 70) / total;
                ui("Testing " + name, pct);
            });
            best = MicChannelProbe.best(attempts);
            StringBuilder clapAll = new StringBuilder();
            if (best == null) {
                finishWith(inv, "No capture configuration opened.", clapAll.toString());
                return;
            }
            for (int step = 0; step < CLAP_STEPS.length; step++) {
                boolean captured = false;
                for (int retry = 0; retry < 3 && !captured; retry++) {
                    final int shown = step + 1;
                    final int attemptNo = retry + 1;
                    ui("Clap " + shown + " of 3. Listening.", 70 + step * 8);
                    runOnUiThread(() -> body.setText(CLAP_STEPS[shown - 1]
                            + (attemptNo > 1 ? "\nClap not detected. Try again." : "")));
                    short[] pcm = MicChannelProbe.record(best, 5000);
                    int at = MicProbeMath.findClapFrame(pcm, best.channels, best.sampleRate);
                    if (at < 0) continue;
                    captured = true;
                    short[] win = MicProbeMath.windowAround(pcm, best.channels, at, best.sampleRate);
                    clapAll.append("Clap ").append(shown).append(" captured.\n");
                    clapAll.append(MicChannelProbe.clapReport(best, win));
                    final String ok = "Clap " + shown + " captured.";
                    runOnUiThread(() -> status.setText(ok));
                }
                if (!captured) clapAll.append("Clap ").append(step + 1).append(" was not detected.\n");
            }
            finishWith(inv, summary(clapAll.toString()), clapAll.toString());
        } catch (Exception e) {
            ui("Probe failed: " + e.getMessage(), 0);
            runOnUiThread(() -> {
                running = false;
                start.setEnabled(true);
                progress.setVisibility(View.GONE);
            });
        }
    }

    private String summary(String clap) {
        StringBuilder sb = new StringBuilder();
        int distinct = 0;
        String config = "none";
        if (best != null) {
            distinct = best.channels;
            config = best.name;
            if (best.detail != null && best.detail.contains("duplicated") && !best.detail.contains("distinct")) {
                sb.append("The widest open config repeated the same audio on each channel, so a normal app may only be getting one distinct mic.\n");
            }
        }
        sb.append("A normal app captured ").append(distinct).append(" channel");
        if (distinct != 1) sb.append("s");
        sb.append(" at once");
        if (best != null) sb.append(" with ").append(config);
        sb.append(".\n");
        sb.append(clap);
        return sb.toString();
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
        savedPath = saveReports();
        runOnUiThread(() -> {
            running = false;
            progress.setProgress(100);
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
}
