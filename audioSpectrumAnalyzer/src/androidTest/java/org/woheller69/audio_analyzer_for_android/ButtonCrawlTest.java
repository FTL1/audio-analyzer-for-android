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
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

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
        AtomicReference<Activity> start = new AtomicReference<>();
        scenario.onActivity(start::set);
        Activity expected = start.get();
        Activity activity = waitResumed(expected, screen);
        boolean progressed = true;
        while (progressed) {
            progressed = false;
            activity = waitResumed(expected, screen);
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
            final Activity host = activity;
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> clickTarget.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, clickTarget.getWidth(), clickTarget.getHeight()), true));
            String before = UiCrawl.windowDump();
            if (before.isEmpty()) before = UiCrawl.dump(host);
            long t0 = SystemClock.elapsedRealtime();
            UiCrawl.click(clickTarget);
            long dt = SystemClock.elapsedRealtime() - t0;
            assertTrue(screen + " " + key + " blocked the UI for " + dt + " ms", dt < 5000);
            String after = before;
            boolean changed = false;
            for (int i = 0; i < 20 && !changed; i++) {
                after = UiCrawl.windowDump();
                if (after.isEmpty()) after = UiCrawl.dump(host);
                changed = !before.equals(after);
                if (!changed) SystemClock.sleep(100);
            }
            assertTrue(screen + " button did nothing: " + key, changed);
            if (leftScreen(host)) {
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
                UiCrawl.idle();
            }
            activity = waitResumed(expected, screen);
            assertTrue(screen + " activity died after " + key, activity != null && !activity.isFinishing());
            if (after.contains("Direction TBD") && after.contains("Stop")) {
                final Activity table = activity;
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                    for (View v : UiCrawl.clickables(table)) {
                        if ("Stop".equals(UiCrawl.label(v))) v.performClick();
                    }
                });
                UiCrawl.idle();
            }
        }
    }

    private Activity waitResumed(Activity expected, String screen) {
        long end = SystemClock.elapsedRealtime() + 4000;
        while (SystemClock.elapsedRealtime() < end) {
            if (isResumed(expected)) return expected;
            if (leftScreen(expected)) {
                InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            }
            SystemClock.sleep(100);
        }
        throw new AssertionError(screen + " did not return to the foreground");
    }

    private boolean leftScreen(Activity expected) {
        AtomicReference<Boolean> left = new AtomicReference<>(false);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            boolean sawOther = false;
            boolean sawExpected = false;
            for (Activity resumed : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
                if (resumed == expected) sawExpected = true;
                else sawOther = true;
            }
            left.set(sawOther && !sawExpected);
        });
        return Boolean.TRUE.equals(left.get());
    }

    private boolean isResumed(Activity expected) {
        AtomicReference<Boolean> resumed = new AtomicReference<>(false);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
                if (activity == expected) resumed.set(true);
            }
        });
        return Boolean.TRUE.equals(resumed.get());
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

    private boolean skip(String key) {
        return key.equals("Live") || key.equals("Sources") || key.equals("Find")
                || key.equals("Map") || key.equals("Sessions") || key.equals("Mesh")
                || key.equals("Settings") || key.startsWith("Run ")
                || key.equals("Full wizard") || key.equals("Allow DND access")
                || key.equals("Verify with camera") || key.equals("Upload");
    }
}
