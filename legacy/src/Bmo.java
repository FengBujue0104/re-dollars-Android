package mk.ry.redollars.legacy;

import android.graphics.*;
import android.util.Base64;
import java.io.*;
import java.net.URI;
import java.util.*;
import org.json.*;

/** Compact Bangumi faces. Keep the manifest and layer order identical to the regular client. */
final class Bmo {
    interface Source {
        byte[] manifest() throws Exception;
        Bitmap part(URI uri) throws Exception;
    }
    private static final class Part {
        final String id,category;
        final int layer,order;
        final URI uri;
        Part(String key,JSONObject cat,JSONObject item,int index) throws Exception {
            category=key;
            String name=item.getString("id");
            id=name.matches("[0-9]+") && !item.optBoolean("custom") ? cat.optString("id",key)+name : name;
            layer=item.optInt("layer",cat.optInt("layer",0));
            order=item.optInt("order",index);
            String src=item.getString("src").replaceFirst("^\\./","");
            uri=src.matches("assets/[A-Za-z0-9_/-]+\\.png") ? Media.parse("https://bgm.tv/js/lib/bmo/"+src) : null;
        }
    }
    private List<Part> table;
    // Android 2.3 does not guarantee JSONObject.keys() insertion order.
    private static List<Part> parse(byte[] bytes) throws Exception {
        if (bytes.length>131072) throw new IOException();
        JSONTokener input=new JSONTokener(new String(bytes,"UTF-8"));
        if (input.nextClean()!='{') throw new IOException();
        TreeMap<Integer,List<Part>> versions=new TreeMap<Integer,List<Part>>();
        int total=0;
        while (true) {
            String name=(String)input.nextValue();
            if (input.nextClean()!=':') throw new IOException();
            JSONObject cat=(JSONObject)input.nextValue();
            JSONArray items=cat.optJSONArray("items");
            if (items!=null) for (int i=0;i<items.length();i++) {
                JSONObject item=items.optJSONObject(i);
                if (item==null || !item.has("id") || !item.has("src")) continue;
                if (++total>1024) throw new IOException();
                int v=Math.max(1,item.optInt("version",1));
                if (!versions.containsKey(v)) versions.put(v,new ArrayList<Part>());
                versions.get(v).add(new Part(name,cat,item,i));
            }
            char next=input.nextClean();
            if (next=='}') break;
            if (next!=',') throw new IOException();
        }
        Set<String> ids=new HashSet<String>();
        List<Part> out=new ArrayList<Part>();
        for (List<Part> list:versions.values()) for (Part p:list) if (ids.add(p.id)) out.add(p);
        return out;
    }

