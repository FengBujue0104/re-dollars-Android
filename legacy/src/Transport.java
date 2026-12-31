package mk.ry.redollars.legacy;

import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.*;
import java.util.*;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.tls.*;
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto;

/** One connection, one immutable origin. Never follow redirects or retry a POST. */
final class Transport implements Site.Endpoint {
    static final String HOST = "rd.ry.mk";
    static final String SITE = "bgm.tv";
    private final String host;
    private final Proxy proxy;
    private long lastUse;
    static final int LIMIT = 512 * 1024;
    private volatile Socket socket;
    private volatile boolean stopped;
    private TlsClientProtocol channel;
    private final byte[] roots;
    private static final class Certificates {
        static final Provider PROVIDER = new BouncyCastleProvider();
    }
    Transport(byte[] roots) { this(roots, false, Proxy.NO_PROXY); }
    Transport(byte[] roots, boolean site, Proxy proxy) {
        this.roots = roots;
        host = site ? SITE : HOST;
        this.proxy = proxy;
    }

    Transport(byte[] roots, URI uri, Proxy proxy) throws IOException {
        if (!Media.allowed(uri)) throw new IOException("Image origin");
        this.roots=roots; this.proxy=proxy; host=uri.getHost();
    }

    Reply transfer(URI uri,File file,String mime,OutputStream target) throws Exception {
        if (!Media.allowed(uri) || !host.equals(uri.getHost())) throw new IOException("Origin");
        try {
            connectTls();
            OutputStream out=channel.getOutputStream();
            if (file!=null) {
                if (!Media.UPLOAD.equals(uri)) throw new IOException("Upload origin");
                Media.post(out,file,mime);
            } else {
                String path=uri.toASCIIString().substring(8+host.length());
                out.write(ascii("GET "+path+" HTTP/1.1\r\nHost: "+host+"\r\nConnection: close\r\nAccept-Encoding: identity\r\n\r\n"));
            }
            out.flush();
            return response(channel.getInputStream(),true,target,Media.MANIFEST.equals(uri) ? 131072 : file==null ? Media.MAX : 32768);
        } finally { disconnect(); }
    }

    boolean cancelled() { return stopped; }
    void cancel() {
        stopped = true;
        disconnect();
    }

    private void disconnect() {
        Socket s = socket;
        if (s != null) try { s.close(); } catch (IOException ignored) {}
        socket = null;
    }

    String load(long before) throws IOException {
        if (!HOST.equals(host)) throw new IOException("Origin");
        return call(feedPath(before), null, "").text();
    }

    boolean react(long id, long uid, String name, String emoji) throws Exception {
        if (!HOST.equals(host) || id<=0 || uid<=0) throw new IOException("Reaction");
        String json = new org.json.JSONObject().put("user_id",uid).put("nickname",name).put("emoji",emoji).toString();
        Reply result=call("/api/v1/messages/"+id+"/reactions",json,"");
        return result.code==200 && new org.json.JSONObject(result.text()).optBoolean("status");
    }

    String newer(long id) throws IOException {
        if (!HOST.equals(host) || id<=0) throw new IOException("Cursor");
        return call("/api/v1/messages?since_db_id="+id+"&limit=30",null,"").text();
    }

    // The local window holds at most 150 messages. If the gap exceeds it, start
    // a new latest window rather than creating a discontinuous timeline.
    boolean catchUp(long cursor,List<Feed> result) throws Exception {
        if (cursor>0) {
            for (int i=0;i<5;i++) {
                List<Feed> batch=Feed.parse(newer(cursor));
                if (batch.isEmpty()) return false;
                if (batch.get(0).id<=cursor) throw new IOException("Cursor did not advance");
                result.addAll(batch);
                cursor=batch.get(batch.size()-1).id;
                if (batch.size()<30) return false;
            }
        }
        result.clear();
        result.addAll(Feed.parse(load(0)));
        return true;
    }

