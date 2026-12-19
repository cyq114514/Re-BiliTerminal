package com.RobinNotBad.BiliClient.util.audio;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 均衡器纯策略单测（预设曲线 / 自定义五段 / 设备档位映射）。 */
public class AudioEqPolicyTest {

    @Test
    public void presetStorageRoundTripsAndInvalidFallsBackToOriginal() {
        for (AudioEqPreset preset : AudioEqPreset.values()) {
            assertEquals(preset, AudioEqPreset.fromStorage(preset.storageValue));
        }
        assertEquals(AudioEqPreset.ORIGINAL, AudioEqPreset.fromStorage(null));
        assertEquals(AudioEqPreset.ORIGINAL, AudioEqPreset.fromStorage(""));
        assertEquals(AudioEqPreset.ORIGINAL, AudioEqPreset.fromStorage("unknown_preset"));
        assertEquals(AudioEqPreset.BASS_BOOST, AudioEqPreset.fromStorage("BASS_BOOST"));
        assertEquals(AudioEqPreset.ORIGINAL, AudioEqPreset.ORIGINAL.normalizedGainForHz(100) == 0f
                ? AudioEqPreset.ORIGINAL : AudioEqPreset.CUSTOM);
    }

    @Test
    public void bandBucketsMatchFrequencyBoundaries() {
        assertEquals(0, AudioEqPolicy.bandIndexForHz(60));
        assertEquals(0, AudioEqPolicy.bandIndexForHz(120));
        assertEquals(1, AudioEqPolicy.bandIndexForHz(121));
        assertEquals(1, AudioEqPolicy.bandIndexForHz(350));
        assertEquals(2, AudioEqPolicy.bandIndexForHz(351));
        assertEquals(2, AudioEqPolicy.bandIndexForHz(1200));
        assertEquals(3, AudioEqPolicy.bandIndexForHz(1201));
        assertEquals(3, AudioEqPolicy.bandIndexForHz(4500));
        assertEquals(4, AudioEqPolicy.bandIndexForHz(4501));
        assertEquals(4, AudioEqPolicy.bandIndexForHz(14000));
    }

    @Test
    public void presetCurvesAndCustomGainsMapToBandLevels() {
        // 原声全 0
        assertEquals(0f, AudioEqPolicy.normalizedGainForHz(AudioEqPreset.ORIGINAL, null, 100), 0.0001f);
        assertEquals(0f, AudioEqPolicy.normalizedGainForHz(AudioEqPreset.ORIGINAL, null, 14000), 0.0001f);

        // 重低音：低频拉高、最高频轻抬（统一乘 0.6 余量系数）
        assertTrue(AudioEqPolicy.normalizedGainForHz(AudioEqPreset.BASS_BOOST, null, 60) > 0.4f);
        assertTrue(AudioEqPolicy.normalizedGainForHz(AudioEqPreset.BASS_BOOST, null, 3600) > 0f);

        // 自定义：按 5 段桶取值，越界夹取，并乘 0.6 余量
        int[] custom = {50, -20, 0, 30, 100};
        assertEquals(0.3f, AudioEqPolicy.normalizedGainForHz(AudioEqPreset.CUSTOM, custom, 80), 0.0001f);
        assertEquals(-0.12f, AudioEqPolicy.normalizedGainForHz(AudioEqPreset.CUSTOM, custom, 200), 0.0001f);
        assertEquals(0.6f, AudioEqPolicy.normalizedGainForHz(AudioEqPreset.CUSTOM, custom, 12000), 0.0001f);
        assertEquals(0f, AudioEqPolicy.normalizedGainForHz(AudioEqPreset.CUSTOM, null, 200), 0.0001f);

        // 设备档位映射：±1500 毫分贝，结果不越界
        short max = AudioEqPolicy.bandLevelForHz(AudioEqPreset.BASS_BOOST, null, 60,
                (short) -1500, (short) 1500);
        short min = AudioEqPolicy.bandLevelForHz(AudioEqPreset.NIGHT_SOFT, null, 14000,
                (short) -1500, (short) 1500);
        assertTrue(max > 0 && max <= 1500);
        assertTrue(min < 0 && min >= -1500);
        short clampedHigh = AudioEqPolicy.bandLevelForHz(AudioEqPreset.CUSTOM, new int[]{200, 0, 0, 0, 0}, 60,
                (short) -600, (short) 600);
        assertEquals(360, clampedHigh);
        short clampedLow = AudioEqPolicy.bandLevelForHz(AudioEqPreset.CUSTOM, new int[]{-200, 0, 0, 0, 0}, 60,
                (short) -600, (short) 600);
        assertEquals(-360, clampedLow);
        // range 反向声明也不崩溃
        assertEquals((short) 360, AudioEqPolicy.bandLevelForHz(AudioEqPreset.CUSTOM, new int[]{100, 0, 0, 0, 0}, 60,
                (short) 600, (short) -600));
    }

    @Test
    public void customBandsSerializeParseAndClamp() {
        assertArrayEquals(new int[]{0, 0, 0, 0, 0}, AudioEqPolicy.parseCustomBands(null));
        assertArrayEquals(new int[]{0, 0, 0, 0, 0}, AudioEqPolicy.parseCustomBands(""));
        assertArrayEquals(new int[]{50, -20, 0, 30, 100}, AudioEqPolicy.parseCustomBands("50,-20,0,30,100"));
        // 越界夹取、脏段归零、缺段补零
        assertArrayEquals(new int[]{100, -100, 0, 30, 0}, AudioEqPolicy.parseCustomBands("200,-999,bad,30"));
        assertEquals("50,-20,0,30,100",
                AudioEqPolicy.serializeCustomBands(new int[]{50, -20, 0, 30, 100}));
        assertEquals("100,0,0,0,0", AudioEqPolicy.serializeCustomBands(new int[]{999}));
        assertEquals(AudioEqPolicy.DEFAULT_CUSTOM, AudioEqPolicy.serializeCustomBands(null));
    }
}