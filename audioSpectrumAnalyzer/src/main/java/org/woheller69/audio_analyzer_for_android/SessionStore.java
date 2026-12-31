package org.woheller69.audio_analyzer_for_android;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Local session files written by Record. */
public final class SessionStore {
    private SessionStore() {}

    public static File dir(Context c) {
        File d = new File(c.getFilesDir(), "sessions");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static File write(Context c, String finding, String confidence, double hz, long seconds, List<String> markers) throws Exception {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        JSONObject o = new JSONObject();
        o.put("id", stamp);
        o.put("when", new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date()));
        o.put("finding", finding == null ? "" : finding);
        o.put("confidence", confidence == null ? "" : confidence);
        o.put("hz", hz);
        o.put("seconds", seconds);
        o.put("version", AppVersion.full());
        JSONArray m = new JSONArray();
        if (markers != null) for (String s : markers) m.put(s);
        o.put("markers", m);
        File f = new File(dir(c), "session-" + stamp + ".json");
        writeText(f, o.toString(2));
        return f;
    }

    public static List<JSONObject> list(Context c) {
        List<JSONObject> out = new ArrayList<>();
        File[] files = dir(c).listFiles();
        if (files == null) return out;
        java.util.Arrays.sort(files, (a, b) -> b.getName().compareTo(a.getName()));
        for (File f : files) {
            if (!f.getName().endsWith(".json")) continue;
            try {
                out.add(new JSONObject(read(f)));
            } catch (Exception ignored) {}
        }
        return out;
    }

    public static String html(JSONObject s) {
        String finding = s.optString("finding", "No strong source");
        return "<html><body style='font-family:sans-serif'>"
                + "<h1>Infraharmonic Detector report</h1>"
                + "<p>" + esc(s.optString("when")) + " · " + esc(s.optString("version")) + "</p>"
                + "<p><b>Summary.</b> " + esc(finding) + ". Confidence " + esc(s.optString("confidence", "TBD")) + ".</p>"
                + "<p>Frequency " + String.format(Locale.US, "%.2f", s.optDouble("hz", Double.NaN)) + " Hz. "
                + "Spectrum image is not stored in this session file.</p>"
                + "<p>Settings and calibration state are taken from the phone at export time.</p>"
                + "</body></html>";
    }

    public static String csv(JSONObject s) {
        return "when,finding,confidence,hz,seconds,version\n"
                + s.optString("when") + "," + s.optString("finding").replace(',', ' ') + ","
                + s.optString("confidence") + "," + s.optDouble("hz") + ","
                + s.optLong("seconds") + "," + s.optString("version") + "\n";
    }

    static void writeText(File f, String text) throws Exception {
        FileOutputStream out = new FileOutputStream(f);
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.close();
    }

    static String read(File f) throws Exception {
        byte[] b = new byte[(int) f.length()];
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        int n = in.read(b);
        in.close();
        return new String(b, 0, Math.max(0, n), StandardCharsets.UTF_8);
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;");
    }
}
