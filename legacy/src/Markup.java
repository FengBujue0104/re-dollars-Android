package mk.ry.redollars.legacy;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.style.*;
import java.util.*;
import java.util.regex.*;

/** Limited, non-recursive BBCode for recycled API 10 rows. No network spans. */
final class Markup {
    private static final Pattern TAG=Pattern.compile("(?i)\\[(/?)(b|i|s|u|code|color|font|size|align|quote|url|user)(?:=([^\\]]{0,512}))?\\]");
    private static final Pattern LINK=Pattern.compile("(?i)https?://[^\\s<>\\[\\]\"']{1,1000}");
    static List<String> links(String source) {
        List<String> result=new ArrayList<String>();
        Matcher m=LINK.matcher(source);
        while (result.size()<8 && m.find()) {
            String url=m.group().replaceFirst("[.,，。！？）]+$","");
            if (!result.contains(url)) result.add(url);
        }
        return result;
    }
    static CharSequence render(Feed f, boolean open) {
        if (f.markup==null) return f.body;
        if (f.masked() && !open) {
            SpannableStringBuilder b=new SpannableStringBuilder("██████  点击展开");
            b.setSpan(new ForegroundColorSpan(0xff151515),0,6,33);
            return b;
        }
        String raw=f.visibleMarkup(open);
        SpannableStringBuilder b=new SpannableStringBuilder();
        Map<String,Integer> starts=new HashMap<String,Integer>();
        Matcher m=TAG.matcher(raw);
        int last=0;
        while (m.find()) {
            b.append(raw,last,m.start());
            last=m.end();
            String tag=m.group(2).toLowerCase(Locale.US);
            if (m.group(1).length()==0) {
                if ("user".equals(tag)) b.append("@");
                starts.put(tag,b.length());
            } else {
                Integer start=starts.remove(tag);
                if (start==null || start>=b.length()) continue;
                Object span=null;
                if ("b".equals(tag)) span=new StyleSpan(Typeface.BOLD);
                if ("i".equals(tag)||"quote".equals(tag)) span=new StyleSpan(Typeface.ITALIC);
                if ("u".equals(tag)||"url".equals(tag)) span=new UnderlineSpan();
                if ("s".equals(tag)) span=new StrikethroughSpan();
                if ("code".equals(tag)) span=new TypefaceSpan("monospace");
                if (span!=null) b.setSpan(span,start,b.length(),33);
            }
        }
        b.append(raw,last,raw.length());
        return b.length()==0 ? f.body : b;
    }
}
