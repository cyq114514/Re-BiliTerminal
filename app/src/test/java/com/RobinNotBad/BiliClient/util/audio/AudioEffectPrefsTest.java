package com.RobinNotBad.BiliClient.util.audio;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** 音效参数持久化/恢复/脏数据兜底 + 控制器在无会话路径下的安全降级。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class AudioEffectPrefsTest {
    private SharedPreferences previous;
    private SharedPreferences prefs;

    @Before
    public void setUp() {
        previous = SharedPreferencesUtil.sharedPreferences;
        Context context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences("audio-effect-test", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After
    public void tearDown() {
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test
    public void defaultsAreOffAndFlat() {
        assertFalse(AudioEffectPrefs.isEqEnabled());
        assertEquals(AudioEqPreset.ORIGINAL, AudioEffectPrefs.getPreset());
        assertArrayEquals(new int[]{0, 0, 0, 0, 0}, AudioEffectPrefs.getCustomBands());
        assertEquals(100, AudioEffectPrefs.getLoudnessBoostPercent());
    }

    @Test
    public void persistsAndRestoresAllSettings() {
        AudioEffectPrefs.setEqEnabled(true);
        AudioEffectPrefs.setPreset(AudioEqPreset.BASS_BOOST);
        AudioEffectPrefs.setCustomBands(new int[]{60, -10, 0, 25, 80});
        assertEquals(125, AudioEffectPrefs.setLoudnessBoostPercent(125));

        assertTrue(AudioEffectPrefs.isEqEnabled());
        assertEquals(AudioEqPreset.BASS_BOOST, AudioEffectPrefs.getPreset());
        assertArrayEquals(new int[]{60, -10, 0, 25, 80}, AudioEffectPrefs.getCustomBands());
        assertEquals(125, AudioEffectPrefs.getLoudnessBoostPercent());
        // 重新读取（模拟切歌/重建/重进页面）仍是同一份配置
        assertEquals("60,-10,0,25,80",
                prefs.getString(SharedPreferencesUtil.AUDIO_EQ_CUSTOM_BANDS, ""));
        assertEquals("bass_boost", prefs.getString(SharedPreferencesUtil.AUDIO_EQ_PRESET, ""));
    }

    @Test
    public void malformedValuesFallBackSafely() {
        prefs.edit()
                .putString(SharedPreferencesUtil.AUDIO_EQ_PRESET, "not_a_preset")
                .putString(SharedPreferencesUtil.AUDIO_EQ_CUSTOM_BANDS, "x,999,-999")
                .putInt(SharedPreferencesUtil.AUDIO_LOUDNESS_BOOST, 137)
                .commit();
        assertEquals(AudioEqPreset.ORIGINAL, AudioEffectPrefs.getPreset());
        assertArrayEquals(new int[]{0, 100, -100, 0, 0}, AudioEffectPrefs.getCustomBands());
        assertEquals(100, AudioEffectPrefs.getLoudnessBoostPercent());
    }

    @Test
    public void resetRestoresEveryDefault() {
        AudioEffectPrefs.setEqEnabled(true);
        AudioEffectPrefs.setPreset(AudioEqPreset.CUSTOM);
        AudioEffectPrefs.setCustomBands(new int[]{100, 100, 100, 100, 100});
        AudioEffectPrefs.setLoudnessBoostPercent(150);

        AudioEffectPrefs.resetDefaults();

        assertFalse(AudioEffectPrefs.isEqEnabled());
        assertEquals(AudioEqPreset.ORIGINAL, AudioEffectPrefs.getPreset());
        assertArrayEquals(new int[]{0, 0, 0, 0, 0}, AudioEffectPrefs.getCustomBands());
        assertEquals(100, AudioEffectPrefs.getLoudnessBoostPercent());
    }

    @Test
    public void controllersDegradeSafelyWithoutAudioSession() {
        AudioEqController eq = new AudioEqController();
        assertTrue("关闭均衡器不需要设备支持", eq.attach(0, false, AudioEqPreset.BASS_BOOST, null));
        assertTrue("原声不需要创建系统 Equalizer", eq.attach(0, true, AudioEqPreset.ORIGINAL, null));
        assertFalse("没有有效 audioSessionId 时返回不可用而不崩溃",
                eq.attach(0, true, AudioEqPreset.BASS_BOOST, null));
        assertFalse(eq.hasEqualizer());
        eq.release();

        AudioLoudnessController loudness = new AudioLoudnessController();
        assertTrue("不放大时直接释放", loudness.attach(0, 0));
        assertFalse("没有会话时增大返回不可用而不崩溃", loudness.attach(0, 1750));
        assertFalse("没有会话且目标为 0 时也不崩溃（boost<=0 视为不需要）",
                loudness.attach(0, 0) && loudness.hasEnhancer());
        loudness.release();
    }
}