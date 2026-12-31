package org.woheller69.audio_analyzer_for_android;

import android.content.Context;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Records a full session locally, then seals a checksummed bundle. */
class SessionRecorder implements MultiChannelCapture.RawListener {
    private final Context context;
    private final String sessionId;
    private final String deviceId;
    private MultiChannelCapture capture;
    private boolean[] enabled;
    private double rateHz = 100;
    private final StringBuilder channels = new StringBuilder();
    private final List<String> positions = new ArrayList<>();
    private final List<String> gnss = new ArrayList<>();
    private final List<String> chirps = new ArrayList<>();
    private final List<String> families = new ArrayList<>();
    private long gpsMinusElapsedNs;
    private double syncUncNs = 1e9;
    private boolean header;
    private final ArrayDeque<double[]> rows = new ArrayDeque<>();
    private final ArrayDeque<Long> times = new ArrayDeque<>();
    private volatile double lastTempC = 20;

    SessionRecorder(Context context, String sessionId, String deviceId) {
        this.context = context.getApplicationContext();
        this.sessionId = sessionId == null ? "local" : sessionId;
        this.deviceId = deviceId;
    }

    void setClock(long gpsMinusElapsedNs, double syncUncNs) {
        this.gpsMinusElapsedNs = gpsMinusElapsedNs;
        this.syncUncNs = syncUncNs;
    }

    boolean start(boolean[] enabled, boolean usb, boolean camera) {
        this.enabled = enabled;
        capture = new MultiChannelCapture(context, enabled, "linear", this, false, usb, camera);
        if (!capture.start()) return false;
        rateHz = capture.getSharedRateHz();
        return true;
    }

    void stop() {
        if (capture != null) capture.stop();
        capture = null;
    }

    String failReason() { return capture == null ? "not started" : capture.getFailReason(); }
    double rateHz() { return rateHz; }
    boolean[] enabled() { return enabled; }
    double lastTempC() { return lastTempC; }

    double[] latest(int channel, int n, long[] startElapsed) {
        synchronized (rows) {
            if (rows.size() < 16) return null;
            int take = Math.min(n, rows.size());
            double[] out = new double[take];
            int skip = rows.size() - take;
            int i = 0, idx = 0;
            Long start = null;
            for (double[] row : rows) {
                if (i++ < skip) continue;
                if (start == null) {
                    int t = 0;
                    for (Long ts : times) {
                        if (t++ == skip) { start = ts; break; }
                    }
                }
                out[idx++] = row[channel];
            }
            if (startElapsed != null && startElapsed.length > 0 && start != null) startElapsed[0] = start;
            return out;
        }
    }

    void addPosition(long gpsNs, double lat, double lon, double acc) {
        positions.add(String.format(Locale.US, "%d,%.8f,%.8f,%.2f", gpsNs, lat, lon, acc));
    }

    void addGnss(double[] row) {
        gnss.add(String.format(Locale.US, "%.0f,%.1f,%.4f,%.4f,%.0f", row[0], row[1], row[2], row[3], row[4]));
    }

    void addChirp(String line) { chirps.add(line); }
    void addFamily(String line) { families.add(line); }

    @Override
    public void onAlignedSample(long elapsedNs, double[] values) {
        long gps = elapsedNs + gpsMinusElapsedNs;
        if (!header) {
            channels.append("gps_ns");
            for (int c = 0; c < MultiChannelCapture.N_CH; c++) {
                if (enabled != null && enabled[c]) channels.append(',').append(MultiChannelCapture.NAMES[c]);
            }
            channels.append('\n');
            header = true;
        }
        channels.append(gps);
        for (int c = 0; c < MultiChannelCapture.N_CH; c++) {
            if (enabled != null && enabled[c]) {
                channels.append(',').append(String.format(Locale.US, "%.6g", values[c]));
            }
        }
        channels.append('\n');
        if (enabled != null && enabled[MultiChannelCapture.CH_TEMP]) {
            lastTempC = 20 + values[MultiChannelCapture.CH_TEMP];
        }
        synchronized (rows) {
            rows.addLast(values.clone());
            times.addLast(elapsedNs);
            int keep = (int) Math.max(64, rateHz * 4);
            while (rows.size() > keep) {
                rows.removeFirst();
                times.removeFirst();
            }
        }
    }

    File seal(byte[] sessionKey) throws Exception {
        File dir = new File(context.getFilesDir(), "bundles");
        dir.mkdirs();
        String bundleId = deviceId + "-" + UUID.randomUUID().toString().substring(0, 8);
        File plain = new File(dir, bundleId + ".zip");
        String sensors = sensorList();
        String manifest = SessionBundle.manifest(bundleId, sessionId, deviceId, sensors, rateHz, syncUncNs, "pending");
        SessionBundle.writeZip(plain, manifest, channels.toString(),
                "svid,receivedSvTimeNanos,adr_m,doppler_mps,adr_state\n" + join(gnss),
                "gps_ns,lat,lon,accuracy_m\n" + join(positions),
                "note\n" + join(chirps),
                "family\n" + join(families));
        String contentSha = SessionBundle.sha256Hex(channels.toString().getBytes("UTF-8"));
        SessionBundle.writeZip(plain, SessionBundle.manifest(bundleId, sessionId, deviceId, sensors, rateHz, syncUncNs, contentSha),
                channels.toString(),
                "svid,receivedSvTimeNanos,adr_m,doppler_mps,adr_state\n" + join(gnss),
                "gps_ns,lat,lon,accuracy_m\n" + join(positions),
                "note\n" + join(chirps),
                "family\n" + join(families));
        String sha = SessionBundle.sha256File(plain);
        File out = plain;
        if (sessionKey != null) {
            byte[] enc = BundleCrypto.encrypt(sessionKey, SessionBundle.readAll(plain));
            out = new File(dir, bundleId + ".ihb");
            java.io.FileOutputStream fos = new java.io.FileOutputStream(out);
            fos.write(enc);
            fos.close();
            plain.delete();
        } else {
            File renamed = new File(dir, bundleId + ".ihb");
            plain.renameTo(renamed);
            out = renamed;
        }
        UploadQueue.enqueue(context, bundleId, sessionId, out.getAbsolutePath(), sha, sessionKey != null);
        return out;
    }

    private String sensorList() {
        StringBuilder sb = new StringBuilder();
        if (enabled == null) return "";
        for (int c = 0; c < enabled.length; c++) {
            if (!enabled[c]) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(MultiChannelCapture.NAMES[c]);
        }
        return sb.toString();
    }

    private static String join(List<String> rows) {
        StringBuilder sb = new StringBuilder();
        for (String r : rows) sb.append(r).append('\n');
        return sb.toString();
    }
}
