package org.pebbleos.wear;
import android.content.*;
/** Restores OS registration only; never starts PebbleOS. */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_TIMEZONE_CHANGED.equals(action) || Intent.ACTION_TIME_CHANGED.equals(action)) {
            AlarmBridge.restore(context);
            if (context.getSharedPreferences("deadlines",0).getLong("deadline10",0) > 0)
                AlarmBridge.schedule(context,9,System.currentTimeMillis()/1000+5);
            return;
        }
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;
        AlarmBridge.restore(context);
        RuntimeService.advertise(context,RuntimeService.enabled(context));
        if (RuntimeService.enabled(context)) context.startForegroundService(new Intent(context, RuntimeService.class));
        PendingResult result = goAsync();
        HostServices.register(context, result::finish);
    }
}
