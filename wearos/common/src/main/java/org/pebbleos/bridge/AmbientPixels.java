package org.pebbleos.bridge;

/** Ordered monochrome rendering for devices that explicitly require low-bit ambient. */
public final class AmbientPixels {
    private static final int[] BAYER=new int[64];
    static {
        int[] seed={0,2,3,1};
        for(int y=0;y<8;y++)for(int x=0;x<8;x++) {
            int value=0;for(int bit=0;bit<3;bit++)value=4*value+seed[((y>>bit)&1)*2+((x>>bit)&1)];
            BAYER[y*8+x]=value;
        }
    }
    public static int lowBit(int argb,int x,int y) {
        int luma=(77*((argb>>>16)&255)+150*((argb>>>8)&255)+29*(argb&255))>>>8;
        return luma*2048>(2*BAYER[(y&7)*8+(x&7)]+1)*25500 ? 0xffffffff:0xff000000;
    }
}
