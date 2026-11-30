package org.pebbleos.wear;

import android.app.NotificationManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.os.SystemClock;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.wear.ongoing.OngoingActivity;
import org.junit.Test;
import org.junit.Before;
import org.junit.After;
import java.io.*;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public final class ContinuousSessionTest {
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

    @Test public void pauseRemovesTheOngoingDisplaySession() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var target = instrumentation.getTargetContext();
        assumeTrue(target.getSystemService(NotificationManager.class).areNotificationsEnabled());
        shell("input keyevent KEYCODE_WAKEUP");
        var activity = instrumentation.startActivitySync(new Intent(target, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            OngoingActivity session = null;
            long deadline = SystemClock.elapsedRealtime() + 10000;
            while (session == null && SystemClock.elapsedRealtime() < deadline) {
                session = OngoingActivity.recoverOngoingActivity(target, GuestSessionService.NOTIFICATION);
                if (session == null) SystemClock.sleep(50);
            }
            assertNotNull("Pebble did not publish the ongoing display session", session);
            assertNotNull("The display session has no return action", session.getTouchIntent());
        } finally {
            instrumentation.runOnMainSync(() -> {
                GuestSessionService.pause(target);
                activity.finish();
            });
        }
        long deadline = SystemClock.elapsedRealtime() + 5000;
        while (OngoingActivity.recoverOngoingActivity(target, GuestSessionService.NOTIFICATION) != null
                && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50);
        assertNull("Pause left the ongoing display session on the watch",
                OngoingActivity.recoverOngoingActivity(target, GuestSessionService.NOTIFICATION));
    }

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
