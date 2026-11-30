package org.pebbleos.wear;

import android.Manifest;
import android.os.Bundle;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.InputDevice;
import android.view.Display;
import android.view.WindowManager;
import android.view.ViewConfiguration;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.content.Intent;
import android.widget.Toast;
import androidx.fragment.app.FragmentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.wear.ambient.AmbientModeSupport;
import org.pebbleos.bridge.ui.Ui;
import java.io.IOException;
import java.io.FileDescriptor;
import java.io.PrintWriter;

@SuppressWarnings("deprecation")
public final class MainActivity extends FragmentActivity
        implements AmbientModeSupport.AmbientCallbackProvider {
    private PebbleView view;
    private enum Screen { INTERACTIVE, AMBIENT, HIDDEN }
    private Screen screen;
    private boolean wearAmbient, homeApp, guideShowing, guidePresented, idleWatchfaceRequested, idleOnAwakeDisplay;
    private int backKeyDown = KeyEvent.KEYCODE_UNKNOWN;
    private boolean backKeyHeld;
    private boolean resumed;
    private boolean permissionInProgress;
    private boolean accessOpening;
    private Dialog pebbleDialog;
    private static final int WATCH_PERMISSION_REQUEST = 11;
    private static final long WATCHFACE_IDLE_MS = 60000;
    private static final String WEAR_ALWAYS_ON = "ambient_enabled";
    private final Handler displayHandler = new Handler(android.os.Looper.getMainLooper());
    private DisplayManager displays;
    private PowerManager power;
    private int heldKeys;
    private boolean lastPanelInteractive;
    private final Runnable returnToFace = () -> {
        if (!dailyMode() || screen != Screen.INTERACTIVE || (permissionInProgress && pebbleDialog == null)) return;
        requestIdleWatchface();
        if (homeApp) {
            idleOnAwakeDisplay = true;
            syncDisplay();
        }
    };
    private void refreshAmbient() {
        if (screen == Screen.AMBIENT && !RuntimeBridge.INSTANCE.returningToWatchface()) view.refreshAmbient();
    }
    private final DisplayManager.DisplayListener displayChanges = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) {}
        @Override public void onDisplayRemoved(int id) {}
        @Override public void onDisplayChanged(int id) {
            if (id == Display.DEFAULT_DISPLAY) syncDisplay();
        }
    };
    private final BroadcastReceiver screenChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                wearAmbient = false;
                idleOnAwakeDisplay = false;
            }
            syncDisplay();
        }
    };
    private final BroadcastReceiver visibleTicks = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (screen == Screen.INTERACTIVE) RuntimeBridge.INSTANCE.refreshInteractiveClock();
            else refreshAmbient();
        }
    };
    private final ContentObserver alwaysOnChanges = new ContentObserver(displayHandler) {
        @Override public void onChange(boolean selfChange) { syncDisplay(); }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener permissionChanges = (prefs, key) -> {
        if (key != null && key.startsWith(WatchPermissions.PENDING)) postPermissionPrompt();
    };

    @Override public void dump(String prefix, FileDescriptor fd, PrintWriter writer, String[] args) {
        super.dump(prefix, fd, writer, args);
        writer.println(prefix + "Pebble firmware parked: " + RuntimeBridge.INSTANCE.nativeIsParked());
        writer.println(prefix + "Pebble hardware: " + RuntimeBridge.INSTANCE.diagnostics());
        writer.println(prefix + "Pebble ambient: " + (screen == Screen.AMBIENT) + ", resumed: " + resumed
                + ", screen: " + screen + ", home: " + homeApp);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        guidePresented = state != null && state.getBoolean("guidePresented");
        power = getSystemService(PowerManager.class);
        displays = getSystemService(DisplayManager.class);
        displays.registerDisplayListener(displayChanges, displayHandler);
        IntentFilter screenFilter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        screenFilter.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(screenChanges, screenFilter);
        getContentResolver().registerContentObserver(Settings.Global.getUriFor(WEAR_ALWAYS_ON), false, alwaysOnChanges);
        AlarmBridge.restore(this);
        if (getIntent().getBooleanExtra("alarm", false)) { setShowWhenLocked(true); setTurnScreenOn(true); }
        AmbientModeSupport.attach(this);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (canForwardInput()) press(0);
                else if (screen != Screen.AMBIENT) finish();
            }
        });
        getWindow().getDecorView().setSystemUiVisibility(5894);
        try {
            RuntimeBridge.INSTANCE.start(this);
            view = new PebbleView(this, () -> startActivity(new Intent(this, WearAppsActivity.class)));
            view.setOnClickListener(v -> { if (RuntimeBridge.INSTANCE.recoveryBlocked()) showAccess(); });
            setContentView(view);
        } catch (IOException e) {
            Log.e("PebbleRuntime", "Firmware resource installation failed", e);
            TextView message = new TextView(this);
            message.setText(R.string.start_failed);
            message.setGravity(17);
            message.setOnClickListener(v -> showAccess());
            setContentView(message);
        }
    }


    private void showAccess() {
        if (accessOpening) return;
        accessOpening = true;
        startActivity(new Intent(this, WatchAccessActivity.class));
    }

    private void postPermissionPrompt() {
        getWindow().getDecorView().post(this::showPendingPermission);
    }

    private void showPendingPermission() {
        if (!resumed || screen != Screen.INTERACTIVE || permissionInProgress || accessOpening || !hasWindowFocus() || isFinishing()
                || getIntent().getBooleanExtra("alarm", false)) return;
        if (showControlsGuide()) return;
        if (view != null && !RuntimeBridge.INSTANCE.recoveryBlocked()) {
            WatchPermissions.queue(this, WatchPermissions.ACTIVITY);
        }
        String purpose = WatchPermissions.take(this);
        if (purpose == null) return;
        if (purpose.equals(WatchPermissions.REVIEW)) {
            showAccess();
        } else if (purpose.equals(WatchPermissions.ALARMS)) {
            showPreciseAlarmPrompt();
        } else {
            permissionInProgress = true;
            requestPermissions(new String[]{WatchPermissions.systemPermission(purpose)}, WATCH_PERMISSION_REQUEST);
        }
    }

    private boolean showControlsGuide() {
        if (guideShowing) return true;
        if (guidePresented || view == null || RuntimeBridge.INSTANCE.recoveryBlocked()) return false;
        var prefs = getSharedPreferences("navigation", MODE_PRIVATE);
        String key = "shortcutGuideHidden";
        if (prefs.getBoolean(key, false)) return false;
        guidePresented = true;
        guideShowing = true;
        var content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER);
        content.setPadding(Ui.dp(this, 21), Ui.dp(this, 14), Ui.dp(this, 21), Ui.dp(this, 14));
        content.setBackgroundColor(Color.BLACK);
        var title = Ui.title(this, getString(R.string.shortcut_title), 18);
        title.setGravity(Gravity.CENTER);
        content.addView(title);
        var shortcuts = Ui.text(this, getString(homeApp ? R.string.shortcuts_home : R.string.shortcuts_app), 12, Ui.MUTED);
        shortcuts.setGravity(Gravity.CENTER);
        shortcuts.setLineSpacing(Ui.dp(this, 1), 1f);
        var bodyLayout = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLayout.topMargin = Ui.dp(this, 8);
        content.addView(shortcuts, bodyLayout);
        var hide = new CheckBox(this);
        hide.setText(R.string.shortcuts_hide);
        hide.setTextColor(Ui.TEXT);
        hide.setTextSize(12);
        hide.setMinHeight(Ui.dp(this, 32));
        var checkLayout = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        checkLayout.topMargin = Ui.dp(this, 6);
        content.addView(hide, checkLayout);
        var dialog = new Dialog(this, R.style.PebbleTheme);
        var okay = Ui.button(this, getString(android.R.string.ok), true, () -> {
            if (hide.isChecked()) prefs.edit().putBoolean(key, true).apply();
            dialog.dismiss();
        });
        okay.setMinHeight(Ui.dp(this, 48));
        okay.setMinimumHeight(Ui.dp(this, 48));
        okay.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 10));
        content.addView(okay, new LinearLayout.LayoutParams(Ui.dp(this, 96), ViewGroup.LayoutParams.WRAP_CONTENT));
        var scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(content);
        dialog.setContentView(scroll);
        var window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        window.getDecorView().setSystemUiVisibility(5894);
        dialog.setOnDismissListener(ignored -> {
            pebbleDialog = null;
            guideShowing = false;
            postPermissionPrompt();
        });
        pebbleDialog = dialog;
        dialog.show();
        return true;
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("guidePresented", guidePresented && !guideShowing);
    }

    private void showPreciseAlarmPrompt() {
        permissionInProgress = true;
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle("Keep alarms on time")
            .setMessage("Allow precise alarms so Pebble can ring at the time you set.")
            .setNegativeButton("Later", null)
            .setPositiveButton("Open settings", (ignored, button) -> {
                try {
                    startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:" + getPackageName())));
                } catch (ActivityNotFoundException unavailable) {
                    Toast.makeText(this, "Precise alarm settings are unavailable on this watch", Toast.LENGTH_LONG).show();
                }
            }).create();
        dialog.setOnDismissListener(ignored -> {
            pebbleDialog = null;
            permissionInProgress = false;
            postPermissionPrompt();
        });
        pebbleDialog = dialog;
        dialog.show();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) {
            restartIdleTimer();
            postPermissionPrompt();
        } else {
            releaseKeys();
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == WATCH_PERMISSION_REQUEST) {
            permissionInProgress = false;
            RuntimeBridge.INSTANCE.resourcesChanged();
            HostServices.register(this);
            if (resumed && RuntimeBridge.INSTANCE.continuous()
                    && permissions.length == 1 && Manifest.permission.POST_NOTIFICATIONS.equals(permissions[0])
                    && results.length == 1 && results[0] == PackageManager.PERMISSION_GRANTED) {
                startGuestSession();
            }
            postPermissionPrompt();
        }
    }

    private void startGuestSession() {
        try { GuestSessionService.start(this); }
        catch (RuntimeException error) {
            Log.w("PebbleRuntime", "Background session unavailable", error);
            Toast.makeText(this, "Background session unavailable; keep Pebble visible or reopen it", Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        accessOpening = false;
        RuntimeService.startIfEnabled(this);
        resumed = true;
        idleOnAwakeDisplay = false;
        homeApp = getSystemService(RoleManager.class).isRoleHeld(RoleManager.ROLE_HOME);
        WatchPermissions.state(this).registerOnSharedPreferenceChangeListener(permissionChanges);
        boolean keepRunning = view != null && GuestSessionService.keepRunning(this);
        if (RuntimeService.enabled(this) || keepRunning) WatchPermissions.queue(this, WatchPermissions.NOTIFICATIONS);
        postPermissionPrompt();
        syncDisplay();
        if (keepRunning && screen == Screen.INTERACTIVE) startGuestSession();
    }

    @Override protected void onPause() {
        resumed = false;
        WatchPermissions.state(this).unregisterOnSharedPreferenceChangeListener(permissionChanges);
        syncDisplay();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (pebbleDialog != null) pebbleDialog.dismiss();
        displayHandler.removeCallbacksAndMessages(null);
        displays.unregisterDisplayListener(displayChanges);
        unregisterReceiver(screenChanges);
        if (isVisibleScreen(screen)) unregisterReceiver(visibleTicks);
        getContentResolver().unregisterContentObserver(alwaysOnChanges);
        super.onDestroy();
    }

    private boolean dailyMode() {
        return !GuestSessionService.keepRunning(this) && !getIntent().getBooleanExtra("alarm", false);
    }

    private void requestIdleWatchface() {
        if (!idleWatchfaceRequested) {
            idleWatchfaceRequested = RuntimeBridge.INSTANCE.returnToWatchface(this::refreshAmbient);
        }
    }

    private void restartIdleTimer() {
        displayHandler.removeCallbacks(returnToFace);
        if (screen == Screen.INTERACTIVE && dailyMode() && !idleWatchfaceRequested) {
            displayHandler.postDelayed(returnToFace, WATCHFACE_IDLE_MS);
        }
    }

    @Override public void onUserInteraction() {
        super.onUserInteraction();
        if (idleOnAwakeDisplay) {
            idleOnAwakeDisplay = false;
            syncDisplay();
        }
        RuntimeBridge.INSTANCE.cancelIdleWatchface();
        idleWatchfaceRequested = false;
        restartIdleTimer();
    }

    private void syncDisplay() {
        if (view == null) return;
        Display display = displays.getDisplay(Display.DEFAULT_DISPLAY);
        int displayState = display == null ? Display.STATE_UNKNOWN : display.getState();
        boolean panelInteractive = power.isInteractive() && displayState == Display.STATE_ON;
        if (panelInteractive && !lastPanelInteractive) {
            wearAmbient = false;
            idleOnAwakeDisplay = false;
        }
        lastPanelInteractive = panelInteractive;
        boolean displayAsleep = displayState == Display.STATE_OFF || !power.isInteractive()
                || wearAmbient || displayState == Display.STATE_DOZE || displayState == Display.STATE_DOZE_SUSPEND;
        boolean drawAmbient = displayState != Display.STATE_OFF && resumed
                && alwaysOnAllowed(!idleOnAwakeDisplay)
                && (idleOnAwakeDisplay || wearAmbient || displayState == Display.STATE_DOZE || displayState == Display.STATE_DOZE_SUSPEND);
        Screen next = drawAmbient ? Screen.AMBIENT
                : resumed && !displayAsleep && !idleOnAwakeDisplay ? Screen.INTERACTIVE : Screen.HIDDEN;
        if (displayAsleep && dailyMode() && (resumed || screen == Screen.INTERACTIVE || screen == Screen.AMBIENT)) {
            requestIdleWatchface();
        }
        if (next == screen) return;
        if (isVisibleScreen(screen) && !isVisibleScreen(next)) unregisterReceiver(visibleTicks);
        if (!isVisibleScreen(screen) && isVisibleScreen(next)) registerReceiver(visibleTicks, new IntentFilter(Intent.ACTION_TIME_TICK));
        screen = next;
        RuntimeBridge bridge = RuntimeBridge.INSTANCE;
        if (next != Screen.INTERACTIVE) {
            if (pebbleDialog != null) pebbleDialog.hide();
            view.releaseInput();
            releaseKeys();
        } else {
            bridge.cancelIdleWatchface();
            idleWatchfaceRequested = false;
            if (pebbleDialog != null) pebbleDialog.show();
            postPermissionPrompt();
        }
        view.hidden(next == Screen.HIDDEN);
        view.ambient(next == Screen.AMBIENT);
        bridge.listen(next == Screen.HIDDEN ? null : () -> {
            view.newFrame();
            refreshAmbient();
        });
        bridge.active(next == Screen.INTERACTIVE);
        if (next == Screen.INTERACTIVE) bridge.refreshInteractiveClock();
        WindowManager.LayoutParams window = getWindow().getAttributes();
        window.screenBrightness = next == Screen.AMBIENT ? 0.05f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(window);
        refreshAmbient();
        restartIdleTimer();
    }

    private static boolean isVisibleScreen(Screen state) {
        return state == Screen.INTERACTIVE || state == Screen.AMBIENT;
    }

    private boolean alwaysOnAllowed(boolean fallback) {
        try { return Settings.Global.getInt(getContentResolver(), WEAR_ALWAYS_ON, fallback ? 1 : 0) != 0; }
        catch (SecurityException unavailable) { return fallback; }
    }

    @Override public AmbientModeSupport.AmbientCallback getAmbientCallback() {
        return new AmbientModeSupport.AmbientCallback() {
            @Override public void onEnterAmbient(Bundle details) {
                wearAmbient = true;
                if (view != null) view.lowBit(details != null && details.getBoolean(AmbientModeSupport.EXTRA_LOWBIT_AMBIENT, false));
                syncDisplay();
            }
            @Override public void onExitAmbient() {
                wearAmbient = false;
                if (power.isInteractive()) idleOnAwakeDisplay = false;
                syncDisplay();
            }
            @Override public void onUpdateAmbient() {
                syncDisplay();
                refreshAmbient();
            }
        };
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (homeApp && canForwardInput() && hasWindowFocus()
                && Intent.ACTION_MAIN.equals(intent.getAction())
                && (intent.hasCategory(Intent.CATEGORY_HOME) || intent.hasCategory(Intent.CATEGORY_LAUNCHER))) {
            press(2);
        } else {
            setIntent(intent);
            boolean alarm = intent.getBooleanExtra("alarm", false);
            setShowWhenLocked(alarm);
            setTurnScreenOn(alarm);
        }
    }

    private boolean canForwardInput() {
        return screen == Screen.INTERACTIVE && !guideShowing && RuntimeBridge.INSTANCE.nativeReady();
    }

    private void press(int key) {
        onUserInteraction();
        RuntimeBridge.INSTANCE.key(key, true);
        RuntimeBridge.INSTANCE.key(key, false);
    }

    private void releaseKeys() {
        for (int key = 0; key < 4; key++) {
            if ((heldKeys & (1 << key)) != 0) RuntimeBridge.INSTANCE.key(key, false);
        }
        heldKeys = 0;
        backKeyDown = KeyEvent.KEYCODE_UNKNOWN;
        backKeyHeld = false;
    }

    private static boolean isBackKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_STEM_1;
    }

    private int pebbleKey(int keyCode) {
        return switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP -> 1;
            case KeyEvent.KEYCODE_DPAD_DOWN -> 3;
            case KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> 2;
            case KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_STEM_PRIMARY -> homeApp ? 2 : -1;
            default -> -1;
        };
    }

    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if (canForwardInput() && event.getAction() == MotionEvent.ACTION_SCROLL &&
                event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {
            float delta = event.getAxisValue(MotionEvent.AXIS_SCROLL);
            if (delta != 0) {
                press(delta > 0 ? 1 : 3);
                return true;
            }
        }
        return super.onGenericMotionEvent(event);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (isBackKey(keyCode) && homeApp && canForwardInput()) {
            if (event.getRepeatCount() == 0) {
                backKeyDown = keyCode;
                backKeyHeld = false;
            } else if (keyCode == backKeyDown && event.isLongPress()) {
                backKeyHeld = true;
            }
            return true;
        }
        int key = pebbleKey(keyCode);
        if (key >= 0 && canForwardInput()) {
            if (event.getRepeatCount() == 0) {
                heldKeys |= 1 << key;
                RuntimeBridge.INSTANCE.key(key, true);
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (isBackKey(keyCode) && keyCode == backKeyDown) {
            backKeyDown = KeyEvent.KEYCODE_UNKNOWN;
            // A held hardware Back may be claimed by the watch for its own shortcut.
            if (!backKeyHeld && !event.isCanceled() && hasWindowFocus() && canForwardInput()
                    && event.getEventTime() - event.getDownTime() < ViewConfiguration.getLongPressTimeout()) {
                press(0);
            }
            return true;
        }
        int key = pebbleKey(keyCode);
        if (key >= 0 && (heldKeys & (1 << key)) != 0) {
            heldKeys &= ~(1 << key);
            RuntimeBridge.INSTANCE.key(key, false);
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }
}
