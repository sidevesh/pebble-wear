package org.pebbleos.bridge;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Preserve measured interval counts; never distribute a total into invented minutes. */
public final class StepIntervals {
    public static final int LIMIT=43200;
    public static final class Builder {
        private final List<long[]> rows=new ArrayList<>();
        private boolean overflow;
        public void add(long start,long end,long steps) {
            if(end<=start || steps<0 || steps>Integer.MAX_VALUE)return;
            if(rows.size()==LIMIT) {overflow=true;return;}
            rows.add(new long[]{start,end,steps});
        }
        public long[] build() {
            if(overflow)return new long[0];
            rows.sort(Comparator.comparingLong(r->r[0]));
            List<long[]> safe=new ArrayList<>();
            for(int i=0;i<rows.size();) {
                long[] row=rows.get(i++);long end=row[1];boolean ambiguous=false;
                while(i<rows.size() && rows.get(i)[0]<end) {
                    long[] next=rows.get(i++);
                    if(next[0]!=row[0] || next[1]!=row[1] || next[2]!=row[2])ambiguous=true;
                    end=Math.max(end,next[1]);
                }
                if(!ambiguous)safe.add(row);
            }
            long[] result=new long[safe.size()*3];int at=0;
            for(long[] row:safe)for(long value:row)result[at++]=value;
            return result;
        }
    }
    public static byte[] encode(long[] rows) throws IOException {
        if(rows.length%3!=0 || rows.length>LIMIT*3)throw new IOException("Invalid step history");
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(DataOutputStream out=new DataOutputStream(new GZIPOutputStream(bytes))) {out.writeInt(rows.length/3);for(long value:rows)out.writeLong(value);}
        return bytes.toByteArray();
    }
    public static long[] decode(InputStream stream) throws IOException {
        try(DataInputStream input=new DataInputStream(new GZIPInputStream(stream))) {
            int count=input.readInt();if(count<0 || count>LIMIT)throw new IOException("Invalid step history");
            long[] rows=new long[count*3];for(int i=0;i<rows.length;i++)rows[i]=input.readLong();
            if(input.read()!=-1)throw new IOException("Trailing step history");return rows;
        }
    }
}
