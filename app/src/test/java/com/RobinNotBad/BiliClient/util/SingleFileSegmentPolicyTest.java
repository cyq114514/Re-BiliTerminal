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

/** 长视频单文件分段加载开关：默认开启、可关闭，并进入设置 Schema 与备份白名单。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SingleFileSegmentPolicyTest {

    private SharedPreferences previous;
    private SharedPreferences prefs;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        previous = SharedPreferencesUtil.sharedPreferences;
        prefs = context.getSharedPreferences("single-file-segment-policy-test", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After
    public void tearDown() {
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test
    public void switchDefaultsOnAndCanBeTurnedOff() {
        assertFalse(prefs.contains(SharedPreferencesUtil.SINGLE_FILE_SEGMENT_LOAD));
        assertTrue("默认应启用单文件分段加载", IjkBackend.singleFileSegmentLoad());

        prefs.edit().putBoolean(SharedPreferencesUtil.SINGLE_FILE_SEGMENT_LOAD, false).commit();
        assertFalse(IjkBackend.singleFileSegmentLoad());

        prefs.edit().putBoolean(SharedPreferencesUtil.SINGLE_FILE_SEGMENT_LOAD, true).commit();
        assertTrue(IjkBackend.singleFileSegmentLoad());
    }

    @Test
    public void schemaAndBackupKnowSwitchDefaultTrue() {
        assertEquals("true", SettingSchema.defaultText(
                SharedPreferencesUtil.SINGLE_FILE_SEGMENT_LOAD, "false"));
        assertTrue("备份白名单应包含该开关", SettingsBackupUtil.isValidKey(
                SharedPreferencesUtil.SINGLE_FILE_SEGMENT_LOAD));
    }
}
