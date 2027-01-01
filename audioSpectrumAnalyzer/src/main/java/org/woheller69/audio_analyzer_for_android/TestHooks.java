package org.woheller69.audio_analyzer_for_android;

import android.content.Context;
import android.content.Intent;

/** Fake sensor and audio injection for instrumented tests. */
public final class TestHooks {
    private TestHooks() {}

    public static boolean fake(Context context, Intent intent) {
        if (intent != null && intent.getBooleanExtra("fake", false)) return true;
        return context.getSharedPreferences("ui_v3", Context.MODE_PRIVATE).getBoolean("fakeSensors", false);
    }

    public static boolean fast(Context context, Intent intent) {
        if (intent != null && intent.getBooleanExtra("fast", false)) return true;
        return context.getSharedPreferences("ui_v3", Context.MODE_PRIVATE).getBoolean("fastTests", false);
    }
}
