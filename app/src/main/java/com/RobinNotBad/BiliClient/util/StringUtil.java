package com.RobinNotBad.BiliClient.util;

import static com.RobinNotBad.BiliClient.util.LinkUrlUtil.AV_PATTERN;
import static com.RobinNotBad.BiliClient.util.LinkUrlUtil.BV_PATTERN;
import static com.RobinNotBad.BiliClient.util.LinkUrlUtil.CV_PATTERN;
import static com.RobinNotBad.BiliClient.util.LinkUrlUtil.TYPE_AVID;
import static com.RobinNotBad.BiliClient.util.LinkUrlUtil.TYPE_BVID;
import static com.RobinNotBad.BiliClient.util.LinkUrlUtil.TYPE_CVID;
import static com.RobinNotBad.BiliClient.util.LinkUrlUtil.TYPE_USER;
import static com.RobinNotBad.BiliClient.util.LinkUrlUtil.TYPE_WEB_URL;
import static com.RobinNotBad.BiliClient.util.LinkUrlUtil.TYPE_TOPIC;
import static com.RobinNotBad.BiliClient.util.LinkUrlUtil.TYPE_VOTE;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.DeadObjectException;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.ImageSpan;
import android.util.Pair;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.core.content.res.ResourcesCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.CopyTextActivity;
import com.RobinNotBad.BiliClient.activity.dynamic.TopicDynamicActivity;
import com.RobinNotBad.BiliClient.activity.dynamic.VoteActivity;
import com.RobinNotBad.BiliClient.activity.search.SearchActivity;
import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;
import com.RobinNotBad.BiliClient.api.ReplyApi;
import com.RobinNotBad.BiliClient.model.At;
import com.RobinNotBad.BiliClient.model.UserInfo;

import org.jsoup.Jsoup;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@SuppressLint("ClickableViewAccessibility")
public class StringUtil {
    static final int[] levelBadges = {
            R.mipmap.level_0,
            R.mipmap.level_1,
            R.mipmap.level_2,
            R.mipmap.level_3,
            R.mipmap.level_4,
            R.mipmap.level_5,
            R.mipmap.level_6,
            R.mipmap.level_h
    };

    //setLink 的 URL 正则预编译（BV/AV/CV 已是 LinkUrlUtil 常量）
    private static final Pattern URL_PATTERN =
            Pattern.compile("(https?|ftp|file)://[-A-Za-z0-9+&@#/%?=~_|!:,.;]+[-A-Za-z0-9+&@#/%=~_|]");

    //等级徽章按级缓存（0-7 级 + 大会员，bounds 与 lineHeight 全局一致，共享实例安全）
    private static final ImageSpan[] levelBadgeCache = new ImageSpan[levelBadges.length];

    //12sp 文本行高的测量 Paint 缓存：密度运行期不变，测量结果是常量
    private static volatile Float textHeightCache;
    private static final Object textHeightLock = new Object();

    //无状态监听器，所有可点文本共享单例（此前每行 bind new 一个）
    public static final ClickableSpanTouchListener CLICKABLE_SPAN_TOUCH_LISTENER = new ClickableSpanTouchListener();

    //vip 昵称色解析缓存：B 站色值来自固定小调色板，按字符串缓存避免每行 Color.parseColor
    private static final java.util.Map<String, Integer> vipColorCache = new java.util.concurrent.ConcurrentHashMap<>();

    //解析失败（非 #RRGGBB）返回白色兜底，不让解析异常冒到列表绑定处
    public static int parseVipColor(String color) {
        if (color == null || color.isEmpty()) return 0xFFFFFFFF;
        Integer cached = vipColorCache.get(color);
        if (cached != null) return cached;
        try {
            int parsed = Color.parseColor(color);
            if (vipColorCache.size() < 32) vipColorCache.put(color, parsed);
            return parsed;
        } catch (IllegalArgumentException e) {
            return 0xFFFFFFFF;
        }
    }

    public static Pair<Integer, Integer> appendString(SpannableStringBuilder stringBuilder, String str) {
        int startIndex = stringBuilder.length();
        stringBuilder.append(str);
        int endIndex = stringBuilder.length();
        return new Pair<>(startIndex, endIndex);
    }

    /**
     * 单位转换
     *
     * @param num 原始数字
     * @return 转换后的字符串
     */
    public static String toWan(long num) {
        if (num >= 100000000)
            return String.format(Locale.CHINA, "%.1f", (float) num / 100000000) + "亿";
        else if (num >= 10000)
            return String.format(Locale.CHINA, "%.1f", (float) num / 10000) + "万";
        else
            return String.valueOf(num);
    }

