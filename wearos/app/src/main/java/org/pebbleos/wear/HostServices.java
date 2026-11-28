package org.pebbleos.wear;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.text.format.DateFormat;
import android.util.Log;
import androidx.health.services.client.HealthServices;
import androidx.health.services.client.data.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Owns Android subscriptions. A passive service process has no listener and no JNI load. */
final class HostServices {
    private static HostServices instance;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final ExecutorService registration = Executors.newSingleThreadExecutor();
    private final Context context;
    private final RuntimeBridge bridge;
    private final Handler clock = new Handler(Looper.getMainLooper());
    private final Runnable clockBoundary = this::clockBoundary;
    private void clockBoundary() { publish(); bridge.lease(2000); scheduleClock(); }
    private void scheduleClock() {
        clock.removeCallbacks(clockBoundary);
        java.time.ZonedDateTime now = java.time.ZonedDateTime.now();
        java.time.Instant boundary = now.toLocalDate().plusDays(1).atStartOfDay(now.getZone()).toInstant();
        var transition = now.getZone().getRules().nextTransition(now.toInstant());
        if (transition != null && transition.getInstant().isBefore(boundary)) boundary = transition.getInstant();
        clock.postDelayed(clockBoundary, Math.max(1000, boundary.toEpochMilli() - System.currentTimeMillis() + 100));
    }
    private volatile int[] battery = {0, 0, 0, 0, 0};
    private HostServices(Context c, RuntimeBridge b) {
        context = c.getApplicationContext(); bridge = b;
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_BATTERY_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        filter.addAction(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_DATE_CHANGED);
        filter.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (Intent.ACTION_BATTERY_CHANGED.equals(i.getAction())) {
                    int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
                    battery = new int[]{Math.max(0, Math.min(100,
                        100 * i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) / Math.max(1, scale))),
                        status == BatteryManager.BATTERY_STATUS_CHARGING ? 1 : 0,
                        i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0 ? 1 : 0,
                        i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0),
                        i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) * 100};
                }
                if (PowerManager.ACTION_POWER_SAVE_MODE_CHANGED.equals(i.getAction())) { bridge.resourcesChanged(); return; }
                if (Intent.ACTION_BATTERY_CHANGED.equals(i.getAction())) bridge.batteryChanged(battery);
                else {
                    publish();
                    scheduleClock(); bridge.lease(2000);
                }
            }
        };
        context.registerReceiver(receiver, filter);
        scheduleClock();
    }
    static synchronized void attach(Context c, RuntimeBridge b) {
        if (instance == null) instance = new HostServices(c, b);
        instance.publish(); register(c);
    }
    static synchronized int[] batterySnapshot() { return instance==null ? new int[5] : instance.battery.clone(); }
    static synchronized void changed() { if (instance != null) instance.publish(); }
    private final java.util.concurrent.atomic.AtomicBoolean pending=new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicBoolean publishing=new java.util.concurrent.atomic.AtomicBoolean();
    private void publish() {
        pending.set(true);
        if(!publishing.compareAndSet(false,true))return;
        worker.execute(() -> {
          try { do {
            pending.set(false);

            try (HealthStore store = new HealthStore(context)) {
                long[][] data = store.snapshot();
                bridge.nativeSleep(store.sleepSnapshot());
                bridge.nativeWorkouts(store.workoutSnapshot());
                bridge.nativeHeartHistory(store.heartSnapshot());
                bridge.nativeStepHistory(store.stepSnapshot());
                bridge.hostHealthSnapshot(data[0], data[1],
                        TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000,
                        DateFormat.is24HourFormat(context));
            }
          } while(pending.get());
          } finally { publishing.set(false);if(pending.get())publish(); }
        });
    }
    static void register(Context c) {
        register(c, () -> {});
    }
    static void register(Context c, Runnable complete) {
        Context context = c.getApplicationContext();
        registration.execute(() -> {
            try {
                var client = HealthServices.getClient(context).getPassiveMonitoringClient();
                Set<DataType<?, ?>> types = new HashSet<>();
                if (context.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED) {
                    types.add(DataType.STEPS_DAILY); types.add(DataType.DISTANCE_DAILY);
                }
                String hr = Build.VERSION.SDK_INT >= 36 ? "android.permission.health.READ_HEART_RATE" : Manifest.permission.BODY_SENSORS;
                String background = Build.VERSION.SDK_INT >= 36 ? "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND" : "android.permission.BODY_SENSORS_BACKGROUND";
                // Never substitute an active sensor subscription if background access is absent.
                if (context.checkSelfPermission(hr) == PackageManager.PERMISSION_GRANTED &&
                        (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(background) == PackageManager.PERMISSION_GRANTED))
                    types.add(DataType.HEART_RATE_BPM);
                types.retainAll(client.getCapabilitiesAsync().get(5, TimeUnit.SECONDS).getSupportedDataTypesPassiveMonitoring());
                if (types.isEmpty()) { client.clearPassiveListenerServiceAsync().get(5, TimeUnit.SECONDS); return; }
                client.setPassiveListenerServiceAsync(PassiveHealthService.class,
                    new PassiveListenerConfig.Builder().setDataTypes(types)
                        .setShouldUserActivityInfoBeRequested(types.contains(DataType.STEPS_DAILY)).build()).get(5, TimeUnit.SECONDS);
            } catch (Exception error) {
                Log.w("PebbleHealth", "Passive health unavailable; existing firmware remains usable", error);
            } finally { complete.run(); }
        });
    }
}
