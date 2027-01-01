package org.woheller69.audio_analyzer_for_android;

import android.Manifest;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.rule.GrantPermissionRule;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class LooperIdleTest {
    @Rule public GrantPermissionRule permissions = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO);

    @Before public void setup() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        context.getSharedPreferences("ui_v3", Context.MODE_PRIVATE).edit()
                .putBoolean("fakeSensors", true)
                .putBoolean("fastTests", true)
                .commit();
    }

    @Test(timeout = 20000) public void liveStreamingLeavesMainLooperIdle() throws Exception {
        try (ActivityScenario<ShellActivity> shell = ActivityScenario.launch(ShellActivity.class)) {
            AtomicBoolean running = new AtomicBoolean();
            AtomicReference<String> text = new AtomicReference<>("");
            long end = SystemClock.elapsedRealtime() + 5000;
            while (SystemClock.elapsedRealtime() < end) {
                shell.onActivity(activity -> {
                    running.set(activity.engineRunning());
                    text.set(UiCrawl.dump(activity));
                });
                if (running.get() && text.get().contains("INFRASOUND")) break;
                SystemClock.sleep(100);
            }
            assertTrue("Live capture was not running", running.get());
            assertTrue("Live readout never updated from the stream", text.get().contains("INFRASOUND"));

            UiCrawl.idle();

            CountDownLatch beat = new CountDownLatch(1);
            new Handler(Looper.getMainLooper()).post(beat::countDown);
            assertTrue("Main looper did not run a heartbeat", beat.await(2, TimeUnit.SECONDS));
        }
    }
}
