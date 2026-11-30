package org.pebbleos.wear;

import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.widget.Toast;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.concurrent.*;

/** Android-side owner. No native library is loaded in the UI/health/phone process. */
final class RuntimeBridge {
    static final RuntimeBridge INSTANCE = new RuntimeBridge();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Object historyLock = new Object();
    private long[] heartHistory = new long[0], stepHistory = new long[0];
    private final Object installLock = new Object();
    private CompletableFuture<Boolean> pendingInstall;
    private final Object frameLock = new Object();
    private final Bitmap cached = Bitmap.createBitmap(260,260,Bitmap.Config.ARGB_8888);
    private final Canvas copyCanvas = new Canvas();
    private volatile IFirmware remote;
    private volatile boolean ready, parked = true;
    private volatile int pid;
    private volatile long generation;
    private volatile String status = "Starting Pebble…";
    private Context context;
    private SharedMemory shared;
    private ByteBuffer pixels;
    private HardwareBroker hardware;
    private Vibrator vibrator;
    private PowerManager.WakeLock wake;
    private Runnable frameListener;
    private ServiceConnection connection;
    private boolean requested, uiActive, bound, blocked;
    private volatile boolean desiredActive;
    private volatile boolean continuous;
    private volatile int epoch;
    private int capabilities, pendingSnooze = -1;
    private int[] battery;
    private long[] values, timestamps, sleep, workouts;
    private int offset;
    private boolean clock24;
    private long leaseUntil, installUntil, bootUntil;
    private EventLease idleWatchfaceLease;
    private Runnable idleWatchfaceFinished;
    private int idleWatchfaceToken;
    private long idleWatchfaceStarted, lastIdleWatchfaceMs;
    private int idleWatchfaceCompleted, idleWatchfaceTimeouts;
    private long warmResumeStarted = -1, lastWarmResumeMs;
    private final Runnable timeoutIdleWatchface = () -> finishIdleWatchface(false, true);
    private EventLease ambientLease;
    private int ambientToken;
    private long ambientStarted, ambientBaseline, ambientCompleted, ambientCaptures, lastAmbientMs;
    private AmbientFrameStore ambientStore;
    private final Runnable finishAmbient=this::finishAmbient;
    private final Runnable timeoutAmbient=()->endAmbient(false);
    private void finishAmbient() { endAmbient(true); }
    private void endAmbient(boolean completed) {
        main.removeCallbacks(finishAmbient);main.removeCallbacks(timeoutAmbient);
        if(ambientLease==null)return;
        lastAmbientMs=SystemClock.elapsedRealtime()-ambientStarted;
        if(completed) {
            ambientCompleted++;
            long now = SystemClock.elapsedRealtime();
            if (ambientStore.reserveSave(now)) {
                Bitmap image;
                synchronized (frameLock) { image = cached.copy(Bitmap.Config.ARGB_8888, false); }
                io.execute(() -> ambientStore.save(image));
            }
        }
        EventLease previous=ambientLease;ambientLease=null;previous.close();updateFrames();
    }
    void cancelAmbient() { onMain(()->endAmbient(false)); }
    void refreshInteractiveClock() {
        if (uiActive && ready) command(service -> service.refresh(0));
    }
    boolean captureAmbient() {
        if (context == null || !ready || ambientLease != null) return false;
        PowerManager power = context.getSystemService(PowerManager.class);
        if (power.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_SEVERE) return false;
        ambientCaptures++;
        ambientStarted = SystemClock.elapsedRealtime();
        ambientBaseline = generation;
        ambientLease = scopedLease(600);
        updateFrames();
        int token = ++ambientToken;
        command(service -> { service.frameInterval(100); service.refresh(token); });
        main.postDelayed(timeoutAmbient,600);
        return true;
    }
    private void ambientFrame() {
        if(ambientLease==null || generation==ambientBaseline)return;
        main.removeCallbacks(finishAmbient);
        long delay=Math.max(40,120-(SystemClock.elapsedRealtime()-ambientStarted));
        main.postDelayed(finishAmbient,delay);
    }
    private volatile long backgroundDeadline;
    private int backgroundJobs;
    private final java.util.Map<Object,Long> scopedLeases=new java.util.HashMap<>();
    interface EventLease extends AutoCloseable { @Override void close(); }
    EventLease backgroundLease() {
        onMain(()->backgroundJobs++);
        EventLease lease=scopedLease(20000);
        return ()->onMain(()-> { lease.close(); backgroundJobs--; refreshBackground(); });
    }
    EventLease scopedLease(long milliseconds) {
        Object token=new Object();
        onMain(()-> { scopedLeases.put(token,SystemClock.elapsedRealtime()+Math.max(1,Math.min(30000,milliseconds))); updatePower(); });
        return ()->onMain(()-> { scopedLeases.remove(token); updatePower(); });
    }
    private final java.util.concurrent.atomic.AtomicLong incomingLease = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicBoolean leasePosted = new java.util.concurrent.atomic.AtomicBoolean();
    private final Runnable expireLease = this::updatePower;
    private final Runnable reconnect = this::bind;
    interface Command { void run(IFirmware service) throws RemoteException; }
    private void command(Command command) {
        IFirmware service = remote;
        if (service != null) try { command.run(service); }
        catch (RemoteException error) { main.post(() -> { if (service == remote) failed("Firmware connection lost"); }); }
    }
    private void onMain(Runnable task) { if (Looper.myLooper() == main.getLooper()) task.run(); else main.post(task); }
    void start(Context supplied) throws IOException {
        onMain(() -> {
            if (context == null) {
                context = supplied.getApplicationContext();
                ambientStore=new AmbientFrameStore(context);
                io.execute(()-> {Bitmap image=ambientStore.load();if(image!=null)main.post(()-> {
                    synchronized(frameLock) { if(generation==0) {copyCanvas.setBitmap(cached);copyCanvas.drawBitmap(image,0,0,null);generation=1;} }
                    image.recycle();redraw();
                });});
                wake = context.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Pebble:boundedEvent");
                wake.setReferenceCounted(false);
                vibrator = context.getSystemService(Vibrator.class);
                hardware = new HardwareBroker(context,this);
                HostServices.attach(context,this);
            }
            requested = true;
            if (!bound && !blocked) bind();
        });
    }
    boolean started() { return ready; }
    String diagnostics() { return "pid=" + pid + ", state=" + status + ", continuous=" + continuous + ", workerDeadline="+backgroundDeadline+", backgroundJobs="+backgroundJobs+", ambientCaptures="+ambientCaptures+", ambientCompleted="+ambientCompleted+", lastAmbientMs="+lastAmbientMs+", idleWatchfaceCompleted="+idleWatchfaceCompleted+", idleWatchfaceTimeouts="+idleWatchfaceTimeouts+", lastIdleWatchfaceMs="+lastIdleWatchfaceMs+", lastWarmResumeMs="+lastWarmResumeMs+", " + (hardware == null ? "hardware unavailable" : hardware.diagnostics()); }
    String status() { return status; }
    int firmwarePid() { return pid; }
    private void updateFrames() {command(service->service.frames(frameListener!=null && (uiActive || ambientLease!=null)));}
    void listen(Runnable listener) { onMain(() -> { frameListener = listener; updateFrames(); if (listener != null) listener.run(); }); }
    private void redraw() { if (frameListener != null) frameListener.run(); }
    private void bind() {
        if (context == null || bound || blocked || !requested) return;
        var recovery=context.getSharedPreferences("recovery",0);
        long first=recovery.getLong("first",0), now=System.currentTimeMillis();
        if(first>0 && (now<first || now-first>300000)) recovery.edit().clear().apply();
        status = "Starting Pebble…"; redraw();
        int session = ++epoch;
        connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                if (session != epoch) return;
                remote = IFirmware.Stub.asInterface(binder);
                try {
                    shared = SharedMemory.create("PebbleFrame",FirmwareService.FRAME_BYTES);
                    pixels = shared.mapReadOnly();
                    remote.attach(shared, new IFirmwareEvents.Stub() {
                        @Override public void frame(long version) {
                            synchronized (frameLock) {
                                if (session != epoch || pixels == null) return;
                                pixels.position(0); cached.copyPixelsFromBuffer(pixels); generation = ((long)session<<32) | (version & 0xffffffffL);
                            }
                            command(s -> s.acknowledge(version));
                            main.post(() -> { if (session == epoch) {ambientFrame();redraw();} });
                        }
                        @Override public void state(boolean running, boolean sleeping, int process, String error) {
                            main.post(() -> {
                                if (session != epoch) return;
                                ready = running; parked = sleeping; pid = process;
                                if (running && !sleeping && warmResumeStarted >= 0) {
                                    lastWarmResumeMs = SystemClock.elapsedRealtime() - warmResumeStarted;
                                    warmResumeStarted = -1;
                                }
                                if(running && bootUntil>0) { bootUntil=0; updatePower(); }
                                if (error != null && !error.isEmpty()) { failed(error); return; }
                                status = running ? sleeping ? "Sleeping" : "Running" : "Booting Pebble…";
                                redraw();
                            });
                        }
                        @Override public void request(int kind, int value) { onHostRequest(session, kind, value); }
                        @Override public void installed(boolean success) { main.post(() -> { if (session == epoch) {
                            synchronized (installLock) { if (pendingInstall != null) pendingInstall.complete(success); }
                            toast(success ? "PBW installed" : "PBW installation failed; firmware may be busy");
                        } }); }
                    });
                    if (hardware != null) hardware.active(uiActive);
                    if (!uiActive) bootUntil=SystemClock.elapsedRealtime()+12000;
                    remote.capabilities(capabilities);
                    if (battery != null) remote.snapshot(battery,values,timestamps,offset,clock24);
                    synchronized (historyLock) { sendHeartHistory(heartHistory); sendHistory(stepHistory,true); }
                    remote.sleep(sleep);
                    remote.workouts(workouts);
                    remote.frames(frameListener != null && (uiActive || ambientLease!=null));
                    renderPolicyChanged();
                    updatePower(); remote.active(desiredActive);
                    if (pendingSnooze >= 0) { remote.restoreSnooze(pendingSnooze); pendingSnooze = -1; }
                    int failures = context.getSharedPreferences("recovery",0).getInt("failures",0);
                    int lastApp = context.getSharedPreferences("runtime",0).getInt("lastApp",-1);
                    if (lastApp > 0 && failures < 2) remote.launch(lastApp);
                } catch (Exception error) { failed("Cannot initialize firmware: " + error.getMessage()); }
            }
            @Override public void onServiceDisconnected(ComponentName name) { if (session == epoch) failed("Firmware stopped unexpectedly"); }
            @Override public void onBindingDied(ComponentName name) { if (session == epoch) failed("Firmware binding lost"); }
            @Override public void onNullBinding(ComponentName name) { if (session == epoch) failed("Firmware service unavailable"); }
        };
        bound = context.bindService(new Intent(context,FirmwareService.class).putExtra("worker",context.getSharedPreferences("recovery",0).getInt("failures",0)<2 ? context.getSharedPreferences("runtime",0).getInt("worker",-1) : -1),connection,Context.BIND_AUTO_CREATE);
        if (!bound) failed("Could not bind firmware service");
    }
    private void releaseConnection() {
        warmResumeStarted = -1;
        cancelIdleWatchface();
        endAmbient(false);
        synchronized (installLock) { if (pendingInstall != null) pendingInstall.complete(false); }
        backgroundDeadline=0; bootUntil=0; if(context!=null) BackgroundJobs.schedule(context,0);
        ++epoch; remote = null; ready = false; parked = true; pid = 0;
        if (hardware != null) hardware.reset();
        if (vibrator != null) vibrator.cancel();
        if (bound) { try { context.unbindService(connection); } catch (IllegalArgumentException ignored) {} bound = false; }
        synchronized (frameLock) { if (pixels != null) { SharedMemory.unmap(pixels); pixels = null; } }
        if (shared != null) { shared.close(); shared = null; }
    }
    private void failed(String reason) {
        WatchLink.closeAll();
        releaseConnection();
        var prefs = context.getSharedPreferences("recovery",0);
        long now = System.currentTimeMillis(), first = prefs.getLong("first",0);
        int count = now < first || now-first > 300000 ? 1 : prefs.getInt("failures",0)+1;
        prefs.edit().putLong("first",count == 1 ? now : first).putInt("failures",count).apply();
        blocked = count >= 3;
        if (blocked) GuestSessionService.pause(context);
        status = blocked ? "Tap to restart safely." : "Recovering Pebble…";
        android.util.Log.w("PebbleRecovery",reason);
        main.removeCallbacks(reconnect);
        if (!blocked && (desiredActive || uiActive || RuntimeService.enabled(context) || SystemClock.elapsedRealtime() < leaseUntil))
            main.postDelayed(reconnect, count * 1000L);
        redraw();
    }
    boolean recoveryBlocked() { return blocked; }
    void retry() {
        onMain(() -> {
            context.getSharedPreferences("recovery",0).edit().clear().apply();
            context.getSharedPreferences("runtime",0).edit().remove("lastApp").remove("worker").apply();
            blocked = false; main.removeCallbacks(reconnect);
            IFirmware previous = remote;
            if (previous != null) try { previous.terminate(); } catch (RemoteException ignored) {}
            releaseConnection(); lease(12000); bind();
        });
    }
    void stopWorker() { command(IFirmware::stopWorker); }
    boolean returnToWatchface(Runnable finished) {
        if (!BuildConfig.FULL_EMULATION || !ready || blocked || remote == null) return false;
        if (idleWatchfaceLease != null) return true;
        if (idleWatchfaceToken == Integer.MAX_VALUE) idleWatchfaceToken = 0;
        int token = ++idleWatchfaceToken;
        idleWatchfaceFinished = finished;
        idleWatchfaceStarted = SystemClock.elapsedRealtime();
        idleWatchfaceLease = scopedLease(2000);
        command(service -> service.idleWatchface(token));
        main.postDelayed(timeoutIdleWatchface, 2000);
        return true;
    }
    boolean returningToWatchface() { return idleWatchfaceLease != null; }
    void cancelIdleWatchface() { finishIdleWatchface(false, false); }
    private void finishIdleWatchface(boolean completed, boolean timedOut) {
        if (idleWatchfaceLease == null) return;
        main.removeCallbacks(timeoutIdleWatchface);
        EventLease lease = idleWatchfaceLease;
        Runnable finished = idleWatchfaceFinished;
        idleWatchfaceLease = null;
        idleWatchfaceFinished = null;
        if (completed || timedOut) {
            lastIdleWatchfaceMs = SystemClock.elapsedRealtime() - idleWatchfaceStarted;
            if (completed) idleWatchfaceCompleted++;
            else idleWatchfaceTimeouts++;
            finished.run(); // Let a visible ambient capture take over before releasing the CPU.
        }
        lease.close();
    }
    void crashForTest() { command(IFirmware::terminate); }
    private void onHostRequest(int session, int kind, int value) {
        main.post(() -> {
            if (session != epoch) return;
            if (kind == 30) {
                if (value == idleWatchfaceToken) finishIdleWatchface(true, false);
                return;
            }
            if(kind==29) {
                if(ambientLease!=null && value==ambientToken) {
                    main.removeCallbacks(finishAmbient);
                    main.postDelayed(finishAmbient,140);
                }
                return;
            }
            if (kind == 28) { context.getSharedPreferences("runtime",0).edit().putInt("worker",value).apply(); return; }
            if (kind == 26) { backgroundDeadline = value; refreshBackground(); return; }
            if (kind == 25) { context.getSharedPreferences("runtime",0).edit().remove("lastApp").apply(); return; }
            if (kind == 22) { if (hardware != null) hardware.ownerChanged(); context.getSharedPreferences("runtime",0).edit().putInt("lastApp",value).apply(); return; }
            if (kind >= 10 && kind <= 12) {
                AlarmBridge.schedule(context, kind, value);
                if ((kind == 10 || kind == 12) && value > System.currentTimeMillis() / 1000) {
                    WatchPermissions.queue(context, WatchPermissions.ALARMS);
                    WatchPermissions.queue(context, WatchPermissions.NOTIFICATIONS);
                }
                return;
            }
            if (kind == 16) { context.getSharedPreferences("deadlines", 0).edit().putInt("snoozeId", value).apply(); return; }
            if (kind == 14 || kind == 15) {
                context.getSharedPreferences("deadlines", 0).edit().putInt("flags" + (kind == 14 ? 10 : 12), value & 3).apply(); return;
            }
            if (kind == 13) { AlarmBridge.dismiss(context); return; }
            if (kind >= 2 && kind <= 8 && hardware != null) {
                if (kind == 5 && value > 0 && uiActive) WatchPermissions.queue(context, WatchPermissions.MICROPHONE);
                hardware.request(kind, value);
                return;
            }
            if (kind != 1 || vibrator == null) return;
            if (value <= 0 || !desiredActive) vibrator.cancel();
            else vibrator.vibrate(VibrationEffect.createOneShot(1000,
                    vibrator.hasAmplitudeControl() ? Math.max(1, Math.min(255, value * 255 / 100)) :
                    VibrationEffect.DEFAULT_AMPLITUDE));
        });
    }

    boolean backgroundProgressed(long previous) { return backgroundDeadline>0 && backgroundDeadline!=previous; }
    void refreshBackground() { onMain(()-> { if(context!=null && backgroundJobs==0) BackgroundJobs.schedule(context,uiActive || continuous ? 0 : backgroundDeadline); }); }
    boolean continuous() { return continuous; }
    void continuous(boolean value) { onMain(() -> {
        if (value && blocked) { GuestSessionService.pause(context); return; }
        continuous=value; refreshBackground(); updatePower();
    }); }
    void resourcesChanged() { onMain(() -> { if (hardware != null) hardware.budgetChanged(); renderPolicyChanged(); }); }
    void renderPolicyChanged() {
        onMain(() -> {
            if(context==null)return;
            PowerManager power=context.getSystemService(PowerManager.class);
            int interval=uiActive ? RenderPolicy.interval(context.getSharedPreferences("runtime",0).getString("renderMode",RenderPolicy.DEFAULT_MODE),power.isPowerSaveMode(),power.getCurrentThermalStatus()):100;
            command(s->s.frameInterval(interval));redraw();
        });
    }
    void active(boolean value) { onMain(() -> {
        if (uiActive != value) {
            warmResumeStarted = value && ready && parked ? SystemClock.elapsedRealtime() : -1;
        }
        uiActive = value;
        if (value) updatePower();
        updateFrames();
        if (value) renderPolicyChanged();
        refreshBackground();
        if (hardware != null) hardware.active(value);
        if (!value) updatePower();
        if (value && remote == null && !bound && !blocked) bind();
    }); }
    void lease(long milliseconds) {
        long until = SystemClock.elapsedRealtime()+Math.max(1,Math.min(30000,milliseconds));
        incomingLease.accumulateAndGet(until,Math::max);
        if (Looper.myLooper() == main.getLooper()) applyLease();
        else if (leasePosted.compareAndSet(false,true)) main.post(this::applyLease);
    }
    private void applyLease() {
        leasePosted.set(false);
        leaseUntil = Math.max(leaseUntil,incomingLease.getAndSet(0));
        updatePower();
    }
    private void updatePower() {
        long now=SystemClock.elapsedRealtime();
        scopedLeases.values().removeIf(until->until<=now);
        long until=Math.max(Math.max(leaseUntil,installUntil),bootUntil);
        for(long deadline:scopedLeases.values()) until=Math.max(until,deadline);
        long remaining=until-now;
        boolean leased = remaining > 0;
        main.removeCallbacks(expireLease);
        if (leased) {
            if (wake != null) wake.acquire(remaining+500);
            main.postDelayed(expireLease,remaining);
        } else if (wake != null && wake.isHeld()) wake.release();
        boolean value = uiActive || leased || continuous;
        if (value != desiredActive) {
            desiredActive = value;
            if (!value && vibrator != null) vibrator.cancel();
            command(s -> s.active(value));
        }
    }
    void key(int key, boolean down) { command(s -> s.key(key,down)); }
    void touch(boolean down, int x, int y) { command(s -> s.touch(down,x,y)); }
    boolean eventLeaseActive() {return wake!=null && wake.isHeld();}
    boolean nativeReady() { return ready; }
    boolean nativeIsParked() { return parked; }
    void nativeSetActive(boolean value) { active(value); }
    void nativeHeartHistory(long[] history) {
        if (history == null || history.length > 86400 || history.length%2 != 0) return;
        synchronized (historyLock) {
            if (java.util.Arrays.equals(history,heartHistory)) return;
            heartHistory = history.clone(); sendHeartHistory(heartHistory);
        }
    }
    void nativeStepHistory(long[] history) {
        if(history==null || history.length>129600 || history.length%3!=0)return;
        synchronized(historyLock) {if(java.util.Arrays.equals(history,stepHistory))return;stepHistory=history.clone();sendHistory(stepHistory,true);}
    }
    private void sendHeartHistory(long[] history) {sendHistory(history,false);}
    private void sendHistory(long[] history,boolean steps) {
        io.execute(() -> {
            SharedMemory memory = null; ByteBuffer buffer = null;
            try {
                memory = SharedMemory.create("PebbleHeartHistory",Math.max(8,history.length*8));
                buffer = memory.mapReadWrite(); buffer.order(java.nio.ByteOrder.LITTLE_ENDIAN).asLongBuffer().put(history);
                SharedMemory.unmap(buffer); buffer = null;
                memory.setProtect(android.system.OsConstants.PROT_READ);
                SharedMemory immutable = memory; command(s -> {if(steps)s.stepHistory(immutable,history.length);else s.heartHistory(immutable,history.length);});
            } catch (android.system.ErrnoException ignored) {}
            finally { if (buffer != null) SharedMemory.unmap(buffer); if (memory != null) memory.close(); }
        });
    }
    void nativeSleep(long[] spans) { onMain(() -> { if(java.util.Arrays.equals(sleep,spans))return; sleep = spans == null ? null : spans.clone(); command(s -> s.sleep(sleep)); }); }
    void nativeRestoreSnooze(int id) { onMain(() -> { if (remote == null) pendingSnooze = id; else command(s -> s.restoreSnooze(id)); }); }
    void nativeCapabilities(int flags) { capabilities = flags; command(s -> s.capabilities(flags)); }
    void nativeAccel(long time, int x, int y, int z, int tap) { command(s -> s.accel(time,x,y,z,tap)); }
    void nativeCompass(int heading, int status) { command(s -> s.compass(heading,status)); }
    void nativeCapture(short[] samples, int count) {
        if (count < 0 || count > 1024 || count > samples.length) return;
        byte[] bytes = new byte[count*2];
        for (int i = 0; i < count; i++) { bytes[2*i] = (byte)samples[i]; bytes[2*i+1] = (byte)(samples[i]>>8); }
        command(s -> s.capture(bytes,count));
    }
    int nativePlayback(short[] samples) {
        IFirmware service = remote;
        if (service != null && samples.length <= 1024) try {
            byte[] bytes = new byte[samples.length*2]; int count = service.playback(bytes);
            for (int i = 0; i < count; i++) samples[i] = (short)((bytes[2*i]&255) | (bytes[2*i+1]<<8));
            return count;
        } catch (RemoteException ignored) {}
        return 0;
    }
    void nativeWorkouts(long[] spans) { onMain(() -> { if(java.util.Arrays.equals(workouts,spans))return; workouts=spans==null ? null:spans.clone(); command(s->s.workouts(workouts)); }); }
    void hostHealthSnapshot(long[] v,long[] t,int zone,boolean style) {
        onMain(()->nativeSnapshot(HostServices.batterySnapshot(),v,t,zone,style));
    }
    void batteryChanged(int[] b) { onMain(()-> {
        if(java.util.Arrays.equals(battery,b))return;
        battery=b.clone();if(values!=null)command(s->s.snapshot(battery,values,timestamps,offset,clock24));
    }); }
    void nativeSnapshot(int[] b, long[] v, long[] t, int zone, boolean style) {
        onMain(() -> { if(java.util.Arrays.equals(battery,b)&&java.util.Arrays.equals(values,v)&&java.util.Arrays.equals(timestamps,t)&&offset==zone&&clock24==style)return; battery = b.clone(); values = v.clone(); timestamps = t.clone(); offset = zone; clock24 = style;
            command(s -> s.snapshot(battery,values,timestamps,offset,clock24)); });
    }
    long nativeCopyFrame(Bitmap destination) { return copyFrame(destination,-1); }
    long copyFrame(Bitmap destination,long previous) {
        synchronized(frameLock) {
            if(previous!=generation) {copyCanvas.setBitmap(destination);copyCanvas.drawBitmap(cached,0,0,null);}
            return generation;
        }
    }
    boolean nativeInstall(byte[] archive) {
        CompletableFuture<Boolean> result = installAsync(archive);
        return !result.isDone() || result.getNow(false);
    }
    CompletableFuture<Boolean> installAsync(byte[] archive) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        synchronized (installLock) {
            if (archive == null || archive.length > 8*1024*1024 || !ready || remote == null ||
                (pendingInstall != null && !pendingInstall.isDone())) { result.complete(false); return result; }
            pendingInstall = result;
            onMain(() -> {
                if (result.isDone()) return;
                installUntil = SystemClock.elapsedRealtime()+120000;
                updatePower();
                main.postDelayed(() -> result.complete(false),120000);
            });
            result.whenComplete((success,error) -> onMain(() -> {
                synchronized (installLock) { if (pendingInstall == result) installUntil = 0; }
                updatePower();
            }));
            try {
                ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                boolean accepted;
                try (ParcelFileDescriptor read = pipe[0]) { accepted = remote.install(read); }
                if (!accepted) { pipe[1].close(); result.complete(false); return result; }
                byte[] bytes = archive.clone();
                io.execute(() -> { try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) { out.write(bytes); }
                    catch (IOException error) { result.complete(false); } });
            } catch (IOException | RemoteException error) { result.complete(false); }
        }
        return result;
    }
    void install(Context supplied, Uri uri) {
        Context app = supplied.getApplicationContext();
        io.execute(() -> {
            try (InputStream in = app.getContentResolver().openInputStream(uri); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                if (in == null) throw new IOException("Cannot open file");
                byte[] bytes = new byte[16384]; int count;
                while ((count = in.read(bytes)) != -1) { if (out.size()+count > 8*1024*1024) throw new IOException("PBW exceeds 8 MB"); out.write(bytes,0,count); }
                if (!nativeInstall(out.toByteArray())) main.post(() -> toast("Firmware not ready or installer busy; try again"));
            } catch (IOException error) { main.post(() -> toast(error.getMessage())); }
        });
    }
    private void toast(String text) { if (context != null) Toast.makeText(context,text,Toast.LENGTH_LONG).show(); }
}
