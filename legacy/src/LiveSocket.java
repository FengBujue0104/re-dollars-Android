package mk.ry.redollars.legacy;

import java.io.*;
import java.security.*;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import org.json.*;
import org.legacycrypto.util.encoders.Base64;

/** One TLS stream, one reader. The heartbeat and control replies share a writer. */
final class LiveSocket {
    static final int LIMIT=128*1024;
    private final DataInputStream in;
    private final OutputStream out;
    private final SecureRandom random=new SecureRandom();

    LiveSocket(InputStream in, OutputStream out) {
        this.in=new DataInputStream(in);
        this.out=out;
    }
    static String accept(String key) throws Exception {
        return Base64.toBase64String(MessageDigest.getInstance("SHA-1").digest(
            Transport.ascii(key+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11")));
    }
    void upgrade() throws Exception {
        byte[] nonce=new byte[16];
        random.nextBytes(nonce);
        String key=Base64.toBase64String(nonce);
        out.write(Transport.ascii("GET /ws HTTP/1.1\r\nHost: "+Transport.HOST+
            "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\n"+
            "Sec-WebSocket-Key: "+key+"\r\n\r\n"));
        out.flush();
        if (!Transport.line(in).startsWith("HTTP/1.1 101 ")) throw new IOException("Upgrade");
        boolean upgrade=false,connection=false,valid=false;
        for (int i=0;i<64;i++) {
            String h=Transport.line(in);
            if (h.length()==0) {
                if (upgrade && connection && valid) return;
                break;
            }
            int colon=h.indexOf(':');
            if (colon<1) throw new IOException("Header");
            String name=h.substring(0,colon), value=h.substring(colon+1).trim();
            if ("Upgrade".equalsIgnoreCase(name)) upgrade="websocket".equalsIgnoreCase(value);
            if ("Connection".equalsIgnoreCase(name))
                for (String token:value.split(",")) if ("Upgrade".equalsIgnoreCase(token.trim())) connection=true;
            if ("Sec-WebSocket-Accept".equalsIgnoreCase(name)) valid=accept(key).equals(value);
        }
        throw new IOException("Incomplete upgrade");
    }

    void identify(long uid,String name) throws Exception {
        send(new JSONObject().put("type","identify").put("uid",String.valueOf(uid)).toString());
        if (uid>0) send(new JSONObject().put("type","join").put("user",
            new JSONObject().put("id",String.valueOf(uid)).put("name",name)).toString());
        send("{\"type\":\"presence\",\"open\":true}");
    }

    void send(String text) throws IOException { frame(1,text.getBytes("UTF-8")); }
    private synchronized void frame(int op,byte[] bytes) throws IOException {
        int n=bytes.length;
        if (n>8192) throw new IOException("Output size");
        ByteArrayOutputStream b=new ByteArrayOutputStream(n+8);
        b.write(128|op);
        if(n<126) b.write(128|n);
        else { b.write(254); b.write(n>>>8); b.write(n); }
        byte[] key=new byte[4];
        random.nextBytes(key);
        b.write(key);
        for(int i=0;i<n;i++) b.write(bytes[i]^key[i&3]);
        b.writeTo(out);
        out.flush();
    }

    String read() throws IOException {
        ByteArrayOutputStream parts=null;
        for (;;) {
            int head=in.readUnsignedByte(), len=in.readUnsignedByte();
            int op=head&15;
            boolean fin=(head&128)!=0;
            if ((head&112)!=0 || len>=128 || (op>=8 && (!fin || len>125)))
                throw new IOException("Frame flags");
            if (len==126) len=in.readUnsignedShort();
            else if (len==127) {
                long large=in.readLong();
                if (large<65536 || large>LIMIT) throw new IOException("Frame length");
                len=(int)large;
            }
            if (op<8 && len>LIMIT-(parts==null?0:parts.size())) throw new IOException("Message size");
            byte[] bytes=new byte[len];
            in.readFully(bytes);
            if (op==8) { frame(8,new byte[0]); throw new EOFException(); }
            if (op==9) { frame(10,bytes); continue; }
            if (op==10) continue;
            if (op!=(parts==null ? 1 : 0)) throw new IOException("Expected text");
            if (!fin || parts!=null) {
                if (parts==null) parts=new ByteArrayOutputStream();
                parts.write(bytes);
                if (!fin) continue;
                bytes=parts.toByteArray();
            }
            return Charset.forName("UTF-8").newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        }
    }
    JSONObject next() throws Exception {
        JSONObject event=new JSONObject(read());
        if (!event.isNull("ackId"))
            send(new JSONObject().put("type","ack").put("ackId",event.getString("ackId")).toString());
        return event;
    }
}
