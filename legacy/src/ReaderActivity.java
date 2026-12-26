package mk.ry.redollars.legacy;

import android.app.Activity;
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
    private TextView status, empty;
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
            if (!busy && !inHistory && atBottom()) fetch(false, false, true);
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
        if (foreground && auto.isChecked() && !busy) main.postDelayed(poll, 60000L);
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
        super.onCreate(state);
        compact = getResources().getDisplayMetrics().heightPixels < dp(400);
        LinearLayout page = box(true,LIGHT,0,0);
        LinearLayout bar = box(false,NAVY,compact ? 10 : 14,compact ? 0 : 10);
        bar.addView(label("Re:Dollars",compact ? 17 : 21,0xffffffff,true),fill());
        if (!compact) bar.addView(label("LEGACY",12,0xff8be6cd,true));
        page.addView(bar,-1,-2);
        LinearLayout info = box(false,LIGHT,10,compact ? 3 : 0);
        status = label("正在读取缓存…",12,0xff475b71,false);
        info.addView(status,fill());
        auto = new CheckBox(this);
        auto.setText("每分钟刷新");
        auto.setTextSize(12);
        auto.setTextColor(compact ? 0xffffffff : 0xff145487);
        auto.setMinHeight(dp(40));
        auto.setChecked(getPreferences(MODE_PRIVATE).getBoolean("auto",false));
        auto.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(CompoundButton v, boolean enabled) {
                getPreferences(MODE_PRIVATE).edit().putBoolean("auto",enabled).apply();
                schedule();
            }
        });
        (compact ? bar : info).addView(auto,-2,-2);
        page.addView(info,-1,-2);
        FrameLayout body = new FrameLayout(this);
        list = new ListView(this);
        list.setBackgroundColor(0xffffffff);
        list.setCacheColorHint(0xffffffff);
        list.setDivider(new android.graphics.drawable.ColorDrawable(0xffe3e9f1));
        list.setDividerHeight(1);
        list.setFadingEdgeLength(0);
        empty = label("正在载入公开消息…",15,0xff516476,false);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(16),0,dp(16),0);
        body.addView(list,-1,-1);
        body.addView(empty,-1,-1);
        list.setEmptyView(empty);
        list.setAdapter(adapter);
        page.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout controls = box(false,LIGHT,6,compact ? 4 : 6);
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
        earlier.setEnabled(!running && !rows.isEmpty() && !exhausted);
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
        rows = data;
        adapter.notifyDataSetChanged();
        if (!rows.isEmpty()) {
            if (older) list.setSelection(0);
            else list.setSelection(rows.size()-1);
        }
    }

    private void fetch(final boolean older, final boolean first, final boolean automatic) {
        if (busy || (older && rows.isEmpty())) return;
        buttons(true);
        final List<Feed> previous = rows;
        final long before = older ? rows.get(0).id : 0;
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
                        updated = older ? Feed.merge(previous,page,true) : db.read();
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
                            if ((automatic || first) && !rows.isEmpty() && !atBottom()) {
                                status.setText(cached ? "缓存已更新，点刷新查看" : "点刷新查看最新消息");
                            } else {
                                exhausted = end;
                                inHistory = older;
                                if (!end) display(result,older);
                                status.setText(end ? "已到最早消息" : (cached ? "公开消息  ·  " : "未存入缓存  ·  ") + rows.size() + " 条");
                            }
                            empty.setText("暂无公开消息");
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
        foreground = true;
        schedule();
    }

    @Override protected void onActivityResult(int request, int result, android.content.Intent data) {
        super.onActivityResult(request,result,data);
        if (request != 20) return;
        write.setText(WriteActivity.hasAccount(this) ? "发言" : "登录");
        if (result == RESULT_OK) {
            Toast.makeText(this,"已发送，消息同步可能有延迟",Toast.LENGTH_SHORT).show();
            main.postDelayed(new Runnable() {
                public void run() { if (!destroyed && foreground && !busy) fetch(false,false,false); }
            },1500L);
        }
    }

    @Override protected void onStop() {
        foreground = false;
        main.removeCallbacks(poll);
        main.removeCallbacks(closeIdle);
        if (!busy) release();
        super.onStop();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        release();
        main.removeCallbacksAndMessages(null);
        worker.shutdownNow();
        super.onDestroy();
    }

    private final class Rows extends BaseAdapter {
        public int getCount() { return rows.size(); }
        public Feed getItem(int position) { return rows.get(position); }
        public long getItemId(int position) { return getItem(position).id; }
        public boolean hasStableIds() { return true; }
        public View getView(int position, View reuse, ViewGroup parent) {
            LinearLayout item = (LinearLayout)reuse;
            if (item == null) {
                item = box(true,0xffffffff,compact ? 10 : 14,compact ? 6 : 10);
                LinearLayout title = box(false,0xffffffff,0,0);
                TextView name = label("",13,NAVY,true);
                name.setSingleLine(true);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                title.addView(name,fill());
                title.addView(label("",11,0xff63758a,false));
                item.addView(title,-1,-2);
                TextView content = label("",16,NAVY,false);
                content.setPadding(0,dp(compact ? 2 : 4),0,0);
                item.addView(content,-1,-2);
            }
            Feed row = getItem(position);
            LinearLayout title = (LinearLayout)item.getChildAt(0);
            TextView name = (TextView)title.getChildAt(0);
            name.setText(row.author);
            name.setTextColor(INK[row.author.hashCode() & 3]);
            ((TextView)title.getChildAt(1)).setText(time.format(new Date(row.seconds*1000L)));
            ((TextView)item.getChildAt(1)).setText(row.body);
            return item;
        }
    }
}
