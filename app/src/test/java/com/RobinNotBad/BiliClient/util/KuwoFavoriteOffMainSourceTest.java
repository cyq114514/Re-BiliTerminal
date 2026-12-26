package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** 收藏存储原子替换与 UI 线程边界源码契约。 */
public class KuwoFavoriteOffMainSourceTest {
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

    @Test public void favoriteSaveNeverDeletesOldFileBeforeAtomicReplace() {
        String store = readSource("util/KuwoFavoriteStore.java");
        assertFalse("must not delete old favorites before rename",
                store.contains("if (file.exists() && !file.delete()) return false;"));
        assertTrue("must replace through atomic rename helper and keep old file on failure",
                store.contains("replacer.replace(temp, file)"));
        assertTrue("background runner must be used for async favorite IO",
                store.contains("CenterThreadPool.run"));
    }

    @Test public void favoriteUiCallSitesUseAsyncStoreMethodsOnly() {
        String[] uiFiles = {
                "activity/music/KuwoFavoriteActivity.java",
                "activity/music/KuwoFavoriteFolderActivity.java",
                "activity/music/MusicHomeActivity.java",
                "activity/player/AudioPlayerActivity.java",
                "util/KuwoFavoriteDialogs.java"
        };
        String[] syncCalls = {
                "KuwoFavoriteStore.load(",
                "KuwoFavoriteStore.createFolder(",
                "KuwoFavoriteStore.renameFolder(",
                "KuwoFavoriteStore.deleteFolder(",
                "KuwoFavoriteStore.moveSong(",
                "KuwoFavoriteStore.removeSong(",
                "KuwoFavoriteStore.folderNameOfSong("
        };
        for (String rel : uiFiles) {
            String src = readSource(rel);
            for (String call : syncCalls) {
                assertFalse(rel + " must not perform favorite file IO on the caller/main thread: " + call,
                        src.contains(call));
            }
        }
    }
}
