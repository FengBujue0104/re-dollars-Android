package mk.ry.redollars.legacy;

import java.io.*;
import java.net.URLEncoder;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/** Bangumi website session. Only the fixed site origin receives this cookie jar. */
final class Site {
    interface Endpoint {
        Transport.Reply site(String path, String form, String cookies) throws IOException;
    }
    enum Result { SENT, EXPIRED, REFUSED, UNKNOWN }
    static final class Session {
        final long uid;
        final String name, cookies, hash;
        Session(long uid, String name, String cookies, String hash) {
            this.uid = uid;
            this.name = name;
            this.cookies = cookies;
            this.hash = hash;
        }
    }

    private final Endpoint client;
    private final Map<String,String> jar = new LinkedHashMap<String,String>();
    private String token;
    Session session;
    String stage = "连接站点";
    int status;

    Site(Endpoint client, Session previous) {
        this.client = client;
        session = previous;
        if (previous != null) restore(previous.cookies);
    }

    private static String find(String source, String pattern) {
        Matcher m = Pattern.compile(pattern).matcher(source);
        return m.find() ? m.group(1) : "";
    }
    private static String hash(String html) {
        return find(html, "(?i)<input\\b(?=[^>]*\\bname=['\"]formhash['\"])[^>]*\\bvalue=['\"]([a-z0-9_-]{4,128})['\"]");
    }

