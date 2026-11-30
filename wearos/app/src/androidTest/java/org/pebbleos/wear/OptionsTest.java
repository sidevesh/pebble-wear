package org.pebbleos.wear;

import android.content.Intent;
import android.os.SystemClock;
import android.view.ViewGroup;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.google.android.gms.wearable.DataMap;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pebbleos.bridge.WatchOptions;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class OptionsTest {
    @Test public void launcherOpensPebbleAndPhoneCanRequestWatchAccess() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var context = instrumentation.getTargetContext();
        var launch = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        assertNotNull(launch);
        assertEquals(MainActivity.class.getName(), launch.getComponent().getClassName());
        var activity = (MainActivity)instrumentation.startActivitySync(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            instrumentation.runOnMainSync(() -> {
                var content = (ViewGroup)activity.findViewById(android.R.id.content);
                assertTrue(content.getChildAt(0) instanceof PebbleView);
            });
            var request = new DataMap();
            request.putString(WatchOptions.COMMAND, WatchOptions.REVIEW_PERMISSIONS);
            WatchLink.applyOptions(context, request);
            boolean[] found = {false};
            long deadline = SystemClock.elapsedRealtime() + 5000;
            while (!found[0] && SystemClock.elapsedRealtime() < deadline) {
                instrumentation.runOnMainSync(() -> {
                    for (var root : android.view.inspector.WindowInspector.getGlobalWindowViews()) found[0] |= containsTitle(root);
                });
                if (!found[0]) SystemClock.sleep(100);
            }
            assertTrue("Wear OS access panel did not open", found[0]);
        } finally {
            try (var descriptor = instrumentation.getUiAutomation().executeShellCommand("input keyevent KEYCODE_BACK");
                 var stream = new java.io.FileInputStream(descriptor.getFileDescriptor())) { stream.readAllBytes(); }
            instrumentation.runOnMainSync(activity::finish);
        }
    }
    @Test public void phoneDisplaySettingPreservesWatchPreferences() throws Exception {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        var prefs = context.getSharedPreferences(RuntimeService.PREFS, 0);
        String old = prefs.getString(WatchOptions.DISPLAY, null);
        try {
            var read = new DataMap();
            read.putString(WatchOptions.COMMAND, "read");
            var before = WatchLink.applyOptions(context, read);
            var set = new DataMap();
            set.putString(WatchOptions.COMMAND, WatchOptions.DISPLAY);
            set.putString(WatchOptions.DISPLAY, "balanced");
            var after = WatchLink.applyOptions(context, DataMap.fromByteArray(set.toByteArray()));
            assertEquals("balanced", prefs.getString(WatchOptions.DISPLAY, ""));
            assertEquals("balanced", after.getString(WatchOptions.DISPLAY));
            assertEquals(before.getBoolean(WatchOptions.KEEP_RUNNING), after.getBoolean(WatchOptions.KEEP_RUNNING));
            assertEquals(before.getBoolean(WatchOptions.CONNECTION), after.getBoolean(WatchOptions.CONNECTION));
            set.putString(WatchOptions.DISPLAY, "invalid");
            assertThrows(IllegalArgumentException.class, () -> WatchLink.applyOptions(context, set));
            assertEquals("balanced", prefs.getString(WatchOptions.DISPLAY, ""));
        } finally {
            prefs.edit().putString(WatchOptions.DISPLAY, old).apply();
        }
    }
    private static boolean containsTitle(android.view.View view) {
        if(view instanceof android.widget.TextView text && text.isShown() && text.getText().toString().equals("Watch access")) {
            android.graphics.Rect visible=new android.graphics.Rect();
            return text.getGlobalVisibleRect(visible) && visible.height()==text.getHeight();
        }
        if(view instanceof ViewGroup group) for(int i=0;i<group.getChildCount();i++) if(containsTitle(group.getChildAt(i))) return true;
        return false;
    }
}
