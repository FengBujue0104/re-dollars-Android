package mk.ry.redollars.legacy;

import java.io.*;
import java.net.URI;
import java.util.*;
import java.util.regex.*;
import org.json.JSONObject;

final class Media {
    static final int MAX=4*1024*1024;
    static final URI UPLOAD=URI.create("https://up.ry.mk/api/upload");
    private static final Pattern TAG=Pattern.compile(
        "(?is)\\[(img|sticker|emoji)(?:=[^\\]]*)?\\](.*?)\\[/\\1\\]|\\((bgm|musume_|blake_)([0-9]{1,3})\\)");
    static boolean allowed(URI u) {
        return "https".equals(u.getScheme()) && u.getUserInfo()==null && u.getPort()==-1 &&
            u.getFragment()==null && u.getHost()!=null && u.getHost().equals(u.getRawAuthority()) &&
            u.getRawPath().startsWith("/") && Arrays.asList("lain.bgm.tv","bgm.tv","lsky.ry.mk","sky.ry.mk","up.ry.mk","rd.ry.mk").contains(u.getHost());
    }
    static URI parse(String raw) {
        if (raw==null || raw.length()>1024) return null;
        try {
            String v=raw.trim();
            URI u=new URI(v.startsWith("//") ? "https:"+v : v);
            return allowed(u) ? u : null;
        } catch (Exception ignored) { return null; }
    }
    static URI avatar(String value) {
        if (value.length()==0) return null;
        if (!value.startsWith("//") && !value.contains(":"))
            value="https://lain.bgm.tv/pic/user/s/"+value.replaceFirst("^/+","");
        return parse(value.replaceFirst("/pic/user/[lm]/","/pic/user/s/"));
    }
    private static String pad(int n) { return n<10 ? "0"+n : ""+n; }
    static String smile(String group,int n) {
        String base="https://lain.bgm.tv/img/smiles/";
        if (!group.equals("bgm")) return base+group.substring(0,group.length()-1)+"/"+group+pad(n)+".gif";
        if (n>=1 && n<=23) return base+"bgm/"+pad(n)+(n==11 || n==23 ? ".gif" : ".png");
        if (n>=24 && n<=125) return base+"tv/"+pad(n-23)+".gif";
        if (n>=200 && n<=238) return base+"tv_vs/bgm_"+n+".png";
        if (n>=500 && n<=529) return base+"tv_500/bgm_"+n+
            (",500,501,505,515,516,517,518,519,521,522,523,".contains(","+n+",") ? ".gif" : ".png");
        return null;
    }
    static List<URI> extract(String s) {
        Matcher m=TAG.matcher(s);
        List<URI> result=new ArrayList<URI>();
        while (result.size()<3 && m.find()) {
            URI u=parse(m.group(2)!=null ? m.group(2) : smile(m.group(3),Integer.parseInt(m.group(4))));
            if (u!=null) result.add(u);
        }
        return result;
    }
    // Limit both retained frame count and total decoded GIF pixels on 16 MiB devices.
    static boolean animate(byte[] gif) {
        if (gif.length<13 || gif[0]!='G' || gif[1]!='I' || gif[2]!='F') return false;
        int pos=13+palette(gif[10]), frames=0;
        long pixels=0;
        while (pos<gif.length) {
            int marker=gif[pos++]&255;
            if (marker==59) return frames>1;
            if (marker==44) {
                if (pos+9>gif.length || ++frames>160) return false;
                int w=(gif[pos+4]&255)+256*(gif[pos+5]&255);
                int h=(gif[pos+6]&255)+256*(gif[pos+7]&255);
                pixels+=(long)w*h;
                if (pixels>1200000L || w==0 || h==0) return false;
                pos+=10+palette(gif[pos+8]);
            } else if (marker==33) pos++;
            else return false;
            while (pos<gif.length) {
                int count=gif[pos++]&255;
                if (count==0) break;
                pos+=count;
            }
        }
        return false;
    }
    private static int palette(byte flags) { return (flags&128)==0 ? 0 : 6<<(flags&7); }

    static int sample(int w,int h,int limit) throws IOException {
        if (w<=0 || h<=0 || w>32768 || h>32768 || (long)w*h>40000000L) throw new IOException("Dimensions");
        int n=1;
        while (Math.max(w,h)>=limit*n*2 || (long)w*h>420000L*n*n) n*=2;
        return n;
    }
    static void copy(InputStream in,OutputStream out) throws IOException {
        byte[] b=new byte[8192];
        int count=0,n;
        while ((n=in.read(b))!=-1) {
            if ((count+=n)>MAX || Thread.currentThread().isInterrupted()) throw new IOException("Size");
            out.write(b,0,n);
        }
    }
    static void post(OutputStream out,File file,String mime) throws IOException {
        if (!mime.matches("image/(jpeg|png|gif|webp)") || file.length()>MAX) throw new IOException("Image");
        String id=UUID.randomUUID().toString();
        String prefix="--"+id+"\r\nContent-Disposition: form-data; name=\"image\"; filename=\"image."+
            mime.substring(6)+"\"\r\nContent-Type: "+mime+"\r\n\r\n";
        String end="\r\n--"+id+"--\r\n";
        String head="POST /api/upload HTTP/1.1\r\nHost: up.ry.mk\r\nConnection: close\r\nX-Idempotency-Key: "+id+
            "\r\nContent-Type: multipart/form-data; boundary="+id+"\r\nContent-Length: "+
            (file.length()+prefix.length()+end.length())+"\r\n\r\n";
        out.write((head+prefix).getBytes("US-ASCII"));
        InputStream in=new FileInputStream(file);
        try { copy(in,out); } finally { in.close(); }
        out.write(end.getBytes("US-ASCII"));
    }
    static URI result(JSONObject obj) {
        if (!obj.optBoolean("success",true) || !obj.optBoolean("status",true)) return null;
        JSONObject data=obj.optJSONObject("data");
        for (JSONObject o:new JSONObject[]{obj,data,obj.optJSONObject("links"),data==null?null:data.optJSONObject("links")}) {
            if (o==null) continue;
            for (String k:new String[]{"url","imageUrl","image_url","path","pathname","fileUrl","thumbnail_url"}) {
                if (o.isNull(k)) continue;
                String v=o.optString(k,"").trim();
                if (v.length()==0) continue;
                Matcher embedded=Pattern.compile("https://[^\\s\\[\\]\\\"'()]+").matcher(v);
                if (embedded.find()) v=embedded.group();
                URI u=parse(v.contains(":") || v.startsWith("//") ? v : "https://up.ry.mk/"+v.replaceFirst("^/",""));
                if (u!=null) return u;
            }
        }
        return null;
    }
}
