package mk.ry.redollars.legacy;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.net.Uri;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.os.Handler;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/** API 10, software rendering, no WebView, no background polling. */
public final class ReaderActivity extends Activity {
    private static final int NAVY = 0xff16293b, LIGHT = 0xfff4f6f9;
    private static final int[] INK = {0xff145487,0xff116353,0xff764383,0xff925015};
    private final Handler main = new Handler();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final SimpleDateFormat time = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
    private final Rows adapter = new Rows();
    private List<Feed> rows = new ArrayList<Feed>();
    private TextView status, empty, presence, more;
    private LiveReader live;
    private boolean drainScheduled;
    private final Map<Long,Feed> edits=new LinkedHashMap<Long,Feed>();
    private boolean connected, syncNeeded, unread, missingLatest;
    private long online=-1, typing;
    private int attempts;
    private String typingName="";
    private List<Feed> pending=new ArrayList<Feed>();
    private final ExecutorService socketWorker=Executors.newSingleThreadExecutor();
    private List<Feed> window = new ArrayList<Feed>();
    private Pictures pictures;
    private int tapX=-1,tapY=-1;
    private SharedPreferences prefs, blocked;
    private String query="";
    private long revealed, reacting;
    private boolean dark;
    private int paper, ink, subtle, size;
    private static final int[] NIGHT={0xff97cfff,0xff94e7ce,0xffe2b4f4,0xffffc190};
    private CheckBox auto;
    private ListView list;
    private Button earlier, latest, write;
    private volatile boolean destroyed;
    private volatile Transport active;
    private boolean busy, exhausted, foreground, inHistory, compact;
    private final Runnable closeIdle = new Runnable() {
        public void run() { if (!busy) release(); }
    };
    private final Runnable slowLoad = new Runnable() {
        public void run() {
            if (busy && rows.isEmpty())
                empty.setText("正在安全连接聊天室…\n旧设备首次连接可能需要半分钟");
        }
    };

    private void release() {
        Transport t = active;
        active = null;
        if (t != null) t.cancel();
    }
    private final Runnable poll = new Runnable() {
        public void run() {
            if (!foreground || !auto.isChecked()) return;
            // Never push somebody out of history while they are reading it.
            if (!busy && !inHistory && query.length()==0 && revealed==0 && atBottom()) fetch(false, false, true);
            else schedule();
        }
    };

    private boolean atBottom() {
        int count = list.getChildCount();
        return rows.isEmpty() || (count > 0 && list.getLastVisiblePosition() == rows.size()-1 &&
            list.getChildAt(count-1).getBottom() <= list.getHeight() + dp(3));
    }

    private void schedule() {
        main.removeCallbacks(poll);
        if (foreground && !connected && auto.isChecked() && !busy) main.postDelayed(poll, 60000L);
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private LinearLayout box(boolean vertical, int color, int x, int y) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundColor(color);
        row.setPadding(dp(x), dp(y), dp(x), dp(y));
        return row;
    }
    private LinearLayout.LayoutParams fill() { return new LinearLayout.LayoutParams(0,-2,1); }

