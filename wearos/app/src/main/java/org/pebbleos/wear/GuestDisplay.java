package org.pebbleos.wear;

import android.graphics.Bitmap;
import java.io.Closeable;
import java.io.IOException;

interface GuestDisplay extends Closeable {
    /** True if the reader obtained a consistent snapshot. */
    boolean update() throws IOException;
    long copy(Bitmap destination);
}
