package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 播放页画面尺寸的纯计算测试。
 *
 * <p>钉住三条会直接决定"画面比例/位置"的契约：
 * 只有软件旋屏才交换宽高、尺寸没变不重排、源尺寸无效时回退上一次有效值。
 */
@RunWith(RobolectricTestRunner.class)
public class PlayerViewportPolicyTest {

    @Test
    public void screenSizeSwapsOnlyForSoftwareLandscape() {
        assertEquals(1920, PlayerViewportPolicy.screenSize(1080, 1920, true).width);
        assertEquals(1080, PlayerViewportPolicy.screenSize(1080, 1920, true).height);
        assertEquals(1080, PlayerViewportPolicy.screenSize(1080, 1920, false).width);
        assertEquals(1920, PlayerViewportPolicy.screenSize(1080, 1920, false).height);
    }

    @Test
    public void changedDetectsRealDifferences() {
        assertFalse(PlayerViewportPolicy.changed(100, 200, new PlayerViewportPolicy.Size(100, 200)));
        assertTrue(PlayerViewportPolicy.changed(100, 200, new PlayerViewportPolicy.Size(101, 200)));
        assertTrue(PlayerViewportPolicy.changed(100, 200, new PlayerViewportPolicy.Size(100, 201)));
        assertFalse(PlayerViewportPolicy.changed(100, 200, null));
    }

    @Test
    public void sourceFallsBackToCacheWhileWindowRebuilds() {
        // 播放器报 0（重建窗口期）：用上次有效值
        PlayerViewportPolicy.Size fallback = PlayerViewportPolicy.resolveSource(0, 0, 1080, 1920);
        assertEquals(1080, fallback.width);
        assertEquals(1920, fallback.height);

        // 1×1 同样视为无效（弱网首帧，照着缩会黑屏）
        PlayerViewportPolicy.Size oneByOne = PlayerViewportPolicy.resolveSource(1, 1, 720, 1280);
        assertEquals(720, oneByOne.width);

        // 实时值有效时优先实时值
        assertEquals(640, PlayerViewportPolicy.resolveSource(640, 360, 1080, 1920).width);

        // 两边都无效：返回 null，调用方不许动布局
        assertNull(PlayerViewportPolicy.resolveSource(0, 0, 0, 0));
        assertNull(PlayerViewportPolicy.resolveSource(1, 1, 1, 1));
    }

    @Test
    public void validityRejectsNonPositiveAndOne() {
        assertFalse(PlayerViewportPolicy.isValid(0, 100));
        assertFalse(PlayerViewportPolicy.isValid(1, 1));
        assertFalse(PlayerViewportPolicy.isValid(-1, 100));
        assertTrue(PlayerViewportPolicy.isValid(2, 2));
    }

    @Test
    public void stationaryPinchBackFromEitherEdgeRecentersAtOriginalSize() {
        for (int direction : new int[]{-1, 1}) {
            float offset = PlayerViewportPolicy.clampOffset(direction * 3000f, 1080, 5f);
            assertEquals(direction * 2160f, offset, 0f);
            offset = PlayerViewportPolicy.clampOffset(offset, 1080, 2f);
            assertEquals(direction * 540f, offset, 0f);
            assertEquals(0f, PlayerViewportPolicy.clampOffset(offset, 1080, 1f), 0f);
        }
    }

    @Test
    public void resizePreservesValidPanAndClampsOnlyOverflow() {
        assertEquals(30f, PlayerViewportPolicy.clampOffset(30f, 466, 1.5f), 0f);
        assertEquals(-116.5f, PlayerViewportPolicy.clampOffset(-300f, 466, 1.5f), 0f);
        assertEquals(0f, PlayerViewportPolicy.clampOffset(300f, 0, 2f), 0f);
    }
}
