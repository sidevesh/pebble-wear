package org.pebbleos.bridge;

import java.io.File;
import java.io.IOException;
import java.util.zip.ZipFile;

/** Inspect directory entries only; never inflate an untrusted app just to route it. */
public final class PbwSupport {
    private PbwSupport() {}
    public static String directInstallIssue(File file) throws IOException {
        try(ZipFile zip=new ZipFile(file)) {
            if(zip.getEntry("pebble-js-app.js")!=null)
                return "This app needs phone-side JavaScript. Use Install with Pebble app instead.";
            if(zip.getEntry("gabbro/pebble-app.bin")==null && zip.getEntry("chalk/pebble-app.bin")==null)
                return "No compatible round-watch payload. This runtime needs gabbro or chalk.";
            return null;
        }
    }
}
