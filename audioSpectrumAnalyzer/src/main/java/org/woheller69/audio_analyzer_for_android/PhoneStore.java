package org.woheller69.audio_analyzer_for_android;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Manual or synced phone positions in metres, local frame. */
public final class PhoneStore {
    public static final class Phone {
        public String letter;
        public double x;
        public double y;
        public double sigmaM = 5;
        public double timingSigmaSec = 0.001;
    }

    private PhoneStore() {}

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("phone_geometry", Context.MODE_PRIVATE);
    }

    public static List<Phone> load(Context c) {
        List<Phone> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(c).getString("phones", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Phone p = new Phone();
                p.letter = o.optString("letter", String.valueOf((char) ('A' + i)));
                p.x = o.optDouble("x");
                p.y = o.optDouble("y");
                p.sigmaM = o.optDouble("sigmaM", 5);
                p.timingSigmaSec = o.optDouble("timing", 0.001);
                out.add(p);
            }
        } catch (Exception ignored) {}
        if (out.isEmpty()) {
            Phone a = new Phone();
            a.letter = "A";
            out.add(a);
        }
        return out;
    }

    public static void save(Context c, List<Phone> phones) {
        JSONArray arr = new JSONArray();
        try {
            for (Phone p : phones) {
                JSONObject o = new JSONObject();
                o.put("letter", p.letter);
                o.put("x", p.x);
                o.put("y", p.y);
                o.put("sigmaM", p.sigmaM);
                o.put("timing", p.timingSigmaSec);
                arr.put(o);
            }
        } catch (Exception ignored) {}
        prefs(c).edit().putString("phones", arr.toString()).apply();
    }

    public static AccuracyMath.Device[] devices(List<Phone> phones) {
        AccuracyMath.Device[] d = new AccuracyMath.Device[phones.size()];
        for (int i = 0; i < phones.size(); i++) {
            d[i] = new AccuracyMath.Device();
            d[i].x = phones.get(i).x;
            d[i].y = phones.get(i).y;
            d[i].positionSigmaM = phones.get(i).sigmaM;
            d[i].timingSigmaSec = phones.get(i).timingSigmaSec;
            d[i].snr = 1;
            d[i].coherence = 0.5;
        }
        return d;
    }

    /** Suggested next phone, offset from the centroid. */
    public static Phone nextSpot(List<Phone> phones) {
        double cx = 0, cy = 0;
        for (Phone p : phones) { cx += p.x; cy += p.y; }
        cx /= Math.max(1, phones.size());
        cy /= Math.max(1, phones.size());
        Phone n = new Phone();
        n.letter = String.valueOf((char) ('A' + phones.size()));
        n.x = cx + 20;
        n.y = cy + 20;
        return n;
    }
}
