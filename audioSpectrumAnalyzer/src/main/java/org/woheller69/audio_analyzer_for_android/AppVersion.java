package org.woheller69.audio_analyzer_for_android;

import android.app.Activity;
import android.graphics.Color;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/** Build identity injected at compile time and shown on every screen. */
public final class AppVersion {
    private AppVersion() {}

    public static String full() {
        return BuildConfig.VERSION_NAME
                + " (" + BuildConfig.VERSION_CODE + ") "
                + BuildConfig.GIT_SHA + " "
                + BuildConfig.BUILD_DATE;
    }

    public static String header() {
        return "Infraharmonic Detector " + full() + "\n";
    }

    public static void attach(Activity activity) {
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null) return;
        TextView badge = new TextView(activity);
        badge.setText("DEV " + full());
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(12);
        badge.setBackgroundColor(0xCC000000);
        badge.setPadding(16, 6, 16, 6);
        badge.setGravity(Gravity.CENTER_HORIZONTAL);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        content.addView(badge, lp);
        ViewCompat.setOnApplyWindowInsetsListener(badge, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(16, 6, 16, 6 + bars.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(badge);
    }
}
