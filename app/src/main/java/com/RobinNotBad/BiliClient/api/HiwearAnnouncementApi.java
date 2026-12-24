package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.HiwearAnnouncementParser;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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
 * <p>公告以公告主题帖（{@value #ANNOUNCEMENT_TOPIC_ID}）里的楼层发布，只有
 * {@link #ANNOUNCEMENT_AUTHORS} 名单中的作者发布的帖子才算公告，其他回帖一律过滤。
 * App 用官方 {@code forumcopilot.php} 的 {@code getThread} 分页取全部楼层（BBCode 原文），
 * 再逐条交给 {@link HiwearAnnouncementParser} 解析。
 * 该接口游客可读（{@code getConfig} 返回 {@code guestOkay:true}），不需要任何令牌，
 * 所以客户端不保存密钥，也不走 B 站的 Cookie —— 请求用独立的 OkHttpClient，
 * 避免响应里的 Set-Cookie 混进 B 站 Cookie 池。
 */
public final class HiwearAnnouncementApi {
    /** ForumCopilot 的统一入口（POST application/json）。 */
    public static final String ENDPOINT = "https://bbs.hiwear.net/forumcopilot.php";
    /** 公告帖主题 id（https://bbs.hiwear.net/threads/6055/）。 */
    public static final long ANNOUNCEMENT_TOPIC_ID = 6055L;
    /** 仅这些作者的帖子视为公告（比较时忽略大小写与首尾空白）。 */
    public static final String[] ANNOUNCEMENT_AUTHORS = {
            "Qcumber100",
            "你滴勋宗",
            "紫色空灵_伊莲",
            "一只毛子球",
            "跃迁信绪"
    };

    /** 每次 getThread 请求的楼层范围大小。 */
    private static final int PAGE_SIZE = 50;
    /** 最多翻多少页，防止接口异常返回导致死循环（公告帖远小于此规模）。 */
    private static final int MAX_PAGES = 10;

    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 12) BiliTerminal";
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    private static volatile OkHttpClient client;

    private HiwearAnnouncementApi() {
    }

    /** 作者是否在公告发布者名单内（忽略大小写与首尾空白）。 */
    public static boolean isAllowedAuthor(String authorName) {
        if (authorName == null) return false;
        String name = authorName.trim();
        if (name.isEmpty()) return false;
        for (String allowed : ANNOUNCEMENT_AUTHORS) {
            if (allowed.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    /** 读取公告主题帖里所有白名单作者的公告，按时间倒序（最新在前）。 */
    public static List<HiwearAnnouncement> fetchAnnouncements() throws IOException, JSONException {
        return fetchAnnouncements(ANNOUNCEMENT_TOPIC_ID);
    }

    /** 读取指定主题帖里所有白名单作者的公告，按时间倒序（最新在前）。 */
    public static List<HiwearAnnouncement> fetchAnnouncements(long topicId) throws IOException, JSONException {
        List<HiwearAnnouncement> result = new ArrayList<>();
        Set<Long> seenPostIds = new HashSet<>();
        String topicTitle = "";
        int start = 1;
        int total = 0;

        for (int page = 0; page < MAX_PAGES; page++) {
            JSONObject json = requestThread(topicId, start, start + PAGE_SIZE - 1);
            if (topicTitle.isEmpty()) topicTitle = json.optString("title", "");
            total = json.optInt("totalPostNum", total);

            JSONArray posts = json.optJSONArray("posts");
            if (posts == null || posts.length() == 0) break;

            for (int i = 0; i < posts.length(); i++) {
                JSONObject post = posts.optJSONObject(i);
                if (post == null || post.optBoolean("isDeleted", false)) continue;
                String author = post.optString("authorName", "");
                if (!isAllowedAuthor(author)) continue;

                long postId = post.optLong("id", 0L);
                if (postId > 0 && !seenPostIds.add(postId)) continue;

                String content = post.optString("content", "");
                long timestamp = post.optLong("timestamp", json.optLong("timestamp", 0L));
                HiwearAnnouncement announcement = HiwearAnnouncementParser.parse(
                        topicId, topicTitle, content, timestamp);
                announcement.postId = postId;
                announcement.authorName = author;
                announcement.floor = post.optInt("position", 0);
                appendPostAttachments(announcement, post.optJSONArray("attachments"));
                if (announcement.formatValid && announcement.hasContent()) result.add(announcement);
            }

            start += posts.length();
            // getThread 的 startNum/lastNum 是楼层序号（首楼为 1），不是偏移量
            if (total <= 0 || start > total) break;
        }

        sortNewestFirst(result);
        return result;
    }

    /** 最新一条公告（没有可展示的公告时抛 IOException）。 */
    public static HiwearAnnouncement fetchLatest() throws IOException, JSONException {
        return fetchLatest(ANNOUNCEMENT_TOPIC_ID);
    }

    /** 指定主题帖的最新一条公告。 */
    public static HiwearAnnouncement fetchLatest(long topicId) throws IOException, JSONException {
        return fetch(topicId);
    }

    /** 读取指定主题帖的最新公告（保留旧入口，内部同样按白名单过滤）。 */
    public static HiwearAnnouncement fetch(long topicId) throws IOException, JSONException {
        List<HiwearAnnouncement> list = fetchAnnouncements(topicId);
        if (list.isEmpty()) throw new IOException("公告帖里没有可展示的公告");
        return list.get(0);
    }

    /** 把 getThread 返回的楼层附件并入公告（跳过已删除/无文件名且无地址的空项，并按地址去重）。 */
    public static void appendPostAttachments(HiwearAnnouncement announcement, JSONArray array) {
        if (announcement == null || array == null) return;
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            HiwearAnnouncement.Attachment attachment = new HiwearAnnouncement.Attachment();
            attachment.id = item.optString("id", "");
            attachment.name = item.optString("fileName", "");
            attachment.size = item.optLong("fileSize", 0L);
            attachment.url = item.optString("url", "");
            attachment.thumbnailUrl = item.optString("thumbnailUrl", "");
            attachment.isImage = item.optBoolean("isImage", false);
            String mime = item.optString("mimeType", "");
            if (mime.startsWith("image/")) attachment.isImage = true;
            if (attachment.downloadUrl().isEmpty() && attachment.name.isEmpty()) continue;
            boolean duplicate = false;
            for (HiwearAnnouncement.Attachment existing : announcement.attachments) {
                if (existing == null) continue;
                if (!attachment.id.isEmpty() && attachment.id.equals(existing.id)) {
                    duplicate = true;
                    break;
                }
                String a = existing.downloadUrl();
                String b = attachment.downloadUrl();
                if (!a.isEmpty() && a.equals(b)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) announcement.attachments.add(0, attachment);
        }
    }

    /** 按发布时间倒序；时间相同按楼层倒序，保证新公告总在最前。 */
    static void sortNewestFirst(List<HiwearAnnouncement> list) {
        Collections.sort(list, new Comparator<HiwearAnnouncement>() {
            @Override
            public int compare(HiwearAnnouncement a, HiwearAnnouncement b) {
                int byTime = Long.compare(b.timestamp, a.timestamp);
                if (byTime != 0) return byTime;
                int byFloor = Integer.compare(b.floor, a.floor);
                if (byFloor != 0) return byFloor;
                return Long.compare(b.postId, a.postId);
            }
        });
    }

    private static JSONObject requestThread(long topicId, int startNum, int lastNum)
            throws IOException, JSONException {
        JSONObject params = new JSONObject();
        params.put("topicId", topicId);
        params.put("startNum", startNum);
        params.put("lastNum", lastNum);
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
            return json;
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
