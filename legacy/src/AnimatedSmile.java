package mk.ry.redollars.legacy;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import java.io.*;

/** Only small GIFs use Movie. Frames are requested while the drawable is painted. */
final class AnimatedSmile extends Drawable implements Runnable {
    private final Movie movie;
    private final long start=SystemClock.uptimeMillis();
    private AnimatedSmile(Movie movie) { this.movie=movie; }

    static AnimatedSmile read(FileInputStream in,int width,int height) throws IOException {
        if ((long)width*height>160000 || in.getChannel().size()>512*1024) return null;
        in.getChannel().position(0);
        byte[] bytes=new byte[(int)in.getChannel().size()];
        new DataInputStream(in).readFully(bytes);
        if (!Media.animate(bytes)) return null;
        Movie m=Movie.decodeByteArray(bytes,0,bytes.length);
        return m!=null && m.duration()>0 ? new AnimatedSmile(m) : null;
    }
    public int getIntrinsicWidth() { return movie.width(); }
    public int getIntrinsicHeight() { return movie.height(); }
    public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    public void setAlpha(int a) {}
    public void setColorFilter(ColorFilter f) {}
    public void run() { invalidateSelf(); }
    public void draw(Canvas c) {
        long now=SystemClock.uptimeMillis();
        movie.setTime((int)((now-start)%movie.duration()));
        Rect b=getBounds();
        c.save();
        c.translate(b.left,b.top);
        c.scale((float)b.width()/movie.width(),(float)b.height()/movie.height());
        movie.draw(c,0,0);
        c.restore();
        unscheduleSelf(this);
        if (isVisible()) scheduleSelf(this,now+65);
    }
}
