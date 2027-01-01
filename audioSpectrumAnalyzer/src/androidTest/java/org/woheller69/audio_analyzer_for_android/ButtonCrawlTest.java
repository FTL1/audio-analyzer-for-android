package org.woheller69.audio_analyzer_for_android;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.os.SystemClock;
import android.view.View;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.GrantPermissionRule;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class ButtonCrawlTest {
    @Rule public GrantPermissionRule permissions = GrantPermissionRule.grant(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS);

    @Before public void setup() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        context.getSharedPreferences("ui_v3", Context.MODE_PRIVATE).edit()
                .putBoolean("fakeSensors", true)
                .putBoolean("fastTests", true)
                .commit();
    }

    @Test(timeout = 300000) public void everyVisibleButtonRespondsWithoutAnr() {
        try (ActivityScenario<ShellActivity> shell = ActivityScenario.launch(ShellActivity.class)) {
            UiCrawl.idle();
            crawl(shell, "Live");
            for (String tab : new String[] {"Sources", "Find", "Map", "Sessions", "Settings"}) {
                clickLabel(shell, tab);
                crawl(shell, tab);
            }
            clickLabel(shell, "Live");
            clickLabel(shell, "Mesh");
            try (ActivityScenario<PhonesActivity> phones = ActivityScenario.launch(PhonesActivity.class)) {
                UiCrawl.idle();
                crawl(phones, "Phones");
                for (String id : new String[] {"noise", "sweep", "pressure", "lift", "clap", "gravity", "gyro", "figure8"}) {
                    android.content.Intent intent = new android.content.Intent(
                            InstrumentationRegistry.getInstrumentation().getTargetContext(), SingleTestActivity.class);
                    intent.putExtra("test", id);
                    intent.putExtra("fake", true);
                    intent.putExtra("fast", true);
                    try (ActivityScenario<SingleTestActivity> test = ActivityScenario.launch(intent)) {
                        UiCrawl.idle();
                        crawl(test, id);
                    }
                }
            }
            try (ActivityScenario<GuidedCalActivity> guided = ActivityScenario.launch(GuidedCalActivity.class)) {
                UiCrawl.idle();
                crawl(guided, "Guided");
            }
        }
    }

    private void crawl(ActivityScenario<?> scenario, String screen) {
        Set<String> seen = new HashSet<>();
        AtomicReference<Activity> ref = new AtomicReference<>();
        scenario.onActivity(ref::set);
        Activity activity = ref.get();
        boolean progressed = true;
        while (progressed) {
            progressed = false;
            scenario.onActivity(ref::set);
            activity = ref.get();
            List<View> buttons = UiCrawl.clickables(activity);
            View button = null;
            String key = "";
            for (View candidate : buttons) {
                String label = UiCrawl.label(candidate);
                if (label.isEmpty() || skip(label) || seen.contains(label)) continue;
                button = candidate;
                key = label;
                break;
            }
            if (button == null) break;
            seen.add(key);
            progressed = true;
            final View clickTarget = button;
            scenario.onActivity(a -> {
                clickTarget.requestRectangleOnScreen(
                        new android.graphics.Rect(0, 0, clickTarget.getWidth(), clickTarget.getHeight()), true);
            });
            String before = UiCrawl.windowDump();
            if (before.isEmpty()) before = UiCrawl.dump(activity);
            long t0 = SystemClock.elapsedRealtime();
            UiCrawl.click(clickTarget);
            long dt = SystemClock.elapsedRealtime() - t0;
            assertTrue(screen + " " + key + " blocked the UI for " + dt + " ms", dt < 5000);
            String after = before;
            boolean changed = false;
            for (int i = 0; i < 20 && !changed; i++) {
                after = UiCrawl.windowDump();
                if (after.isEmpty()) after = UiCrawl.dump(activity);
                changed = !before.equals(after);
                if (!changed) SystemClock.sleep(100);
            }
            assertTrue(screen + " button did nothing: " + key, changed);
            if (!UiCrawl.windowDump().contains(screenMarker(screen))) {
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
                UiCrawl.idle();
            }
            scenario.onActivity(ref::set);
            activity = ref.get();
            assertTrue(screen + " activity died after " + key, activity != null && !activity.isFinishing());
            if (after.contains("Direction TBD") && after.contains("Stop")) {
                scenario.onActivity(a -> {
                    for (View v : UiCrawl.clickables(a)) {
                        if ("Stop".equals(UiCrawl.label(v))) v.performClick();
                    }
                });
                UiCrawl.idle();
            }
        }
    }

    private void clickLabel(ActivityScenario<ShellActivity> scenario, String label) {
        scenario.onActivity(activity -> {
            for (View v : UiCrawl.clickables(activity)) {
                if (label.equals(UiCrawl.label(v)) || label.equals(String.valueOf(((android.widget.TextView) v).getText()))) {
                    v.performClick();
                    return;
                }
            }
            throw new AssertionError("Missing " + label);
        });
        UiCrawl.idle();
    }

    private String screenMarker(String screen) {
        if ("Phones".equals(screen)) return "Phones and calibration";
        if ("Guided".equals(screen)) return "Save and continue";
        if ("noise".equals(screen) || "sweep".equals(screen) || "pressure".equals(screen) || "lift".equals(screen)
                || "clap".equals(screen) || "gravity".equals(screen) || "gyro".equals(screen) || "figure8".equals(screen)) {
            return "Restart";
        }
        return "Infraharmonic Detector";
    }

    private boolean skip(String key) {
        return key.equals("Live") || key.equals("Sources") || key.equals("Find")
                || key.equals("Map") || key.equals("Sessions") || key.equals("Mesh")
                || key.equals("Settings") || key.startsWith("Run ")
                || key.equals("Full wizard") || key.equals("Allow DND access")
                || key.equals("Verify with camera") || key.equals("Upload");
    }
}
