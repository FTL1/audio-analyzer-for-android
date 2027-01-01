package org.woheller69.audio_analyzer_for_android;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.test.platform.app.InstrumentationRegistry;

import java.util.ArrayList;
import java.util.List;

final class UiCrawl {
    private UiCrawl() {}

    static void idle() {
        final java.util.concurrent.atomic.AtomicBoolean done = new java.util.concurrent.atomic.AtomicBoolean();
        Thread waiter = new Thread(() -> {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            done.set(true);
        }, "wait-idle");
        waiter.start();
        try { waiter.join(3000); } catch (InterruptedException ignored) {}
        if (!done.get()) throw new AssertionError("Main looper did not go idle");
    }

    static List<View> clickables(Activity activity) {
        List<View> out = new ArrayList<>();
        walk(activity.getWindow().getDecorView(), out);
        return out;
    }

    static String windowDump() {
        android.view.accessibility.AccessibilityNodeInfo root =
                InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();
        StringBuilder sb = new StringBuilder();
        dumpNode(root, sb);
        return sb.toString();
    }

    static String dump(Activity activity) {
        StringBuilder sb = new StringBuilder();
        dumpWalk(activity.getWindow().getDecorView(), sb);
        return sb.toString();
    }

    static String label(View v) {
        CharSequence d = v.getContentDescription();
        if (d != null && d.length() > 0) return d.toString();
        if (v instanceof TextView) {
            CharSequence t = ((TextView) v).getText();
            return t == null ? "" : t.toString();
        }
        return v.getClass().getSimpleName();
    }

    static void click(View v) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(v::performClick);
        idle();
    }

    private static void walk(View v, List<View> out) {
        if (v.getVisibility() != View.VISIBLE) return;
        if (v.isClickable() && v.isEnabled() && (v instanceof Button || v.isClickable())) {
            if (v instanceof Button || (v.getContentDescription() != null
                    && v.getContentDescription().toString().startsWith("Run "))) {
                out.add(v);
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), out);
        }
    }

    private static void dumpNode(android.view.accessibility.AccessibilityNodeInfo node, StringBuilder sb) {
        if (node == null) return;
        if (node.getText() != null) sb.append(node.getText()).append(';');
        if (node.getContentDescription() != null) sb.append(node.getContentDescription()).append(';');
        for (int i = 0; i < node.getChildCount(); i++) dumpNode(node.getChild(i), sb);
    }

    private static void dumpWalk(View v, StringBuilder sb) {
        if (v instanceof TextView) {
            CharSequence t = ((TextView) v).getText();
            if (t != null) sb.append(t).append(';');
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) dumpWalk(g.getChildAt(i), sb);
        }
    }
}
