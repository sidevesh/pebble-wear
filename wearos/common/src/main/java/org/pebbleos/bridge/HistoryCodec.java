package org.pebbleos.bridge;

import java.io.*;
import java.util.zip.*;

/** Bounded history payload; an Asset avoids the small DataItem limit. */
public final class HistoryCodec {
    public static byte[] encode(long[] pairs) throws IOException {
        if (pairs.length>86400 || pairs.length%2!=0) throw new IOException("Invalid history length");
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try (DataOutputStream out=new DataOutputStream(new GZIPOutputStream(bytes))) {
            out.writeInt(pairs.length/2); for(long value:pairs) out.writeLong(value);
        }
        return bytes.toByteArray();
    }
    public static long[] decode(InputStream stream) throws IOException {
        try (DataInputStream in=new DataInputStream(new GZIPInputStream(stream))) {
            int count=in.readInt(); if(count<0 || count>43200) throw new IOException("Invalid history length");
            long[] values=new long[count*2]; for(int i=0;i<values.length;i++) values[i]=in.readLong();
            if(in.read()!=-1) throw new IOException("Trailing history data");
            return values;
        }
    }
}
