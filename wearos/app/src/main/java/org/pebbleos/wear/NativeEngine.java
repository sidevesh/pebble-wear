package org.pebbleos.wear;

import android.graphics.Bitmap;

/** JNI exists only in the private firmware process. */
final class NativeEngine extends FirmwareEngine {
    static { System.loadLibrary("pebbleos"); }
    private final Events events;
    NativeEngine(Events events) { this.events = events; }
    @SuppressWarnings("unused") private void onFrame() { events.frame(); }
    @SuppressWarnings("unused") private void onHostRequest(int kind, int value) { events.request(kind, value); }
    native void nativeStart(String directory, int worker);
    native boolean nativeReady();
    native void nativeStepHistory(long[] history);
    native void nativeHeartHistory(long[] history);
    native void nativeSleep(long[] spans);
    native void nativeWorkouts(long[] spans);
    native void nativeRestoreSnooze(int id);
    native void nativeLaunch(int id);
    native void nativeStopWorker();
    native void nativeCapabilities(int flags);
    native void nativeAccel(long timestampUs, int x, int y, int z, int tap);
    native void nativeCompass(int heading, int status);
    native void nativeCapture(short[] samples, int count);
    native int nativePlayback(short[] samples);
    native void nativeSnapshot(int[] battery, long[] values, long[] timestamps, int utcOffset, boolean clock24);
    native void nativeRefresh(int token);
    native void nativeSetActive(boolean active);
    native boolean nativeIsParked();
    native long nativeCopyFrame(Bitmap bitmap);
    native void nativeKey(int key, boolean down);
    native void nativeTouch(boolean down, int x, int y);
    native boolean nativeInstall(byte[] pbw);
}
