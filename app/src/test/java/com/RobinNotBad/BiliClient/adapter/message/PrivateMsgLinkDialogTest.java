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
    public void videoLinkShowsTitleAndGoWatch() {
        //视频链接/BV号：后台取标题 → 弹窗显示标题，动作「取消 / 去看看」。
        String src = readSource(REL);
        assertTrue("应联网取视频标题", src.contains("VideoInfoApi.getVideoInfo"));
        assertTrue("弹窗标题用取到的标题", src.contains(".setTitle(shownTitle)"));
        assertTrue("标题失败走兜底", src.contains("VIDEO_TITLE_FALLBACK"));
        assertTrue("视频弹窗「去看看」动作", src.contains("ACTION_GO_WATCH"));
        assertTrue("BV 跳转仍在（放在去看看回调内）", src.contains(
                "TerminalContext.getInstance().enterVideoDetailPage(ctx, video.bvid);"));
    }

    @Test
    public void unknownLinkWarnsAndOpensBrowser() {
        //普通链接：显示安全警告，动作「取消 / 用浏览器打开」。
        String src = readSource(REL);
        assertTrue("普通链接应有安全警告标题", src.contains("WARN_UNKNOWN_LINK"));
        assertTrue("用浏览器打开动作", src.contains("ACTION_OPEN_BROWSER"));
        assertTrue("浏览器打开走 ACTION_VIEW", src.contains("new Intent(Intent.ACTION_VIEW"));
    }

    @Test
    public void everyLinkDialogHasCancelButton() {
        String src = readSource(REL);
        assertTrue("两类弹窗都要有「取消」按钮", src.contains("ACTION_CANCEL, null"));
        assertTrue("取消按钮出现在视频弹窗", src.contains("setNegativeButton("));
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
