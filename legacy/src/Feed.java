package mk.ry.redollars.legacy;

import java.util.*;
import java.util.regex.*;
import org.json.*;

/** Only the plain text projection is written to the message cache. */
final class Feed {
    static final int MAX = 150;
    java.net.URI avatar;
    final boolean visual;
    final long id, seconds;
    final String author, body, markup, reactions;
    final long uid, reply;
    static final String HIDDEN = "［遮罩消息已隐藏］";

    Feed(long id, long seconds, String author, String body) {
        this(id, seconds, author, body, 0, 0, null, "");
    }

    Feed(long id, long seconds, String author, String body, long uid, long reply, String markup, String reactions) {
        this.uid = uid;
        this.reply = reply;
        this.markup = markup;
        visual=Media.hasVisual(markup) || (reactions.length()>0 && Media.hasVisual(reactions));
        this.reactions = reactions;
        this.id = id;
        this.seconds = seconds;
        this.author = author;
        this.body = body;
    }

    private static final Pattern mask = Pattern.compile("(?i)\\[\\s*/?\\s*(?:mask|spoiler)\\b");
    private static final Pattern media = Pattern.compile(
        "(?is)\\[(img|audio|video|sticker|emoji|file)(?:=[^\\]]*)?\\].*?\\[/\\1\\]");
    private static final Pattern style = Pattern.compile(
        "(?i)\\[/?(?:b|i|u|s|del|strike|strong|em|size|font|color|url|quote|align|code|user|center|left|right|small|big|sup|sub)(?:=[^\\]]*)?\\]");
    private static final Pattern mention = Pattern.compile("(?i)\\[user=[^\\]]*\\]");

    private static String shorten(String s, int limit) {
        if (s.length() <= limit) return s;
        char end = s.charAt(limit-1);
        return s.substring(0, end >= '\ud800' && end <= '\udbff' ? limit-1 : limit) + "…";
    }

    String quote() { return "[quote=" + id + "][/quote]"; }
    String mention() {
        String name = author.replace('[','［').replace(']','］').replace('\n',' ').replace('\r',' ');
        return uid > 0 ? "[user="+uid+"]"+name+"[/user] " : "@"+name+" ";
    }
    boolean matches(String query) {
        return query.length()==0 || author.toLowerCase(Locale.US).contains(query)
            || body.toLowerCase(Locale.US).contains(query) || ("#"+id).equals(query);
    }

    // Treat the entire message as private even for malformed/nested mask tags.
    boolean masked() { return markup != null && mask.matcher(markup).find(); }
    String visibleMarkup(boolean reveal) {
        if (markup == null || (!reveal && masked())) return body;
        return maskTags.matcher(markup).replaceAll("");
    }
    private static final Pattern maskTags = Pattern.compile("(?i)\\[\\s*/?\\s*(?:mask|spoiler)\\b[^\\]]*\\]");
    private static String reactions(JSONArray a) {
        if (a==null) return "";
        Map<String,Integer> counts = new LinkedHashMap<String,Integer>();
        int remaining=640;
        for (int i=0;i<a.length() && i<300;i++) {
            JSONObject r=a.optJSONObject(i);
            if (r==null) continue;
            String e=r.optString("emoji","");
            if (e.length()==0 || e.length()>519 || e.contains("\n")) continue;
            // Composite BMO reactions commonly exceed the old 16-character emoji limit.
            if (e.length()>16 && !(e.startsWith("(bmoC") && Media.TOKEN.matcher(e).matches())) continue;
            Integer n=counts.get(e);
            if (n!=null) counts.put(e,n+1);
            else if (counts.size()<8 && e.length()<=remaining) {
                counts.put(e,1);
                remaining-=e.length();
            }
        }
        StringBuilder result=new StringBuilder();
        for (String e: counts.keySet()) result.append(e).append(" ×").append(counts.get(e)).append("  ");
        return result.toString().trim();
    }

    static String text(String value) {
        if (mask.matcher(value).find()) return HIDDEN;
        String s = media.matcher(shorten(value,8192)).replaceAll("［媒体］");
        s = mention.matcher(s).replaceAll("@");
        s = style.matcher(s).replaceAll("").trim();
        return s.length() == 0 ? "［空消息］" : shorten(s,2000);
    }

    static List<Feed> parse(String json) throws JSONException {
        JSONArray array = new JSONArray(json);
        if (array.length() > 100) throw new JSONException("page");
        List<Feed> rows = new ArrayList<Feed>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject obj = array.getJSONObject(i);
            long id = obj.getLong("id");
            long time = obj.getLong("timestamp");
            if (id <= 0 || time < 0 || time > Long.MAX_VALUE/1000L) throw new JSONException("id/time");
            String author = obj.isNull("nickname") ? "" : obj.optString("nickname", "").trim();
            if (author.length() == 0) author = "#" + obj.optLong("uid");
            author = shorten(author,60);
            boolean plain = !obj.optBoolean("is_deleted") && !obj.optBoolean("is_html");
            String raw = plain && !obj.isNull("message") ? obj.optString("message","") : "";
            String markup = plain && raw.length()<=4096 ? raw : null;
            String body = obj.optBoolean("is_deleted") ? "［消息已删除］" :
                obj.optBoolean("is_html") ? "［网页消息］" :
                text(obj.isNull("message") ? "" : obj.optString("message",""));
            if (obj.optLong("reply_to_id") > 0 && !obj.optBoolean("is_deleted") && !obj.optBoolean("is_html")) {
                JSONObject quote = obj.optJSONObject("reply_details");
                String target = quote == null || quote.isNull("nickname") ? "" :
                    quote.optString("nickname","").replace('\r',' ').replace('\n',' ').trim();
                String prefix = "回复" + (target.length() == 0 ? "" : " " + shorten(target,30).replace('[','［').replace(']','］')) + "：";
                body = prefix + body;
                if (markup!=null) markup = prefix + markup;
            }
            Feed row=new Feed(id, time, author, body, obj.optLong("uid"), plain ? obj.optLong("reply_to_id") : 0,
                markup, plain ? reactions(obj.optJSONArray("reactions")) : "");
            if (plain && !obj.isNull("avatar")) row.avatar=Media.avatar(obj.optString("avatar",""));
            rows.add(row);
        }
        return merge(Collections.<Feed>emptyList(), rows, false);
    }

    // Keep rich content only for rows still present in the bounded database window.
    static List<Feed> hydrate(List<Feed> cached, List<Feed> previous, List<Feed> page) {
        Map<Long,Feed> live = new HashMap<Long,Feed>();
        for (Feed f: previous) live.put(f.id,f);
        for (Feed f: page) live.put(f.id,f);
        List<Feed> result = new ArrayList<Feed>();
        for (Feed f: cached) {
            Feed row = live.get(f.id);
            result.add(row!=null && row.uid==f.uid && row.body.equals(f.body) ? row : f);
        }
        return result;
    }

    static List<Feed> merge(List<Feed> first, List<Feed> incoming, boolean older) {
        TreeMap<Long, Feed> map = new TreeMap<Long, Feed>();
        for (Feed row : first) map.put(row.id, row);
        for (Feed row : incoming) map.put(row.id, row);
        while (map.size() > MAX) map.remove(older ? map.lastKey() : map.firstKey());
        return new ArrayList<Feed>(map.values());
    }
}
