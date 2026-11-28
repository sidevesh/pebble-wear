package org.pebbleos.wear;

import android.content.Intent;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.time.*;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class SubsystemTest {
    @Test public void healthHistoryCorrectionsAndPermissionLossStaySeparate() {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String database="history-test.db"; context.deleteDatabase(database);
        try (HealthStore store = new HealthStore(context,database)) {
            Instant now = Instant.now(); long seconds=now.getEpochSecond(), synced=System.currentTimeMillis();
            var days = new ArrayList<String>(); for (int i=0;i<30;i++) days.add(LocalDate.now().minusDays(i).toString());
            long[] values=new long[300], times=new long[300]; Arrays.fill(values,-1); Arrays.fill(times,seconds); values[4]=3600;
            store.put(0,123,now,"health-services");
            store.putHeartMinute(80,Instant.ofEpochSecond(seconds/60*60-100)); store.putHeartMinute(60,Instant.ofEpochSecond(seconds/60*60-110));
            store.replacePhone("provider",days,values,times,new long[]{seconds-7200,seconds-3600,seconds-6000,seconds-4000},synced,ZoneId.systemDefault().getId());
            assertEquals(2,store.sleepSnapshot().length);
            assertEquals(80,store.heartSnapshot()[1]);
            values[4]=1;
            store.replacePhone("older",days,values,times,null,synced-1,ZoneId.systemDefault().getId());
            assertEquals(3600,store.snapshot()[0][4]);
            store.clearWear();
            assertEquals(-1,store.snapshot()[0][0]); assertEquals(0,store.heartSnapshot().length);
            assertEquals(2,store.sleepSnapshot().length);
            store.clearPhone(); assertNull(store.sleepSnapshot());
        } finally { context.deleteDatabase(database); }
    }
    @Test public void transferAcknowledgementsPersistAndRejectIdReuse() {
        var context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        String id=UUID.randomUUID().toString(), sha="a".repeat(64);
        try (TransferLedger ledger=new TransferLedger(context)) { assertFalse(ledger.completed(id,sha)); ledger.complete(id,sha); }
        try (TransferLedger ledger=new TransferLedger(context)) {
            assertTrue(ledger.completed(id,sha));
            try { ledger.completed(id,"b".repeat(64)); fail("Accepted different data for completed job"); }
            catch (IllegalArgumentException expected) {}
        }
    }
    @Test public void cancelledAlarmDeliveryCannotStartFirmware() {
        var context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        AlarmBridge.schedule(context,9,0);
        new AlarmReceiver().onReceive(context,new Intent("org.pebbleos.wear.DEADLINE").putExtra("kind",9).putExtra("deadline",System.currentTimeMillis()/1000));
        assertEquals(0,context.getSharedPreferences("deadlines",0).getLong("deadline9",0));
    }
    @Test public void userAlarmIsRegisteredAsAndroidAlarmClock() {
        var context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        long deadline=System.currentTimeMillis()/1000+3600;
        try {
            AlarmBridge.schedule(context,10,deadline);
            var alarm=context.getSystemService(android.app.AlarmManager.class).getNextAlarmClock();
            assertNotNull("User alarm must use the alarm-clock path",alarm);
            assertEquals(deadline*1000,alarm.getTriggerTime());
            assertEquals(context.getPackageName(),alarm.getShowIntent().getCreatorPackage());
        }finally{AlarmBridge.schedule(context,10,0);}
    }

}
