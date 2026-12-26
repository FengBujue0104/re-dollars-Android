package mk.ry.redollars.legacy;

import java.util.*;
import java.util.regex.*;
import org.json.*;

/** Plain text only. Neither original_content nor embedded resources are stored. */
final class Feed {
    static final int MAX = 150;
    final long id, seconds;
    final String author, body;

    Feed(long id, long seconds, String author, String body) {
        this.id = id;
        this.seconds = seconds;
        this.author = author;
        this.body = body;
    }

    private static final Pattern mask = Pattern.compile("(?i)\\[\\s*/?\\s*(?:mask|spoiler)\\b");
    private static final Pattern media = Pattern.compile(
        "(?is)\\[(img|audio|video|sticker|emoji|file)(?:=[^\\]]*)?\\].*?\\[/\\1\\]");
    private static final Pattern style = Pattern.compile(
        "(?i)\\[/?(?:b|i|u|s|size|font|color|url|quote|align|code|user)(?:=[^\\]]*)?\\]");
    private static final Pattern mention = Pattern.compile("(?i)\\[user=[^\\]]*\\]");

    private static String shorten(String s, int limit) {
        if (s.length() <= limit) return s;
        char end = s.charAt(limit-1);
        return s.substring(0, end >= '\ud800' && end <= '\udbff' ? limit-1 : limit) + "…";
    }

    static String text(String value) {
        if (mask.matcher(value).find()) return "［遮罩消息已隐藏］";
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
            String body = obj.optBoolean("is_deleted") ? "［消息已删除］" :
                obj.optBoolean("is_html") ? "［网页消息］" :
                text(obj.isNull("message") ? "" : obj.optString("message",""));
            if (obj.optLong("reply_to_id") > 0 && !obj.optBoolean("is_deleted") && !obj.optBoolean("is_html")) {
                JSONObject quote = obj.optJSONObject("reply_details");
                String target = quote == null || quote.isNull("nickname") ? "" :
                    quote.optString("nickname","").replace('\r',' ').replace('\n',' ').trim();
                body = "回复" + (target.length() == 0 ? "" : " " + shorten(target,30)) + "：" + body;
            }
            rows.add(new Feed(id, time, author, body));
        }
        return merge(Collections.<Feed>emptyList(), rows, false);
    }

    static List<Feed> merge(List<Feed> first, List<Feed> incoming, boolean older) {
        TreeMap<Long, Feed> map = new TreeMap<Long, Feed>();
        for (Feed row : first) map.put(row.id, row);
        for (Feed row : incoming) map.put(row.id, row);
        while (map.size() > MAX) map.remove(older ? map.lastKey() : map.firstKey());
        return new ArrayList<Feed>(map.values());
    }
}
