package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;

import org.junit.Test;

/** HiWear 公告帖（ForumCopilot getThread 的首帖 BBCode）解析口径。 */
public class HiwearAnnouncementParserTest {

    private static final String SAMPLE = ""
            + "【公告】测试公告（请忽略）\n"
            + "\n"
            + "【公告类型】测试\n"
            + "【发布时间】2026-12-24\n"
            + "【发布人】Qcumber100\n"
            + "【适用版本】全部版本\n"
            + "【公告状态】测试\n"
            + "\n"
            + "[B]正文[/B]\n"
            + "这是一条测试公告，用来验证公告推送链路，看到请忽略。\n"
            + "\n"
            + "公告编号：20261224-01\n"
            + "最后更新：2026-12-24";

    @Test
    public void parsesFieldsAndStripsBbCode() {
        HiwearAnnouncement a = HiwearAnnouncementParser.parse(6055L, "Re：哔哩终端公告", SAMPLE, 1798095159000L);

        assertEquals(6055L, a.topicId);
        assertEquals("测试公告（请忽略）", a.title);
        assertEquals("测试", a.type);
        assertEquals("2026-12-24", a.publishTime);
        assertEquals("Qcumber100", a.author);
        assertEquals("全部版本", a.scope);
        assertEquals("测试", a.status);
        assertEquals("20261224-01", a.number);
        assertEquals("2026-12-24", a.updatedAt);
        assertEquals("正文\n这是一条测试公告，用来验证公告推送链路，看到请忽略。", a.body);
        assertTrue(a.hasContent());
        assertFalse(a.isEnded());
        assertEquals("n:20261224-01", a.readKey());
    }

    @Test
    public void detailTextKeepsMetadataBodyAndNumber() {
        HiwearAnnouncement a = HiwearAnnouncementParser.parse(6055L, "", SAMPLE, 0L);
        String text = a.toDetailText();

        assertTrue(text.startsWith("【测试】  适用版本：全部版本\n"));
        assertTrue(text.contains("发布时间：2026-12-24"));
        assertTrue(text.contains("发布人：Qcumber100"));
        assertTrue(text.contains("公告状态：测试"));
        assertTrue(text.contains("正文\n这是一条测试公告"));
        assertTrue(text.endsWith("公告编号：20261224-01\n最后更新：2026-12-24"));
    }

    @Test
    public void acceptsHalfWidthColonsAndColonStyleFields() {
        String raw = "【公告类型】: 版本更新\n"
                + "【适用版本】: 1.5.2 及以上\n"
                + "公告编号: 20261224-02\n"
                + "最后更新: 2026-12-25\n"
                + "\n"
                + "修复了一些问题";
        HiwearAnnouncement a = HiwearAnnouncementParser.parse(6055L, "Re：哔哩终端公告", raw, 0L);

        assertEquals("版本更新", a.type);
        assertEquals("1.5.2 及以上", a.scope);
        assertEquals("20261224-02", a.number);
        assertEquals("2026-12-25", a.updatedAt);
        assertEquals("修复了一些问题", a.body);
        // 正文里没写【公告】标题，回退到去掉 Re 前缀的帖子标题
        assertEquals("哔哩终端公告", a.title);
    }

    @Test
    public void skipsPasteArtifactAndUnknownBracketsSurvive() {
        String raw = "text\n"
                + "【公告】紧急通知\n"
                + "\n"
                + "请勿使用 [某个未知标记] 的版本\n"
                + "[列表]\n"
                + "[*]第一条\n"
                + "[*]第二条\n"
                + "[URL=https://bbs.hiwear.net/]论坛[/URL]\n"
                + "[IMG]https://bbs.hiwear.net/a.png[/IMG]\n"
                + "\n"
                + "公告编号：20261224-03";
        HiwearAnnouncement a = HiwearAnnouncementParser.parse(6055L, "Re：公告", raw, 0L);

        assertEquals("紧急通知", a.title);
        assertTrue(a.body.contains("请勿使用 [某个未知标记] 的版本"));
        assertTrue(a.body.contains("第一条"));
        assertTrue(a.body.contains("第二条"));
        assertTrue(a.body.contains("论坛"));
        assertTrue(a.body.contains("[图片]"));
        assertFalse(a.body.contains("[URL"));
        assertFalse(a.body.contains("[IMG"));
        assertFalse(a.body.contains("[*]"));
    }

    @Test
    public void endedStatusIsRecognized() {
        String raw = "【公告状态】已结束\n\n历史公告";
        HiwearAnnouncement a = HiwearAnnouncementParser.parse(6055L, "", raw, 0L);
        assertTrue(a.isEnded());
    }

    @Test
    public void emptyOrNullContentDoesNotThrow() {
        HiwearAnnouncement a = HiwearAnnouncementParser.parse(6055L, null, null, 0L);
        assertEquals("", a.body);
        assertEquals("", a.title);
        assertFalse(a.hasContent());
        assertTrue(a.readKey().startsWith("h:6055:"));
    }
}
