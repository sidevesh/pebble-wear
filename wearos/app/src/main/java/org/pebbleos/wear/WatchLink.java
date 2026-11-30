package org.pebbleos.wear;

import android.util.Log;
import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.wearable.*;
import org.pebbleos.bridge.WatchOptions;
import org.pebbleos.bridge.Wire;
import java.io.*;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.*;

/** Data Layer does Bluetooth/Wi-Fi reconnection; a protocol frame grants a short wake lease. */
public final class WatchLink extends WearableListenerService {
    private static final ExecutorService io = Executors.newCachedThreadPool();
    private static final ExecutorService options = Executors.newSingleThreadExecutor();
    private static final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private static final Set<Runnable> links = ConcurrentHashMap.newKeySet();
    private static final java.util.concurrent.atomic.AtomicBoolean importing = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean connected = new java.util.concurrent.atomic.AtomicBoolean();
    static void closeAll() {
        for (Runnable close : links) close.run();
        for (Socket socket : sockets) try { socket.close(); } catch (IOException ignored) {}
    }
    @Override public Task<byte[]> onRequest(String nodeId, String path, byte[] bytes) {
        if (!WatchOptions.PATH.equals(path) || bytes == null || bytes.length > 2048) return null;
        return Tasks.call(options, () -> applyOptions(this, DataMap.fromByteArray(bytes)).toByteArray());
    }

