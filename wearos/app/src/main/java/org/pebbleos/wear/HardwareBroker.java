package org.pebbleos.wear;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.*;
import android.media.*;
import android.os.*;
import android.view.Surface;
import android.view.WindowManager;
import java.util.concurrent.Executors;

/** Raw hardware is leased by Pebble app requests and released at every UI suspension. */
final class HardwareBroker implements SensorEventListener {
    private final Context context;
    private final RuntimeBridge bridge;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SensorManager sensors;
    private final Sensor accelerometer, rotation;
    private final boolean microphone;
    private final PowerManager power;
    private boolean constrained, blocked;
    private volatile boolean visible, captureRequested, playbackRequested;
    private int accelRate, gestures;
    private boolean compass;
    private long peekUntil, lastTap, lastPeak;
    private float lastMagnitude;
    private int registeredRate;
    private boolean registeredCompass;
    private volatile AudioRecord recorder;
    private volatile AudioTrack player;
    private volatile int captureGeneration, playbackGeneration;
    private boolean captureRunning, playbackRunning;
    private volatile float volume = 1;
    private final java.util.concurrent.ExecutorService audio = Executors.newCachedThreadPool();
    HardwareBroker(Context context, RuntimeBridge bridge) {
        this.context = context.getApplicationContext(); this.bridge = bridge;
        sensors = context.getSystemService(SensorManager.class);
        accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        rotation = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        microphone = context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_MICROPHONE);
        power = context.getSystemService(PowerManager.class);
        power.addThermalStatusListener(main::post, status -> { budgetChanged(); bridge.renderPolicyChanged(); });
        budgetChanged();
    }
    String diagnostics() {
        return "visible=" + visible + ", constrained=" + constrained + ", thermalBlocked=" + blocked + ", accelPeriodUs=" + registeredRate + ", compass=" + registeredCompass +
            ", capture=" + captureRunning + ", playback=" + playbackRunning;
    }
    void ownerChanged() { boolean foreground = visible; reset(); active(foreground); }
    void budgetChanged() {
        constrained = power.isPowerSaveMode() || power.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_MODERATE;
        blocked = power.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_SEVERE;
        capabilities(); refreshSensors(); refreshAudio();
    }
    void reset() { accelRate = gestures = 0; compass = captureRequested = playbackRequested = false; peekUntil = 0; active(false); }
    void active(boolean visible) {
        this.visible = visible;
        budgetChanged();
    }
    private void capabilities() {
        int flags = (accelerometer != null ? 1 : 0) | (rotation != null ? 2 : 0) | (visible ? 8 : 0);
        // Let the guest request recording so Android can ask for mic access at that moment.
        if (visible && !constrained && !blocked && microphone) flags |= 4;
        if (blocked) flags = 0;
        bridge.nativeCapabilities(flags);
    }
    void request(int kind, int value) {
        switch (kind) {
            case 2: accelRate = value; refreshSensors(); break;
            case 3:
                peekUntil = SystemClock.elapsedRealtime() + 600;
                refreshSensors(); main.postDelayed(this::refreshSensors, 610); break;
            case 4: compass = value != 0; refreshSensors(); break;
            case 5: captureRequested = value != 0; refreshAudio(); break;
            case 6: playbackRequested = value != 0; refreshAudio(); break;
            case 7: volume = Math.max(0, Math.min(1, value / 100f)); if (player != null) player.setVolume(volume); break;
            case 8: gestures = value; refreshSensors(); break;
            default: break;
        }
    }
    private void refreshSensors() {
        int rate = visible && !blocked ? accelRate : 0;
        if (visible && !blocked && (gestures != 0 || SystemClock.elapsedRealtime() < peekUntil)) rate = rate == 0 ? 40000 : Math.min(rate, 40000);
        rate = rate == 0 ? 0 : Math.max(constrained ? 40000 : 10000, rate);
        if (rate != registeredRate) {
            if (accelerometer != null) {
                sensors.unregisterListener(this, accelerometer);
                if (rate > 0) sensors.registerListener(this, accelerometer, rate, Math.min(200000, rate * 5), main);
            }
            registeredRate = rate;
        }
        boolean wantCompass = visible && !blocked && compass && rotation != null;
        if (wantCompass != registeredCompass) {
            if (rotation != null) {
                sensors.unregisterListener(this, rotation);
                if (wantCompass) sensors.registerListener(this, rotation, 200000, 200000, main);
            }
            registeredCompass = wantCompass;
        }
    }
    @Override public void onSensorChanged(SensorEvent event) {
        if (!visible) return;
        int rotationMode = context.getSystemService(WindowManager.class).getDefaultDisplay().getRotation();
        if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            float x = event.values[0], y = event.values[1], z = event.values[2];
            if (rotationMode == Surface.ROTATION_90) { float old = x; x = -y; y = old; }
            else if (rotationMode == Surface.ROTATION_180) { x = -x; y = -y; }
            else if (rotationMode == Surface.ROTATION_270) { float old = x; x = y; y = -old; }
            // Pebble reports gravitational acceleration; Android's stationary proper force has opposite sign.
            int px = mg(-x), py = mg(-y), pz = mg(-z), tap = 0;
            float magnitude = (float)Math.sqrt(x*x + y*y + z*z);
            long now = SystemClock.elapsedRealtime();
            if (gestures != 0 && Math.abs(magnitude - lastMagnitude) > 12 && now - lastPeak > 180) {
                int axis = Math.abs(px) > Math.abs(py) ? 1 : 2;
                if (Math.abs(pz) > Math.max(Math.abs(px), Math.abs(py))) axis = 3;
                int direction = (axis == 1 ? px : axis == 2 ? py : pz) >= 0 ? 1 : -1;
                if ((gestures & 2) != 0 && now - lastTap < 500) tap = direction * (64 | axis);
                else if ((gestures & 1) != 0) tap = direction * axis;
                lastTap = now; lastPeak = now;
            }
            lastMagnitude = magnitude;
            long epochUs = System.currentTimeMillis() * 1000L - (SystemClock.elapsedRealtimeNanos() - event.timestamp) / 1000;
            bridge.nativeAccel(epochUs, px, py, pz, tap);
        } else {
            float[] matrix = new float[9], remapped = new float[9], angles = new float[3];
            SensorManager.getRotationMatrixFromVector(matrix, event.values);
            int axisX = SensorManager.AXIS_X, axisY = SensorManager.AXIS_Y;
            if (rotationMode == Surface.ROTATION_90) { axisX = SensorManager.AXIS_Y; axisY = SensorManager.AXIS_MINUS_X; }
            else if (rotationMode == Surface.ROTATION_180) { axisX = SensorManager.AXIS_MINUS_X; axisY = SensorManager.AXIS_MINUS_Y; }
            else if (rotationMode == Surface.ROTATION_270) { axisX = SensorManager.AXIS_MINUS_Y; axisY = SensorManager.AXIS_X; }
            SensorManager.remapCoordinateSystem(matrix, axisX, axisY, remapped);
            SensorManager.getOrientation(remapped, angles);
            int heading = Math.floorMod(Math.round(-angles[0] * 65536f / (2f * (float)Math.PI)), 65536);
            bridge.nativeCompass(heading, event.accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ? 0 :
                event.accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM ? 2 : 1);
        }
    }
    static int mg(float value) { return Math.max(-4000, Math.min(4000, Math.round(value * 1000f / SensorManager.GRAVITY_EARTH))); }
    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
    private void refreshAudio() {
        boolean record = visible && !constrained && !blocked && captureRequested && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (!record) {
            captureGeneration++;
            AudioRecord current = recorder;
            if (current != null) try { current.stop(); } catch (IllegalStateException ignored) {}
        } else if (!captureRunning) {
            captureRunning = true;
            int generation = ++captureGeneration;
            audio.execute(() -> capture(generation));
        }
        boolean play = visible && !blocked && playbackRequested;
        if (!play) {
            playbackGeneration++;
            AudioTrack current = player;
            if (current != null) try { current.pause(); current.flush(); } catch (IllegalStateException ignored) {}
        } else if (!playbackRunning) {
            playbackRunning = true;
            int generation = ++playbackGeneration;
            audio.execute(() -> playback(generation));
        }
    }
    private void capture(int generation) {
        AudioRecord local = null;
        try {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return;
            int size = Math.max(3200, AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
            local = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
            if (generation != captureGeneration || !visible || !captureRequested) return;
            recorder = local; local.startRecording();
            short[] samples = new short[320];
            long until = SystemClock.elapsedRealtime() + 120000;
            while (generation == captureGeneration && visible && captureRequested && SystemClock.elapsedRealtime() < until) {
                int count = local.read(samples, 0, samples.length, AudioRecord.READ_BLOCKING);
                if (count < 0) break;
                if (count > 0 && generation == captureGeneration) bridge.nativeCapture(samples, count);
            }
        } catch (RuntimeException error) { android.util.Log.w("PebbleAudio", "Microphone unavailable", error); }
        finally {
            if (local != null) local.release();
            recorder = null;
            main.post(() -> { captureRunning = false; if (generation != captureGeneration) refreshAudio(); });
        }
    }
    private void playback(int generation) {
        AudioTrack local = null;
        try {
            int size = Math.max(3200, AudioTrack.getMinBufferSize(16000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT));
            local = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()).setBufferSizeInBytes(size).build();
            if (generation != playbackGeneration || !visible || !playbackRequested) return;
            player = local; local.setVolume(volume); local.play();
            short[] samples = new short[320];
            while (generation == playbackGeneration && visible && playbackRequested) {
                int count = bridge.nativePlayback(samples);
                if (count == 0) { java.util.Arrays.fill(samples, (short)0); count = samples.length; }
                local.write(samples, 0, count, AudioTrack.WRITE_BLOCKING);
            }
        } catch (RuntimeException error) { android.util.Log.w("PebbleAudio", "Speaker unavailable", error); }
        finally {
            if (local != null) local.release();
            player = null;
            main.post(() -> { playbackRunning = false; if (generation != playbackGeneration) refreshAudio(); });
        }
    }
}
