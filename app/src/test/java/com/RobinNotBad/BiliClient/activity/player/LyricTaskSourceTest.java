package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** 歌词后台任务源码契约：播放页不得再裸起线程或主线程直接读歌词缓存，销毁时必须关闭任务。 */
public class LyricTaskSourceTest {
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

    @Test public void activityUsesCancellableCoordinatorAndClosesOnDestroy() {
        String src = readSource("activity/player/AudioPlayerActivity.java");
        assertTrue("lyrics must be scheduled through LyricLoadCoordinator",
                src.contains("new LyricLoadCoordinator("));
        assertTrue("switching/clearing must cancel pending lyric work",
                src.contains("lyricCoordinator.cancelPending()"));
        assertTrue("onDestroy must close the lyric coordinator",
                src.contains("lyricCoordinator.close()"));
        assertFalse("player page must not create uncancellable bare lyric threads",
                src.contains("new Thread"));
        assertFalse("main thread must not read lyric caches directly",
                src.contains("LyricProvider.readCache(this, item)"));
        assertFalse("old ad-hoc generation counter must be replaced by coordinator",
                src.contains("lyricRequestGeneration"));
        int destroy = src.indexOf("protected void onDestroy()");
        assertTrue(destroy >= 0);
        int close = src.indexOf("lyricCoordinator.close()", destroy);
        assertTrue("onDestroy must close coordinator", close > destroy);
    }
}
