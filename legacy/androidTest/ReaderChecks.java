package mk.ry.redollars.legacy.tests;

import android.app.*;
import android.content.Intent;
import android.os.*;
import android.view.*;
import android.widget.*;

/** Real API 10 views and SQLite. Never return page contents or account names. */
public final class ReaderChecks extends Instrumentation {
    private String mode;
    private Activity screen;
    private ListView list;
    private Button previous, latest;
    private CheckBox auto;
    private long startMs;
    private String status;
    private int size;
    private long oldest;
    private long newest;

    public void onCreate(Bundle args) {
        mode = args.getString("mode");
        start();
    }

    private void visit(View v) {
        if (v instanceof CheckBox) {
            auto = (CheckBox)v;
        } else if (v instanceof Button) {
            String label = ((Button)v).getText().toString();
            if (label.equals("更早消息")) previous = (Button)v;
            if (label.equals("刷新最新")) latest = (Button)v;
        } else if (v instanceof ListView) {
            list = (ListView)v;
            size = list.getCount();
            oldest = size > 0 ? list.getItemIdAtPosition(0) : -1L;
            newest = size > 0 ? list.getItemIdAtPosition(size-1) : -1L;
            for (int i=1; i<size; i++) {
                if (list.getItemIdAtPosition(i) <= list.getItemIdAtPosition(i-1))
                    throw new AssertionError("Order or duplicate");
            }
        } else if (v instanceof TextView) {
            String text = ((TextView)v).getText().toString();
            if (text.startsWith("公开消息") || text.startsWith("未更新") ||
                    text.startsWith("已到最早") || text.startsWith("已显示缓存") ||
                    text.startsWith("缓存已更新")) status = text;
        } else if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for (int i=0; i<group.getChildCount(); i++) visit(group.getChildAt(i));
        }
    }

    private void waitForPage() {
        long end = SystemClock.elapsedRealtime() + 50000;
        final boolean[] ready = {false};
        while (SystemClock.elapsedRealtime() < end) {
            runOnMainSync(new Runnable() {
                public void run() {
                    status = "";
                    visit(screen.getWindow().getDecorView());
                    ready[0] = latest != null && latest.isEnabled();
                }
            });
            if (ready[0]) return;
            SystemClock.sleep(150);
        }
        throw new AssertionError("Timed out");
    }

    private void report(String step) {
        Bundle b = new Bundle();
        b.putString("step", step);
        b.putString("status", status);
        b.putInt("rows", size);
        b.putLong("elapsedMs", SystemClock.elapsedRealtime()-startMs);
        b.putLong("maxHeapMiB", Runtime.getRuntime().maxMemory()/1048576L);
        b.putLong("usedHeapKiB", (Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory())/1024L);
        sendStatus(1, b);
    }

    public void onStart() {
        Bundle result = new Bundle();
        int code = Activity.RESULT_CANCELED;
        try {
            if ("markup".equals(mode)) {
                mk.ry.redollars.legacy.MarkupCheck.run(this,result);
                result.putString("result","PASS");
                code=Activity.RESULT_OK;
                return;
            }
            if ("account".equals(mode)) {
                mk.ry.redollars.legacy.AccountCheck.run(this);
                result.putString("result","PASS");
                code=Activity.RESULT_OK;
                return;
            }
            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.setClassName(getTargetContext().getPackageName(), "mk.ry.redollars.legacy.ReaderActivity");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startMs = SystemClock.elapsedRealtime();
            screen = startActivitySync(intent);
            if ("pictures".equals(mode)) {
                mk.ry.redollars.legacy.PictureCheck.run(this,screen,result);
                code=Activity.RESULT_OK;
                result.putString("result","PASS");
                return;
            }
            waitForPage();
            if ("rows".equals(mode)) {
                mk.ry.redollars.legacy.MarkupCheck.rows(this,screen,list,result);
                result.putString("result","PASS");
                code=Activity.RESULT_OK;
                return;
            }
            report("launch");
            if (list == null || previous == null || latest == null || auto == null) throw new AssertionError("Missing views");
            if ("offline".equals(mode) || "empty".equals(mode)) {
                if (!status.startsWith("未更新")) throw new AssertionError("Expected offline");
                if ((size == 0) != "empty".equals(mode)) throw new AssertionError("Unexpected cache");
            } else if ("timer".equals(mode) || "history".equals(mode)) {
                if (size < 1 || !status.startsWith("公开消息")) throw new AssertionError("Fetch failed");
                final boolean original = auto.isChecked();
                boolean history = "history".equals(mode);
                try {
                    if (history) {
                        runOnMainSync(new Runnable() { public void run() { previous.performClick(); } });
                        waitForPage();
                        report("history");
                        if (!status.startsWith("公开消息")) throw new AssertionError("History failed");
                    }
                    long first = oldest;
                    runOnMainSync(new Runnable() { public void run() { auto.setChecked(true); } });
                    final boolean[] polling = {false};
                    long end = SystemClock.elapsedRealtime() + 68000;
                    while (!polling[0] && SystemClock.elapsedRealtime() < end) {
                        SystemClock.sleep(100);
                        runOnMainSync(new Runnable() { public void run() { polling[0] = !latest.isEnabled(); } });
                    }
                    if (history == polling[0]) throw new AssertionError("Unexpected timer state");
                    waitForPage();
                    report(history ? "history-paused" : "timer");
                    if (history && first != oldest) throw new AssertionError("History changed");
                    if (!status.startsWith("公开消息")) throw new AssertionError("Refresh failed");
                } finally {
                    runOnMainSync(new Runnable() { public void run() { auto.setChecked(original); } });
                }
            } else if ("online".equals(mode) || "deep".equals(mode)) {
                if (size < 1 || !status.startsWith("公开消息")) throw new AssertionError("Fetch failed");
                long last = newest;
                int pages = "deep".equals(mode) ? 6 : 1;
                for (int i=0; i<pages; i++) {
                    long first = oldest;
                    runOnMainSync(new Runnable() { public void run() { previous.performClick(); } });
                    waitForPage();
                    report("previous-" + (i+1));
                    if (oldest >= first || size > 150) throw new AssertionError("Pagination failed");
                }
                if (pages > 1 && (size != 150 || newest >= last)) throw new AssertionError("Window did not move");
                runOnMainSync(new Runnable() { public void run() { latest.performClick(); } });
                waitForPage();
                report("refresh");
                if (size < 1 || newest < last || !status.startsWith("公开消息")) throw new AssertionError("Refresh failed");
            } else throw new AssertionError("Unknown mode");
            result.putString("result","PASS");
            code = Activity.RESULT_OK;
        } catch (Throwable e) {
            result.putString("result","FAIL " + e);
        } finally {
            if (screen != null) screen.finish();
            finish(code, result);
        }
    }
}
