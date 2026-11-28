package org.pebbleos.wear;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.AtomicFile;
import java.io.*;

/** Called only on the bridge IO executor. Never writes per interactive frame. */
final class AmbientFrameStore {
    private final AtomicFile file;
    private long savedAt;
    AmbientFrameStore(Context context) { file=new AtomicFile(new File(context.getFilesDir(),"ambient-frame.png")); }
    Bitmap load() {
        try(InputStream input=file.openRead()) {
            if(file.getBaseFile().length()>1024*1024)return null;
            ByteArrayOutputStream data=new ByteArrayOutputStream();byte[] block=new byte[8192];int count;
            while((count=input.read(block))!=-1) {if(data.size()+count>1024*1024)return null;data.write(block,0,count);}
            byte[] bytes=data.toByteArray();
            BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
            if(options.outWidth!=260 || options.outHeight!=260)return null;
            return BitmapFactory.decodeByteArray(bytes,0,bytes.length);
        } catch(IOException ignored) { return null; }
    }
    void save(Bitmap image,long now) {
        try {
            if(now-savedAt<300000 && now>=savedAt)return;
            FileOutputStream output=null;
            try { output=file.startWrite();if(!image.compress(Bitmap.CompressFormat.PNG,100,output))throw new IOException("PNG failed");file.finishWrite(output);savedAt=now; }
            catch(IOException error) { if(output!=null)file.failWrite(output); }
        } finally { image.recycle(); }
    }
}
