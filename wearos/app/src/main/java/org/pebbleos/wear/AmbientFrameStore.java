package org.pebbleos.wear;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.AtomicFile;
import java.io.*;

/** The bridge reserves each save on its main thread and encodes on its IO executor. */
final class AmbientFrameStore {
    private final AtomicFile file;
    private long nextSave;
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
    boolean reserveSave(long elapsed) {
        if (elapsed < nextSave) return false;
        nextSave = elapsed + 300_000;
        return true;
    }
    void save(Bitmap image) {
        try {
            FileOutputStream output=null;
            try { output=file.startWrite();if(!image.compress(Bitmap.CompressFormat.PNG,100,output))throw new IOException("PNG failed");file.finishWrite(output); }
            catch(IOException error) { if(output!=null)file.failWrite(output); }
        } finally { image.recycle(); }
    }
}