    @Override public void onCreate(Bundle state) {
        pictures=new Pictures(this);
        prefs=getSharedPreferences("appearance",0);
        blocked=getSharedPreferences("blocked",0);
        dark=prefs.getBoolean("dark",false);
        size=prefs.getInt("size",16);
        paper=dark ? 0xff15202b : 0xffffffff;
        ink=dark ? 0xffe6edf4 : NAVY;
        subtle=dark ? 0xffacc0d2 : 0xff52677e;
        if (dark) setTheme(android.R.style.Theme_NoTitleBar);
        super.onCreate(state);
        if (state!=null) reacting=state.getLong("reaction");
        compact = getResources().getDisplayMetrics().heightPixels < dp(400);
        LinearLayout page = box(true,dark ? 0xff101923 : LIGHT,0,0);
        LinearLayout bar = box(false,NAVY,compact ? 10 : 14,compact ? 0 : 10);
        bar.addView(label("Re:Dollars",compact ? 17 : 21,0xffffffff,true),fill());
        if (!compact) bar.addView(label("LEGACY",12,0xff8be6cd,true));

        LinearLayout info = box(false,dark ? 0xff101923 : LIGHT,10,compact ? 3 : 0);
        status = label("正在读取缓存…",12,subtle,false);
        info.addView(status,fill());
        auto = new CheckBox(this);
        auto.setText("每分钟刷新");
        auto.setTextSize(12);
        auto.setTextColor(dark ? 0xffffffff : 0xff145487);
        auto.setMinHeight(dp(40));
        auto.setChecked(getPreferences(MODE_PRIVATE).getBoolean("auto",false));
        auto.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton v, boolean enabled) {
                getPreferences(MODE_PRIVATE).edit().putBoolean("auto",enabled).apply();
                schedule();
            }
        });
        info.addView(auto,-2,-2);
        more=label("  更多…",15,0xffa3eddf,true);
        more.setGravity(Gravity.CENTER);
        more.setMinHeight(dp(compact ? 30 : 36));
        more.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { options(); }
        });
        bar.addView(more,-2,-2);
        page.addView(bar,-1,-2);
        page.addView(info,-1,-2);
        presence=label("",12,dark ? 0xff9de5d6 : 0xff126f68,true);
        presence.setSingleLine(true);
        presence.setEllipsize(android.text.TextUtils.TruncateAt.END);
        presence.setPadding(dp(10),0,dp(6),dp(3));
        presence.setVisibility(View.GONE);
        presence.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (missingLatest) { query=""; fetch(false,false,false); }
                else if (!connected) { stopLive(); connectLive(); }
                else openNotices();
            }
        });
        page.addView(presence,-1,-2);
        FrameLayout body = new FrameLayout(this);
        list = new ListView(this);
        list.setBackgroundColor(paper);
        list.setCacheColorHint(paper);
        list.setDivider(new android.graphics.drawable.ColorDrawable(dark ? 0xff30404f : 0xffe3e9f1));
        list.setDividerHeight(1);
        list.setFadingEdgeLength(0);
        empty = label("正在载入公开消息…",15,subtle,false);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(16),0,dp(16),0);
        body.addView(list,-1,-1);
        body.addView(empty,-1,-1);
        list.setEmptyView(empty);
        list.setRecyclerListener(new AbsListView.RecyclerListener() {
            public void onMovedToScrapHeap(View v) {
                if (!(v instanceof LinearLayout)) return;
                LinearLayout row=(LinearLayout)v;
                pictures.reset(row.getChildAt(1));
                releasePictures((LinearLayout)row.getChildAt(0),(LinearLayout)row.getChildAt(2));
            }
        });
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int i, long id) {
                Feed f=rows.get(i);
                if (v.isInTouchMode() && tapX>=0 && pictures.previewInline(
                        (TextView)((ViewGroup)v).getChildAt(1),tapX,tapY,f.masked())) return;
                if (f.masked() || (!prefs.getBoolean("images",false) && f.visual)) {
                    revealed=revealed==id ? 0 : id;
                    adapter.notifyDataSetChanged();
                }
                else if (f.markup==null && (f.body.contains(Feed.HIDDEN) ||
                    f.body.contains("［媒体］") || Media.hasVisual(f.body))) reload(f.id);
                else actions(f);
            }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> p, View v, int i, long id) {
                actions(rows.get(i)); return true;
            }
        });
        page.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout controls = box(false,dark ? 0xff101923 : LIGHT,6,compact ? 4 : 6);
        earlier = action("更早消息",true);
        latest = action("刷新最新",false);
        controls.addView(earlier,fill());
        controls.addView(new View(this),dp(6),1);
        controls.addView(latest,fill());
        controls.addView(new View(this),dp(6),1);
        write = action("登录",false);
        write.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivityForResult(new android.content.Intent(ReaderActivity.this,WriteActivity.class),20);
            }
        });
        controls.addView(write,fill());
        page.addView(controls,-1,-2);
        setContentView(page);
        fetch(false,true,false);
    }

    private Button action(String title, final boolean older) {
        Button b = new Button(this);
        b.setText(title);
        b.setTextSize(compact ? 14 : 15);
        b.setPadding(dp(2),0,dp(2),0);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(older ? NAVY : 0xffffffff);
        StateListDrawable colors = new StateListDrawable();
        colors.addState(new int[]{-android.R.attr.state_enabled}, tile(older ? 0xffe6ecf1 : 0xff728293));
        colors.addState(new int[]{android.R.attr.state_pressed}, tile(older ? 0xffb4c6d6 : 0xff0e394f));
        colors.addState(new int[]{android.R.attr.state_focused}, tile(older ? 0xffb7dceb : 0xff14788c));
        colors.addState(new int[]{}, tile(older ? 0xffdfe9f1 : NAVY));
        b.setBackgroundDrawable(colors);
        b.setMinHeight(dp(44));
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { fetch(older,false,false); }
        });
        return b;
    }

    private GradientDrawable tile(int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(5));
        return shape;
    }

    private void buttons(boolean running) {
        busy = running;
        main.removeCallbacks(closeIdle);
        main.removeCallbacks(slowLoad);
        if (!running && active != null) {
            if (foreground) main.postDelayed(closeIdle, 25000L);
            else release();
        }
        if (!running) drainSoon();
        earlier.setEnabled(!running && !window.isEmpty() && !exhausted && query.length()==0);
        latest.setEnabled(!running);
        schedule();
    }

    static byte[] roots(Activity activity) throws IOException {
        InputStream in = activity.getAssets().open("roots.bin");
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) >= 0) out.write(chunk,0,n);
            return out.toByteArray();
        } finally { in.close(); }
    }

    private void display(List<Feed> data, boolean older) {
        window = patched(data,edits);
        revealed=0;
        filter();
        if (!rows.isEmpty()) {
            if (older) list.setSelection(0);
            else list.setSelection(rows.size()-1);
        }
    }

    private void fetch(final boolean older, final boolean first, final boolean automatic) {
        if (busy || (older && window.isEmpty())) return;
        buttons(true);
        final List<Feed> previous = window;
        final long before = older ? window.get(0).id : 0;
        status.setText(older ? "正在读取更早消息…" : "正在连接聊天室…");
        if (rows.isEmpty()) {
            empty.setText("正在载入公开消息…");
            main.postDelayed(slowLoad,5000L);
        }
        worker.execute(new Runnable() {
            public void run() {
                Cache db = new Cache(getApplicationContext());
                try {
                    if (first) {
                        final List<Feed> cache = db.readIfAvailable();
                        if (!cache.isEmpty()) main.post(new Runnable() {
                            public void run() {
                                if (destroyed) return;
                                display(cache,false);
                                status.setText("已显示缓存，正在更新…");
                            }
                        });
                    }
                    if (active == null) active = new Transport(roots(ReaderActivity.this));
                    final Transport transport = active;
                    if (destroyed) return;
                    Runnable stop = new Runnable() { public void run() { transport.cancel(); } };
                    main.postDelayed(stop,30000);
                    List<Feed> page;
                    try { page = Feed.parse(transport.load(before)); }
                    finally { main.removeCallbacks(stop); }
                    if (destroyed) return;
                    final boolean end = older && page.isEmpty();
                    List<Feed> updated;
                    boolean stored;
                    try {
                        db.update(page, !older);
                        updated = older ? Feed.merge(previous,page,true) : Feed.hydrate(db.read(),previous,page);
                        stored = true;
                    } catch (android.database.SQLException unavailable) {
                        // An old phone may have enough RAM to read without any free storage.
                        updated = older ? Feed.merge(previous,page,true) : page;
                        stored = false;
                    }
                    final List<Feed> result = updated;
                    final boolean cached = stored;
                    main.post(new Runnable() {
                        public void run() {
                            if (destroyed) return;
                            if ((automatic || first) && !rows.isEmpty() && (!atBottom() || revealed!=0 || query.length()>0)) {
                                status.setText(cached ? "缓存已更新，点刷新查看" : "点刷新查看最新消息");
                            } else {
                                exhausted = end;
                                inHistory = older;
                                if (!older) { missingLatest=false; showLive(); }
                                if (!end) display(result,older);
                                status.setText(end ? "已到最早消息" : (cached ? "公开消息  ·  " : "未存入缓存  ·  ") + rows.size() + " 条");
                            }
                            if (window.isEmpty()) empty.setText("暂无公开消息");
                            buttons(false);
                        }
                    });
                } catch (Exception error) {
                    failure(error);
                } catch (LinkageError incompatible) {
                    failure(incompatible);
                } finally {
                    db.close();
                }
            }
        });
    }

    private void failure(Throwable error) {
        String type = error.getClass().getSimpleName();
        final String detail;
        if (error instanceof LinkageError) detail = "系统组件不兼容";
        else if (error instanceof java.net.SocketTimeoutException ||
                 error instanceof InterruptedIOException) detail = "连接超时";
        else if (type.startsWith("Tls")) detail = "安全连接失败，请检查日期";
        else if (error instanceof android.database.SQLException) detail = "缓存不可用";
        else if (error instanceof org.json.JSONException) detail = "消息格式异常";
        else detail = "请检查网络";
        main.post(new Runnable() {
            public void run() {
                if (destroyed) return;
                release();
                status.setText("未更新  ·  " + (rows.isEmpty() ? detail : "缓存 " + rows.size() + " 条"));
                empty.setText("暂无缓存\n请检查网络和系统日期，再点「刷新最新」");
                buttons(false);
            }
        });
    }

    @Override protected void onStart() {
        super.onStart();

        write.setText(WriteActivity.hasAccount(this) ? "发言" : "登录");
        if (WriteActivity.signedIn()==null) { unread=false; more.setText("  更多…"); }
        foreground = true;
        if (prefs.getBoolean("images",false)) adapter.notifyDataSetChanged();
        connectLive();
        schedule();
    }

    @Override protected void onActivityResult(int request, int result, android.content.Intent data) {
        super.onActivityResult(request,result,data);
        if (request==22) {
            if (result==RESULT_OK && WriteActivity.signedIn()!=null) openNotices();
            return;
        }
        if (request==21 && result==RESULT_OK && reacting>0) { chooseReaction(reacting); return; }
        if (request != 20) return;
        write.setText(WriteActivity.hasAccount(this) ? "发言" : "登录");
        if (result == RESULT_OK) {
            Toast.makeText(this,"已发送，消息同步可能有延迟",Toast.LENGTH_SHORT).show();
            main.postDelayed(new Runnable() {
                public void run() { if (!destroyed && foreground && !busy) fetch(false,false,false); }
            },1500L);
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putLong("reaction",reacting);
    }

    @Override protected void onStop() {
        conceal();
        foreground = false;
        stopLive();
        main.removeCallbacks(poll);
        main.removeCallbacks(closeIdle);
        if (!busy) release();
        pictures.stop();
        super.onStop();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        stopLive();
        socketWorker.shutdownNow();
        release();
        main.removeCallbacksAndMessages(null);
        worker.shutdownNow();
        pictures.close();
        super.onDestroy();
    }

    private final Runnable reconnect=new Runnable() {
        public void run() { connectLive(); }
    };
    private final Runnable expireTyping=new Runnable() {
        public void run() { typing=0; typingName=""; showLive(); }
    };
    private void showLive() {
        boolean enabled=prefs.getBoolean("live",false);
        presence.setVisibility(enabled ? View.VISIBLE : View.GONE);
        if (!enabled) return;
        String label=connected ? (online>=0 ? online+" 人在线" : "实时已连接") :
            live!=null ? "正在连接实时消息…" : "实时连接中断 · 点按重连";
        if (missingLatest) label+=" · 有新消息，点按查看";
        else if (typing!=0) label+=" · "+typingName+" 正在输入…";
        presence.setText(label);
    }
    private void connectLive() {
        if (!foreground || destroyed || live!=null || !prefs.getBoolean("live",false)) return;
        main.removeCallbacks(reconnect);
        live=new LiveReader(this,main,WriteActivity.signedIn());
        socketWorker.execute(live);
        showLive();
    }
    private void stopLive() {
        main.removeCallbacks(reconnect);
        main.removeCallbacks(expireTyping);
        main.removeCallbacks(drain); drainScheduled=false;
        if (live!=null) live.stop();
        live=null; connected=false; online=-1; typing=0;
        pending.clear(); syncNeeded=false;
        showLive();
    }
    void liveEvent(LiveReader source,String type,long id,String name,List<Feed> batch) {
        if (!foreground || destroyed || source!=live) return;
        if ("open".equals(type)) {
            connected=true; syncNeeded=true;
            schedule(); drainSoon();
        } else if ("unsupported".equals(type)) {
            prefs.edit().putBoolean("live",false).apply();
            stopLive(); schedule(); toast("系统不支持实时连接，可手动刷新");
        } else if ("closed".equals(type)) {
            stopLive(); schedule();
            main.postDelayed(reconnect,Math.min(60000L,2000L<<Math.min(5,attempts++)));
        } else if ("online_count_update".equals(type)) {
            online=id;
        } else if ("typing_start".equals(type) && !blocked.contains(String.valueOf(id))) {
            typing=id; typingName=name;
            main.removeCallbacks(expireTyping); main.postDelayed(expireTyping,6000L);
        } else if ("typing_stop".equals(type) && typing==id) {
            main.removeCallbacks(expireTyping); typing=0;
        } else if ("notification".equals(type) && !blocked.contains(String.valueOf(id))) {
            unread=true; more.setText("  更多 ●");
        } else if ("new_messages".equals(type)) {
            if (pending.size()+batch.size()>Feed.MAX) syncNeeded=true;
            pending=Feed.merge(pending,batch,false);
            drainSoon();
        } else if ("message_delete".equals(type) || "message_edit".equals(type)) {
            Feed found=null;
            for (Feed f:window) if (f.id==id) found=f;
            for (Feed f:pending) if (f.id==id) found=f;
            Feed change=batch!=null ? batch.get(0) : new Feed(id,found==null ? 0 : found.seconds,
                found==null ? "" : found.author,"［消息已删除］",found==null ? 0 : found.uid,0,null,"");
            if (edits.size()>=Feed.MAX) edits.remove(edits.keySet().iterator().next());
            edits.put(id,change);
            if (found!=null) {
                if (revealed==id) conceal();
                window=patched(window,edits);
                filter();
            }
            drainSoon();
        }
        showLive();
    }

    // Edits must not append an old message to the current history page.
    static List<Feed> patched(List<Feed> input, Map<Long,Feed> changes) {
        if (changes.isEmpty()) return input;
        List<Feed> result=new ArrayList<Feed>(input.size());
        for (Feed f:input) {
            Feed patch=changes.get(f.id);
            if (patch==null) result.add(f);
            else if (patch.seconds==0 && patch.author.length()==0)
                result.add(new Feed(f.id,f.seconds,f.author,patch.body,f.uid,0,null,""));
            else result.add(patch);
        }
        return result;
    }

    private void drainSoon() {
        if (foreground && connected && !busy && !drainScheduled && (syncNeeded || !pending.isEmpty() || !edits.isEmpty())) {
            drainScheduled=true;
            main.postDelayed(drain,180);
        }
    }
    private final Runnable drain=new Runnable() {
        public void run() {
            drainScheduled=false;
            if (!foreground || busy || !connected || (!syncNeeded && pending.isEmpty() && edits.isEmpty())) return;
            final LiveReader source=live;
            final boolean sync=syncNeeded;
            final List<Feed> delta=pending;
            final Map<Long,Feed> patches=new HashMap<Long,Feed>(edits);
            edits.clear();
            final List<Feed> previous=window;
            syncNeeded=false; pending=new ArrayList<Feed>();
            buttons(true);
            worker.execute(new Runnable() {
                public void run() {
                    Cache db=new Cache(getApplicationContext());
                    try {
                        List<Feed> base;
                        try { base=db.read(); }
                        catch (android.database.SQLException unavailable) { base=previous; }
                        long cursor=base.isEmpty() ? 0 : base.get(base.size()-1).id;
                        List<Feed> arrived=delta;
                        boolean reset=false;
                        if (sync) {
                            if (active==null) active=new Transport(roots(ReaderActivity.this));
                            final Transport t=active;
                            Runnable timeout=new Runnable() { public void run(){ t.cancel(); } };
                            main.postDelayed(timeout,45000L);
                            try {
                                List<Feed> gap=new ArrayList<Feed>();
                                reset=t.catchUp(cursor,gap);
                                arrived=reset ? gap : Feed.merge(gap,delta,false);
                            }
                            finally { main.removeCallbacks(timeout); }
                        }
                        final boolean changes=!arrived.isEmpty();
                        List<Feed> data;
                        try {
                            if (changes) db.update(arrived,reset);
                            data=patched(Feed.hydrate(db.read(),previous,arrived),patches);
                            if (!patches.isEmpty()) {
                                List<Feed> changedRows=new ArrayList<Feed>();
                                for (Feed f:data) if (patches.containsKey(f.id)) changedRows.add(f);
                                db.update(changedRows,false);
                            }
                        } catch (android.database.SQLException unavailable) {
                            data=patched(reset ? arrived : Feed.merge(previous,arrived,false),patches);
                        }
                        final List<Feed> result=data;
                        main.post(new Runnable() {
                            public void run() {
                                if (destroyed) return;
                                if (live==source && foreground) {
                                    attempts=0;
                                    if (!inHistory && query.length()==0 && revealed==0 && atBottom()) {
                                        if (changes || missingLatest || window.isEmpty() ||
                                            (!result.isEmpty() && result.get(result.size()-1).id>window.get(window.size()-1).id))
                                            display(patched(result,edits),false);
                                        missingLatest=false;
                                        status.setText("公开消息  ·  "+rows.size()+" 条");
                                    } else if (changes) missingLatest=true;
                                    if (!patches.isEmpty()) { window=patched(patched(window,patches),edits); filter(); }
                                    showLive();
                                }
                                buttons(false);
                            }
                        });
                    } catch (Exception lost) {
                        release();
                        main.post(new Runnable() {
                            public void run() {
                                if (destroyed) return;
                                if (source==live) {
                                    stopLive();
                                    main.postDelayed(reconnect,Math.min(60000L,2000L<<Math.min(5,attempts++)));
                                }
                                buttons(false);
                            }
                        });
                    } finally { db.close(); }
                }
            });
        }
    };

    private void openNotices() {
        if (busy) { toast("正在同步，请稍后查看"); return; }
        final Site.Session who=WriteActivity.signedIn();
        if (who==null) {
            startActivityForResult(new Intent(this,WriteActivity.class).putExtra("verifyOnly",true),22);
            return;
        }
        buttons(true);
        status.setText("正在读取通知…");
        worker.execute(new Runnable() {
            public void run() {
                try {
                    if (active==null) active=new Transport(roots(ReaderActivity.this));
                    final Transport t=active;
                    Runnable stop=new Runnable(){ public void run(){ t.cancel(); } };
                    main.postDelayed(stop,30000L);
                    final List<Notice> notices;
                    try { notices=Notice.parse(t.notices(who.uid)); }
                    finally { main.removeCallbacks(stop); }
                    main.post(new Runnable() {
                        public void run() {
                            if (destroyed) return;
                            buttons(false);
                            if (!foreground || WriteActivity.signedIn()!=who) return;
                            final List<Notice> shown=new ArrayList<Notice>();
                            List<String> labels=new ArrayList<String>();
                            for (Notice n:notices) if (!blocked.contains(String.valueOf(n.uid))) {
                                shown.add(n); labels.add(n.label);
                            }
                            unread=!shown.isEmpty();
                            more.setText(unread ? "  更多 ●" : "  更多…");
                            status.setText("未读通知 · "+shown.size());
                            if (shown.isEmpty()) { toast("没有未读通知"); return; }
                            new AlertDialog.Builder(ReaderActivity.this).setTitle("未读通知 · 点按标记已读")
                                .setItems(labels.toArray(new String[0]),new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface d,int index) {
                                        final Notice selected=shown.get(index);
                                        boolean found=false;
                                        for (int i=0;i<rows.size();i++) if (rows.get(i).id==selected.message) {
                                            list.setSelection(i); found=true; break;
                                        }
                                        if (!found) toast("原消息不在当前列表");
                                        markRead(who,selected.id,shown.size()-1);
                                    }
                                }).show();
                        }
                    });
                } catch (Exception error) { failure(error); }
                catch (LinkageError error) { failure(error); }
            }
        });
    }

    private void markRead(final Site.Session who,final long id,final int left) {
        if (who!=WriteActivity.signedIn() || busy) { toast("未标记，请稍后重试"); return; }
        buttons(true);
        worker.execute(new Runnable(){
            public void run(){
                boolean success=false;
                try {
                    if (active==null) active=new Transport(roots(ReaderActivity.this));
                    active.readNotice(who.uid,id);
                    success=true;
                } catch (Exception unavailable) { release(); }
                final boolean ok=success;
                main.post(new Runnable(){
                    public void run(){
                        if (destroyed) return;
                        buttons(false);
                        if (who!=WriteActivity.signedIn()) return;
                        if (ok) {
                            unread=left>0;
                            more.setText(unread ? "  更多 ●" : "  更多…");
                        }
                        status.setText(ok ? "未读通知 · "+left : "未能确认已读状态");
                    }
                });
            }
        });
    }

    private void toast(String value) { Toast.makeText(this,value,Toast.LENGTH_SHORT).show(); }
    private void conceal() {
        if (revealed!=0) { revealed=0; adapter.notifyDataSetChanged(); }
    }
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getAction()==MotionEvent.ACTION_DOWN) {
            tapX=(int)e.getRawX();
            tapY=(int)e.getRawY();
        }
        if (revealed!=0 && e.getAction()==MotionEvent.ACTION_DOWN) {
            int[] xy=new int[2];
            list.getLocationOnScreen(xy);
            int i=list.pointToPosition((int)e.getRawX()-xy[0],(int)e.getRawY()-xy[1]);
            if (i<0 || i>=rows.size() || rows.get(i).id!=revealed) conceal();
        }
        return super.dispatchTouchEvent(e);
    }
    @Override public void onBackPressed() {
        if (revealed!=0) conceal();
        else if (query.length()>0) search("");
        else super.onBackPressed();
    }
    private void filter() {
        rows=new ArrayList<Feed>();
        for (Feed f:window)
            if (!blocked.contains(String.valueOf(f.uid)) && f.matches(query)) rows.add(f);
        adapter.notifyDataSetChanged();
        if (rows.isEmpty() && !window.isEmpty()) empty.setText(query.length()>0 ? "没有匹配的消息" : "当前消息均已屏蔽");
        earlier.setEnabled(!busy && !window.isEmpty() && !exhausted && query.length()==0);
    }
    private void search(String value) {
        query=value.trim().toLowerCase(Locale.US);
        conceal();
        filter();
        status.setText(query.length()==0 ? "公开消息  ·  "+rows.size()+" 条" : "搜索 "+rows.size()+" 条 · 返回退出");
        if (!rows.isEmpty()) list.setSelection(rows.size()-1);
    }
    private void options() {
        new AlertDialog.Builder(this).setTitle("阅读设置").setItems(new String[]{
            "搜索当前 "+window.size()+" 条消息","清除搜索","消息字号 · "+size,
            dark ? "切换浅色" : "切换深色","管理屏蔽 · "+blocked.getAll().size(),
            prefs.getBoolean("live",false) ? "关闭前台实时消息" : "开启前台实时消息",
            unread ? "通知 · 有新消息" : "通知 · 提及与回复",
            WriteActivity.compatibilityWindow(this) ? "登录花屏兼容 · 已开启" : "登录花屏兼容 · 已关闭",
            prefs.getBoolean("images",false) ? "关闭图片 · 恢复纯文字" : "加载头像、表情和图片"
        },new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d,int i) {
                if (i==0) {
                    final EditText box=new EditText(ReaderActivity.this);
                    box.setSingleLine(true); box.setHint("昵称、文字或 #消息编号"); box.setText(query);
                    new AlertDialog.Builder(ReaderActivity.this).setTitle("搜索当前消息").setView(box)
                        .setPositiveButton("搜索",new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d,int i) { search(box.getText().toString()); }
                        }).setNegativeButton("取消",null).show();
                } else if (i==1) search("");
                else if (i==2) {
                    new AlertDialog.Builder(ReaderActivity.this).setTitle("消息字号")
                        .setItems(new String[]{"小 · 14","标准 · 16","大 · 18","特大 · 22"},new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d,int i) {
                                size=new int[]{14,16,18,22}[i];
                                prefs.edit().putInt("size",size).apply();
                                adapter.notifyDataSetChanged();
                            }
                        }).show();
                } else if (i==3) {
                    prefs.edit().putBoolean("dark",!dark).apply();
                    finish(); startActivity(new Intent(ReaderActivity.this,ReaderActivity.class));
                } else if (i==4) unblock();
                else if (i==5) {
                    boolean enable=!prefs.getBoolean("live",false);
                    prefs.edit().putBoolean("live",enable).apply();
                    if (enable) connectLive(); else stopLive();
                    schedule();
                } else if (i==6) openNotices();
                else if (i==8) {
                    pictures.stop();
                    prefs.edit().putBoolean("images",!prefs.getBoolean("images",false)).apply();
                    adapter.notifyDataSetChanged();
                }
                else {
                    final boolean enable=!WriteActivity.compatibilityWindow(ReaderActivity.this);
                    new AlertDialog.Builder(ReaderActivity.this)
                        .setTitle("登录花屏兼容")
                        .setMessage(enable ? "兼容模式会关闭登录和发言窗口的防截屏保护。请勿在投屏或录屏时输入密码。"
                            : "关闭后恢复防截屏保护。若登录时再次花屏，可返回此处重新开启。")
                        .setNegativeButton("取消",null)
                        .setPositiveButton(enable ? "开启" : "关闭",new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d,int which) {
                                prefs.edit().putBoolean("login_compat",enable).apply();
                                toast("下次打开登录或发言页生效");
                            }
                        }).show();
                }
            }
        }).show();
    }
    private void unblock() {
        final String[] ids=blocked.getAll().keySet().toArray(new String[0]);
        if (ids.length==0) { toast("长按消息可屏蔽用户"); return; }
        String[] labels=new String[ids.length];
        for(int i=0;i<ids.length;i++) labels[i]=blocked.getString(ids[i],"")+" #"+ids[i];
        new AlertDialog.Builder(this).setTitle("点按解除屏蔽").setItems(labels,new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int i) {
                blocked.edit().remove(ids[i]).apply(); filter();
            }
        }).show();
    }
    // A masked v1 row has no recoverable source on disk. Re-read its page in
    // place and keep the row concealed until a second explicit tap.
    private void reload(final long id) {
        if (busy || id==Long.MAX_VALUE) { toast("请稍后重试"); return; }
        buttons(true);
        status.setText("正在重新加载原消息…");
        worker.execute(new Runnable() {
            public void run() {
                try {
                    if (active==null) active=new Transport(roots(ReaderActivity.this));
                    final Transport t=active;
                    if (destroyed) return;
                    Runnable stop=new Runnable() { public void run(){ t.cancel(); } };
                    main.postDelayed(stop,30000L);
                    List<Feed> page;
                    try { page=Feed.parse(t.load(id+1)); }
                    finally { main.removeCallbacks(stop); }
                    Feed found=null;
                    for (Feed f:page) if(f.id==id) found=f;
                    final Feed updated=found;
                    if (updated!=null) {
                        Cache cache=new Cache(getApplicationContext());
                        try { cache.update(Collections.singletonList(updated),false); }
                        catch (android.database.SQLException ignored) { /* Memory-only is fine. */ }
                        finally { cache.close(); }
                    }
                    main.post(new Runnable() {
                        public void run() {
                            if (destroyed) return;
                            if (updated==null) status.setText("找不到该消息");
                            else {
                                window=Feed.merge(window,Collections.singletonList(updated),false);
                                if (!updated.masked() && updated.visual && !prefs.getBoolean("images",false))
                                    revealed=updated.id;
                                filter();
                                status.setText(updated.masked() ? "已加载，点按展开" :
                                    updated.body.contains(Feed.HIDDEN) ? "无法展开过长或异常的遮罩" : "消息已更新");
                            }
                            buttons(false);
                        }
                    });
                } catch (Exception e) { failure(e); }
                catch (LinkageError e) { failure(e); }
            }
        });
    }
    private void actions(final Feed f) {
        final List<String> links=Markup.links(f.visibleMarkup(false));
        List<String> labels=new ArrayList<String>(Arrays.asList("引用回复","@ 提及","复制可见文字","回应 / 取消回应"));
        if (f.reply>0) labels.add("定位引用 #"+f.reply);
        if (f.uid>0) labels.add("屏蔽此用户");
        else labels.add("重新获取用户信息");
        for(String link:links) labels.add("打开 "+link);
        new AlertDialog.Builder(this).setTitle(f.author+" · #"+f.id).setItems(labels.toArray(new String[0]),
            new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d,int i) {
                    if (i<2) {
                        startActivityForResult(new Intent(ReaderActivity.this,WriteActivity.class)
                            .putExtra("prefix",i==0 ? f.quote() : f.mention()),20); return;
                    }
                    if (i==2) {
                        ((android.text.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setText(f.body);
                        toast("已复制，遮罩内容不复制"); return;
                    }
                    if (i==3) {
                        reacting=f.id;
                        if (WriteActivity.signedIn()!=null) chooseReaction(f.id);
                        else startActivityForResult(new Intent(ReaderActivity.this,WriteActivity.class)
                            .putExtra("verifyOnly",true),21);
                        return;
                    }
                    i-=4;
                    if (f.reply>0 && i--==0) {
                        for(int j=0;j<rows.size();j++) if(rows.get(j).id==f.reply) { list.setSelection(j); return; }
                        toast("原消息不在当前列表"); return;
                    }
                    if (i--==0) {
                        if (f.uid<=0) { reload(f.id); return; }
                        blocked.edit().putString(String.valueOf(f.uid),f.author).apply();
                        conceal(); filter(); toast("已屏蔽，可在更多中恢复"); return;
                    }
                    try { startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(links.get(i)))); }
                    catch (RuntimeException e) { toast("无法打开此链接"); }
                }
            }).show();
    }
    private void chooseReaction(final long id) {
        final String[] emoji={"👍","❤️","😂","😮","😢","(bgm67)"};
        new AlertDialog.Builder(this).setTitle("再次选择同一回应可取消").setItems(
            new String[]{"赞","喜欢","大笑","惊讶","难过","(bgm67)"},new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int i) { react(id,emoji[i]); }
            }).show();
    }
    private void react(final long id,final String emoji) {
        final Site.Session who=WriteActivity.signedIn();
        if (who==null || busy) { toast("请稍后再试"); return; }
        buttons(true);
        status.setText("正在提交回应…");
        worker.execute(new Runnable() {
            public void run() {
                boolean success=false;
                try {
                    if (active==null) active=new Transport(roots(ReaderActivity.this));
                    final Transport t=active;
                    Runnable stop=new Runnable() { public void run(){ t.cancel(); } };
                    main.postDelayed(stop,30000L);
                    try { if (!destroyed) success=t.react(id,who.uid,who.name,emoji); }
                    finally { main.removeCallbacks(stop); }
                } catch (Exception uncertain) { release(); }
                final boolean ok=success;
                main.post(new Runnable() {
                    public void run() {
                        if (destroyed) return;
                        buttons(false);
                        status.setText(ok ? "回应已更新" : "回应未确认，请刷新核对");
                        if (ok && foreground && !inHistory && query.length()==0 && atBottom()) fetch(false,false,true);
                    }
                });
            }
        });
    }

    private void releasePictures(LinearLayout title,LinearLayout strip) {
        for (int i=0;i<strip.getChildCount();i++) {
            ViewGroup line=(ViewGroup)strip.getChildAt(i);
            for (int j=0;j<line.getChildCount();j++) pictures.reset(line.getChildAt(j));
        }
        strip.removeAllViews();
        if (title.getChildCount()>2) {
            pictures.reset(title.getChildAt(2));
            title.removeViewAt(2);
        }
    }

    private final class Rows extends BaseAdapter {
        public int getCount() { return rows.size(); }
        public Feed getItem(int position) { return rows.get(position); }
        public long getItemId(int position) { return getItem(position).id; }
        public boolean hasStableIds() { return true; }
        public View getView(int position, View reuse, ViewGroup parent) {
            LinearLayout item = (LinearLayout)reuse;
            if (item == null) {
                item = box(true,paper,compact ? 10 : 14,compact ? 6 : 10);
                LinearLayout title = box(false,paper,0,0);
                TextView name = label("",13,NAVY,true);
                name.setSingleLine(true);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                title.addView(name,fill());
                title.addView(label("",11,subtle,false));
                item.addView(title,-1,-2);
                TextView content = label("",16,NAVY,false);
                content.setPadding(0,dp(compact ? 2 : 4),0,0);
                item.addView(content,-1,-2);
                item.addView(box(true,paper,0,0),-1,-2);
            }
            Feed row = getItem(position);
            LinearLayout title = (LinearLayout)item.getChildAt(0);
            TextView name = (TextView)title.getChildAt(0);
            name.setText(row.author);
            name.setTextColor((dark ? NIGHT : INK)[row.author.hashCode() & 3]);
            ((TextView)title.getChildAt(1)).setText(time.format(new Date(row.seconds*1000L)));
            TextView content=(TextView)item.getChildAt(1);
            content.setTextColor(ink);
            content.setTextSize(size);
            boolean automatic=prefs.getBoolean("images",false);
            boolean display=(automatic || row.id==revealed) && foreground;
            Markup.Result rendered=Markup.render(row,row.id==revealed,display,content.getTextSize());
            pictures.bindText(content,rendered,row.masked());
            content.setVisibility(content.length()==0 ? View.GONE : View.VISIBLE);
            LinearLayout strip=(LinearLayout)item.getChildAt(2);
            releasePictures(title,strip);
            if (display && foreground) {
                if (automatic && row.avatar!=null) {
                    ImageView avatar=new ImageView(ReaderActivity.this);
                    title.addView(avatar,dp(26),dp(26));
                    pictures.bind(avatar,row.avatar,false);
                }
                LinearLayout line=null;
                int width=getResources().getDisplayMetrics().widthPixels-dp(32);
                int count=rendered.photos.size();
                int columns=Math.max(1,Math.min(3,width/dp(64)));
                int edge=count==1 ? Math.min(dp(112),width) : Math.min(dp(76),width/columns);
                if (count==4 && columns>2) columns=2;
                for (int i=0;i<count;i++) {
                    if (i%columns==0) {
                        line=box(false,paper,0,0);
                        strip.addView(line,-1,-2);
                    }
                    ImageView v=new ImageView(ReaderActivity.this);
                    v.setPadding(dp(2),dp(2),dp(2),dp(2));
                    line.addView(v,edge,edge);
                    pictures.bind(v,rendered.photos.get(i),row.masked());
                }
            }
            return item;
        }
    }
}