    public static String toTime(int progress) {
        int cghour = progress / 3600;
        int cgminute = (progress % 3600) / 60;
        int cgsecond = progress % 60;
        String cghourStr;
        String cgminStr;
        String cgsecStr;

        if (cghour < 10) cghourStr = "0" + cghour;
        else cghourStr = String.valueOf(cghour);

        if (cgminute < 10) cgminStr = "0" + cgminute;
        else cgminStr = String.valueOf(cgminute);

        if (cgsecond < 10) cgsecStr = "0" + cgsecond;
        else cgsecStr = String.valueOf(cgsecond);

        if (cghour > 0) return cghourStr + ":" + cgminStr + ":" + cgsecStr;
        else return cgminStr + ":" + cgsecStr;
    }

    public static String htmlToString(String html) {
        return html.replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&amp;", "&")
                .replace("&#39;", "'")
                .replace("&#34;", "\"")
                .replace("&#38;", "&")
                .replace("&#60;", "<")
                .replace("&#62;", ">");
    }

    public static String htmlReString(String html) {
        return html.replace("<p>", "")
                .replace("</p>", "\n")
                .replace("<br>", "\n")
                .replace("<em class=\"keyword\">", "")
                .replace("</em>", "");
    }

    public static String removeHtml(String html) {
        return Jsoup.parse(html).text();
    }

    public static String unEscape(String str) {
        return str.replaceAll("\\\\(.)", "$1");
    }

    public static void setCopy(TextView textView, String customText) {
        if (SharedPreferencesUtil.getBoolean("copy_enable", true)) {
            textView.setOnLongClickListener(view1 -> {
                openCopyText(textView.getContext(), customText == null ? textView.getText().toString() : customText);
                return true;
            });
        }
    }

    /**
     * 长按复制用的监听器：不捕获任何外部实例（视图由回调参数给出，文本在点击时现取），
     * 因此可以做成静态单例，省掉每次绑定都 new 一个监听器的分配——
     * 列表滚动时每次 bind 都会走到这里。
     */
    private static final View.OnLongClickListener COPY_LONG_CLICK_LISTENER = view -> {
        if (!(view instanceof TextView)) return false;
        openCopyText(view.getContext(), ((TextView) view).getText().toString());
        return true;
    };

    private static void openCopyText(Context context, String content) {
        Intent intent = new Intent(context, CopyTextActivity.class);
        intent.putExtra("content", content);
        try {
            context.startActivity(intent);
        } catch (RuntimeException e) {
            if (!(e.getCause() instanceof DeadObjectException)) throw e;
            Logu.w("copy", "系统暂时无法打开复制页: " + e.getCause().getClass().getSimpleName());
            MsgUtil.showMsg("系统暂时无法打开复制页，请稍后重试");
        }
    }

    public static void setCopy(TextView textView) {
        if (!SharedPreferencesUtil.getBoolean("copy_enable", true)) return;
        textView.setOnLongClickListener(COPY_LONG_CLICK_LISTENER);
    }

    public static void setCopy(TextView... textViews) {
        for (TextView textView : textViews) setCopy(textView);
    }

    public static void copyText(Context context, String str) {
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData mClipData = ClipData.newPlainText("Label", str);
        cm.setPrimaryClip(mClipData);
    }

    /**
     * 在 EditText 光标处插入文本（写评论/发动态的「换行」按钮用）。
     * 光标在末尾时用 append 的等价语义，中间时插到 selectionStart 并把光标移到插入内容之后；
     * 有选区时替换选区。抽成工具方法供两个页面复用，也便于 JVM 单测。
     */
    public static void insertAtCursor(EditText editText, String text) {
        if (editText == null || text == null) return;
        int start = editText.getSelectionStart();
        int end = editText.getSelectionEnd();
        if (start < 0 || end < 0) {
            editText.append(text);
            return;
        }
        editText.getText().replace(Math.min(start, end), Math.max(start, end), text);
        editText.setSelection(Math.min(start, end) + text.length());
    }

