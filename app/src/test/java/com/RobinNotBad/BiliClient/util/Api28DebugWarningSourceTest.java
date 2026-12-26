package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** API28 测试弹窗辅助的源码契约：真实窗口类型/token 校验，且不在 recycle 后读取节点。 */
public class Api28DebugWarningSourceTest {
    private static String readSource() {
        String rel = "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/Api28DebugWarning.java";
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int up = 0; up < 6 && dir != null; up++) {
            File found = new File(dir, rel);
            if (found.isFile()) {
                try {
                    return new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    fail("读取源码失败：" + found + " -> " + e);
                }
            }
            dir = dir.getParentFile();
        }
        fail("找不到源码文件：" + rel);
        return "";
    }

    @Test public void inProcessPathRequiresRealWindowTypeTokenAndExactIdentity() {
        String src = readSource();
        assertTrue("must validate real LayoutParams application window type via policy",
                src.contains("isOwnedInProcessApplicationWindow("));
        assertTrue("must require a non-null application window token on LayoutParams",
                src.contains("boolean hasApplicationWindowToken = params.token != null"));
        assertTrue("must require root/message/button to share the same view window token",
                src.contains("messageToken == rootToken && buttonToken == rootToken"));
        assertTrue("must validate message/button token and exact identity via policy",
                src.contains("isExactInProcessDialog("));
        assertFalse("old weak root-only policy must be gone",
                src.contains("isOwnedRootWindow("));
        assertTrue("diagnostic must use captured window id, not a recycled node",
                src.contains("logDiagnosticOnce(windows, activeRootPresent, activeRootWindowId, target)"));
        assertFalse("must not pass activeRoot node to diagnostic after recycle",
                src.contains("logDiagnosticOnce(windows, activeRoot, target)"));
    }
}
