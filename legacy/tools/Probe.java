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
        System.out.println("Feed tests passed");
        accountTests();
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
    }
}
