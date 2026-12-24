package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** 公告附件文件名清洗与保存路径展示口径。 */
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
}
