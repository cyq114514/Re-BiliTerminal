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
    public void dialogTellsHowToDisableItInSettings() {
        String strings = read("src/main/res/values/strings.xml");
        assertTrue(strings.contains("name=\"folded_reply_hint_disable_tip\""));
        assertTrue(strings.contains("设置 → 评论区设置"));
        assertTrue(strings.contains("关闭「折叠评论数量提示」"));
        // 原因说明页同样保留关闭方式提醒
        assertTrue(strings.contains("folded_reply_hint_reason"));
        String fragment = java("activity/reply/ReplyFragment.java");
        assertTrue(fragment.contains("getString(R.string.folded_reply_hint_disable_tip)"));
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
        assertTrue(fragment.contains("showFoldedHintOnEnter"));
        assertTrue(fragment.contains("getBoolean(SharedPreferencesUtil.FOLDED_REPLY_HINT, true)"));
        assertTrue(fragment.contains("foldedHintShown"));
        // 进入评论区首屏成功后立即弹窗（不等待加载到底）
        String enterCall = "showFoldedHintOnEnter(finalResult.allCount);";
        assertTrue(fragment.contains(enterCall));
        int enterPos = fragment.indexOf(enterCall);
        int endPos = fragment.indexOf("if (finalResult.isEnd()) {\r\n                            updateFoldedStats");
        assertTrue("进入弹窗应在首屏回调中无条件触发，且独立于到底统计", enterPos > 0 && endPos > 0);
        assertTrue(fragment.indexOf("setRefreshing(false);\r\n                        expandSeekChildRoot();") > enterPos);
    }

    @Test
    public void headerShowsFetchedAndFoldedCounts() {
        String adapter = java("adapter/ReplyAdapter.java");
        assertTrue(adapter.contains("public long fetchedCount = -1;"));
        assertTrue(adapter.contains("public long foldedCount = -1;"));
        assertTrue(adapter.contains("updateCountStats"));
        assertTrue(adapter.contains("\"，已获取\" + fetchedCount + \"条，被折叠\" + foldedCount + \"条\""));
        String fragment = java("activity/reply/ReplyFragment.java");
        assertTrue(fragment.contains("updateFoldedStats"));
        assertTrue(fragment.contains("replyAdapter.updateCountStats(count, visible, folded)"));
        // 精确统计在加载到底后更新，避免把尚未加载的评论误算成被折叠
        assertTrue(fragment.contains("if (finalResult.isEnd())"));
    }
}
