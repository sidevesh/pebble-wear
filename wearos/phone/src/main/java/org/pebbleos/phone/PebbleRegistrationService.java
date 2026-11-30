package org.pebbleos.phone;

import android.content.ComponentName;
import android.content.Context;
import android.os.Binder;
import android.util.Log;
import androidx.annotation.Keep;
import org.pebbleos.bridge.Wire;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Shizuku runs this binder in a short-lived shell process. Its sole action uses a fixed endpoint. */
@Keep
public final class PebbleRegistrationService extends IPebbleRegistration.Stub {
    static final String PEBBLE_PACKAGE = "coredevices.coreapp";
    static final ComponentName RECEIVER = new ComponentName(
        PEBBLE_PACKAGE, PEBBLE_PACKAGE + ".debug.QemuSetupReceiver");
    private static final String[] ARGUMENTS = {
        "broadcast", "--user", "current", "-a", PEBBLE_PACKAGE + ".ADD_QEMU_WATCH",
        "-n", RECEIVER.flattenToString(), "--es", "host", Wire.LOOPBACK_HOST,
        "--ei", "port", Integer.toString(Wire.PORT), "--ez", "pebble_wear", "true"
    };

    private final int appUid;

    public PebbleRegistrationService(Context context) {
        appUid = context.getApplicationInfo().uid;
    }

    static String computerCommand() {
        return "adb shell am " + String.join(" ", ARGUMENTS);
    }

    @Override public boolean addWatch() {
        if (Binder.getCallingUid() != appUid) throw new SecurityException("Unexpected Pebble Wear caller");
        Process process = null;
        try {
            String[] command = new String[ARGUMENTS.length + 1];
            command[0] = "/system/bin/am";
            System.arraycopy(ARGUMENTS, 0, command, 1, ARGUMENTS.length);
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            if (!process.waitFor(8, TimeUnit.SECONDS)) return false;
            char[] buffer = new char[2048];
            try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                    process.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                StringBuilder output = new StringBuilder();
                for (int count = reader.read(buffer); count > 0 && output.length() < 2048; count = reader.read(buffer)) {
                    output.append(buffer, 0, count);
                }
                String result = output.toString().toLowerCase(Locale.ROOT);
                return process.exitValue() == 0 && result.contains("broadcast completed:")
                    && !result.contains("permission denial") && !result.contains("securityexception")
                    && !result.contains("error:");
            }
        } catch (IOException error) {
            Log.w("PebbleRegistration", "Could not start Android's broadcast command", error);
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    @Override public void destroy() {
        System.exit(0);
    }
}