    String notices(long uid) throws IOException {
        if (!HOST.equals(host) || uid<=0) throw new IOException("Session");
        return call("/api/v1/notifications?uid="+uid,null,"").text();
    }

    void readNotice(long uid,long id) throws IOException {
        if (!HOST.equals(host) || uid<=0 || id<=0) throw new IOException("Session");
        call("/api/v1/notifications/"+id+"/read","{\"uid\":"+uid+"}","");
    }

    // Dedicated socket, same TLS validation and fixed origin as the reader.
    LiveSocket openLive() throws Exception {
        if (!HOST.equals(host) || stopped) throw new IOException("Origin");
        Socket s=connectTls();
        LiveSocket live=new LiveSocket(channel.getInputStream(),channel.getOutputStream());
        live.upgrade();
        s.setSoTimeout(60000);
        return live;
    }

    private Socket connectTls() throws Exception {
        disconnect();
        channel=null;
        CertificateFactory.getInstance("X.509", Certificates.PROVIDER);
        Socket s = proxy==Proxy.NO_PROXY ? new Socket() : new Socket(proxy);
        socket=s;
        if (stopped) throw new InterruptedIOException();
        s.connect(proxy==Proxy.NO_PROXY ? new InetSocketAddress(host,443) :
            InetSocketAddress.createUnresolved(host,443),10000);
        s.setSoTimeout(15000);
        handshake(s);
        return s;
    }

    private static String feedPath(long before) {
        return "/api/v1/messages?limit=30" + (before > 0 ? "&before_id=" + before : "");
    }

    public Reply site(String path, String form, String cookies) throws IOException {
        if (!SITE.equals(host) || !((form == null)
                ? (path.equals("/login") || path.equals("/dollars") || path.equals("/") || path.matches("/signup/captcha\\?[0-9]+"))
                : (path.equals("/FollowTheRabbit") || path.equals("/dollars?ajax=1"))))
            throw new IOException("Origin");
        if (cookies.indexOf('\r') >= 0 || cookies.indexOf('\n') >= 0) throw new IOException("Cookie");
        try {
            return call(path, form, cookies);
        } catch (IOException closed) {
            // Some peers close an idle connection during Dalvik's cold TLS startup.
            // Only a read may be replayed. The login and message POSTs are one-shot.
            if (form != null || stopped || !(closed instanceof TlsNoCloseNotifyException ||
                    closed instanceof EOFException || closed instanceof SocketException)) throw closed;
            disconnect();
            return call(path, null, cookies);
        }
    }

    private Reply call(String path, String form, String cookies) throws IOException {
        if (stopped) throw new InterruptedIOException();
        // The peer can retire an idle captcha connection while the user types.
        // Use a fresh authenticated socket for a one-shot form submission.
        if (form != null || System.nanoTime() - lastUse > 20000000000L) disconnect();
        // An immediately following page can use the same authenticated connection.
        // If the peer closed it while idle, retry this read-only GET once.
        if (channel != null && socket != null) {
            try {
                return exchange(path, form, cookies);
            } catch (IOException stale) {
                disconnect();
                if (form != null || stopped || !(stale instanceof EOFException || stale instanceof SocketException ||
                    stale instanceof TlsNoCloseNotifyException)) throw stale;
            }
        }
        // Class loading on Dalvik can consume much of the server's handshake
        // timeout. Initialize the certificate provider before opening TCP.
        try { CertificateFactory.getInstance("X.509", Certificates.PROVIDER); }
        catch (CertificateException invalid) { throw new IOException("X.509 unavailable"); }
        Socket s = proxy == Proxy.NO_PROXY ? new Socket() : new Socket(proxy);
        socket = s;
        boolean complete = false;
        try {
            if (stopped) throw new InterruptedIOException();
            s.connect(proxy == Proxy.NO_PROXY ? new InetSocketAddress(host, 443) :
                InetSocketAddress.createUnresolved(host, 443), 10000);
            s.setSoTimeout(12000);
            handshake(s);
            Reply body = exchange(path, form, cookies);
            complete = true;
            return body;
        } finally {
            if (!complete) disconnect();
        }
    }

