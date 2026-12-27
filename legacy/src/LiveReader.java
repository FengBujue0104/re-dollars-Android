package mk.ry.redollars.legacy;

import android.os.Handler;
import android.os.SystemClock;
import java.util.*;
import org.json.*;

/** One generation per foreground connection. Never keep a socket in the background. */
final class LiveReader implements Runnable {
    private final ReaderActivity owner;
    private final Handler main;
    private final long uid;
    private final String name;
    private volatile Transport wire;
    private volatile boolean closed;
    private volatile long pong;

    LiveReader(ReaderActivity owner, Handler main, Site.Session session) {
        this.owner=owner;
        this.main=main;
        uid=session==null ? 0 : session.uid;
        name=session==null ? "" : session.name;
    }

    void stop() {
        closed=true;
        Transport t=wire;
        if (t!=null) t.cancel();
    }

    public void run() {
        Timer timer=new Timer(true);
        try {
            wire=new Transport(ReaderActivity.roots(owner));
            if (closed) return;
            final LiveSocket ws=wire.openLive();
            ws.identify(uid,name);
            pong=SystemClock.elapsedRealtime();
            timer.schedule(new TimerTask() {
                public void run() {
                    if (closed) return;
                    try {
                        if (SystemClock.elapsedRealtime()-pong>50000L) wire.cancel();
                        else ws.send("{\"type\":\"ping\"}");
                    } catch (Exception failed) { wire.cancel(); }
                }
            },25000L,25000L);
            publish("open",0,"",null);
            while (!closed) {
                JSONObject event=ws.next();
                String type=event.optString("type");
                if ("pong".equals(type)) pong=SystemClock.elapsedRealtime();
                else if ("online_count_update".equals(type)) publish(type,event.optLong("count"),"",null);
                else if ("new_messages".equals(type)) {
                    JSONArray a=event.optJSONArray("payload");
                    if (a!=null && a.length()>0) publish(type,0,"",Feed.parse(a.toString()));
                } else if ("typing_start".equals(type) || "typing_stop".equals(type)) {
                    JSONObject u=event.optJSONObject("user");
                    if (u==null || u.optLong("id")==uid) continue;
                    String nick=u.optString("nickname",u.optString("name","有人"));
                    publish(type,u.optLong("id"),nick.substring(0,Math.min(nick.length(),30)),null);
                } else if ("notification".equals(type) && uid>0) {
                    JSONObject n=event.optJSONObject("payload");
                    if (n!=null) publish(type,n.optLong("uid"),"",null);
                } else if ("message_delete".equals(type) || "message_edit".equals(type)) {
                    JSONObject row=event.optJSONObject("payload");
                    if (row!=null && row.optLong("id")>0) {
                        List<Feed> data="message_edit".equals(type) ?
                            Feed.parse(new JSONArray().put(row).toString()) : null;
                        publish(type,row.optLong("id"),"",data);
                    }
                }
            }
        } catch (Exception lost) {
            // A reconnect always runs a cursor sync before accepting pending messages.
        } catch (LinkageError incompatible) {
            publish("unsupported",0,"",null);
        } finally {
            timer.cancel();
            if (wire!=null) wire.cancel();
            publish("closed",0,"",null);
        }
    }

    private void publish(final String type,final long id,final String text,final List<Feed> rows) {
        if (closed) return;
        main.post(new Runnable() {
            public void run() { if (!closed) owner.liveEvent(LiveReader.this,type,id,text,rows); }
        });
    }
}
