package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.HiwearAnnouncementParser;
import com.RobinNotBad.BiliClient.util.HiwearAttachmentDownloader;
import com.RobinNotBad.BiliClient.util.HiwearCookieJar;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Authenticator;
import okhttp3.Call;
import okhttp3.CookieJar;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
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
 *
 * <p>公告页另外提供 HiWear 账号登录（{@link #login} / {@link #logout}）：
 * 会话 Cookie 只存在 {@link HiwearCookieJar} 里，供需要登录才能访问的附件下载使用，
 * 与 B 站账号完全隔离。
 */
public final class HiwearAnnouncementApi {
    /** ForumCopilot 的统一入口（POST application/json）。 */
    public static final String ENDPOINT = "https://bbs.hiwear.net/forumcopilot.php";
    /** 公告帖主题 id（https://bbs.hiwear.net/threads/6087/）。 */
    public static final long ANNOUNCEMENT_TOPIC_ID = 6087L;
    /** 仅这些作者的帖子视为公告（按显示名书写；比较时忽略首尾空白与 ASCII 大小写）。 */
    public static final String[] ANNOUNCEMENT_AUTHORS = {
            "Qcumber100",
            "你滴勋宗",
            "紫色空灵_伊莲",
            "zisekongling",
            "一只毛子球",
            "跃迁信绪"
    };

    /** 每页楼层数（getThread 的 startNum..lastNum 范围）。 */
    private static final int PAGE_SIZE = 50;
    /** 安全上限，防止接口 totalPostNum 异常导致死循环；正常公告帖远小于 2000 楼。 */
    private static final int MAX_PAGES = 40;

    // 手动只读公告页（关于页入口）的有界读取口径：1 次元数据 + 最多 3 页尾部，最多展示 6 条。
    static final int MANUAL_PAGE_SIZE = 20;
    static final int MANUAL_MAX_PAGES = 3;
    static final int MAX_BYTES_PER_RESPONSE = 128 * 1024;
    static final int MAX_POST_CHARS = 8192;
    static final int MAX_RESULTS = 6;

    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 12) BiliTerminal";
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    /** 单飞行：同一时间只允许一个公告读取请求（自动检查 / 列表刷新 / 手动只读共用）。 */
    private static final AtomicBoolean IN_FLIGHT = new AtomicBoolean(false);
    /** 单飞行：同一时间只允许一个登录/退出请求。 */
    private static final AtomicBoolean LOGIN_IN_FLIGHT = new AtomicBoolean(false);
    /** 单飞行：同一时间只允许一个点赞两步确认流程。 */
    private static final AtomicBoolean REACTION_IN_FLIGHT = new AtomicBoolean(false);
    /** 单飞行：同一时间只允许一个用户资料请求。 */
    private static final AtomicBoolean PROFILE_IN_FLIGHT = new AtomicBoolean(false);
    static final String BUSY_MESSAGE = "公告请求正在进行，请稍后再试";

    private static volatile OkHttpClient client;

    private HiwearAnnouncementApi() {
    }

    /**
     * 作者是否在公告发布者名单内。
     *
     * <p>论坛实际返回的 username 是全小写的 {@code qcumber100}（白名单按显示名写成
     * {@code Qcumber100}），所以匹配时忽略首尾空白与 ASCII 字母大小写；但同形 Unicode
     * 字符（如土耳其无点 ı、开尔文符号 K、全角字母）不算匹配，避免被相似用户名冒充。
     */
    public static boolean isAllowedAuthor(String authorName) {
        if (authorName == null) return false;
        String value = authorName.trim();
        if (value.isEmpty()) return false;
        for (String allowed : ANNOUNCEMENT_AUTHORS) {
            if (sameForumName(allowed, value)) return true;
        }
        return false;
    }

    /** 逐字比较论坛用户名：只把 ASCII A-Z/a-z 视为同一字母，其它字符必须完全相同。 */
    private static boolean sameForumName(String allowed, String actual) {
        if (allowed.length() != actual.length()) return false;
        for (int i = 0; i < allowed.length(); i++) {
            char a = allowed.charAt(i);
            char b = actual.charAt(i);
            if (a == b) continue;
            if (asciiLower(a) != asciiLower(b)) return false;
        }
        return true;
    }

    private static char asciiLower(char c) {
        return (c >= 'A' && c <= 'Z') ? (char) (c + 32) : c;
    }

    /** 读取公告主题帖里所有白名单作者的公告，按时间倒序（最新在前）。 */
    public static List<HiwearAnnouncement> fetchAnnouncements() throws IOException, JSONException {
        return fetchAnnouncements(ANNOUNCEMENT_TOPIC_ID);
    }

    /**
     * 读取指定主题帖里所有白名单作者的公告，按时间倒序（最新在前）。
     * 单飞行：已有公告读取在跑时直接拒绝，避免自动检查与页面刷新同时发包。
     */
    public static List<HiwearAnnouncement> fetchAnnouncements(long topicId) throws IOException, JSONException {
        if (!IN_FLIGHT.compareAndSet(false, true)) throw new IOException(BUSY_MESSAGE);
        try {
            return fetchAnnouncementsInternal(topicId);
        } finally {
            IN_FLIGHT.set(false);
        }
    }

    /** 调用方据此区分「并发忙」与真实网络失败（并发忙不应计入自动检查失败次数）。 */
    public static boolean isBusyError(Throwable error) {
        return error instanceof IOException && BUSY_MESSAGE.equals(error.getMessage());
    }

    private static List<HiwearAnnouncement> fetchAnnouncementsInternal(long topicId)
            throws IOException, JSONException {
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
                announcement.likeCount = post.optInt("likeCount", 0);
                announcement.isLiked = post.optBoolean("isLiked", false);
                announcement.canLike = post.optBoolean("canLike", false);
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

    static final int MAX_ATTACHMENTS = 24;

    /**
     * 把 getThread 返回的楼层附件并入公告（跳过已删除/无文件名且无地址的空项，并按地址去重）。
     *
     * <p>附件白名单口径：只接受正整数附件 id、不超过 128MiB 的文件、非 HTML/多部分类型；
     * 接口给出的下载地址必须通过 {@link HiwearAttachmentDownloader#permittedAttachmentUrl}，
     * 不合规的地址直接丢弃并退回规范地址 {@code /attachments/{id}/}。
     */
    public static void appendPostAttachments(HiwearAnnouncement announcement, JSONArray array) {
        if (announcement == null || array == null) return;
        int added = 0;
        for (int i = 0; i < array.length() && i < MAX_ATTACHMENTS * 4; i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null || item.optBoolean("isDeleted", false)) continue;
            HiwearAnnouncement.Attachment attachment = new HiwearAnnouncement.Attachment();
            attachment.id = item.optString("id", "").trim();
            if (!attachment.id.matches("[1-9][0-9]{0,18}")) continue;
            attachment.name = item.optString("fileName", "");
            attachment.size = item.optLong("fileSize", 0L);
            if (attachment.size < 0 || attachment.size > HiwearAttachmentDownloader.MAX_BYTES) continue;
            String mime = item.optString("mimeType", "").trim().toLowerCase(java.util.Locale.ROOT);
            int semi = mime.indexOf(';');
            if (semi >= 0) mime = mime.substring(0, semi).trim();
            if (mime.isEmpty()) mime = "application/octet-stream";
            if (!mime.matches("[a-z0-9][a-z0-9.+_-]{0,63}/[a-z0-9][a-z0-9.+_-]{0,63}")
                    || mime.startsWith("multipart/") || mime.equals("text/html")
                    || mime.equals("application/xhtml+xml")) {
                continue;
            }
            attachment.mimeType = mime;
            attachment.url = item.optString("url", "").trim();
            if (!attachment.url.isEmpty()
                    && !HiwearAttachmentDownloader.permittedAttachmentUrl(
                            okhttp3.HttpUrl.parse(attachment.url), attachment.id)) {
                // 只认 bbs.hiwear.net/attachments/<id>；可疑地址不展示也不下载，退回规范地址
                attachment.url = "";
            }
            if (!attachment.url.isEmpty() && !attachment.url.startsWith("https://bbs.hiwear.net/")) {
                attachment.url = "";
            }
            attachment.thumbnailUrl = item.optString("thumbnailUrl", "");
            attachment.isImage = item.optBoolean("isImage", false) || mime.startsWith("image/");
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
            if (!duplicate && added < MAX_ATTACHMENTS) {
                announcement.attachments.add(0, attachment);
                added++;
            }
        }
    }

    /** 两步验证可选方式（login 返回 tfaRequired 时给出）。 */
    public static final class TfaProvider {
        public String id = "";
        public String title = "";
        public String description = "";
        public String type = "";
    }

    /** 登录结果：成功 / 需要两步验证 / 失败（带服务端提示）。 */
    public static final class LoginResult {
        public boolean success;
        public boolean tfaRequired;
        public String message = "";
        public String username = "";
        public String userId = "";
        public String providerId = "";
        public final List<TfaProvider> providers = new ArrayList<>();

        /** 提交验证码时使用的 provider：优先服务端触发的那个，否则第一个非 passkey 方式。 */
        public String codeProviderId() {
            if (providerId != null && !providerId.isEmpty()) return providerId;
            for (TfaProvider provider : providers) {
                if (provider != null && !"passkey".equalsIgnoreCase(provider.type)
                        && provider.id != null && !provider.id.isEmpty()) {
                    return provider.id;
                }
            }
            for (TfaProvider provider : providers) {
                if (provider != null && provider.id != null && !provider.id.isEmpty()) return provider.id;
            }
            return "";
        }

        /** 两步验证方式说明，例如「验证码验证器（totp）」。 */
        public String providerSummary() {
            StringBuilder sb = new StringBuilder();
            for (TfaProvider provider : providers) {
                if (provider == null) continue;
                String label = provider.title == null || provider.title.isEmpty() ? provider.id : provider.title;
                if (label == null || label.isEmpty()) continue;
                if (sb.length() > 0) sb.append(" / ");
                sb.append(label);
            }
            return sb.toString();
        }
    }

    /** 用 HiWear 用户名（或邮箱）和密码登录，成功后会话 Cookie 自动存进 {@link HiwearCookieJar}。 */
    public static LoginResult login(String loginname, String password) throws IOException, JSONException {
        return login(loginname, password, null, null);
    }

    /** 带两步验证码的登录；{@code tfaProvider} 为空时由服务端决定。单飞行：并发登录直接拒绝。 */
    public static LoginResult login(String loginname, String password, String tfaProvider, String tfaCode)
            throws IOException, JSONException {
        if (!LOGIN_IN_FLIGHT.compareAndSet(false, true)) {
            throw new IOException("登录请求正在进行，请稍后再试");
        }
        try {
            return loginAttempt(loginname, password, tfaProvider, tfaCode);
        } finally {
            LOGIN_IN_FLIGHT.set(false);
        }
    }

    private static LoginResult loginAttempt(String loginname, String password, String tfaProvider, String tfaCode)
            throws IOException, JSONException {
        String name = loginname == null ? "" : loginname.trim();
        JSONObject params = new JSONObject();
        params.put("loginname", name);
        params.put("password", password == null ? "" : password);
        params.put("remember", true);
        if (tfaCode != null && !tfaCode.trim().isEmpty()) {
            params.put("tfaCode", tfaCode.trim());
            if (tfaProvider != null && !tfaProvider.trim().isEmpty()) {
                params.put("tfaProvider", tfaProvider.trim());
            }
            // 两步验证通过后信任本机，避免后续每次下载都要重新验证
            params.put("trustDevice", true);
        }
        JSONObject payload = new JSONObject();
        payload.put("method", "login");
        payload.put("params", params);

        LoginResult result = parseLoginResult(post(payload));
        if (result.success && result.username.isEmpty()) result.username = name;
        return result;
    }

    /** 退出 HiWear 登录（服务端销毁会话；本地 Cookie 由调用方清除）。单飞行，不与登录并发。 */
    public static void logout() throws IOException, JSONException {
        if (!LOGIN_IN_FLIGHT.compareAndSet(false, true)) {
            throw new IOException("登录状态正在处理，请稍后再试");
        }
        try {
            JSONObject payload = new JSONObject();
            payload.put("method", "logout");
            payload.put("params", new JSONObject());
            post(payload);
        } finally {
            LOGIN_IN_FLIGHT.set(false);
        }
    }

    /** 点赞/取消点赞后的状态（likePost / unlikePost 返回）。 */
    public static final class LikeResult {
        public boolean liked;
        public int likeCount;
    }

    /** 公告接口 JSON POST 出口（单测可注入合成响应，生产走 {@link #post(JSONObject)}）。 */
    interface JsonTransport {
        JSONObject post(JSONObject payload) throws IOException, JSONException;
    }

    /**
     * 给公告点赞（reactionId=1「点赞」），两步确认：
     * <ol>
     *   <li>先 {@code getThread} 重查同一楼层，核对 post id / 楼层 / 作者 / 公告编号未变，
     *       且服务端 {@code isLiked} 与界面记录的旧状态一致、可点赞；</li>
     *   <li>再发一次 {@code likePost}，要求 {@code result=true}、{@code isLiked} 确实翻转、
     *       {@code likeCount} 为非负整数。</li>
     * </ol>
     * 任何一步不符都失败并要求刷新，不重试、不把未知结果当成功。
     */
    public static LikeResult likePost(HiwearAnnouncement announcement) throws IOException, JSONException {
        return setReaction("likePost", announcement);
    }

    /** 取消对公告楼层的点赞（同样是重查 + 单次提交的两步确认）。 */
    public static LikeResult unlikePost(HiwearAnnouncement announcement) throws IOException, JSONException {
        return setReaction("unlikePost", announcement);
    }

    private static LikeResult setReaction(String method, HiwearAnnouncement announcement)
            throws IOException, JSONException {
        if (!REACTION_IN_FLIGHT.compareAndSet(false, true)) {
            throw new IOException("点赞请求正在进行，请稍后再试");
        }
        try {
            return postReaction(payload -> post(payload), method, announcement);
        } finally {
            REACTION_IN_FLIGHT.set(false);
        }
    }

    static LikeResult postReaction(JsonTransport transport, String method, HiwearAnnouncement announcement)
            throws IOException, JSONException {
        boolean like = "likePost".equals(method);
        if (!like && !"unlikePost".equals(method)) throw new IOException("不支持的点赞操作");
        String number = announcement == null || announcement.number == null
                ? "" : announcement.number.trim();
        if (announcement == null || !announcement.formatValid || announcement.topicId != ANNOUNCEMENT_TOPIC_ID
                || announcement.postId <= 0 || announcement.floor <= 0 || announcement.floor > 10000000
                || !isAllowedAuthor(announcement.authorName) || number.isEmpty() || number.length() > 128) {
            throw new IOException("这条公告缺少可校验的身份信息，无法点赞");
        }

        // 第一步：重查同一楼层，确认公告身份与当前点赞状态
        JSONObject params = new JSONObject();
        params.put("topicId", announcement.topicId);
        params.put("startNum", announcement.floor);
        params.put("lastNum", announcement.floor);
        JSONObject payload = new JSONObject();
        payload.put("method", "getThread");
        payload.put("params", params);
        JSONObject post = verifiedPost(transport.post(payload), announcement);
        Object rawLiked = post.opt("isLiked");
        if (!(rawLiked instanceof Boolean)) throw new IOException("无法确认当前点赞状态，请刷新后重试");
        boolean serverLiked = (Boolean) rawLiked;
        boolean expectedBefore = !like;
        if (serverLiked != expectedBefore) throw new IOException("点赞状态已变化，请刷新后重试");
        if (!serverLiked && !Boolean.TRUE.equals(post.opt("canLike"))) {
            throw new IOException("当前账号暂不能给这条公告点赞");
        }

        // 第二步：只提交一次点赞/取消点赞，并核对方向与数量
        JSONObject reactionParams = new JSONObject();
        reactionParams.put("postId", String.valueOf(announcement.postId));
        if (like) reactionParams.put("reactionId", 1);
        JSONObject reaction = new JSONObject();
        reaction.put("method", method);
        reaction.put("params", reactionParams);
        JSONObject json = transport.post(reaction);
        if (!Boolean.TRUE.equals(json.opt("result"))) {
            String message = nonNull(json.optString("resultText", ""));
            if (message.isEmpty()) message = "点赞失败，请稍后重试";
            throw new IOException(message);
        }
        Object afterLiked = json.opt("isLiked");
        if (!(afterLiked instanceof Boolean) || ((Boolean) afterLiked) == expectedBefore) {
            throw new IOException("点赞结果未确认，请刷新后重试");
        }
        Object count = json.opt("likeCount");
        if (!(count instanceof Integer) || (Integer) count < 0) {
            throw new IOException("点赞结果异常，请刷新后重试");
        }
        LikeResult result = new LikeResult();
        result.liked = (Boolean) afterLiked;
        result.likeCount = (Integer) count;
        return result;
    }

    /**
     * 校验 getThread 返回的单个楼层确实是同一条公告（未删除、楼层/作者/编号一致）。
     * 返回该楼层 JSON，供点赞两步确认读取 isLiked/canLike。
     */
    static JSONObject verifiedPost(JSONObject response, HiwearAnnouncement expected)
            throws IOException, JSONException {
        if (expected == null || expected.number == null || expected.number.trim().isEmpty()) {
            throw new IOException("公告身份无效");
        }
        if (response == null || !Boolean.TRUE.equals(response.opt("result"))) {
            throw new IOException("公告查询被拒绝");
        }
        JSONArray posts = response.optJSONArray("posts");
        if (posts == null || posts.length() != 1) throw new IOException("公告楼层已变更，请刷新后重试");
        JSONObject post = posts.optJSONObject(0);
        if (post == null || post.optBoolean("isDeleted", false)
                || post.optLong("id", 0L) != expected.postId
                || post.optInt("position", 0) != expected.floor) {
            throw new IOException("公告楼层已变更，请刷新后重试");
        }
        String author = post.optString("authorName", "");
        if (!author.equals(expected.authorName) || !isAllowedAuthor(author)) {
            throw new IOException("公告发布人已变更，请刷新后重试");
        }
        String content = post.optString("content", "");
        if (content.length() > MAX_POST_CHARS) throw new IOException("公告内容过长，无法确认");
        HiwearAnnouncement parsed = HiwearAnnouncementParser.parse(
                expected.topicId, "", content, post.optLong("timestamp", 0L));
        if (!parsed.formatValid || !parsed.hasContent()
                || !expected.number.trim().equals(parsed.number)) {
            throw new IOException("公告内容已变更，请刷新后重试");
        }
        return post;
    }

    /** 解析 likePost / unlikePost 返回（isLiked / likeCount）。 */
    static LikeResult parseLikeResult(JSONObject json) {
        LikeResult result = new LikeResult();
        if (json == null) return result;
        result.liked = json.optBoolean("isLiked", false);
        result.likeCount = json.optInt("likeCount", 0);
        return result;
    }

    /** HiWear 用户的公开资料（getUserInfo 返回，游客可读）。 */
    public static final class UserInfo {
        public String id = "";
        public String username = "";
        public String iconUrl = "";
        /** 用户头衔/等级文案，例如 Lv2、SmartB。 */
        public String displayText = "";
        public int postCount = 0;
        public int trophyPoints = 0;
        /** 注册时间（毫秒）；0 表示未知。 */
        public long registrationTime = 0L;
        /** 最后活跃时间（毫秒）；0 表示未知或被隐私设置隐藏。 */
        public long lastActivityTime = 0L;
        public boolean isOnline = false;
    }

    /** 读取 HiWear 用户公开资料；优先按 userId 查，缺 userId 时按用户名查。单飞行保护。 */
    public static UserInfo getUserInfo(String username, String userId) throws IOException, JSONException {
        if (!PROFILE_IN_FLIGHT.compareAndSet(false, true)) {
            throw new IOException("资料请求正在进行，请稍后再试");
        }
        try {
            JSONObject params = new JSONObject();
            String id = nonNull(userId).trim();
            String name = nonNull(username).trim();
            if (!id.isEmpty()) params.put("userId", id);
            else if (!name.isEmpty()) params.put("username", name);
            else throw new IOException("缺少要查询的用户");
            JSONObject payload = new JSONObject();
            payload.put("method", "getUserInfo");
            payload.put("params", params);

            JSONObject json = post(payload);
            if (!json.optBoolean("result", false)) {
                String message = nonNull(json.optString("resultText", ""));
                if (message.isEmpty()) message = "获取用户资料失败";
                throw new IOException(message);
            }
            return parseUserInfo(json);
        } finally {
            PROFILE_IN_FLIGHT.set(false);
        }
    }

    /** 解析 getUserInfo 返回的用户资料（字段缺失时保留默认值）。 */
    static UserInfo parseUserInfo(JSONObject json) {
        UserInfo info = new UserInfo();
        if (json == null) return info;
        info.id = nonNull(json.optString("id", ""));
        info.username = nonNull(json.optString("username", ""));
        info.iconUrl = nonNull(json.optString("iconUrl", ""));
        info.displayText = nonNull(json.optString("displayText", ""));
        info.postCount = json.optInt("postCount", 0);
        info.trophyPoints = json.optInt("trophyPoints", 0);
        info.registrationTime = json.optLong("registrationTime", 0L);
        info.lastActivityTime = json.optLong("lastActivityTime", 0L);
        info.isOnline = json.optBoolean("isOnline", false);
        return info;
    }

    /** 解析 login 接口返回（顶部 result / tfaRequired / user 字段）。 */
    static LoginResult parseLoginResult(JSONObject json) {
        LoginResult result = new LoginResult();
        if (json == null) {
            result.message = "登录接口无响应";
            return result;
        }
        if (json.optBoolean("tfaRequired", false)) {
            result.tfaRequired = true;
            result.message = nonNull(json.optString("resultText", ""));
            result.providerId = nonNull(json.optString("providerId", ""));
            JSONArray providers = json.optJSONArray("providers");
            if (providers != null) {
                for (int i = 0; i < providers.length(); i++) {
                    JSONObject item = providers.optJSONObject(i);
                    if (item == null) continue;
                    TfaProvider provider = new TfaProvider();
                    provider.id = nonNull(item.optString("id", ""));
                    provider.title = nonNull(item.optString("title", ""));
                    provider.description = nonNull(item.optString("description", ""));
                    provider.type = nonNull(item.optString("type", "code"));
                    result.providers.add(provider);
                }
            }
            return result;
        }
        if (json.optBoolean("result", false)) {
            result.success = true;
            JSONObject user = json.optJSONObject("user");
            if (user != null) {
                result.username = nonNull(user.optString("username", ""));
                result.userId = nonNull(user.optString("id", ""));
                if (result.userId.isEmpty() && user.has("userId")) {
                    result.userId = nonNull(user.optString("userId", ""));
                }
            }
            return result;
        }
        result.message = nonNull(json.optString("resultText", ""));
        if (result.message.isEmpty()) result.message = "登录失败，请检查用户名和密码";
        return result;
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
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

        // 明确拒绝不重试：接口返回 result=false、HTTP 拒绝、503/408 都只尝试一次
        JSONObject json = post(payload);
        if (!json.optBoolean("result", false)) {
            throw new IOException("公告接口失败：" + json.optString("resultText", "unknown"));
        }
        return json;
    }

    /**
     * 向 ForumCopilot 入口发送一次 JSON POST，返回解析后的响应（不判断 result）。
     * 响应体按 {@link #MAX_BYTES_PER_RESPONSE} 边读边限流，不放任超大响应占用内存。
     */
    private static JSONObject post(JSONObject payload) throws IOException, JSONException {
        return post(client(), payload);
    }

    static JSONObject post(OkHttpClient transport, JSONObject payload) throws IOException, JSONException {
        Request request = new Request.Builder()
                .url(ENDPOINT)
                .post(RequestBody.create(JSON, payload.toString()))
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .header("Referer", "https://bbs.hiwear.net/")
                .build();

        try (Response response = transport.newCall(request).execute()) {
            if (response.code() != 200) {
                throw new IOException("公告接口 HTTP " + response.code());
            }
            ResponseBody responseBody = response.body();
            if (responseBody == null) throw new IOException("公告接口无响应内容");
            if (responseBody.contentLength() > MAX_BYTES_PER_RESPONSE) {
                throw new IOException("公告接口响应过大");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
            byte[] buffer = new byte[4096];
            try (InputStream in = responseBody.byteStream()) {
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (count > MAX_BYTES_PER_RESPONSE - out.size()) {
                        throw new IOException("公告接口响应过大");
                    }
                    out.write(buffer, 0, count);
                }
            }
            return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        }
    }

    // ---------------------------------------------------------------- 手动只读公告页兼容接口

    /** 手动只读加载的取消令牌（UI 线程只标状态，socket 取消放到工作线程）。 */
    public static final class Cancellation {
        private volatile boolean cancelled;
        private volatile Call call;

        /** Only marks state: safe on UI thread. */
        public void markCancelled() {
            cancelled = true;
        }

        /** Call only off the UI thread: socket/TLS cancellation can block. */
        public void cancelTransport() {
            Call running = call;
            if (running != null) {
                try {
                    running.cancel();
                } catch (RuntimeException ignored) {
                    // The cancellation flag still prevents any result or next page.
                }
            }
        }

        void check() throws IOException {
            if (cancelled || Thread.currentThread().isInterrupted()) throw new IOException("cancelled");
        }

        void attach(Call running) throws IOException {
            call = running;
            if (cancelled) {
                running.cancel();
                check();
            }
        }

        void detach() {
            call = null;
        }
    }

    /** 手动只读页的有界结果（最多 {@value #MAX_RESULTS} 条近期公告）。 */
    public static final class Result {
        public final List<HiwearAnnouncement> announcements;
        public final boolean limited;

        Result(List<HiwearAnnouncement> announcements, boolean limited) {
            this.announcements = Collections.unmodifiableList(announcements);
            this.limited = limited;
        }
    }

    /** 手动只读加载：匿名、有界、可取消（不携带任何账号 Cookie）。 */
    public static Result fetch(Cancellation stop) throws IOException, JSONException {
        stop.check();
        if (!IN_FLIGHT.compareAndSet(false, true)) throw new IOException("busy");
        try {
            return fetch(client(), stop);
        } finally {
            IN_FLIGHT.set(false);
        }
    }

    static Result fetch(OkHttpClient transport, Cancellation stop) throws IOException, JSONException {
        JSONObject first = request(transport, stop, 1, 1);
        int total = first.getInt("totalPostNum");
        // Invalid protocol must not become an empty successful page or unbounded arithmetic.
        if (total < 1 || total > 10000000) throw new IOException("invalid page bounds");
        List<HiwearAnnouncement> result = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        boolean limited = false;
        int end = total;
        for (int page = 0; page < MANUAL_MAX_PAGES && end > 0; page++) {
            stop.check();
            int start = Math.max(1, end - MANUAL_PAGE_SIZE + 1);
            JSONObject data = total == 1 ? first : request(transport, stop, start, end);
            JSONArray posts = data.getJSONArray("posts");
            if (posts.length() > MANUAL_PAGE_SIZE || posts.length() == 0) throw new IOException("invalid page");
            for (int i = 0; i < posts.length(); i++) {
                stop.check();
                JSONObject post = posts.getJSONObject(i);
                if (post.optBoolean("isDeleted", false)) continue;
                String author = post.optString("authorName", "");
                if (!isAllowedAuthor(author)) continue;
                long id = post.optLong("id", 0L);
                if (id <= 0 || !seen.add(id)) continue;
                String content = post.optString("content", "");
                if (content.length() > MAX_POST_CHARS) {
                    limited = true;
                    continue;
                }
                HiwearAnnouncement item = HiwearAnnouncementParser.parse(
                        ANNOUNCEMENT_TOPIC_ID, "", content, post.optLong("timestamp", 0L));
                if (!item.formatValid || !item.hasContent()) continue;
                item.postId = id;
                item.authorName = author;
                item.floor = post.optInt("position", 0);
                result.add(item);
            }
            end = start - 1;
        }
        Collections.sort(result, (a, b) -> {
            int time = Long.compare(b.timestamp, a.timestamp);
            if (time != 0) return time;
            int floor = Integer.compare(b.floor, a.floor);
            return floor != 0 ? floor : Long.compare(b.postId, a.postId);
        });
        limited |= end > 0 || result.size() > MAX_RESULTS;
        if (result.size() > MAX_RESULTS) result = new ArrayList<>(result.subList(0, MAX_RESULTS));
        stop.check();
        return new Result(result, limited);
    }

    private static JSONObject request(OkHttpClient transport, Cancellation stop, int start, int end)
            throws IOException, JSONException {
        stop.check();
        JSONObject parameters = new JSONObject();
        parameters.put("topicId", ANNOUNCEMENT_TOPIC_ID);
        parameters.put("startNum", start);
        parameters.put("lastNum", end);
        JSONObject body = new JSONObject();
        body.put("method", "getThread");
        body.put("params", parameters);
        Request query = new Request.Builder().url(ENDPOINT)
                .post(RequestBody.create(JSON, body.toString()))
                .header("Accept", "application/json")
                .header("User-Agent", "Re-BiliTerminal (manual announcement)")
                .build();
        Call call = transport.newCall(query);
        try {
            stop.attach(call);
            try (Response response = call.execute()) {
                // Refusals, redirects, malformed payloads: fail once; never try a different interface.
                if (!response.isSuccessful()) throw new IOException("HTTP " + response.code());
                ResponseBody responseBody = response.body();
                if (responseBody == null || responseBody.contentLength() > MAX_BYTES_PER_RESPONSE)
                    throw new IOException("oversize or empty response");
                byte[] buffer = new byte[4096];
                ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
                try (InputStream in = responseBody.byteStream()) {
                    int count;
                    while ((count = in.read(buffer)) != -1) {
                        stop.check();
                        if (count > MAX_BYTES_PER_RESPONSE - out.size()) throw new IOException("oversize response");
                        out.write(buffer, 0, count);
                    }
                }
                stop.check();
                JSONObject json = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
                if (!Boolean.TRUE.equals(json.opt("result"))) throw new IOException("request refused");
                return json;
            }
        } finally {
            stop.detach();
        }
    }

    static OkHttpClient.Builder anonymousClientBuilder() {
        return new OkHttpClient.Builder()
                .cookieJar(CookieJar.NO_COOKIES)
                .followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false)
                // The pinned OkHttp 3.12 still follows HTTP 503 Retry-After: 0 even when
                // connection retry is disabled. Stop refusals below RetryAndFollowUp.
                .addNetworkInterceptor(chain -> {
                    Response response = chain.proceed(chain.request());
                    if (!response.isSuccessful()) {
                        int code = response.code();
                        response.close();
                        throw new IOException("HTTP " + code);
                    }
                    return response;
                })
                .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS);
    }

    private static OkHttpClient client() {
        if (client == null) {
            synchronized (HiwearAnnouncementApi.class) {
                if (client == null) {
                    // 站点证书由 Let's Encrypt 新根 ISRG Root YR 签发，老设备系统 CA 库缺根
                    // 会报 Trust anchor for certification path not found，这里用「系统根 + 内置补根」
                    client = NetWorkUtil.applyExtraRoots(new OkHttpClient.Builder())
                            .cookieJar(HiwearCookieJar.get())
                            .authenticator(Authenticator.NONE)
                            .proxyAuthenticator(Authenticator.NONE)
                            .dns(new NetWorkUtil.Inet4Selector())
                            .protocols(Collections.singletonList(Protocol.HTTP_1_1))
                            .followRedirects(false)
                            .followSslRedirects(false)
                            .retryOnConnectionFailure(false)
                            // 固定版 OkHttp 3.12 遇到 503 Retry-After: 0 会无视 retryOff 再发一次；
                            // 在网络拦截器里直接拒绝 503/408，保证「明确拒绝不重试」。
                            .addNetworkInterceptor(chain -> {
                                Response response = chain.proceed(chain.request());
                                int code = response.code();
                                if (code == 503 || code == 408) {
                                    response.close();
                                    throw new IOException("公告接口暂不可用（HTTP " + code + "）");
                                }
                                return response;
                            })
                            .connectTimeout(12, TimeUnit.SECONDS)
                            .readTimeout(18, TimeUnit.SECONDS)
                            .callTimeout(40, TimeUnit.SECONDS)
                            .build();
                }
            }
        }
        return client;
    }
}
