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
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.location.Location;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;

import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polygon;

import java.io.File;
import java.io.FileWriter;
import java.lang.reflect.Method;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Multi-phone session. Uses every sensor enabled on the Sensors screen.
 * No Play Services.
 */
public class SessionMapActivity extends AppCompatActivity implements SessionTransport.Listener {
    private static final int REQ = 61;
    private TextView status;
    private TextView legend;
    private TextView accuracyPanel;
    private AccuracyMath.Suggestion lastSuggestion;
    private AccuracyMath.Estimate lastAccuracy;
    private EditText freqBox, joinBox, speedBox, familyBox;
    private ImageView qr;
    private MapView map;
    private LocalPlot plot;
    private GnssSync gnss;
    private SessionTransport transport;
    private SessionRecorder capture;
    private LeaderBundleServer bundleServer;
    private String sessionKeyHex;
    private int bundlePort;
    private String leaderBundleUrl = "";
    private boolean leader;
    private boolean feet;
    private String sessionId;
    private final String deviceId = UUID.randomUUID().toString().substring(0, 8);
    private int port;
    private final Map<String, Peer> peers = new LinkedHashMap<>();
    private MeshMath.MeshResult lastMesh;
    private double chirpDistanceM = Double.NaN;
    private double chirpOffsetSec = Double.NaN;

    static final class Peer {
        String id;
        double lat, lon, accuracyM;
        long gpsMinusElapsedNs;
        double timeUncNs;
        boolean[] enabled;
        final Map<String, double[]> channels = new LinkedHashMap<>();
        double sampleRateHz = 100;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(root);
        status = label("Session idle.");
        legend = label("Legend: phones, lambda/4 and lambda/2 circles, spacing colours, source region.");
        root.addView(status);
        root.addView(legend);
        accuracyPanel = label("Accuracy panel: join phones to estimate location, bearing, tone, and detection.");
        root.addView(accuracyPanel);

        LinearLayout row = new LinearLayout(this);
        row.addView(btn("Lead", v -> startLeader()));
        row.addView(btn("Join", v -> joinManual()));
        row.addView(btn("ft/m", v -> { feet = !feet; redraw(); }));
        row.addView(btn("Localize", v -> localize()));
        root.addView(row);
        LinearLayout row2 = new LinearLayout(this);
        row2.addView(btn("Capture", v -> startCapture()));
        row2.addView(btn("Share", v -> shareWindows()));
        row2.addView(btn("Chirp", v -> runChirp()));
        row2.addView(btn("Log GNSS", v -> logRawGnss()));
        row2.addView(btn("Wi-Fi Direct", v -> new WifiDirectHelper(this, this::onStatus).discover()));
        LinearLayout row3 = new LinearLayout(this);
        row3.addView(btn("Seal bundle", v -> sealBundle()));
        row3.addView(btn("Queue", v -> startActivity(new android.content.Intent(this, QueueActivity.class))));
        root.addView(row3);
        root.addView(row2);

        freqBox = field("30", "spacing frequency Hz");
        familyBox = field("30", "family fundamental Hz, or auto");
        speedBox = field("", "sound speed m/s, blank = from temperature");
        joinBox = field("", "join host:port or IH1 payload");
        root.addView(freqBox);
        root.addView(familyBox);
        root.addView(speedBox);
        root.addView(joinBox);
        qr = new ImageView(this);
        root.addView(qr, new LinearLayout.LayoutParams(280, 280));

        Configuration.getInstance().load(this, PreferenceManager.getDefaultSharedPreferences(this));
        Configuration.getInstance().setUserAgentValue(getPackageName());
        File base = new File(getExternalFilesDir(null), "osmdroid");
        Configuration.getInstance().setOsmdroidBasePath(base);
        Configuration.getInstance().setOsmdroidTileCache(new File(base, "tiles"));
        map = new MapView(this);
        map.setTileSource(TileSourceFactory.MAPNIK);
        map.setMultiTouchControls(true);
        root.addView(map, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 520));

