package org.pebbleos.wear;

import android.content.Intent;
import android.os.SystemClock;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public final class EmulationProcessTest {
    private static String[] stat(int pid) throws Exception {
        String text = new String(Files.readAllBytes(new File("/proc/" + pid + "/stat").toPath()), StandardCharsets.US_ASCII);
        return text.substring(text.lastIndexOf(") ") + 2).split(" ");
    }
    private static long ticks(String[] stat) { return Long.parseLong(stat[11]) + Long.parseLong(stat[12]); }
    @Test public void parkedChildConsumesNoCpuAndResumesWithoutReboot() throws Exception {
        assumeTrue(BuildConfig.FULL_EMULATION);
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var target = instrumentation.getTargetContext();
        instrumentation.startActivitySync(new Intent(target, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        long deadline = SystemClock.elapsedRealtime() + 15000;
        while (!RuntimeBridge.INSTANCE.nativeReady() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50);
        assertTrue("ARM guest did not boot", RuntimeBridge.INSTANCE.nativeReady());
        File pidfile = new File(target.getFilesDir(), "arm-guest-v1/pid");
        int pid = Integer.parseInt(new String(Files.readAllBytes(pidfile.toPath()), StandardCharsets.US_ASCII).trim());
        try {
            instrumentation.runOnMainSync(() -> { GuestSessionService.pause(target); RuntimeBridge.INSTANCE.active(false); });
            deadline = SystemClock.elapsedRealtime() + 5000;
            while (!RuntimeBridge.INSTANCE.nativeIsParked() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(20);
            assertTrue("Guest did not park", RuntimeBridge.INSTANCE.nativeIsParked());
            String[] before = stat(pid);
            assertEquals("QEMU host threads were not stopped", "T", before[0]);
            long minute = System.currentTimeMillis() / 60000;
            SystemClock.sleep(500);
            String[] after = stat(pid);
            if (minute == System.currentTimeMillis() / 60000) {
                assertEquals("Parked guest consumed CPU", ticks(before), ticks(after));
                assertEquals("Guest unexpectedly resumed", "T", after[0]);
            }
            instrumentation.runOnMainSync(() -> RuntimeBridge.INSTANCE.active(true));
            deadline = SystemClock.elapsedRealtime() + 5000;
            while (RuntimeBridge.INSTANCE.nativeIsParked() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(20);
            assertFalse("Guest did not resume", RuntimeBridge.INSTANCE.nativeIsParked());
            assertEquals("Resume rebooted the guest", pid,
                    Integer.parseInt(new String(Files.readAllBytes(pidfile.toPath()), StandardCharsets.US_ASCII).trim()));
        } finally { instrumentation.runOnMainSync(() -> RuntimeBridge.INSTANCE.active(true)); }
    }
}
