package mk.ry.redollars.legacy;

import android.graphics.Bitmap;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;

final class WebImage {
    private static native int[] pixels(ByteBuffer data,int limit,int x,int y);
    private static boolean loaded;

    private static synchronized void ensureLoaded() throws IOException {
        if (!loaded) {
            try { System.loadLibrary("smallwebp"); loaded=true; }
            catch (LinkageError e) { throw new IOException("Decoder unavailable"); }
        }
    }

    static ByteBuffer map(FileInputStream in) throws IOException {
        FileChannel c=in.getChannel();
        if (c.size()<12 || c.size()>Media.MAX) return null;
        ByteBuffer header=ByteBuffer.allocate(12);
        if (c.read(header,0)!=12 || header.getInt(0)!=0x52494646 || header.getInt(8)!=0x57454250) return null;
        ensureLoaded();
        return c.map(FileChannel.MapMode.READ_ONLY,0,c.size());
    }

    static int[] bounds(ByteBuffer b) throws IOException {
        int[] info=pixels(b,0,-1,-1);
        if (info==null) throw new IOException("Unsupported WebP");
        Media.sample(info[0],info[1],640);
        return info;
    }

    static Bitmap decode(ByteBuffer b,int edge,float x,float y) throws IOException {
        int[] info=bounds(b);
        int[] result=pixels(b,edge,x<0?-1:(int)(info[0]*x),(int)(info[1]*y));
        if (result==null) throw new IOException("WebP decode failed");
        return Bitmap.createBitmap(result,2,result[0],result[0],result[1],Bitmap.Config.ARGB_8888);
    }
}
