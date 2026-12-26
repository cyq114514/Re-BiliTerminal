package com.RobinNotBad.BiliClient.service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** 日志脱敏契约：AudioPlayerService 不得输出原始 URL tail 或可能含签名参数的异常原文。 */
public class AudioLogPrivacySourceTest {
    private static String readSource(String relPath) {
        String full = "src/main/java/com/RobinNotBad/BiliClient/" + relPath;
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int up = 0; up < 6 && dir != null; up++) {
            File direct = new File(dir, full);
            File underApp = new File(dir, "app/" + full);
            File found = direct.isFile() ? direct : (underApp.isFile() ? underApp : null);
            if (found != null) {
                try {
                    return new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    fail("读取源码失败：" + found + " -> " + e);
                }
            }
            dir = dir.getParentFile();
        }
        fail("找不到源码文件：" + relPath);
        return "";
    }

    @Test public void playerLogsUseSafeHostAndFixedErrorCategoryOnly() {
        String src = readSource("service/AudioPlayerService.java");
        assertFalse("must not keep urlTail helper / raw URL tail", src.contains("urlTail("));
        assertFalse("must not log raw 'src=' url tail", src.contains("\" src=\""));
        assertFalse("must not append raw encError to diag",
                src.contains("回退明文: \" + encError"));
        assertFalse("must not append raw throwable to diag",
                src.contains("创建播放器失败: \" + t"));
        assertTrue("safe host sanitizer must be used", src.contains("safeLogHost("));
        assertTrue("fixed error category helper must be used", src.contains("errorCategory("));
    }
}