    private void accept(String header) {
        String[] parts = header.split(";");
        int eq = parts[0].indexOf('=');
        if (eq < 1) return;
        String name = parts[0].substring(0,eq).trim();
        String value = parts[0].substring(eq+1).trim();
        if (!name.matches("[A-Za-z0-9_\\-]{1,80}") || !value.matches("[!-~]*") || value.length() > 4096) return;
        boolean delete = value.length() == 0 || value.equals("deleted");
        for (int i=1;i<parts.length;i++) {
            String a = parts[i].toLowerCase(Locale.US).trim();
            if (a.startsWith("domain=") && !a.equals("domain=.bgm.tv") && !a.equals("domain=bgm.tv")) return;
            if (a.startsWith("path=") && !a.equals("path=/")) return;
            if (a.equals("max-age=0") || a.startsWith("max-age=-") || (a.startsWith("expires=") &&
                (a.contains("1970") || a.contains("1969")))) delete = true;
        }
        if (delete) jar.remove(name);
        else if (jar.size() < 40 || jar.containsKey(name)) jar.put(name,value);
    }
    private void restore(String cookies) {
        for (String part : cookies.split(";")) accept(part.trim());
    }
    private String cookies(boolean persistent) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String,String> entry : jar.entrySet()) {
            String key = entry.getKey();
            if (persistent && !key.equals("chii_auth") && !key.equals("chii_sid")) continue;
            if (b.length() > 0) b.append("; ");
            b.append(key).append('=').append(entry.getValue());
        }
        return b.toString();
    }
    private Transport.Reply call(String path, String form) throws IOException {
        stage = path.equals("/FollowTheRabbit") ? "提交登录" : path.equals("/login") ? "获取登录页" :
            path.startsWith("/signup/") ? "加载验证码" : form!=null ? "发送" : "确认登录状态";
        status = 0;
        Transport.Reply r = client.site(path,form,cookies(false));
        status = r.code;
        for (String header : r.cookies) accept(header);
        return r;
    }

    byte[] challenge() throws IOException {
        token = null;
        jar.clear();
        Transport.Reply page = call("/login",null);
        String html = page.text();
        String form = find(html,"(?is)(<form\\b[^>]*action=['\"]/FollowTheRabbit['\"][^>]*>.*?</form>)");
        String hash = hash(form);
        if (page.code != 200 || hash.length() == 0 || !form.contains("captcha_challenge_field"))
            throw new IOException("Login page");
        Transport.Reply image = call("/signup/captcha?"+System.currentTimeMillis()+"1",null);
        if (image.code != 200 || !image.type.startsWith("image/") || image.bytes.length < 8 ||
                image.bytes.length > 131072) throw new IOException("Challenge image");
        token = hash;
        return image.bytes;
    }

    private static String encode(String value) throws UnsupportedEncodingException {
        return URLEncoder.encode(value,"UTF-8");
    }

    boolean login(String email, String password, String captcha) throws IOException {
        if (token == null || email.trim().length() == 0 || password.length() == 0 ||
                captcha.trim().length() == 0) throw new IOException("Incomplete login");
        String form = "formhash="+encode(token)+"&referer=%2F&dreferer=%2F&email="+encode(email.trim())+
            "&password="+encode(password)+"&captcha_challenge_field="+encode(captcha.trim())+
            "&loginsubmit="+encode("登录");
        token = null;
        Transport.Reply reply = call("/FollowTheRabbit",form);
        if (reply.code >= 400) throw new IOException("Site refused request");
        if (!jar.containsKey("chii_auth")) return false;
        return verify();
    }

    String pendingSession() {
        return jar.containsKey("chii_auth") ? cookies(true) : null;
    }

    boolean resume(String cookies) throws IOException {
        jar.clear();
        restore(cookies);
        return jar.containsKey("chii_auth") && verify();
    }

    private boolean verify() throws IOException {
        // The chat page can require extra checks or be temporarily unavailable.
        // Recheck the same site's identity on its home page, never replay login.
        try { return identity("/dollars"); }
        catch (IOException first) { return identity("/"); }
    }

    private boolean identity(String path) throws IOException {
        Transport.Reply page = call(path,null);
        if (page.code == 401 || loginRedirect(page)) return false;
        if (page.code != 200) throw new IOException("Session");
        String html = page.text();
        String id = find(html,"\\bCHOBITS_UID\\s*=\\s*['\"]?(\\d{1,15})(?!\\d)");
        if (id.length() == 0) throw new IOException("Unknown page");
        long uid = Long.parseLong(id);
        if (uid <= 0 || !jar.containsKey("chii_auth")) return false;
        String name = find(html,"\\bCHOBITS_USERNAME\\s*=\\s*['\"]([^'\"\\r\\n]{1,60})['\"]");
        session = new Session(uid, name.length()==0 ? "#"+id : name,cookies(true),hash(html));
        return true;
    }

    private static boolean loginRedirect(Transport.Reply reply) {
        return reply.code >= 300 && reply.code < 400 &&
            reply.location.matches("(?:https://bgm\\.tv)?/login(?:[?#].*)?");
    }
    static Result outcome(Transport.Reply reply) throws IOException {
        if (reply.code == 401 || loginRedirect(reply)) return Result.EXPIRED;
        if (reply.code < 200 || reply.code >= 300) return Result.UNKNOWN;
        try {
            JSONObject data = new JSONObject(reply.text());
            String status = data.optString("status","");
            if ("ok".equals(status)) return Result.SENT;
            if ("loginrequired".equals(status) || "loginrequired".equals(data.optString("error","")))
                return Result.EXPIRED;
            if ("error".equals(status) || "failed".equals(status) || "false".equals(status)) return Result.REFUSED;
        } catch (JSONException invalid) { /* Unknown response. A retry could duplicate the post. */ }
        return Result.UNKNOWN;
    }
    Result post(String text) {
        if (session == null || !jar.containsKey("chii_auth")) return Result.EXPIRED;
        if (text.trim().length() == 0) return Result.REFUSED;
        try {
            String form = "message="+encode(text);
            if (session.hash.length() > 0) form += "&formhash="+encode(session.hash);
            Result result = outcome(call("/dollars?ajax=1",form));
            if (result == Result.EXPIRED || !jar.containsKey("chii_auth")) session = null;
            else session = new Session(session.uid,session.name,cookies(true),session.hash);
            return result;
        } catch (IOException uncertain) { return Result.UNKNOWN; }
    }
}
