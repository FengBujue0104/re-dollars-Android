package mk.ry.redollars.legacy;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.style.*;
import java.net.URI;
import java.util.*;
import java.util.regex.*;

/** Non-recursive formatting. Only the visible projection is passed to the media loader. */
final class Markup {
    private static final Pattern TAG=Pattern.compile(
        "(?i)\\[(/?)(b|i|s|u|del|strike|strong|em|color|font|size|align|center|left|right|quote|url|user|small|big|sup|sub|br)(?:=([^\\]]{0,1024}))?\\]");
    private static final Pattern LINK=Pattern.compile("(?i)https?://[^\\s<>\\[\\]\"']{1,1024}");
    private static final Pattern CODE=Pattern.compile("(?is)\\[code(?:=[^\\]]*)?\\].*?\\[/code\\]");
    static List<String> links(String source) {
        List<String> result=new ArrayList<String>();
        Matcher m=LINK.matcher(CODE.matcher(source).replaceAll(""));
        while (result.size()<8 && m.find()) {
            String url=m.group().replaceFirst("[.,，。！？）]+$","");
            if (!result.contains(url)) result.add(url);
        }
        return result;
    }

    static final class Result {
        final SpannableStringBuilder text=new SpannableStringBuilder();
        final List<URI> photos=new ArrayList<URI>();
        final List<InlineIcon> icons=new ArrayList<InlineIcon>();
    }
    private static final class Open {
        final String tag,argument;
        final int start;
        Open(String tag,String argument,int start) { this.tag=tag; this.argument=argument; this.start=start; }
    }
    private final Result out=new Result();
    private final SpannableStringBuilder text=out.text;
    private final List<Open> stack=new ArrayList<Open>();
    private int count;

    static Result render(Feed f,boolean open,boolean pictures,float px) {
        Markup b=new Markup();
        if (f.markup==null) {
            b.text.append(f.body.replace("［媒体］","［媒体 · 点按重新加载］"));
        } else if (f.masked() && !open) {
            b.text.append("██████  点击展开");
            b.text.setSpan(new ForegroundColorSpan(0xff151515),0,6,33);
        } else {
            String raw=f.visibleMarkup(open);
            Matcher m=Media.TOKEN.matcher(raw);
            int last=0;
            while (m.find()) {
                b.format(raw.substring(last,m.start()));
                last=m.end();
                if (m.group(1)!=null) {
                    int start=b.text.length();
                    b.text.append(m.group(1));
                    b.span(new TypefaceSpan("monospace"),start);
                    continue;
                }
                String icon=Media.icon(m);
                URI photo=Media.photo(m);
                if (icon!=null) {
                    b.icon(icon,m.group(),pictures,px);
                } else if (photo!=null) {
                    if (!pictures) b.text.append("［图片 · 点按加载］");
                    else if (b.out.photos.size()<Media.MAX_PHOTOS) b.out.photos.add(photo);
                    else b.text.append("［更多图片 · 长按查看链接］");
                } else if (m.group(2)!=null) {
                    String tag=m.group(2);
                    if ("video".equalsIgnoreCase(tag)) b.text.append("［视频］");
                    else if ("audio".equalsIgnoreCase(tag)) b.text.append("［音频］");
                    else if ("file".equalsIgnoreCase(tag)) {
                        String name=m.group(3);
                        b.text.append(name==null || name.length()==0 ? "［附件］" : "［附件 · "+name.substring(0,Math.min(64,name.length()))+"］");
                    } else b.text.append("［图片 · 仅支持外部打开］");
                } else b.text.append(m.group());
            }
            b.format(raw.substring(last));
            if (b.text.length()==0 && b.out.photos.isEmpty()) b.text.append(f.body);
        }
        if (open) b.text.append("  · 点击收起");
        if (f.reactions.length()>0) {
            if (b.text.length()>0) b.text.append("\n");
            Matcher m=Media.TOKEN.matcher(f.reactions);
            int last=0;
            while (m.find()) {
                b.text.append(f.reactions,last,m.start());
                String icon=m.group(5)!=null || m.group(7)!=null ? Media.icon(m) : null;
                b.icon(icon,m.group(),pictures && !f.masked(),px);
                last=m.end();
            }
            b.text.append(f.reactions,last,f.reactions.length());
        }
        return b.out;
    }

