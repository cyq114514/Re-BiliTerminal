package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.List;

/**
 * 表冠边缘刷新阈值「可自定义」契约：设置页有输入项、默认值与范围正确，
 * 且消费端（BaseActivity）确实从偏好读取该键并夹取，而非硬编码常量。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CrownRefreshThresholdSettingTest {

    private static Context ctx() { return ApplicationProvider.getApplicationContext(); }

    private static SettingSection firstWithId(List<SettingSection> s, String id) {
        for (SettingSection x : s) if (x.id != null && x.id.equals(id)) return x;
        return null;
    }

    @Test
    public void menuPageHasThresholdInput() {
        List<SettingSection> s = SettingQookieMenuActivity.buildSections(ctx());
        SettingSection item = firstWithId(s, SharedPreferencesUtil.QOOKIE_CROWN_REFRESH_THRESHOLD);
        assertNotNull("菜单设置页应有表冠边缘刷新阈值输入项", item);
        assertEquals("input_int", item.type);
        assertEquals(String.valueOf(SharedPreferencesUtil.CROWN_REFRESH_THRESHOLD_DEFAULT),
                item.defaultValue);
        assertTrue("说明应含默认与范围", item.desc.contains("默认")
                && item.desc.contains(String.valueOf(SharedPreferencesUtil.CROWN_REFRESH_THRESHOLD_MIN))
                && item.desc.contains(String.valueOf(SharedPreferencesUtil.CROWN_REFRESH_THRESHOLD_MAX)));
    }

    @Test
    public void consumerReadsPreferenceNotHardcoded() {
        //BaseActivity 必须通过 QOOKIE_CROWN_REFRESH_THRESHOLD 读取阈值；
        //历史硬编码常量 CROWN_EDGE_OVERFLOW_THRESHOLD_PX 必须已从源码移除。
        String src = readSource("activity/base/BaseActivity.java");
        assertTrue("消费端应读取自定义阈值键",
                src.contains("QOOKIE_CROWN_REFRESH_THRESHOLD"));
        assertTrue("消费端应夹取阈值", src.contains("clampCrownRefreshThreshold"));
        assertTrue("不应残留硬编码阈值常量",
                !src.contains("CROWN_EDGE_OVERFLOW_THRESHOLD_PX"));
    }

    /** 从 user.dir 逐级向上找仓库根读取源码，兼容不同工作目录。 */
    private static String readSource(String relPath) {
        String full = "src/main/java/com/RobinNotBad/BiliClient/" + relPath;
        java.io.File dir = new java.io.File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int up = 0; up < 6 && dir != null; up++) {
            java.io.File direct = new java.io.File(dir, full);
            java.io.File underApp = new java.io.File(dir, "app/" + full);
            java.io.File found = direct.isFile() ? direct : (underApp.isFile() ? underApp : null);
            if (found != null) {
                try {
                    return new String(java.nio.file.Files.readAllBytes(found.toPath()),
                            java.nio.charset.StandardCharsets.UTF_8);
                } catch (Exception e) {
                    throw new RuntimeException("读取源码失败：" + found, e);
                }
            }
            dir = dir.getParentFile();
        }
        throw new RuntimeException("找不到源码文件：" + relPath);
    }
}
