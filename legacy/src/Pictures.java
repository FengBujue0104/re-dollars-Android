package mk.ry.redollars.legacy;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** One worker shared by thumbnails, preview and native-resolution tiles. */
final class Pictures {
    private final Activity owner;
    private final ThreadPoolExecutor queue=new ThreadPoolExecutor(1,1,10,TimeUnit.SECONDS,
        new ArrayBlockingQueue<Runnable>(40),new ThreadPoolExecutor.DiscardOldestPolicy());
    private final LinkedHashMap<URI,Bitmap> thumbs=new LinkedHashMap<URI,Bitmap>(16,.75f,true);
    private volatile Transport active;
    private AlertDialog dialog;
    private volatile int generation;
    private static final class Ticket {
        volatile boolean valid=true;
        int epoch;
    }
    Pictures(Activity a) { owner=a; }
    void reset(View v) {
        if (v.getTag() instanceof Ticket) ((Ticket)v.getTag()).valid=false;
        v.setTag(null);
        if (v instanceof ImageView) ((ImageView)v).setImageDrawable(null);
    }
    void stop() {
        generation++;
        if (dialog!=null) dialog.dismiss();
        queue.getQueue().clear();
        Transport t=active;
        if (t!=null) t.cancel();
        thumbs.clear();
    }
    void close() { stop(); queue.shutdownNow(); }

    private void download(URI u,Ticket token,OutputStream out) throws Exception {
        Transport t=new Transport(ReaderActivity.roots(owner),u,Proxy.NO_PROXY);
        active=t;
        try {
            if (!token.valid || token.epoch!=generation || Thread.currentThread().isInterrupted())
                throw new InterruptedIOException();
            Transport.Reply r=t.transfer(u,null,null,out);
            if (r.code!=200 || !r.type.startsWith("image/")) throw new IOException();
        } finally { active=null; }
    }

    // Unlink before writing so an interrupted masked preview cannot leave a cached file.
    private Bitmap privateImage(URI u,Ticket token,int size,float x,float y) throws Exception {
        File tmp=File.createTempFile("hidden",".part",owner.getCacheDir());
        FileOutputStream out=new FileOutputStream(tmp);
        try {
            FileInputStream in=new FileInputStream(tmp);
            try {
                if (!tmp.delete()) throw new IOException();
                download(u,token,out);
                return token.valid ? decode(in.getFD(),size,x,y) : null;
            } finally { in.close(); }
        } finally { out.close(); tmp.delete(); }
    }

