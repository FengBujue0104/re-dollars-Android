package mk.ry.redollars.legacy;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.cert.CertificateException;
import java.util.*;
import javax.net.ssl.*;

public class Probe {
    static void check(boolean value) { if (!value) throw new AssertionError(); }
    static String parse(String response) throws Exception {
        return Transport.response(new ByteArrayInputStream(Transport.ascii(response))).text();
    }
    static void reject(String response) throws Exception {
        try { parse(response); throw new AssertionError(); } catch (IOException expected) {}
    }

    static Socket connect(Proxy proxy) throws IOException {
        Socket s = new Socket(proxy);
        s.connect(proxy == Proxy.NO_PROXY ? new InetSocketAddress(Transport.HOST,443) :
                InetSocketAddress.createUnresolved(Transport.HOST,443), 10000);
        s.setSoTimeout(15000);
        return s;
    }

    private static Transport.Reply reply(int code,String text) {
        return new Transport.Reply(code,text.getBytes(java.nio.charset.StandardCharsets.UTF_8),false);
    }

    static void accountTests() throws Exception {
        String ok = "HTTP/1.1 302 Found\r\nLocation: /login?ref=x\r\nSet-Cookie: chii_auth=TestOnly;\r\nContent-Length: 0\r\n\r\n";
        Transport.Reply moved = Transport.response(new ByteArrayInputStream(Transport.ascii(ok)),true);
        check(moved.cookies.get(0).contains("TestOnly") && Site.outcome(moved)==Site.Result.EXPIRED);
        Transport.Reply noLength = Transport.response(new ByteArrayInputStream(Transport.ascii(
            "HTTP/1.1 302 Found\r\nLocation: /\r\nSet-Cookie: chii_auth=TestOnly; Path=/\r\n\r\n")),true);
        check(noLength.code==302 && !noLength.reusable && noLength.cookies.size()==1);
        int[] logins={0};
        Site fallback=new Site((path,form,cookies)->{
            if (path.equals("/login")) return reply(200,"<form action='/FollowTheRabbit'><input name='formhash' value='12345678'><input name='captcha_challenge_field'></form>");
            if (path.startsWith("/signup/captcha?")) {
                Transport.Reply gif=reply(200,"GIF-test-only");
                gif.type="image/gif"; return gif;
            }
            if (path.equals("/FollowTheRabbit")) { logins[0]++; return noLength; }
            check(cookies.equals("chii_auth=TestOnly") && form==null);
            if (path.equals("/dollars")) throw new EOFException();
            check(path.equals("/"));
            return reply(200,"var CHOBITS_UID = 42, CHOBITS_USERNAME = 'Test';");
        },null);
        fallback.challenge();
        check(fallback.login("a@example.invalid","test","sample") && logins[0]==1 && fallback.session.uid==42);
        System.out.println("Lengthless redirect and fallback verification without replay OK");
        moved.location="https://example.com/login";
        check(Site.outcome(moved)==Site.Result.UNKNOWN);
        check(Site.outcome(reply(401,""))==Site.Result.EXPIRED);
        check(Site.outcome(reply(200,"{\"error\":\"loginrequired\"}"))==Site.Result.EXPIRED);
        check(Site.outcome(reply(200,"{\"status\":\"failed\"}"))==Site.Result.REFUSED);
        check(Site.outcome(reply(200,"<html>"))==Site.Result.UNKNOWN);
        check(Site.outcome(reply(503,"{\"status\":\"ok\"}"))==Site.Result.UNKNOWN);
        final int[] posts = {0};
        Site.Endpoint fake = (path,form,cookies) -> {
            if (path.equals("/login")) {
                check(cookies.isEmpty() && form == null);
                Transport.Reply r = reply(200,"<form action=\"/FollowTheRabbit\"><input name=\"formhash\" value=\"a1234567\"><input name=\"captcha_challenge_field\"></form>");
                r.cookies.add("chii_sid=SideTest; path=/; domain=.bgm.tv");
                return r;
            }
            if (path.startsWith("/signup/captcha?")) {
                check(cookies.equals("chii_sid=SideTest"));
                Transport.Reply r = reply(200,"GIF-test-only");
                r.type = "image/gif";
                r.cookies.add("chii_sec=PictureTest; path=/; httponly");
                return r;
            }
            if (path.equals("/FollowTheRabbit")) {
                check(form.contains("formhash=a1234567") && form.contains("email=a%2Bb%40example.invalid")
                    && form.contains("password=p%26%3D") && form.contains("captcha_challenge_field=abcd"));
                check(cookies.contains("chii_sec=PictureTest"));
                Transport.Reply r = reply(302,"");
                r.cookies.add("chii_auth=AuthTest; secure; HttpOnly; path=/");
                return r;
            }
            if (path.equals("/dollars")) {
                check(cookies.contains("chii_auth=AuthTest"));
                return reply(200,"var CHOBITS_UID = 42, CHOBITS_USERNAME = 'Alex'; <input value=\"hash42\" name=\"formhash\">");
            }
            check(path.equals("/dollars?ajax=1"));
            posts[0]++;
            if (posts[0]==1) {
                check(form.equals("message=%E6%B5%8B%E8%AF%95+%2B%26%3D%0A2&formhash=hash42"));
                String raw = Transport.httpRequest("bgm.tv",path,form,cookies);
                check(raw.startsWith("POST /dollars?ajax=1 HTTP/1.1\r\nHost: bgm.tv\r\n") &&
                    raw.contains("Content-Length: "+form.length()+"\r\n") && raw.contains("Origin: https://bgm.tv\r\n") &&
                    raw.contains("Referer: https://bgm.tv/dollars\r\n") && raw.endsWith("\r\n\r\n"+form));
                Transport.Reply r = reply(200,"{\"status\":\"ok\"}");
                r.cookies.add("chii_auth=Refreshed; path=/");
                return r;
            }
            check(cookies.contains("chii_auth=Refreshed"));
            if (posts[0]==2) throw new java.net.SocketTimeoutException();
            return reply(401,"");
        };
        Site s = new Site(fake,null);
        check(s.challenge().length > 0 && s.login("a+b@example.invalid","p&=","abcd"));
        check(s.session.uid==42 && s.session.name.equals("Alex") && !s.session.cookies.contains("PictureTest"));
        s = new Site(fake,s.session);
        check(s.resume(s.session.cookies));
        check(s.post("   ")==Site.Result.REFUSED && posts[0]==0);
        check(s.post("测试 +&=\n2")==Site.Result.SENT);
        check(s.post("test")==Site.Result.UNKNOWN && posts[0]==2);
        check(s.post("test")==Site.Result.EXPIRED && s.session==null && posts[0]==3);
        check(!Transport.httpRequest(Transport.HOST,"/api/v1/messages",null,"secret").contains("secret"));
        System.out.println("Offline login, session, POST encoding, expiry and no-retry checks OK");
    }

