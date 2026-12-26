package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** AU 缓存入队必须在同一事务/锁内完成查重+插入的源码契约。 */
public class AuAudioConcurrencySourceTest {
    @Test public void startDownloadAuAudioUsesAtomicReservation() {
        String rel = "app/src/main/java/com/RobinNotBad/BiliClient/service/DownloadService.java";
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        String src = null;
        for (int up = 0; up < 6 && dir != null; up++) {
            File found = new File(dir, rel);
            if (found.isFile()) {
                try {
                    src = new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
                    break;
                } catch (Exception e) {
                    fail("读取源码失败：" + found + " -> " + e);
                }
            }
            dir = dir.getParentFile();
        }
        assertTrue("找不到 DownloadService 源码", src != null);
        int start = src.indexOf("public static void startDownloadAuAudio(");
        assertTrue(start >= 0);
        int end = src.indexOf("public static void startDownloadBatch(", start);
        assertTrue(end > start);
        String method = src.substring(start, end);
        assertTrue("AU cache enqueue must use atomic reservation helper",
                method.contains("reserveAuAudioRow("));
        assertTrue("reservation must run under the AU audio lock", method.contains("AU_AUDIO_LOCK"));
        assertFalse("must not keep old non-transactional select-then-insert body",
                method.contains("select id,state from download where aid=? and cid=0"));
    }
}