    private File fetch(URI u,Ticket token) throws Exception {
        File dir=new File(owner.getCacheDir(),"pictures");
        dir.mkdirs();
        StringBuilder name=new StringBuilder();
        for (byte b:MessageDigest.getInstance("SHA-256").digest(u.toASCIIString().getBytes("UTF-8")))
            name.append(Integer.toHexString((b&255)+256).substring(1));
        File cached=new File(dir,name.toString());
        if (cached.isFile()) {
            cached.setLastModified(System.currentTimeMillis());
            return cached;
        }
        File tmp=File.createTempFile("img",".part",dir);
        boolean keep=false;
        try {
            OutputStream out=new FileOutputStream(tmp);
            try { download(u,token,out); } finally { out.close(); }
            if (tmp.length()==0) throw new IOException();
            File[] files=dir.listFiles();
            long total=0;
            if (files!=null) {
                Arrays.sort(files,new Comparator<File>() {
                    public int compare(File a,File b) {
                        long x=a.lastModified(),y=b.lastModified();
                        return x==y ? 0 : x>y ? -1 : 1;
                    }
                });
                int count=0;
                for (File f:files) {
                    if (f.equals(tmp)) continue;
                    if (f.getName().endsWith(".part") || ++count>=96 ||
                        (total+=f.length())+tmp.length()>8*1024*1024) f.delete();
                }
            }
            if (tmp.renameTo(cached)) return cached;
            keep=true;
            return tmp;
        } finally { if (!keep) tmp.delete(); }
    }
    static BitmapFactory.Options bounds(File f) throws IOException {
        FileInputStream in=new FileInputStream(f);
        try { return bounds(in.getFD()); } finally { in.close(); }
    }
    private static BitmapFactory.Options bounds(FileDescriptor f) throws IOException {
        BitmapFactory.Options o=new BitmapFactory.Options();
        o.inJustDecodeBounds=true;
        BitmapFactory.decodeFileDescriptor(f,null,o);
        Media.sample(o.outWidth,o.outHeight,640);
        o.inJustDecodeBounds=false;
        o.inPreferredConfig=Bitmap.Config.RGB_565;
        return o;
    }
    private static Bitmap decode(FileDescriptor f,int max,float x,float y) throws IOException {
        BitmapFactory.Options o=bounds(f);
        if (x>=0) {
            int w=Math.min(512,o.outWidth),h=Math.min(512,o.outHeight);
            int left=Math.max(0,Math.min(o.outWidth-w,(int)(o.outWidth*x)-w/2));
            int top=Math.max(0,Math.min(o.outHeight-h,(int)(o.outHeight*y)-h/2));
            BitmapRegionDecoder d=BitmapRegionDecoder.newInstance(f,false);
            if (d==null) throw new IOException();
            try { return d.decodeRegion(new Rect(left,top,left+w,top+h),o); }
            finally { d.recycle(); }
        }
        o.inSampleSize=Media.sample(o.outWidth,o.outHeight,max);
        return BitmapFactory.decodeFileDescriptor(f,null,o);
    }
    private void load(ImageView v,URI u,boolean secret,int size,float x,float y) {
        reset(v);
        if (size==72 && !secret && thumbs.containsKey(u)) { v.setImageBitmap(thumbs.get(u)); return; }
        Ticket token=new Ticket();
        v.setTag(token);
        v.setImageResource(android.R.drawable.ic_menu_gallery);
        int epoch=generation;
        token.epoch=epoch;
        queue.execute(new Runnable() { public void run() {
            if (!token.valid || token.epoch!=generation) return;
            Bitmap result=null;
            File f=null;
            try {
                if (secret) result=privateImage(u,token,size,x,y);
                else {
                    f=fetch(u,token);
                    FileInputStream in=new FileInputStream(f);
                    try { if (token.valid) result=decode(in.getFD(),size,x,y); }
                    finally { in.close(); }
                }
            } catch (Exception | OutOfMemoryError ignored) {
                if (f!=null) f.delete();
            } finally { if (f!=null && f.getName().endsWith(".part")) f.delete(); }
            Bitmap bitmap=result;
            owner.runOnUiThread(new Runnable() { public void run() {
                if (!token.valid || epoch!=generation) return;
                if (bitmap==null) {
                    v.setImageResource(android.R.drawable.ic_dialog_alert);
                    if (size>72) dialog.setTitle("加载失败或系统不支持此格式");
                    return;
                }
                if (size==72 && !secret) {
                    thumbs.put(u,bitmap);
                    if (thumbs.size()>12) thumbs.remove(thumbs.keySet().iterator().next());
                }
                v.setImageBitmap(bitmap);
                if (size>72) {
                    dialog.setTitle(x<0 ? "点图片查看局部原图" : "点图片返回全图");
                    v.setOnTouchListener(new View.OnTouchListener() { public boolean onTouch(View view,MotionEvent event) {
                        if (event.getAction()==MotionEvent.ACTION_UP) {
                            Matrix inv=new Matrix();
                            if (!v.getImageMatrix().invert(inv)) return true;
                            float[] p={event.getX(),event.getY()};
                            inv.mapPoints(p);
                            v.setOnTouchListener(null);
                            load(v,u,secret,640,x<0 ? Math.max(0,p[0]/v.getDrawable().getIntrinsicWidth()) : -1,
                                Math.max(0,p[1]/v.getDrawable().getIntrinsicHeight()));
                        }
                        return true;
                    }});
                }
            }});
        }});
    }
    void bind(ImageView v,URI u,boolean secret) {
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setContentDescription("点按查看图片");
        v.setOnClickListener(new View.OnClickListener() { public void onClick(View view) {
            ImageView large=new ImageView(owner);
            large.setMinimumHeight(owner.getResources().getDisplayMetrics().heightPixels/2);
            large.setScaleType(ImageView.ScaleType.FIT_CENTER);
            dialog=new AlertDialog.Builder(owner).setView(large).setTitle("正在加载…")
                .setNegativeButton("关闭",null).setNeutralButton("浏览器打开",new DialogInterface.OnClickListener() { public void onClick(DialogInterface d,int i) {
                    try { owner.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(u.toASCIIString()))); }
                    catch (ActivityNotFoundException e) { Toast.makeText(owner,"未找到浏览器",Toast.LENGTH_SHORT).show(); }
                }}).create();
            dialog.setOnDismissListener(new DialogInterface.OnDismissListener() { public void onDismiss(DialogInterface d) { reset(large); } });
            dialog.show();
            load(large,u,secret,640,-1,-1);
        }});
        v.setFocusable(false);
        load(v,u,secret,72,-1,-1);
    }
}
