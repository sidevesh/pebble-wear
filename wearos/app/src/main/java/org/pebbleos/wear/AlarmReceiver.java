package org.pebbleos.wear;

import android.content.*;

public final class AlarmReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        if (!"org.pebbleos.wear.DEADLINE".equals(intent.getAction())) { AlarmBridge.restore(c); return; }
        int kind = intent.getIntExtra("kind", 0);
        if (kind < 9 || kind > 12) return;
        long expected = intent.getLongExtra("deadline",0);
        long stored = c.getSharedPreferences("deadlines",0).getLong("deadline"+kind,0);
        if (expected <= 0 || expected != stored) return;
        if (expected*1000 > System.currentTimeMillis()+1000) { AlarmBridge.restore(c); return; }
        AlarmBridge.schedule(c, kind, 0);
        if (kind == 10 || kind == 12) AlarmBridge.notifyAlarm(c, kind);
        // Exact alarm delivery permits starting this foreground service even when the UI is hidden.
        try { c.startForegroundService(new Intent(c, RuntimeService.class).putExtra("deadline", true).putExtra("snooze", kind == 12 ? c.getSharedPreferences("deadlines", 0).getInt("snoozeId", -1) : -1)); }
        catch (IllegalStateException | SecurityException error) {
            android.util.Log.w("PebbleAlarm", "Background boot denied; open the alarm notification", error);
        }
    }
}
