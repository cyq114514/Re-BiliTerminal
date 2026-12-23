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
        // 全局只弹一次：用持久标记拦截，弹过后任何评论区都不再弹窗
        assertTrue(fragment.contains("getBoolean(SharedPreferencesUtil.FOLDED_REPLY_HINT_SEEN, false)"));
        assertTrue(fragment.contains("putBoolean(SharedPreferencesUtil.FOLDED_REPLY_HINT_SEEN, true);"));
        String sp = java("util/SharedPreferencesUtil.java");
        assertTrue(sp.contains("FOLDED_REPLY_HINT_SEEN = \"folded_reply_hint_seen\""));
        // 首屏到底时立即统计并弹窗；未到底时自动补齐公开分页，立即算出准确折叠数
        assertTrue(fragment.contains("showFoldedHintOnEnter(finalResult.allCount, true);"));
        assertTrue(fragment.contains("autoProbeFoldedCount(finalResult.allCount, generation);"));
        // 自动探测与用户下滑互斥，避免同一游标并发重复请求
        assertTrue(fragment.contains("if (isEnd || bottom || autoProbing) {"));
        assertTrue(fragment.contains("private void autoProbeFoldedCount(long allCount, int generation) {"));
    }

    @Test
    public void dialogShowsImmediateFoldedCountWithoutUserScroll() {
        String fragment = java("activity/reply/ReplyFragment.java");
        // 弹窗正文直接写明「共 X 条、已获取 M 条、被折叠 N 条」，不必等用户手动滑到底
        assertTrue(fragment.contains("公开接口已获取 \" + visible"));
        assertTrue(fragment.contains("条被 B 站折叠，未对第三方客户端开放"));
        assertTrue(fragment.contains("complete=false 时只报告总数与已获取条数"));
        assertTrue(fragment.contains("继续下滑可加载更多；被 B 站折叠的评论不会通过公开接口下发"));
        // 未到底时不把「未加载」写进头部统计，避免偏大的折叠数误导
        assertTrue(fragment.contains("if (complete) {\r\n                        isEnd = true;\r\n                        bottom = true;\r\n                        updateFoldedStats(finalAllCount);"));
        // 探测受页数/时间上限保护，且只走公开接口
        assertTrue(fragment.contains("AUTO_PROBE_MAX_PAGES"));
        assertTrue(fragment.contains("AUTO_PROBE_DEADLINE_MS"));
        assertTrue(fragment.contains("ReplyApi.getRepliesLazyWithRetry(aid, 0, cursor, type, sort, list)"));
        // 关闭方式提醒仍在弹窗正文内
        assertTrue(fragment.contains("getString(R.string.folded_reply_hint_disable_tip)"));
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
