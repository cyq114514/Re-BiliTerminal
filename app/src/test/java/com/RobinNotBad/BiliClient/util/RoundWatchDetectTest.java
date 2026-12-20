package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 圆屏全智能手表兜底识别（ROM 未上报 isScreenRound 时）：OPPO / 华为 / 小米 / 小天才等。
 */
public class RoundWatchDetectTest {

    @Test
    public void roundWatchesOfDomesticBrandsAreDetected() {
        // OPPO Watch X 等圆屏（近正方形 + 短边 233dp）
        assertTrue(ScreenProfile.isLikelyRoundWatch(466, 466, 2f, false, "OPPO OWW251"));
        // 老华为 Android Wear 圆屏（390×390）
        assertTrue(ScreenProfile.isLikelyRoundWatch(390, 390, 2f, false, "HUAWEI LEO-BX9"));
        // 小米圆屏手表
        assertTrue(ScreenProfile.isLikelyRoundWatch(466, 466, 2f, false, "Xiaomi Watch"));
        // 小天才（imoo/XTC）
        assertTrue(ScreenProfile.isLikelyRoundWatch(400, 400, 2f, false, "XTC imoo Z9"));
        // 任意声明为手表 UI 的近正方形小屏
        assertTrue(ScreenProfile.isLikelyRoundWatch(454, 454, 2f, true, ""));
    }

    @Test
    public void squareWatchesAndPhonesAreNotMisdetected() {
        // 方屏 OPPO Watch 2/3/4（402×476、378×496）
        assertFalse(ScreenProfile.isLikelyRoundWatch(402, 476, 2f, false, "OPPO OWW211"));
        assertFalse(ScreenProfile.isLikelyRoundWatch(378, 496, 2f, false, "OPPO OWW221"));
        // 小米手表一代方屏（368×448）
        assertFalse(ScreenProfile.isLikelyRoundWatch(368, 448, 2f, false, "Xiaomi MI Watch"));
        // 非手表品牌的正方形屏幕（手机/平板）
        assertFalse(ScreenProfile.isLikelyRoundWatch(1080, 1080, 3f, false, "samsung SM-G991"));
        // 未识别品牌且非手表 UI：不猜
        assertFalse(ScreenProfile.isLikelyRoundWatch(466, 466, 2f, false, "unknown brand"));
        // 尺寸过大（>360dp 的方形平板）
        assertFalse(ScreenProfile.isLikelyRoundWatch(1600, 1600, 2f, true, ""));
        // 非法尺寸/密度
        assertFalse(ScreenProfile.isLikelyRoundWatch(0, 466, 2f, true, "OPPO"));
        assertFalse(ScreenProfile.isLikelyRoundWatch(466, 466, 0f, true, "OPPO"));
    }
}
