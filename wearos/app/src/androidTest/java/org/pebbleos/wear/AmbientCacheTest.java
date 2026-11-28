package org.pebbleos.wear;

import android.graphics.Bitmap;
import android.graphics.Color;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import java.io.File;
import static org.junit.Assert.*;

public final class AmbientCacheTest {
    @Test public void cachedPebbleImageSurvivesReloadAndCorruptionIsIgnored() throws Exception {
        var context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        File file=new File(context.getFilesDir(),"ambient-frame.png");
        byte[] original=file.exists() ? java.nio.file.Files.readAllBytes(file.toPath()):null;
        try {
            Bitmap image=Bitmap.createBitmap(260,260,Bitmap.Config.ARGB_8888);image.eraseColor(Color.BLUE);
            new AmbientFrameStore(context).save(image,System.currentTimeMillis());
            Bitmap restored=new AmbientFrameStore(context).load();assertNotNull(restored);assertEquals(Color.BLUE,restored.getPixel(50,50));restored.recycle();
            java.nio.file.Files.write(file.toPath(),new byte[]{1,2,3});assertNull(new AmbientFrameStore(context).load());
        }finally{if(original==null)file.delete();else java.nio.file.Files.write(file.toPath(),original);}
    }
}
