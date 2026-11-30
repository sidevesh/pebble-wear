package org.pebbleos.wear;

import android.app.*;
import android.content.*;
import android.os.IBinder;

/** Keeps a user-enabled phone connection available, while firmware may remain parked. */
public final class RuntimeService extends Service {
    static final String PREFS = "runtime";
    static boolean enabled(Context context) {
        return context.getSharedPreferences(PREFS, 0).getBoolean("phone", false);
    }
    static void advertise(Context context, boolean enabled) {
        var client = com.google.android.gms.wearable.Wearable.getCapabilityClient(context);
        var task = enabled ? client.addLocalCapability("pebble_firmware") : client.removeLocalCapability("pebble_firmware");
        task.addOnFailureListener(error -> android.util.Log.w("PebbleLink","Capability update unavailable"));
    }
    static void enable(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, 0).edit().putBoolean("phone", enabled).apply();
        advertise(context,enabled);
        Intent intent = new Intent(context, RuntimeService.class);
        if (enabled) startIfEnabled(context);
        else {
            WatchLink.closeAll();
            context.stopService(intent);
        }
    }
    private static volatile boolean running;

    static void startIfEnabled(Context context) {
        if (!enabled(context) || running) return;
        try {
            context.startForegroundService(new Intent(context, RuntimeService.class));
        } catch (IllegalStateException | SecurityException error) {
            // A remote request can arrive while the watch is in the background.
            // The Data Layer listener is still available. Retry the service on launch.
            android.util.Log.w("PebbleLink", "Foreground connection will retry when Pebble opens", error);
        }
    }
    @Override public void onCreate() {
        super.onCreate();
        running = true;
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("connection", "Phone connection", NotificationManager.IMPORTANCE_LOW));
    }
    private void publishForeground() {
        PendingIntent open = PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
        var notification = new androidx.core.app.NotificationCompat.Builder(this,"connection")
            .setSmallIcon(R.drawable.ic_notification).setContentTitle("Pebble runtime")
            .setContentText(enabled(this) ? "Phone connection available" : "Handling a Pebble event")
            .setContentIntent(open).setOngoing(true);
        int type = !enabled(this) && android.os.Build.VERSION.SDK_INT >= 34 ?
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE : android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
        startForeground(101,notification.build(),type);
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        advertise(this,enabled(this));
        publishForeground();
        if (intent != null && intent.getBooleanExtra("deadline", false)) {
            try {
                boolean cold = !RuntimeBridge.INSTANCE.started();
                RuntimeBridge.INSTANCE.start(this);
                if (cold && intent.getIntExtra("snooze", -1) >= 0)
                    RuntimeBridge.INSTANCE.nativeRestoreSnooze(intent.getIntExtra("snooze", -1));
                RuntimeBridge.INSTANCE.lease(30000);
            } catch (java.io.IOException error) { android.util.Log.e("PebbleAlarm", "Cannot boot firmware", error); }
            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                if (!enabled(this)) stopSelf(startId);
            }, 31000);
        } else if (!enabled(this)) stopSelf(startId);
        return enabled(this) ? START_STICKY : START_NOT_STICKY;
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() { running = false; WatchLink.closeAll(); super.onDestroy(); }
}