    String request(Socket s, long before) throws IOException {
        if (!HOST.equals(host)) throw new IOException("Origin");
        handshake(s);
        return exchange(feedPath(before),null,"").text();
    }

    private void handshake(Socket s) throws IOException {
        TlsClientProtocol tls = new TlsClientProtocol(s.getInputStream(), s.getOutputStream());
        tls.connect(new DefaultTlsClient(new BcTlsCrypto(new SecureRandom())) {
            protected ProtocolVersion[] getSupportedVersions() {
                return ProtocolVersion.TLSv13.downTo(ProtocolVersion.TLSv12);
            }
            protected int[] getSupportedCipherSuites() {
                return new int[]{CipherSuite.TLS_AES_128_GCM_SHA256,
                    CipherSuite.TLS_CHACHA20_POLY1305_SHA256,
                    CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256,
                    CipherSuite.TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256};
            }
            protected Vector<ServerName> getSNIServerNames() {
                Vector<ServerName> names = new Vector<ServerName>();
                names.add(new ServerName(NameType.host_name, ascii(host)));
                return names;
            }
            public TlsAuthentication getAuthentication() {
                return new ServerOnlyTlsAuthentication() {
                    public void notifyServerCertificate(TlsServerCertificate server) throws IOException {
                        org.bouncycastle.tls.Certificate chain = server.getCertificate();
                        try {
                            if (chain.isEmpty() || chain.getLength() > 10) throw new CertificateException();
                            byte[][] der = new byte[chain.getLength()][];
                            for (int i=0; i<der.length; i++) der[i] = chain.getCertificateAt(i).getEncoded();
                            verify(der, roots, host);
                        } catch (GeneralSecurityException e) {
                            throw new TlsFatalAlert(AlertDescription.bad_certificate, e);
                        }
                    }
                };
            }
        });
        channel = tls;
    }

    private Reply exchange(String path, String form, String cookies) throws IOException {
        OutputStream out = channel.getOutputStream();
        out.write(httpRequest(host, path, form, cookies).getBytes("UTF-8"));
        out.flush();
        Reply reply = response(channel.getInputStream(), SITE.equals(host));
        lastUse = System.nanoTime();
        if (!reply.reusable) disconnect();
        return reply;
    }

