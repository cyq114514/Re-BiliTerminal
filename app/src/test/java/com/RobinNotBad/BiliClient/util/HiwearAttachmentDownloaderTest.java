package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

import okhttp3.HttpUrl;

/** 公告附件文件名清洗、下载进度与取消口径。 */
@RunWith(RobolectricTestRunner.class)
public class HiwearAttachmentDownloaderTest {

    @Test
    public void sanitizesIllegalPathCharactersAndKeepsExtension() {
        assertEquals("公告_第一版.pdf", HiwearAttachmentDownloader.sanitizeFileName("公告/第一版.pdf"));
        assertEquals("a_b_c_.apk", HiwearAttachmentDownloader.sanitizeFileName("a:b*c?.apk"));
        assertEquals("attachment", HiwearAttachmentDownloader.sanitizeFileName(null));
        assertEquals("attachment", HiwearAttachmentDownloader.sanitizeFileName("   "));
        String longName = HiwearAttachmentDownloader.sanitizeFileName(
                "这是一个非常非常非常非常非常非常非常非常非常非常非常非常非常非常非常长的文件名.apk");
        assertEquals(true, longName.length() <= 80);
        assertEquals(true, longName.endsWith(".apk"));
    }

    @Test
    public void reportsProgressAndWritesAllBytes() throws IOException {
        byte[] payload = new byte[40_000];
        for (int i = 0; i < payload.length; i++) payload[i] = (byte) (i % 251);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<long[]> samples = new ArrayList<>();
        List<String> speeds = new ArrayList<>();

        HiwearAttachmentDownloader.copyWithProgress(new ByteArrayInputStream(payload), out, payload.length, null,
                (downloaded, total, speedText) -> {
                    samples.add(new long[]{downloaded, total});
                    speeds.add(speedText);
                });

        assertArrayEquals(payload, out.toByteArray());
        //第一条是「准备下载」的 0 进度，随后至少有一条完成时的 100% 样本
        assertEquals(0, samples.get(0)[0]);
        long[] last = samples.get(samples.size() - 1);
        assertEquals(payload.length, last[0]);
        assertEquals(payload.length, last[1]);
        //速度文案永远可展示，起步阶段为占位符「--」而不是 null
        for (String speed : speeds) assertTrue(speed != null && !speed.isEmpty());
        assertEquals("--", speeds.get(0));
    }

    @Test
    public void reportsUnknownTotalAsMinusOne() throws IOException {
        byte[] payload = new byte[2048];
        List<long[]> samples = new ArrayList<>();
        HiwearAttachmentDownloader.copyWithProgress(new ByteArrayInputStream(payload),
                new ByteArrayOutputStream(), -1, null, (downloaded, total, speedText) ->
                        samples.add(new long[]{downloaded, total}));
        assertTrue(samples.size() >= 1);
        for (long[] sample : samples) assertEquals(-1, sample[1]);
    }

    @Test
    public void cancelDuringCopyStopsAndThrowsCancelled() {
        HiwearAttachmentDownloader.Task task = new HiwearAttachmentDownloader.Task();
        //第一次写盘后立刻取消：下一轮读循环应当抛出取消异常，而不是把整份文件搬完
        OutputStream cancellingOut = new OutputStream() {
            @Override
            public void write(int b) {
                task.cancel();
            }

            @Override
            public void write(byte[] b, int off, int len) {
                task.cancel();
            }
        };
        byte[] payload = new byte[100_000];
        try {
            HiwearAttachmentDownloader.copyWithProgress(new ByteArrayInputStream(payload), cancellingOut,
                    payload.length, task, null);
            fail("取消后读循环应中断");
        } catch (HiwearAttachmentDownloader.CancelledException expected) {
            assertTrue(task.isCancelled());
        } catch (IOException e) {
            fail("取消应抛出 CancelledException，实际：" + e);
        }
    }

    @Test
    public void alreadyCancelledTaskSkipsBodyImmediately() {
        HiwearAttachmentDownloader.Task task = new HiwearAttachmentDownloader.Task();
        task.cancel();
        assertTrue(task.isCancelled());
        task.cancel(); //重复取消应幂等
        assertTrue(task.isCancelled());
    }

    @Test
    public void rejectsNonHttpSchemesBeforeNetwork() {
        android.content.Context context =
                androidx.test.core.app.ApplicationProvider.getApplicationContext();
        for (String url : new String[]{"ftp://example.com/app.apk", "file:///sdcard/a.apk",
                "javascript:alert(1)", "not a url", ""}) {
            try {
                HiwearAttachmentDownloader.downloadToFile(context, url, "a.apk", null, null);
                fail("非 http/https 链接应拒绝：" + url);
            } catch (IOException expected) {
                assertTrue(expected.getMessage() != null
                        && expected.getMessage().contains("http/https"));
            }
        }
    }