    private void icon(String key,String raw,boolean pictures,float px) {
        if (key==null || !pictures || out.icons.size()>=Media.MAX_INLINE) { text.append(raw); return; }
        int start=text.length();
        text.append(raw);
        boolean big=key.contains("/musume/") || key.contains("/blake/");
        InlineIcon icon=new InlineIcon(key,Math.max(16,Math.round(px*(big?2.8f:1.5f))));
        out.icons.add(icon);
        span(icon,start);
    }

    private void span(Object style,int start) {
        if (start<text.length()) text.setSpan(style,start,text.length(),33);
    }
    private void format(String s) {
        Matcher m=TAG.matcher(s);
        int last=0;
        while (m.find()) {
            text.append(s,last,m.start());
            last=m.end();
            String tag=m.group(2).toLowerCase(Locale.US);
            if ("br".equals(tag)) { text.append("\n"); continue; }
            if (m.group(1).length()==0) {
                if ("user".equals(tag) && !s.startsWith("@",last)) text.append("@");
                if (stack.size()<32 && ++count<=256)
                    stack.add(new Open(tag,m.group(3)==null ? "" : m.group(3).trim(),text.length()));
            } else {
                for (int i=stack.size()-1;i>=0;i--) {
                    if (!tag.equals(stack.get(i).tag)) continue;
                    apply(stack.remove(i));
                    break;
                }
            }
        }
        text.append(s,last,s.length());
    }
    private void apply(Open o) {
        String tag=o.tag,arg=o.argument.toLowerCase(Locale.US);
        int start=o.start;
        if ("url".equals(tag) && start==text.length() && LINK.matcher(o.argument).matches())
            text.append(o.argument);
        if (start>=text.length()) return;
        if ("b".equals(tag)||"strong".equals(tag)) span(new StyleSpan(Typeface.BOLD),start);
        else if ("i".equals(tag)||"em".equals(tag)||"quote".equals(tag)) span(new StyleSpan(Typeface.ITALIC),start);
        else if ("u".equals(tag)||"url".equals(tag)) span(new UnderlineSpan(),start);
        else if ("s".equals(tag)||"strike".equals(tag)||"del".equals(tag)) span(new StrikethroughSpan(),start);
        else if ("sup".equals(tag)) span(new SuperscriptSpan(),start);
        else if ("sub".equals(tag)) span(new SubscriptSpan(),start);
        else if ("font".equals(tag)) {
            if ("monospace".equals(arg)||"courier".equals(arg)||"courier new".equals(arg)) span(new TypefaceSpan("monospace"),start);
            else if ("serif".equals(arg)||"sans-serif".equals(arg)) span(new TypefaceSpan(arg),start);
        } else if ("color".equals(tag)) {
            if (arg.matches("#[0-9a-f]{3}")) arg="#"+arg.charAt(1)+arg.charAt(1)+arg.charAt(2)+arg.charAt(2)+arg.charAt(3)+arg.charAt(3);
            if (arg.matches("[0-9a-f]{6}")) arg="#"+arg;
            if (arg.matches("#[0-9a-f]{6}|[a-z]{3,20}")) try {
                span(new ForegroundColorSpan(Color.parseColor(arg)|0xff000000),start);
            } catch (IllegalArgumentException ignored) {}
        } else if ("size".equals(tag)||"big".equals(tag)||"small".equals(tag)) {
            // Absolute sp prevents nested size tags from multiplying beyond the screen.
            int value="small".equals(tag) ? 13 : "big".equals(tag) ? 20 : 0;
            if ("size".equals(tag) && arg.matches("[0-9]{1,3}(px|sp|pt|%)?")) {
                value=Integer.parseInt(arg.replaceAll("[^0-9]",""));
                if (arg.endsWith("%")) value=value*16/100;
                else if (value<=7 && arg.length()==1) value=10+value*2;
            }
            if (value>0) span(new AbsoluteSizeSpan(Math.max(12,Math.min(28,value)),true),start);
        } else if ("align".equals(tag)||"center".equals(tag)||"left".equals(tag)||"right".equals(tag)) {
            if (!"align".equals(tag)) arg=tag;
            if ("center".equals(arg)||"right".equals(arg)||"left".equals(arg))
                span(new AlignmentSpan.Standard("center".equals(arg) ? Layout.Alignment.ALIGN_CENTER :
                    "right".equals(arg) ? Layout.Alignment.ALIGN_OPPOSITE : Layout.Alignment.ALIGN_NORMAL),start);
        }
    }
}
