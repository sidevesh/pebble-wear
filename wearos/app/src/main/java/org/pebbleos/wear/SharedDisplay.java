package org.pebbleos.wear;

import android.graphics.Bitmap;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;

/** Reads the raw guest pixels from QEMU without a display socket or VNC worker. */
final class SharedDisplay implements GuestDisplay {
    static {
        System.loadLibrary("pebbleframe");
    }

    private static final int SIDE = 260;
    private static final int MAPPING_BYTES = 16 + SIDE * SIDE;
    private final ByteBuffer mapped;
    private final ByteBuffer scratch = ByteBuffer.allocateDirect(MAPPING_BYTES);
    private final ByteBuffer pixels = ByteBuffer.allocateDirect(SIDE * SIDE * 4);
    private final ByteBuffer edges = ByteBuffer.allocateDirect(SIDE * 4).order(ByteOrder.nativeOrder());
    private int sequence;
    private long generation;

    SharedDisplay(File file) throws IOException {
        try (RandomAccessFile backing = new RandomAccessFile(file, "rw")) {
            backing.setLength(MAPPING_BYTES);
            mapped = backing.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, MAPPING_BYTES);
        }
        for (int y = 0; y < SIDE; y++) {
            int dy = y - SIDE / 2;
            edges.putInt(y * 4, (int) Math.sqrt(SIDE * SIDE / 4 - dy * dy));
        }
    }

    private static native int readFrame(ByteBuffer mapped, ByteBuffer scratch, ByteBuffer pixels,
                                        ByteBuffer edges, int previous);

    @Override public synchronized boolean update() {
        int next = readFrame(mapped, scratch, pixels, edges, sequence);
        if ((next & 1) != 0) return false;
        if (next != sequence) {
            sequence = next;
            generation++;
        }
        return true;
    }

    @Override public synchronized long copy(Bitmap destination) {
        if (generation > 0) {
            pixels.position(0);
            destination.copyPixelsFromBuffer(pixels);
        }
        return generation;
    }

    synchronized long copy(ByteBuffer destination, long previous) {
        if (generation > 0 && generation != previous) {
            pixels.position(0);
            destination.position(0);
            destination.put(pixels);
        }
        return generation;
    }

    @Override public void close() {
        // The child and host mappings are reclaimed on firmware process exit.
    }
}
