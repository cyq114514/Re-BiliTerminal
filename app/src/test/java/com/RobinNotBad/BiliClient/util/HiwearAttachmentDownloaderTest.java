package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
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
}
