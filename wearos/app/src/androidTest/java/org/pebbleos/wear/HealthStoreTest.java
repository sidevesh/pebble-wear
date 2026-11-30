package org.pebbleos.wear;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class HealthStoreTest {
    @Test public void phoneCorrectionsReplaceSleepWithoutOverwritingSteps() {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String database = "phone-health-test.db"; context.deleteDatabase(database);
        try (HealthStore store = new HealthStore(context, database)) {
            store.put(0, 321, Instant.now(), "health-services");
            var days = new java.util.ArrayList<String>();
            for (int i = 0; i < 30; i++) days.add(LocalDate.now().minusDays(i).toString());
            long[] values = new long[300], observed = new long[300];
            java.util.Arrays.fill(values, -1); java.util.Arrays.fill(observed, Instant.now().getEpochSecond());
            values[0] = 400; values[4] = 28800; values[2] = 123;
            values[HealthStore.METRICS] = 200;
            store.replacePhone("provider.one", days, values, observed);
            store.replacePhone("provider.one", days, values, observed);
            assertEquals(28800, store.snapshot()[0][4]);
            assertEquals("Wear steps take priority over the same day's imported total", 321, store.snapshot()[0][0]);
            assertEquals("Imported total fills days without Wear steps", 200, store.snapshot()[0][HealthStore.METRICS]);
            values[4] = 27000; store.replacePhone("provider.one", days, values, observed);
            assertEquals(27000, store.snapshot()[0][4]);
            java.util.Arrays.fill(values, -1); store.replacePhone("provider.two", days, values, observed);
            assertEquals(-1, store.snapshot()[0][4]);
            assertEquals(321, store.snapshot()[0][0]);
        } finally { context.deleteDatabase(database); }
    }
    @Test public void dailyTotalsSurviveRestartAndRejectOldBatches() {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String database = "health-test.db";
        context.deleteDatabase(database);
        Instant now = Instant.now();
        Instant today = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant();
        try {
            try (HealthStore store = new HealthStore(context, database)) {
                store.put(0, 100, now, "health-services");
                store.put(0, 100, now, "health-services");
                store.put(0, 40, today.minusSeconds(1), "health-services");
                store.put(0, 80, now.minusSeconds(1), "health-services");
                store.put(7, -1, now, "health-services");
            }
            try (HealthStore reopened = new HealthStore(context, database)) {
                long[][] data = reopened.snapshot();
                assertEquals("Repeated total must not double", 100, data[0][0]);
                assertEquals("Previous day must stay separate", 40, data[0][HealthStore.METRICS]);
                assertEquals("Missing sleep is unknown", -1, data[0][4]);
                assertEquals("Invalid heart rate rejected", -1, data[0][7]);
                reopened.clear();
                assertEquals(-1, reopened.snapshot()[0][0]);
            }
        } finally { context.deleteDatabase(database); }
    }
    @Test public void measuredStepIntervalsSurviveReloadAndRevocation() throws Exception {
        var context=InstrumentationRegistry.getInstrumentation().getTargetContext();String name="step-interval-test.db";context.deleteDatabase(name);
        try(HealthStore store=new HealthStore(context,name)) {
            var days=new java.util.ArrayList<String>();for(int i=0;i<30;i++)days.add(LocalDate.now().minusDays(i).toString());
            long[] values=new long[300],observed=new long[300];java.util.Arrays.fill(values,-1);
            long now=System.currentTimeMillis(),minute=Math.floorDiv(now,60000)*60000;
            long[] steps={minute-180000,minute-120000,8,minute-120000,minute-60000,0};
            store.replacePhone("provider",days,values,observed,null,now,ZoneId.systemDefault().getId(),null,null,steps);
            assertArrayEquals(steps,store.stepSnapshot());
            try {store.replacePhone("provider",days,values,observed,null,now+1,ZoneId.systemDefault().getId(),null,null,new long[]{minute-180000,minute-60000,8,minute-120000,minute,2});fail("Overlapping measurements accepted");}catch(IllegalArgumentException expected){}
            assertArrayEquals("Failed import must roll back",steps,store.stepSnapshot());
            store.clearPhoneAt(now+2);assertEquals(0,store.stepSnapshot().length);
            store.replacePhone("provider",days,values,observed,null,now,ZoneId.systemDefault().getId(),null,null,steps);assertEquals(0,store.stepSnapshot().length);
        }finally{context.deleteDatabase(name);}
    }

}
