package org.pebbleos.wear;

import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.InputStream;
import java.io.FileInputStream;
import java.time.Instant;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class RuntimeTest {
    @Test public void installArmAndAlloy() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        Context target = instrumentation.getTargetContext();
        instrumentation.startActivitySync(new Intent(target, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        SystemClock.sleep(4000);
        HostServices.changed();
        SystemClock.sleep(500);
        long[] values = new long[300], times = new long[300];
        java.util.Arrays.fill(values, -1);
        values[0] = 1234;
        long now=Instant.now().getEpochSecond(), base=(now/60)*60-300;
        long hour = (now / 3600) * 3600;
        RuntimeBridge.INSTANCE.nativeStepHistory(new long[]{(hour-10800)*1000,(hour-7200)*1000,321,
                (hour-7200)*1000,(hour-3600)*1000,321,(hour-3600)*1000,hour*1000,321});
        RuntimeBridge.INSTANCE.nativeHeartHistory(new long[]{base,80,base+60,80,base+120,80,base+180,80,base+240,80});
        RuntimeBridge.INSTANCE.nativeSleep(new long[]{now-7200,now-3600});
        RuntimeBridge.INSTANCE.nativeWorkouts(new long[]{now-1800,now-1200,5,now-1000,now-600,6});
        RuntimeBridge.INSTANCE.nativeSnapshot(new int[]{37, 0, 0, 3800, 25000}, values, times, 19800, true);
        for (String name : new String[]{"native.pbw", "alloy.pbw"}) {
            try (InputStream stream = instrumentation.getContext().getAssets().open(name)) {
                assertTrue("Installer rejected " + name,
                        RuntimeBridge.INSTANCE.nativeInstall(stream.readAllBytes()));
            }
            SystemClock.sleep(5000);
            assertFalse("Runtime unexpectedly parked", RuntimeBridge.INSTANCE.nativeIsParked());
            String logs;
            try (var descriptor = instrumentation.getUiAutomation().executeShellCommand(
                    "logcat -d --pid=" + RuntimeBridge.INSTANCE.firmwarePid() + " -s PebbleFirmware");
                 var stream = new FileInputStream(descriptor.getFileDescriptor())) {
                logs = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            assertTrue("App did not execute: " + name + "\n" + logs,
                    logs.contains(name.startsWith("native") ? "WEAR_ARM_OK" : "WEAR_XS_OK"));
            if (name.startsWith("native")) {
                assertTrue("Pebble app did not receive host data\n" + logs,
                    logs.contains("WEAR_BRIDGE battery=37 steps=1234"));
                assertTrue("Measured history did not reach ARM SDK APIs\n"+logs,logs.contains("WEAR_HISTORY bpm=80 sleep=1"));
                assertTrue("Measured workouts did not reach ARM SDK APIs\n"+logs,logs.contains("WEAR_WORKOUTS walk=1 run=1"));
                assertTrue("Protected step interval query failed\n"+logs,logs.contains("WEAR_STEPS_RANGE sum=321 available=1"));
                assertTrue("Grant precise alarm access before integration tests",
                    target.getSystemService(android.app.AlarmManager.class).canScheduleExactAlarms());
                RuntimeBridge.INSTANCE.key(2, true); SystemClock.sleep(100); RuntimeBridge.INSTANCE.key(2, false);
                SystemClock.sleep(500);
                instrumentation.runOnMainSync(() -> { GuestSessionService.pause(target); RuntimeBridge.INSTANCE.active(false); });
                SystemClock.sleep(1000);
                assertTrue("Firmware did not park", RuntimeBridge.INSTANCE.nativeIsParked());
                SystemClock.sleep(17000);
                assertFalse("Pebble wakeup did not receive an Android wake lease", RuntimeBridge.INSTANCE.nativeIsParked());
                try (var descriptor = instrumentation.getUiAutomation().executeShellCommand(
                        "logcat -d --pid=" + RuntimeBridge.INSTANCE.firmwarePid() + " -s PebbleFirmware");
                     var stream = new FileInputStream(descriptor.getFileDescriptor())) {
                    String wakeLogs = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                    assertTrue("Scheduled Pebble wakeup did not reach its ARM callback\n" + wakeLogs,
                        wakeLogs.contains("WEAR_WAKEUP_OK reason=42"));
                }
                try (var descriptor = instrumentation.getUiAutomation().executeShellCommand("input keyevent KEYCODE_WAKEUP");
                     var stream = new FileInputStream(descriptor.getFileDescriptor())) { stream.readAllBytes(); }
                try (var descriptor = instrumentation.getUiAutomation().executeShellCommand(
                        "am start -W -n org.pebbleos.wear/.MainActivity");
                     var stream = new FileInputStream(descriptor.getFileDescriptor())) { stream.readAllBytes(); }
                SystemClock.sleep(500);
                instrumentation.runOnMainSync(() -> RuntimeBridge.INSTANCE.active(true));
            } else {
                assertTrue("ARM FFI did not execute\n" + logs, logs.contains("WEAR_FFI_OK"));
                assertTrue("Standard JS features unavailable\n"+logs,logs.contains("WEAR_LANGUAGE_OK"));
                var screenshot = instrumentation.getUiAutomation().takeScreenshot();
                int blue = 0;
                for (int y = 0; y < screenshot.getHeight(); y++) {
                    for (int x = 0; x < screenshot.getWidth(); x++) {
                        int pixel = screenshot.getPixel(x, y);
                        if (android.graphics.Color.blue(pixel) > 200 &&
                                android.graphics.Color.red(pixel) < 50) blue++;
                    }
                }
                try (var stream = target.openFileOutput("alloy-test.png", Context.MODE_PRIVATE)) {
                    screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream);
                }
                screenshot.recycle();
                assertTrue("XS logged but did not render its blue Piu interface (blue pixels=" + blue + ")", blue > 1000);
            }
        }
        // Verify the same byte framing used by the unmodified mobile app reaches real firmware.
        try (var socket = new java.net.Socket("127.0.0.1", org.pebbleos.bridge.Wire.PORT)) {
            socket.setSoTimeout(5000);
            var output = socket.getOutputStream();
            new org.pebbleos.bridge.Wire.Frame(3, new byte[]{1}).write(output);
            SystemClock.sleep(300);
            new org.pebbleos.bridge.Wire.Frame(1, new byte[]{0, 5, 7, (byte)0xd1, 0, 1, 2, 3, 4}).write(output);
            boolean pong = false;
            long end = SystemClock.elapsedRealtime() + 5000;
            while (!pong && SystemClock.elapsedRealtime() < end) {
                var frame = org.pebbleos.bridge.Wire.read(socket.getInputStream());
                if (frame == null) break;
                byte[] payload = frame.payload();
                pong = frame.protocol() == 1 && payload.length >= 9 && payload[2] == 7 &&
                    payload[3] == (byte)0xd1 && payload[4] == 1 && payload[8] == 4;
            }
            assertTrue("Pebble protocol ping did not return its cookie", pong);
            new org.pebbleos.bridge.Wire.Frame(3, new byte[]{0}).write(output);
        }
        try (InputStream stream = instrumentation.getContext().getAssets().open("runaway.pbw")) {
            assertTrue(RuntimeBridge.INSTANCE.nativeInstall(stream.readAllBytes()));
        }
        SystemClock.sleep(4000);
        try (var descriptor = instrumentation.getUiAutomation().executeShellCommand(
                "logcat -d --pid=" + RuntimeBridge.INSTANCE.firmwarePid() + " -s PebbleFirmware");
             var stream = new FileInputStream(descriptor.getFileDescriptor())) {
            String logs = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertTrue("Runaway JavaScript did not abort safely\n" + logs,
                logs.contains("WEAR_RUNAWAY_START") && logs.contains("fxAbort too much computation"));
        }
        // Never leave the synthetic observation installed after the test.
        HostServices.changed();
    }
}
