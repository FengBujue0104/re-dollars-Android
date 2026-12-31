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
    private final Bmo bmo=new Bmo();
    // Worker-only cache. Copies share immutable bitmaps but have separate draw callbacks.
    private final LinkedHashMap<String,Object> symbols=new LinkedHashMap<String,Object>(16,.75f,true);
    private int symbolBytes;
    private int symbolGeneration;
    private static int footprint(Object symbol) {
        if (symbol instanceof AnimatedSmile) return ((AnimatedSmile)symbol).footprint();
        Bitmap bmp=(Bitmap)symbol;
        return bmp.getRowBytes()*bmp.getHeight();
    }
    private void remember(String key,Object symbol) {
        symbols.put(key,symbol);
        symbolBytes+=footprint(symbol);
        while (symbolBytes>768*1024 || symbols.size()>48) {
            String oldest=symbols.keySet().iterator().next();
            symbolBytes-=footprint(symbols.remove(oldest));
        }
    }
    private volatile Transport active;
    private Dialog dialog;
    private TextView hint;
    private static final int THUMB=112;
    private int fullEdge() {
        return Math.min(640,Math.max(360,owner.getResources().getDisplayMetrics().heightPixels));
    }
    private int tileEdge() {
        return Math.min(384,Math.max(128,owner.getResources().getDisplayMetrics().widthPixels*2/3));
    }
    private volatile int generation;
    private static final class Ticket {
        volatile boolean valid=true;
        int epoch;
        java.util.List<InlineIcon> icons;
    }
    Pictures(Activity a) { owner=a; }
    void reset(View v) {
        if (v.getTag() instanceof Ticket) {
            Ticket t=(Ticket)v.getTag();
            t.valid=false;
            if (t.icons!=null) for (InlineIcon icon:t.icons) icon.clear();
        }
        v.setTag(null);
        if (v instanceof ImageView) {
            ImageView view=(ImageView)v;
            if (view.getDrawable() instanceof AnimatedSmile)
                view.unscheduleDrawable(view.getDrawable());
            view.setImageDrawable(null);
        }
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
            if (r.code!=200 || !(Media.MANIFEST.equals(u) ? r.type.startsWith("application/json") : r.type.startsWith("image/"))) throw new IOException();
        } finally { active=null; }
    }

    // Unlink before writing so an interrupted masked preview cannot leave a cached file.
    private Object privateImage(URI u,Ticket token,int size,float x,float y) throws Exception {
        File tmp=File.createTempFile("hidden",".part",owner.getCacheDir());
        FileOutputStream out=new FileOutputStream(tmp);
        try {
            FileInputStream in=new FileInputStream(tmp);
            try {
                if (!tmp.delete()) throw new IOException();
                download(u,token,out);
                return token.valid ? decode(in,size,x,y) : null;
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
        try {
            java.nio.ByteBuffer b=WebImage.map(in);
            if (b!=null) {
                int[] dim=WebImage.bounds(b);
                BitmapFactory.Options o=new BitmapFactory.Options();
                o.outWidth=dim[0]; o.outHeight=dim[1]; o.outMimeType="image/webp";
                return o;
            }
            return bounds(in.getFD());
        } finally { in.close(); }
    }
    private static BitmapFactory.Options bounds(FileDescriptor f) throws IOException {
        BitmapFactory.Options o=new BitmapFactory.Options();
        o.inJustDecodeBounds=true;
        BitmapFactory.decodeFileDescriptor(f,null,o);
        Media.sample(o.outWidth,o.outHeight,640);
        o.inJustDecodeBounds=false;
        o.inPreferredConfig=Bitmap.Config.ARGB_8888;
        return o;
    }
    private Object decode(FileInputStream in,int max,float x,float y) throws IOException {
        java.nio.ByteBuffer web=WebImage.map(in);
        if (web!=null) return WebImage.decode(web,x>=0 ? tileEdge() : max,x,y);
        FileDescriptor f=in.getFD();
        BitmapFactory.Options o=bounds(f);
        int width=o.outWidth,height=o.outHeight;
        if (x<0 && "image/gif".equalsIgnoreCase(o.outMimeType)) {
            AnimatedSmile gif=AnimatedSmile.read(in,width,height,max);
            if (gif!=null) return gif;
        }
        in.getChannel().position(0);
        if (x>=0) {
            int w=Math.min(tileEdge(),width),h=Math.min(tileEdge(),height);
            int left=Math.max(0,Math.min(width-w,(int)(width*x)-w/2));
            int top=Math.max(0,Math.min(height-h,(int)(height*y)-h/2));
            try {
                BitmapRegionDecoder d=BitmapRegionDecoder.newInstance(f,false);
                if (d!=null) try {
                    Bitmap part=d.decodeRegion(new Rect(left,top,left+w,top+h),o);
                    if (part!=null) return part;
                } finally { d.recycle(); }
            } catch (IOException | RuntimeException unsupported) { /* old codecs */ }
            // Only decode the whole source as a fallback when its allocation is bounded.
            if ((long)width*height>420000) throw new IOException("Tile unsupported");
            in.getChannel().position(0);
            Bitmap full=BitmapFactory.decodeFileDescriptor(f,null,o);
            return full==null ? null : Bitmap.createBitmap(full,left,top,w,h);
        }
        o.inSampleSize=Media.sample(width,height,max);
        Bitmap bitmap=BitmapFactory.decodeFileDescriptor(f,null,o);
        if (max==THUMB && bitmap!=null && Math.max(bitmap.getWidth(),bitmap.getHeight())>max) {
            float scale=(float)max/Math.max(bitmap.getWidth(),bitmap.getHeight());
            return Bitmap.createScaledBitmap(bitmap,Math.max(1,Math.round(bitmap.getWidth()*scale)),
                Math.max(1,Math.round(bitmap.getHeight()*scale)),true);
        }
        return bitmap;
    }
    private Object read(URI u,boolean secret,Ticket token,int size,float x,float y) throws Exception {
        if (secret) return privateImage(u,token,size,x,y);
        File f=fetch(u,token);
        try {
            FileInputStream in=new FileInputStream(f);
            try { return token.valid ? decode(in,size,x,y) : null; }
            finally { in.close(); }
        } catch (IOException e) {
            f.delete();
            throw e;
        } finally { if (f.getName().endsWith(".part")) f.delete(); }
    }

    // One job per text row. Rebinding invalidates all of its pending icons together.
    void bindText(TextView view,Markup.Result rendered,boolean secret) {
        reset(view);
        view.setText(rendered.text);
        if (rendered.icons.isEmpty()) return;
        Ticket t=new Ticket();
        t.epoch=generation;
        t.icons=rendered.icons;
        view.setTag(t);
        queue.execute(new Runnable() { public void run() {
            Bmo.Source source=new Bmo.Source() {
                public byte[] manifest() throws Exception {
                    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                    download(Media.MANIFEST,t,bytes);
                    return bytes.toByteArray();
                }
                public Bitmap part(URI u) throws Exception { return (Bitmap)read(u,secret,t,THUMB,-1,-1); }
            };
            if (symbolGeneration!=t.epoch) {
                symbols.clear();
                symbolBytes=0;
                symbolGeneration=t.epoch;
            }
            for (InlineIcon icon:t.icons) {
                if (!t.valid || generation!=t.epoch) return;
                Object result=secret ? null : symbols.get(icon.key);
                if (result==null) try {
                    result=icon.key.startsWith("bmoC") ? bmo.render(icon.key,source) :
                        read(URI.create(icon.key),secret,t,THUMB,-1,-1);
                    if (result!=null && !secret) remember(icon.key,result);
                } catch (Exception | OutOfMemoryError ignored) {}
                final Object decoded=result instanceof AnimatedSmile ? ((AnimatedSmile)result).copy() : result;
                owner.runOnUiThread(new Runnable() { public void run() {
                    if (t.valid && generation==t.epoch) {
                        icon.set(view,decoded instanceof Bitmap ?
                            new android.graphics.drawable.BitmapDrawable(owner.getResources(),(Bitmap)decoded) :
                            (AnimatedSmile)decoded);
                    }
                }});
            }
        }});
    }

    private void load(ImageView v,URI u,boolean secret,int size,float x,float y) {
        reset(v);
        if (size==THUMB && !secret && thumbs.containsKey(u)) { v.setImageBitmap(thumbs.get(u)); return; }
        Ticket token=new Ticket();
        v.setTag(token);
        v.setImageResource(android.R.drawable.ic_menu_gallery);
        int epoch=generation;
        token.epoch=epoch;
        queue.execute(new Runnable() { public void run() {
            if (!token.valid || token.epoch!=generation) return;
            Object result=null;
            try { result=read(u,secret,token,size,x,y); }
            catch (Exception | OutOfMemoryError ignored) {}
            Bitmap bitmap=result instanceof Bitmap ? (Bitmap)result : null;
            AnimatedSmile animation=result instanceof AnimatedSmile ? (AnimatedSmile)result : null;
            owner.runOnUiThread(new Runnable() { public void run() {
                if (!token.valid || epoch!=generation) return;
                if (animation!=null) {
                    v.setImageDrawable(animation);
                    if (size>THUMB) hint.setText("动图播放中");
                    return;
                }
                if (bitmap==null) {
                    v.setImageResource(android.R.drawable.ic_dialog_alert);
                    if (size>THUMB) {
                        hint.setText(x<0 ? "图片无法解码或连接失败" : "不支持分块，点此返回全图");
                        v.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View ignored) { load(v,u,secret,fullEdge(),-1,-1); }
                        });
                    }
                    return;
                }
                if (size==THUMB && !secret) {
                    thumbs.put(u,bitmap);
                    if (thumbs.size()>12) thumbs.remove(thumbs.keySet().iterator().next());
                }
                v.setImageBitmap(bitmap);
                if (size>THUMB) {
                    hint.setText(x<0 ? "点图片放大局部" : "局部原图 · 点按还原");
                    v.setOnClickListener(null);
                    v.setOnTouchListener(new View.OnTouchListener() { public boolean onTouch(View view,MotionEvent event) {
                        if (event.getAction()==MotionEvent.ACTION_UP) {
                            Matrix inv=new Matrix();
                            if (!v.getImageMatrix().invert(inv)) return true;
                            float[] p={event.getX(),event.getY()};
                            inv.mapPoints(p);
                            v.setOnTouchListener(null);
                            hint.setText("加载中…");
                            load(v,u,secret,fullEdge(),x<0 ? Math.max(0,p[0]/v.getDrawable().getIntrinsicWidth()) : -1,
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
            preview(u,secret);
        }});
        v.setFocusable(false);
        load(v,u,secret,THUMB,-1,-1);
    }

    boolean previewInline(TextView view,int screenX,int screenY,boolean secret) {
        if (!(view.getTag() instanceof Ticket) || view.getVisibility()!=View.VISIBLE) return false;
        Ticket token=(Ticket)view.getTag();
        int[] origin=new int[2];
        view.getLocationOnScreen(origin);
        int x=screenX-origin[0]-view.getTotalPaddingLeft()+view.getScrollX();
        int y=screenY-origin[1]-view.getTotalPaddingTop()+view.getScrollY();
        for (InlineIcon icon:token.icons) {
            if (icon.contains(x,y) && !icon.key.startsWith("bmoC")) {
                preview(URI.create(icon.key),secret);
                return true;
            }
        }
        return false;
    }
    private void preview(URI u,boolean secret) {
        ImageView large=new ImageView(owner);
        large.setScaleType(ImageView.ScaleType.FIT_CENTER);
        dialog=new Dialog(owner,android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout root=new LinearLayout(owner);
        root.setOrientation(LinearLayout.VERTICAL);
        hint=new TextView(owner);
        hint.setText("加载中…");
        hint.setTextColor(Color.WHITE);
        hint.setGravity(Gravity.CENTER);
        root.addView(hint,-1,-2);
        root.addView(large,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout actions=new LinearLayout(owner);
        Button close=new Button(owner),external=new Button(owner);
        close.setText("关闭"); external.setText("浏览器打开");
        close.setTextSize(13); external.setTextSize(13);
        close.setOnClickListener(new View.OnClickListener() { public void onClick(View button) { dialog.dismiss(); } });
        external.setOnClickListener(new View.OnClickListener() { public void onClick(View button) {
            try { owner.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(u.toASCIIString()))); }
            catch (ActivityNotFoundException e) { Toast.makeText(owner,"未找到浏览器",Toast.LENGTH_SHORT).show(); }
        }});
        actions.addView(close,new LinearLayout.LayoutParams(0,-2,1));
        actions.addView(external,new LinearLayout.LayoutParams(0,-2,1));
        root.addView(actions,-1,-2);
        dialog.setContentView(root);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() { public void onDismiss(DialogInterface d) { reset(large); } });
        dialog.show();
        dialog.getWindow().setLayout(-1,-1);
        load(large,u,secret,fullEdge(),-1,-1);
    }
}
