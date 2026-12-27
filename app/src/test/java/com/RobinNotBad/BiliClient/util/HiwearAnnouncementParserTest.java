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
        assertTrue(a.formatValid);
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
    public void detailTextOmitsPublisherFallbackWhenNoticeHasNoSignature() {
        HiwearAnnouncement a = HiwearAnnouncementParser.parse(6055L, "",
                "【公告】合成附件\n合成公开正文\n公告编号：FIXTURE-1\n最后更新：FIXTURE-END", 0L);
        a.authorName = "Qcumber100";

        assertEquals("Qcumber100", a.displayAuthor());
        String text = a.toDetailText();
        assertFalse(text.contains("发布人："));
        assertFalse(text.contains("Qcumber100"));
        assertTrue(text.contains("合成公开正文"));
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
        // 缺【公告】标题行，不认作公告格式
        assertFalse(a.formatValid);
    }

    @Test
    public void rejectsOrdinaryPostsThatDoNotMatchAnnouncementFormat() {
        // 白名单作者的普通回帖：有字段但缺「【公告】标题」和「公告编号」
        HiwearAnnouncement noTitle = HiwearAnnouncementParser.parse(
                6055L, "Re：公告帖", "【公告类型】版本更新\n\n大家好，今天更新了 1.6.2", 0L);
        assertFalse(noTitle.formatValid);

        // 有标题但没有公告编号
        HiwearAnnouncement noNumber = HiwearAnnouncementParser.parse(
                6055L, "", "【公告】临时通知\n\n今晚维护", 0L);
        assertFalse(noNumber.formatValid);

        // 只有编号，缺【公告】标题行
        HiwearAnnouncement noMarker = HiwearAnnouncementParser.parse(
                6055L, "", "随便聊聊\n\n公告编号：20261224-99", 0L);
        assertFalse(noMarker.formatValid);

        // 完整格式：半角冒号字段 + 【公告】标题行 + 公告编号
        HiwearAnnouncement valid = HiwearAnnouncementParser.parse(6055L, "",
                "【公告】版本更新\n【公告类型】: 版本更新\n公告编号: 20261224-02\n\n修复问题", 0L);
        assertTrue(valid.formatValid);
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
    public void extractsDownloadableLinksAsAttachmentsAndIgnoresNormalLinks() {
        String raw = "【公告】版本更新\n"
                + "公告编号：20261224-05\n"
                + "\n"
                + "安装包：https://example.com/app.apk\n"
                + "网盘：https://pan.baidu.com/s/abc123。\n"
                + "[URL=https://example.com/pack.zip]压缩包[/URL]\n"
                + "讨论帖：https://bbs.hiwear.net/threads/6055/\n"
                + "截图：[IMG]https://example.com/shot.png[/IMG]";
        HiwearAnnouncement a = HiwearAnnouncementParser.parse(6055L, "", raw, 0L);

        assertTrue(a.formatValid);
        java.util.List<String> urls = new java.util.ArrayList<>();
        for (HiwearAnnouncement.Attachment att : a.attachments) urls.add(att.downloadUrl());
        assertEquals(java.util.Arrays.asList(
                "https://example.com/app.apk",
                "https://pan.baidu.com/s/abc123",
                "https://example.com/pack.zip",
                "https://example.com/shot.png"), urls);
        assertTrue(a.attachments.get(0).isLink);
        assertEquals("app.apk", a.attachments.get(0).displayName());
        assertEquals("pack.zip", a.attachments.get(2).displayName());
        assertTrue(a.attachments.get(3).isImage);
        // 普通论坛帖子链接不算附件
        for (HiwearAnnouncement.Attachment att : a.attachments) {
            assertFalse(att.downloadUrl().contains("/threads/"));
        }
    }

    @Test
    public void attachmentDownloadUrlPrefersApiUrlThenIdAndNeverThumbnail() {
        HiwearAnnouncement.Attachment withUrl = new HiwearAnnouncement.Attachment();
        withUrl.id = "1";
        withUrl.url = "https://cdn.example.com/a.apk";
        withUrl.thumbnailUrl = "https://cdn.example.com/t.jpg";
        withUrl.isImage = true;
        assertEquals("https://cdn.example.com/a.apk", withUrl.downloadUrl());

        // 缩略图只用于展示，绝不当作附件下载源：缺 url 时一律按附件 id 拼规范地址
        HiwearAnnouncement.Attachment image = new HiwearAnnouncement.Attachment();
        image.id = "8856";
        image.thumbnailUrl = "https://bbs.hiwear.net/data/attachments/8/x.jpg";
        image.isImage = true;
        assertEquals("https://bbs.hiwear.net/attachments/8856/", image.downloadUrl());

        HiwearAnnouncement.Attachment file = new HiwearAnnouncement.Attachment();
        file.id = "8857";
        file.name = "4.8.apk";
        file.size = 70107L;
        assertEquals("https://bbs.hiwear.net/attachments/8857/", file.downloadUrl());
        assertEquals("68.5 KB", file.displaySize());
        assertEquals("", new HiwearAnnouncement.Attachment().downloadUrl());
    }

    @Test
    public void detailTextListsAttachments() {
        HiwearAnnouncement a = HiwearAnnouncementParser.parse(6055L, "", SAMPLE, 0L);
        HiwearAnnouncement.Attachment att = new HiwearAnnouncement.Attachment();
        att.name = "4.8.apk";
        att.size = 70107L;
        att.id = "8857";
        a.attachments.add(att);
        String text = a.toDetailText();
        assertTrue(text.contains("附件：\n· 4.8.apk（68.5 KB）"));
    }

    @Test
    public void emptyOrNullContentDoesNotThrow() {
        HiwearAnnouncement a = HiwearAnnouncementParser.parse(6055L, null, null, 0L);
        assertEquals("", a.body);
        assertEquals("", a.title);
        assertFalse(a.hasContent());
        assertTrue(a.readKey().startsWith("h:6055:"));
    }

    @Test
    public void fieldsBeforeTitleStillParseTitleAndFormat() {
        String raw = "【公告类型】版本更新\n"
                + "【发布时间】2026-12-25\n"
                + "【公告】字段乱序的公告\n"
                + "公告编号：20261225-01\n"
                + "\n"
                + "正文";
        HiwearAnnouncement a = HiwearAnnouncementParser.parse(6055L, "Re：公告", raw, 0L);
        assertTrue(a.formatValid);
        assertEquals("字段乱序的公告", a.title);
        assertEquals("版本更新", a.type);
        assertEquals("2026-12-25", a.publishTime);
        assertEquals("正文", a.body);
    }

    @Test
    public void downloadHostWhitelistRejectsLookalikeDomains() {
        assertFalse(HiwearAnnouncementParser.looksDownloadable("https://github.com.evil.com/releases/a"));
        assertFalse(HiwearAnnouncementParser.looksDownloadable("https://github.com@evil.com/releases/a"));
        assertFalse(HiwearAnnouncementParser.looksDownloadable("https://bbs.hiwear.net.evil.com/attachments/1/"));
        assertFalse(HiwearAnnouncementParser.looksDownloadable("https://lanzou.evil.com/file"));
        assertFalse(HiwearAnnouncementParser.looksDownloadable("ftp://example.com/app.apk"));
        assertFalse(HiwearAnnouncementParser.looksDownloadable("https://evil.com/?next=github.com/releases/x"));

        assertTrue(HiwearAnnouncementParser.looksDownloadable("https://github.com/user/repo/releases/download/v1/app.apk"));
        assertTrue(HiwearAnnouncementParser.looksDownloadable("https://lanzoux.com/abc"));
        assertTrue(HiwearAnnouncementParser.looksDownloadable("https://bbs.hiwear.net/attachments/1/"));
        assertTrue(HiwearAnnouncementParser.looksDownloadable("https://example.com/app.apk"));
    }

    @Test
    public void decodesHtmlEntitiesAndQuotedUrlAttributes() {
        String raw = "【公告】更新\n"
                + "公告编号：20261225-02\n"
                + "\n"
                + "下载：https://example.com/a.apk?x=1&amp;y=2\n"
                + "[URL=&quot;https://example.com/b.zip&quot;]压缩包[/URL]\n"
                + "看看这个 (https://example.com/c.apk)";
        HiwearAnnouncement a = HiwearAnnouncementParser.parse(6055L, "", raw, 0L);

        assertTrue(a.body.contains("下载：https://example.com/a.apk?x=1&y=2"));
        java.util.List<String> urls = new java.util.ArrayList<>();
        for (HiwearAnnouncement.Attachment att : a.attachments) urls.add(att.downloadUrl());
        assertTrue(urls.contains("https://example.com/a.apk?x=1&y=2"));
        assertTrue(urls.contains("https://example.com/b.zip"));
        assertTrue(urls.contains("https://example.com/c.apk"));
    }

    @Test
    public void negatedStatusWordsAreNotTreatedAsEnded() {
        HiwearAnnouncement a = new HiwearAnnouncement();
        a.status = "尚未失效";
        assertFalse(a.isEnded());
        a.status = "未过期";
        assertFalse(a.isEnded());
        a.status = "活动已结束";
        assertTrue(a.isEnded());
        a.status = "已作废";
        assertTrue(a.isEnded());
    }
}
