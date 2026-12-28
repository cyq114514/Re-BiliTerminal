package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** 实验室短视频策略开关：默认 Fork，关闭后恢复上游 SDK 门槛。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ShortVideoForkPolicyTest {

    private SharedPreferences previous;
    private SharedPreferences prefs;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        previous = SharedPreferencesUtil.sharedPreferences;
        prefs = context.getSharedPreferences("fork-policy-test", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After
    public void tearDown() {
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test
    public void forkPolicyDefaultsOnAndCanBeTurnedOff() {
        assertFalse(prefs.contains(SharedPreferencesUtil.SHORT_VIDEO_FORK_POLICY));
        assertTrue("默认应启用 Fork 策略", IjkBackend.shortVideoForkPolicy());
        assertTrue(IjkBackend.proxyForShorts());

        prefs.edit().putBoolean(SharedPreferencesUtil.SHORT_VIDEO_FORK_POLICY, false).commit();
        assertFalse(IjkBackend.shortVideoForkPolicy());
        assertFalse(IjkBackend.proxyForShorts(false, 19));
        assertFalse(IjkBackend.proxyForShorts(false, 21));
        assertTrue(IjkBackend.proxyForShorts(false, 23));
    }

    @Test public void upgradePreservesEarlierExplicitChoiceAndOtherPlayerSettings() {
        prefs.edit().putBoolean("short_video_prebuffer", true).putBoolean("player_codec", false).commit();
        assertTrue(IjkBackend.shortVideoForkPolicy());
        assertFalse(prefs.contains(SharedPreferencesUtil.SHORT_VIDEO_FORK_POLICY));
        prefs.edit().putBoolean(SharedPreferencesUtil.SHORT_VIDEO_FORK_POLICY, false).commit();
        assertFalse(IjkBackend.shortVideoForkPolicy());
        assertTrue(prefs.getBoolean("short_video_prebuffer", false));
        assertFalse(prefs.getBoolean("player_codec", true));
    }

    @Test
    public void forkPolicyRoutesEverySdkThroughProxy() {
        for (int sdk = 19; sdk <= 34; sdk++) {
            assertTrue("Fork 打开时 SDK " + sdk + " 也应优先走代理",
                    IjkBackend.proxyForShorts(true, sdk));
        }
    }

    @Test
    public void settingSchemaKnowsForkPolicyDefaultTrue() {
        assertEquals("true", SettingSchema.defaultText(SharedPreferencesUtil.SHORT_VIDEO_FORK_POLICY, "false"));
        // 备份/导入白名单包含该键（否则换机恢复会丢失开关）
        assertTrue(SettingsBackupUtil.isValidKey(SharedPreferencesUtil.SHORT_VIDEO_FORK_POLICY));
    }
}