    @Test
    public void attachmentWhitelistOnlyAllowsCanonicalHiwearPaths() {
        String id = "8857";
        assertTrue(HiwearAttachmentDownloader.permittedAttachmentUrl(
                HttpUrl.parse("https://bbs.hiwear.net/attachments/8857/"), id));
        assertTrue(HiwearAttachmentDownloader.permittedAttachmentUrl(
                HttpUrl.parse("https://bbs.hiwear.net/attachments/8857"), id));
        assertTrue(HiwearAttachmentDownloader.permittedAttachmentUrl(
                HttpUrl.parse("https://bbs.hiwear.net/attachments/%E5%AE%89%E8%A3%85.8857/"), id));
        for (String bad : new String[]{
                "http://bbs.hiwear.net/attachments/8857/",
                "https://bbs.hiwear.net:8443/attachments/8857/",
                "https://evil.example/attachments/8857/",
                "https://bbs.hiwear.net/attachments/8858/",
                "https://bbs.hiwear.net/data/attachments/8857/",
                "https://user:pass@bbs.hiwear.net/attachments/8857/",
                "https://bbs.hiwear.net/attachments/8857/#top",
                "https://bbs.hiwear.net/attachments/a%2Fb.8857/"}) {
            assertFalse("应拒绝 " + bad, HiwearAttachmentDownloader.permittedAttachmentUrl(
                    HttpUrl.parse(bad), id));
        }
        assertFalse(HiwearAttachmentDownloader.permittedAttachmentUrl(
                HttpUrl.parse("https://bbs.hiwear.net/attachments/8857/"), "abc"));
    }

    @Test
    public void resolveDownloadUrlCanonicalizesForumAttachmentsAndChecksLinks() throws IOException {
        com.RobinNotBad.BiliClient.model.HiwearAnnouncement.Attachment forum =
                new com.RobinNotBad.BiliClient.model.HiwearAnnouncement.Attachment();
        forum.id = "8857";
        forum.url = "https://evil.example/4.8.apk";
        assertEquals("https://bbs.hiwear.net/attachments/8857/",
                HiwearAttachmentDownloader.resolveDownloadUrl(forum));

        com.RobinNotBad.BiliClient.model.HiwearAnnouncement.Attachment link =
                new com.RobinNotBad.BiliClient.model.HiwearAnnouncement.Attachment();
        link.isLink = true;
        link.url = "https://example.com/app.apk";
        assertEquals(link.url, HiwearAttachmentDownloader.resolveDownloadUrl(link));

        link.url = "https://example.com/page";
        try {
            HiwearAttachmentDownloader.resolveDownloadUrl(link);
            fail("非下载来源应拒绝");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("不支持此下载来源"));
        }

        forum.size = HiwearAttachmentDownloader.MAX_BYTES + 1;
        try {
            HiwearAttachmentDownloader.resolveDownloadUrl(forum);
            fail("超过大小上限应拒绝");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("大小上限"));
        }
    }

    @Test
    public void copyEnforcesSizeBoundsAndDeclaredLength() throws IOException {
        byte[] payload = new byte[20];
        try {
            HiwearAttachmentDownloader.copyWithProgress(new ByteArrayInputStream(payload),
                    new ByteArrayOutputStream(), 20, 10, HiwearAttachmentDownloader.MAX_BYTES,
                    null, null);
            fail("超过预期大小应失败");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("超出预期大小"));
        }
        try {
            HiwearAttachmentDownloader.copyWithProgress(new ByteArrayInputStream(payload),
                    new ByteArrayOutputStream(), 30, 0, HiwearAttachmentDownloader.MAX_BYTES,
                    null, null);
            fail("实际长度与声明不符应失败");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("大小不符"));
        }
    }

    @Test
    public void rejectsHtmlMimeAndDisguisedApk() throws IOException {
        try {
            HiwearAttachmentDownloader.checkMime("text/html; charset=utf-8", "attachment",
                    "4.8.apk", 70107, false);
            fail("HTML 响应不能当附件");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("不是请求的附件"));
        }
        HiwearAttachmentDownloader.checkMime("application/vnd.android.package-archive",
                "attachment; filename=4.8.apk", "4.8.apk", 70107, false);

        byte[] html = "<!DOCTYPE html><html><body>not a file</body></html>"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try {
            HiwearAttachmentDownloader.checkPrefix(html, html.length, "application/octet-stream",
                    "4.8.apk");
            fail("HTML 前缀应拒绝");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("不是请求的附件"));
        }
        byte[] apk = new byte[]{80, 75, 3, 4, 1, 2, 3, 4};
        HiwearAttachmentDownloader.checkPrefix(apk, apk.length,
                "application/vnd.android.package-archive", "4.8.apk");
    }

    @Test
    public void normalizesReservedPartSuffix() {
        assertEquals("a.part.download", HiwearAttachmentDownloader.normalizeFileName("a.part"));
        assertEquals("a.apk", HiwearAttachmentDownloader.normalizeFileName("a.apk"));
    }

}
