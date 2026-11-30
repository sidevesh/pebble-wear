package org.pebbleos.wear;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;
import androidx.fragment.app.FragmentActivity;
import org.pebbleos.bridge.ui.Ui;
import java.io.IOException;

/** The watch owns Android permission prompts and retains a way out of a failed guest boot. */
public final class WatchAccessActivity extends FragmentActivity {
    private LinearLayout body;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        body = Ui.column(this);
        body.setPadding(Ui.dp(this, 16), Ui.dp(this, 34), Ui.dp(this, 16), Ui.dp(this, 34));
        scroll.addView(body);
        setContentView(scroll);
        var title = Ui.title(this, "Watch access", 23);
        title.setGravity(Gravity.CENTER);
        Ui.add(body, title);
        Ui.add(body, Ui.text(this, "Use Pebble Wear on your phone for settings.", 14, Ui.MUTED));
        button("Restart Pebble safely", () -> new AlertDialog.Builder(this)
            .setTitle("Restart Pebble safely?")
            .setMessage("Pebble opens at its home screen. The last app and background worker won’t reopen.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Restart", (dialog, which) -> restart()).show());

        permission("Activity", Manifest.permission.ACTIVITY_RECOGNITION);
        permission("Heart rate", Build.VERSION.SDK_INT >= 36
            ? "android.permission.health.READ_HEART_RATE" : Manifest.permission.BODY_SENSORS);
        if (Build.VERSION.SDK_INT >= 33) {
            permission("Background heart rate", Build.VERSION.SDK_INT >= 36
                ? "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND" : "android.permission.BODY_SENSORS_BACKGROUND");
            permission("Notifications", Manifest.permission.POST_NOTIFICATIONS);
        }
        permission("Microphone", Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 31) button("Precise alarms", () -> openSettings(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM));
        if (!getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName())) {
            button("Background battery access", () -> openSettings(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS));
        }
        button("Manage in Wear OS settings", () -> openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS));
    }

    private void button(String title, Runnable action) {
        Ui.add(body, Ui.button(this, title, false, action));
    }

    private void permission(String title, String permission) {
        button(title, () -> requestPermissions(new String[]{permission}, 1));
    }

    private void openSettings(String action) {
        try { startActivity(new Intent(action, Uri.parse("package:" + getPackageName()))); }
        catch (ActivityNotFoundException error) {
            Toast.makeText(this, "This setting is unavailable on this watch", Toast.LENGTH_LONG).show();
        }
    }

    private void restart() {
        try {
            RuntimeBridge.INSTANCE.start(this);
            RuntimeBridge.INSTANCE.retry();
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
            finish();
        } catch (IOException error) {
            Toast.makeText(this, R.string.start_failed, Toast.LENGTH_LONG).show();
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(requestCode, permissions, grants);
        RuntimeBridge.INSTANCE.resourcesChanged();
        HostServices.register(this);
    }
}
