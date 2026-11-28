package org.pebbleos.wear;

import android.content.Intent;
import android.os.PowerManager;
import android.os.SystemClock;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import java.io.*;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public final class ContinuousSessionTest {
    @Test public void appTimersAndClockTicksExecuteHiddenDuringDoze() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var target = instrumentation.getTargetContext();
        String packageName = target.getPackageName();
        boolean exempt = target.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(packageName);
        shell("input keyevent KEYCODE_WAKEUP");
        instrumentation.startActivitySync(new Intent(target, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        long until = SystemClock.elapsedRealtime() + 15000;
        while ((!RuntimeBridge.INSTANCE.nativeReady() || !RuntimeBridge.INSTANCE.continuous()) && SystemClock.elapsedRealtime() < until) SystemClock.sleep(50);
        assertTrue("Session foreground service did not start", RuntimeBridge.INSTANCE.continuous());
        assertTrue("Guest did not boot", RuntimeBridge.INSTANCE.nativeReady());
        try {
            if (!exempt) shell("dumpsys deviceidle whitelist +" + packageName);
            assertTrue("Test exemption was not granted", target.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(packageName));
            RuntimeBridge.INSTANCE.stopWorker();
            shell("logcat -c");
            try (var input = instrumentation.getContext().getAssets().open("timer.pbw")) {
                assertTrue(RuntimeBridge.INSTANCE.installAsync(input.readAllBytes()).get(15, TimeUnit.SECONDS));
            }
            shell("input keyevent KEYCODE_HOME");
            shell("input keyevent KEYCODE_SLEEP");
            instrumentation.runOnMainSync(() -> RuntimeBridge.INSTANCE.active(false));
            String idle = shell("dumpsys deviceidle force-idle");
            assertTrue("Cannot force test Doze: " + idle, idle.contains("Now forced"));
            assertEquals("Test device did not enter deep idle", "IDLE", shell("dumpsys deviceidle get deep").trim());
            // No UI resume, ambient capture or explicit event lease should be needed.
            SystemClock.sleep(9500);
            assertFalse("Screen-off parked the guest", RuntimeBridge.INSTANCE.nativeIsParked());
            String log = shell("logcat -d --pid=" + RuntimeBridge.INSTANCE.firmwarePid() + " -v brief");
            assertTrue("One-shot callback did not execute while hidden\n" + log, log.contains("WEAR_APP_TIMER_FIRED"));
            assertTrue("Repeated app callbacks were skipped\n" + log, log.contains("WEAR_TIMER_CALLBACK n=8"));
            assertTrue("Clock ticks stopped\n" + log, log.contains("WEAR_CLOCK_TICK n=8"));
            assertTrue("Execution wake lock missing", sessionWakeHeld());
            instrumentation.runOnMainSync(() -> GuestSessionService.pause(target));
            until = SystemClock.elapsedRealtime() + 15000;
            while (!RuntimeBridge.INSTANCE.nativeIsParked() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(50);
            assertFalse(RuntimeBridge.INSTANCE.continuous());
            assertTrue("Pause did not park the guest", RuntimeBridge.INSTANCE.nativeIsParked());
            assertFalse("Pause leaked the session wake lock", sessionWakeHeld());
        } finally {
            shell("dumpsys deviceidle unforce");
            if (!exempt) shell("dumpsys deviceidle whitelist -" + packageName);
            instrumentation.runOnMainSync(() -> GuestSessionService.pause(target));
            shell("input keyevent KEYCODE_WAKEUP");
        }
    }
    private static boolean sessionWakeHeld() throws IOException {
        String power = shell("dumpsys power");
        int start = power.indexOf("Wake Locks:"), end = power.indexOf("Suspend Blockers:", start);
        assertTrue("Cannot identify active wake locks", start >= 0 && end > start);
        return power.substring(start, end).contains("Pebble:guestSession");
    }
    private static String shell(String command) throws IOException {
        try (var file = InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand(command);
             var input = new FileInputStream(file.getFileDescriptor())) {
            return new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }
}
