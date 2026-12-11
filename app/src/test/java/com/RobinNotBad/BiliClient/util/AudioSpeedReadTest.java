package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.service.AudioPlayerService;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 倍速「读取路径」回归：getSpeed 是按钮显示、对话框高亮、onPrepared 实际套用的共同数据源，
 * 必须在这里就夹取，否则历史越界值会让三处口径分裂（审核 #3）。
 */
@RunWith(RobolectricTestRunner.class)
public class AudioSpeedReadTest {

    private SharedPreferences sp;
    private SharedPreferences previous;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        sp = context.getSharedPreferences("audio_speed_read_test", Context.MODE_PRIVATE);
        sp.edit().clear().commit();
        previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = sp;
    }

    @After
    public void tearDown() {
        sp.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test
    public void normalValueReturnedAsIs() {
        sp.edit().putFloat(SharedPreferencesUtil.AUDIO_PLAYBACK_SPEED, 1.5f).commit();
        assertEquals(1.5f, AudioPlayerService.getSpeed(), 0.0001f);
    }

    @Test
    public void missingValueDefaultsToOne() {
        assertEquals(1.0f, AudioPlayerService.getSpeed(), 0.0001f);
    }

    @Test
    public void outOfRangeValueIsClampedAndRewritten() {
        //5.0 越界：getSpeed 必须返回 3.0，并把 3.0 回写，避免下次/别处又读到 5.0
        sp.edit().putFloat(SharedPreferencesUtil.AUDIO_PLAYBACK_SPEED, 5.0f).commit();
        assertEquals(3.0f, AudioPlayerService.getSpeed(), 0.0001f);
        assertEquals("越界值应被回写为夹取后的值", 3.0f,
                sp.getFloat(SharedPreferencesUtil.AUDIO_PLAYBACK_SPEED, -1f), 0.0001f);
    }

    @Test
    public void belowRangeValueIsClampedAndRewritten() {
        sp.edit().putFloat(SharedPreferencesUtil.AUDIO_PLAYBACK_SPEED, 0.1f).commit();
        assertEquals(0.25f, AudioPlayerService.getSpeed(), 0.0001f);
        assertEquals(0.25f, sp.getFloat(SharedPreferencesUtil.AUDIO_PLAYBACK_SPEED, -1f), 0.0001f);
    }
}
