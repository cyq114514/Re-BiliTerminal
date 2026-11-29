package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.util.DisplayMetrics;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * 出厂密度解析（{@link ToolsUtil#getStableDensityDpi}）的回归。
 *
 * <p>1.4.4 在 Android 4.4 上打开播放页必崩：
 * {@code NoSuchFieldError: No static field DENSITY_DEVICE_STABLE of type I in class
 * Landroid/util/DisplayMetrics;}——该字段是 API 24 才加的公开 API，4.4~6.0 的
 * framework.jar 里没有。修法是运行时反射 + 逐级兜底，这里断言候选顺序与兜底行为。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ToolsUtilStableDensityTest {

    /** API 24+：DENSITY_DEVICE_STABLE 优先（设备稳定密度，不跟界面缩放走） */
    @Test
    public void stableFieldWins() {
        assertEquals(640, ToolsUtil.resolveStableDensityDpi(640, 480, 320, 560));
    }

    /** API 19~23（4.4~6.0）：读不到 DENSITY_DEVICE_STABLE，退老字段 DENSITY_DEVICE 拿出厂密度 */
    @Test
    public void legacyFieldIsUsedOnOldFrameworks() {
        assertEquals(320, ToolsUtil.resolveStableDensityDpi(0, 320, 160, 560));
    }

    /** 裁剪 ROM 把两个隐藏字段都删了：退系统资源密度（同样不受应用界面缩放影响） */
    @Test
    public void systemResourcesDensityIsTheNextFallback() {
        assertEquals(480, ToolsUtil.resolveStableDensityDpi(0, 0, 480, 560));
    }

    /** 4.4 的 Resources.getSystem() 是未初始化状态（读到 0）：继续退当前 Context 的密度 */
    @Test
    public void appResourcesDensityIsTheLastFallback() {
        assertEquals(560, ToolsUtil.resolveStableDensityDpi(0, 0, 0, 560));
    }

    /** 全部候选都拿不到：按 160 处理，宁可判「不是矮屏」也不能除零/崩溃 */
    @Test
    public void allCandidatesMissingFallsBackTo160() {
        assertEquals(DisplayMetrics.DENSITY_MEDIUM, ToolsUtil.resolveStableDensityDpi(0, 0, 0, 0));
        assertEquals(160, ToolsUtil.resolveStableDensityDpi(-1, -1, -1, -1));
    }

    /**
     * 真实调用一遍解析入口：反射路径不能把 NoSuchFieldError / 隐藏 API 拦截抛出来。
     * Robolectric 提供的是 API 33 framework（字段存在），不能替代 4.4 真机验证，
     * 但至少保证这条链路本身不会因为反射异常而崩。
     */
    @Test
    public void readingStableDensityDoesNotThrow() {
        int dpi = ToolsUtil.getStableDensityDpi(null);
        assertTrue("出厂密度必须是正数，实际 " + dpi, dpi > 0);
    }
}