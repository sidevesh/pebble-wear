package org.pebbleos.wear;

/** Display delivery budget only: no timer or sensor polling is introduced. */
final class RenderPolicy {
    static final int MIN_INTERVAL_MS = 17;
    static final String DEFAULT_MODE = org.pebbleos.bridge.WatchOptions.DEFAULT_DISPLAY;

    static int interval(String mode, boolean powerSave, int thermal) {
        if (powerSave || thermal >= 2 || "saver".equals(mode)) return 100;
        return "smooth".equals(mode) ? MIN_INTERVAL_MS : 34;
    }
}
