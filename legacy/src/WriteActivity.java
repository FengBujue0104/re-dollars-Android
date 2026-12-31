package mk.ry.redollars.legacy;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import android.webkit.*;
import java.io.*;
import java.net.Proxy;
import java.util.concurrent.*;

/** Separate full-screen form so a 240px display still has space for an IME. */
public final class WriteActivity extends Activity {
    private int INK=0xff16293b, TEAL=0xff126f68;
    private static final String PREFS="site", KEY="session";
    private static Site.Session current; // Main thread only. No password in persistent state.
    private enum Task { RESTORE, CHALLENGE, LOGIN, SEND, UPLOAD }
    private final Handler main = new Handler();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile Transport wire;
    private volatile boolean destroyed;
    private Site site;
    private Task running;
    private TextView heading, note;
    private EditText email, password, answer, text;
    private ImageView image;
    private Button attach, submit, change, logout, webLogin;
    private android.app.AlertDialog logoutDialog;
    private String webSession;
    private String failure;
    private CheckBox remember;
    private LinearLayout form;
    private boolean ready;
    private static long draftUid;
    private static String draft="";

    static Site.Session signedIn() { return current; }
    static boolean hasAccount(Context context) {
        return current != null || context.getSharedPreferences(PREFS,MODE_PRIVATE).contains(KEY);
    }
    private String saved() { return getSharedPreferences(PREFS,MODE_PRIVATE).getString(KEY,""); }
    private void save(Site.Session session,boolean persist) {
        current = session;
        SharedPreferences.Editor editor=getSharedPreferences(PREFS,MODE_PRIVATE).edit();
        if (persist && session != null) editor.putString(KEY,session.cookies);
        else editor.remove(KEY);
        editor.apply();
    }
    private int dp(int px) { return Math.round(px*getResources().getDisplayMetrics().density); }
    private TextView label(String title,int size,int color) {
        TextView v=new TextView(this);
        v.setText(title); v.setTextColor(color); v.setTextSize(size);
        v.setPadding(0,dp(5),0,dp(5));
        return v;
    }
    private EditText field(String hint,int type) {
        EditText v=new EditText(this);
        v.setHint(hint); v.setSingleLine(true); v.setInputType(type);
        v.setTextSize(16); v.setTextColor(INK); v.setMinHeight(dp(42));
        v.setSaveEnabled(false);
        form.addView(v,-1,-2);
        return v;
    }
    private Button button(String label, boolean primary, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label); b.setTextSize(15); b.setMinHeight(dp(42));
        if (primary) {
            GradientDrawable tile = new GradientDrawable();
            tile.setColor(0xff126f68); tile.setCornerRadius(dp(6));
            b.setBackgroundDrawable(tile);
            b.setTextColor(new android.content.res.ColorStateList(
                new int[][]{{-android.R.attr.state_enabled},{android.R.attr.state_pressed},{}},
                new int[]{0xffa0c3c2,0xff96f9cd,Color.WHITE}));
        }
        b.setOnClickListener(listener);
        form.addView(b,-1,-2);
        return b;
    }
    static boolean compatibilityWindow(Context context) {
        boolean legacySamsung=Build.VERSION.SDK_INT==10 &&
            ("samsung".equalsIgnoreCase(Build.MANUFACTURER) || "samsung".equalsIgnoreCase(Build.BRAND));
        return context.getSharedPreferences("appearance",0).getBoolean("login_compat",legacySamsung);
    }

    @Override public void onCreate(Bundle state) {
        boolean dark=getSharedPreferences("appearance",0).getBoolean("dark",false);
        if (dark) { setTheme(android.R.style.Theme_NoTitleBar); INK=0xffe8edf5; TEAL=0xff83dece; }
        super.onCreate(state);
        // Some legacy display drivers corrupt secure surfaces without throwing.
        // Select the window type before drawing the first frame.
        boolean compat=compatibilityWindow(this);
        if (!compat) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        ScrollView page = new ScrollView(this);
        page.setBackgroundColor(dark ? 0xff111922 : 0xfff4f6f9);
        form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(12),dp(6),dp(12),dp(12));
        page.addView(form,-1,-2);
        heading = label("",19,INK);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout account=new LinearLayout(this);
        account.setGravity(Gravity.CENTER_VERTICAL);
        heading.setSingleLine(true);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        account.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        logout=new Button(this);
        logout.setText("退出登录");
        logout.setTextSize(13);
        logout.setMinHeight(dp(44));
        logout.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { confirmLogout(); }
        });
        account.addView(logout,-2,-2);
        form.addView(account,-1,-2);
        if (compat) form.addView(label("花屏兼容模式 · 此页允许截屏",12,TEAL),-1,-2);
        note = label("",13,TEAL);
        form.addView(note,-1,-2);
        email = field("Bangumi 邮箱",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        password = field("密码",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        image = new ImageView(this);
        image.setAdjustViewBounds(true);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription("图形验证码，点按换一张");
        image.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { start(Task.CHALLENGE); }
        });
        form.addView(image,-1,dp(60));
        answer = field("输入图中验证码",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        remember = new CheckBox(this);
        remember.setText("在此设备保留登录状态");
        remember.setTextColor(INK); remember.setTextSize(13);
        form.addView(remember,-1,-2);
        text = field("输入公开发言内容",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        text.setTextSize(getSharedPreferences("appearance",0).getInt("size",16));
        text.setSingleLine(false); text.setMinLines(3); text.setMaxLines(6);
        text.setGravity(Gravity.TOP|Gravity.LEFT);
        attach=button("选择并上传图片 · 4 MiB 内",false,new View.OnClickListener() {
            public void onClick(View v) {
                Intent picker=new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
                try { startActivityForResult(picker,51); }
                catch (ActivityNotFoundException e) { message("没有可用的图库，可手动贴入 [img]链接[/img]"); }
            }
        });
        submit = button("登录",true,new View.OnClickListener() {
            public void onClick(View v) {
                if (current != null) {
                    if (text.getText().toString().replaceFirst("^\\[quote=[0-9]+\\]\\[/quote\\]","").trim().length()==0) { message("请先输入文字"); return; }
                    start(Task.SEND);
                } else if (!ready) {
                    start(webSession!=null || saved().length()>0 ? Task.RESTORE : Task.CHALLENGE);
                } else {
                    if (email.getText().toString().trim().length()==0 || password.length()==0 || answer.length()==0) {
                        message("请填写邮箱、密码和验证码"); return;
                    }
                    start(Task.LOGIN);
                }
            }
        });
        change = button("换一张验证码",false,new View.OnClickListener() {
            public void onClick(View v) { start(Task.CHALLENGE); }
        });
        webLogin = button("使用 Bangumi 网页登录",false,new View.OnClickListener() {
            public void onClick(View v) { openLoginPage(); }
        });
        setContentView(page);
        render();
        if (current == null) start(saved().length()>0 ? Task.RESTORE : Task.CHALLENGE);
    }
    private void confirmLogout() {
        if (running!=null || destroyed || (logoutDialog!=null && logoutDialog.isShowing())) return;
        final Site.Session account=current;
        logoutDialog=new android.app.AlertDialog.Builder(this)
            .setTitle("退出登录？")
            .setMessage(text.length()>0 ? "退出会清除未发送的草稿和本机登录状态。" : "将清除本机登录状态。")
            .setNegativeButton("取消",null)
            .setPositiveButton("确认退出",new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d,int which) {
                    if (running!=null || destroyed || current!=account) return;
                    save(null,false);
                    draftUid=0; draft=""; webSession=null;
                    text.setText("");
                    finish();
                }
            }).show();
    }
    private void message(String content) {
        note.setText(content);
        Toast.makeText(this,content,Toast.LENGTH_SHORT).show();
    }
    private void render() {
        boolean logged=current!=null;
        boolean restore=!logged && (webSession!=null || saved().length()>0);
        boolean login=!logged && !restore;
        for (View v : new View[]{email,password,image,answer,remember,change})
            v.setVisibility(login ? View.VISIBLE : View.GONE);
        logout.setVisibility(login ? View.GONE : View.VISIBLE);
        webLogin.setVisibility(login && Build.VERSION.SDK_INT>=21 ? View.VISIBLE : View.GONE);
        attach.setVisibility(logged ? View.VISIBLE : View.GONE);
        text.setVisibility(logged ? View.VISIBLE : View.GONE);
        heading.setText(logged ? "发言  ·  "+current.name : "登录 Bangumi");
        submit.setText(logged ? "发送到聊天室" : restore ? "重试恢复" : ready ? "登录" : "重新获取验证码");
        if (logged) {
            if (getIntent().getBooleanExtra("verifyOnly",false)) {
                setResult(RESULT_OK);
                finish();
                return;
            }
            note.setText("消息将公开发布到 Bangumi Dollars");
            text.requestFocus();
            if (draftUid == current.uid) text.setText(draft);
            String prefix=getIntent().getStringExtra("prefix");
            if (prefix!=null) {
                getIntent().removeExtra("prefix");
                String prior=text.getText().toString();
                if (prefix.startsWith("[quote=")) prior=prior.replaceFirst("^\\[quote=[0-9]+\\]\\[/quote\\]","");
                text.setText(prefix+prior);
                text.setSelection(text.length());
            }
            draft=""; draftUid=0;
        }
    }
    private void lock(boolean busy) {
        for (View v : new View[]{image,answer,remember,submit,change,logout,text,webLogin,attach}) v.setEnabled(!busy);
        email.setEnabled(running!=Task.LOGIN); password.setEnabled(running!=Task.LOGIN);
    }
    private final Runnable timeout = new Runnable() {
        public void run() {
            Transport t=wire;
            if (t!=null) t.cancel();
        }
    };
    private void start(final Task task) {
        if (running!=null || destroyed) return;
        running=task;
        final Site.Session chosen=current;
        if (task==Task.SEND) postingUid=chosen.uid;
        final String stored=webSession==null ? saved() : webSession;
        failure=null;
        final String address=email.getText().toString();
        final String secret=task==Task.LOGIN ? password.getText().toString() : "";
        final String code=answer.getText().toString();
        final String body=task==Task.SEND ? text.getText().toString() : "";
        if (task==Task.LOGIN) password.setText("");
        if (task==Task.CHALLENGE) {
            ready=false; image.setImageDrawable(null); answer.setText("");
        }
        lock(true);
        note.setText(task==Task.SEND ? "正在发送，请稍候…" : task==Task.LOGIN ? "正在验证账号…" :
            task==Task.RESTORE ? "正在恢复会话…" : "正在从 bgm.tv 获取验证码…");
        main.postDelayed(timeout,task==Task.CHALLENGE ? 65000L : 45000L);
        worker.execute(new Runnable() {
            public void run() {
                Bitmap bitmap=null;
                Site.Result result=null;
                boolean ok=false;
                try {
                    if (wire==null) {
                        wire=new Transport(ReaderActivity.roots(WriteActivity.this),true,Proxy.NO_PROXY);
                        site=new Site(wire,chosen);
                    }
                    if (destroyed) return;
                    if (task==Task.CHALLENGE) {
                        byte[] bytes;
                        try { bytes=site.challenge(); }
                        catch (IOException first) {
                            // Start a fresh form and cookie jar if a cold handshake
                            // failed. Do not retry after cancellation or any POST.
                            if (destroyed || wire==null || wire.cancelled()) throw first;
                            closeWire();
                            main.post(new Runnable() { public void run() {
                                if (!destroyed) note.setText("连接中断，正在重新获取验证码…");
                            }});
                            wire=new Transport(ReaderActivity.roots(WriteActivity.this),true,Proxy.NO_PROXY);
                            site=new Site(wire,null);
                            if (destroyed) return;
                            bytes=site.challenge();
                        }
                        BitmapFactory.Options bounds=new BitmapFactory.Options();
                        bounds.inJustDecodeBounds=true;
                        BitmapFactory.decodeByteArray(bytes,0,bytes.length,bounds);
                        if (bounds.outWidth<=0 || bounds.outHeight<=0 || bounds.outWidth>1024 || bounds.outHeight>512)
                            throw new IOException("Image size");
                        bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
                        if (bitmap==null) throw new IOException("Image format");
                        ok=true;
                    } else if (task==Task.RESTORE) ok=site.resume(stored);
                    else if (task==Task.LOGIN) ok=site.login(address,secret,code);
                    else result=site.post(body);
                    done(task,ok,bitmap,result,false);
                } catch (Exception e) {
                    String phase=site==null ? "连接站点" : site.stage;
                    int status=site==null ? 0 : site.status;
                    String reason=status >= 300 ? "HTTP "+status :
                        e instanceof java.net.UnknownHostException ? "域名解析失败" :
                        e instanceof InterruptedIOException || (wire!=null && wire.cancelled()) ? "连接超时" :
                        e instanceof EOFException || e instanceof java.net.SocketException ||
                            e.getClass().getSimpleName().equals("TlsNoCloseNotifyException") ? "连接中断" :
                        e.getClass().getSimpleName().startsWith("Tls") ? "安全连接失败" :
                        status==200 ? "未识别站点返回内容" : "未收到完整响应";
                    failure=phase+"失败（"+reason+"）";
                    done(task,false,null,null,true);
                } catch (LinkageError incompatible) {
                    done(task,false,null,null,true);
                }
            }
        });
    }
    private void done(final Task task,final boolean ok,final Bitmap bitmap,final Site.Result result,
                      final boolean networkError) {
        main.removeCallbacks(timeout);
        main.post(new Runnable() {
            public void run() {
                if (destroyed) return;
                running=null;
                lock(false);
                if (task==Task.SEND) {
                    if (site!=null) save(site.session,saved().length()>0);
                    if (result==Site.Result.SENT) {
                        text.setText(""); draft=""; draftUid=0; setResult(RESULT_OK); finish(); return;
                    }
                    closeWire(); site=null;
                    if (result==Site.Result.EXPIRED || current==null) {
                        draft=text.getText().toString();
                        draftUid=postingUid;
                        text.setText("");
                        render(); start(Task.CHALLENGE);
                        message("登录已过期，重新登录同一账号后可查看草稿");
                    } else if (result==Site.Result.REFUSED) message("站点拒绝发送，文字已保留");
                    else message("发送结果未知，请先查看聊天室，避免重复发送");
                    return;
                }
                if (task==Task.CHALLENGE && ok) {
                    image.setImageBitmap(bitmap); ready=true;
                    submit.setText("登录"); note.setText("仅提交至 bgm.tv，密码不会保存在设备上");
                    return;
                }
                if (ok) {
                    save(site.session,(task==Task.RESTORE && webSession==null) || remember.isChecked());
                    webSession=null;
                    email.setText(""); answer.setText(""); image.setImageDrawable(null);
                    render(); text.requestFocus();
                    return;
                }
                ready=false;
                if (networkError) {
                    if (task==Task.LOGIN && site!=null) webSession=site.pendingSession();
                    closeWire(); site=null;
                    image.setImageDrawable(null); answer.setText("");
                    render(); message(failure==null ? "系统组件不兼容" :
                        webSession==null ? failure : failure+"，可重试确认，无需再输密码");
                } else {
                    webSession=null;
                    save(null,false); render(); start(Task.CHALLENGE);
                    message(task==Task.LOGIN ? "登录未成功，请检查邮箱、密码和验证码" : "请重新登录");
                }
            }
        });
    }

    private void openLoginPage() {
        if (running!=null || destroyed || Build.VERSION.SDK_INT<21) return;
        password.setText(""); answer.setText(""); image.setImageDrawable(null);
        ready=false; closeWire(); site=null; render();
        final android.app.Dialog dialog=new android.app.Dialog(this,android.R.style.Theme_Light_NoTitleBar);
        try {
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            final WebView browser=new WebView(this);
            final CookieManager cookies=CookieManager.getInstance();
            cookies.removeAllCookie();
            browser.getSettings().setAllowFileAccess(false);
            browser.getSettings().setSavePassword(false);
            browser.getSettings().setCacheMode(WebSettings.LOAD_NO_CACHE);
            browser.getSettings().setJavaScriptEnabled(true);
            browser.getSettings().setDomStorageEnabled(true);
            browser.setWebViewClient(new WebViewClient() {
                private boolean allowed(String url) {
                    try {
                        java.net.URI uri=new java.net.URI(url);
                        return "https".equals(uri.getScheme()) && "bgm.tv".equalsIgnoreCase(uri.getHost())
                            && uri.getUserInfo()==null && (uri.getPort()==-1 || uri.getPort()==443);
                    } catch (Exception invalid) { return false; }
                }
                @Override public boolean shouldOverrideUrlLoading(WebView view,String url) {
                    return !allowed(url);
                }
                @Override public void onPageFinished(WebView view,String url) {
                    if (!dialog.isShowing() || destroyed || !allowed(url)) return;
                    String session=cookies.getCookie("https://bgm.tv/dollars");
                    if (session==null || !session.matches("(?s)(?:.*;\\s*)?chii_auth=[^;]+.*")) return;
                    webSession=session;
                    dialog.dismiss();
                    render();
                    start(Task.RESTORE);
                }
            });
            dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
                public void onDismiss(DialogInterface ignored) {
                    browser.stopLoading(); browser.clearHistory(); browser.clearCache(true);
                    cookies.removeAllCookie();
                    browser.destroy();
                }
            });
            dialog.setContentView(browser);
            dialog.show();
            browser.loadUrl("https://bgm.tv/login");
        } catch (RuntimeException unavailable) {
            dialog.dismiss();
            message("系统网页组件不可用，请使用验证码登录");
        }
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request!=51 || result!=RESULT_OK || data==null || data.getData()==null || current==null) return;
        final android.net.Uri uri=data.getData();
        new android.app.AlertDialog.Builder(this).setTitle("上传到公开图床？")
            .setMessage("原图可能包含位置等信息。上传到 up.ry.mk 后只将链接插入草稿，点发送才会发到聊天室。")
            .setNegativeButton("取消",null).setPositiveButton("上传",new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d,int which) { upload(uri); }
            }).show();
    }

    private void upload(final android.net.Uri uri) {
        if (destroyed || running!=null || current==null) return;
        running=Task.UPLOAD;
        lock(true);
        note.setText("正在上传图片…");
        worker.execute(new Runnable() { public void run() {
            File tmp=null;
            String error="无法读取图片，请选择系统可解码且不超过 4 MiB 的图片";
            java.net.URI link=null;
            Transport upload=null;
            try {
                if ("file".equals(uri.getScheme())) {
                    String base=Environment.getExternalStorageDirectory().getCanonicalPath()+File.separator;
                    if (!new File(uri.getPath()).getCanonicalPath().startsWith(base)) throw new IOException();
                } else if (!"content".equals(uri.getScheme())) throw new IOException();
                tmp=File.createTempFile("upload",".part",getCacheDir());
                InputStream in=getContentResolver().openInputStream(uri);
                try {
                    OutputStream out=new FileOutputStream(tmp);
                    try { Media.copy(in,out); } finally { out.close(); }
                } finally { in.close(); }
                String mime=Pictures.bounds(tmp).outMimeType;
                if (mime==null || !mime.matches("image/(jpeg|png|gif|webp)")) throw new IOException();
                error="上传失败，请检查网络或手动粘贴 [img]链接[/img]";
                upload=new Transport(ReaderActivity.roots(WriteActivity.this),Media.UPLOAD,Proxy.NO_PROXY);
                uploadWire=upload;
                if (destroyed) return;
                main.postDelayed(uploadTimeout,60000);
                Transport.Reply r=upload.transfer(Media.UPLOAD,tmp,mime,null);
                if (r.code==401 || r.code==403) error="图床要求额外授权，可手动粘贴 [img]链接[/img]";
                else if (r.code>=200 && r.code<300) {
                    error="图床已响应，但未识别图片链接，请勿重复上传";
                    link=Media.result(new org.json.JSONObject(r.text()));
                } else error="图床返回 HTTP "+r.code+"，请稍后重试";
            } catch (Exception | OutOfMemoryError ignored) {
            } finally {
                main.removeCallbacks(uploadTimeout);
                uploadWire=null;
                if (tmp!=null) tmp.delete();
            }
            final String url=link==null ? null : link.toASCIIString();
            final String failure=error;
            main.post(new Runnable() { public void run() {
                if (destroyed) return;
                running=null;
                lock(false);
                if (url==null) { message(failure); return; }
                text.append("[img]"+url+"[/img]");
                message("已插入图片，尚未发送");
            }});
        }});
    }
    private volatile Transport uploadWire;
    private final Runnable uploadTimeout=new Runnable() {
        public void run() {
            Transport t=uploadWire;
            if (t!=null) t.cancel();
        }
    };

    private long postingUid;
    private void closeWire() {
        Transport t=wire;
        if (t!=null) t.cancel();
        wire=null;
    }
    @Override public void onBackPressed() {
        if (running==Task.SEND || running==Task.LOGIN) {
            Toast.makeText(this,"请求处理中，请稍候",Toast.LENGTH_SHORT).show();
        } else super.onBackPressed();
    }
    @Override protected void onDestroy() {
        if (current!=null && text!=null && text.length()>0) {
            draftUid=current.uid; draft=text.getText().toString();
        }
        if (logoutDialog!=null) logoutDialog.dismiss();
        destroyed=true; uploadTimeout.run(); main.removeCallbacksAndMessages(null); closeWire();
        worker.shutdownNow(); super.onDestroy();
    }
}
