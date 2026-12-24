package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.HiwearAnnouncementParser;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * HiWear 论坛（XenForo + ForumCopilot 插件）的公告读取接口。
 *
 * <p>公告以固定主题帖的形式发布，App 用官方 {@code forumcopilot.php} 的 {@code getThread}
 * 取首帖正文（BBCode 原文），再交给 {@link HiwearAnnouncementParser} 解析。
 * 该接口游客可读（{@code getConfig} 返回 {@code guestOkay:true}），不需要任何令牌，
 * 所以客户端不保存密钥，也不走 B 站的 Cookie —— 请求用独立的 OkHttpClient，
 * 避免响应里的 Set-Cookie 混进 B 站 Cookie 池。
 */
public final class HiwearAnnouncementApi {
    /** ForumCopilot 的统一入口（POST application/json）。 */
    public static final String ENDPOINT = "https://bbs.hiwear.net/forumcopilot.php";
    /** 公告帖主题 id（https://bbs.hiwear.net/threads/6055/）。 */
    public static final long ANNOUNCEMENT_TOPIC_ID = 6055L;

    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 12) BiliTerminal";
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    private static volatile OkHttpClient client;

    private HiwearAnnouncementApi() {
    }

    /** 读取最新公告（固定主题帖 6055 的首帖）。 */
    public static HiwearAnnouncement fetchLatest() throws IOException, JSONException {
        return fetch(ANNOUNCEMENT_TOPIC_ID);
    }

    /** 读取指定主题帖的首帖并按公告格式解析。 */
    public static HiwearAnnouncement fetch(long topicId) throws IOException, JSONException {
        JSONObject params = new JSONObject();
        params.put("topicId", topicId);
        params.put("startNum", 1);
        JSONObject payload = new JSONObject();
        payload.put("method", "getThread");
        payload.put("params", params);

        Request request = new Request.Builder()
                .url(ENDPOINT)
                .post(RequestBody.create(JSON, payload.toString()))
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .header("Referer", "https://bbs.hiwear.net/")
                .build();

        try (Response response = client().newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("公告接口 HTTP " + response.code());
            }
            ResponseBody responseBody = response.body();
            if (responseBody == null) throw new IOException("公告接口无响应内容");
            JSONObject json = new JSONObject(responseBody.string());
            if (!json.optBoolean("result", false)) {
                throw new IOException("公告接口失败：" + json.optString("resultText", "unknown"));
            }

            JSONArray posts = json.optJSONArray("posts");
            if (posts == null || posts.length() == 0) throw new IOException("公告帖没有正文");

            // 首帖（isFirstPost）才是公告本身，其余是回帖
            JSONObject firstPost = posts.optJSONObject(0);
            for (int i = 0; i < posts.length(); i++) {
                JSONObject post = posts.optJSONObject(i);
                if (post != null && post.optBoolean("isFirstPost", false)) {
                    firstPost = post;
                    break;
                }
            }
            if (firstPost == null) throw new IOException("公告帖没有可用的帖子");

            String content = firstPost.optString("content", "");
            long timestamp = firstPost.optLong("timestamp", json.optLong("timestamp", 0L));
            String topicTitle = json.optString("title", "");
            HiwearAnnouncement announcement = HiwearAnnouncementParser.parse(
                    topicId, topicTitle, content, timestamp);
            announcement.postId = firstPost.optLong("id", 0L);
            return announcement;
        }
    }

    private static OkHttpClient client() {
        if (client == null) {
            synchronized (HiwearAnnouncementApi.class) {
                if (client == null) {
                    client = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
                            .dns(new NetWorkUtil.Inet4Selector())
                            .retryOnConnectionFailure(false)
                            .connectTimeout(8, TimeUnit.SECONDS)
                            .readTimeout(12, TimeUnit.SECONDS)
                            .callTimeout(20, TimeUnit.SECONDS)
                            .build();
                }
            }
        }
        return client;
    }
}
