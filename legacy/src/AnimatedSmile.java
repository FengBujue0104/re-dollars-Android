package mk.ry.redollars.legacy;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import java.io.*;

/** Decode and composite on the picture worker. View draws only blit a bounded frame. */
final class AnimatedSmile extends Drawable implements Runnable {
    private final Bitmap[] frames;
    private final int[] ends;
    private final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
    private long start=-1;
    private AnimatedSmile(Bitmap[] frames,int[] ends) { this.frames=frames; this.ends=ends; }
    AnimatedSmile copy() { return new AnimatedSmile(frames,ends); }
    int footprint() { return frames.length*frames[0].getRowBytes()*frames[0].getHeight(); }

    private AnimatedSmile(GifFrames gif,int edge) throws IOException {
        int count=gif.count();
        int pixels=edge<=112 ? 49152 : 491520;
        float scale=(float)Math.min(1.0,Math.min((double)edge/Math.max(gif.width,gif.height),
            Math.sqrt((double)pixels/count/gif.width/gif.height)));
        int w=Math.max(1,(int)(gif.width*scale)),h=Math.max(1,(int)(gif.height*scale));
        frames=new Bitmap[count]; ends=new int[count];
        byte[] buffer=new byte[gif.scratchSize()];
        Bitmap stage=Bitmap.createBitmap(gif.width,gif.height,Bitmap.Config.ARGB_8888);
        Bitmap backup=null;
        Canvas canvas=new Canvas(stage);
        Paint erase=new Paint();
        erase.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        try {
            for (int i=0;i<count;i++) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                GifFrames.Frame f=gif.get(i);
                if (f.disposal==3) {
                    if (backup==null) backup=Bitmap.createBitmap(gif.width,gif.height,Bitmap.Config.ARGB_8888);
                    backup.eraseColor(0);
                    new Canvas(backup).drawBitmap(stage,0,0,null);
                }
                Bitmap tile=BitmapFactory.decodeByteArray(buffer,0,gif.standalone(f,buffer));
                if (tile==null) throw new IOException("GIF frame");
                canvas.drawBitmap(tile,f.left,f.top,null);
                tile.recycle();
                frames[i]=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
                new Canvas(frames[i]).drawBitmap(stage,null,new Rect(0,0,w,h),paint);
                ends[i]=(i==0 ? 0 : ends[i-1])+f.delay;
                if (f.disposal==2) canvas.drawRect(f.left,f.top,f.left+f.width,f.top+f.height,erase);
                if (f.disposal==3) { stage.eraseColor(0); canvas.drawBitmap(backup,0,0,null); }
            }
        } finally {
            stage.recycle();
            if (backup!=null) backup.recycle();
        }
    }

    static AnimatedSmile read(FileInputStream in,int width,int height,int edge) throws IOException {
        if ((long)width*height>160000 || in.getChannel().size()>512*1024) return null;
        in.getChannel().position(0);
        byte[] bytes=new byte[(int)in.getChannel().size()];
        new DataInputStream(in).readFully(bytes);
        try {
            GifFrames gif=new GifFrames(bytes);
            return gif.count()>1 ? new AnimatedSmile(gif,edge) : null;
        } catch (IOException unsupported) { return null; }
    }
    public int getIntrinsicWidth() { return frames[0].getWidth(); }
    public int getIntrinsicHeight() { return frames[0].getHeight(); }
    public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    public void setAlpha(int a) { paint.setAlpha(a); }
    public void setColorFilter(ColorFilter f) { paint.setColorFilter(f); }
    public void run() { invalidateSelf(); }
    public void draw(Canvas c) {
        long now=SystemClock.uptimeMillis();
        if (start<0) start=now;
        int elapsed=(int)((now-start)%ends[ends.length-1]),i=0;
        while (ends[i]<=elapsed) i++;
        c.drawBitmap(frames[i],null,getBounds(),paint);
        unscheduleSelf(this);
        if (isVisible()) scheduleSelf(this,now+Math.max(25,ends[i]-elapsed));
    }
}
