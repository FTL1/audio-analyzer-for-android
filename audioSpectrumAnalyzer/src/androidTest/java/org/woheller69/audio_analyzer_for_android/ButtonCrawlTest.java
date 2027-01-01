package org.woheller69.audio_analyzer_for_android;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.os.SystemClock;
import android.util.Log;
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
    private static final long STEP_MS = 10000;
    private static final long CRAWL_MS = 240000;
    private long crawlStart;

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
        crawlStart = SystemClock.elapsedRealtime();
    }

    @Test(timeout = 300000) public void everyVisibleButtonRespondsWithoutAnr() {
        try (ActivityScenario<ShellActivity> shell = ActivityScenario.launch(ShellActivity.class)) {
            crawl(shell, "Live");
            for (String tab : new String[] {"Sources", "Find", "Map", "Sessions", "Settings"}) {
                clickLabel(shell, tab);
                crawl(shell, tab);
            }
            clickLabel(shell, "Live");
            try (ActivityScenario<PhonesActivity> phones = ActivityScenario.launch(PhonesActivity.class)) {
                crawl(phones, "Phones");
                for (String id : new String[] {"noise", "sweep", "pressure", "lift", "clap", "gravity", "gyro", "figure8"}) {
                    android.content.Intent intent = new android.content.Intent(
                            InstrumentationRegistry.getInstrumentation().getTargetContext(), SingleTestActivity.class);
                    intent.putExtra("test", id);
                    intent.putExtra("fake", true);
                    intent.putExtra("fast", true);
                    try (ActivityScenario<SingleTestActivity> test = ActivityScenario.launch(intent)) {
                        crawl(test, id);
                    }
                }
            }
            try (ActivityScenario<GuidedCalActivity> guided = ActivityScenario.launch(GuidedCalActivity.class)) {
                crawl(guided, "Guided");
            }
        }
    }

    private void crawl(ActivityScenario<?> scenario, String screen) {
        Set<String> seen = new HashSet<>();
        Activity host = current(scenario, screen, "launch");
        boolean progressed = true;
        while (progressed) {
            progressed = false;
            host = current(scenario, screen, "resume");
            View button = null;
            String key = "";
            for (View candidate : UiCrawl.clickables(host)) {
                String label = UiCrawl.label(candidate);
                if (label.isEmpty() || skip(label) || seen.contains(label)) continue;
                button = candidate;
                key = label;
                break;
            }
            if (button == null) break;
            seen.add(key);
            progressed = true;
            final View target = button;
            final Activity activity = host;
            final String name = screen + " " + activity.getClass().getSimpleName() + " " + key
                    + (target.getId() == View.NO_ID ? "" : " id=" + target.getId());
            Log.i("ButtonCrawl", "tap " + name);
            System.out.println("ButtonCrawl tap " + name);
            String before = dump(activity);
            step(name, () -> {
                InstrumentationRegistry.getInstrumentation().runOnMainSync(target::performClick);
                long end = SystemClock.elapsedRealtime() + 2000;
                boolean changed = false;
                while (SystemClock.elapsedRealtime() < end && !changed) {
                    changed = !before.equals(dump(activity)) || left(activity);
                    if (!changed) SystemClock.sleep(100);
                }
                if (!changed) throw new AssertionError("button did nothing: " + name);
                if (left(activity)) {
                    InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
                }
                if (!idleWithin(3000)) throw new AssertionError("ANR: main looper stayed busy after " + name);
            });
        }
    }

    private void clickLabel(ActivityScenario<ShellActivity> scenario, String label) {
        String name = "ShellActivity " + label;
        Log.i("ButtonCrawl", "tap " + name);
        System.out.println("ButtonCrawl tap " + name);
        step(name, () -> scenario.onActivity(activity -> {
            for (View v : UiCrawl.clickables(activity)) {
                if (label.equals(UiCrawl.label(v))) {
                    v.performClick();
                    return;
                }
            }
            throw new AssertionError("Missing " + label);
        }));
    }

    private void step(String name, Runnable action) {
        if (SystemClock.elapsedRealtime() - crawlStart > CRAWL_MS) {
            throw new AssertionError("Crawl exceeded 4 min at " + name);
        }
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try { action.run(); } catch (Throwable t) { error.set(t); }
        }, "crawl-step");
        worker.start();
        try { worker.join(STEP_MS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (worker.isAlive()) throw new AssertionError("Timed out after 10s on " + name);
        Throwable t = error.get();
        if (t instanceof AssertionError) throw (AssertionError) t;
        if (t instanceof RuntimeException) throw (RuntimeException) t;
        if (t != null) throw new AssertionError(name + ": " + t.getMessage());
    }

    private Activity current(ActivityScenario<?> scenario, String screen, String phase) {
        AtomicReference<Activity> ref = new AtomicReference<>();
        step(screen + " " + phase, () -> scenario.onActivity(ref::set));
        return ref.get();
    }

    private String dump(Activity activity) {
        String window = UiCrawl.windowDump();
        return window.isEmpty() ? UiCrawl.dump(activity) : window;
    }

    private boolean left(Activity expected) {
        AtomicReference<Boolean> left = new AtomicReference<>(false);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            boolean other = false;
            boolean self = false;
            for (Activity resumed : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
                if (resumed == expected) self = true;
                else other = true;
            }
            left.set(other && !self);
        });
        return Boolean.TRUE.equals(left.get());
    }

    private boolean idleWithin(long ms) {
        AtomicReference<Boolean> done = new AtomicReference<>(false);
        Thread waiter = new Thread(() -> {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            done.set(true);
        }, "crawl-idle");
        waiter.start();
        try { waiter.join(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return Boolean.TRUE.equals(done.get());
    }

    private boolean skip(String key) {
        return key.equals("Live") || key.equals("Sources") || key.equals("Find")
                || key.equals("Map") || key.equals("Sessions") || key.equals("Mesh")
                || key.equals("Settings") || key.startsWith("Run ")
                || key.equals("Full wizard") || key.equals("Allow DND access")
                || key.equals("Verify with camera") || key.equals("Upload");
    }
}