    static String httpRequest(String host, String path, String form, String cookies) {
        boolean site = SITE.equals(host);
        boolean post = form != null;
        boolean message = path.equals("/dollars?ajax=1");
        String fields = site ? "User-Agent: Mozilla/5.0 (Linux; Android) ReDollarsLegacy/0.4\r\n" :
            "User-Agent: ReDollarsLegacy/0.4\r\n";
        if (site) {
            if (cookies.length() > 0) fields += "Cookie: " + cookies + "\r\n";
            if (post || path.startsWith("/signup/"))
                fields += "Referer: https://bgm.tv/" + (message ? "dollars" : "login") + "\r\n";
            if (message) fields += "X-Requested-With: XMLHttpRequest\r\n";
            if (post) fields += "Origin: https://bgm.tv\r\nContent-Type: application/x-www-form-urlencoded\r\n" +
                "Content-Length: " + ascii(form).length + "\r\n";
        }
        if (!site && post) {
            try {
                fields += "Content-Type: application/json; charset=utf-8\r\nContent-Length: " +
                    form.getBytes("UTF-8").length + "\r\n";
            } catch (UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
        }
        return (post ? "POST " : "GET ") + path + " HTTP/1.1\r\nHost: " + host + "\r\n" + fields +
            "Accept: " + (site && !message ? "*/*" : "application/json") +
            "\r\nAccept-Encoding: identity\r\n\r\n" + (post ? form : "");
    }

    static byte[] ascii(String s) {
        try { return s.getBytes("US-ASCII"); } catch (UnsupportedEncodingException e) { throw new AssertionError(e); }
    }

    // Package a public root bundle for old system stores. No leaf or intermediate pins.
    static void verify(byte[][] der, byte[] roots, String host) throws GeneralSecurityException, IOException {
        Provider bc = Certificates.PROVIDER;
        CertificateFactory cf = CertificateFactory.getInstance("X.509", bc);
        HashSet<TrustAnchor> trusted = new HashSet<TrustAnchor>();
        DataInputStream data = new DataInputStream(new ByteArrayInputStream(roots));
        ArrayList<X509Certificate> path = new ArrayList<X509Certificate>();
        for (byte[] bytes : der) {
            path.add((X509Certificate)cf.generateCertificate(new ByteArrayInputStream(bytes)));
        }
        // Decode only relevant roots to keep Gingerbread's small heap usable.
        int depth = path.size();
        byte[][] issuers = new byte[depth][];
        for (int i=0; i<depth; i++) issuers[i] = path.get(i).getIssuerX500Principal().getEncoded();
        while (data.available() > 0) {
            byte[] subject = new byte[data.readUnsignedShort()];
            data.readFully(subject);
            int length = data.readUnsignedShort();
            int issuer = 0;
            while (issuer < depth && !Arrays.equals(subject, issuers[issuer])) issuer++;
            if (issuer >= depth) {
                if (data.skipBytes(length) != length) throw new EOFException();
                continue;
            }
            if (issuer + 1 < depth) {
                depth = issuer + 1;
                trusted.clear();
            }
            byte[] bytes = new byte[length];
            data.readFully(bytes);
            X509Certificate root = (X509Certificate)cf.generateCertificate(new ByteArrayInputStream(bytes));
            trusted.add(new TrustAnchor(root, null));
        }
        if (trusted.isEmpty()) throw new CertificateException("Unknown issuer");
        while (path.size() > depth) path.remove(path.size() - 1);
        X509Certificate leaf = path.get(0);
        List<String> eku = leaf.getExtendedKeyUsage();
        boolean[] usage = leaf.getKeyUsage();
        if (leaf.getBasicConstraints() >= 0 || (usage != null && !usage[0]) ||
            (eku != null && !eku.contains("1.3.6.1.5.5.7.3.1"))) throw new CertificateException("Usage");
        boolean match = false;
        Collection<List<?>> sans = leaf.getSubjectAlternativeNames();
        if (sans != null) for (List<?> san : sans) {
            if (Integer.valueOf(2).equals(san.get(0)) && (host.equalsIgnoreCase((String)san.get(1)) ||
                ("lsky.ry.mk".equals(host) && "*.ry.mk".equalsIgnoreCase((String)san.get(1))) ||
                ("lain.bgm.tv".equals(host) && "*.bgm.tv".equalsIgnoreCase((String)san.get(1))))) match = true;
        }
        if (!match) throw new CertificateException("DNS");
        PKIXParameters params = new PKIXParameters(trusted);
        params.setRevocationEnabled(false);
        // Explicit pre-Java-8 BC implementation, also exercised by the desktop test.
        new org.bouncycastle.jce.provider.PKIXCertPathValidatorSpi().engineValidate(cf.generateCertPath(path), params);
    }

    static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int i=0; i<8192; i++) {
            int c = in.read();
            if (c < 0) throw new EOFException();
            if (c == '\r') {
                if (in.read() != '\n') throw new IOException("CRLF");
                return b.toString();
            }
            b.append((char)c);
        }
        throw new IOException("Long header");
    }

    static final class Reply {
        final byte[] bytes;
        final boolean reusable;
        final int code;
        final List<String> cookies = new ArrayList<String>();
        String location = "", type = "";
        Reply(int code, byte[] bytes, boolean reusable) {
            this.code = code;
            this.bytes = bytes;
            this.reusable = reusable;
        }
        String text() throws IOException { return new String(bytes,"UTF-8"); }
    }

    static Reply response(InputStream in) throws IOException {
        return response(in,false);
    }

    static Reply response(InputStream in, boolean site) throws IOException {
        return response(in,site,null,LIMIT);
    }

    static Reply response(InputStream in,boolean site,OutputStream target,int limit) throws IOException {
        String status = line(in);
        if (!status.matches("HTTP/1\\.[01] [1-5][0-9]{2}( .*)?")) throw new IOException("HTTP");
        int code = Integer.parseInt(status.substring(9,12));
        if (!site && code != 200) throw new IOException("HTTP");
        List<String> cookies = new ArrayList<String>();
        String location = "", type = "";
        int length = -1;
        boolean chunked = false;
        boolean reuse = status.startsWith("HTTP/1.1 ");
        try {
            int budget = 32768;
            while (true) {
                String raw = line(in);
                String h = raw.toLowerCase(Locale.US);
                if (h.length() == 0) break;
                budget -= h.length() + 2;
                if (budget < 0) throw new IOException("Headers");
                if (site && h.startsWith("set-cookie:")) cookies.add(raw.substring(11).trim());
                if (site && h.startsWith("location:")) location = raw.substring(9).trim();
                if (h.startsWith("content-type:")) type = h.substring(13).trim();
                if (code==200 && h.startsWith("content-encoding:") && !h.substring(17).trim().equals("identity"))
                    throw new IOException("Unsupported encoding");
                if (h.startsWith("connection:") && h.contains("close")) reuse = false;
                if (h.startsWith("transfer-encoding:")) {
                    if (chunked || length >= 0 || !h.substring(18).trim().equals("chunked"))
                        throw new IOException("Encoding");
                    chunked = true;
                }
                if (h.startsWith("content-length:")) {
                    if (chunked || length >= 0) throw new IOException("Duplicate length");
                    length = Integer.parseInt(h.substring(15).trim());
                    if (length < 0) throw new IOException("Length");
                }
            }
            // A redirect may be delimited by connection close. Only its headers
            // are needed. Never try to reuse the connection with unread data.
            if (site && (code >= 300 || code == 204)) {
                Reply headers = new Reply(code,new byte[0],false);
                headers.cookies.addAll(cookies);
                headers.location=location;
                headers.type=type;
                return headers;
            }
            ByteArrayOutputStream memory = new ByteArrayOutputStream();
            OutputStream out=target==null ? memory : target;
            int received=0;
            byte[] buf = new byte[4096];
            frames: for (int i=0; ; i++) {
                if (i >= 2048) throw new IOException("Too many chunks");
                int n = length;
                if (chunked) {
                    String value = line(in).split(";", 2)[0].trim();
                    n = Integer.parseInt(value, 16);
                    if (n == 0) {
                        // Consume the end of this message before reading the next one.
                        while (true) {
                            String trailer = line(in);
                            if (trailer.length() == 0) break frames;
                            budget -= trailer.length() + 2;
                            if (budget < 0) throw new IOException("Trailers");
                        }
                    }
                }
                if (n < 0 || n > limit - received) throw new IOException("Length");
                while (n > 0) {
                    int count = in.read(buf, 0, Math.min(buf.length, n));
                    if (count < 0) throw new EOFException();
                    out.write(buf, 0, count);
                    received+=count; n -= count;
                }
                if (!chunked) break;
                if (line(in).length() != 0) throw new IOException("Chunk");
            }
            Reply reply = new Reply(code, memory.toByteArray(), reuse);
            reply.cookies.addAll(cookies);
            reply.location = location;
            reply.type = type;
            return reply;
        } catch (NumberFormatException e) { throw new IOException("Length"); }
    }
}
