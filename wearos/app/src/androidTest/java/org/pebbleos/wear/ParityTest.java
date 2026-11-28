package org.pebbleos.wear;

import android.content.*;
import android.os.SystemClock;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.*;
import java.time.*;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class ParityTest {
    @Test public void interruptedTransferResumesAndRejectsChangedContent() throws Exception {
        var context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        byte[] bytes=new byte[100000];new Random(42).nextBytes(bytes);
        String sha=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        String id=UUID.randomUUID().toString();
        PartialTransfer partial=new PartialTransfer(context,id,sha,bytes.length);
        try {
            try { partial.receive(new ByteArrayInputStream(Arrays.copyOf(bytes,23000)));fail("Accepted truncated PBW"); }
            catch(EOFException expected) {}
            assertEquals(23000,partial.offset());
            partial=new PartialTransfer(context,id,sha,bytes.length);
            try { new PartialTransfer(context,id,"a".repeat(64),bytes.length);fail("Accepted changed transfer identity"); }
            catch(IOException expected) {}
            partial.receive(new ByteArrayInputStream(Arrays.copyOfRange(bytes,23000,bytes.length)));
            assertArrayEquals(bytes,partial.verified());
        } finally { partial.discard(); }
    }
    @Test public void importedWorkoutsAndHeartBackfillPreserveLocalPriority() {
        var context=InstrumentationRegistry.getInstrumentation().getTargetContext();String name="parity-health.db";context.deleteDatabase(name);
        try(HealthStore store=new HealthStore(context,name)) {
            long now=Instant.now().getEpochSecond(),minute=now/60*60-120;
            var days=new ArrayList<String>();for(int i=0;i<30;i++)days.add(LocalDate.now().minusDays(i).toString());
            long[] values=new long[300],times=new long[300];Arrays.fill(values,-1);Arrays.fill(times,now);values[0]=999;
            store.put(0,123,Instant.now(),"health-services");store.putHeartMinute(80,Instant.ofEpochSecond(minute));
            store.replacePhone("source",days,values,times,new long[0],System.currentTimeMillis(),ZoneId.systemDefault().getId(),new long[]{now-1800,now-1200,5},new long[]{minute,60,minute+60,70});
            assertEquals(123,store.snapshot()[0][0]);assertArrayEquals(new long[]{minute,80,minute+60,70},store.heartSnapshot());
            assertEquals(3,store.workoutSnapshot().length);
            store.clearWear();assertArrayEquals(new long[]{minute,60,minute+60,70},store.heartSnapshot());
            long revoked=System.currentTimeMillis()+10;store.clearPhoneAt(revoked);
            store.replacePhone("old",days,values,times,new long[0],revoked-1,ZoneId.systemDefault().getId(),new long[]{now-1800,now-1200,5},new long[]{minute,60});
            assertNull(store.workoutSnapshot());assertEquals(0,store.heartSnapshot().length);
        }finally{context.deleteDatabase(name);}
    }
    @Test public void workerTimerCatchesUpOnceAfterParking() throws Exception {
        var instrumentation=InstrumentationRegistry.getInstrumentation();var context=instrumentation.getTargetContext();
        instrumentation.startActivitySync(new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        long ready=SystemClock.elapsedRealtime()+15000;
        while(!RuntimeBridge.INSTANCE.nativeReady() && SystemClock.elapsedRealtime()<ready)SystemClock.sleep(50);
        instrumentation.runOnMainSync(()->RuntimeBridge.INSTANCE.active(true));
        RuntimeBridge.INSTANCE.stopWorker();
        long stopped=SystemClock.elapsedRealtime()+6000;
        while(context.getSharedPreferences("runtime",0).getInt("worker",-1)>0 && SystemClock.elapsedRealtime()<stopped)SystemClock.sleep(50);
        SystemClock.sleep(300);
        try(InputStream in=instrumentation.getContext().getAssets().open("worker.pbw")) {
            assertTrue(RuntimeBridge.INSTANCE.installAsync(in.readAllBytes()).get(15,java.util.concurrent.TimeUnit.SECONDS));
        }
        SystemClock.sleep(1000);
        String before=logs();assertTrue(before,before.contains("WEAR_WORKER_STARTED"));
        int starts=before.split("WEAR_WORKER_STARTED",-1).length-1;
        try(InputStream in=instrumentation.getContext().getAssets().open("worker-upgrade.pbw")) {
            assertTrue("Running-worker upgrade failed",RuntimeBridge.INSTANCE.installAsync(in.readAllBytes()).get(15,java.util.concurrent.TimeUnit.SECONDS));
        }
        SystemClock.sleep(1000);
        before=logs();assertEquals("Upgrade did not replace the old worker",starts+1,before.split("WEAR_WORKER_STARTED",-1).length-1);
        try(InputStream in=instrumentation.getContext().getAssets().open("worker-upgrade.pbw")) {
            assertTrue("Replayed import failed",RuntimeBridge.INSTANCE.installAsync(in.readAllBytes()).get(15,java.util.concurrent.TimeUnit.SECONDS));
        }
        SystemClock.sleep(300);
        assertEquals("Replayed import restarted the running worker",starts+1,logs().split("WEAR_WORKER_STARTED",-1).length-1);
        int count=occurrences(before);
        instrumentation.runOnMainSync(()-> { GuestSessionService.pause(context); RuntimeBridge.INSTANCE.active(false); RuntimeBridge.INSTANCE.captureAmbient(); });
        SystemClock.sleep(1000);assertTrue(RuntimeBridge.INSTANCE.nativeIsParked());
        assertTrue("Ambient capture stopped the background worker",context.getSharedPreferences("runtime",0).getInt("worker",-1)>0);
        assertTrue(RuntimeBridge.INSTANCE.diagnostics(),context.getSharedPreferences("background",0).getLong("deadline",0)>0);
        SystemClock.sleep(6000);assertEquals(count,occurrences(logs()));
        long deadline=context.getSharedPreferences("background",0).getLong("deadline",0);
        BackgroundJobs job=androidx.work.testing.TestWorkerBuilder.from(context,BackgroundJobs.class,Runnable::run)
            .setInputData(new androidx.work.Data.Builder().putLong("deadline",deadline).build()).build();
        assertEquals(androidx.work.ListenableWorker.Result.success(),job.doWork());
        SystemClock.sleep(500);assertEquals("Worker missed wall-clock deadline or replayed a burst",count+1,occurrences(logs()));
        assertTrue("Background job retained its wake lease",RuntimeBridge.INSTANCE.nativeIsParked());
        assertTrue("Next worker deadline was lost",context.getSharedPreferences("background",0).getLong("deadline",0)>0);
        instrumentation.runOnMainSync(()->RuntimeBridge.INSTANCE.active(true));
        assertTrue(context.getSharedPreferences("runtime",0).getInt("worker",-1)>0);
        context.getSharedPreferences("recovery",0).edit().clear().commit();
        int previous=RuntimeBridge.INSTANCE.firmwarePid();RuntimeBridge.INSTANCE.crashForTest();
        long recovered=SystemClock.elapsedRealtime()+15000;
        while(SystemClock.elapsedRealtime()<recovered && (!RuntimeBridge.INSTANCE.nativeReady() || RuntimeBridge.INSTANCE.firmwarePid()==previous)) SystemClock.sleep(50);
        assertTrue("Worker engine did not recover",RuntimeBridge.INSTANCE.nativeReady());
        assertNotEquals(previous,RuntimeBridge.INSTANCE.firmwarePid());
        SystemClock.sleep(1000);assertTrue("Worker did not restore after engine death",logs().contains("WEAR_WORKER_STARTED"));
        long appRestored=SystemClock.elapsedRealtime()+10000;
        while(!logs().contains("WEAR_WORKER_LAUNCH") && SystemClock.elapsedRealtime()<appRestored)SystemClock.sleep(50);
        assertTrue("Worker's foreground app was not restored",logs().contains("WEAR_WORKER_LAUNCH"));
        RuntimeBridge.INSTANCE.key(2,true);SystemClock.sleep(80);RuntimeBridge.INSTANCE.key(2,false);SystemClock.sleep(1000);
        instrumentation.runOnMainSync(()-> { GuestSessionService.pause(context); RuntimeBridge.INSTANCE.active(false); });
        SystemClock.sleep(300);assertEquals(0,context.getSharedPreferences("background",0).getLong("deadline",0));
        instrumentation.runOnMainSync(()->RuntimeBridge.INSTANCE.active(true));
    }
    @Test public void malformedZipOffsetsFailWithoutKillingFirmware() throws Exception {
        var instrumentation=InstrumentationRegistry.getInstrumentation();var context=instrumentation.getTargetContext();
        instrumentation.startActivitySync(new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        long ready=SystemClock.elapsedRealtime()+15000;
        while(!RuntimeBridge.INSTANCE.nativeReady()&&SystemClock.elapsedRealtime()<ready)SystemClock.sleep(50);
        byte[] archive;try(InputStream in=instrumentation.getContext().getAssets().open("native.pbw")){archive=in.readAllBytes();}
        int central=-1,end=-1;
        for(int i=0;i+4<=archive.length;i++) {
            if(archive[i]=='P'&&archive[i+1]=='K'&&archive[i+2]==1&&archive[i+3]==2&&i+46<archive.length) {
                int length=(archive[i+28]&255)|((archive[i+29]&255)<<8);
                if(i+46+length<=archive.length && new String(archive,i+46,length,java.nio.charset.StandardCharsets.UTF_8).equals("gabbro/pebble-app.bin"))central=i;
            }
            if(archive[i]=='P'&&archive[i+1]=='K'&&archive[i+2]==5&&archive[i+3]==6)end=i;
        }
        assertTrue(central>=0&&end>=0);int pid=RuntimeBridge.INSTANCE.firmwarePid();
        for(int offset:new int[]{end+16,central+42,central+20,central+24}) {
            byte[] invalid=archive.clone();java.util.Arrays.fill(invalid,offset,offset+4,(byte)0xff);
            assertFalse("Malformed ZIP accepted at offset "+offset,RuntimeBridge.INSTANCE.installAsync(invalid).get(15,java.util.concurrent.TimeUnit.SECONDS));
            assertEquals("Malformed ZIP killed firmware",pid,RuntimeBridge.INSTANCE.firmwarePid());
        }
    }
    private static int occurrences(String text){return text.split("WEAR_WORKER_TIMER",-1).length-1;}
    private static String logs()throws Exception {
        var instrumentation=InstrumentationRegistry.getInstrumentation();
        try(var descriptor=instrumentation.getUiAutomation().executeShellCommand("logcat -d --pid="+RuntimeBridge.INSTANCE.firmwarePid()+" -s PebbleFirmware");var stream=new FileInputStream(descriptor.getFileDescriptor())) {
            return new String(stream.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        }
    }
}
