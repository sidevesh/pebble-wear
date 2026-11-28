package org.pebbleos.wear;

import android.content.Intent;
import android.os.SystemClock;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import java.io.*;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public final class TimerCatchupTest {
    @Test public void foregroundDeadlineExpiresDuringParkWithoutCallbackStorm() throws Exception {
        var instrumentation=InstrumentationRegistry.getInstrumentation();var target=instrumentation.getTargetContext();
        shell("input keyevent KEYCODE_WAKEUP");
        instrumentation.startActivitySync(new Intent(target,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        long deadline=SystemClock.elapsedRealtime()+15000;
        while(!RuntimeBridge.INSTANCE.nativeReady() && SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(50);
        assertTrue(RuntimeBridge.INSTANCE.nativeReady());RuntimeBridge.INSTANCE.stopWorker();SystemClock.sleep(300);
        deadline=SystemClock.elapsedRealtime()+31000;
        while(RuntimeBridge.INSTANCE.eventLeaseActive() && SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(100);
        assertFalse("Previous test's alarm event lease still active",RuntimeBridge.INSTANCE.eventLeaseActive());
        shell("logcat -c");
        try(var input=instrumentation.getContext().getAssets().open("timer.pbw")) {assertTrue(RuntimeBridge.INSTANCE.installAsync(input.readAllBytes()).get(15,TimeUnit.SECONDS));}
        SystemClock.sleep(350);assertTrue(logs().contains("WEAR_APP_TIMER_STARTED"));
        shell("input keyevent KEYCODE_HOME");
        instrumentation.runOnMainSync(()-> { GuestSessionService.pause(target); RuntimeBridge.INSTANCE.active(false); });
        deadline=SystemClock.elapsedRealtime()+2500;
        while(!RuntimeBridge.INSTANCE.nativeIsParked() && SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(30);
        assertTrue(RuntimeBridge.INSTANCE.nativeIsParked());SystemClock.sleep(8500);
        assertFalse(logs().contains("WEAR_APP_TIMER_FIRED"));
        instrumentation.runOnMainSync(()->RuntimeBridge.INSTANCE.active(true));
        deadline=SystemClock.elapsedRealtime()+1500;
        while(!logs().contains("WEAR_APP_TIMER_FIRED") && SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(40);
        String log=logs();assertTrue("Expired timer retained its pre-sleep delay",log.contains("WEAR_APP_TIMER_FIRED"));
        SystemClock.sleep(250);assertEquals(1,logs().split("WEAR_APP_TIMER_FIRED",-1).length-1);
    }
    private static String logs() throws IOException {return shell("logcat -d --pid="+RuntimeBridge.INSTANCE.firmwarePid()+" -v brief");}
    private static String shell(String command) throws IOException {
        try(var file=InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand(command);var input=new FileInputStream(file.getFileDescriptor())) {return new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}
    }
}
