package mk.ry.redollars.legacy;

import android.app.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.URI;
import java.security.MessageDigest;

/** Fixtures in /data/local/tmp: large.webp, small.webp, smile.gif. No upload. */
public final class PictureCheck {
    private static Object field(Object o,String key) throws Exception {
        java.lang.reflect.Field f=o.getClass().getDeclaredField(key);
        f.setAccessible(true);
        return f.get(o);
    }
    private static void require(boolean test,String name) {
        if (!test) throw new AssertionError(name);
    }
    private static boolean changed(Bitmap a,Bitmap b) {
        for (int y=0;y<a.getHeight();y++) for (int x=0;x<a.getWidth();x++)
            if (a.getPixel(x,y)!=b.getPixel(x,y)) return true;
        return false;
    }
    private static File fixture(String name) { return new File("/data/local/tmp/"+name); }
    private static URI seed(Activity a,File file) throws Exception {
        URI u=URI.create("https://lsky.ry.mk/test/"+file.getName());
        seed(a,file,u);
        return u;
    }
    static void seed(Activity a,File file,URI u) throws Exception {
        StringBuilder name=new StringBuilder();
        for (byte b:MessageDigest.getInstance("SHA-256").digest(u.toASCIIString().getBytes("UTF-8")))
            name.append(Integer.toHexString((b&255)+256).substring(1));
        File dir=new File(a.getCacheDir(),"pictures"); dir.mkdirs();
        FileInputStream in=new FileInputStream(file);
        FileOutputStream out=new FileOutputStream(new File(dir,name.toString()));
        try { Media.copy(in,out); } finally { in.close(); out.close(); }
    }
    private static ImageView image(View root) {
        if (root instanceof ImageView && ((ImageView)root).getDrawable() instanceof BitmapDrawable)
            return (ImageView)root;
        if (root instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)root;
            for (int i=0;i<g.getChildCount();i++) {
                ImageView found=image(g.getChildAt(i));
                if (found!=null) return found;
            }
        }
        return null;
    }
    private static void await(final Instrumentation test,final Pictures pics,final String wanted) throws Exception {
        final String[] text={""};
        for (int i=0;i<180;i++) {
            test.runOnMainSync(new Runnable(){ public void run() {
                try { text[0]=((TextView)field(pics,"hint")).getText().toString(); }
                catch (Exception ignored) {}
            }});
            if (text[0].startsWith(wanted)) return;
            if (text[0].contains("失败")) break;
            SystemClock.sleep(150);
        }
        throw new AssertionError("Preview: "+text[0]);
    }
    public static void run(final Instrumentation test,final Activity a,Bundle report) throws Exception {
        report.putString("screen",a.getResources().getDisplayMetrics().widthPixels+"x"+a.getResources().getDisplayMetrics().heightPixels);
        report.putLong("heapMiB",Runtime.getRuntime().maxMemory()/1048576L);
        final Pictures pics=(Pictures)field(a,"pictures");
        report.putString("stage","webp");
        require(Pictures.bounds(fixture("small.webp")).outWidth==128,"lossy");
        require(Pictures.bounds(fixture("large.webp")).outWidth>600,"lossless");
        final URI source=seed(a,fixture("large.webp"));
        final ImageView[] thumb=new ImageView[1];
        test.runOnMainSync(new Runnable() { public void run() {
            thumb[0]=new ImageView(a);
            pics.bind(thumb[0],source,false);
            thumb[0].performClick();
        }});
        report.putString("stage","full");
        await(test,pics,"点图片");
        final Dialog dialog=(Dialog)field(pics,"dialog");
        final int[] widths=new int[3];
        for (int i=0;i<3;i++) {
            final int n=i;
            test.runOnMainSync(new Runnable(){ public void run() {
                ImageView v=image(dialog.getWindow().getDecorView());
                if (v==null) return;
                widths[n]=((BitmapDrawable)v.getDrawable()).getBitmap().getWidth();
                if (n<2) {
                    long now=SystemClock.uptimeMillis();
                    for (int k=0;k<2;k++) {
                        MotionEvent event=MotionEvent.obtain(now,now+k*40,k,v.getWidth()/2,v.getHeight()/2,0);
                        v.dispatchTouchEvent(event); event.recycle();
                    }
                } else dialog.dismiss();
            }});
            report.putInt("width"+n,widths[n]);
            if (i<2) await(test,pics,i==0?"局部原图":"点图片");
        }
        require(widths[1]>0 && widths[1]<widths[0] && widths[0]==widths[2],"tile");
        report.putString("stage","gif");
        final URI smile=seed(a,fixture("smile.gif"));
        test.runOnMainSync(new Runnable() { public void run() {
            pics.bind(thumb[0],smile,false);
        }});
        final AnimatedSmile[] bound=new AnimatedSmile[1];
        for (int i=0;i<50 && bound[0]==null;i++) {
            SystemClock.sleep(100);
            test.runOnMainSync(new Runnable() { public void run() {
                Drawable d=thumb[0].getDrawable();
                if (d instanceof AnimatedSmile) bound[0]=(AnimatedSmile)d;
            }});
        }
        require(bound[0]!=null,"GIF thumbnail");
        report.putString("gifThumbnail","OK");
        FileInputStream stream=new FileInputStream(fixture("smile.gif"));
        AnimatedSmile gif;
        try { gif=AnimatedSmile.read(stream,32,32,112); } finally { stream.close(); }
        require(gif!=null,"gif decode");
        gif.setBounds(0,0,48,48);
        Bitmap first=Bitmap.createBitmap(48,48,Bitmap.Config.ARGB_8888);
        Bitmap next=Bitmap.createBitmap(48,48,Bitmap.Config.ARGB_8888);
        gif.draw(new Canvas(first));
        for (int i=0;i<20;i++) {
            SystemClock.sleep(70);
            next.eraseColor(0);
            gif.draw(new Canvas(next));
            if (changed(first,next)) { report.putString("stage","animated"); return; }
        }
        throw new AssertionError("static gif");
    }
}
