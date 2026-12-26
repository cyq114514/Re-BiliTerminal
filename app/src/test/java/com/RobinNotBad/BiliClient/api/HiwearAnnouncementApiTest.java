package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.HiwearAttachmentDownloader;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

import java.util.ArrayList;
import java.util.List;

/** 公告作者白名单、公告列表排序口径与 HiWear 登录返回解析。 */
@RunWith(RobolectricTestRunner.class)
public class HiwearAnnouncementApiTest {

    @Test
    public void whitelistAcceptsTheSixAnnouncementAuthors() {
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("Qcumber100"));
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("你滴勋宗"));
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("紫色空灵_伊莲"));
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("zisekongling"));
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("一只毛子球"));
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("跃迁信绪"));
        // 论坛实际返回小写 qcumber100，必须能匹配上白名单里的显示名 Qcumber100
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("qcumber100"));
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("  QCUMBER100  "));
        assertTrue(HiwearAnnouncementApi.isAllowedAuthor("ZiseKongLing"));
        // 但仍拒绝非白名单账号
        assertFalse(HiwearAnnouncementApi.isAllowedAuthor("ssansb"));
        assertFalse(HiwearAnnouncementApi.isAllowedAuthor(""));
    }

    @Test
    public void announcementTopicPointsToNewThread() {
        assertEquals(6087L, HiwearAnnouncementApi.ANNOUNCEMENT_TOPIC_ID);
    }

    @Test
    public void bundledRootsIncludeLetsEncryptNewRootYr() throws Exception {
        //bbs.hiwear.net 现用 Let's Encrypt 新根（Root YR 交叉签名）签发，系统 CA 库缺根的老设备
        //靠内置补根完成握手；缺了这份资源老设备会报 Trust anchor for certification path not found
        InputStream yr = RuntimeEnvironment.getApplication().getResources().openRawResource(R.raw.isrg_root_yr);
        try {
            X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(yr);
            assertTrue(cert.getSubjectX500Principal().getName().contains("Root YR"));
            //交叉签名证书由 ISRG Root X1 签发，本身就是可作信任锚的根公钥
            assertTrue(cert.getIssuerX500Principal().getName().contains("ISRG Root X1"));
        } finally {
            yr.close();
        }
        InputStream x1 = RuntimeEnvironment.getApplication().getResources().openRawResource(R.raw.isrg_root_x1);
        try {
            assertTrue(CertificateFactory.getInstance("X.509").generateCertificate(x1) instanceof X509Certificate);
        } finally {
            x1.close();
        }
    }

    @Test
    public void whitelistRejectsOtherReplies() {
        assertFalse(HiwearAnnouncementApi.isAllowedAuthor("ssansb"));
        assertFalse(HiwearAnnouncementApi.isAllowedAuthor("你滴勋宗小号"));
        assertFalse(HiwearAnnouncementApi.isAllowedAuthor(""));
        assertFalse(HiwearAnnouncementApi.isAllowedAuthor("   "));
        assertFalse(HiwearAnnouncementApi.isAllowedAuthor(null));
    }

    @Test
    public void sortsNewestFirstWithFloorTieBreak() {
        List<HiwearAnnouncement> list = new ArrayList<>();
        HiwearAnnouncement older = announcement(1L, 100L, 1);
        HiwearAnnouncement newer = announcement(2L, 300L, 5);
        HiwearAnnouncement newerLowerFloor = announcement(3L, 300L, 2);
        list.add(older);
        list.add(newerLowerFloor);
        list.add(newer);

        HiwearAnnouncementApi.sortNewestFirst(list);

        assertEquals(2L, list.get(0).postId);
        assertEquals(3L, list.get(1).postId);
        assertEquals(1L, list.get(2).postId);
    }

    @Test
    public void parsesLoginSuccess() throws Exception {
        JSONObject json = new JSONObject(
                "{\"result\":true,\"user\":{\"id\":\"6339\",\"username\":\"qcumber100\"}}");
        HiwearAnnouncementApi.LoginResult result = HiwearAnnouncementApi.parseLoginResult(json);
        assertTrue(result.success);
        assertFalse(result.tfaRequired);
        assertEquals("qcumber100", result.username);
        assertEquals("6339", result.userId);
    }

    @Test
    public void parsesLoginFailureMessage() throws Exception {
        JSONObject json = new JSONObject("{\"result\":false,\"resultText\":\"请求的用户未找到。\"}");
        HiwearAnnouncementApi.LoginResult result = HiwearAnnouncementApi.parseLoginResult(json);
        assertFalse(result.success);
        assertFalse(result.tfaRequired);
        assertEquals("请求的用户未找到。", result.message);
    }

    @Test
    public void parsesTwoFactorRequiredAndPicksCodeProvider() throws Exception {
        JSONObject json = new JSONObject("{\"result\":false,\"tfaRequired\":true,"
                + "\"providers\":[{\"id\":\"passkey\",\"title\":\"通行密钥\",\"type\":\"passkey\"},"
                + "{\"id\":\"totp\",\"title\":\"验证器应用\",\"type\":\"code\"}],"
                + "\"providerId\":\"\"}");
        HiwearAnnouncementApi.LoginResult result = HiwearAnnouncementApi.parseLoginResult(json);
        assertFalse(result.success);
        assertTrue(result.tfaRequired);
        assertEquals(2, result.providers.size());
        assertEquals("totp", result.codeProviderId());
        assertTrue(result.providerSummary().contains("通行密钥"));
        assertTrue(result.providerSummary().contains("验证器应用"));
    }

    @Test
    public void parsesLikeAndUnlikeResults() throws Exception {
        HiwearAnnouncementApi.LikeResult like = HiwearAnnouncementApi.parseLikeResult(
                new JSONObject("{\"result\":true,\"isLiked\":true,\"likeCount\":12,"
                        + "\"visitorReactionId\":1}"));
        assertTrue(like.liked);
        assertEquals(12, like.likeCount);

        HiwearAnnouncementApi.LikeResult unlike = HiwearAnnouncementApi.parseLikeResult(
                new JSONObject("{\"result\":true,\"isLiked\":false,\"likeCount\":11}"));
        assertFalse(unlike.liked);
        assertEquals(11, unlike.likeCount);
    }

    @Test
    public void parsesUserInfoProfile() throws Exception {
        HiwearAnnouncementApi.UserInfo info = HiwearAnnouncementApi.parseUserInfo(
                new JSONObject("{\"result\":true,\"id\":\"6339\",\"username\":\"qcumber100\","
                        + "\"iconUrl\":\"https://bbs.hiwear.net/data/avatars/m/6/6339.jpg\","
                        + "\"displayText\":\"Lv2\",\"postCount\":7,\"trophyPoints\":3,"
                        + "\"registrationTime\":1797217672000,\"lastActivityTime\":1798126660000,"
                        + "\"isOnline\":true}"));
        assertEquals("6339", info.id);
        assertEquals("qcumber100", info.username);
        assertEquals("https://bbs.hiwear.net/data/avatars/m/6/6339.jpg", info.iconUrl);
        assertEquals("Lv2", info.displayText);
        assertEquals(7, info.postCount);
        assertEquals(3, info.trophyPoints);
        assertEquals(1797217672000L, info.registrationTime);
        assertEquals(1798126660000L, info.lastActivityTime);
        assertTrue(info.isOnline);
    }

    private static HiwearAnnouncement announcement(long postId, long timestamp, int floor) {
        HiwearAnnouncement a = new HiwearAnnouncement();
        a.postId = postId;
        a.timestamp = timestamp;
        a.floor = floor;
        return a;
    }

    private static HiwearAnnouncement likeTarget() {
        HiwearAnnouncement a = new HiwearAnnouncement();
        a.topicId = HiwearAnnouncementApi.ANNOUNCEMENT_TOPIC_ID;
        a.postId = 34807L;
        a.floor = 2;
        a.authorName = "Qcumber100";
        a.number = "20261224-01";
        a.title = "测试";
        a.body = "正文";
        a.type = HiwearAnnouncement.TYPE_IMPORTANT;
        a.formatValid = true;
        return a;
    }

    private static final String LIKE_CONTENT =
            "【公告】测试\n【公告类型】重要公告\n正文\n公告编号：20261224-01";

    private static JSONObject threadResponse(boolean liked, boolean canLike) throws org.json.JSONException {
        JSONObject post = new JSONObject()
                .put("id", 34807).put("position", 2).put("authorName", "Qcumber100")
                .put("timestamp", 123).put("content", LIKE_CONTENT)
                .put("isLiked", liked).put("canLike", canLike);
        return new JSONObject().put("result", true).put("posts", new JSONArray().put(post));
    }

    @Test
    public void likeRechecksFloorThenSubmitsExactlyOnce() throws Exception {
        HiwearAnnouncement target = likeTarget();
        List<JSONObject> requests = new ArrayList<>();
        HiwearAnnouncementApi.JsonTransport fake = payload -> {
            requests.add(payload);
            if ("getThread".equals(payload.optString("method"))) {
                JSONObject params = payload.getJSONObject("params");
                assertEquals(6087L, params.getLong("topicId"));
                assertEquals(2, params.getInt("startNum"));
                assertEquals(2, params.getInt("lastNum"));
                return threadResponse(false, true);
            }
            JSONObject params = payload.getJSONObject("params");
            assertEquals("34807", params.getString("postId"));
            assertEquals(1, params.getInt("reactionId"));
            return new JSONObject().put("result", true).put("isLiked", true).put("likeCount", 5);
        };

        HiwearAnnouncementApi.LikeResult result =
                HiwearAnnouncementApi.postReaction(fake, "likePost", target);
        assertTrue(result.liked);
        assertEquals(5, result.likeCount);
        assertEquals(2, requests.size());
        assertEquals("getThread", requests.get(0).getString("method"));
        assertEquals("likePost", requests.get(1).getString("method"));
    }

    @Test
    public void unlikeRequiresServerAlreadyLikedAndFlippedResult() throws Exception {
        HiwearAnnouncement target = likeTarget();
        List<JSONObject> requests = new ArrayList<>();
        HiwearAnnouncementApi.JsonTransport fake = payload -> {
            requests.add(payload);
            if ("getThread".equals(payload.optString("method"))) return threadResponse(true, false);
            JSONObject params = payload.getJSONObject("params");
            assertFalse(params.has("reactionId"));
            return new JSONObject().put("result", true).put("isLiked", false).put("likeCount", 4);
        };
        HiwearAnnouncementApi.LikeResult result =
                HiwearAnnouncementApi.postReaction(fake, "unlikePost", target);
        assertFalse(result.liked);
        assertEquals(4, result.likeCount);
        assertEquals(2, requests.size());
    }

    @Test
    public void likeStopsWhenServerStateChangedWithoutSubmitting() throws Exception {
        HiwearAnnouncement target = likeTarget();
        List<JSONObject> requests = new ArrayList<>();
        HiwearAnnouncementApi.JsonTransport fake = payload -> {
            requests.add(payload);
            return threadResponse(true, true); // 服务端已经赞过：与界面记录的未赞不一致
        };
        try {
            HiwearAnnouncementApi.postReaction(fake, "likePost", target);
            org.junit.Assert.fail("状态不一致时应停止，不能再发 likePost");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("状态已变化"));
        }
        assertEquals("只允许一次重查，不能再提交点赞", 1, requests.size());
    }

    @Test
    public void likeRejectsUnconfirmedResultAndNeverRetries() throws Exception {
        HiwearAnnouncement target = likeTarget();
        List<JSONObject> requests = new ArrayList<>();
        HiwearAnnouncementApi.JsonTransport refusal = payload -> {
            requests.add(payload);
            if ("getThread".equals(payload.optString("method"))) return threadResponse(false, true);
            return new JSONObject().put("result", false).put("resultText", "不能点赞");
        };
        try {
            HiwearAnnouncementApi.postReaction(refusal, "likePost", target);
            org.junit.Assert.fail("result=false 应失败");
        } catch (IOException expected) {
            assertEquals("不能点赞", expected.getMessage());
        }
        assertEquals(2, requests.size());

        List<JSONObject> flipped = new ArrayList<>();
        HiwearAnnouncementApi.JsonTransport notFlipped = payload -> {
            flipped.add(payload);
            if ("getThread".equals(payload.optString("method"))) return threadResponse(false, true);
            // 返回 result=true 但 isLiked 没有翻转：同样不能当成功
            return new JSONObject().put("result", true).put("isLiked", false).put("likeCount", 5);
        };
        try {
            HiwearAnnouncementApi.postReaction(notFlipped, "likePost", target);
            org.junit.Assert.fail("isLiked 未翻转应失败");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("未确认"));
        }
        assertEquals(2, flipped.size());
    }

    @Test
    public void verifiedPostRejectsTamperedIdentity() throws Exception {
        HiwearAnnouncement target = likeTarget();
        assertTrue(HiwearAnnouncementApi.verifiedPost(threadResponse(false, true), target) != null);

        JSONObject changedNumber = new JSONObject().put("result", true).put("posts", new JSONArray().put(
                new JSONObject().put("id", 34807).put("position", 2).put("authorName", "Qcumber100")
                        .put("content", LIKE_CONTENT.replace("20261224-01", "20261224-02"))));
        assertRejected(changedNumber, target);

        JSONObject impersonated = new JSONObject().put("result", true).put("posts", new JSONArray().put(
                new JSONObject().put("id", 34807).put("position", 2).put("authorName", "qcumber100")
                        .put("content", LIKE_CONTENT)));
        assertRejected(impersonated, target);

        JSONObject wrongFloor = new JSONObject().put("result", true).put("posts", new JSONArray().put(
                new JSONObject().put("id", 34807).put("position", 3).put("authorName", "Qcumber100")
                        .put("content", LIKE_CONTENT)));
        assertRejected(wrongFloor, target);

        JSONObject deleted = new JSONObject().put("result", true).put("posts", new JSONArray().put(
                new JSONObject().put("id", 34807).put("position", 2).put("authorName", "Qcumber100")
                        .put("content", LIKE_CONTENT).put("isDeleted", true)));
        assertRejected(deleted, target);

        assertRejected(new JSONObject().put("result", true).put("posts", new JSONArray()), target);
    }

    private static void assertRejected(JSONObject response, HiwearAnnouncement target) throws Exception {
        try {
            HiwearAnnouncementApi.verifiedPost(response, target);
            org.junit.Assert.fail("被篡改/不匹配的楼层必须拒绝");
        } catch (IOException expected) {
            // expected
        }
    }

    @Test
    public void postRejectsOversizeResponseAndExplicitHttpFailureWithoutRetry() throws Exception {
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < HiwearAnnouncementApi.MAX_BYTES_PER_RESPONSE + 10; i++) big.append('x');
        AtomicInteger calls = new AtomicInteger();
        OkHttpClient oversized = new OkHttpClient.Builder().addInterceptor(chain -> {
            calls.incrementAndGet();
            return new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request())
                    .code(200).message("fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"), big.toString())).build();
        }).build();
        try {
            HiwearAnnouncementApi.post(oversized, new JSONObject());
            org.junit.Assert.fail("超大响应应被拒绝");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("过大"));
        }
        assertEquals(1, calls.get());

        AtomicInteger denied = new AtomicInteger();
        OkHttpClient refused = new OkHttpClient.Builder().addInterceptor(chain -> {
            denied.incrementAndGet();
            return new Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request())
                    .code(503).message("fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"), "{}")).build();
        }).build();
        try {
            HiwearAnnouncementApi.post(refused, new JSONObject());
            org.junit.Assert.fail("HTTP 503 应直接失败");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("503"));
        }
        assertEquals("明确拒绝不重试", 1, denied.get());
    }

    @Test
    public void postAttachmentsEnforceWhitelistSizeAndMime() throws Exception {
        HiwearAnnouncement a = new HiwearAnnouncement();
        JSONArray array = new JSONArray();
        array.put(new JSONObject().put("id", "8857").put("fileName", "4.8.apk")
                .put("fileSize", 70107).put("mimeType", "application/vnd.android.package-archive")
                .put("url", "https://evil.example/4.8.apk"));
        array.put(new JSONObject().put("id", "8858").put("fileName", "page.html")
                .put("fileSize", 100).put("mimeType", "text/html").put("url", ""));
        array.put(new JSONObject().put("id", "8859").put("fileName", "huge.zip")
                .put("fileSize", HiwearAttachmentDownloader.MAX_BYTES + 1)
                .put("mimeType", "application/zip").put("url", ""));
        array.put(new JSONObject().put("id", "abc").put("fileName", "bad.apk")
                .put("fileSize", 100).put("mimeType", "application/vnd.android.package-archive")
                .put("url", ""));
        HiwearAnnouncementApi.appendPostAttachments(a, array);

        assertEquals(1, a.attachments.size());
        HiwearAnnouncement.Attachment att = a.attachments.get(0);
        assertEquals("8857", att.id);
        assertTrue("可疑直链应被丢弃", att.url.isEmpty());
        assertEquals("https://bbs.hiwear.net/attachments/8857/", att.downloadUrl());
        assertEquals("application/vnd.android.package-archive", att.mimeType);
    }

}
