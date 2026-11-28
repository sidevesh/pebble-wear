package org.pebbleos.wear;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.WindowManager;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.ArrayList;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.assertTrue;

/** Measures on-screen button input to changed guest images delivered to Android. */
public final class MenuLatencyTest {
    @Test public void measureMenuNavigation() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var context = instrumentation.getTargetContext();
        long started = SystemClock.elapsedRealtime();
        var activity = (MainActivity) instrumentation.startActivitySync(
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        instrumentation.runOnMainSync(() -> activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
        try {
            RuntimeBridge bridge = RuntimeBridge.INSTANCE;
            long limit = SystemClock.elapsedRealtime() + 60000;
            while (!bridge.nativeReady() && SystemClock.elapsedRealtime() < limit) SystemClock.sleep(50);
            assertTrue(bridge.diagnostics(), bridge.nativeReady());
            long readyMs = SystemClock.elapsedRealtime() - started;
            Bitmap frame = Bitmap.createBitmap(260, 260, Bitmap.Config.ARGB_8888);
            // Leave any restored watchapp before opening the Pebble launcher.
            key(0);
            SystemClock.sleep(750);
            key(2);
            SystemClock.sleep(1800);
            ArrayList<Long> fromPress = new ArrayList<>();
            ArrayList<Long> fromRelease = new ArrayList<>();
            ArrayList<Integer> frames = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                long generation = bridge.copyFrame(frame, -1);
                int previous = signature(frame);
                float y = i % 2 == 0 ? .80f : .23f;
                long pressed = SystemClock.uptimeMillis();
                tap(activity, instrumentation, MotionEvent.ACTION_DOWN, pressed, y);
                long released = 0;
                long first = 0;
                int changedImages = 0;
                while (SystemClock.uptimeMillis() - pressed < 450) {
                    long now = SystemClock.uptimeMillis();
                    if (released == 0 && now - pressed >= 70) {
                        released = now;
                        tap(activity, instrumentation, MotionEvent.ACTION_UP, pressed, y);
                    }
                    long next = bridge.copyFrame(frame, generation);
                    if (next != generation) {
                        int image = signature(frame);
                        if (image != previous) {
                            if (first == 0) first = SystemClock.uptimeMillis();
                            changedImages++;
                            previous = image;
                        }
                    }
                    generation = next;
                    SystemClock.sleep(4);
                }
                if (released == 0) tap(activity, instrumentation, MotionEvent.ACTION_UP, pressed, y);
                if (first != 0) {
                    fromPress.add(first - pressed);
                    if (released != 0) fromRelease.add(first - released);
                }
                frames.add(changedImages);
                SystemClock.sleep(130);
            }
            frame.recycle();
            Collections.sort(fromPress);
            Collections.sort(fromRelease);
            android.util.Log.i("PebbleMenuLatency", (BuildConfig.FULL_EMULATION ? "QEMU" : "native")
                    + " coldReadyMs=" + readyMs + " pressMs=" + fromPress + " releaseMs=" + fromRelease
                    + " changedImages=" + frames + " responded=" + fromPress.size() + "/8");
            assertTrue("Menu did not visibly respond in enough trials: " + fromPress, fromPress.size() >= 6);
        } finally {
            instrumentation.runOnMainSync(() -> activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
        }
    }

    private static void tap(MainActivity activity, android.app.Instrumentation instrumentation,
                            int action, long pressed, float y) {
        instrumentation.runOnMainSync(() -> {
            var view = activity.findViewById(android.R.id.content);
            MotionEvent event = MotionEvent.obtain(pressed, SystemClock.uptimeMillis(), action,
                    view.getWidth() * .84f, view.getHeight() * y, 0);
            try { activity.dispatchTouchEvent(event); }
            finally { event.recycle(); }
        });
    }

    private static void key(int key) {
        RuntimeBridge.INSTANCE.key(key, true);
        SystemClock.sleep(70);
        RuntimeBridge.INSTANCE.key(key, false);
    }

    private static int signature(Bitmap frame) {
        int hash = 1;
        for (int y = 64; y < 232; y += 7)
            for (int x = 36; x < 224; x += 7) hash = 31 * hash + frame.getPixel(x, y);
        return hash;
    }
}
