package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * 设置导出路径回归（测29）。
 *
 * <p>用户反馈"点了导出却找不到文件"：旧版写进应用私有目录 {@code getFilesDir()/backup}，
 * 文件管理器看不到。这里钉死导出位置为公开外部存储 {@code 0/bilibili/备份}。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SettingsBackupUtilTest {

    @Test
    public void exportDirIsPublicBilibiliBackup() {
        String path = SettingsBackupUtil.getExportDir().getPath().replace('\\', '/');
        assertTrue("导出目录应为 0/bilibili/备份，实际 " + path,
                path.endsWith("bilibili/备份"));
    }

    @Test
    public void exportFileLivesUnderExportDir() {
        assertEquals(SettingsBackupUtil.getExportDir(),
                SettingsBackupUtil.getExportFile().getParentFile());
        assertEquals("settings_backup.json", SettingsBackupUtil.getExportFile().getName());
    }
}
