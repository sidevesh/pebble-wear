package org.pebbleos.wear;

import android.content.Context;
import android.os.SystemClock;
import androidx.annotation.NonNull;
import androidx.work.*;
import java.util.concurrent.TimeUnit;

/** Best-effort worker timer delivery, coalesced to protect idle battery. */
public final class BackgroundJobs extends Worker {
    private static final String NAME="pebble-worker-timer";
    public BackgroundJobs(@NonNull Context context,@NonNull WorkerParameters parameters) { super(context,parameters); }
    static void schedule(Context context,long deadline) {
        var prefs=context.getSharedPreferences("background",0);
        if (prefs.getLong("deadline",0)==deadline) return;
        prefs.edit().putLong("deadline",deadline).commit();
        WorkManager manager=WorkManager.getInstance(context);
        if (deadline<=0) { manager.cancelUniqueWork(NAME); return; }
        long delay=Math.max(60,deadline-System.currentTimeMillis()/1000);
        var request=new OneTimeWorkRequest.Builder(BackgroundJobs.class)
            .setInputData(new Data.Builder().putLong("deadline",deadline).build())
            .setInitialDelay(delay,TimeUnit.SECONDS)
            .setConstraints(new Constraints.Builder().setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true).build()).build();
        manager.enqueueUniqueWork(NAME,ExistingWorkPolicy.REPLACE,request);
    }
    @NonNull @Override public Result doWork() {
        Context context=getApplicationContext();
        long expected=getInputData().getLong("deadline",0);
        var prefs=context.getSharedPreferences("background",0);
        if (expected<=0 || prefs.getLong("deadline",0)!=expected) return Result.success();
        var recovery=context.getSharedPreferences("recovery",0);
        if(recovery.getInt("failures",0)>=3 && System.currentTimeMillis()-recovery.getLong("first",0)<300000) return Result.failure();
        prefs.edit().remove("deadline").commit();
        RuntimeBridge bridge=RuntimeBridge.INSTANCE;
        try (RuntimeBridge.EventLease lease=bridge.backgroundLease()) {
            bridge.start(context);
            long timeout=SystemClock.elapsedRealtime()+12000;
            while (!bridge.nativeReady() && SystemClock.elapsedRealtime()<timeout && !isStopped()) Thread.sleep(50);
            if (!bridge.nativeReady()) { if(prefs.getLong("deadline",0)==0) prefs.edit().putLong("deadline",expected).commit(); return Result.retry(); }
            long settle=SystemClock.elapsedRealtime()+5000;
            while(!bridge.backgroundProgressed(expected) && SystemClock.elapsedRealtime()<settle && !isStopped())Thread.sleep(50);
            return isStopped() ? Result.retry() : Result.success();
        } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); return Result.retry(); }
          catch (java.io.IOException error) { return Result.retry(); }
    }
}
