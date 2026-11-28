package org.pebbleos.wear;

import android.os.SystemClock;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class EfficiencyTest {
    @Test public void unchangedResourcesAvoidWritesAndMissingFilesAreRepaired() throws Exception {
        var context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        File directory=new File(context.getCacheDir(),"resource-cache-regression");assertTrue(directory.isDirectory()||directory.mkdirs());
        String sha=context.getString(R.string.firmware_resources_sha256);
        File file=new File(directory,"system_resources.pbpack");
        try {
            ResourceCache.prepare(context,directory,sha);long size=file.length(),modified=file.lastModified();assertTrue(size>0);
            SystemClock.sleep(30);ResourceCache.prepare(context,directory,sha);
            assertEquals("Unchanged resources were rewritten",modified,file.lastModified());
            assertTrue(file.delete());ResourceCache.prepare(context,directory,sha);assertEquals(size,file.length());
            byte[] actual=java.security.MessageDigest.getInstance("SHA-256").digest(java.nio.file.Files.readAllBytes(file.toPath()));
            StringBuilder digest=new StringBuilder();for(byte b:actual)digest.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
            assertEquals(sha,digest.toString());
        } finally {for(File child:directory.listFiles())child.delete();directory.delete();}
    }
}
