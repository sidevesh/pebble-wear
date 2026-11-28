package org.pebbleos.wear;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

/** QMP over an app-private Unix socket. Commands have bounded replies. */
final class QemuMonitor implements Closeable {
    private final LocalSocket socket;
    private final BufferedReader input;
    private final Writer output;
    private int sequence;
    static LocalSocket connect(File path, java.lang.Process child) throws IOException {
        long end = SystemClock.elapsedRealtime() + 10000;
        IOException last = null;
        do {
            LocalSocket socket = new LocalSocket();
            try {
                socket.connect(new LocalSocketAddress(path.getAbsolutePath(), LocalSocketAddress.Namespace.FILESYSTEM));
                socket.setSoTimeout(5000);
                return socket;
            } catch (IOException e) { last = e; socket.close(); }
            if (!child.isAlive()) throw new IOException("ARM emulator exited (" + child.exitValue() + ")", last);
            SystemClock.sleep(20);
        } while (SystemClock.elapsedRealtime() < end);
        throw new IOException("ARM emulator socket timeout: " + path.getName(), last);
    }
    QemuMonitor(File path, java.lang.Process child) throws IOException {
        socket = connect(path, child);
        input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        output = new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8);
        try {
            if (!read().has("QMP")) throw new IOException("Missing QMP greeting");
            execute("qmp_capabilities", null);
        } catch (IOException e) { close(); throw e; }
    }
    private JSONObject read() throws IOException {
        String line = input.readLine();
        if (line == null || line.length() > 262144) throw new IOException("Invalid QMP reply");
        try { return new JSONObject(line); } catch (JSONException e) { throw new IOException(e); }
    }
    synchronized JSONObject execute(String command, JSONObject arguments) throws IOException {
        try {
            int id = ++sequence;
            JSONObject request = new JSONObject().put("execute", command).put("id", id);
            if (arguments != null) request.put("arguments", arguments);
            output.write(request + "\n"); output.flush();
            for (int i = 0; i < 128; i++) {
                JSONObject reply = read();
                if (reply.optInt("id", -1) != id) continue;
                if (reply.has("error")) throw new IOException(reply.getJSONObject("error").optString("desc", command));
                return reply;
            }
            throw new IOException("Too many QMP events");
        } catch (JSONException e) { throw new IOException(e); }
    }
    @Override public void close() throws IOException { socket.close(); }
}