    static void verifyCertificates(Proxy proxy, byte[] roots) throws Exception {
        // Independent JDK handshake gives us a current chain for both positive
        // and negative tests without committing a site-specific certificate.
        SSLSocketFactory factory = (SSLSocketFactory)SSLSocketFactory.getDefault();
        try (Socket raw = connect(proxy);
             SSLSocket ssl = (SSLSocket)factory.createSocket(raw, Transport.HOST, 443, true)) {
            SSLParameters parameters = ssl.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            ssl.setSSLParameters(parameters);
            ssl.startHandshake();
            java.security.cert.Certificate[] certs = ssl.getSession().getPeerCertificates();
            byte[][] chain = new byte[certs.length][];
            for (int i = 0; i < certs.length; i++) chain[i] = certs[i].getEncoded();
            Transport.verify(chain, roots, Transport.HOST);
            try {
                Transport.verify(chain, roots, "wrong.invalid");
                throw new AssertionError("Wrong host accepted");
            } catch (CertificateException expected) { check("DNS".equals(expected.getMessage())); }
            try {
                Transport.verify(chain, new byte[0], Transport.HOST);
                throw new AssertionError("Unknown issuer accepted");
            } catch (CertificateException expected) { check("Unknown issuer".equals(expected.getMessage())); }
        }
        System.out.println("Certificate checks OK: valid chain, wrong name, missing issuer");
    }
    public static void main(String[] args) throws Exception {
        try { new GifFrames(new byte[]{0,1,2}); throw new AssertionError(); } catch (IOException expected) {}
        check(Media.sample(200,160,112)==1);
        String cdn="https://lsky.ry.mk/i/2026/12/27/pic.webp";
        check(Media.result(new org.json.JSONObject("{\"status\":false,\"url\":\""+cdn+"\"}"))==null);
        check(Media.result(new org.json.JSONObject("{\"data\":{\"url\":\""+cdn+"\"}}")).toString().equals(cdn));
        check(Media.hasVisual("[img]"+cdn+"[/img]"));
        check(Media.result(new org.json.JSONObject("{\"data\":{\"links\":{\"url\":\"[img]"+cdn+"[/img]\"}}}")).toString().equals(cdn));
        check(Media.parse("http://up.ry.mk/a")==null && Media.parse("https://up.ry.mk@localhost/a")==null);
        check(Media.parse("https://up.ry.mk:8443/a")==null && Media.parse("https://up.ry.mk/a\r\nX:bad")==null);
        check(Media.sample(4000,3000,640)==8 && Media.sample(72,60,72)==1);
        check(Media.hasVisual("[emoji](BGM67)[/emoji]") && Media.hasVisual("(bmoCAA)"));
        check(!Media.hasVisual("[code](bgm67)[img]"+cdn+"[/img][/code]"));
        check(!Media.hasVisual("[sticker]http://localhost/x[/sticker]"));
        check(!Media.hasVisual("(bgm999)") && !Media.hasVisual("[audio]"+cdn+"[/audio]"));
        check(Media.hasVisual("[STICKER]/i/test.webp[/STICKER]"));
        java.util.regex.Matcher tags=Media.TOKEN.matcher("[img=100x100]http://lsky.ry.mk/i/test.jpg?a=1&amp;b=2[/img](BLAKE_05)(musume_6)");
        check(tags.find() && Media.photo(tags).toString().equals("https://lsky.ry.mk/i/test.jpg?a=1&b=2"));
        check(tags.find() && Media.icon(tags).endsWith("/blake/blake_05.gif"));
        check(tags.find() && Media.icon(tags).endsWith("/musume/musume_06.gif"));
        check(Media.hasVisual("(bgm67)(bgm01)(bgm02)(bgm03)"));
        Feed photo=Feed.parse("[{\"id\":1,\"timestamp\":2,\"avatar\":\"1.jpg\",\"message\":\"[mask][img]https://up.ry.mk/a.jpg[/img][/mask]\"}]").get(0);
        check(photo.masked() && photo.visual && photo.avatar!=null && !photo.body.contains("a.jpg"));
        check(Media.result(new org.json.JSONObject("{\"data\":{\"links\":{\"url\":\"/test.jpg\"}}}")).toString().equals("https://up.ry.mk/test.jpg"));
        ByteArrayOutputStream mediaOut=new ByteArrayOutputStream();
        String data="HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\nab\r\n2\r\ncd\r\n0\r\n\r\n";
        check(Transport.response(new ByteArrayInputStream(Transport.ascii(data)),true,mediaOut,4).bytes.length==0);
        check("abcd".equals(mediaOut.toString("UTF-8")));
        try { Transport.response(new ByteArrayInputStream(Transport.ascii(data)),true,mediaOut,3); throw new AssertionError(); }
        catch (IOException expected) {}
        File temp=File.createTempFile("multipart",".png");
        try {
            Files.write(temp.toPath(),new byte[]{1,2,3});
            mediaOut.reset();
            Media.post(mediaOut,temp,"image/png");
            String req=mediaOut.toString("US-ASCII");
            check(req.contains("name=\"image\"") && !req.contains("Cookie:") && !req.contains("Authorization:"));
            check(req.contains("Content-Length: "+(req.length()-req.indexOf("\r\n\r\n")-4)+"\r\n"));
        } finally { temp.delete(); }
        for (int i=0;i<10000;i++) {
            check(Media.sample(32768,1024,640)==32);
            check(Media.hasVisual("[img]https://up.ry.mk/a.jpg[/img](bgm67)(bgm03)"));
        }
        try { Media.sample(30000,30000,72); throw new AssertionError(); } catch (IOException expected) {}
        System.out.println("media checks passed");
        String ok = "HTTP/1.1 200 OK\r\n";
        check(parse(ok+"Content-Length: 2\r\n\r\n[]").equals("[]"));
        check(parse(ok+"Transfer-Encoding: chunked\r\n\r\n1\r\n[\r\n1\r\n]\r\n0\r\n\r\n").equals("[]"));
        ByteArrayInputStream sequence = new ByteArrayInputStream(Transport.ascii(
            ok+"Transfer-Encoding: chunked\r\n\r\n2;ext=x\r\n[]\r\n0\r\nX-Test: end\r\n\r\n"+
            ok+"Content-Length: 3\r\nConnection: close\r\n\r\n[1]"));
        Transport.Reply first = Transport.response(sequence);
        Transport.Reply second = Transport.response(sequence);
        check(first.reusable && first.text().equals("[]") && !second.reusable && second.text().equals("[1]"));
        reject(ok+"Content-Length: 2\r\nContent-Length: 3\r\n\r\n[1]");
        reject(ok+"Content-Length: 2\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n");
        reject(ok+"Transfer-Encoding: chunked\r\n\r\n0\r\n");
        reject(ok+"Content-Length: 999999\r\n\r\n");
        reject(ok+"Content-Length: 3\r\n\r\n[]");
        reject("HTTP/1.1 302 Found\r\nLocation: http://example.org\r\n\r\n");
        reject("HTTP/1.1 503 Error\r\n\r\n");
        reject(ok+"Transfer-Encoding: chunked\r\n\r\nZ\r\n");
        System.out.println("HTTP tests passed");
        List<Feed> items = Feed.parse("[{\"id\":8,\"timestamp\":\"1000\",\"message\":\"[mask]hide[/mask]\"},{\"id\":9,\"timestamp\":1001,\"is_deleted\":true}]");
        check(items.size()==2 && !items.get(0).body.contains("hide"));
        check(Feed.text("[b]ok[/b]").equals("ok"));
        check(Feed.text("[USER=123]nick[/USER]").equals("@nick"));
        check(!Feed.text("[MASK][img]secret[/img]").contains("secret"));
        check(!Feed.text("[file=doc]secret[/file]").contains("secret"));
        check(!Feed.text("secret[/spoiler]").contains("secret"));
        check(Feed.text("x".repeat(1999)+"\ud83d\ude00").equals("x".repeat(1999)+"…"));
        Feed reply = Feed.parse("[{\"id\":1,\"timestamp\":2,\"uid\":9,\"nickname\":null,\"message\":\"[quote=7][/quote]ok\",\"reply_to_id\":\"7\",\"reply_details\":{\"nickname\":\"Alex\",\"content\":\"hidden\"}}]").get(0);
        check(reply.author.equals("#9") && reply.body.equals("回复 Alex：ok"));
        Feed html = Feed.parse("[{\"id\":1,\"timestamp\":2,\"is_html\":true,\"message\":\"hidden\"}]").get(0);
        check(!html.body.contains("hidden"));
        check(!Feed.text("[img]https://example.com/img[/img]").contains("http"));
        check(Feed.merge(items,items,true).size()==2);
        List<Feed> many = new ArrayList<Feed>();
        for (int i=1; i<=200; i++) many.add(new Feed(i,i,"a","b"));
        check(Feed.merge(items,many,false).get(0).id==51);
        check(Feed.merge(items,many,true).get(149).id==150);
        check(reply.uid==9 && reply.reply==7 && reply.quote().equals("[quote=1][/quote]"));
        check(reply.mention().equals("[user=9]#9[/user] "));
        Feed masked = Feed.parse("[{\"id\":31,\"uid\":\"42\",\"nickname\":\"[a]\",\"timestamp\":3,\"message\":\"[mask][spoiler]private[/spoiler][/mask]\",\"reactions\":[{\"emoji\":\"👍\"},{\"emoji\":\"👍\"}]}]").get(0);
        check(masked.masked() && !masked.matches("private") && masked.matches("#31"));
        check(!masked.visibleMarkup(false).contains("private") && masked.visibleMarkup(true).equals("private"));
        check(masked.mention().equals("[user=42]［a］[/user] "));
        check(masked.reactions.equals("👍 ×2"));
        Feed cached = new Feed(31,3,"[a]",masked.body,42,0,null,"");
        check(!cached.masked() && !cached.visibleMarkup(true).contains("private"));
        check(Feed.hydrate(List.of(cached),List.of(),List.of(masked)).get(0)==masked);
        Feed removed = new Feed(31,3,"[a]","［消息已删除］",42,0,null,"");
        check(Feed.hydrate(List.of(removed),List.of(masked),List.of()).get(0)==removed);
        String json="{\"nickname\":\"文字\",\"emoji\":\"👍\"}";
        String post=Transport.httpRequest(Transport.HOST,"/api/v1/messages/31/reactions",json,"not-for-backend");
        check(post.contains("Content-Type: application/json") && !post.contains("Cookie:"));
        check(post.contains("Content-Length: "+json.getBytes("UTF-8").length+"\r\n") && post.endsWith(json));
        System.out.println("Feed, cache overlay, masks, mentions and reaction encoding passed");
        accountTests();
        check(LiveSocket.accept("dGhlIHNhbXBsZSBub25jZQ==").equals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo="));
        ByteArrayOutputStream frames=new ByteArrayOutputStream();
        LiveSocket stream=new LiveSocket(new ByteArrayInputStream(new byte[]{
            1,1,'a',(byte)137,1,'p',(byte)128,1,'b'}),frames);
        check(stream.read().equals("ab"));
        byte[] pong=frames.toByteArray();
        check(pong.length==7 && pong[0]==(byte)138 && pong[1]==(byte)129 && (pong[2]^pong[6])=='p');
        for(byte[] invalid:new byte[][]{{(byte)128,0},{(byte)129,(byte)128},{9,0},
            {(byte)129,127,0,0,0,0,0,2,0,1},{(byte)129,1,(byte)255}}) {
            try { new LiveSocket(new ByteArrayInputStream(invalid),frames).read(); throw new AssertionError(); }
            catch(IOException expected) {}
        }
        List<Notice> alerts=Notice.parse("{\"status\":true,\"notifications\":[{\"id\":22,\"message_id\":\"111\",\"type\":\"reply\",\"message\":{\"uid\":\"43\",\"nickname\":\"test\",\"content\":\"[mask]secret[/mask]\"}}]}");
        check(alerts.size()==1 && alerts.get(0).uid==43 && alerts.get(0).message==111);
        check(!alerts.get(0).label.contains("secret"));
        System.out.println("Notification parsing and masking OK");
        System.out.println("WebSocket framing, fragmentation, ping and limits OK");
        if (args.length < 2) return;
        byte[] roots = Files.readAllBytes(Paths.get(args[0]));
        Transport client = new Transport(roots);
        Proxy proxy = "direct".equals(args[1]) ? Proxy.NO_PROXY :
            new Proxy(Proxy.Type.SOCKS, new InetSocketAddress("127.0.0.1", Integer.parseInt(args[1])));
        verifyCertificates(proxy, roots);
        Transport site = new Transport(roots,true,proxy);
        try {
            byte[] challenge = new Site(site,null).challenge();
            check(challenge.length > 100);
            System.out.println("Bangumi login form and challenge image OK (read only)");
        } finally { site.cancel(); }
        long oldest;
        try (Socket sock = connect(proxy)) {
            List<Feed> page = Feed.parse(client.request(sock,0));
            check(!page.isEmpty());
            oldest = page.get(0).id;
        }
        try (Socket prev = connect(proxy)) {
            List<Feed> page = Feed.parse(client.request(prev,oldest));
            check(!page.isEmpty());
            for (Feed row:page) check(row.id < oldest);
            System.out.println("Current and previous page OK");
        }
        Transport realtime=new Transport(roots,false,proxy);
        try {
            List<Feed> gap=new ArrayList<Feed>();
            realtime.catchUp(oldest,gap);
            check(!gap.isEmpty() && gap.get(0).id>oldest);
            System.out.println("Reconnect cursor OK");
            LiveSocket ws=realtime.openLive();
            ws.identify(0,"");
            ws.send("{\"type\":\"ping\"}");
            boolean pongSeen=false;
            for(int i=0;i<30 && !pongSeen;i++) {
                String kind=ws.next().optString("type");
                System.out.println("WS "+kind);
                pongSeen=kind.equals("pong");
            }
            check(pongSeen);
        } finally { realtime.cancel(); }
        Transport again=new Transport(roots,false,proxy);
        try {
            LiveSocket ws=again.openLive();
            ws.identify(0,"");
            ws.send("{\"type\":\"ping\"}");
            for (int i=0;i<30;i++) {
                if ("pong".equals(ws.next().optString("type"))) {
                    System.out.println("Fresh WebSocket after disconnect OK");
                    return;
                }
            }
            throw new AssertionError("Reconnect failed");
        } finally { again.cancel(); }
    }
}
