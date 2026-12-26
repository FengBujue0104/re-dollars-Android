package mk.ry.redollars.legacy;

import android.app.*;
import android.content.Intent;
import android.os.*;
import android.widget.*;
import java.io.*;
import java.lang.reflect.Field;

/** Test APK only. The only actual requests are the two GETs needed to display the login screen. */
public final class AccountCheck {
    private static Field field(String name) throws Exception {
        Field f = WriteActivity.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
    private static void check(boolean b,String why) {
        if (!b) throw new AssertionError(why);
    }
    private static void report(Instrumentation test,String stage) {
        Bundle b=new Bundle();
        b.putString("step",stage);
        test.sendStatus(1,b);
    }
    private static void await(Instrumentation t,Activity a) throws Exception {
        long until=SystemClock.elapsedRealtime()+75000;
        while (SystemClock.elapsedRealtime()<until) {
            t.waitForIdleSync();
            if (field("running").get(a)==null) return;
            SystemClock.sleep(120);
        }
        throw new AssertionError("Form timeout");
    }
    private static final class Fake implements Site.Endpoint {
        int posts;
        private Transport.Reply reply(String s) { return new Transport.Reply(200,Transport.ascii(s),false); }
        public Transport.Reply site(String path,String form,String cookies) throws IOException {
            if (path.equals("/login")) return reply("<form action='/FollowTheRabbit'><input name='formhash' value='abc123'><input name='captcha_challenge_field'></form>");
            if (path.startsWith("/signup/captcha?")) {
                Transport.Reply r=reply("fixture only");
                r.type="image/gif";
                return r;
            }
            if (path.equals("/FollowTheRabbit")) {
                Transport.Reply r=reply("");
                r.cookies.add("chii_auth=fixture; Path=/");
                return r;
            }
            if (path.equals("/dollars")) return reply("var CHOBITS_UID = 42, CHOBITS_USERNAME='Demo';");
            if (!path.equals("/dollars?ajax=1") || !cookies.contains("chii_auth=fixture") ||
                    !form.contains("%E6%B5%8B%E8%AF%95")) throw new IOException();
            posts++;
            return reply("{\"status\":\"ok\"}");
        }
    }
    public static void run(final Instrumentation t) throws Exception {
        check(!WriteActivity.hasAccount(t.getTargetContext()),"Use a clean test installation");
        Intent intent=new Intent(t.getTargetContext(),WriteActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        final Activity a=t.startActivitySync(intent);
        try {
            await(t,a);
            if (!field("ready").getBoolean(a)) {
                report(t,"initial "+((TextView)field("note").get(a)).getText());
                Transport probe=new Transport(ReaderActivity.roots(a),true,java.net.Proxy.NO_PROXY);
                try {
                    byte[] b=new Site(probe,null).challenge();
                    android.graphics.BitmapFactory.Options opt=new android.graphics.BitmapFactory.Options();
                    opt.inJustDecodeBounds=true;
                    android.graphics.BitmapFactory.decodeByteArray(b,0,b.length,opt);
                    report(t,"size "+opt.outWidth+"x"+opt.outHeight);
                    check(android.graphics.BitmapFactory.decodeByteArray(b,0,b.length)!=null,"Image decoding failed");
                } catch (Throwable e) {
                    for(Throwable cause=e;cause!=null;cause=cause.getCause())
                        report(t,cause.getClass().getName()+" "+cause.getStackTrace()[0]);
                    throw new AssertionError("Live probe failed");
                } finally { probe.cancel(); }
            }
            final Button submit=(Button)field("submit").get(a);
            final EditText email=(EditText)field("email").get(a);
            final EditText secret=(EditText)field("password").get(a);
            final EditText answer=(EditText)field("answer").get(a);
            final EditText text=(EditText)field("text").get(a);
            check(field("ready").getBoolean(a) && ((ImageView)field("image").get(a)).getDrawable()!=null,
                "No live challenge image");
            report(t,"real-login-page-and-bitmap");
            // Disconnect before entering any synthetic data. No test hooks in the application.
            ((Transport)field("wire").get(a)).cancel();
            final Fake fake=new Fake();
            Site offline=new Site(fake,null);
            offline.challenge();
            field("site").set(a,offline);
            t.runOnMainSync(new Runnable() { public void run() {
                email.setText("reader@example.invalid"); secret.setText("fixture");
                answer.setText("demo"); submit.performClick();
            }});
            await(t,a);
            check(secret.length()==0 && text.isShown() && submit.isEnabled(),"Compose view");
            report(t,"simulated-login-and-compose");
            t.runOnMainSync(new Runnable() { public void run() {
                text.setText("测试 +&"); submit.performClick(); submit.performClick();
            }});
            await(t,a);
            check(fake.posts==1 && text.length()==0,"One simulated POST");
            report(t,"one-simulated-post-on-double-tap");
        } finally {
            field("current").set(null,null);
            t.runOnMainSync(new Runnable() { public void run() { a.finish(); }});
        }
    }
}
