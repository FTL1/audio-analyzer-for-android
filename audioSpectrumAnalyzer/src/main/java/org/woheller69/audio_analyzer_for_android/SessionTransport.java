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

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Local Wi-Fi session transport: NSD/mDNS discovery plus TCP sockets.
 * Wi-Fi Direct is optional and stubbed if group formation is unavailable.
 * No cloud.
 */
class SessionTransport {
    interface Listener {
        void onPeerMessage(String line);
        void onStatus(String status);
    }

    static final String SERVICE_TYPE = "_infraharmonic._tcp.";
    static final String WIFI_DIRECT_TODO =
            "Wi-Fi Direct discovery is available from the session screen. Group sockets still fall back to the leader IP if the P2P group does not form.";

    private final Context context;
    private final Listener listener;
    private ServerSocket server;
    private Thread acceptThread;
    private NsdManager nsd;
    private NsdManager.RegistrationListener regListener;
    private final List<Socket> peers = new ArrayList<>();
    private volatile boolean running;

    SessionTransport(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    int startLeader(String sessionId) {
        try {
            server = new ServerSocket(0);
            running = true;
            final int port = server.getLocalPort();
            acceptThread = new Thread(new Runnable() {
                @Override public void run() { acceptLoop(); }
            }, "session-accept");
            acceptThread.start();
            registerNsd(sessionId, port);
            listener.onStatus("Leader listening on port " + port);
            return port;
        } catch (Exception e) {
            listener.onStatus("Leader socket failed: " + e.getMessage());
            return -1;
        }
    }

    void send(String line) {
        broadcast(line);
    }

    void join(String host, int port) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Socket s = new Socket(host, port);
                    peers.add(s);
                    listener.onStatus("Joined " + host + ":" + port);
                    readLoop(s);
                } catch (Exception e) {
                    listener.onStatus("Join failed: " + e.getMessage());
                }
            }
        }, "session-join").start();
    }

    void broadcast(String line) {
        synchronized (peers) {
            for (Socket s : peers) {
                try {
                    PrintWriter w = new PrintWriter(new OutputStreamWriter(s.getOutputStream()), true);
                    w.println(line);
                } catch (Exception e) {
                    Log.w("SessionTransport", "send failed", e);
                }
            }
        }
    }

    void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (Exception ignored) {}
        if (nsd != null && regListener != null) {
            try { nsd.unregisterService(regListener); } catch (Exception ignored) {}
        }
        synchronized (peers) {
            for (Socket s : peers) {
                try { s.close(); } catch (Exception ignored) {}
            }
            peers.clear();
        }
    }

    private void acceptLoop() {
        while (running && server != null) {
            try {
                final Socket s = server.accept();
                synchronized (peers) { peers.add(s); }
                listener.onStatus("Peer connected " + s.getInetAddress());
                new Thread(new Runnable() {
                    @Override public void run() { readLoop(s); }
                }).start();
            } catch (Exception e) {
                if (running) listener.onStatus("Accept ended");
            }
        }
    }

    private void readLoop(Socket s) {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream()));
            String line;
            while ((line = r.readLine()) != null) {
                listener.onPeerMessage(line);
            }
        } catch (Exception ignored) {
        }
    }

    private void registerNsd(String sessionId, int port) {
        nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        if (nsd == null) return;
        NsdServiceInfo info = new NsdServiceInfo();
        info.setServiceName("Infraharmonic-" + sessionId);
        info.setServiceType(SERVICE_TYPE);
        info.setPort(port);
        regListener = new NsdManager.RegistrationListener() {
            @Override public void onServiceRegistered(NsdServiceInfo serviceInfo) {}
            @Override public void onRegistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {}
            @Override public void onServiceUnregistered(NsdServiceInfo serviceInfo) {}
            @Override public void onUnregistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {}
        };
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, regListener);
        } catch (Exception e) {
            Log.w("SessionTransport", "NSD register failed", e);
        }
    }

    static String localEndpointGuess() {
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Exception e) {
            return "0.0.0.0";
        }
    }

    static String payload(String sessionId, String deviceId, String host, int port) {
        return String.format(Locale.US, "IH1|%s|%s|%s|%d", sessionId, deviceId, host, port);
    }
}
