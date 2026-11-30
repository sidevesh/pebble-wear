package org.pebbleos.wear;

import android.Manifest;
import android.app.AlarmManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

/** Keeps system prompts deferred until Pebble has a visible activity. */
final class WatchPermissions {
    static final String REVIEW = "review";
    static final String ACTIVITY = "activity";
    static final String NOTIFICATIONS = "notifications";
    static final String MICROPHONE = "microphone";
    static final String ALARMS = "alarms";
    static final String PENDING = "pending:";
    private static final String[] PROMPT_ORDER = {REVIEW, ACTIVITY, ALARMS, MICROPHONE, NOTIFICATIONS};

    static SharedPreferences state(Context context) {
        return context.getSharedPreferences("watch-permissions", Context.MODE_PRIVATE);
    }

    static synchronized void queue(Context context, String purpose) {
        SharedPreferences prefs = state(context);
        if (purpose.equals(REVIEW) || (needed(context, purpose) && !prefs.getBoolean("asked:" + purpose, false))) {
            prefs.edit().putBoolean(PENDING + purpose, true).apply();
        }
    }

    static synchronized String take(Context context) {
        SharedPreferences prefs = state(context);
        for (String purpose : PROMPT_ORDER) {
            if (!prefs.getBoolean(PENDING + purpose, false)) continue;
            prefs.edit().remove(PENDING + purpose).putBoolean("asked:" + purpose, true).apply();
            if (purpose.equals(REVIEW) || needed(context, purpose)) return purpose;
        }
        return null;
    }

    private static boolean needed(Context context, String purpose) {
        if (purpose.equals(ALARMS)) {
            return Build.VERSION.SDK_INT >= 31 && !context.getSystemService(AlarmManager.class).canScheduleExactAlarms();
        }
        String permission = systemPermission(purpose);
        return permission != null && context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED;
    }

    static String systemPermission(String purpose) {
        return switch (purpose) {
            case ACTIVITY -> Manifest.permission.ACTIVITY_RECOGNITION;
            case MICROPHONE -> Manifest.permission.RECORD_AUDIO;
            case NOTIFICATIONS -> Build.VERSION.SDK_INT >= 33 ? Manifest.permission.POST_NOTIFICATIONS : null;
            default -> null;
        };
    }

    private WatchPermissions() {}
}
