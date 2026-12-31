package mk.ry.redollars.legacy;

import java.io.*;
import java.util.*;

/** Split the indexed GIF stream into stand-alone frames for the platform's still
 * decoder. Gingerbread Movie corrupts rows in partial-width delta frames. */
final class GifFrames {
    private final byte[] bytes;
    private final int paletteBytes;
    private final List<Frame> frames=new ArrayList<Frame>();
    final int width,height;

    static final class Frame {
        int left,top,width,height,disposal,delay;
        int paletteOffset,paletteLength,packed,transparent=-1,data,end;
    }
    private int u8(int i) throws IOException {
        if (i<0 || i>=bytes.length) throw new EOFException();
        return bytes[i]&255;
    }
    private int u16(int i) throws IOException { return u8(i)+(u8(i+1)<<8); }
    private int skipBlocks(int i) throws IOException {
        for (;;) {
            int n=u8(i++);
            if (n==0) return i;
            i+=n;
        }
    }
    private static int colors(int flags) { return (flags&128)==0 ? 0 : 6<<(flags&7); }
    GifFrames(byte[] bytes) throws IOException {
        this.bytes=bytes;
        if (bytes.length>512*1024 || u8(0)!='G'||u8(1)!='I'||u8(2)!='F') throw new IOException();
        width=u16(6); height=u16(8);
        if (width<1 || height<1 || (long)width*height>160000) throw new IOException();
        paletteBytes=colors(u8(10));
        int p=13+paletteBytes,delay=100,disposal=0,transparent=-1;
        long pixels=0;
        for (;;) {
            int b=u8(p++);
            if (b==59) break;
            if (b==33) {
                int kind=u8(p++);
                if (kind==249) {
                    if (u8(p)!=4 || u8(p+5)!=0) throw new IOException();
                    int flags=u8(p+1);
                    disposal=(flags>>2)&7;
                    transparent=(flags&1)!=0 ? u8(p+4) : -1;
                    delay=u16(p+2)*10;
                    if (delay<20) delay=100;
                }
                p=skipBlocks(p);
                continue;
            }
            if (b!=44 || frames.size()>=160) throw new IOException();
            Frame f=new Frame();
            f.left=u16(p); f.top=u16(p+2); f.width=u16(p+4); f.height=u16(p+6);
            if (f.width==0 || f.height==0 || f.left+f.width>width || f.top+f.height>height ||
                (pixels+=(long)f.width*f.height)>3000000L) throw new IOException();
            f.packed=u8(p+8); p+=9;
            f.paletteLength=colors(f.packed); f.paletteOffset=p;
            if (f.paletteLength==0) {
                f.paletteLength=paletteBytes;
                f.paletteOffset=13;
                f.packed=(f.packed&64)|(u8(10)&7);
            } else p+=f.paletteLength;
            if (f.paletteLength==0 || u8(p)>8) throw new IOException();
            f.delay=delay; f.disposal=disposal; f.transparent=transparent;
            f.data=p; f.end=skipBlocks(p+1);
            frames.add(f);
            p=f.end; delay=100; disposal=0; transparent=-1;
        }
    }
    int count() { return frames.size(); }
    Frame get(int index) { return frames.get(index); }
    private static void put(byte[] out,int i,int n) {
        out[i]=(byte)n; out[i+1]=(byte)(n>>8);
    }
    int standalone(Frame f,byte[] out) {
        System.arraycopy(bytes,0,out,0,13);
        put(out,6,f.width); put(out,8,f.height);
        out[10]=(byte)(0xf0|(f.packed&7));
        out[11]=0; out[12]=0;
        System.arraycopy(bytes,f.paletteOffset,out,13,f.paletteLength);
        int i=13+f.paletteLength;
        if (f.transparent>=0) {
            out[i++]=33; out[i++]=(byte)249; out[i++]=4; out[i++]=1;
            put(out,i,0); i+=2; out[i++]=(byte)f.transparent; out[i++]=0;
        }
        out[i++]=44;
        put(out,i,0); put(out,i+2,0); put(out,i+4,f.width); put(out,i+6,f.height);
        out[i+8]=(byte)(f.packed&64); i+=9;
        System.arraycopy(bytes,f.data,out,i,f.end-f.data); i+=f.end-f.data;
        out[i++]=59;
        return i;
    }
    int scratchSize() {
        int n=0;
        for (Frame f:frames) n=Math.max(n,32+f.paletteLength+f.end-f.data);
        return n;
    }
}
