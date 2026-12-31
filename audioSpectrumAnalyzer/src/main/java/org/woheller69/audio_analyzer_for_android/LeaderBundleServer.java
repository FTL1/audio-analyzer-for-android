package org.woheller69.audio_analyzer_for_android;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.HashMap;
import java.util.Map;

/**
 * Minimal HTTP ingest on the session leader so peers can forward bundles
 * over local Wi-Fi. Session key required. Data does not use NFC.
 */
class LeaderBundleServer {
    private final Context context;
    private final String sessionKeyHex;
    private ServerSocket server;
    private volatile boolean running;
    private final Map<String, File> partial = new HashMap<>();
    private final Map<String, String> seen = new HashMap<>();

    LeaderBundleServer(Context context, String sessionKeyHex) {
        this.context = context.getApplicationContext();
        this.sessionKeyHex = sessionKeyHex;
    }

    int start() throws Exception {
        server = new ServerSocket(0);
        running = true;
        Thread t = new Thread(this::loop, "leader-bundle");
        t.start();
        return server.getLocalPort();
    }

    void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (Exception ignored) {}
    }

    private void loop() {
        while (running) {
            try {
                Socket s = server.accept();
                handle(s);
                s.close();
            } catch (Exception ignored) {}
        }
    }

    private void handle(Socket s) throws Exception {
        InputStream in = s.getInputStream();
        String header = readHeaders(in);
        String key = headerValue(header, "X-Session-Key");
        if (sessionKeyHex == null || !sessionKeyHex.equalsIgnoreCase(key)) {
            write(s, 401, "{\"error\":\"session key\"}");
            return;
        }
        int len = 0;
        String cl = headerValue(header, "Content-Length");
        if (cl.length() > 0) len = Integer.parseInt(cl.trim());
        byte[] body = readBody(in, len);
        String first = header.split("\r\n")[0];
        File dir = new File(context.getFilesDir(), "leader-inbox");
        dir.mkdirs();
        if (first.startsWith("POST /v1/bundles ") || first.startsWith("POST /v1/bundles/ ")) {
            String json = new String(body, "UTF-8");
            String sha = jsonField(json, "sha256");
            String id = jsonField(json, "bundleId");
            if (seen.containsKey(sha)) {
                write(s, 200, "{\"status\":\"duplicate\",\"offset\":0}");
                return;
            }
            File part = new File(dir, id + ".part");
            partial.put(id, part);
            long offset = part.exists() ? part.length() : 0;
            write(s, 200, "{\"status\":\"ready\",\"offset\":" + offset + "}");
        } else if (first.startsWith("PUT /v1/bundles/")) {
            String path = first.split(" ")[1];
            String id = path.substring("/v1/bundles/".length()).split("\\?")[0];
            long offset = 0;
            int q = path.indexOf("offset=");
            if (q >= 0) offset = Long.parseLong(path.substring(q + 7));
            File part = partial.get(id);
            if (part == null) part = new File(dir, id + ".part");
            if (part.length() != offset) {
                write(s, 409, "{\"error\":\"offset\",\"offset\":" + part.length() + "}");
                return;
            }
            FileOutputStream out = new FileOutputStream(part, true);
            out.write(body);
            out.close();
            write(s, 200, "{\"offset\":" + part.length() + "}");
        } else if (first.contains("/complete")) {
            String path = first.split(" ")[1];
            String id = path.substring("/v1/bundles/".length()).replace("/complete", "");
            File part = new File(dir, id + ".part");
            String sha = SessionBundle.sha256File(part);
            if (seen.containsKey(sha)) {
                part.delete();
                write(s, 200, "{\"status\":\"duplicate\"}");
                return;
            }
            File dest = new File(dir, id + ".ihb");
            part.renameTo(dest);
            seen.put(sha, id);
            write(s, 200, "{\"status\":\"stored\",\"sha256\":\"" + sha + "\"}");
        } else {
            write(s, 404, "{\"error\":\"not found\"}");
        }
    }

    private static String readHeaders(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        int prev = 0, cur;
        while ((cur = in.read()) >= 0) {
            sb.append((char) cur);
            if (prev == '\n' && cur == '\n') break;
            if (cur != '\r') prev = cur;
            if (sb.length() > 4 && sb.substring(sb.length() - 4).equals("\r\n\r\n")) break;
        }
        return sb.toString();
    }

    private static byte[] readBody(InputStream in, int len) throws Exception {
        byte[] b = new byte[len];
        int got = 0;
        while (got < len) {
            int n = in.read(b, got, len - got);
            if (n < 0) break;
            got += n;
        }
        return b;
    }

    private static String headerValue(String headers, String name) {
        for (String line : headers.split("\r\n")) {
            int c = line.indexOf(':');
            if (c > 0 && line.substring(0, c).equalsIgnoreCase(name)) return line.substring(c + 1).trim();
        }
        return "";
    }

    private static String jsonField(String json, String key) {
        String pat = "\"" + key + "\":\"";
        int i = json.indexOf(pat);
        if (i < 0) return "";
        int s = i + pat.length();
        int e = json.indexOf('"', s);
        return e < 0 ? "" : json.substring(s, e);
    }

    private static void write(Socket s, int code, String body) throws Exception {
        byte[] b = body.getBytes("UTF-8");
        String h = "HTTP/1.1 " + code + " OK\r\nContent-Type: application/json\r\nContent-Length: "
                + b.length + "\r\nConnection: close\r\n\r\n";
        OutputStream out = s.getOutputStream();
        out.write(h.getBytes("UTF-8"));
        out.write(b);
        out.flush();
    }
}
