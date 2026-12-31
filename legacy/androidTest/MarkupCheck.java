package mk.ry.redollars.legacy;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.text.style.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.URI;
import java.lang.reflect.Field;
import org.json.*;

/** On-device tests with a transient fake account. No real post, no account credentials. */
public final class MarkupCheck {
    private static Field field(Class<?> type,String name) throws Exception {
        Field f=type.getDeclaredField(name); f.setAccessible(true); return f;
    }
    private static void require(boolean b,String reason) { if (!b) throw new AssertionError(reason); }
    private static Feed row(String raw) throws Exception {
        return Feed.parse(new JSONArray().put(new JSONObject().put("id",42).put("timestamp",2)
                .put("message",raw)).toString()).get(0);
    }
    private static File fixture(String name) { return new File("/data/local/tmp/"+name); }
    private static void capture(final Instrumentation t,final Activity a,final String name) {
        t.waitForIdleSync();
        t.runOnMainSync(new Runnable() { public void run() {
            View v=a.getWindow().getDecorView();
            Bitmap b=Bitmap.createBitmap(v.getWidth(),v.getHeight(),Bitmap.Config.ARGB_8888);
            v.draw(new Canvas(b));
            try {
                FileOutputStream out=a.openFileOutput(name,0);
                try { b.compress(Bitmap.CompressFormat.PNG,100,out); } finally { out.close(); }
            } catch (IOException e) { throw new AssertionError(e); }
        }});
    }
    /** Exercise the normal row adapter with deterministic messages and a real ListView. */
    public static void rows(final Instrumentation t,final Activity screen,final ListView list,Bundle report) throws Exception {
        final SharedPreferences prefs=screen.getSharedPreferences("appearance",0);
        final boolean previous=prefs.getBoolean("images",false);
        final java.lang.reflect.Method display=ReaderActivity.class.getDeclaredMethod("display",java.util.List.class,boolean.class);
        display.setAccessible(true);
        final java.util.List<Feed> data=new java.util.ArrayList<Feed>();
        String[] raw={"[b]早安[/b] (bgm11) 你好 (bgm24)(bgm500)(bgm11)",
            "(musume_06) [color=#087]下午好[/color] (blake_05)",
            "[mask][b]隐藏[/b](bgm11)[/mask]","[code][b]代码[/b](bgm11)[/code]","[user=12]小明[/user] [i]引用[/i] [u]划线[/u]"};
        for (int i=0;i<100;i++) {
            data.add(Feed.parse(new JSONArray().put(new JSONObject().put("id",i+1).put("timestamp",1)
                .put("nickname","测试 "+i).put("message",raw[i%raw.length])).toString()).get(0));
        }
        try {
            t.runOnMainSync(new Runnable(){ public void run(){
                prefs.edit().putBoolean("images",true).commit();
                try { display.invoke(screen,data,true); } catch (Exception e) { throw new AssertionError(e); }
            }});
            t.waitForIdleSync();
            for (int i=0;i<36;i++) {
                final int pos=i%2==0 ? i*2 : 98-i;
                t.runOnMainSync(new Runnable() { public void run() { list.setSelection(pos); } });
                t.waitForIdleSync();
                final String[] error={null};
                t.runOnMainSync(new Runnable() { public void run() {
                    for (int j=0;j<list.getChildCount();j++) {
                        int index=list.getFirstVisiblePosition()+j;
                        LinearLayout row=(LinearLayout)list.getChildAt(j);
                        TextView content=(TextView)row.getChildAt(1);
                        CharSequence text=content.getText();
                        int icons=text instanceof android.text.Spanned ?
                            ((android.text.Spanned)text).getSpans(0,text.length(),InlineIcon.class).length : 0;
                        int expected=index%5==0 ? 4 : index%5==1 ? 2 : 0;
                        if (icons!=expected || text.toString().contains("隐藏")) error[0]="Row "+index+" icons="+icons;
                    }
                }});
                require(error[0]==null,error[0]);
            }
            t.runOnMainSync(new Runnable(){ public void run(){ list.setSelection(0); }});
            SystemClock.sleep(1300);
            capture(t,screen,"rows.png");
            report.putInt("jumps",36);
            report.putLong("heapMiB",Runtime.getRuntime().maxMemory()/1048576L);
            report.putLong("usedKiB",(Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory())/1024L);
            final TextView view=(TextView)((LinearLayout)list.getChildAt(0)).getChildAt(1);
            android.text.Spanned spans=(android.text.Spanned)view.getText();
            InlineIcon icon=spans.getSpans(0,spans.length(),InlineIcon.class)[0];
            final Rect hit=(Rect)field(InlineIcon.class,"hit").get(icon);
            require(hit.width()>0,"No icon bounds");
            final int[] xy=new int[2];
            view.getLocationOnScreen(xy);
            // Route through the window manager so touch-mode and raw screen coordinates
            // match physical taps even when the preceding selection used the keyboard.
            int x=xy[0]+view.getTotalPaddingLeft()+hit.centerX();
            int y=xy[1]+view.getTotalPaddingTop()+hit.centerY();
            long now=SystemClock.uptimeMillis();
            for (int k=0;k<2;k++) {
                MotionEvent event=MotionEvent.obtain(now,SystemClock.uptimeMillis(),k,x,y,0);
                try { t.sendPointerSync(event); } finally { event.recycle(); }
                if (k==0) SystemClock.sleep(55);
            }
            SystemClock.sleep(600); t.waitForIdleSync();
            Pictures pics=(Pictures)field(ReaderActivity.class,"pictures").get(screen);
            final Dialog dialog=(Dialog)field(Pictures.class,"dialog").get(pics);
            require(dialog!=null && dialog.isShowing(),"inline tap");
            t.runOnMainSync(new Runnable() { public void run() { dialog.dismiss(); } });
            report.putString("preview","PASS");
        } finally { prefs.edit().putBoolean("images",previous).commit(); }
    }

