package org.woheller69.audio_analyzer_for_android;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.preference.PreferenceManager;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** v3 shell. Live numbers come from the phone. Missing results stay blank or TBD. */
public class ShellActivity extends AppCompatActivity implements LiveEngine.Listener, SensorEventListener {
    private static final int REQ = 41;
    private static final String[] TABS = {"Live", "Sources", "Find", "Map", "Sessions"};

    private SharedPreferences prefs;
    private LinearLayout content;
    private LinearLayout tabs;
    private TextView recBar;
    private TextView meshStatus;
    private TextView calWarn;
    private LiveEngine engine;
    private LiveEngine.Frame last;
    private SpectrumPanel spectrum;
    private TextView liveReadout;
    private TextView peakDetail;
    private TextView quality;
    private String tab = "Live";
    private String preset = "Infrasound";
    private String bodyMode = "Remove";
    private boolean tableMode;
    private boolean recording;
    private long recordStart;
    private double targetHz = Double.NaN;
    private String pinnedName = "";
    private final List<String> markers = new ArrayList<>();
    private SensorManager sensors;
    private float heading = Float.NaN;
    private double scanBestDb = Double.NaN;
    private double scanBestHeading = Double.NaN;
    private double walkStartDb = Double.NaN;
    private final List<Double> bearings = new ArrayList<>();
    private TextToSpeech tts;
    private TextView finderReadout;
    private MapPanel mapPanel;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("ui_v3", MODE_PRIVATE);
        preset = prefs.getString("preset", "Infrasound");
        bodyMode = prefs.getString("bodyMode", "Remove");
        tableMode = prefs.getBoolean("tableMode", false);
        pinnedName = prefs.getString("pin", "");
        tts = new TextToSpeech(this, status -> {});
        build();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, REQ);
        } else startEngine();
    }

    private void build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(night() ? 0xFF140808 : Ui.BG);
        TextView version = Ui.text(this, "DEV " + AppVersion.full(), 12, 0xFFFFE2A0, true);
        version.setBackgroundColor(0xFF3A2F12);
        version.setGravity(android.view.Gravity.CENTER);
        root.addView(version);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        LinearLayout bar = new LinearLayout(this);
        TextView brand = Ui.text(this, "Infraharmonic Detector", 18, Ui.TEXT, false);
        brand.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        bar.addView(brand);
        Button mesh = Ui.button(this, "Mesh", false);
        mesh.setOnClickListener(v -> startActivity(new Intent(this, PhonesActivity.class)));
        Button settings = Ui.button(this, "Settings", false);
        settings.setOnClickListener(v -> showTab("Settings"));
        bar.addView(mesh);
        bar.addView(settings);
        header.addView(bar);
        LinearLayout status = new LinearLayout(this);
        meshStatus = Ui.text(this, "This phone only", 12, Ui.MUTED, false);
        boolean partial = prefs.getBoolean("phonePartial", false);
        calWarn = Ui.badge(this, CalibrationStore.isCalibrated(this) ? "Calibrated" : partial ? "Partial" : "Uncalibrated", false);
        status.addView(meshStatus);
        status.addView(calWarn);
        header.addView(status);
        root.addView(header);

        recBar = Ui.text(this, "", 12, Ui.TEXT, true);
        recBar.setBackgroundColor(0xFF5A1512);
        recBar.setVisibility(View.GONE);
        root.addView(recBar);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        root.addView(content);

        tabs = new LinearLayout(this);
        tabs.setBackgroundColor(0xFF0D1012);
        for (String name : TABS) {
            Button b = Ui.button(this, name, false);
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
        setRequestedOrientation(tableMode ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        showTab("Live");
    }

    private void showTab(String name) {
        tab = name;
        for (int i = 0; i < tabs.getChildCount(); i++) {
            Button b = (Button) tabs.getChildAt(i);
            boolean on = TABS[i].equals(name);
            b.setTextColor(on ? Ui.TEXT : Ui.DIM);
            b.setBackground(Ui.box(on ? 0xFF29383F : 0xFF0D1012, 0xFF0D1012, 12, this));
        }
        content.removeAllViews();
        View page;
        if ("Live".equals(name)) page = tableMode ? tablePage() : livePage();
        else if ("Sources".equals(name)) page = sourcesPage();
        else if ("Find".equals(name)) page = findPage();
        else if ("Map".equals(name)) page = mapPage();
        else if ("Sessions".equals(name)) page = sessionsPage();
        else page = settingsPage();
        content.addView(page);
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
        LinearLayout levels = Ui.card(this);
        liveReadout = Ui.text(this, "Waiting for microphone", 18, Ui.TEXT, true);
        levels.addView(liveReadout);
        quality = Ui.text(this, "Quality: waiting", 13, Ui.MUTED, false);
        levels.addView(quality);
        page.addView(levels);
        LinearLayout sw = new LinearLayout(this);
        Button spec = Ui.button(this, "Spectrum", true);
        Button water = Ui.button(this, "Waterfall", false);
        spec.setOnClickListener(v -> spectrum.setWaterfall(false));
        water.setOnClickListener(v -> spectrum.setWaterfall(true));
        sw.addView(spec);
        sw.addView(water);
        page.addView(sw);
        LinearLayout chart = Ui.card(this);
        spectrum = new SpectrumPanel(this);
        spectrum.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 280)));
        spectrum.setBodyMode(bodyMode);
        applyPreset();
        spectrum.setTap((hz, db) -> peakDetail.setText(String.format(Locale.US,
                "%.2f Hz    %.1f dB, relative\nSeen by  Mic\nConfidence %s\nFrequency resolution TBD",
                hz, db, SourceNotes.confidence(db > -40 ? 0.6 : 0.3))));
        chart.addView(spectrum);
        peakDetail = Ui.text(this, "Tap a peak for frequency, sensors, and confidence.", 13, Ui.MUTED, false);
        chart.addView(peakDetail);
        Button target = Ui.button(this, "Make target", false);
        target.setOnClickListener(v -> { if (last != null) targetHz = last.peakHz; });
        chart.addView(target);
        page.addView(chart);
        LinearLayout body = Ui.card(this);
        body.addView(Ui.label(this, "BODY FILTER"));
        LinearLayout bodyBtns = new LinearLayout(this);
        bodyBtns.addView(modeBtn("Remove"));
        bodyBtns.addView(modeBtn("Show only"));
        bodyBtns.addView(modeBtn("Off"));
        body.addView(bodyBtns);
        body.addView(Ui.text(this, "Auto-off when the phone is stationary. Body bands are marked on the chart.", 12, Ui.DIM, false));
        page.addView(body);
        Button motion = Ui.button(this, motionOn() ? "Baro motion removal on" : "Baro motion removal off", motionOn());
        motion.setOnClickListener(v -> {
            PreferenceManager.getDefaultSharedPreferences(this).edit().putBoolean("baroMotionRemoval", !motionOn()).apply();
            showTab("Live");
        });
        page.addView(motion);
        LinearLayout place = new LinearLayout(this);
        Button hand = Ui.button(this, "Handheld", !tableMode);
        Button table = Ui.button(this, "On a table", tableMode);
        hand.setOnClickListener(v -> setTable(false));
        table.setOnClickListener(v -> setTable(true));
        place.addView(hand);
        place.addView(table);
        page.addView(place);
        LinearLayout rec = new LinearLayout(this);
        Button record = Ui.button(this, recording ? "Stop" : "Record", true);
        record.setBackground(Ui.box(recording ? Ui.RED : Ui.ACCENT, recording ? Ui.RED : Ui.ACCENT, 22, this));
        record.setOnClickListener(v -> toggleRecord());
        Button marker = Ui.button(this, "Marker", false);
        marker.setOnClickListener(v -> addMarker());
        rec.addView(record);
        rec.addView(marker);
        page.addView(rec);
        page.addView(Ui.text(this, "No app sounds or vibration while recording.", 12, Ui.DIM, false));
        scroll.addView(page);
        return scroll;
    }

    private View tablePage() {
        LinearLayout page = column();
        TextView big = Ui.text(this, last == null || Double.isNaN(last.peakHz) ? "--" : String.format(Locale.US, "%.2f Hz", last.peakHz), 42, Ui.TEXT, true);
        page.addView(big);
        page.addView(Ui.text(this, last == null ? "Waiting" : String.format(Locale.US, "%.0f dB(G)     %.0f dB(A)", last.dbG, last.dbA), 20, Ui.TEXT, true));
        page.addView(Ui.text(this, "Direction TBD", 16, Ui.MUTED, false));
        page.addView(Ui.text(this, last == null ? "Quality: waiting" : last.quality, 16, Ui.MUTED, false));
        Button stop = Ui.button(this, "Stop", true);
        stop.setOnClickListener(v -> { if (recording) toggleRecord(); setTable(false); });
        page.addView(stop);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        return page;
    }

    private View sourcesPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = column();
        page.addView(Ui.text(this, "Sources", 24, Ui.TEXT, false));
        if (last == null || last.peaks.isEmpty()) {
            LinearLayout empty = Ui.card(this);
            empty.addView(Ui.text(this, "No source yet. A card appears only after a live peak.", 14, Ui.MUTED, false));
            page.addView(empty);
        } else {
            SourceId.Result id = SourceId.classify(last.peaks, 60, false, false);
            int n = Math.min(6, last.peaks.size());
            for (int i = 0; i < n; i++) page.addView(sourceCard(last.peaks.get(i), id));
        }
        scroll.addView(page);
        return scroll;
    }

    private View sourceCard(SourceId.Peak p, SourceId.Result id) {
        LinearLayout card = Ui.card(this);
        boolean target = !Double.isNaN(targetHz) && Math.abs(targetHz - p.hz) < 0.6;
        if (target) card.setBackground(Ui.box(0xFF121A1E, Ui.ACCENT, 14, this));
        card.addView(Ui.text(this, String.format(Locale.US, "%.2f Hz", p.hz), 24, Ui.TEXT, true));
        card.addView(Ui.text(this, SourceNotes.callout(id, p.hz), 13, Ui.TEXT, false));
        card.addView(Ui.text(this, "Seen by   Mic" + (last.baro ? "   Baro" : "") + (last.accel ? "   Accel" : ""), 12, Ui.MUTED, false));
        card.addView(Ui.badge(this, SourceNotes.confidence(id.confidence), target));
        card.addView(Ui.text(this, SourceNotes.harmonics(p.hz), 12, Ui.MUTED, true));
        card.addView(Ui.text(this, "Seen for: this live session", 12, Ui.DIM, false));
        Button open = Ui.button(this, "Evidence", false);
        open.setOnClickListener(v -> showDetail(p, id));
        Button set = Ui.button(this, target ? "Target" : "Set as target", target);
        set.setOnClickListener(v -> { targetHz = p.hz; showTab("Sources"); });
        card.addView(open);
        card.addView(set);
        return card;
    }

    private void showDetail(SourceId.Peak p, SourceId.Result id) {
        content.removeAllViews();
        LinearLayout page = column();
        Button back = Ui.button(this, "Sources", false);
        back.setOnClickListener(v -> showTab("Sources"));
        page.addView(back);
        page.addView(Ui.text(this, String.format(Locale.US, "%.2f Hz", p.hz), 28, Ui.TEXT, true));
        page.addView(Ui.text(this, pinnedName.isEmpty() ? "Unnamed source" : pinnedName, 16, Ui.TEXT, false));
        Button pin = Ui.button(this, "Pin name", false);
        pin.setOnClickListener(v -> {
            pinnedName = String.format(Locale.US, "Pinned %.2f Hz", p.hz);
            prefs.edit().putString("pin", pinnedName).apply();
            showDetail(p, id);
        });
        page.addView(pin);
        LinearLayout likely = Ui.card(this);
        likely.addView(Ui.label(this, "LIKELY SOURCE"));
        likely.addView(Ui.text(this, SourceNotes.callout(id, p.hz), 14, Ui.TEXT, false));
        likely.addView(Ui.text(this, SourceNotes.harmonics(p.hz), 13, Ui.MUTED, true));
        page.addView(likely);
        LinearLayout evidence = Ui.card(this);
        evidence.addView(Ui.label(this, "EVIDENCE"));
        evidence.addView(Ui.text(this, id.evidence == null ? "No classifier evidence" : id.evidence, 13, Ui.MUTED, false));
        page.addView(evidence);
        Button cam = Ui.button(this, "Verify with camera", true);
        cam.setOnClickListener(v -> startActivity(new Intent(this, VisualModeActivity.class)));
        page.addView(cam);
        content.addView(page);
    }

    private View findPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = column();
        page.addView(Ui.text(this, "Single-phone finder", 24, Ui.TEXT, false));
        LinearLayout steps = Ui.card(this);
        steps.addView(Ui.text(this, "1  Rotate to scan", 15, Ui.TEXT, false));
        steps.addView(Ui.text(this, "2  Walk to range", 15, Ui.MUTED, false));
        steps.addView(Ui.text(this, "3  Move and repeat", 15, Ui.MUTED, false));
        page.addView(steps);
        finderReadout = Ui.text(this, finderText(), 14, Ui.TEXT, true);
        LinearLayout card = Ui.card(this);
        card.addView(finderReadout);
        card.addView(Ui.text(this, "The 3 mics lie nearly in a line, so one heading gives two possible directions. Level change while turning: TBD.", 13, Ui.MUTED, false));
        page.addView(card);
        Button scan = Ui.button(this, "Mark this heading", true);
        scan.setOnClickListener(v -> markHeading());
        page.addView(scan);
        Button walk = Ui.button(this, "Start walk", false);
        walk.setOnClickListener(v -> {
            walkStartDb = last == null ? Double.NaN : last.peakDb;
            speak("Walk along the bearing. A rising level means closer.");
            finderReadout.setText(finderText());
        });
        page.addView(walk);
        scroll.addView(page);
        speak("Turn slowly. Keep the phone flat.");
        return scroll;
    }

    private String finderText() {
        String head = Float.isNaN(heading) ? "Heading TBD" : String.format(Locale.US, "Heading %.0f deg", heading);
        String cone = Double.isNaN(scanBestHeading) ? "Bearing TBD" : String.format(Locale.US, "Cone %.0f or %.0f deg",
                FinderMath.cone(scanBestHeading)[0], FinderMath.cone(scanBestHeading)[1]);
        String walk = "Walk change TBD";
        if (!Double.isNaN(walkStartDb) && last != null) {
            double d = last.peakDb - walkStartDb;
            walk = String.format(Locale.US, "Level change %.1f dB, distance ratio about %.2f. Absolute range TBD.", d, FinderMath.distanceRatio(d));
        }
        String cross = bearings.size() < 2 ? "Crossing TBD" : (FinderMath.crossed(bearings.get(0), bearings.get(1)) ? "Bearings cross" : "Bearings do not cross yet");
        return head + "\n" + cone + "\n" + walk + "\n" + cross;
    }

    private void markHeading() {
        if (last == null || Float.isNaN(heading)) {
            if (finderReadout != null) finderReadout.setText("Need a live level and a heading.");
            return;
        }
        if (Double.isNaN(scanBestDb) || last.peakDb > scanBestDb) {
            scanBestDb = last.peakDb;
            scanBestHeading = heading;
        }
        bearings.add((double) heading);
        if (finderReadout != null) finderReadout.setText(finderText());
    }

    private View mapPage() {
        LinearLayout page = column();
        page.addView(Ui.text(this, "Map", 24, Ui.TEXT, false));
        LinearLayout legend = Ui.card(this);
        legend.addView(Ui.text(this, "Link good     Link fair     Link poor", 12, Ui.MUTED, false));
        legend.addView(Ui.text(this, "Lines: phone-pair link", 12, Ui.DIM, false));
        page.addView(legend);
        mapPanel = new MapPanel();
        mapPanel.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 280)));
        page.addView(mapPanel);
        LinearLayout info = Ui.card(this);
        info.addView(Ui.text(this, "Location: Not fixed", 16, Ui.TEXT, false));
        info.addView(Ui.text(this, "Need at least two phone positions before a bearing range or error ellipse can be drawn.", 13, Ui.MUTED, false));
        info.addView(Ui.text(this, "Phones: this phone only. Letters A-D appear when those phones join.", 13, Ui.MUTED, false));
        page.addView(info);
        Button place = Ui.button(this, "Place next phone here", true);
        place.setOnClickListener(v -> meshStatus.setText("Accuracy gain TBD"));
        page.addView(place);
        page.addView(Ui.text(this, "Accuracy gain TBD", 12, Ui.DIM, false));
        return page;
    }

    private View sessionsPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = column();
        page.addView(Ui.text(this, "Sessions", 24, Ui.TEXT, false));
        String server = PreferenceManager.getDefaultSharedPreferences(this).getString("homeServerName", "home server");
        LinearLayout upload = Ui.card(this);
        upload.addView(Ui.label(this, "UPLOAD TO HOME SERVER"));
        upload.addView(Ui.text(this, server, 16, Ui.TEXT, false));
        Button up = Ui.button(this, "Upload", true);
        up.setOnClickListener(v -> startActivity(new Intent(this, QueueActivity.class)));
        upload.addView(up);
        page.addView(upload);
        List<JSONObject> sessions = SessionStore.list(this);
        if (sessions.isEmpty()) {
            LinearLayout empty = Ui.card(this);
            empty.addView(Ui.text(this, "No session file yet. Record on Live writes one.", 14, Ui.MUTED, false));
            page.addView(empty);
        }
        for (JSONObject s : sessions) {
            LinearLayout row = Ui.card(this);
            row.addView(Ui.text(this, s.optString("when"), 12, Ui.DIM, true));
            row.addView(Ui.text(this, s.optString("finding", "No strong source"), 16, Ui.TEXT, false));
            row.addView(Ui.badge(this, s.optString("confidence", "Low"), false));
            Button preview = Ui.button(this, "Preview report", false);
            preview.setOnClickListener(v -> showReport(s));
            row.addView(preview);
            page.addView(row);
        }
        scroll.addView(page);
        return scroll;
    }

    private void showReport(JSONObject s) {
        content.removeAllViews();
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = column();
        Button back = Ui.button(this, "Sessions", false);
        back.setOnClickListener(v -> showTab("Sessions"));
        page.addView(back);
        page.addView(Ui.text(this, "Report preview", 24, Ui.TEXT, false));
        LinearLayout paper = Ui.card(this);
        paper.setBackgroundColor(0xFFF7F4EE);
        TextView body = Ui.text(this, "Infraharmonic Detector report\n"
                + s.optString("when") + "\n"
                + s.optString("version") + "\n\n"
                + "Summary. " + s.optString("finding", "No strong source") + ". Confidence "
                + s.optString("confidence", "TBD") + ".\n"
                + String.format(Locale.US, "Target %.2f Hz.\n", s.optDouble("hz"))
                + "Settings: preset " + preset + ", body filter " + bodyMode
                + ", motion removal " + (motionOn() ? "on" : "off") + ".\n"
                + "Calibration: " + (CalibrationStore.isCalibrated(this) ? "calibrated" : "uncalibrated") + ".\n"
                + "Signal quality: stored with the live session when available.", 14, 0xFF1A1A1A, false);
        paper.addView(body);
        page.addView(paper);
        Button export = Ui.button(this, "Export report", true);
        export.setOnClickListener(v -> exportReport(s));
        page.addView(export);
        scroll.addView(page);
        content.addView(scroll);
    }

    private void exportReport(JSONObject s) {
        try {
            File dir = SessionStore.dir(this);
            SessionStore.writeText(new File(dir, "report-" + s.optString("id") + ".html"), SessionStore.html(s));
            SessionStore.writeText(new File(dir, "report-" + s.optString("id") + ".csv"), SessionStore.csv(s));
            meshStatus.setText("Report HTML and CSV written");
        } catch (Exception e) {
            meshStatus.setText("Export failed");
        }
    }

    private View settingsPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = column();
        page.addView(Ui.text(this, "Settings", 24, Ui.TEXT, false));
        page.addView(Ui.text(this, "Android only", 12, Ui.DIM, false));
        LinearLayout w = Ui.card(this);
        w.addView(Ui.text(this, "Weighting", 15, Ui.TEXT, false));
        w.addView(Ui.text(this, "Auto: G for infrasound, A for audible. Live shows both.", 12, Ui.MUTED, false));
        page.addView(w);
        LinearLayout r = Ui.card(this);
        r.addView(Ui.text(this, "Range preset at start", 15, Ui.TEXT, false));
        r.addView(Ui.text(this, "Last used: " + preset, 13, Ui.MUTED, true));
        page.addView(r);
        LinearLayout units = Ui.card(this);
        units.addView(Ui.text(this, "Distance on the map", 15, Ui.TEXT, false));
        LinearLayout unitBtns = new LinearLayout(this);
        Button ft = Ui.button(this, "ft", "ft".equals(prefs.getString("units", "m")));
        Button m = Ui.button(this, "m", !"ft".equals(prefs.getString("units", "m")));
        ft.setOnClickListener(v -> { prefs.edit().putString("units", "ft").apply(); showTab("Settings"); });
        m.setOnClickListener(v -> { prefs.edit().putString("units", "m").apply(); showTab("Settings"); });
        unitBtns.addView(ft);
        unitBtns.addView(m);
        units.addView(unitBtns);
        page.addView(units);
        page.addView(toggle("Barometer motion removal", "baroMotionRemoval", true, true));
        page.addView(togglePref("Voice prompts", "voicePrompts", true));
        page.addView(togglePref("Hands-free alerts", "alerts", true));
        page.addView(togglePref("Night theme", "night", false));
        LinearLayout server = Ui.card(this);
        server.addView(Ui.text(this, "Home server name", 15, Ui.TEXT, false));
        EditText name = new EditText(this);
        name.setText(PreferenceManager.getDefaultSharedPreferences(this).getString("homeServerName", "m70"));
        name.setTextColor(Ui.TEXT);
        server.addView(name);
        Button save = Ui.button(this, "Save name", false);
        save.setOnClickListener(v -> PreferenceManager.getDefaultSharedPreferences(this).edit()
                .putString("homeServerName", name.getText().toString().trim()).apply());
        server.addView(save);
        page.addView(server);
        LinearLayout ver = Ui.card(this);
        ver.addView(Ui.text(this, "Version, build and SHA", 15, Ui.TEXT, false));
        ver.addView(Ui.text(this, AppVersion.full(), 14, Ui.TEXT, true));
        page.addView(ver);
        scroll.addView(page);
        return scroll;
    }

    private View toggle(String title, String key, boolean def, boolean androidPref) {
        LinearLayout card = Ui.card(this);
        boolean on = PreferenceManager.getDefaultSharedPreferences(this).getBoolean(key, def);
        card.addView(Ui.text(this, title, 15, Ui.TEXT, false));
        Button b = Ui.button(this, on ? "On" : "Off", on);
        b.setOnClickListener(v -> {
            PreferenceManager.getDefaultSharedPreferences(this).edit().putBoolean(key, !on).apply();
            showTab("Settings");
        });
        card.addView(b);
        return card;
    }

    private View togglePref(String title, String key, boolean def) {
        LinearLayout card = Ui.card(this);
        boolean on = prefs.getBoolean(key, def);
        card.addView(Ui.text(this, title, 15, Ui.TEXT, false));
        Button b = Ui.button(this, on ? "On" : "Off", on);
        b.setOnClickListener(v -> {
            prefs.edit().putBoolean(key, !on).apply();
            showTab("Settings");
        });
        card.addView(b);
        return card;
    }

    @Override public void onFrame(LiveEngine.Frame frame) {
        last = frame;
        if (liveReadout != null && "Live".equals(tab) && !tableMode) {
            liveReadout.setText(String.format(Locale.US,
                    "INFRASOUND   %.0f dB(G)\nAUDIBLE   %.0f dB(A)\nSTRONGEST   %s\nSeen by   Mic%s%s\nAuto weighting",
                    frame.dbG, frame.dbA,
                    Double.isNaN(frame.peakHz) ? "--" : String.format(Locale.US, "%.2f Hz", frame.peakHz),
                    frame.baro ? "   Baro" : "", frame.accel ? "   Accel" : ""));
            quality.setText(frame.quality + (frame.baro
                    ? String.format(Locale.US, "    barometer %.1f Hz", frame.baroHz) : "    barometer TBD"));
            spectrum.setBodyMode(!frame.moved && "Remove".equals(bodyMode) ? "Off" : bodyMode);
            spectrum.setSpectrum(frame.freq, frame.db);
        }
        if (finderReadout != null && "Find".equals(tab)) finderReadout.setText(finderText());
        if (recording) {
            long sec = (SystemClock.elapsedRealtime() - recordStart) / 1000;
            recBar.setText(String.format(Locale.US, "REC  %02d:%02d     No app sounds or vibration", sec / 60, sec % 60));
        }
    }

    private void startEngine() {
        engine = new LiveEngine(this, this);
        engine.start();
        sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensors != null) {
            Sensor rot = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            if (rot != null) sensors.registerListener(this, rot, SensorManager.SENSOR_DELAY_GAME);
        }
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() != Sensor.TYPE_ROTATION_VECTOR) return;
        float[] rot = new float[9];
        float[] orient = new float[3];
        SensorManager.getRotationMatrixFromVector(rot, event.values);
        SensorManager.getOrientation(rot, orient);
        heading = (float) FinderMath.wrap(Math.toDegrees(orient[0]));
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) startEngine();
    }

    private void applyPreset() {
        if (spectrum == null) return;
        if ("Hum".equals(preset)) spectrum.setRange(1, 1000, false);
        else if ("Low".equals(preset)) spectrum.setRange(20, 200, false);
        else if ("Wide".equals(preset)) spectrum.setRange(0.1, 24000, true);
        else spectrum.setRange(0.1, 20, true);
    }

    private void setTable(boolean on) {
        tableMode = on;
        prefs.edit().putBoolean("tableMode", on).apply();
        setRequestedOrientation(on ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        showTab("Live");
    }

    private boolean motionOn() {
        return PreferenceManager.getDefaultSharedPreferences(this).getBoolean("baroMotionRemoval", true);
    }

    private boolean night() { return prefs.getBoolean("night", false); }

    private void toggleRecord() {
        if (recording) {
            recording = false;
            recBar.setVisibility(View.GONE);
            long sec = (SystemClock.elapsedRealtime() - recordStart) / 1000;
            String finding = last == null || Double.isNaN(last.peakHz) ? "No strong source"
                    : String.format(Locale.US, "%.2f Hz", last.peakHz);
            String conf = last == null ? "Low" : SourceNotes.confidence(last.peakDb > -40 ? 0.6 : 0.3);
            try {
                SessionStore.write(this, finding, conf, last == null ? Double.NaN : last.peakHz, sec, markers);
            } catch (Exception e) {
                meshStatus.setText("Session save failed");
            }
        } else {
            recording = true;
            markers.clear();
            recordStart = SystemClock.elapsedRealtime();
            recBar.setVisibility(View.VISIBLE);
            recBar.setText("REC  00:00     No app sounds or vibration");
        }
        showTab("Live");
    }

    private void addMarker() {
        markers.add(String.format(Locale.US, "%.2f Hz", last == null ? Double.NaN : last.peakHz));
        if (peakDetail != null) peakDetail.setText("Marker " + markers.size() + " will be saved with the session.");
    }

    private void speak(String text) {
        if (recording || !prefs.getBoolean("voicePrompts", true) || tts == null) return;
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ui");
    }

    private Button chip(String name, String sub) {
        Button b = Ui.chip(this, name, sub, name.equals(preset));
        b.setOnClickListener(v -> {
            preset = name;
            prefs.edit().putString("preset", name).apply();
            showTab("Live");
        });
        return b;
    }

    private Button modeBtn(String mode) {
        Button b = Ui.button(this, mode, mode.equals(bodyMode));
        b.setOnClickListener(v -> {
            bodyMode = mode;
            prefs.edit().putString("bodyMode", mode).apply();
            showTab("Live");
        });
        return b;
    }

    private LinearLayout column() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        return p;
    }

    private final class MapPanel extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        MapPanel() { super(ShellActivity.this); setBackgroundColor(Ui.SURFACE); }
        @Override protected void onDraw(Canvas c) {
            paint.setColor(Ui.LINE);
            paint.setStyle(Paint.Style.STROKE);
            c.drawCircle(getWidth() / 2f, getHeight() / 2f, Math.min(getWidth(), getHeight()) / 3f, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.TEXT);
            paint.setTextSize(28);
            c.drawText("A", getWidth() / 2f - 8, getHeight() / 2f, paint);
            paint.setColor(Ui.DIM);
            paint.setTextSize(22);
            c.drawText("No other phone positions", 16, getHeight() - 16, paint);
        }
    }

    @Override protected void onDestroy() {
        if (engine != null) engine.stop();
        if (sensors != null) sensors.unregisterListener(this);
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }
}
