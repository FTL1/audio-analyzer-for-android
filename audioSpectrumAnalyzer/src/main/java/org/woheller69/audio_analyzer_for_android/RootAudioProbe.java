package org.woheller69.audio_analyzer_for_android;

import java.io.File;

/**
 * Optional root audio extras. Off by default. Mixer high-pass controls are
 * device-specific, so this only detects root and documents the stub.
 */
public final class RootAudioProbe {
    public static final String STUB =
            "Root audio mixer control is a stub. Built-in mic high-pass paths differ by device. Nothing is changed unless a later device profile is added, and any change must be reverted on exit.";

    private RootAudioProbe() {}

    public static boolean rootDetected() {
        String[] paths = {"/system/bin/su", "/system/xbin/su", "/sbin/su"};
        for (String p : paths) {
            if (new File(p).exists()) return true;
        }
        return false;
    }
}
