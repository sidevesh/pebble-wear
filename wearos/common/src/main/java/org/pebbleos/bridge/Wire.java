package org.pebbleos.bridge;

import java.io.*;
import java.util.function.Consumer;

/** PebbleOS QEMU framing shared by the phone and watch; bounded and streaming. */
public final class Wire {
    public static final String PATH = "/pebble/protocol/v2";
    public static final String INSTALL_PATH = "/pebble/install/v2";
    public static final int HELLO = 0x7ffe;
    public static final byte VERSION = 2;
    public static final String LOOPBACK_HOST = "127.0.0.1";
    public static final int PORT = 12344;
    public static final int STARTUP_WAIT_MS = 75_000;
    public record Frame(int protocol, byte[] payload) {
        public void write(OutputStream stream) throws IOException {
            if (payload.length > 2048) throw new IOException("Oversized Pebble frame");
            DataOutputStream out = new DataOutputStream(stream);
            out.writeShort(0xfeed); out.writeShort(protocol); out.writeShort(payload.length);
            out.write(payload); out.writeShort(0xbeef); out.flush();
        }
    }
    public static Frame read(InputStream stream) throws IOException {
        int first = stream.read();
        if (first < 0) return null;
        DataInputStream in = new DataInputStream(stream);
        if (first != 0xfe || in.readUnsignedByte() != 0xed) throw new IOException("Invalid Pebble frame header");
        int protocol = in.readUnsignedShort(), length = in.readUnsignedShort();
        if (length > 2048) throw new IOException("Oversized Pebble frame");
        byte[] payload = new byte[length]; in.readFully(payload);
        if (in.readUnsignedShort() != 0xbeef) throw new IOException("Invalid Pebble frame footer");
        return new Frame(protocol, payload);
    }
    public static void pump(InputStream in, OutputStream out, Consumer<Frame> received) throws IOException {
        Frame frame;
        while ((frame = read(in)) != null) { received.accept(frame); frame.write(out); }
    }
    private Wire() {}
}
