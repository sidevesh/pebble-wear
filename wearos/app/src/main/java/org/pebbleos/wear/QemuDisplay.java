package org.pebbleos.wear;

import android.graphics.Bitmap;
import android.net.LocalSocket;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** Bounded RFB client: raw rectangles only, with host-paced update requests. */
final class QemuDisplay implements GuestDisplay {
    private final LocalSocket socket;
    private final DataInputStream input;
    private final DataOutputStream output;
    private final Object frameLock = new Object();
    private int[] pixels = new int[260 * 260];
    private int[] next = new int[260 * 260];
    private final byte[] raw = new byte[260 * 260];
    private static final int[] PALETTE = new int[64];
    static {
        for (int i = 0; i < PALETTE.length; i++) {
            int red = ((i >> 4) & 3) * 85;
            int green = ((i >> 2) & 3) * 85;
            int blue = (i & 3) * 85;
            PALETTE[i] = 0xff000000 | (red << 16) | (green << 8) | blue;
        }
    }
    private int width, height;
    private long generation;
    QemuDisplay(File path, java.lang.Process child) throws IOException {
        socket = QemuMonitor.connect(path, child);
        input = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        try {
            byte[] greeting = new byte[12]; input.readFully(greeting);
            String version = new String(greeting, StandardCharsets.US_ASCII);
            if (!version.startsWith("RFB 003.")) throw new IOException("Invalid framebuffer greeting");
            output.write("RFB 003.008\n".getBytes(StandardCharsets.US_ASCII)); output.flush();
            int n = input.readUnsignedByte(); boolean none = false;
            for (int i = 0; i < n; i++) none |= input.readUnsignedByte() == 1;
            if (!none) throw new IOException("Private framebuffer authentication unavailable");
            output.writeByte(1); output.flush();
            if (input.readInt() != 0) throw new IOException("Framebuffer handshake rejected");
            output.writeByte(1); output.flush();
            width = input.readUnsignedShort(); height = input.readUnsignedShort();
            validateSize();
            input.readFully(new byte[16]);
            int name = input.readInt();
            if (name < 0 || name > 4096) throw new IOException("Invalid display name");
            input.readFully(new byte[name]);
            // SetPixelFormat: 8bpp RGB222, matching the 64-color Pebble display.
            output.writeInt(0); output.writeByte(8); output.writeByte(6);
            output.writeByte(0); output.writeByte(1);
            output.writeShort(3); output.writeShort(3); output.writeShort(3);
            output.writeByte(4); output.writeByte(2); output.writeByte(0);
            output.write(new byte[3]);
            output.writeByte(2); output.writeByte(0); output.writeShort(2);
            output.writeInt(0); output.writeInt(-223); // raw, DesktopSize
            output.flush();
            socket.setSoTimeout(0);
        } catch (IOException e) { close(); throw e; }
    }
    private void validateSize() throws IOException {
        if (width <= 0 || height <= 0 || width > 1024 || height > 1024)
            throw new IOException("Invalid guest display size: " + width + "x" + height);
    }
    @Override public boolean update() throws IOException {
        output.writeByte(3); output.writeByte(0);
        output.writeShort(0); output.writeShort(0);
        output.writeShort(Math.min(width, 260)); output.writeShort(Math.min(height, 260)); output.flush();
        // The server may wait for a change on incremental requests. The engine
        // uses non-incremental, paced requests so the reader can be parked cleanly.
        if (input.readUnsignedByte() != 0) throw new IOException("Unexpected framebuffer message");
        input.readUnsignedByte(); int rectangles = input.readUnsignedShort();
        if (rectangles > 1024) throw new IOException("Invalid framebuffer rectangle count");
        boolean changed = false;
        for (int i = 0; i < rectangles; i++) {
            int x = input.readUnsignedShort(), y = input.readUnsignedShort();
            int w = input.readUnsignedShort(), h = input.readUnsignedShort(), encoding = input.readInt();
            if (encoding == -223) { width = w; height = h; validateSize(); continue; }
            if (encoding != 0 || x + w > width || y + h > height)
                throw new IOException("Invalid raw framebuffer rectangle");
            if (width != 260 || height != 260) {
                int remaining = w * h;
                while (remaining > 0) {
                    int chunk = Math.min(raw.length, remaining);
                    input.readFully(raw, 0, chunk);
                    remaining -= chunk;
                }
                continue;
            }
            if (w == 0 || h == 0) continue;
            // Preserve unchanged pixels only when the update starts with a partial rectangle.
            if (!changed && (w != 260 || h != 260)) {
                System.arraycopy(pixels, 0, next, 0, pixels.length);
            }
            input.readFully(raw, 0, w * h);
            int source = 0;
            for (int yy = y; yy < y + h; yy++) {
                int destination = yy * 260 + x;
                for (int xx = 0; xx < w; xx++) {
                    next[destination++] = PALETTE[raw[source++] & 63];
                }
            }
            changed = true;
        }
        if (changed) {
            synchronized (frameLock) {
                int[] previous = pixels;
                pixels = next;
                next = previous;
                generation++;
            }
        }
        return true;
    }
    @Override public long copy(Bitmap bitmap) {
        synchronized (frameLock) {
            if (generation > 0) bitmap.setPixels(pixels, 0, 260, 0, 0, 260, 260);
            return generation;
        }
    }
    @Override public void close() throws IOException { socket.close(); }
}
