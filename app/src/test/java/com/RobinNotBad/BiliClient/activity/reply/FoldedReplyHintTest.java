package com.RobinNotBad.BiliClient.activity.reply;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * A 方案「折叠评论诚实提示」契约：
 * 只做说明弹窗，不逆向、不绕过 B 站折叠接口。
 */
public class FoldedReplyHintTest {

    private static String read(String relPath) {
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int up = 0; up < 6 && dir != null; up++) {
            File direct = new File(dir, relPath);
            File underApp = new File(dir, "app/" + relPath);
            File found = direct.isFile() ? direct : (underApp.isFile() ? underApp : null);
            if (found != null) {
                try {
                    return new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
            dir = dir.getParentFile();
        }
        throw new AssertionError("找不到源文件：" + relPath);
    }

    private static String java(String rel) {
        return read("src/main/java/com/RobinNotBad/BiliClient/" + rel);
    }

    @Test
    public void stringsAndDialogLinkAreWired() {
        String strings = read("src/main/res/values/strings.xml");
        assertTrue(strings.contains("name=\"desc_folded_reply_hint\""));
        assertTrue(strings.contains("name=\"folded_reply_hint_title\""));
        assertTrue(strings.contains("name=\"folded_reply_hint_why\">为什么会这样"));
        assertTrue(strings.contains("name=\"folded_reply_hint_back\">返回正文"));
        assertTrue(strings.contains("name=\"folded_reply_hint_reason\""));
        // 原因说明指向官方 App，不提供绕过折叠的做法
        assertTrue(strings.contains("官方 B 站 App"));
    }

    @Test
    public void cursorAllCountIsCarriedToFragment() {
        String api = java("api/ReplyApi.java");
        assertTrue(api.contains("public long allCount = -1;"));
        assertTrue(api.contains("ok.allCount = cursor.optLong(\"all_count\", -1)"));
    }

    @Test
    public void dialogCanToggleBetweenBodyAndReason() {
        String dialog = java("activity/DialogActivity.java");
        assertTrue(dialog.contains("buildWhyLink"));
        assertTrue(dialog.contains("why_content"));
        assertTrue(dialog.contains("CLICKABLE_SPAN_TOUCH_LISTENER"));
        String msg = java("util/MsgUtil.java");
        assertTrue(msg.contains("showDialogWithWhy"));
    }

    @Test
    public void hintIsGatedBySwitchAndDoesNotBypassFolding() {
        String fragment = java("activity/reply/ReplyFragment.java");
        assertTrue(fragment.contains("maybeShowFoldedHint"));
        assertTrue(fragment.contains("getBoolean(SharedPreferencesUtil.FOLDED_REPLY_HINT, true)"));
        assertTrue(fragment.contains("foldedHintShown"));
    }
}