    public static void run(final Instrumentation t,Bundle report) throws Exception {
        require(!WriteActivity.hasAccount(t.getTargetContext()),"Use a clean debug installation");
        report.putLong("heapMiB",Runtime.getRuntime().maxMemory()/1048576L);
        Field session=field(WriteActivity.class,"current");
        session.set(null,new Site.Session(42,"小屏测试 · Long nickname for layout","",""));
        Intent intent=new Intent(t.getTargetContext(),WriteActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        final Activity a=t.startActivitySync(intent);
        final Pictures pictures=new Pictures(a);
        try {
            report.putString("stage","account");
            final Button logout=(Button)field(WriteActivity.class,"logout").get(a);
            final Button submit=(Button)field(WriteActivity.class,"submit").get(a);
            final EditText draft=(EditText)field(WriteActivity.class,"text").get(a);
            int[] first=new int[2],last=new int[2];
            t.waitForIdleSync();
            logout.getLocationOnScreen(first); submit.getLocationOnScreen(last);
            report.putInt("buttonGapPx",last[1]-first[1]-logout.getHeight());
            require(last[1]-first[1]-logout.getHeight()>draft.getHeight(),"Adjacent buttons");
            t.runOnMainSync(new Runnable() { public void run() { draft.setText("保留这条草稿"); } });
            // Wait for the soft keyboard to settle, then capture the complete form.
            SystemClock.sleep(700);
            t.runOnMainSync(new Runnable() { public void run() {
                android.view.inputmethod.InputMethodManager ime=(android.view.inputmethod.InputMethodManager)
                    a.getSystemService(Context.INPUT_METHOD_SERVICE);
                ime.hideSoftInputFromWindow(draft.getWindowToken(),0);
            }});
            SystemClock.sleep(850);
            capture(t,a,"account.png");
            t.runOnMainSync(new Runnable() { public void run() { logout.performClick(); } });
            final AlertDialog dialog=(AlertDialog)field(WriteActivity.class,"logoutDialog").get(a);
            require(dialog.isShowing() && WriteActivity.signedIn()!=null,"Logout must ask first");
            t.runOnMainSync(new Runnable() { public void run() { dialog.getButton(-2).performClick(); } });
            t.waitForIdleSync();
            require("保留这条草稿".equals(draft.getText().toString()) && WriteActivity.signedIn()!=null,"Lost draft");
            report.putString("cancel","PASS");
            report.putString("stage","spans");
            String cdn="https://lsky.ry.mk/i/2026/test.webp";
            String img="[img]"+cdn+"[/img]";
            Markup.Result mixed=Markup.render(row("[file=说明]https://bgm.tv/a[/file]"+img+
                "[sticker]"+cdn+"[/sticker][video]https://bgm.tv/b[/video]"+img+img),false,true,16);
            require(mixed.photos.size()==4 && mixed.text.toString().equals("［附件 · 说明］［视频］"),"mixed blocks");
            Markup.Result code=Markup.render(row("[code][b](bgm11)[/b]"+img+"[/code]"),false,true,16);
            require(code.photos.isEmpty() && code.icons.isEmpty() && code.text.toString().startsWith("[b](bgm11)"),"literal code");
            Feed hidden=row("[MASK](bgm11)"+img+"[/MASK]");
            Markup.Result covered=Markup.render(hidden,false,true,16),open=Markup.render(hidden,true,true,16);
            require(covered.photos.isEmpty() && covered.icons.isEmpty() && !covered.text.toString().contains(cdn),"hidden");
            require(open.photos.size()==1 && open.icons.size()==1 && !hidden.body.contains(cdn),"reveal");
            Markup.Result nested=Markup.render(row("[b]甲[b]乙[/b]丙[/b][user=1]@猫[/user]"),false,true,16);
            require(nested.text.toString().equals("甲乙丙@猫") &&
                nested.text.getSpans(0,3,StyleSpan.class).length==2,"nested bold");
            final Markup.Result r=Markup.render(row("[b]小屏测试[/b]  [color=#087]彩色[/color]  [size=22]字号[/size]\n"+
                "[user=42]测试[/user] (bgm11) 好 (bgm24)(bgm500)(bgm11)\n"+
                "(musume_06) 贴图 (blake_05)\n[quote]引用文字[/quote]  [u]下划线[/u]  [s]删除线[/s]\n"+
                "[code][b]代码原样显示[/b][/code]"),false,true,14);
            require(r.icons.size()==6 && r.text.getSpans(0,r.text.length(),ForegroundColorSpan.class).length==1 &&
                r.text.getSpans(0,r.text.length(),AbsoluteSizeSpan.class).length==1,"styles");
            String face="(bmoCgASACIBLgCg)";
            JSONObject reaction=new JSONObject().put("emoji",face);
            Feed reacted=Feed.parse(new JSONArray().put(new JSONObject().put("id",1).put("timestamp",1)
                .put("message","正文").put("reactions",new JSONArray().put(reaction).put(reaction))).toString()).get(0);
            Markup.Result reactions=Markup.render(reacted,false,true,16);
            require(reacted.visual && reactions.icons.size()==1 && reactions.icons.get(0).key.equals("bmoCgASACIBLgCg")
                    && reactions.text.toString().endsWith("×2") && Markup.render(reacted,false,false,16).icons.isEmpty(),
                    "BMO reaction");
            report.putString("stage","BMO");
            final java.util.Set<String> parts=new java.util.HashSet<String>();
            Bmo.Source source=new Bmo.Source(){
                public byte[] manifest() throws Exception {
                    File f=fixture("bmo-test.json");
                    byte[] b=new byte[(int)f.length()]; DataInputStream in=new DataInputStream(new FileInputStream(f));
                    try { in.readFully(b); } finally { in.close(); }
                    return b;
                }
                public Bitmap part(URI u) {
                    String name=u.getPath().substring(u.getPath().lastIndexOf('/')+1);
                    parts.add(name);
                    return BitmapFactory.decodeFile(fixture("bmo-"+(name.equals("f1_v2.png")?"first.png":name)).getPath());
                }
            };
            Bmo renderer=new Bmo();
            Bitmap bmo=renderer.render("bmoCAA",source);
            require(parts.contains("f1_v2.png") && bmo.getWidth()==63 && bmo.getHeight()==63,"BMO");
            parts.clear();
            Bitmap composite=renderer.render(reactions.icons.get(0).key,source);
            require(parts.size()==4 && parts.containsAll(java.util.Arrays.asList("f5.png","m4.png","e13.png","o2.png"))
                    && composite.getWidth()==63,"BMO layers");
            report.putInt("bmoLayers",parts.size());
            report.putString("stage","inline");
            String[] files={"bgm-11.gif","tv-01.gif","tv_500-bgm_500.gif","bgm-11.gif","musume-musume_06.gif","blake-blake_05.gif"};
            for (int i=0;i<files.length;i++) PictureCheck.seed(a,fixture(files[i]),URI.create(r.icons.get(i).key));
            final TextView view=new TextView(a);
            t.runOnMainSync(new Runnable(){ public void run(){
                view.setTextSize(16); view.setTextColor(Color.BLACK); view.setBackgroundColor(Color.WHITE);
                view.setPadding(8,10,8,10);
                pictures.bindText(view,r,false);
                a.setContentView(view);
            }});
            Field drawable=field(InlineIcon.class,"drawable");
            int total=0;
            for (int i=0;i<100;i++) {
                t.waitForIdleSync();
                total=0;
                for (InlineIcon icon:r.icons) if (drawable.get(icon)!=null) total++;
                if (total==6) break;
                SystemClock.sleep(100);
            }
            report.putInt("loaded",total);
            capture(t,a,"markup.png");
            SystemClock.sleep(300); capture(t,a,"markup2.png");
            SystemClock.sleep(450); capture(t,a,"markup3.png");
            require(total==6,"missing images");
            require(drawable.get(r.icons.get(0)) instanceof AnimatedSmile,"not animated");
            t.runOnMainSync(new Runnable(){ public void run() {
                pictures.reset(view);
                logout.performClick();
            }});
            final AlertDialog confirm=(AlertDialog)field(WriteActivity.class,"logoutDialog").get(a);
            t.runOnMainSync(new Runnable(){ public void run() { confirm.getButton(-1).performClick(); } });
            t.waitForIdleSync();
            require(WriteActivity.signedIn()==null && draft.length()==0,"Logout not confirmed");
            report.putString("stage","confirmed");
        } finally {
            session.set(null,null);
            t.runOnMainSync(new Runnable(){ public void run() { pictures.close(); a.finish(); }});
        }
    }
}
