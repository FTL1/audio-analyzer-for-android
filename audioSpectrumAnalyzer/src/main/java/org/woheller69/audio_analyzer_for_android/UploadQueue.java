package org.woheller69.audio_analyzer_for_android;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.BatteryManager;

import androidx.preference.PreferenceManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Persistent store-and-forward queue. Uploads are chunked and resumable.
 * Dedup is by bundle SHA-256 on the receiver.
 */
final class UploadQueue {
    static final class Item {
        String bundleId;
        String sessionId;
        String path;
        String sha256;
        boolean encrypted;
        String state = "pending";
        String detail = "";
        int attempts;
        long nextAttemptMs;
        long offset;
    }

    private UploadQueue() {}

    static File queueFile(Context c) {
        return new File(c.getFilesDir(), "upload-queue.tsv");
    }

    static synchronized void enqueue(Context c, String bundleId, String sessionId, String path, String sha, boolean encrypted) {
        List<Item> items = load(c);
        for (Item it : items) {
            if (sha.equals(it.sha256)) return; // local dedup
        }
        Item it = new Item();
        it.bundleId = bundleId;
        it.sessionId = sessionId;
        it.path = path;
        it.sha256 = sha;
        it.encrypted = encrypted;
        items.add(it);
        save(c, items);
    }

