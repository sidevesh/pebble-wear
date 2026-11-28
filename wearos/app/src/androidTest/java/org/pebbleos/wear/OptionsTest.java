package org.pebbleos.wear;

import android.content.Intent;
import android.os.SystemClock;
import android.view.ViewGroup;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class OptionsTest {
    @Test public void optionsExposeTheModernDashboard() throws Exception {
        var instrumentation=InstrumentationRegistry.getInstrumentation();var context=instrumentation.getTargetContext();
        var activity=(MainActivity)instrumentation.startActivitySync(new Intent(context,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        instrumentation.runOnMainSync(()->((ViewGroup)activity.findViewById(android.R.id.content)).getChildAt(0).performLongClick());
        SystemClock.sleep(500);
        boolean[] found={false};
        instrumentation.runOnMainSync(()-> {
            for(var root:android.view.inspector.WindowInspector.getGlobalWindowViews()) found[0] |= containsInstall(root);
        });
        assertTrue("Host dashboard did not open",found[0]);
        try(var descriptor=instrumentation.getUiAutomation().executeShellCommand("input keyevent KEYCODE_BACK");var stream=new java.io.FileInputStream(descriptor.getFileDescriptor())) { stream.readAllBytes(); }
    }
    private static boolean containsInstall(android.view.View view) {
        if(view instanceof android.widget.TextView text && text.isShown() && text.getText().toString().equals("Open Pebble")) {
            android.graphics.Rect visible=new android.graphics.Rect();
            return text.getGlobalVisibleRect(visible) && visible.height()==text.getHeight();
        }
        if(view instanceof ViewGroup group) for(int i=0;i<group.getChildCount();i++) if(containsInstall(group.getChildAt(i))) return true;
        return false;
    }
}