        plot = new LocalPlot();
        root.addView(plot, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 360));
        setContentView(scroll);
        AppVersion.attach(this);

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[] {
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.RECORD_AUDIO
            }, REQ);
        } else {
            startGnss();
        }
        handleNfcIntent(getIntent());
        status.setText("Pair by NFC payload, QR, or manual join on the same Wi-Fi. "
                + SyncMath.RTK_TODO + " " + SessionTransport.WIFI_DIRECT_TODO);
    }

    private TextView label(String t) {
        TextView v = new TextView(this);
        v.setTextColor(Color.WHITE);
        v.setPadding(16, 12, 16, 8);
        v.setText(t);
        return v;
    }

    private Button btn(String t, View.OnClickListener c) {
        Button b = new Button(this);
        b.setText(t);
        b.setOnClickListener(c);
        return b;
    }

    private EditText field(String value, String hint) {
        EditText e = new EditText(this);
        e.setText(value);
        e.setHint(hint);
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(Color.GRAY);
        return e;
    }

    private void startGnss() {
        gnss = new GnssSync(this);
        gnss.start();
        status.setText(gnss.dutyCycleNote());
    }

    private void startCapture() {
        if (capture != null) capture.stop();
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(this);
        android.content.SharedPreferences p = androidx.preference.PreferenceManager.getDefaultSharedPreferences(this);
        SensorChannelPrefs.migrate(this);
        boolean[] enabled = SensorChannelPrefs.loadChannels(p);
        capture = new SessionRecorder(this, sessionId, deviceId);
        if (gnss != null) capture.setClock(gnss.gpsMinusElapsedNs(), gnss.uncertaintyNs());
        if (!capture.start(enabled, p.getBoolean("fusionUsbMic", false), enabled[MultiChannelCapture.CH_CAMERA])) {
            Toast.makeText(this, capture.failReason(), Toast.LENGTH_LONG).show();
            capture = null;
            return;
        }
        status.setText("Recording every enabled channel into a local session bundle at " + capture.rateHz() + " Hz.");
    }

    private void sealBundle() {
        if (capture == null) {
            Toast.makeText(this, "Start capture first.", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            if (gnss != null) {
                capture.setClock(gnss.gpsMinusElapsedNs(), gnss.uncertaintyNs());
                if (gnss.hasFix()) {
                    android.location.Location loc = gnss.getFix();
                    long gps = SyncMath.gpsTimeNanos(android.os.SystemClock.elapsedRealtimeNanos(), gnss.gpsMinusElapsedNs());
                    capture.addPosition(gps, loc.getLatitude(), loc.getLongitude(), loc.hasAccuracy() ? loc.getAccuracy() : -1);
                }
                for (double[] row : gnss.rawRows()) capture.addGnss(row);
            }
            byte[] key = sessionKeyHex == null ? null : BundleCrypto.fromHex(sessionKeyHex);
            java.io.File f = capture.seal(key);
            capture.stop();
            capture = null;
            String leader = leaderBundleUrl;
            new Thread(() -> {
                String s = UploadQueue.forward(this, leader);
                runOnUiThread(() -> status.setText("Sealed " + f.getName() + ". " + s));
            }).start();
        } catch (Exception e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void startLeader() {
        leader = true;
        sessionId = UUID.randomUUID().toString().substring(0, 6);
        sessionKeyHex = BundleCrypto.toHex(BundleCrypto.randomKey());
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).edit()
                .putString("sessionKeyHex", sessionKeyHex).apply();
        transport = new SessionTransport(this, this);
        port = transport.startLeader(sessionId);
        try {
            bundleServer = new LeaderBundleServer(this, sessionKeyHex);
            bundlePort = bundleServer.start();
        } catch (Exception e) {
            bundlePort = -1;
        }
        String host = SessionTransport.localEndpointGuess();
        String payload = "IH2|" + sessionId + "|" + deviceId + "|" + host + "|" + port + "|" + bundlePort + "|" + sessionKeyHex;
        leaderBundleUrl = "http://" + host + ":" + bundlePort;
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).edit()
                .putString("leaderBundleUrl", leaderBundleUrl).apply();
        publishNfc(payload);
        Bitmap bmp = QrCodes.encode(payload, 280);
        if (bmp != null) qr.setImageBitmap(bmp);
        status.setText("Leader " + payload + "\nNFC/QR carries the session key only. Sensor data stays on Wi-Fi or the upload queue.");
        redraw();
    }

    private void joinManual() {
        String raw = joinBox.getText().toString().trim();
        String host = raw;
        int p = port > 0 ? port : 0;
        if (raw.startsWith("IH2|") || raw.startsWith("IH1|")) {
            String[] parts = raw.split("\\|");
            if (parts.length >= 5) {
                sessionId = parts[1];
                host = parts[3];
                p = Integer.parseInt(parts[4]);
            }
            if (raw.startsWith("IH2|") && parts.length >= 7) {
                bundlePort = Integer.parseInt(parts[5]);
                sessionKeyHex = parts[6];
                leaderBundleUrl = "http://" + host + ":" + bundlePort;
                androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).edit()
                        .putString("sessionKeyHex", sessionKeyHex)
                        .putString("leaderBundleUrl", leaderBundleUrl)
                        .apply();
            }
        } else if (raw.contains(":")) {
            String[] hp = raw.split(":");
            host = hp[0];
            p = Integer.parseInt(hp[1]);
        }
        if (p <= 0) {
            Toast.makeText(this, "Enter host:port or the IH1 payload.", Toast.LENGTH_LONG).show();
            return;
        }
        transport = new SessionTransport(this, this);
        transport.join(host, p);
        transport.send("HELLO|" + deviceId + "|" + clockLine());
    }

    private String clockLine() {
        long off = gnss != null ? gnss.gpsMinusElapsedNs() : 0;
        double unc = gnss != null ? gnss.uncertaintyNs() : 1e9;
        return off + "|" + unc;
    }

    private void publishNfc(String payload) {
        NfcAdapter nfc = NfcAdapter.getDefaultAdapter(this);
        if (nfc == null) {
            Toast.makeText(this, "No NFC. Use the QR or payload text.", Toast.LENGTH_LONG).show();
            return;
        }
        NdefRecord rec = NdefRecord.createMime("application/vnd.infraharmonic.session",
                payload.getBytes(Charset.forName("UTF-8")));
        NdefMessage msg = new NdefMessage(rec);
        try {
            Method m = NfcAdapter.class.getMethod("setNdefPushMessage", NdefMessage.class, android.app.Activity.class);
            m.invoke(nfc, msg, this);
        } catch (Throwable t) {
            Toast.makeText(this, "NFC beam unavailable on this build; use QR or manual join.", Toast.LENGTH_LONG).show();
        }
    }

    private void handleNfcIntent(android.content.Intent intent) {
        if (intent == null || intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES) == null) return;
        android.os.Parcelable[] raw = intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES);
        if (raw == null || raw.length == 0) return;
        NdefMessage msg = (NdefMessage) raw[0];
        if (msg.getRecords().length == 0) return;
        String payload = new String(msg.getRecords()[0].getPayload(), Charset.forName("UTF-8"));
        joinBox.setText(payload);
    }

    private void shareWindows() {
        if (capture == null) startCapture();
        if (capture == null || transport == null) {
            Toast.makeText(this, "Start capture and a session first.", Toast.LENGTH_LONG).show();
            return;
        }
        Peer me = localPeer();
        peers.put(deviceId, me);
        boolean[] en = capture.enabled();
        StringBuilder hello = new StringBuilder("POSE|").append(deviceId)
                .append('|').append(me.lat).append('|').append(me.lon).append('|').append(me.accuracyM)
                .append('|').append(me.gpsMinusElapsedNs).append('|').append(me.timeUncNs)
                .append('|').append(capture.rateHz());
        transport.broadcast(hello.toString());
        if (!leader) transport.send(hello.toString());
        int n = 256;
        for (int c = 0; c < MultiChannelCapture.N_CH; c++) {
            if (en == null || !en[c]) continue;
            long[] start = new long[1];
            double[] x = capture.latest(c, n, start);
            if (x == null) continue;
            long gps = gnss != null && gnss.hasGpsTime()
                    ? SyncMath.gpsTimeNanos(start[0], gnss.gpsMinusElapsedNs()) : start[0];
            StringBuilder sb = new StringBuilder("CH|").append(deviceId).append('|')
                    .append(MultiChannelCapture.NAMES[c]).append('|').append(capture.rateHz())
                    .append('|').append(gps).append('|');
            for (int i = 0; i < x.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(String.format(Locale.US, "%.5g", x[i]));
            }
            me.channels.put(MultiChannelCapture.NAMES[c], x);
            if (leader) {
                // leader already has local data
            }
            transport.broadcast(sb.toString());
            if (!leader) transport.send(sb.toString());
        }
        status.setText("Shared " + me.channels.size() + " enabled channels.");
        redraw();
    }

    private Peer localPeer() {
        Peer me = peers.containsKey(deviceId) ? peers.get(deviceId) : new Peer();
        me.id = deviceId;
        if (gnss != null && gnss.hasFix()) {
            Location loc = gnss.getFix();
            me.lat = loc.getLatitude();
            me.lon = loc.getLongitude();
            me.accuracyM = loc.hasAccuracy() ? loc.getAccuracy() : -1;
        }
        if (gnss != null) {
            me.gpsMinusElapsedNs = gnss.gpsMinusElapsedNs();
            me.timeUncNs = gnss.uncertaintyNs();
        }
        if (capture != null) {
            me.enabled = capture.enabled();
            me.sampleRateHz = capture.rateHz();
        }
        return me;
    }

    private void runChirp() {
        new Thread(() -> {
            try {
                if (transport != null) transport.broadcast("CHIRP|" + deviceId);
                long tPlay = ChirpAudio.playChirp();
                ChirpAudio.Heard heard = ChirpAudio.listen(400);
                runOnUiThread(() -> status.setText(heard.found
                        ? "Heard a chirp. Two-way exchange needs the other phone to reply; math cancels clock offset."
                        : "No chirp heard. Play and listen again with the other phone nearby."));
                if (heard.found && transport != null) {
                    transport.broadcast("CHIRPRX|" + deviceId + "|" + tPlay + "|" + heard.elapsedNs);
                }
            } catch (SecurityException e) {
                runOnUiThread(() -> Toast.makeText(this, "Microphone permission required for chirp.", Toast.LENGTH_LONG).show());
            }
        }, "chirp").start();
    }

    private void logRawGnss() {
        if (gnss == null) return;
        try {
            File dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
            File f = new File(dir, "gnss_raw_" + deviceId + ".csv");
            FileWriter w = new FileWriter(f);
            w.write("# " + AppVersion.full() + "\n");
            w.write("svid,receivedSvTimeNanos,adr_m,doppler_mps,adr_state\n");
            for (double[] row : gnss.rawRows()) {
                w.write(String.format(Locale.US, "%.0f,%.1f,%.4f,%.4f,%.0f\n",
                        row[0], row[1], row[2], row[3], row[4]));
            }
            w.close();
            Toast.makeText(this, "Wrote " + f.getAbsolutePath(), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private double freq() {
        try { return Double.parseDouble(freqBox.getText().toString()); }
        catch (Exception e) { return 30; }
    }

    private double familyHz() {
        String s = familyBox.getText().toString().trim();
        if ("auto".equalsIgnoreCase(s)) return strongestFamily();
        try { return Double.parseDouble(s); }
        catch (Exception e) { return 30; }
    }

    private double strongestFamily() {
        // Auto mode: pick the candidate with the most mesh sensor votes among 10-120 Hz.
        double bestF = 30;
        int best = -1;
        for (double f = 10; f <= 120; f += 1) {
            int votes = 0;
            for (Peer p : peers.values()) {
                for (double[] x : p.channels.values()) {
                    if (MeshMath.bandSnr(x, p.sampleRateHz, f) >= 6) votes++;
                }
            }
            if (votes > best) { best = votes; bestF = f; }
        }
        return bestF;
    }

    private double speed() {
        String typed = speedBox.getText().toString().trim();
        if (typed.length() > 0) {
            try { return Double.parseDouble(typed); } catch (Exception ignored) {}
        }
        double temp = capture != null ? capture.lastTempC() : 20;
        return MeshMath.speedOfSound(temp);
    }

    private void localize() {
        peers.put(deviceId, localPeer());
        if (peers.size() < 2) {
            legend.setText("Need at least two phones with positions. Two phones show a hyperbola only, confidence low.");
            return;
        }
        List<Peer> list = new ArrayList<>(peers.values());
        SyncMath.Vec2[] xy = new SyncMath.Vec2[list.size()];
        String[] ids = new String[list.size()];
        double lat0 = list.get(0).lat, lon0 = list.get(0).lon;
        for (int i = 0; i < list.size(); i++) {
            double[] m = SyncMath.latLonToLocalM(list.get(i).lat, list.get(i).lon, lat0, lon0);
            xy[i] = new SyncMath.Vec2(m[0], m[1]);
            ids[i] = list.get(i).id;
        }
        List<MeshMath.ChannelObs> obs = new ArrayList<>();
        for (Peer p : list) {
            for (Map.Entry<String, double[]> e : p.channels.entrySet()) {
                MeshMath.ChannelObs o = new MeshMath.ChannelObs();
                o.deviceId = p.id;
                o.channel = e.getKey();
                o.samples = e.getValue();
                o.sampleRateHz = p.sampleRateHz;
                o.timingUncertaintySec = Math.max(1e-6, p.timeUncNs * 1e-9);
                obs.add(o);
            }
        }
        double f = familyHz();
        lastMesh = MeshMath.localize(xy, ids, obs.toArray(new MeshMath.ChannelObs[0]), f, speed(), false);
        String agree = "";
        if (!Double.isNaN(chirpDistanceM) && list.size() >= 2) {
            double gnssD = SyncMath.dist(xy[0], xy[1]);
            agree = String.format(Locale.US, " Chirp distance %.2f m vs GNSS %.2f m.", chirpDistanceM, gnssD);
        }
        legend.setText(lastMesh.legend + agree + " Family " + String.format(Locale.US, "%.1f Hz.", f));
        refreshAccuracy();
        if (leader) writeFamiliesCsv(f);
        redraw();
    }

    private AccuracyMath.Device[] accuracyDevices() {
        List<Peer> list = new ArrayList<>(peers.values());
        if (list.isEmpty()) return new AccuracyMath.Device[0];
        double lat0 = list.get(0).lat, lon0 = list.get(0).lon;
        AccuracyMath.Device[] d = new AccuracyMath.Device[list.size()];
        double f = familyHz();
        for (int i = 0; i < list.size(); i++) {
            double[] m = SyncMath.latLonToLocalM(list.get(i).lat, list.get(i).lon, lat0, lon0);
            d[i] = new AccuracyMath.Device();
            d[i].x = m[0];
            d[i].y = m[1];
            d[i].timingSigmaSec = Math.max(1e-6, list.get(i).timeUncNs * 1e-9);
            d[i].positionSigmaM = list.get(i).accuracyM > 0 ? list.get(i).accuracyM : 5;
            double snr = 1;
            int sensors = 0;
            for (Map.Entry<String, double[]> e : list.get(i).channels.entrySet()) {
                snr = Math.max(snr, MeshMath.bandSnr(e.getValue(), list.get(i).sampleRateHz, f));
                sensors++;
            }
            d[i].snr = snr;
            d[i].coherence = sensors > 0 ? 0.8 : 0.4;
        }
        return d;
    }

    private void refreshAccuracy() {
        AccuracyMath.Device[] d = accuracyDevices();
        if (d.length < 3) {
            accuracyPanel.setText("Accuracy needs at least 3 phones. Current N=" + d.length);
            lastAccuracy = null;
            lastSuggestion = null;
            return;
        }
        double sx = 0, sy = 0;
        if (lastMesh != null && lastMesh.fix != null && lastMesh.fix.xy != null) {
            sx = lastMesh.fix.xy.x; sy = lastMesh.fix.xy.y;
        } else {
            for (AccuracyMath.Device one : d) { sx += one.x; sy += one.y; }
            sx /= d.length; sy /= d.length;
        }
        double f = familyHz();
        lastAccuracy = AccuracyMath.estimate(d, sx, sy, speed(), f);
        lastSuggestion = AccuracyMath.suggest(d, sx, sy, speed(), f);
        AccuracyMath.Bearing br = AccuracyMath.bearing(d, sx, sy, lastAccuracy);
        int sensors = 1;
        AccuracyMath.Tone tone = AccuracyMath.tone(f, 100, 512, d[0].snr, d.length, sensors);
        AccuracyMath.Tone toneNext = AccuracyMath.tone(f, 100, 512, d[0].snr, d.length + 1, sensors);
        AccuracyMath.Detection det = AccuracyMath.detection(AccuracyMath.bandName(f), f, d[0].snr, d.length);
        AccuracyMath.Detection detNext = AccuracyMath.detection(AccuracyMath.bandName(f), f, d[0].snr, d.length + 1);
        double unit = feet ? SyncMath.metresToFeet(1) : 1;
        String u = feet ? "ft" : "m";
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US,
                "N=%d expected location %.2f %s; 1-sigma ellipse %.2f x %.2f %s; 95%% %.2f x %.2f %s\n",
                d.length, lastAccuracy.expectedM * unit, u,
                lastAccuracy.semiMajor1M * unit, lastAccuracy.semiMinor1M * unit, u,
                lastAccuracy.semiMajor95M * unit, lastAccuracy.semiMinor95M * unit, u));
        sb.append(String.format(Locale.US, "Bearing %.1f deg, 1-sigma %.2f deg, 95%% %.2f deg%s\n",
                br.bearingDeg, br.sigma1Deg, br.sigma95Deg, br.farFieldOnly ? " (far-field: bearing only)" : ""));
        sb.append(String.format(Locale.US, "Tone sigma %.4f Hz now, %.4f Hz at N+1. Band %s Pd %.3f now, %.3f at N+1 (Pfa %.2f)\n",
                tone.sigmaHz, toneNext.sigmaHz, det.band, det.pd, detNext.pd, det.pfa));
        if (lastSuggestion != null && lastSuggestion.withNext != null) {
            sb.append(String.format(Locale.US, "N+1 expected %.2f %s at suggested spot %.1f, %.1f m. N+2 %.2f %s.",
                    lastSuggestion.withNext.expectedM * unit, u, lastSuggestion.x, lastSuggestion.y,
                    lastSuggestion.withNext2 == null ? Double.NaN : lastSuggestion.withNext2.expectedM * unit, u));
        }
        accuracyPanel.setText(sb.toString());
    }

    private void writeFamiliesCsv(double f) {
        try {
            File dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
            File out = new File(dir, "mesh_families_" + sessionId + ".csv");
            FileWriter w = new FileWriter(out);
            w.write("# " + AppVersion.full() + "\n");
            w.write("family_hz,badge,devices,sensors,uncertainty_m,contributors,expected_accuracy_m,bearing_sigma_deg,tone_sigma_hz,detection_pd,band\n");
            if (lastMesh != null) {
                double acc = lastAccuracy == null ? Double.NaN : lastAccuracy.expectedM;
                AccuracyMath.Device[] d = accuracyDevices();
                double sx = lastMesh.fix != null && lastMesh.fix.xy != null ? lastMesh.fix.xy.x : 0;
                double sy = lastMesh.fix != null && lastMesh.fix.xy != null ? lastMesh.fix.xy.y : 0;
                AccuracyMath.Bearing br = d.length >= 3 ? AccuracyMath.bearing(d, sx, sy, lastAccuracy) : null;
                AccuracyMath.Tone tone = AccuracyMath.tone(f, 100, 512, d.length == 0 ? 1 : d[0].snr, Math.max(1, d.length), 1);
                AccuracyMath.Detection det = AccuracyMath.detection(AccuracyMath.bandName(f), f, d.length == 0 ? 1 : d[0].snr, Math.max(1, d.length));
                w.write(String.format(Locale.US, "%.3f,%s,%d,%d,%.2f,%s,%.3f,%.3f,%.5f,%.3f,%s\n",
                        f, lastMesh.badge, lastMesh.devicesSeeing, lastMesh.sensorsSeeing,
                        lastMesh.fix.uncertaintyM, lastMesh.contributors.replace(',', ';'),
                        acc, br == null ? Double.NaN : br.sigma1Deg, tone.sigmaHz, det.pd, det.band));
            }
            w.close();
        } catch (Exception ignored) {}
    }

    private void redraw() {
        Peer me = localPeer();
        peers.put(deviceId, me);
        map.getOverlays().clear();
        if (gnss != null && gnss.hasFix()) {
            GeoPoint gp = new GeoPoint(me.lat, me.lon);
            map.getController().setZoom(18.0);
            map.getController().setCenter(gp);
            double f = freq();
            double c = speed();
            double lam = SyncMath.wavelengthM(f, c);
            for (Peer p : peers.values()) {
                if (p.lat == 0 && p.lon == 0) continue;
                GeoPoint pt = new GeoPoint(p.lat, p.lon);
                Marker m = new Marker(map);
                m.setPosition(pt);
                m.setTitle(p.id + String.format(Locale.US, " ±%.1f m", p.accuracyM));
                map.getOverlays().add(m);
                map.getOverlays().add(circle(pt, lam / 4.0, 0x5533AAFF));
                map.getOverlays().add(circle(pt, lam / 2.0, 0x55FFCC33));
            }
            if (lastMesh != null && lastMesh.fix != null && lastMesh.fix.xy != null) {
                double lat = me.lat + lastMesh.fix.xy.y / 111320.0;
                double lon = me.lon + lastMesh.fix.xy.x / (111320.0 * Math.cos(Math.toRadians(me.lat)));
                // Source is in the local frame of the first peer used at localize time; draw uncertainty, not a pinpoint.
                GeoPoint src = new GeoPoint(lat, lon);
                int col = "low".equals(lastMesh.badge) ? 0x66FF3333 : 0x6633FF66;
                map.getOverlays().add(circle(src, Math.max(2, lastMesh.fix.uncertaintyM), col));
            }
        }
        refreshAccuracy();
        map.invalidate();
        plot.invalidate();
        StringBuilder sb = new StringBuilder();
        sb.append(leader ? "Leader " : "Peer ").append(sessionId == null ? "-" : sessionId);
        sb.append("  phones ").append(peers.size());
        if (gnss != null && gnss.hasFix()) {
            sb.append(String.format(Locale.US, "  fix ±%.1f m", me.accuracyM));
        } else sb.append("  no GNSS fix");
        if (gnss != null && gnss.hasGpsTime()) {
            sb.append(String.format(Locale.US, "  GPS unc %.0f ns", gnss.uncertaintyNs()));
        }
        if (gnss != null) sb.append('\n').append(gnss.dutyCycleNote());
        sb.append('\n').append(SyncMath.RTK_TODO);
        if (peers.size() >= 2) {
            List<Peer> list = new ArrayList<>(peers.values());
            double f = freq();
            double c = speed();
            for (int i = 0; i < list.size(); i++) {
                for (int j = i + 1; j < list.size(); j++) {
                    double[] a = SyncMath.latLonToLocalM(list.get(i).lat, list.get(i).lon, list.get(0).lat, list.get(0).lon);
                    double[] b = SyncMath.latLonToLocalM(list.get(j).lat, list.get(j).lon, list.get(0).lat, list.get(0).lon);
                    double d = Math.hypot(a[0] - b[0], a[1] - b[1]);
                    double shown = feet ? SyncMath.metresToFeet(d) : d;
                    sb.append(String.format(Locale.US, "\n%s-%s %.2f %s %s",
                            list.get(i).id, list.get(j).id, shown, feet ? "ft" : "m",
                            SyncMath.spacingColour(d, f, c)));
                }
            }
        }
        status.setText(sb.toString());
    }

    private Polygon circle(GeoPoint center, double radiusM, int color) {
        Polygon p = new Polygon();
        List<GeoPoint> pts = new ArrayList<>();
        for (int i = 0; i <= 36; i++) {
            double ang = Math.toRadians(i * 10);
            double dLat = (radiusM * Math.cos(ang)) / 111320.0;
            double dLon = (radiusM * Math.sin(ang)) / (111320.0 * Math.cos(Math.toRadians(center.getLatitude())));
            pts.add(new GeoPoint(center.getLatitude() + dLat, center.getLongitude() + dLon));
        }
        p.setPoints(pts);
        p.setFillColor(color);
        p.setStrokeColor(color | 0xFF000000);
        return p;
    }

    @Override
    public void onPeerMessage(final String line) {
        runOnUiThread(() -> ingest(line));
    }

    private void ingest(String line) {
        try {
            if (line.startsWith("HELLO|") || line.startsWith("POSE|")) {
                String[] p = line.split("\\|");
                Peer peer = peers.containsKey(p[1]) ? peers.get(p[1]) : new Peer();
                peer.id = p[1];
                if (line.startsWith("POSE|") && p.length >= 8) {
                    peer.lat = Double.parseDouble(p[2]);
                    peer.lon = Double.parseDouble(p[3]);
                    peer.accuracyM = Double.parseDouble(p[4]);
                    peer.gpsMinusElapsedNs = Long.parseLong(p[5]);
                    peer.timeUncNs = Double.parseDouble(p[6]);
                    peer.sampleRateHz = Double.parseDouble(p[7]);
                }
                peers.put(peer.id, peer);
                if (leader && line.startsWith("HELLO|")) {
                    transport.broadcast("CLOCK|" + clockLine());
                }
                redraw();
            } else if (line.startsWith("CH|")) {
                String[] p = line.split("\\|", 6);
                if (p.length < 6) return;
                Peer peer = peers.containsKey(p[1]) ? peers.get(p[1]) : new Peer();
                peer.id = p[1];
                peer.sampleRateHz = Double.parseDouble(p[3]);
                String[] nums = p[5].split(",");
                double[] x = new double[nums.length];
                for (int i = 0; i < nums.length; i++) x[i] = Double.parseDouble(nums[i]);
                peer.channels.put(p[2], x);
                peers.put(peer.id, peer);
            } else if (line.startsWith("CHIRPRX|")) {
                status.append("\n" + line);
            }
        } catch (Exception e) {
            status.append("\nbad message");
        }
    }

    @Override
    public void onStatus(final String s) {
        runOnUiThread(() -> status.setText(s));
    }

    @Override protected void onResume() {
        super.onResume();
        if (map != null) map.onResume();
    }

    @Override protected void onPause() {
        if (map != null) map.onPause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (gnss != null) gnss.stop();
        if (transport != null) transport.stop();
        if (capture != null) capture.stop();
        if (bundleServer != null) bundleServer.stop();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ) startGnss();
    }

    private class LocalPlot extends View {
        LocalPlot() { super(SessionMapActivity.this); setBackgroundColor(Color.BLACK); }
        @Override
        protected void onDraw(Canvas canvas) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(Color.WHITE);
            canvas.drawText("Local x/y. OSM tiles cache after first download. Circles: lambda/4 cyan, lambda/2 amber.", 12, 22, p);
            List<Peer> list = new ArrayList<>(peers.values());
            if (list.isEmpty()) return;
            double lat0 = list.get(0).lat, lon0 = list.get(0).lon;
            float cx = getWidth() / 2f, cy = getHeight() / 2f + 10;
            double scale = 8;
            double f = freq();
            double c = speed();
            for (int i = 0; i < list.size(); i++) {
                double[] m = SyncMath.latLonToLocalM(list.get(i).lat, list.get(i).lon, lat0, lon0);
                float x = cx + (float) (m[0] * scale);
                float y = cy - (float) (m[1] * scale);
                p.setStyle(Paint.Style.FILL);
                p.setColor(Color.CYAN);
                canvas.drawCircle(x, y, 7, p);
                p.setStyle(Paint.Style.STROKE);
                p.setColor(0xFF33AAFF);
                canvas.drawCircle(x, y, (float) (SyncMath.wavelengthM(f, c) / 4.0 * scale), p);
                p.setColor(0xFFFFCC33);
                canvas.drawCircle(x, y, (float) (SyncMath.wavelengthM(f, c) / 2.0 * scale), p);
                for (int j = i + 1; j < list.size(); j++) {
                    double[] n = SyncMath.latLonToLocalM(list.get(j).lat, list.get(j).lon, lat0, lon0);
                    double d = Math.hypot(m[0] - n[0], m[1] - n[1]);
                    String col = SyncMath.spacingColour(d, f, c);
                    p.setColor("green".equals(col) ? Color.GREEN : "amber".equals(col) ? 0xFFFFCC33 : Color.RED);
                    p.setStyle(Paint.Style.STROKE);
                    canvas.drawLine(x, y, cx + (float) (n[0] * scale), cy - (float) (n[1] * scale), p);
                }
            }
            if (lastMesh != null && lastMesh.fix != null && lastMesh.fix.xy != null) {
                p.setStyle(Paint.Style.STROKE);
                p.setColor("low".equals(lastMesh.badge) ? Color.RED : Color.GREEN);
                float sx = cx + (float) (lastMesh.fix.xy.x * scale);
                float sy = cy - (float) (lastMesh.fix.xy.y * scale);
                canvas.drawCircle(sx, sy, (float) Math.max(8, lastMesh.fix.uncertaintyM * scale), p);
            p.setStyle(Paint.Style.FILL);
            canvas.drawText("source region " + lastMesh.badge + "  not a pinpoint", 12, getHeight() - 28, p);
            }
            if (lastAccuracy != null && Double.isFinite(lastAccuracy.expectedM) && lastMesh != null && lastMesh.fix != null && lastMesh.fix.xy != null) {
                p.setStyle(Paint.Style.STROKE);
                p.setColor(Color.MAGENTA);
                float sx = cx + (float) (lastMesh.fix.xy.x * scale);
                float sy = cy - (float) (lastMesh.fix.xy.y * scale);
                canvas.drawCircle(sx, sy, (float) (lastAccuracy.semiMajor95M * scale), p);
            }
            if (lastSuggestion != null) {
                p.setStyle(Paint.Style.STROKE);
                p.setColor(Color.WHITE);
                canvas.drawCircle(cx + (float) (lastSuggestion.x * scale), cy - (float) (lastSuggestion.y * scale), 10, p);
                p.setStyle(Paint.Style.FILL);
                canvas.drawText("suggested next phone", 12, 40, p);
            }
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.LTGRAY);
            canvas.drawText(lastMesh == null ? "Localize after sharing channels." : lastMesh.contributors, 12, getHeight() - 10, p);
        }
    }
}
