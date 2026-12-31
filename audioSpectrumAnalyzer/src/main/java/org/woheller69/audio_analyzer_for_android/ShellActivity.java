package org.woheller69.audio_analyzer_for_android;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** v3 shell: Live, Sources, Find, Map, Sessions. Round 1 fills Live and Sources. */
public class ShellActivity extends AppCompatActivity implements LiveEngine.Listener {
    private static final int REQ = 41;
    private static final String[] TABS = {"Live", "Sources", "Find", "Map", "Sessions"};

    private SharedPreferences prefs;
    private LinearLayout root;
    private TextView version;
    private TextView meshStatus;
    private TextView calWarn;
    private TextView recBar;
    private LinearLayout content;
    private LinearLayout tabs;
    private LiveEngine engine;
    private LiveEngine.Frame last;
    private SpectrumPanel spectrum;
    private TextView liveReadout;
    private TextView peakDetail;
    private TextView quality;
    private TextView sourcesBody;
    private String tab = "Live";
    private String preset = "Infrasound";
    private String bodyMode = "Remove";
    private boolean tableMode;
    private boolean recording;
    private long recordStart;
    private double targetHz = Double.NaN;
    private String pinnedName = "";
    private final List<String> markers = new ArrayList<>();

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("ui_v3", MODE_PRIVATE);
        preset = prefs.getString("preset", "Infrasound");
        bodyMode = prefs.getString("bodyMode", "Remove");
        tableMode = prefs.getBoolean("tableMode", false);
        build();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, REQ);
        } else {
            startEngine();
        }
    }

    private void build() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF030404);
        version = text("DEV " + AppVersion.full(), 12, 0xFFFFE2A0);
        version.setBackgroundColor(0xFF3A2F12);
        version.setGravity(Gravity.CENTER);
        version.setPadding(8, 6, 8, 6);
        version.setTypeface(Typeface.MONOSPACE);
        root.addView(version);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(16, 8, 16, 8);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = text("Infraharmonic Detector", 18, Color.WHITE);
        brand.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        bar.addView(brand);
        bar.addView(headerBtn("Mesh", v -> startActivity(new Intent(this, SessionMapActivity.class))));
        bar.addView(headerBtn("Settings", v -> startActivity(new Intent(this, MyPreferences.class))));
        header.addView(bar);
        LinearLayout status = new LinearLayout(this);
        meshStatus = text("Mesh: this phone only", 12, 0xFFBCC5CB);
        calWarn = text(CalibrationStore.isCalibrated(this) ? "Calibrated" : "Uncalibrated", 12, 0xFFFFD98A);
        status.addView(meshStatus);
        status.addView(calWarn);
        header.addView(status);
        root.addView(header);

        recBar = text("", 12, Color.WHITE);
        recBar.setBackgroundColor(0xFF5A1512);
        recBar.setPadding(16, 6, 16, 6);
        recBar.setVisibility(View.GONE);
        root.addView(recBar);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(content);

        tabs = new LinearLayout(this);
        tabs.setBackgroundColor(0xFF0D1012);
        for (String name : TABS) {
            Button b = new Button(this);
            b.setText(name);
            b.setAllCaps(false);
            b.setTextColor(name.equals(tab) ? Color.WHITE : 0xFFB3BCC2);
            b.setBackgroundColor(name.equals(tab) ? 0xFF29383F : 0xFF0D1012);
            b.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            b.setOnClickListener(v -> showTab(name));
            tabs.addView(b);
        }
        root.addView(tabs);
        setContentView(root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        applyTableMode();
        showTab("Live");
    }

    private void showTab(String name) {
        tab = name;
        for (int i = 0; i < tabs.getChildCount(); i++) {
            Button b = (Button) tabs.getChildAt(i);
            boolean on = TABS[i].equals(name);
            b.setTextColor(on ? Color.WHITE : 0xFFB3BCC2);
            b.setBackgroundColor(on ? 0xFF29383F : 0xFF0D1012);
        }
        content.removeAllViews();
        if ("Live".equals(name)) content.addView(tableMode ? tablePage() : livePage());
        else if ("Sources".equals(name)) content.addView(sourcesPage());
        else content.addView(emptyPage(name));
        tabs.setVisibility(tableMode && "Live".equals(name) ? View.GONE : View.VISIBLE);
    }

    private View livePage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = column();
        LinearLayout chips = new LinearLayout(this);
        chips.addView(chip("Infrasound", "0.1-20 Hz"));
        chips.addView(chip("Hum", "0-1000 Hz"));
        chips.addView(chip("Low", "20-200 Hz"));
        chips.addView(chip("Wide", "to 24 kHz"));
        page.addView(chips);
        liveReadout = text("Waiting for microphone", 16, Color.WHITE);
        liveReadout.setTypeface(Typeface.MONOSPACE);
        page.addView(liveReadout);
        quality = text("Quality: waiting", 13, 0xFFBCC5CB);
        page.addView(quality);
        LinearLayout sw = new LinearLayout(this);
        sw.addView(small("Spectrum", v -> { spectrum.setWaterfall(false); }));
        sw.addView(small("Waterfall", v -> { spectrum.setWaterfall(true); }));
        page.addView(sw);
        spectrum = new SpectrumPanel(this);
        spectrum.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 520));
        spectrum.setBodyMode(bodyMode);
        applyPreset();
        spectrum.setTap((hz, db) -> {
            peakDetail.setText(String.format(Locale.US,
                    "%.2f Hz   %.1f dB relative\nSeen by  Mic\nConfidence %s\nFrequency resolution TBD",
                    hz, db, SourceNotes.confidence(db > -40 ? 0.6 : 0.3)));
        });
        page.addView(spectrum);
        peakDetail = text("Tap a peak for frequency, sensors, and confidence.", 13, 0xFFBCC5CB);
        page.addView(peakDetail);
        page.addView(small("Make target", v -> {
            if (last != null) targetHz = last.peakHz;
        }));
        LinearLayout body = new LinearLayout(this);
        body.addView(small("Remove", v -> setBody("Remove")));
        body.addView(small("Show only", v -> setBody("Show only")));
        body.addView(small("Off", v -> setBody("Off")));
        page.addView(text("Body filter  " + bodyMode, 13, 0xFFBCC5CB));
        page.addView(body);
        page.addView(small(motionOn() ? "Baro motion removal on" : "Baro motion removal off", v -> {
            boolean next = !motionOn();
            androidx.preference.PreferenceManager.getDefaultSharedPreferences(this)
                    .edit().putBoolean("baroMotionRemoval", next).apply();
            showTab("Live");
        }));
        LinearLayout place = new LinearLayout(this);
        place.addView(small("Handheld", v -> setTable(false)));
        place.addView(small("On a table", v -> setTable(true)));
        page.addView(place);
        LinearLayout rec = new LinearLayout(this);
        rec.addView(small(recording ? "Stop" : "Record", v -> toggleRecord()));
        rec.addView(small("Marker", v -> addMarker()));
        page.addView(rec);
        page.addView(text("No app sounds or vibration while recording.", 12, 0xFF9AA4AB));
        scroll.addView(page);
        return scroll;
    }

    private View tablePage() {
        LinearLayout page = column();
        page.setGravity(Gravity.CENTER_VERTICAL);
        TextView big = text(last == null || Double.isNaN(last.peakHz) ? "--" : String.format(Locale.US, "%.2f Hz", last.peakHz), 42, Color.WHITE);
        big.setTypeface(Typeface.MONOSPACE);
        page.addView(big);
        page.addView(text(last == null ? "Waiting" : String.format(Locale.US, "Infrasound %.0f dB(G)    Audible %.0f dB(A)", last.dbG, last.dbA), 18, Color.WHITE));
        page.addView(text("Direction TBD", 16, 0xFFBCC5CB));
        page.addView(text(last == null ? "Quality: waiting" : last.quality, 16, 0xFFBCC5CB));
        page.addView(text("Table mode. Touches stay available for Stop.", 13, 0xFF9AA4AB));
        page.addView(small("Stop", v -> { if (recording) toggleRecord(); setTable(false); }));
        page.addView(small("Marker", v -> addMarker()));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        return page;
    }

    private View sourcesPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = column();
        page.addView(text("Sources", 24, Color.WHITE));
        sourcesBody = text("No source yet. Start Live and wait for a stable peak.", 14, 0xFFBCC5CB);
        page.addView(sourcesBody);
        if (last != null && !last.peaks.isEmpty()) {
            SourceId.Result id = SourceId.classify(last.peaks, 60, false, false);
            for (int i = 0; i < Math.min(6, last.peaks.size()); i++) {
                SourceId.Peak p = last.peaks.get(i);
                page.addView(sourceCard(p, id));
            }
        }
        scroll.addView(page);
        renderSources();
        return scroll;
    }

    private View sourceCard(SourceId.Peak p, SourceId.Result id) {
        LinearLayout card = column();
        card.setBackgroundColor(0xFF101315);
        card.setPadding(16, 12, 16, 12);
        boolean target = !Double.isNaN(targetHz) && Math.abs(targetHz - p.hz) < 0.6;
        card.addView(text(String.format(Locale.US, "%.2f Hz", p.hz), 22, Color.WHITE));
        card.addView(text(SourceNotes.callout(id, p.hz), 13, 0xFFD5DADD));
        card.addView(text("Seen by  Mic" + (last != null && last.baro ? "  Baro" : "") + (last != null && last.accel ? "  Accel" : ""), 12, 0xFFBCC5CB));
        card.addView(text("Confidence " + SourceNotes.confidence(id.confidence) + (target ? "   Target" : ""), 12, 0xFFF2C66D));
        card.addView(text(SourceNotes.harmonics(p.hz), 12, 0xFFBCC5CB));
        card.addView(small("Open", v -> showDetail(p, id)));
        card.addView(small(target ? "Target" : "Set as target", v -> { targetHz = p.hz; showTab("Sources"); }));
        return card;
    }

    private void showDetail(SourceId.Peak p, SourceId.Result id) {
        content.removeAllViews();
        LinearLayout page = column();
        page.addView(small("Sources", v -> showTab("Sources")));
        page.addView(text(String.format(Locale.US, "%.2f Hz", p.hz), 28, Color.WHITE));
        page.addView(text(pinnedName.isEmpty() ? "Unnamed source" : pinnedName, 16, Color.WHITE));
        page.addView(small("Pin name", v -> {
            pinnedName = String.format(Locale.US, "Pinned %.2f Hz", p.hz);
            prefs.edit().putString("pin", pinnedName).apply();
            showDetail(p, id);
        }));
        page.addView(text(SourceNotes.callout(id, p.hz), 14, 0xFFD5DADD));
        page.addView(text("Harmonics  " + SourceNotes.harmonics(p.hz), 13, 0xFFBCC5CB));
        page.addView(text("Evidence: " + (id.evidence == null ? "none" : id.evidence), 13, 0xFFBCC5CB));
        page.addView(text("Seen for: this live session only", 13, 0xFFBCC5CB));
        page.addView(small("Set as target", v -> targetHz = p.hz));
        page.addView(small("Verify with camera", v -> startActivity(new Intent(this, VisualModeActivity.class))));
        content.addView(page);
    }

    private View emptyPage(String name) {
        LinearLayout page = column();
        page.addView(text(name, 24, Color.WHITE));
        if ("Find".equals(name)) {
            page.addView(text("Single-phone finder is not in this round. No bearing is shown until a scan is measured.", 14, 0xFFBCC5CB));
        } else if ("Map".equals(name)) {
            page.addView(text("No phone geometry yet. Direction and error ellipse stay blank until positions are measured.", 14, 0xFFBCC5CB));
        } else {
            page.addView(text("No saved session in this view yet. Recording on Live keeps a local marker list only.", 14, 0xFFBCC5CB));
        }
        return page;
    }

    @Override public void onFrame(LiveEngine.Frame frame) {
        last = frame;
        if (liveReadout != null && "Live".equals(tab) && !tableMode) {
            liveReadout.setText(String.format(Locale.US,
                    "INFRASOUND  %.0f dB(G)\nAUDIBLE  %.0f dB(A)\nSTRONGEST  %s\nSeen by  Mic%s%s\nAuto weighting   levels are dB, relative",
                    frame.dbG, frame.dbA,
                    Double.isNaN(frame.peakHz) ? "--" : String.format(Locale.US, "%.2f Hz", frame.peakHz),
                    frame.baro ? "  Baro" : "",
                    frame.accel ? "  Accel" : ""));
            quality.setText(frame.quality + (frame.baro ? String.format(Locale.US, "   barometer %.1f Hz", frame.baroHz) : "   barometer TBD"));
            spectrum.setBodyMode(stationary(frame) && "Remove".equals(bodyMode) ? "Off" : bodyMode);
            spectrum.setSpectrum(frame.freq, frame.db);
        } else if (tableMode && "Live".equals(tab) && content.getChildCount() > 0) {
            View page = content.getChildAt(0);
            if (page instanceof LinearLayout && ((LinearLayout) page).getChildCount() > 0) {
                View first = ((LinearLayout) page).getChildAt(0);
                if (first instanceof TextView) {
                    ((TextView) first).setText(Double.isNaN(frame.peakHz) ? "--" : String.format(Locale.US, "%.2f Hz", frame.peakHz));
                }
            }
        }
        if ("Sources".equals(tab)) renderSources();
        if (recording) {
            long sec = (SystemClock.elapsedRealtime() - recordStart) / 1000;
            recBar.setText(String.format(Locale.US, "REC  %02d:%02d    No app sounds or vibration", sec / 60, sec % 60));
        }
    }

    private void renderSources() {
        if (sourcesBody == null) return;
        if (last == null || last.peaks.isEmpty()) sourcesBody.setText("No source yet. No peak is above the live floor.");
        else sourcesBody.setText(last.peaks.size() + " live peaks. Mic response below 100 Hz is TBD.");
    }

    private boolean stationary(LiveEngine.Frame frame) {
        return frame != null && !frame.moved;
    }

    private void startEngine() {
        engine = new LiveEngine(this, this);
        engine.start();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) startEngine();
        else if (liveReadout != null) liveReadout.setText("Microphone permission is required.");
    }

    private void applyPreset() {
        if (spectrum == null) return;
        if ("Hum".equals(preset)) spectrum.setRange(1, 1000, false);
        else if ("Low".equals(preset)) spectrum.setRange(20, 200, false);
        else if ("Wide".equals(preset)) spectrum.setRange(0.1, 24000, true);
        else spectrum.setRange(0.1, 20, true);
    }

    private void setBody(String mode) {
        bodyMode = mode;
        prefs.edit().putString("bodyMode", mode).apply();
        showTab("Live");
    }

    private void setTable(boolean on) {
        tableMode = on;
        prefs.edit().putBoolean("tableMode", on).apply();
        applyTableMode();
        showTab("Live");
    }

    private void applyTableMode() {
        setRequestedOrientation(tableMode ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    }

    private boolean motionOn() {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).getBoolean("baroMotionRemoval", true);
    }

    private void toggleRecord() {
        recording = !recording;
        recBar.setVisibility(recording ? View.VISIBLE : View.GONE);
        if (recording) {
            recordStart = SystemClock.elapsedRealtime();
            recBar.setText("REC  00:00    No app sounds or vibration");
        }
        showTab(tab);
    }

    private void addMarker() {
        markers.add(String.format(Locale.US, "%.2f Hz", last == null ? Double.NaN : last.peakHz));
        if (peakDetail != null) peakDetail.setText("Marker " + markers.size() + " saved for this session.");
    }

    private Button chip(String name, String sub) {
        Button b = small(name + "\n" + sub, v -> {
            preset = name;
            prefs.edit().putString("preset", name).apply();
            showTab("Live");
        });
        if (name.equals(preset)) b.setBackgroundColor(0xFFDCEFF6);
        if (name.equals(preset)) b.setTextColor(0xFF071014);
        return b;
    }

    private Button headerBtn(String label, View.OnClickListener c) {
        Button b = small(label, c);
        return b;
    }

    private Button small(String label, View.OnClickListener c) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(0xFF161B1E);
        b.setOnClickListener(c);
        return b;
    }

    private TextView text(String s, int sp, int color) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setPadding(8, 6, 8, 6);
        return v;
    }

    private LinearLayout column() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(12, 8, 12, 8);
        return p;
    }

    @Override protected void onDestroy() {
        if (engine != null) engine.stop();
        super.onDestroy();
    }
}