    static DataMap applyOptions(android.content.Context context, DataMap request) throws IOException {
        var prefs = context.getSharedPreferences(RuntimeService.PREFS, MODE_PRIVATE);
        var runtime = RuntimeBridge.INSTANCE;
        switch (request.getString(WatchOptions.COMMAND, "")) {
            case "read" -> { }
            case WatchOptions.CONNECTION -> {
                boolean enabled = request.getBoolean(WatchOptions.CONNECTION);
                RuntimeService.enable(context, enabled);
                if (enabled) WatchPermissions.queue(context, WatchPermissions.NOTIFICATIONS);
            }
            case WatchOptions.REVIEW_PERMISSIONS -> WatchPermissions.queue(context, WatchPermissions.REVIEW);
            case WatchOptions.DISPLAY -> {
                String mode = request.getString(WatchOptions.DISPLAY);
                if (!WatchOptions.validDisplay(mode)) throw new IllegalArgumentException("Unknown display mode");
                prefs.edit().putString(WatchOptions.DISPLAY, mode).apply();
                if (runtime.started()) runtime.renderPolicyChanged();
            }
            case WatchOptions.KEEP_RUNNING -> {
                boolean keep = request.getBoolean(WatchOptions.KEEP_RUNNING);
                prefs.edit().putBoolean(WatchOptions.KEEP_RUNNING, keep).apply();
                if (!keep) GuestSessionService.pause(context);
            }
            case "pause" -> GuestSessionService.pause(context);
            case "stopWorker" -> runtime.stopWorker();
            case "restart" -> {
                runtime.start(context);
                runtime.retry();
            }
            case "clearHealth" -> {
                try (HealthStore store = new HealthStore(context)) { store.clear(); }
                HostServices.changed();
            }
            default -> throw new IllegalArgumentException("Unknown watch option");
        }
        DataMap reply = new DataMap();
        reply.putString(WatchOptions.DISPLAY, prefs.getString(WatchOptions.DISPLAY, RenderPolicy.DEFAULT_MODE));
        reply.putBoolean(WatchOptions.KEEP_RUNNING, GuestSessionService.keepRunning(context));
        reply.putBoolean(WatchOptions.CONNECTION, RuntimeService.enabled(context));
        return reply;
    }
    @Override public void onDataChanged(DataEventBuffer events) {
        for(DataEvent event:events) if(event.getType()==DataEvent.TYPE_DELETED && "/pebble/health/v2".equals(event.getDataItem().getUri().getPath())) {
            try(HealthStore store=new HealthStore(this)) { store.clearLegacyPhone(); } HostServices.changed();
        }
        for (DataEvent event : events) if ("/pebble/health/v3".equals(event.getDataItem().getUri().getPath())) {
            if (event.getType() == DataEvent.TYPE_DELETED) {
                try (HealthStore store = new HealthStore(this)) { store.clearPhone(); }
                HostServices.changed(); continue;
            }
            if (event.getType() != DataEvent.TYPE_CHANGED) continue;
            try {
                DataMap map = DataMapItem.fromDataItem(event.getDataItem()).getDataMap();
                if (map.getLong("schema") != 3) continue;
                if(map.getBoolean("clear")) {
                    try(HealthStore store=new HealthStore(this)) { store.clearPhoneAt(map.getLong("synced")); }
                    HostServices.changed();continue;
                }
                long[] heart=null;
                if(map.getBoolean("heartAllowed")) {
                    var asset=Tasks.await(Wearable.getDataClient(this).getFdForAsset(map.getAsset("heart")),10,TimeUnit.SECONDS);
                    try (InputStream input=asset.getInputStream()) { heart=org.pebbleos.bridge.HistoryCodec.decode(input); }
                    finally { asset.release(); }
                }
                long[] steps=null;
                if(map.getBoolean("stepsAllowed")) {
                    var asset=Tasks.await(Wearable.getDataClient(this).getFdForAsset(map.getAsset("steps")),10,TimeUnit.SECONDS);
                    try(InputStream input=asset.getInputStream()) {steps=org.pebbleos.bridge.StepIntervals.decode(input);}finally{asset.release();}
                }
                try (HealthStore store = new HealthStore(this)) {
                    store.replacePhone(map.getString("source"), map.getStringArrayList("days"),
                        map.getLongArray("values"), map.getLongArray("observed"),
                        map.getBoolean("sleepAllowed") ? map.getLongArray("sleep") : null, map.getLong("synced"), map.getString("zone"), map.getBoolean("workoutsAllowed") ? map.getLongArray("workouts") : null, heart, steps);
                }
                HostServices.changed();
            } catch (Exception error) { Log.w("PebbleHealth", "Rejected invalid phone snapshot", error); }
        }
    }
    @Override public void onChannelOpened(ChannelClient.Channel channel) {
        if (Wire.INSTALL_PATH.equals(channel.getPath()) && RuntimeService.enabled(this)) {
            if (importing.compareAndSet(false,true)) io.execute(() -> install(channel));
            else Wearable.getChannelClient(this).close(channel);
            return;
        }
        if (!Wire.PATH.equals(channel.getPath()) || !RuntimeService.enabled(this)) {
            Wearable.getChannelClient(this).close(channel); return;
        }
        if (!connected.compareAndSet(false, true)) { Wearable.getChannelClient(this).close(channel); return; }
        io.execute(() -> connect(channel));
    }
    private void install(ChannelClient.Channel channel) {
        ChannelClient client = Wearable.getChannelClient(this);
        Runnable close = () -> client.close(channel); links.add(close);
        android.os.Handler deadlineHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        deadlineHandler.postDelayed(close,Wire.STARTUP_WAIT_MS + 150_000L);
        try (DataInputStream in = new DataInputStream(Tasks.await(client.getInputStream(channel),10,TimeUnit.SECONDS));
             DataOutputStream out = new DataOutputStream(Tasks.await(client.getOutputStream(channel),10,TimeUnit.SECONDS));
             TransferLedger ledger = new TransferLedger(this)) {
            String id = in.readUTF(), sha = in.readUTF(); long length = in.readLong();
            java.util.UUID.fromString(id);
            if (!sha.matches("[0-9a-f]{64}") || length < 4 || length > 8*1024*1024) throw new IOException("Invalid transfer");
            boolean done = ledger.completed(id,sha);
            if (done) { out.writeLong(-1); out.writeBoolean(true); out.writeUTF("Already installed"); out.flush(); return; }
            PartialTransfer partial=new PartialTransfer(this,id,sha,length);
            out.writeLong(partial.offset()); out.flush();
            partial.receive(in);
            byte[] archive=partial.verified();
            RuntimeBridge runtime = awaitFirmware();
            var installed = runtime.installAsync(archive);
            boolean success = false;
            long deadline = android.os.SystemClock.elapsedRealtime()+120000;
            while (android.os.SystemClock.elapsedRealtime()<deadline) {
                try (RuntimeBridge.EventLease lease = runtime.scopedLease(20_000)) {
                    success = installed.get(15,TimeUnit.SECONDS);
                    break;
                }
                catch (TimeoutException waiting) { if (!RuntimeService.enabled(this)) break; }
            }
            if (success) { ledger.complete(id,sha); partial.discard(); }
            out.writeBoolean(success); out.writeUTF(success ? "Installed" : "Install failed or timed out"); out.flush();
        } catch (Exception error) { Log.w("PebbleTransfer","Transfer ended: " + error.getClass().getSimpleName()); }
        finally { deadlineHandler.removeCallbacks(close); links.remove(close); client.close(channel); importing.set(false); }
    }
    private RuntimeBridge awaitFirmware() throws IOException, InterruptedException {
        RuntimeBridge runtime = RuntimeBridge.INSTANCE;
        runtime.start(this);
        long deadline = android.os.SystemClock.elapsedRealtime() + Wire.STARTUP_WAIT_MS;
        while (RuntimeService.enabled(this)) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (now >= deadline) break;
            long renewAt = Math.min(deadline, now + 25_000);
            try (RuntimeBridge.EventLease lease = runtime.scopedLease(30_000)) {
                while (RuntimeService.enabled(this) && android.os.SystemClock.elapsedRealtime() < renewAt) {
                    if (runtime.nativeReady() && !runtime.nativeIsParked()) {
                        runtime.lease(1500);
                        return runtime;
                    }
                    Thread.sleep(100);
                }
            }
        }
        throw new IOException("Pebble could not start. Open it on your watch and try again.");
    }

    private void connect(ChannelClient.Channel channel) {
        ChannelClient client = Wearable.getChannelClient(this);
        Runnable close = () -> client.close(channel);
        links.add(close);
        try {
            if (!RuntimeService.enabled(this)) return;
            RuntimeBridge runtime = awaitFirmware();
            try (Socket socket = new Socket(Wire.LOOPBACK_HOST, Wire.PORT);
                 InputStream incoming = Tasks.await(client.getInputStream(channel), 10, TimeUnit.SECONDS);
                 OutputStream outgoing = Tasks.await(client.getOutputStream(channel), 10, TimeUnit.SECONDS)) {
                sockets.add(socket); socket.setTcpNoDelay(true);
                new Wire.Frame(Wire.HELLO,new byte[]{Wire.VERSION}).write(outgoing);
                OutputStream firmware = socket.getOutputStream();
                new Wire.Frame(3, new byte[]{1}).write(firmware);
                Future<?> send = io.submit(() -> {
                    try { Wire.pump(socket.getInputStream(), outgoing, frame -> runtime.lease(1500)); }
                    catch (IOException ignored) {} finally { client.close(channel); try { socket.close(); } catch (IOException ignored) {} }
                });
                try { Wire.pump(incoming, firmware, frame -> runtime.lease(1500)); }
                finally {
                    runtime.lease(1500);
                    try { new Wire.Frame(3, new byte[]{0}).write(firmware); } catch (IOException ignored) {}
                    send.cancel(true); sockets.remove(socket);
                }
            }
        } catch (Exception error) { Log.w("PebbleLink", "Phone link closed", error); }
        finally { links.remove(close); client.close(channel); connected.set(false); }
    }
}
