package org.pebbleos.wear;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.WindowManager;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.ArrayList;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.assertTrue;

/** Measures button release to the first changed guest image delivered to Android. */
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
            ArrayList<Long> samples = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                int button = i % 2 == 0 ? 3 : 1;
                long generation = bridge.copyFrame(frame, -1);
                int before = signature(frame);
                RuntimeBridge.INSTANCE.key(button, true);
                SystemClock.sleep(70);
                long start = SystemClock.elapsedRealtime();
                RuntimeBridge.INSTANCE.key(button, false);
                while (SystemClock.elapsedRealtime() - start < 1800) {
                    long next = bridge.copyFrame(frame, generation);
                    if (next != generation && signature(frame) != before) {
                        samples.add(SystemClock.elapsedRealtime() - start);
                        break;
                    }
                    generation = next;
                    SystemClock.sleep(5);
                }
                SystemClock.sleep(380);
            }
            frame.recycle();
            Collections.sort(samples);
            android.util.Log.i("PebbleMenuLatency", (BuildConfig.FULL_EMULATION ? "QEMU" : "native")
                    + " coldReadyMs=" + readyMs + " responseMs=" + samples + " responded=" + samples.size() + "/8");
            assertTrue("Menu did not visibly respond in enough trials: " + samples, samples.size() >= 6);
        } finally {
            instrumentation.runOnMainSync(() -> activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
        }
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
