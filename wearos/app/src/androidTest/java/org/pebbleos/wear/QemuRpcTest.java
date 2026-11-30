package org.pebbleos.wear;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.SystemClock;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public final class QemuRpcTest {
    @Test public void aSlowHealthReplyAfterStartupDoesNotResetTheConnection() throws Exception {
        var guest = Executors.newSingleThreadExecutor();
        try (var server = new LocalServerSocket("pebble-rpc-" + UUID.randomUUID());
             var client = new LocalSocket()) {
            client.connect(server.getLocalSocketAddress());
            try (var peer = server.accept();
                 var rpc = new QemuRpc(client, new FirmwareEngine.Events() {
                     @Override public void frame() {}
                     @Override public void request(int kind, int value) {}
                 })) {
                peer.setSoTimeout(15000);
                var replies = guest.submit(() -> {
                    acknowledge(peer, 1, 0);
                    acknowledge(peer, 6, 6200);
                    acknowledge(peer, 7, 0);
                    return null;
                });

                assertTrue(rpc.command(1, QemuRpc.ints(0)));
                assertTrue(rpc.command(6, QemuRpc.ints(0, 0)));
                assertTrue(rpc.command(7, QemuRpc.ints(0, 0)));
                replies.get(3, TimeUnit.SECONDS);
            }
        } finally {
            guest.shutdownNow();
        }
    }

    private static void acknowledge(LocalSocket peer, int expectedKind, long delayMs) throws IOException {
        var input = new DataInputStream(peer.getInputStream());
        byte[] header = new byte[8];
        input.readFully(header);
        var packet = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(QemuRpc.MAGIC, packet.getInt());
        int kind = Short.toUnsignedInt(packet.getShort());
        assertEquals(expectedKind, kind);
        input.readFully(new byte[Short.toUnsignedInt(packet.getShort())]);
        if (delayMs > 0) SystemClock.sleep(delayMs);
        var reply = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
        reply.putInt(QemuRpc.MAGIC).putShort((short) 0x8001).putShort((short) 8);
        reply.putInt(kind).putInt(1);
        peer.getOutputStream().write(reply.array());
    }
}
