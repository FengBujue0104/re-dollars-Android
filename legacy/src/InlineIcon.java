package mk.ry.redollars.legacy;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.style.ReplacementSpan;
import android.widget.TextView;
import java.lang.ref.WeakReference;

/** Fixed metrics keep text stable while small, asynchronous icons arrive. */
final class InlineIcon extends ReplacementSpan implements Drawable.Callback {
    final String key;
    private final int edge;
    private WeakReference<TextView> owner;
    private Drawable drawable;
    private boolean failed;
    private final Rect hit=new Rect();
    boolean contains(int x,int y) { return hit.contains(x,y); }
    InlineIcon(String key,int edge) { this.key=key; this.edge=edge; }
    void set(TextView view,Drawable value) {
        owner=new WeakReference<TextView>(view);
        drawable=value;
        failed=value==null;
        if (value!=null) value.setCallback(this);
        view.invalidate();
    }
    void clear() {
        if (drawable instanceof AnimatedSmile) unscheduleDrawable(drawable,(AnimatedSmile)drawable);
        if (drawable!=null) drawable.setCallback(null);
        drawable=null;
        owner=null;
    }
    public int getSize(Paint p,CharSequence s,int start,int end,Paint.FontMetricsInt fm) {
        if (fm!=null) {
            int center=(p.getFontMetricsInt().ascent+p.getFontMetricsInt().descent)/2;
            fm.top=fm.ascent=center-edge/2;
            fm.bottom=fm.descent=fm.ascent+edge;
        }
        return edge+2;
    }
    public void draw(Canvas c,CharSequence s,int start,int end,float x,int top,int y,int bottom,Paint p) {
        float cy=y+(p.ascent()+p.descent())/2;
        hit.set(Math.round(x),Math.round(cy)-edge/2,Math.round(x)+edge,Math.round(cy)-edge/2+edge);
        if (drawable==null) {
            String label=failed ? "?" : "…";
            c.drawText(label,x+(edge-p.measureText(label))/2,y,p);
            return;
        }
        int w=Math.max(1,drawable.getIntrinsicWidth()),h=Math.max(1,drawable.getIntrinsicHeight());
        float ratio=(float)edge/Math.max(w,h);
        w=Math.round(w*ratio); h=Math.round(h*ratio);
        int left=Math.round(x)+(edge-w)/2,t=Math.round(cy)-h/2;
        drawable.setBounds(left,t,left+w,t+h);
        drawable.draw(c);
    }
    public void invalidateDrawable(Drawable d) {
        TextView view=owner==null ? null : owner.get();
        if (view!=null) view.invalidate();
    }
    public void scheduleDrawable(Drawable d,Runnable work,long when) {
        TextView view=owner==null ? null : owner.get();
        if (view!=null && view.isShown()) view.postDelayed(work,Math.max(0,when-SystemClock.uptimeMillis()));
    }
    public void unscheduleDrawable(Drawable d,Runnable work) {
        TextView view=owner==null ? null : owner.get();
        if (view!=null) view.removeCallbacks(work);
    }
}
