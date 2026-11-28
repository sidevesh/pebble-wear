package org.pebbleos.wear;
import android.os.SharedMemory;
import android.os.ParcelFileDescriptor;
import org.pebbleos.wear.IFirmwareEvents;
interface IFirmware {
    oneway void attach(in SharedMemory memory, IFirmwareEvents events);
    oneway void refresh(int token);
    oneway void active(boolean enabled);
    oneway void frames(boolean enabled);
    oneway void frameInterval(int milliseconds);
    oneway void acknowledge(long generation);
    oneway void key(int key, boolean down);
    oneway void touch(boolean down, int x, int y);
    oneway void capabilities(int flags);
    oneway void accel(long timestamp, int x, int y, int z, int tap);
    oneway void compass(int heading, int status);
    oneway void capture(in byte[] samples, int count);
    int playback(out byte[] samples);
    oneway void snapshot(in int[] battery, in long[] values, in long[] timestamps, int offset, boolean clock24);
    oneway void stepHistory(in SharedMemory memory, int count);
    oneway void heartHistory(in SharedMemory memory, int count);
    oneway void sleep(in long[] spans);
    oneway void workouts(in long[] spans);
    oneway void restoreSnooze(int id);
    oneway void launch(int id);
    oneway void stopWorker();
    boolean install(in ParcelFileDescriptor archive);
    oneway void terminate();
}
