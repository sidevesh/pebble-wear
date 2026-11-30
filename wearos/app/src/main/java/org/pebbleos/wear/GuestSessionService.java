package org.pebbleos.wear;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import androidx.core.app.NotificationCompat;
import androidx.wear.ongoing.OngoingActivity;
import androidx.wear.ongoing.Status;

/** Keeps the user-opened virtual watch executing independently of its display. */
public final class GuestSessionService extends Service {
    private static final String PAUSE = "org.pebbleos.wear.PAUSE_SESSION";
    static final int NOTIFICATION = 103;
    private PowerManager.WakeLock wake;

    static boolean keepRunning(Context context) {
        return context.getSharedPreferences("runtime", 0).getBoolean("keepRunning", false);
    }
    static void start(Context context) {
        context.startForegroundService(new Intent(context, GuestSessionService.class));
    }
    static void pause(Context context) {
        // Drop the execution lease immediately, even before onDestroy is dispatched.
        RuntimeBridge.INSTANCE.continuous(false);
        context.stopService(new Intent(context, GuestSessionService.class));
    }
    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("guest-session", "Pebble session", NotificationManager.IMPORTANCE_LOW));
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Pebble:guestSession");
        wake.setReferenceCounted(false);
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && PAUSE.equals(intent.getAction())) {
            RuntimeBridge.INSTANCE.continuous(false);
            stopSelf();
            return START_NOT_STICKY;
        }
        Intent display = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(this, NOTIFICATION, display,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent pause = PendingIntent.getService(this, 0, new Intent(this, GuestSessionService.class).setAction(PAUSE), PendingIntent.FLAG_IMMUTABLE);
        var notification = new NotificationCompat.Builder(this, "guest-session")
                .setSmallIcon(R.drawable.ic_notification).setContentTitle("Pebble is running")
                .setContentText("Return to your Pebble session")
                .setContentIntent(open).setOngoing(true)
                .addAction(0, "Pause", pause);
        new OngoingActivity.Builder(this, NOTIFICATION, notification)
                .setOngoingActivityId(NOTIFICATION)
                .setStaticIcon(R.drawable.ic_notification)
                .setTouchIntent(open)
                .setStatus(new Status.Builder().addTemplate("Pebble is running").build())
                .build().apply(this);
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION, notification.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(NOTIFICATION, notification.build());
        // Intentionally unbounded: this lock belongs to an explicitly ongoing session.
        if (!wake.isHeld()) wake.acquire();
        RuntimeBridge.INSTANCE.continuous(true);
        return START_NOT_STICKY;
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() {
        RuntimeBridge.INSTANCE.continuous(false);
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }
}