    private static int read(ByteArrayInputStream in) throws IOException {
        int value=0;
        for (int shift=0;shift<28;shift+=7) {
            int b=in.read();
            if (b<0) throw new EOFException();
            value|=(b&127)<<shift;
            if (b<128) return value;
        }
        throw new IOException();
    }
    private static int signed(ByteArrayInputStream in) throws IOException {
        int n=read(in);
        return (n>>>1)^-(n&1);
    }
    private static final class Layer implements Comparable<Layer> {
        final Part part;
        float rotation,x,y,sx=1,sy=1;
        int h,l,s;
        Layer(Part part,int flags,ByteArrayInputStream in) throws Exception {
            this.part=part;
            int transform=(flags&1)!=0 ? read(in) : 0;
            rotation=((transform>>2)&3)*90;
            if ((flags&2)!=0) h=signed(in);
            if ((flags&4)!=0) l=signed(in);
            if ((flags&8)!=0) s=signed(in);
            if ((flags&16)!=0) x=signed(in);
            if ((flags&32)!=0) y=signed(in);
            if ((flags&64)!=0) {
                int size=read(in);
                if (size>in.available()) throw new IOException();
                byte[] extra=new byte[size];
                if (in.read(extra)!=size) throw new IOException();
                JSONObject a=new JSONObject(new String(extra,"UTF-8"));
                rotation=(float)a.optDouble("rotate",rotation);
                sx=(float)a.optDouble("scaleX",a.optDouble("scale",1));
                sy=(float)a.optDouble("scaleY",a.optDouble("scale",1));
                x=(float)a.optDouble("x",x);
                y=(float)a.optDouble("y",y);
            }
            if (!(Math.abs(sx)<=16 && Math.abs(sy)<=16 && Math.abs(x)<=512 &&
                Math.abs(y)<=512 && Math.abs(rotation)<=36000)) throw new IOException();
            if ((transform&1)!=0) sx=-sx;
            if ((transform&2)!=0) sy=-sy;
        }
        public int compareTo(Layer other) {
            if (part.layer!=other.part.layer) return part.layer<other.part.layer?-1:1;
            int category=part.category.compareTo(other.part.category);
            return category!=0 ? category : part.order==other.part.order ? 0 : part.order<other.part.order ? -1 : 1;
        }
    }
    Bitmap render(String code,Source source) throws Exception {
        String payload=code.substring(4).replaceFirst("^[_:-]","");
        if (payload.length()==0 || payload.length()>512) throw new IOException();
        ByteArrayInputStream in=new ByteArrayInputStream(Base64.decode(payload,Base64.URL_SAFE|Base64.NO_WRAP));
        if (table==null) table=parse(source.manifest());
        List<Layer> layers=new ArrayList<Layer>();
        while (in.available()>0) {
            int n=read(in),index=n>>>7;
            if (index>=table.size() || layers.size()>=12) throw new IOException();
            Part p=table.get(index);
            if (p.uri==null) throw new IOException();
            layers.add(new Layer(p,n&127,in));
        }
        if (layers.isEmpty()) throw new IOException();
        Collections.sort(layers);
        Bitmap face=Bitmap.createBitmap(63,63,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(face);
        RectF area=new RectF(-31.5f,-31.5f,31.5f,31.5f);
        for (Layer layer:layers) {
            Bitmap bmp=source.part(layer.part.uri);
            if (bmp==null) throw new IOException();
            if ((layer.h|layer.s|layer.l)!=0) bmp=shade(bmp,layer);
            canvas.save();
            canvas.translate(31.5f+layer.x,31.5f+layer.y);
            canvas.rotate(layer.rotation);
            canvas.scale(layer.sx,layer.sy);
            canvas.drawBitmap(bmp,null,area,null);
            canvas.restore();
        }
        return face;
    }
    private static float clamp(float v) { return Math.max(0f,Math.min(1f,v)); }
    private static int channel(float v) { return Math.round(clamp(v)*255f); }
    private static Bitmap shade(Bitmap src,Layer layer) {
        int w=src.getWidth(),h=src.getHeight();
        int[] data=new int[w*h];
        src.getPixels(data,0,w,0,0,w,h);
        for (int i=0;i<data.length;i++) {
            int p=data[i]; if ((p>>>24)==0) continue;
            float r=Color.red(p)/255f,g=Color.green(p)/255f,b=Color.blue(p)/255f;
            float max=Math.max(r,Math.max(g,b)),min=Math.min(r,Math.min(g,b)),d=max-min;
            float l=(max+min)/2f,s=d==0?0:d/(1-Math.abs(2*l-1));
            float hue=d==0?0:max==r?(g-b)/d:max==g?2+(b-r)/d:4+(r-g)/d;
            hue=((hue+layer.h%360/60f)%6+6)%6;
            l=clamp(l+layer.l/100f); s=clamp(s+layer.s/100f);
            float c=(1-Math.abs(2*l-1))*s,x=c*(1-Math.abs(hue%2-1)),m=l-c/2;
            r=hue<1||hue>=5?c:hue<2||hue>=4?x:0;
            g=hue>=1&&hue<3?c:hue<4?x:0;
            b=hue>=3&&hue<5?c:hue>=2?x:0;
            data[i]=Color.argb(p>>>24,channel(r+m),channel(g+m),channel(b+m));
        }
        return Bitmap.createBitmap(data,w,h,Bitmap.Config.ARGB_8888);
    }
}
