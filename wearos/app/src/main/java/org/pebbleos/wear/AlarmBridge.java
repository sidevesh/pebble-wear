package org.pebbleos.wear;

import android.app.*;
import android.content.*;
import android.media.AudioAttributes;
import android.os.Build;
import android.provider.Settings;

/** Android owns deadlines while the native firmware is parked or its process is absent. */
final class AlarmBridge {
    private static PendingIntent pending(Context c, int kind, long seconds) {
        return PendingIntent.getBroadcast(c, kind, new Intent(c, AlarmReceiver.class)
            .setAction("org.pebbleos.wear.DEADLINE").putExtra("kind", kind).putExtra("deadline",seconds),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    static void schedule(Context c, int kind, long seconds) {
        schedule(c,kind,seconds,false);
    }
    private static void schedule(Context c, int kind, long seconds, boolean force) {
        if (kind < 9 || kind > 12) return;
        var prefs = c.getSharedPreferences("deadlines",0);
        boolean exact = Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager.class).canScheduleExactAlarms();
        if (!force && prefs.getLong("deadline"+kind,0) == seconds && prefs.getBoolean("exact"+kind,false) == exact) return;
        prefs.edit().putLong("deadline" + kind,seconds).commit();
        AlarmManager alarms = c.getSystemService(AlarmManager.class);
        PendingIntent event = pending(c, kind,seconds);
        alarms.cancel(event);
        if (seconds <= 0) return;
        long millis = Math.max(System.currentTimeMillis() + 1000, seconds * 1000);
        // Exact access is a visible user choice. An inexact fallback remains explicitly labelled in UI.
        try {
            if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
                if(kind==10 || kind==12) {
                    PendingIntent show=PendingIntent.getActivity(c,kind,new Intent(c,MainActivity.class).putExtra("alarm",true),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
                    alarms.setAlarmClock(new AlarmManager.AlarmClockInfo(millis,show),event);
                } else alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,millis,event);
                prefs.edit().putBoolean("exact"+kind,true).apply(); return;
            }
        } catch (SecurityException revoked) { /* Access can change between the check and set. */ }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,millis,event);
        prefs.edit().putBoolean("exact"+kind,false).apply();
    }
    static void restore(Context c) {
        for (int kind = 9; kind <= 12; kind++) {
            long deadline = c.getSharedPreferences("deadlines", 0).getLong("deadline" + kind, 0);
            // Reboot should not unexpectedly ring an alarm from days ago.
            if (deadline != 0 && deadline < System.currentTimeMillis() / 1000 - 300) deadline = 0;
            schedule(c, kind, deadline,true);
        }
    }
    static void notifyAlarm(Context c, int kind) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        int flags = c.getSharedPreferences("deadlines", 0).getInt("flags" + kind, 2);
        String channelId = "alarms-" + flags;
        NotificationChannel channel = new NotificationChannel(channelId, "Pebble alarms", NotificationManager.IMPORTANCE_HIGH);
        channel.setSound((flags & 1) != 0 ? Settings.System.DEFAULT_ALARM_ALERT_URI : null, new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM).build());
        channel.enableVibration((flags & 2) != 0);
        manager.createNotificationChannel(channel);
        PendingIntent open = PendingIntent.getActivity(c, 12, new Intent(c, MainActivity.class)
            .putExtra("alarm", true), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        manager.notify(102, new Notification.Builder(c, channelId).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Pebble alarm").setContentText("Open Pebble to dismiss or snooze")
            .setCategory(Notification.CATEGORY_ALARM).setContentIntent(open).setAutoCancel(true)
            .setTimeoutAfter(60000).build());
    }
    static void dismiss(Context c) { c.getSystemService(NotificationManager.class).cancel(102); }
}
