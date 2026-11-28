package org.pebbleos.wear;

import android.os.Bundle;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.InputDevice;
import android.widget.TextView;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Build;
import android.content.pm.PackageManager;
import android.content.ActivityNotFoundException;
import android.net.Uri;
import android.widget.Toast;
import java.io.File;
import java.util.Arrays;
import androidx.fragment.app.FragmentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.wear.ambient.AmbientModeSupport;
import java.io.IOException;
import java.io.FileDescriptor;
import java.io.PrintWriter;

@SuppressWarnings("deprecation")
public final class MainActivity extends FragmentActivity
        implements AmbientModeSupport.AmbientCallbackProvider {
    private PebbleView view;
    private boolean ambient;
    private boolean resumed;

    @Override public void dump(String prefix, FileDescriptor fd, PrintWriter writer, String[] args) {
        super.dump(prefix, fd, writer, args);
        writer.println(prefix + "Pebble firmware parked: " + RuntimeBridge.INSTANCE.nativeIsParked());
        writer.println(prefix + "Pebble hardware: " + RuntimeBridge.INSTANCE.diagnostics());
        writer.println(prefix + "Pebble ambient: " + ambient + ", resumed: " + resumed);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        AlarmBridge.restore(this);
        if (getIntent().getBooleanExtra("alarm", false)) { setShowWhenLocked(true); setTurnScreenOn(true); }
        AmbientModeSupport.attach(this);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (view != null && !ambient) {
                    RuntimeBridge.INSTANCE.key(0, true);
                    RuntimeBridge.INSTANCE.key(0, false);
                } else finish();
            }
        });
        getWindow().getDecorView().setSystemUiVisibility(5894);
        try {
            RuntimeBridge.INSTANCE.start(this);
            view = new PebbleView(this);
            view.setOnLongClickListener(v -> { showOptions(); return true; });
            setContentView(view);
        } catch (IOException e) {
            Log.e("PebbleRuntime", "Firmware resource installation failed", e);
            TextView message = new TextView(this);
            message.setText(R.string.start_failed);
            message.setGravity(17);
            setContentView(message);
        }
    }

    private void showOptions() {
        startActivity(new Intent(this, DashboardActivity.class).putExtra("page", "home"));
    }

    private void choosePbw() {
        File inbox = new File(getFilesDir(), "inbox");
        if (!inbox.isDirectory() && !inbox.mkdirs()) return;
        File[] files = inbox.listFiles(f -> f.isFile() && f.getName().endsWith(".pbw"));
        if (files == null) files = new File[0];
        Arrays.sort(files, java.util.Comparator.comparing(File::getName));
        File[] choices = files;
        String[] labels = new String[files.length + 1];
        for (int i = 0; i < files.length; i++) labels[i] = files[i].getName();
        labels[files.length] = "Browse files…";
        new AlertDialog.Builder(this).setTitle("Install Pebble app").setItems(labels, (dialog, which) -> {
            if (which < choices.length) {
                RuntimeBridge.INSTANCE.install(this, Uri.fromFile(choices[which]));
            } else try {
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                    .addCategory(Intent.CATEGORY_OPENABLE), 2);
            } catch (ActivityNotFoundException missingPicker) {
                Toast.makeText(this, "No file picker installed. Copy PBWs to the app’s files/inbox with ADB.",
                    Toast.LENGTH_LONG).show();
            }
        }).show();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(requestCode, permissions, grants);
        RuntimeBridge.INSTANCE.resourcesChanged();
        HostServices.register(this);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 2 && result == RESULT_OK && data != null && data.getData() != null) {
            RuntimeBridge.INSTANCE.install(this, data.getData());
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (view != null) {
            try { if (GuestSessionService.keepRunning(this)) GuestSessionService.start(this); }
            catch (RuntimeException error) {
                Log.w("PebbleRuntime", "Background session unavailable", error);
                Toast.makeText(this, "Background session unavailable; keep Pebble visible or reopen it", Toast.LENGTH_LONG).show();
            }
            RuntimeBridge.INSTANCE.listen(view::newFrame);
            view.ambient(ambient);
            RuntimeBridge.INSTANCE.active(!ambient);
            view.newFrame();
        }
    }

    @Override protected void onPause() {
        resumed = false;
        if (view != null) view.releaseInput();
        RuntimeBridge.INSTANCE.cancelAmbient();
        RuntimeBridge.INSTANCE.listen(null);
        RuntimeBridge.INSTANCE.active(false);
        super.onPause();
    }

    @Override public AmbientModeSupport.AmbientCallback getAmbientCallback() {
        return new AmbientModeSupport.AmbientCallback() {
            @Override public void onEnterAmbient(Bundle details) {
                ambient = true;
                if (view != null) { view.releaseInput(); view.lowBit(details.getBoolean(AmbientModeSupport.EXTRA_LOWBIT_AMBIENT,false)); view.ambient(true); }
                RuntimeBridge.INSTANCE.active(false);
                if(view!=null)RuntimeBridge.INSTANCE.listen(view::newFrame);
                if (view != null) view.refreshAmbient();
            }
            @Override public void onExitAmbient() {
                ambient = false;
                RuntimeBridge.INSTANCE.active(resumed);
                if (view != null) { RuntimeBridge.INSTANCE.listen(view::newFrame); view.ambient(false); view.newFrame(); }
            }
            @Override public void onUpdateAmbient() {
                if (view != null) view.refreshAmbient();
            }
        };
    }

    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if (!ambient && event.getAction() == MotionEvent.ACTION_SCROLL &&
                event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {
            int key = event.getAxisValue(MotionEvent.AXIS_SCROLL) > 0 ? 1 : 3;
            RuntimeBridge.INSTANCE.key(key, true);
            RuntimeBridge.INSTANCE.key(key, false);
            return true;
        }
        return super.onGenericMotionEvent(event);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        int key = keyCode == KeyEvent.KEYCODE_DPAD_UP ? 1 :
                keyCode == KeyEvent.KEYCODE_DPAD_DOWN ? 3 :
                keyCode == KeyEvent.KEYCODE_DPAD_CENTER ? 2 : -1;
        if (key >= 0 && !ambient) {
            if (event.getRepeatCount() == 0) RuntimeBridge.INSTANCE.key(key, true);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
        int key = keyCode == KeyEvent.KEYCODE_DPAD_UP ? 1 :
                keyCode == KeyEvent.KEYCODE_DPAD_DOWN ? 3 :
                keyCode == KeyEvent.KEYCODE_DPAD_CENTER ? 2 : -1;
        if (key >= 0 && !ambient) { RuntimeBridge.INSTANCE.key(key, false); return true; }
        return super.onKeyUp(keyCode, event);
    }
}
