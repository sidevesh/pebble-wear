package org.pebbleos.wear;

import android.content.*;
import android.os.SystemClock;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class RecoveryTest {
    @Test public void firmwareCrashDoesNotKillUiAndRestartsSafely() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var context = instrumentation.getTargetContext();
        instrumentation.startActivitySync(new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        long deadline = SystemClock.elapsedRealtime()+15000;
        while (!RuntimeBridge.INSTANCE.nativeReady() && SystemClock.elapsedRealtime()<deadline) SystemClock.sleep(50);
        assertTrue(RuntimeBridge.INSTANCE.nativeReady());
        try (var maps = new java.io.FileInputStream("/proc/self/maps")) {
            assertFalse("Native engine loaded into UI process",new String(maps.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).contains("libpebbleos.so"));
        }
        int ui = android.os.Process.myPid(), previous = RuntimeBridge.INSTANCE.firmwarePid();
        int guest = -1;
        if (BuildConfig.FULL_EMULATION) {
            guest = Integer.parseInt(new String(java.nio.file.Files.readAllBytes(
                    new java.io.File(context.getFilesDir(), "arm-guest-v1/pid").toPath()),
                    java.nio.charset.StandardCharsets.US_ASCII).trim());
        }
        assertTrue(previous > 0 && previous != ui);
        // Repeated deliberate test crashes must not consume the production recovery budget.
        context.getSharedPreferences("recovery",0).edit().clear().commit();
        if (guest > 0) android.system.Os.kill(guest, android.system.OsConstants.SIGSTOP);
        RuntimeBridge.INSTANCE.crashForTest();
        deadline = SystemClock.elapsedRealtime()+15000;
        while (SystemClock.elapsedRealtime()<deadline && (!RuntimeBridge.INSTANCE.nativeReady() || RuntimeBridge.INSTANCE.firmwarePid()==previous)) SystemClock.sleep(50);
        assertEquals(ui,android.os.Process.myPid());
        assertTrue("Firmware did not restart independently",RuntimeBridge.INSTANCE.nativeReady());
        assertNotEquals(previous,RuntimeBridge.INSTANCE.firmwarePid());
        if (guest > 0) {
            boolean alive = true;
            for (int i = 0; i < 100; i++) {
                try { android.system.Os.kill(guest, 0); }
                catch (android.system.ErrnoException e) { if (e.errno == android.system.OsConstants.ESRCH) { alive = false; break; } throw e; }
                SystemClock.sleep(20);
            }
            assertFalse("Firmware crash left an orphan ARM emulator", alive);
        }
        assertTrue(RuntimeBridge.INSTANCE.diagnostics().contains("capture=false"));
    }
}
