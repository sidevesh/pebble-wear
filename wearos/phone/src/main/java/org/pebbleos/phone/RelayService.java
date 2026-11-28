package org.pebbleos.phone;

import android.app.*;
import android.content.*;
import android.os.IBinder;
import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.*;
import org.pebbleos.bridge.Wire;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;

/** Session-local buffering only: a broken transport always gets a fresh Pebble handshake. */
public final class RelayService extends Service {
    private final ExecutorService io = Executors.newCachedThreadPool();
    private final Object changed = new Object();
    private volatile CapabilityInfo available;
    private volatile ServerSocket server;
    private volatile Socket connected;
    private volatile ChannelClient.Channel activeChannel;
    private volatile String activeNode;
    private volatile boolean stopped;
    private int failures;
    private static final Wire.Frame END = new Wire.Frame(-1,new byte[0]);
    static void enable(Context c, boolean enabled) {
        c.getSharedPreferences("bridge",0).edit().putBoolean("relay",enabled).apply();
        Intent intent = new Intent(c,RelayService.class);
        if (enabled) c.startForegroundService(intent); else { c.stopService(intent); status(c,"Disabled"); }
    }
    private static void status(Context c, String message) {
        c.getSharedPreferences("bridge",0).edit().putString("relayStatus",message).putLong("statusAt",System.currentTimeMillis()).apply();
    }
    private final CapabilityClient.OnCapabilityChangedListener capabilities = info -> {
        synchronized (changed) { available = info; changed.notifyAll(); }
        String selected = activeNode;
        if (selected != null && info.getNodes().stream().noneMatch(n -> n.getId().equals(selected))) disconnect();
    };
    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel("relay","Pebble watch connection",NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
        startForeground(1,new Notification.Builder(this,"relay").setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Pebble Wear bridge").setContentText("Open for connection status").setOngoing(true).setContentIntent(open).build());
        Wearable.getCapabilityClient(this).addListener(capabilities,"pebble_firmware")
            .addOnFailureListener(error -> status(this,"Wear connection unavailable: " + error.getMessage()));
        io.execute(this::serve);
    }
    private void serve() {
        try (ServerSocket listener = new ServerSocket()) {
            listener.setReuseAddress(true);
            listener.bind(new InetSocketAddress("127.0.0.1",Wire.PORT),1);
            server = listener;
            while (!stopped) {
                String lastError = getSharedPreferences("bridge",0).getString("lastError","");
                status(this,"Listening on 127.0.0.1:" + Wire.PORT + (lastError.isEmpty() ? "" : " — " + lastError));
                try (Socket socket = listener.accept()) {
                    connected = socket; socket.setTcpNoDelay(true); relay(socket);
                } catch (Exception error) {
                    if (!stopped) {
                        String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
                        getSharedPreferences("bridge",0).edit().putString("lastError",message).apply();
                        long delay = Math.min(30000,1000L << Math.min(5,failures++));
                        status(this,"Retrying in " + delay/1000 + "s: " + message);
                        synchronized (changed) { try { changed.wait(delay); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); } }
                    }
                } finally { activeNode = null; disconnect(); connected = null; }
            }
        } catch (IOException error) { if (!stopped) status(this,"Cannot open local relay: " + error.getMessage()); }
    }
    private Node watch() throws Exception {
        available = Tasks.await(Wearable.getCapabilityClient(this).getCapability("pebble_firmware",CapabilityClient.FILTER_REACHABLE),5,TimeUnit.SECONDS);
        long end = android.os.SystemClock.elapsedRealtime()+20000;
        synchronized (changed) {
            while (!stopped) {
                if (connected == null || connected.isClosed()) throw new IOException("Pebble closed the connection");
                String selected = getSharedPreferences("bridge",0).getString("watch","");
                if (available != null) {
                    if (!selected.isEmpty()) {
                        for (Node node : available.getNodes()) if (node.getId().equals(selected)) return node;
                    } else if (available.getNodes().size() == 1) return available.getNodes().iterator().next();
                    else if (available.getNodes().size() > 1) throw new IOException("Choose a watch in the bridge app");
                }
                long remaining = end-android.os.SystemClock.elapsedRealtime();
                if (remaining <= 0) throw new IOException("Watch unavailable; enable its bridge and check Wear OS pairing");
                status(this,"Waiting for watch; phone frames buffered with backpressure");
                changed.wait(remaining);
            }
        }
        throw new IOException("Bridge disabled");
    }
    private void relay(Socket socket) throws Exception {
        ArrayBlockingQueue<Wire.Frame> queue = new ArrayBlockingQueue<>(32);
        Future<?> reader = io.submit(() -> {
            try {
                Wire.Frame frame;
                while ((frame = Wire.read(socket.getInputStream())) != null) queue.put(frame);
                if (activeChannel == null) disconnect();
                queue.put(END);
            } catch (IOException | InterruptedException error) { disconnect(); }
            finally { queue.offer(END); }
        });
        ChannelClient client = Wearable.getChannelClient(this);
        try {
            Node node = watch(); activeNode = node.getId();
            if (getSharedPreferences("bridge",0).getString("watch","").isEmpty())
                getSharedPreferences("bridge",0).edit().putString("watch",node.getId()).apply();
            status(this,"Opening " + node.getDisplayName());
            var channel = Tasks.await(client.openChannel(node.getId(),Wire.PATH),10,TimeUnit.SECONDS);
            activeChannel = channel;
            try (InputStream in = Tasks.await(client.getInputStream(channel),10,TimeUnit.SECONDS);
                 OutputStream out = Tasks.await(client.getOutputStream(channel),10,TimeUnit.SECONDS)) {
                Future<Wire.Frame> handshake = io.submit(() -> Wire.read(in));
                Wire.Frame hello;
                try { hello = handshake.get(20,TimeUnit.SECONDS); }
                finally { handshake.cancel(true); }
                if (hello == null || hello.protocol() != Wire.HELLO || hello.payload().length != 1 || hello.payload()[0] != Wire.VERSION)
                    throw new IOException("Bridge versions differ; install the matching phone and watch APKs");
                failures = 0; getSharedPreferences("bridge",0).edit().remove("lastError").apply();
                status(this,"Connected to " + node.getDisplayName());
                Future<?> reverse = io.submit(() -> {
                    try { Wire.pump(in,socket.getOutputStream(),frame -> {}); }
                    catch (IOException ignored) {} finally { disconnect(); }
                });
                try {
                    while (!stopped) {
                        Wire.Frame frame = queue.take(); if (frame == END) break;
                        frame.write(out);
                    }
                } finally { reverse.cancel(true); }
            } finally { client.close(channel); activeChannel = null; }
        } finally { reader.cancel(true); try { socket.close(); } catch (IOException ignored) {} }
    }
    private void disconnect() {
        ChannelClient.Channel channel = activeChannel;
        if (channel != null) Wearable.getChannelClient(this).close(channel);
        try { if (connected != null) connected.close(); } catch (IOException ignored) {}
        synchronized (changed) { changed.notifyAll(); }
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!getSharedPreferences("bridge",0).getBoolean("relay",false)) { stopSelf(); return START_NOT_STICKY; }
        return START_STICKY;
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() {
        stopped = true;
        Wearable.getCapabilityClient(this).removeListener(capabilities,"pebble_firmware");
        disconnect();
        try { if (server != null) server.close(); } catch (IOException ignored) {}
        io.shutdownNow(); status(this,"Disabled"); super.onDestroy();
    }
}
