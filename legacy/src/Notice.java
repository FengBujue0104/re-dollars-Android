package mk.ry.redollars.legacy;

import java.util.*;
import org.json.*;

final class Notice {
    final long id, message, uid;
    final String label;
    private Notice(JSONObject n,JSONObject m) {
        id=n.optLong("id");
        message=n.optLong("message_id");
        uid=m.optLong("uid");
        String body=Feed.text(m.optString("content",""));
        if (body.length()>100) body=body.substring(0,100)+"…";
        String name=m.optString("nickname","");
        label=("reply".equals(n.optString("type")) ? "回复" : "提及")+" · "+
            name.substring(0,Math.min(40,name.length()))+"\n"+body;
    }
    static List<Notice> parse(String data) throws JSONException {
        JSONObject reply=new JSONObject(data);
        if (!reply.optBoolean("status")) throw new JSONException("Notifications unavailable");
        JSONArray array=reply.getJSONArray("notifications");
        List<Notice> result=new ArrayList<Notice>();
        for(int i=0;i<array.length() && i<50;i++) {
            JSONObject n=array.optJSONObject(i);
            if(n==null || n.optLong("id")<=0) continue;
            JSONObject m=n.optJSONObject("message");
            result.add(new Notice(n,m==null ? new JSONObject() : m));
        }
        return result;
    }
}
