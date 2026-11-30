package org.pebbleos.wear;

import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.*;
import android.os.Process;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** A native failure kills :firmware, leaving the Android UI and hardware owner alive. */
public final class FirmwareService extends Service implements NativeEngine.Events {
    static final int FRAME_BYTES = 260 * 260 * 4;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService input = Executors.newSingleThreadExecutor();
    private final AtomicBoolean installPending = new AtomicBoolean();
    private final AtomicBoolean framePosted = new AtomicBoolean();
    private FirmwareEngine engine;
    @Override public void onCreate() {
        super.onCreate();
        engine = BuildConfig.FULL_EMULATION ? new QemuEngine(this, this) : new NativeEngine(this);
    }
    private final Bitmap frame = Bitmap.createBitmap(260, 260, Bitmap.Config.ARGB_8888);
    private IFirmwareEvents events;
    private SharedMemory shared;
    private ByteBuffer pixels;
    private boolean booted, outstanding, dirty;
    private volatile boolean wanted;
    private long generation, nextFrame;
    private int restoreWorker=-1;
    private int frameInterval=50;
    private void emitState(String error) {
        if (events != null) try { events.state(engine.nativeReady(), engine.nativeIsParked(), Process.myPid(), error); }
        catch (RemoteException ignored) {}
    }
    private void boot() {
        input.execute(() -> {
            try {
                File dir = new File(getFilesDir(), "firmware");
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create firmware storage");
                if (!BuildConfig.FULL_EMULATION)
                    ResourceCache.prepare(this,dir,getString(R.string.firmware_resources_sha256));
                engine.nativeStart(dir.getAbsolutePath(),restoreWorker);
            } catch (IOException error) { main.post(() -> emitState(error.getMessage())); }
        });
    }
    private final IFirmware.Stub binder = new IFirmware.Stub() {
        @Override public void attach(SharedMemory memory, IFirmwareEvents callback) {
            main.post(() -> {
                if (events != null) { memory.close(); return; }
                try {
                    if (memory.getSize() != FRAME_BYTES) throw new IOException("Invalid framebuffer");
                    shared = memory; pixels = memory.mapReadWrite(); events = callback;
                    callback.asBinder().linkToDeath(() -> Process.killProcess(Process.myPid()), 0);
                    if (!booted) { booted = true; boot(); }
                    emitState("");
                } catch (Exception error) { try { callback.state(false, true, Process.myPid(), error.getMessage()); } catch (RemoteException ignored) {} }
            });
        }
        @Override public void refresh(int token) { engine.nativeRefresh(token); }
        @Override public void active(boolean value) { engine.nativeSetActive(value); }
        @Override public void frames(boolean value) { main.post(() -> { wanted = value; engine.framesWanted(value); if (wanted) { dirty = true; publish(); } }); }
        @Override public void frameInterval(int milliseconds) { main.post(() -> {
            frameInterval=Math.max(RenderPolicy.MIN_INTERVAL_MS,Math.min(1000,milliseconds)); engine.frameInterval(frameInterval);
        }); }
        @Override public void acknowledge(long value) { main.post(() -> { if (value == generation) { outstanding = false; publish(); } }); }
        @Override public void key(int key, boolean down) { if (key >= 0 && key <= 3) input.execute(() -> engine.nativeKey(key, down)); }
        @Override public void touch(boolean down, int x, int y) { input.execute(() -> engine.nativeTouch(down, Math.max(0, Math.min(259,x)), Math.max(0, Math.min(259,y)))); }
        @Override public void capabilities(int flags) { engine.nativeCapabilities(flags); }
        @Override public void accel(long time, int x, int y, int z, int tap) { engine.nativeAccel(time,x,y,z,tap); }
        @Override public void compass(int heading, int status) { engine.nativeCompass(heading,status); }
        @Override public void capture(byte[] samples, int count) {
            if (samples == null || count < 0 || count > 1024 || count*2 > samples.length) return;
            short[] pcm = new short[count];
            for (int i = 0; i < count; i++) pcm[i] = (short)((samples[2*i]&255) | (samples[2*i+1]<<8));
            engine.nativeCapture(pcm,count);
        }
        @Override public int playback(byte[] samples) {
            if (samples == null || samples.length > 2048) return 0;
            short[] pcm = new short[samples.length/2]; int count = engine.nativePlayback(pcm);
            for (int i = 0; i < count; i++) { samples[2*i] = (byte)pcm[i]; samples[2*i+1] = (byte)(pcm[i]>>8); }
            return count;
        }
        @Override public void snapshot(int[] b, long[] v, long[] t, int offset, boolean clock24) {
            if (b != null && v != null && t != null) engine.nativeSnapshot(b,v,t,offset,clock24);
        }
        @Override public void heartHistory(SharedMemory memory,int count) {receiveHistory(memory,count,false);}
        @Override public void stepHistory(SharedMemory memory,int count) {receiveHistory(memory,count,true);}
        @Override public void sleep(long[] spans) { engine.nativeSleep(spans); }
        @Override public void workouts(long[] spans) { engine.nativeWorkouts(spans); }
        @Override public void restoreSnooze(int id) { engine.nativeRestoreSnooze(id); }
        @Override public void stopWorker() { engine.nativeStopWorker(); }
        @Override public void launch(int id) { engine.nativeLaunch(id); }
        @Override public void idleWatchface(int token) { engine.idleWatchface(token); }
        @Override public boolean install(ParcelFileDescriptor archive) {
            if (archive == null) return false;
            if (!engine.nativeReady() || !installPending.compareAndSet(false,true)) { try { archive.close(); } catch (IOException ignored) {} return false; }
            input.execute(() -> {
                boolean success = false;
                try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(archive); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] bytes = new byte[16384]; int n;
                    while ((n = in.read(bytes)) != -1) {
                        if (out.size() + n > 8 * 1024 * 1024) throw new IOException("PBW exceeds 8 MB");
                        out.write(bytes,0,n);
                    }
                    success = engine.nativeInstall(out.toByteArray());
                } catch (IOException ignored) {}
                boolean result = success;
                if (!result) main.post(() -> finishInstall(false));
            });
            return true;
        }
        @Override public void terminate() { Process.killProcess(Process.myPid()); }
    };
    private void receiveHistory(SharedMemory memory,int count,boolean steps) {
        ByteBuffer buffer=null;
        try {
            if(memory==null || count<0 || count>(steps ? 129600:86400) || count%(steps ? 3:2)!=0 || memory.getSize()!=Math.max(8,count*8))return;
            buffer=memory.mapReadOnly();long[] history=new long[count];buffer.order(java.nio.ByteOrder.LITTLE_ENDIAN).asLongBuffer().get(history);
            if(steps)engine.nativeStepHistory(history);else engine.nativeHeartHistory(history);
        }catch(Exception ignored){}finally{if(buffer!=null)SharedMemory.unmap(buffer);if(memory!=null)memory.close();}
    }
    @Override public IBinder onBind(Intent intent) { restoreWorker=intent.getIntExtra("worker",-1); return binder; }
    @Override public void frame() {
        if(!wanted)return;
        if (framePosted.compareAndSet(false,true)) main.post(() -> { framePosted.set(false); dirty = true; publish(); });
    }
    private void publish() {
        if (!wanted || outstanding || !dirty || pixels == null || events == null) return;
        // QEMU already paces frame requests. Only the native engine needs a delivery cap.
        long delay = BuildConfig.FULL_EMULATION ? 0 : nextFrame - SystemClock.elapsedRealtime();
        if (delay > 0) { main.removeCallbacks(publishFrame); main.postDelayed(publishFrame, delay); return; }
        long copied = engine.copyFrame(frame, pixels, generation);
        if (copied == 0) return;
        dirty = false;
        if (copied == generation) return;
        generation = copied; outstanding = true;
        if (!BuildConfig.FULL_EMULATION) nextFrame = SystemClock.elapsedRealtime() + frameInterval;
        try { events.frame(generation); } catch (RemoteException ignored) {}
    }
    private final Runnable publishFrame = this::publish;
    private void finishInstall(boolean result) {
        installPending.set(false);
        if (events != null) try { events.installed(result); } catch (RemoteException ignored) {}
    }
    @Override public void request(int kind, int value) {
        main.post(() -> {
            if (kind == 23) { finishInstall(value != 0); return; }
            if (kind == 20 || kind == 21) { emitState(""); return; }
            if (events != null) try { events.request(kind,value); } catch (RemoteException ignored) {}
        });
    }
    @Override public void failed(String error) { main.post(() -> emitState(error)); }
    @Override public void onDestroy() {
        engine.close();
        if (pixels != null) SharedMemory.unmap(pixels);
        if (shared != null) shared.close();
        input.shutdownNow(); super.onDestroy(); Process.killProcess(Process.myPid());
    }
}