    static synchronized List<Item> load(Context c) {
        List<Item> items = new ArrayList<>();
        File f = queueFile(c);
        if (!f.exists()) return items;
        try {
            BufferedReader r = new BufferedReader(new FileReader(f));
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split("\t", -1);
                if (p.length < 8) continue;
                Item it = new Item();
                it.bundleId = p[0];
                it.sessionId = p[1];
                it.path = p[2];
                it.sha256 = p[3];
                it.encrypted = "1".equals(p[4]);
                it.state = p[5];
                it.detail = p[6];
                it.attempts = Integer.parseInt(p[7]);
                if (p.length > 8) it.offset = Long.parseLong(p[8]);
                if (p.length > 9) it.nextAttemptMs = Long.parseLong(p[9]);
                items.add(it);
            }
            r.close();
        } catch (Exception ignored) {}
        return items;
    }

    static synchronized void save(Context c, List<Item> items) {
        try {
            FileWriter w = new FileWriter(queueFile(c));
            for (Item it : items) {
                w.write(it.bundleId + "\t" + it.sessionId + "\t" + it.path + "\t" + it.sha256 + "\t"
                        + (it.encrypted ? "1" : "0") + "\t" + it.state + "\t" + it.detail.replace('\t', ' ')
                        + "\t" + it.attempts + "\t" + it.offset + "\t" + it.nextAttemptMs + "\n");
            }
            w.close();
        } catch (Exception ignored) {}
    }

    static boolean allowedNow(Context c) {
        SharedPreferences p = PreferenceManager.getDefaultSharedPreferences(c);
        if (p.getBoolean("uploadWifiOnly", true) && !onWifi(c)) return false;
        if (p.getBoolean("uploadChargingOnly", false) && !charging(c)) return false;
        return true;
    }

    static boolean onWifi(Context c) {
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        NetworkInfo n = cm.getActiveNetworkInfo();
        return n != null && n.isConnected() && n.getType() == ConnectivityManager.TYPE_WIFI;
    }

    static boolean charging(Context c) {
        Intent bat = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (bat == null) return false;
        int status = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;
    }

    /** Try leader URL and/or configured server. Returns a short status line. */
    static String forward(Context c, String leaderBase) {
        if (!allowedNow(c)) return "Queue held: waiting for Wi-Fi or charging.";
        SharedPreferences p = PreferenceManager.getDefaultSharedPreferences(c);
        List<Item> items = load(c);
        long now = System.currentTimeMillis();
        for (Item it : items) {
            if ("done".equals(it.state) || "duplicate".equals(it.state)) continue;
            if (it.nextAttemptMs > now) continue;
            String target = null;
            String token = "";
            if (leaderBase != null && leaderBase.length() > 0) target = leaderBase;
            if (p.getBoolean("sendToServer", false)) {
                String url = p.getString("serverUrl", "").trim();
                if (url.length() > 0) {
                    target = url;
                    token = p.getString("serverToken", "");
                }
            }
            if (target == null) {
                it.detail = "no leader link and Send to server is off";
                continue;
            }
            try {
                String result = upload(target, token, p.getString("sessionKeyHex", ""), it);
                it.state = result;
                it.detail = target;
                it.offset = new File(it.path).length();
            } catch (Exception e) {
                it.attempts++;
                long backoff = Math.min(60000, 1000L << Math.min(it.attempts, 6));
                it.nextAttemptMs = now + backoff;
                it.state = "retry";
                it.detail = e.getMessage() == null ? "upload failed" : e.getMessage();
            }
        }
        save(c, items);
        return summary(items);
    }

    static String summary(List<Item> items) {
        int pending = 0, done = 0, retry = 0;
        for (Item it : items) {
            if ("done".equals(it.state) || "duplicate".equals(it.state)) done++;
            else if ("retry".equals(it.state)) retry++;
            else pending++;
        }
        return String.format(Locale.US, "Queue: %d pending, %d retry, %d done", pending, retry, done);
    }

    private static String upload(String base, String token, String sessionKeyHex, Item it) throws Exception {
        File f = new File(it.path);
        byte[] all = SessionBundle.readAll(f);
        String initBody = "{\"bundleId\":\"" + it.bundleId + "\",\"sessionId\":\"" + it.sessionId
                + "\",\"sha256\":\"" + it.sha256 + "\",\"size\":" + all.length
                + ",\"encrypted\":" + it.encrypted + "}";
        String init = post(base + "/v1/bundles", token, sessionKeyHex, initBody.getBytes("UTF-8"), "application/json");
        if (init.contains("duplicate")) return "duplicate";
        long offset = 0;
        int marker = init.indexOf("\"offset\":");
        if (marker >= 0) {
            String num = init.substring(marker + 9).replaceAll("[^0-9].*", "");
            if (num.length() > 0) offset = Long.parseLong(num);
        }
        int chunk = 64 * 1024;
        while (offset < all.length) {
            int n = (int) Math.min(chunk, all.length - offset);
            put(base + "/v1/bundles/" + it.bundleId + "?offset=" + offset, token, sessionKeyHex, all, (int) offset, n);
            offset += n;
            it.offset = offset;
        }
        String done = post(base + "/v1/bundles/" + it.bundleId + "/complete", token, sessionKeyHex,
                ("{\"sha256\":\"" + it.sha256 + "\"}").getBytes("UTF-8"), "application/json");
        if (done.contains("duplicate")) return "duplicate";
        return "done";
    }

    private static String post(String url, String token, String key, byte[] body, String type) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(20000);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", type);
        if (token != null && token.length() > 0) c.setRequestProperty("Authorization", "Bearer " + token);
        if (key != null && key.length() > 0) c.setRequestProperty("X-Session-Key", key);
        OutputStream out = c.getOutputStream();
        out.write(body);
        out.close();
        return read(c);
    }

    private static void put(String url, String token, String key, byte[] all, int off, int n) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(20000);
        c.setDoOutput(true);
        c.setRequestMethod("PUT");
        c.setRequestProperty("Content-Type", "application/octet-stream");
        if (token != null && token.length() > 0) c.setRequestProperty("Authorization", "Bearer " + token);
        if (key != null && key.length() > 0) c.setRequestProperty("X-Session-Key", key);
        OutputStream out = c.getOutputStream();
        out.write(all, off, n);
        out.close();
        read(c);
    }

    private static String read(HttpURLConnection c) throws Exception {
        int code = c.getResponseCode();
        java.io.InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) throw new Exception("HTTP " + code);
        byte[] buf = new byte[4096];
        StringBuilder sb = new StringBuilder();
        int n;
        while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n, "UTF-8"));
        in.close();
        if (code >= 400) throw new Exception("HTTP " + code + " " + sb);
        return sb.toString();
    }
}