    public static void setLink(SpannableStringBuilder spannableString) {
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.LINK_ENABLE, true)) return;
        if (TextUtils.isEmpty(spannableString)) return;

        String text = spannableString.toString();

        //URL 正则预编译：此前每次调用现场 Pattern.compile（评论/动态/简介每次绑定都触发）
        Matcher urlMatcher = URL_PATTERN.matcher(text);
        while (urlMatcher.find()) {
            int start = urlMatcher.start();
            int end = urlMatcher.end();
            spannableString.setSpan(new LinkClickableSpan(text.substring(start, end), TYPE_WEB_URL),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        Matcher matcher;

        matcher = BV_PATTERN.matcher(text);
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            spannableString.setSpan(new LinkClickableSpan(text.substring(start, end), TYPE_BVID),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        matcher = AV_PATTERN.matcher(text);
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            spannableString.setSpan(new LinkClickableSpan(text.substring(start, end), TYPE_AVID),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        matcher = CV_PATTERN.matcher(text);
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            spannableString.setSpan(new LinkClickableSpan(text.substring(start, end), TYPE_CVID),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    public static void setLink(TextView... textViews) {
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.LINK_ENABLE, true)) return;
        for (TextView textView : textViews) {
            if (TextUtils.isEmpty(textView.getText())) continue;
            SpannableStringBuilder spannableString = new SpannableStringBuilder(textView.getText());
            setLink(spannableString);
            textView.setText(spannableString);
            textView.setOnTouchListener(CLICKABLE_SPAN_TOUCH_LISTENER);
        }
    }

    /**
     * 把**已经加好链接 span** 的富文本装到 TextView 上。
     *
     * <p>与 {@link #setLink(TextView...)} 的区别：span 已经在后台线程算好了（见
     * {@code OpusParagraph#linkedContent()}），这里只做"装上去"这件 View 层的事，
     * 不在主线程跑那 4 个正则。正文列表每次绑定的开销就只剩 setText。
     */
    public static void applyLinkedText(TextView textView, CharSequence linked) {
        if (textView == null || linked == null) return;
        if (TextUtils.isEmpty(linked)) return;
        textView.setText(linked);
        textView.setOnTouchListener(CLICKABLE_SPAN_TOUCH_LISTENER);
    }

    public static void setSingleAt(SpannableStringBuilder spannableString, String atName, long atMid) {
        Pattern pattern = Pattern.compile("@" + java.util.regex.Pattern.quote(atName));
        String text = spannableString.toString();
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            int start = matcher.start();
            int end = matcher.end();
            spannableString.setSpan(new LinkClickableSpan(text.substring(start, end), TYPE_USER, String.valueOf(atMid)),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    public static void setSingleAt(SpannableStringBuilder spannableString, At at) {
        spannableString.setSpan(new LinkClickableSpan(spannableString.subSequence(at.start, at.end).toString(),
                        TYPE_USER, String.valueOf(at.id)),
                at.start, at.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    public static void setAtLink(List<At> ats, TextView... textViews) {
        if (ats == null || ats.isEmpty()) return;
        for (TextView textView : textViews) {
            if (TextUtils.isEmpty(textView.getText())) continue;
            String text = textView.getText().toString();
            SpannableString spannableString = new SpannableString(textView.getText());

            for (At at : ats) {
                spannableString.setSpan(new LinkClickableSpan(text.substring(at.start, at.end), TYPE_USER, String.valueOf(at.id)),
                        at.start, at.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }

            textView.setText(spannableString);
            textView.setOnTouchListener(CLICKABLE_SPAN_TOUCH_LISTENER);
        }
    }

    public static void setTopSpan(SpannableStringBuilder spannableString) {
        spannableString.setSpan(new ForegroundColorSpan(Color.rgb(207, 75, 95)), 0, ReplyApi.TOP_TIP.length(), Spanned.SPAN_INCLUSIVE_EXCLUSIVE);
    }

    public static ImageSpan getLevelBadge(Context context, UserInfo userInfo) {
        int level = userInfo.level;

        if (level <= -1 || level >= 7) level = 0;
        if (userInfo.is_senior_member == 1) level = 7;

        ImageSpan cached = levelBadgeCache[level];
        if (cached != null) return cached;

        Drawable drawable = getDrawable(context, levelBadges[level]);

        float lineHeight = getTextHeightWithSize(context);
        float lineWidth = lineHeight * 1.56f;
        if (userInfo.is_senior_member == 1) lineWidth = lineHeight * 1.96f;
        drawable.setBounds(0, 0, (int) lineWidth, (int) lineHeight);
        ImageSpan span = new ImageSpan(drawable);
        levelBadgeCache[level] = span;
        return span;
    }

    public static float getTextHeightWithSize(Context context) {
        Float cached = textHeightCache;
        if (cached != null) return cached;
        synchronized (textHeightLock) {
            if (textHeightCache == null) {
                Paint paint = new Paint();
                paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12, context.getResources().getDisplayMetrics()));
                Paint.FontMetrics fontMetrics = paint.getFontMetrics();
                textHeightCache = fontMetrics.descent - fontMetrics.ascent;
            }
            return textHeightCache;
        }
    }

    public static Drawable getDrawable(Context context, @DrawableRes int res) {
        Drawable drawable = ResourcesCompat.getDrawable(context.getResources(), res, context.getTheme());
        if (drawable != null) return drawable;
        else return new BitmapDrawable();
    }

    public static class LinkClickableSpan extends ClickableSpan {
        private final String text;
        /**
         * 真实值
         */
        private final String val;
        private final int type;

        public LinkClickableSpan(String text, int type, String val) {
            this.text = text;
            this.type = type;
            this.val = val;
        }

        public LinkClickableSpan(String text, int type) {
            this(text, type, null);
        }

        @Override
        public void onClick(@NonNull View widget) {
            switch (type) {
                case TYPE_USER:
                    widget.getContext().startActivity(new Intent(widget.getContext(), UserInfoActivity.class).putExtra("mid", Long.parseLong(val)));
                    break;
                case TYPE_WEB_URL:
                    //动态WEB/GOODS/LOTTERY节点显示的是"网页链接"等描述文本，真实跳转地址在val里
                    LinkUrlUtil.handleWebURL(widget.getContext(), val != null ? val : text);
                    break;
                case TYPE_BVID:
                    TerminalContext.getInstance().enterVideoDetailPage(widget.getContext(), val != null ? val : text);
                    break;
                case TYPE_AVID:
                    TerminalContext.getInstance().enterVideoDetailPage(widget.getContext(), Long.parseLong((val != null ? val : text).replace("av", "")));
                    break;
                case TYPE_CVID:
                    TerminalContext.getInstance().enterArticleDetailPage(widget.getContext(), Long.parseLong((val != null ? val : text).replace("cv", "")));
                    break;
                case TYPE_TOPIC: {
                    //val为话题topic_id，显示文本为"#话题名#"；无有效id时降级为搜索
                    String topicName = text.replaceAll("^#+|#+$", "");
                    long topicId = 0;
                    try { topicId = Long.parseLong(val); } catch (Exception ignored) {}
                    if (topicId > 0) {
                        widget.getContext().startActivity(new Intent(widget.getContext(), TopicDynamicActivity.class)
                                .putExtra("topicId", topicId).putExtra("name", topicName));
                    } else if (!topicName.isEmpty()) {
                        widget.getContext().startActivity(new Intent(widget.getContext(), SearchActivity.class).putExtra("keyword", topicName));
                    }
                    break;
                }
                case TYPE_VOTE:
                    //val为vote_id
                    widget.getContext().startActivity(new Intent(widget.getContext(), VoteActivity.class)
                            .putExtra("voteId", Long.parseLong(val)));
                    break;
            }
        }

        @Override
        public void updateDrawState(@NonNull TextPaint ds) {
            super.updateDrawState(ds);
            ds.setUnderlineText(false);
            ds.setColor(Color.rgb(0x66, 0xcc, 0xff));
        }
    }

    // 查到的一种LinkMovementMethod问题的解决方法
    public static class ClickableSpanTouchListener implements View.OnTouchListener {
        @Override
        public boolean onTouch(View v, MotionEvent event) {
            if (!(v instanceof TextView)) {
                return false;
            }
            TextView widget = (TextView) v;
            CharSequence text = widget.getText();
            if (!(text instanceof Spanned)) {
                return false;
            }
            Spanned buffer = (Spanned) text;
            int action = event.getAction();
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_DOWN) {
                int x = (int) event.getX();
                int y = (int) event.getY();

                x -= widget.getTotalPaddingLeft();
                y -= widget.getTotalPaddingTop();

                x += widget.getScrollX();
                y += widget.getScrollY();

                Layout layout = widget.getLayout();
                int line = layout.getLineForVertical(y);
                int off = layout.getOffsetForHorizontal(line, x);

                ClickableSpan[] links = buffer.getSpans(off, off, ClickableSpan.class);

                if (links.length != 0) {
                    ClickableSpan link = links[0];
                    if (action == MotionEvent.ACTION_UP) {
                        link.onClick(widget);
                    }
                    return true;
                }
            }
            return false;
        }
    }
}
