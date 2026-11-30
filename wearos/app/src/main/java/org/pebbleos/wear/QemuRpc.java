package org.pebbleos.wear;

import android.net.LocalSocket;
import java.io.*;
import java.nio.*;
import java.util.concurrent.*;

/** One outstanding request; the reader separately delivers guest host events. */
final class QemuRpc implements Closeable {
    static final int MAGIC = 0x31485750, MAX_PACKET = 8192;
    private static final int ACK_TIMEOUT_SECONDS = 30;
    private static final int[] CONNECTION_CLOSED = new int[0];
    private final LocalSocket socket;
    private final InputStream input;
    private final OutputStream output;
    private final ArrayBlockingQueue<int[]> acknowledgements = new ArrayBlockingQueue<>(2);
    private volatile IOException failure;
    private volatile byte[] playback = new byte[0];
    QemuRpc(File path, java.lang.Process child, FirmwareEngine.Events events) throws IOException {
        this(QemuMonitor.connect(path, child), events);
    }
    QemuRpc(LocalSocket socket, FirmwareEngine.Events events) throws IOException {
        this.socket = socket;
        socket.setSoTimeout(0); // blocked read sleeps; command waits are bounded below
        input = new BufferedInputStream(socket.getInputStream());
        output = new BufferedOutputStream(socket.getOutputStream());
        Thread reader = new Thread(() -> {
            try {
                byte[] header = new byte[8];
                for (;;) {
                    readFully(header);
                    ByteBuffer h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
                    if (h.getInt() != MAGIC) throw new IOException("Invalid guest host-bridge magic");
                    int kind = h.getShort() & 65535, length = h.getShort() & 65535;
                    if (length > MAX_PACKET) throw new IOException("Oversize guest host-bridge packet");
                    byte[] bytes = new byte[length]; readFully(bytes);
                    ByteBuffer data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
                    if (kind == 0x8000 && length == 8) events.request(data.getInt(), data.getInt());
                    else if (kind == 0x8001 && length == 8) {
                        if (!acknowledgements.offer(new int[]{data.getInt(), data.getInt()}))
                            throw new IOException("Unexpected guest acknowledgement");
                    } else if (kind == 0x8002 && length <= 1024 && length % 2 == 0) playback = bytes;
                    else throw new IOException("Invalid guest host-bridge packet");
                }
            } catch (IOException e) {
                failure = e;
                acknowledgements.offer(CONNECTION_CLOSED);
            }
        }, "Pebble-guest-RPC");
        reader.setDaemon(true); reader.start();
    }
    private void readFully(byte[] bytes) throws IOException {
        int at = 0;
        while (at < bytes.length) {
            int n = input.read(bytes, at, bytes.length - at);
            if (n < 0) throw new EOFException("Guest host bridge closed");
            at += n;
        }
    }
    synchronized boolean command(int kind, byte[] bytes) throws IOException {
        if (failure != null) throw failure;
        if (bytes.length > MAX_PACKET) throw new IOException("Oversize host packet");
        byte[] header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(MAGIC).putShort((short)kind).putShort((short)bytes.length).array();
        output.write(header); output.write(bytes); output.flush();
        try {
            // The launcher and system tasks can still be busy after readiness or a wakeup.
            int[] ack = acknowledgements.poll(ACK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (failure != null) throw failure;
            if (ack == null) {
                failure = new IOException("Guest host-bridge acknowledgement timed out for command " + kind);
                throw failure;
            }
            if (ack[0] != kind) {
                failure = new IOException("Guest host-bridge acknowledged command " + ack[0] + " while waiting for " + kind);
                throw failure;
            }
            return ack[1] != 0;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
    }
    synchronized boolean upload(int target, byte[] bytes) throws IOException {
        if (bytes.length > 8 * 1024 * 1024) return false;
        if (!command(100, ints(target, bytes.length))) return false;
        try {
            for (int at = 0; at < bytes.length;) {
                int n = Math.min(MAX_PACKET - 4, bytes.length - at);
                ByteBuffer chunk = ByteBuffer.allocate(n + 4).order(ByteOrder.LITTLE_ENDIAN);
                chunk.putInt(at).put(bytes, at, n);
                if (!command(101, chunk.array())) return false;
                at += n;
            }
            return command(102, new byte[0]);
        } finally { command(103, new byte[0]); }
    }
    synchronized int playback(short[] samples) throws IOException {
        if (!command(15, new byte[0])) return 0;
        ByteBuffer data = ByteBuffer.wrap(playback).order(ByteOrder.LITTLE_ENDIAN);
        int n = Math.min(samples.length, data.remaining() / 2);
        for (int i = 0; i < n; i++) samples[i] = data.getShort();
        return n;
    }
    static byte[] ints(int... values) {
        ByteBuffer data = ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int value : values) data.putInt(value);
        return data.array();
    }
    static byte[] longs(long[] values) {
        ByteBuffer data = ByteBuffer.allocate(values.length * 8).order(ByteOrder.LITTLE_ENDIAN);
        for (long value : values) data.putLong(value);
        return data.array();
    }
    @Override public void close() throws IOException { socket.close(); }
}
