package com.RobinNotBad.BiliClient.util;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Pair;

import com.RobinNotBad.BiliClient.activity.search.SearchActivity;
import com.RobinNotBad.BiliClient.activity.user.info.UserInfoActivity;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URL;
import java.net.URLDecoder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Response;
import okhttp3.ResponseBody;

public class LinkUrlUtil {
    public static final int TYPE_USER = -1;
    public static final int TYPE_WEB_URL = 0;
    public static final int TYPE_BVID = 1;
    public static final int TYPE_AVID = 2;
    public static final int TYPE_CVID = 3;
    public static final int TYPE_UID = 4;
    //动态富文本节点专用：话题跳转话题页、投票打开投票页（val分别为话题名/vote_id）
    public static final int TYPE_TOPIC = 5;
    public static final int TYPE_VOTE = 6;
    public static final Pattern BV_PATTERN = Pattern.compile("BV[A-Za-z0-9]{10}");
    public static final Pattern AV_PATTERN = Pattern.compile("av\\d{1,10}");
    public static final Pattern CV_PATTERN = Pattern.compile("cv\\d{1,10}");
    public static final Pattern UID_PATTERN = Pattern.compile("^(?i)uid\\d+$");

    /** 音频区单曲链接：https://www.bilibili.com/audio/au12023（www/m/裸域均可）；歌单 am 不再处理 */
    private static final Pattern AUDIO_PATH_PATTERN = Pattern.compile("/audio/(au)(\\d+)");
    /** App 深链：bilibili://music/detail/<auid> */
    private static final Pattern MUSIC_SCHEME_PATTERN = Pattern.compile("^bilibili://music/detail/(\\d+)");

