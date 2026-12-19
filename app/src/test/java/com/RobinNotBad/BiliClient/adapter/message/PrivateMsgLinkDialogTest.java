package com.RobinNotBad.BiliClient.adapter.message;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 私信链接点击弹窗的源码契约守卫。
 *
 * <p>弹窗构建嵌在 {@code LinkClickSpan.onClick} 里，强依赖 Android Context/Dialog，
 * 无法在 JVM 上直接跑出按钮。这里把「视频链接必须弹窗确认」与「弹窗必须有取消按钮」
 * 两条用户反馈钉在源码字面量上，防止后续改动把确认流程退化成直接跳转或漏掉取消键。
 */
public class PrivateMsgLinkDialogTest {

    private static final String REL = "adapter/message/PrivateMsgAdapter.java";

    @Test
    public void linkColorUsesPickerNotPrimaryDirectly() {
        //链接色必须走 pickLinkColor（内部选 tertiary + 兜底），不能退回 getPrimary() 直接上色。
        String src = readSource(REL);
        assertTrue("链接色必须调用 pickLinkColor", src.contains("pickLinkColor("));
        assertTrue("链接色必须传入 tertiary 作为错开色", src.contains("ThemeManager.getTertiary()"));
    }

    @Test
    public void videoLinkRequiresConfirmDialog() {
        //视频链接不能再直接 enterVideoDetailPage 后 return（会跳过确认弹窗），
        //跳转必须放在「跳转」按钮回调里，且标题区分「打开视频」。
        String src = readSource(REL);
        assertTrue("视频链接应有「打开视频」确认标题", src.contains("video != null ? \"打开视频\" : \"链接\""));
        assertTrue("跳转前需判定视频目标", src.contains("if (video != null) {"));
        assertTrue("BV 跳转仍在（放在确认回调内）", src.contains(
                "if (video.isBvid()) TerminalContext.getInstance().enterVideoDetailPage(ctx, video.bvid);"));
    }

    @Test
    public void everyLinkDialogHasCancelButton() {
        String src = readSource(REL);
        assertTrue("弹窗必须有「取消」按钮", src.contains(".setNeutralButton(\"取消\", null)"));
    }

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
        fail("找不到源码文件：" + relPath + "，user.dir=" + System.getProperty("user.dir"));
        return "";
    }
}
