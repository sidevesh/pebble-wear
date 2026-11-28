package org.pebbleos.wear;

import android.content.Context;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Atomically refresh bundled resources only when their content identity changes. */
final class ResourceCache {
    static void prepare(Context context,File directory,String sha) throws IOException {
        File target=new File(directory,"system_resources.pbpack");
        AtomicFile resource=new AtomicFile(target),marker=new AtomicFile(new File(directory,"resources.identity"));
        if(target.isFile() && !new File(target+".bak").exists()) {
            try { if(identity(target,sha).equals(new String(marker.readFully(),StandardCharsets.UTF_8)))return; }
            catch(IOException missing) { /* Refresh an absent or interrupted cache. */ }
        }
        FileOutputStream output=resource.startWrite();
        try(InputStream input=context.getAssets().open("system_resources.pbpack")) {
            MessageDigest digest=MessageDigest.getInstance("SHA-256");byte[] buffer=new byte[16384];int count;
            while((count=input.read(buffer))!=-1) {output.write(buffer,0,count);digest.update(buffer,0,count);}
            StringBuilder actual=new StringBuilder();for(byte b:digest.digest())actual.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
            if(!sha.contentEquals(actual))throw new IOException("Firmware resource checksum mismatch");
            resource.finishWrite(output);
        } catch(Exception error) {resource.failWrite(output);throw new IOException("Cannot cache firmware resources",error);}
        FileOutputStream note=marker.startWrite();
        try {note.write(identity(target,sha).getBytes(StandardCharsets.UTF_8));marker.finishWrite(note);}
        catch(IOException error) {marker.failWrite(note);throw error;}
    }
    private static String identity(File file,String sha) {return sha+":"+file.length()+":"+file.lastModified();}
}