    /**
     * 识别并处理音乐链接（au 单曲），命中返回 true。
     * 评论、简介、私信、动态里点链接最终都走 {@link #handleWebURL}，这里统一收口。
     */
    public static boolean handleAudioLink(Context context, String rawText) {
        if (context == null || rawText == null) return false;
        String text = rawText.trim();
        if (text.isEmpty()) return false;
        try {
            Matcher scheme = MUSIC_SCHEME_PATTERN.matcher(text);
            if (scheme.find()) {
                long id = Long.parseLong(scheme.group(1));
                TerminalContext.getInstance().enterAudioPage(context, id);
                return true;
            }
            String normalized = text;
            if (normalized.startsWith("//")) normalized = "https:" + normalized;
            else if (!normalized.contains("://")) normalized = "https://" + normalized;
            URL url = new URL(normalized);
            String host = url.getHost();
            if (host == null) return false;
            host = host.toLowerCase(java.util.Locale.US);
            if (!(host.equals("bilibili.com") || host.endsWith(".bilibili.com"))) return false;
            String path = url.getPath();
            if (path == null) return false;
            Matcher m = AUDIO_PATH_PATTERN.matcher(path);
            if (!m.find()) return false;
            long id = Long.parseLong(m.group(2));
            TerminalContext.getInstance().enterAudioPage(context, id);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static void handleWebURL(Context context, String text) {
        if (text == null) return;
        if (handleAudioLink(context, text)) return;
        try {
            //无协议前缀的链接统一按 https 补全：解析出的 b23.tv 短链随后会带着登录 Cookie 请求，走明文没有必要
            text = (text.startsWith("http://") || text.startsWith("https://") ? text : (text.startsWith("//") ? "https:" + text : "https://" + text));
            //Toy 是网页互动内容，只能在网页里玩：走内置 WebView，不再交给系统浏览器
            if (isToyUrl(text)) {
                TerminalContext.getInstance().enterWebViewPage(context, text);
                return;
            }
            // 很傻逼的一系列解析
            URL url = new URL(text);
            String path = url.getPath();
            int index = path.indexOf('?');
            if (index != -1) {
                path = path.substring(0, index);
            }
            String domain = url.getHost();
            if (domain.equals("b23.tv")) {
                handleShortUrl(context, text);
                return;
            }
            if (domain.matches(".*\\.bilibili\\.com$")) {
                if (!path.isEmpty()) {
                    String lastPathItem = path.replaceAll(".*/([^/]+)/?$", "$1");
                    if (domain.equals("space.bilibili.com")) {
                        lastPathItem = "UID" + lastPathItem;
                    }
                    if (domain.equals("search.bilibili.com")) {
                        Intent intent = new Intent(context, SearchActivity.class);
                        intent.putExtra("keyword", URLDecoder.decode(url.getQuery().replace("keyword=", "")));
                        context.startActivity(intent);
                        return;
                    }
                    Pair<String, Integer> parse = parseId(lastPathItem);
                    if (parse != null) {
                        String val = parse.first;
                        int type = parse.second;
                        switch (type) {
                            case TYPE_BVID:
                                TerminalContext.getInstance().enterVideoDetailPage(context, val);
                                return;
                            case TYPE_AVID:
                                TerminalContext.getInstance().enterVideoDetailPage(context, Long.parseLong(val.replace("av", "")));
                                return;
                            case TYPE_CVID:
                                TerminalContext.getInstance().enterArticleDetailPage(context, Long.parseLong(val.replace("cv", "")));
                                return;
                            case TYPE_UID:
                                context.startActivity(new Intent(context, UserInfoActivity.class).putExtra("mid", Long.parseLong(val.replaceFirst("(?i)^uid", ""))));
                                return;
                        }
                    }
                }
            }
        } catch (Exception e) {
            MsgUtil.err(e);
        }
        try {
            context.startActivity(new Intent(Intent.ACTION_VIEW).setData(Uri.parse(text)));
        } catch (ActivityNotFoundException e) {
            MsgUtil.showMsg("没有可处理此链接的应用！");
        } catch (Throwable th) {
            MsgUtil.err(th);
        }
    }

    /**
     * 是否为 B 站 Toy 网页（{@code https://www.bilibili.com/toy/<slug>/index.html}）。
     *
     * <p>Toy 是网页互动内容，必须由网页里的 JS/Canvas 运行，原生页面没有等价实现；
     * 这类地址由内置 WebView 打开。兼容无协议前缀与 {@code //} 开头的写法。
     */
    public static boolean isToyUrl(String text) {
        if (text == null) return false;
        String url = text.trim();
        if (url.isEmpty()) return false;
        if (url.startsWith("//")) url = "https:" + url;
        else if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://" + url;
        try {
            URL parsed = new URL(url);
            String host = parsed.getHost();
            String path = parsed.getPath();
            return path != null && path.startsWith("/toy/")
                    && ("www.bilibili.com".equals(host)
                    || "bilibili.com".equals(host)
                    || "m.bilibili.com".equals(host));
        } catch (Exception e) {
            return false;
        }
    }

    public static void handleId(Context context, String text) {
        if (text != null) {
            String trimmed = text.trim();
            try {
                Matcher audioId = Pattern.compile("(?i)^au(\\d+)$").matcher(trimmed);
                if (audioId.find()) {
                    long id = Long.parseLong(audioId.group(1));
                    TerminalContext.getInstance().enterAudioPage(context, id);
                    return;
                }
            } catch (Exception ignored) {
            }
        }
        Pair<String, Integer> parse = parseId(text);
        if (parse != null) {
            String val = parse.first;
            int type = parse.second;
            switch (type) {
                case TYPE_BVID:
                    TerminalContext.getInstance().enterVideoDetailPage(context, val);
                    break;
                case TYPE_AVID:
                    TerminalContext.getInstance().enterVideoDetailPage(context, Long.parseLong(val.replace("av", "")));
                    break;
                case TYPE_CVID:
                    TerminalContext.getInstance().enterArticleDetailPage(context, Long.parseLong(val.replace("cv", "")));
                    break;
                case TYPE_UID:
                    context.startActivity(new Intent(context, UserInfoActivity.class).putExtra("mid", Long.parseLong(val.replaceFirst("(?i)^uid", ""))));
                    break;
                case TYPE_WEB_URL:
                    handleWebURL(context, val);
                    break;
            }
        }
    }

    private static void handleShortUrl(Context context, String url) {
        CenterThreadPool.run(() -> {
            //Response 必须整体关闭：原来 code!=200 或 body 为空的分支直接返回，连接一直被占用
            try (Response response = NetWorkUtil.get(url, NetWorkUtil.webHeaders, location -> handleWebURL(context, location))) {
                ResponseBody body;
                if (response.code() == 200 && (body = response.body()) != null) {
                    JSONObject json = new JSONObject(body.string());
                    if (json.has("code") && json.getInt("code") == -404) {
                        MsgUtil.showMsg("啥都木有~");
                    }
                }
            } catch (IOException | JSONException e) {
                MsgUtil.showMsg("解析失败！");
            }
        });
    }

    /** 分享文本里的第一个链接：B 站客户端分享出来的格式是「标题 + 空格 + 链接」 */
    private static final Pattern SHARE_URL_PATTERN =
            Pattern.compile("(https?://|//)[-A-Za-z0-9+&@#/%?=~_|!:,.;]+[-A-Za-z0-9+&@#/%=~_|]");

    /**
     * 从其他应用「分享」过来的文本里抠出第一个链接；没有链接返回 null。
     *
     * <p>只做提取，不判断是不是 B 站域：分享来的短链（b23.tv）与站内链接都由
     * {@link #handleWebURL(Context, String)} 统一解析。
     */
    public static String extractUrl(String text) {
        if (text == null) return null;
        Matcher matcher = SHARE_URL_PATTERN.matcher(text.trim());
        return matcher.find() ? matcher.group() : null;
    }

    private static Pair<String, Integer> parseId(String item) {
        Matcher matcher;

        matcher = BV_PATTERN.matcher(item);
        if (matcher.find()) {
            return new Pair<>(matcher.group(), TYPE_BVID);
        }

        matcher = AV_PATTERN.matcher(item);
        if (matcher.find()) {
            return new Pair<>(matcher.group(), TYPE_AVID);
        }

        matcher = CV_PATTERN.matcher(item);
        if (matcher.find()) {
            return new Pair<>(matcher.group(), TYPE_CVID);
        }

        matcher = UID_PATTERN.matcher(item);
        if (matcher.find()) {
            return new Pair<>(matcher.group(), TYPE_UID);
        }

        matcher = Pattern.compile("(https?|ftp|file)://[-A-Za-z0-9+&@#/%?=~_|!:,.;]+[-A-Za-z0-9+&@#/%=~_|]").matcher(item);
        if (matcher.find()) {
            return new Pair<>(matcher.group(), TYPE_WEB_URL);
        }

        return null;
    }
}
