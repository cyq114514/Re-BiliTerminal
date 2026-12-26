package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.io.InputStream;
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
        // 与论坛用户名逐字一致才算白名单（防大小写/空白变体冒充）
        assertTrue(!HiwearAnnouncementApi.isAllowedAuthor("qcumber100"));
        assertTrue(!HiwearAnnouncementApi.isAllowedAuthor("  QCUMBER100  "));
        assertTrue(!HiwearAnnouncementApi.isAllowedAuthor("ZiseKongLing"));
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
}
