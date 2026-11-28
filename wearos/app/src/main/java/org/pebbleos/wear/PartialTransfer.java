package org.pebbleos.wear;

import android.content.Context;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;

/** A restartable, bounded transfer spool; its checksum is checked before native import. */
final class PartialTransfer {
    final File file;
    private final File metadata;
    private final long length;
    private final String sha;
    PartialTransfer(Context context, String id, String sha, long length) throws IOException {
        if (!UUID.fromString(id).toString().equals(id) || !sha.matches("[0-9a-f]{64}") || length < 4 || length > 8*1024*1024)
            throw new IOException("Invalid transfer metadata");
        this.sha=sha; this.length=length;
        File directory=new File(context.getFilesDir(),"transfers");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot create transfer spool");
        File[] stale=directory.listFiles();
        if (stale != null) for (File candidate:stale)
            if (System.currentTimeMillis()-candidate.lastModified()>7L*86400000) candidate.delete();
        file=new File(directory,id+".part"); metadata=new File(directory,id+".meta");
        String expected=sha+"\n"+length;
        if (metadata.exists()) {
            if (!expected.equals(new String(new AtomicFile(metadata).readFully(),StandardCharsets.UTF_8))) throw new IOException("Transfer ID reused with different content");
        } else {
            File[] pending=directory.listFiles((dir,name)->name.endsWith(".meta"));
            if (pending != null && pending.length>=8) throw new IOException("Watch transfer spool full");
            file.delete();
            AtomicFile atomic=new AtomicFile(metadata); FileOutputStream output=atomic.startWrite();
            try { output.write(expected.getBytes(StandardCharsets.UTF_8)); atomic.finishWrite(output); }
            catch (IOException error) { atomic.failWrite(output); throw error; }
        }
        if (file.length()>length) { discard(); throw new IOException("Invalid partial transfer length"); }
    }
    long offset() { return file.length(); }
    void receive(InputStream input) throws IOException {
        try (FileOutputStream output=new FileOutputStream(file,true)) {
            long remaining=length-file.length(); long checkpoint=0; byte[] bytes=new byte[65536];
            while (remaining>0) {
                int count=input.read(bytes,0,(int)Math.min(bytes.length,remaining));
                if (count<0) throw new EOFException("Interrupted PBW; partial transfer retained");
                output.write(bytes,0,count); checkpoint+=count; remaining-=count;
                if(checkpoint>=262144 || remaining==0) {output.getFD().sync();checkpoint=0;}
            }
        }
    }
    byte[] verified() throws Exception {
        byte[] bytes;
        bytes=java.nio.file.Files.readAllBytes(file.toPath());
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder actual=new StringBuilder(); for(byte b:digest) actual.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        if (bytes.length!=length || !sha.contentEquals(actual)) { discard(); throw new IOException("PBW checksum mismatch; retry starts from zero"); }
        return bytes;
    }
    void discard() { file.delete(); new AtomicFile(metadata).delete(); }
}
