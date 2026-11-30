package org.pebbleos.wear;

import android.graphics.Bitmap;
import java.nio.ByteBuffer;

/** Identical host surface for the native checkpoint and the full ARM guest. */
abstract class FirmwareEngine implements AutoCloseable {
    interface Events {
        void frame();
        void request(int kind, int value);
        default void failed(String error) {}
    }
    void framesWanted(boolean wanted) {}
    void frameInterval(int milliseconds) {}
    abstract void nativeStart(String directory, int worker);
    abstract boolean nativeReady();
    abstract void nativeStepHistory(long[] history);
    abstract void nativeHeartHistory(long[] history);
    abstract void nativeSleep(long[] spans);
    abstract void nativeWorkouts(long[] spans);
    abstract void nativeRestoreSnooze(int id);
    abstract void nativeLaunch(int id);
    void idleWatchface(int token) {}
    abstract void nativeStopWorker();
    abstract void nativeCapabilities(int flags);
    abstract void nativeAccel(long timestampUs, int x, int y, int z, int tap);
    abstract void nativeCompass(int heading, int status);
    abstract void nativeCapture(short[] samples, int count);
    abstract int nativePlayback(short[] samples);
    abstract void nativeSnapshot(int[] battery, long[] values, long[] timestamps, int utcOffset, boolean clock24);
    abstract void nativeRefresh(int token);
    abstract void nativeSetActive(boolean active);
    abstract boolean nativeIsParked();
    abstract long nativeCopyFrame(Bitmap bitmap);
    long copyFrame(Bitmap scratch, ByteBuffer destination, long previous) {
        long generation = nativeCopyFrame(scratch);
        if (generation != 0 && generation != previous) {
            destination.position(0);
            scratch.copyPixelsToBuffer(destination);
        }
        return generation;
    }
    abstract void nativeKey(int key, boolean down);
    abstract void nativeTouch(boolean down, int x, int y);
    abstract boolean nativeInstall(byte[] pbw);
    @Override public void close() {}
}
