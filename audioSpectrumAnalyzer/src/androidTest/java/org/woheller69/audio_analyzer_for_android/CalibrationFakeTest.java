package org.woheller69.audio_analyzer_for_android;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.GrantPermissionRule;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class CalibrationFakeTest {
    private static final String[] IDS = {"noise", "sweep", "pressure", "lift", "clap", "gravity", "gyro", "figure8"};

    @Rule public GrantPermissionRule permissions = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO);

    private Context context;

    @Before public void setup() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        context.getSharedPreferences("ui_v3", Context.MODE_PRIVATE).edit()
                .putBoolean("fakeSensors", true)
                .putBoolean("fastTests", true)
                .commit();
    }

    @Test(timeout = 180000) public void eachTestPausesRestartsStopsAndSavesDone() {
        for (String id : IDS) {
            Intent intent = new Intent(ApplicationProvider.getApplicationContext(), SingleTestActivity.class);
            intent.putExtra("test", id);
            intent.putExtra("fake", true);
            intent.putExtra("fast", true);
            try (ActivityScenario<SingleTestActivity> scenario = ActivityScenario.launch(intent)) {
                UiCrawl.idle();
                if ("lift".equals(id)) {
                    String dump = dump(scenario);
                    assertFalse(dump.contains("Change from zero"));
                    assertTrue(dump.contains("Press Start"));
                    assertTrue(dump.contains("Ready"));
                }
                click(scenario, "Start");
                assertTrue(waitFor(scenario, "Running", 3000) || dump(scenario).contains("Zeroed"));
                click(scenario, "Pause");
                assertTrue(waitFor(scenario, "Paused", 2000));
                click(scenario, "Pause");
                click(scenario, "Restart");
                click(scenario, "Stop");
                assertTrue(waitFor(scenario, "Stopped", 2000) || dump(scenario).contains("Partial"));
                click(scenario, "Start");
                assertTrue("Done missing for " + id, waitForState(id, "Done", 8000));
                String state = context.getSharedPreferences("ui_v3", Context.MODE_PRIVATE).getString("test_" + id, "");
                String result = context.getSharedPreferences("ui_v3", Context.MODE_PRIVATE).getString("result_" + id, "");
                assertEquals(id, "Done", state);
                assertTrue(result.length() > 0);
                String stored = context.getSharedPreferences("calibration_profiles", Context.MODE_PRIVATE)
                        .getString("test_" + id, "");
                assertEquals(id, "Done", stored);
            }
        }
    }

    @Test(timeout = 30000) public void liftDoesNotBlockMainThread() {
        Intent intent = new Intent(ApplicationProvider.getApplicationContext(), SingleTestActivity.class);
        intent.putExtra("test", "lift");
        intent.putExtra("fake", true);
        intent.putExtra("fast", true);
        AtomicInteger beats = new AtomicInteger();
        Handler main = new Handler(Looper.getMainLooper());
        Runnable pulse = new Runnable() {
            @Override public void run() {
                beats.incrementAndGet();
                main.postDelayed(this, 50);
            }
        };
        try (ActivityScenario<SingleTestActivity> scenario = ActivityScenario.launch(intent)) {
            main.post(pulse);
            click(scenario, "Start");
            SystemClock.sleep(1200);
            main.removeCallbacks(pulse);
            assertTrue("Main thread stalled during lift, beats=" + beats.get(), beats.get() >= 8);
            click(scenario, "Stop");
        }
    }

    private void click(ActivityScenario<SingleTestActivity> scenario, String label) {
        scenario.onActivity(activity -> {
            for (View v : UiCrawl.clickables(activity)) {
                if (label.equals(UiCrawl.label(v))) {
                    v.performClick();
                    return;
                }
            }
            throw new AssertionError("Missing " + label);
        });
        UiCrawl.idle();
    }

    private boolean waitForState(String id, String state, long timeoutMs) {
        long end = SystemClock.elapsedRealtime() + timeoutMs;
        while (SystemClock.elapsedRealtime() < end) {
            if (state.equals(context.getSharedPreferences("ui_v3", Context.MODE_PRIVATE).getString("test_" + id, ""))) {
                return true;
            }
            SystemClock.sleep(100);
        }
        return state.equals(context.getSharedPreferences("ui_v3", Context.MODE_PRIVATE).getString("test_" + id, ""));
    }

    private boolean waitFor(ActivityScenario<SingleTestActivity> scenario, String text, long timeoutMs) {
        long end = SystemClock.elapsedRealtime() + timeoutMs;
        while (SystemClock.elapsedRealtime() < end) {
            if (dump(scenario).contains(text)) return true;
            SystemClock.sleep(100);
        }
        return dump(scenario).contains(text);
    }

    private String dump(ActivityScenario<SingleTestActivity> scenario) {
        AtomicReference<String> ref = new AtomicReference<>("");
        scenario.onActivity(activity -> ref.set(UiCrawl.dump(activity)));
        return ref.get();
    }
}
