package org.woheller69.audio_analyzer_for_android;

import android.content.Context;
import android.net.wifi.p2p.WifiP2pDevice;
import android.net.wifi.p2p.WifiP2pDeviceList;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Looper;

/**
 * Optional Wi-Fi Direct discovery when there is no shared network.
 * Group formation and the data socket still fall back to a manual leader IP
 * if the P2P group does not come up.
 */
class WifiDirectHelper {
    interface Listener { void onStatus(String s); }

    static final String TODO =
            "Wi-Fi Direct: discovery is available. If the P2P group does not form, join the leader IP manually.";

    private final WifiP2pManager manager;
    private final WifiP2pManager.Channel channel;
    private final Listener listener;

    WifiDirectHelper(Context context, Listener listener) {
        this.listener = listener;
        manager = (WifiP2pManager) context.getSystemService(Context.WIFI_P2P_SERVICE);
        channel = manager == null ? null : manager.initialize(context, Looper.getMainLooper(), null);
    }

    void discover() {
        if (manager == null || channel == null) {
            listener.onStatus("Wi-Fi Direct is not available on this device. " + TODO);
            return;
        }
        manager.discoverPeers(channel, new WifiP2pManager.ActionListener() {
            @Override public void onSuccess() { listener.onStatus("Wi-Fi Direct discovery started. " + TODO); }
            @Override public void onFailure(int reason) { listener.onStatus("Wi-Fi Direct discovery failed: " + reason + ". " + TODO); }
        });
        manager.requestPeers(channel, new WifiP2pManager.PeerListListener() {
            @Override public void onPeersAvailable(WifiP2pDeviceList peers) {
                StringBuilder sb = new StringBuilder("Wi-Fi Direct peers:");
                for (WifiP2pDevice d : peers.getDeviceList()) {
                    sb.append(' ').append(d.deviceName);
                }
                listener.onStatus(sb.toString());
            }
        });
    }
}
