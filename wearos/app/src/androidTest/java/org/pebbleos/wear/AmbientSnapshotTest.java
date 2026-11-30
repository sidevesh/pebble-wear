package org.pebbleos.wear;

import android.content.*;
import android.os.SystemClock;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.Before;
import org.junit.After;
import org.junit.runner.RunWith;
import java.io.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class AmbientSnapshotTest {
    private SharedPreferences runtime;
    private Boolean previousKeepRunning;

    @Before public void enableContinuousMode() {
        runtime = InstrumentationRegistry.getInstrumentation().getTargetContext().getSharedPreferences("runtime", 0);
        previousKeepRunning = runtime.contains("keepRunning") ? runtime.getBoolean("keepRunning", false) : null;
        runtime.edit().putBoolean("keepRunning", true).commit();
    }

    @After public void restoreExecutionMode() {
        var update = runtime.edit();
        if (previousKeepRunning == null) update.remove("keepRunning");
        else update.putBoolean("keepRunning", previousKeepRunning);
        update.commit();
    }

    @Test public void dimPebbleSnapshotKeepsSessionExecuting() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        Context target = instrumentation.getTargetContext();
        shell("input keyevent KEYCODE_WAKEUP");
        instrumentation.startActivitySync(new Intent(target, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        long deadline = SystemClock.elapsedRealtime()+45000;
        while (!RuntimeBridge.INSTANCE.nativeReady() && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(50);
        assertTrue("Firmware did not finish booting",RuntimeBridge.INSTANCE.nativeReady());
        try (var stream = instrumentation.getContext().getAssets().open("alloy.pbw")) {
            assertTrue(RuntimeBridge.INSTANCE.nativeInstall(stream.readAllBytes()));
        }
        SystemClock.sleep(4000);
        shell("input keyevent KEYCODE_WAKEUP");
        SystemClock.sleep(500);
        var prefs = target.getSharedPreferences("runtime", 0);
        prefs.edit().putBoolean("faceAmbient", false).putString("renderMode","saver").commit();
        boolean exempt = target.getSystemService(android.os.PowerManager.class).isIgnoringBatteryOptimizations(target.getPackageName());
        if (!exempt) shell("dumpsys deviceidle whitelist +" + target.getPackageName());
        try {
            shell("input keyevent KEYCODE_SLEEP");
            SystemClock.sleep(2000);
            assertTrue("Ongoing session was lost", RuntimeBridge.INSTANCE.continuous());
            assertFalse("Ambient froze the ongoing guest session", RuntimeBridge.INSTANCE.nativeIsParked());
            String diagnostics=RuntimeBridge.INSTANCE.diagnostics();
            assertFalse("App event fence never completed: "+diagnostics,diagnostics.contains("ambientCompleted=0,"));
            var screenshot = instrumentation.getUiAutomation().takeScreenshot();
            int dim = 0;
            for (int y = 0; y < screenshot.getHeight(); y++) for (int x = 0; x < screenshot.getWidth(); x++) {
                int p = screenshot.getPixel(x, y), r = android.graphics.Color.red(p),
                    g = android.graphics.Color.green(p), b = android.graphics.Color.blue(p);
                if (b > 0 && b < 64 && b >= r && b >= g) dim++;
            }
            try (var out = target.openFileOutput("snapshot-test.png", Context.MODE_PRIVATE)) {
                screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
            }
            screenshot.recycle();
            assertTrue("Ambient did not retain the dim Pebble image", dim > 5000);

        } finally {
            if (!exempt) shell("dumpsys deviceidle whitelist -" + target.getPackageName());
            prefs.edit().putString("renderMode","balanced").commit();
            shell("input keyevent KEYCODE_WAKEUP");
            SystemClock.sleep(500);
        }
    }
    private static void shell(String command) throws IOException {
        try (var descriptor = InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand(command);
             var stream = new FileInputStream(descriptor.getFileDescriptor())) { stream.readAllBytes(); }
    }
}
