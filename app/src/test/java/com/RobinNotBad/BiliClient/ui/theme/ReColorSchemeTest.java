package com.RobinNotBad.BiliClient.ui.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * Re Glass × MD3 语义色板的回归测试。
 *
 * <p>钉死三件事：
 * <ol>
 *   <li><b>默认主题逐像素不变</b>：玻璃结构色与强调色必须等于改造前的常量；
 *       这条一旦破了，等于悄悄给所有用户换了一次皮。</li>
 *   <li>对比度公式正确（黑白 21:1）。</li>
 *   <li>半透明合成按 alpha 混色，而不是当不透明处理。</li>
 * </ol>
 */
@RunWith(RobolectricTestRunner.class)
public class ReColorSchemeTest {

    @Test
    public void defaultSchemeKeepsGlassMaterial() {
        ReColorScheme scheme = ReColorScheme.DEFAULT;
        // 这些值来自 colors.xml / dimens.xml 的改造前常量
        assertEquals(0xFF000000, scheme.surface);
        assertEquals(0x4D262626, scheme.surfaceContainer);
        assertEquals(0x66262626, scheme.surfaceContainerHigh);
        assertEquals(0xFF363636, scheme.outlineVariant);
        assertEquals(0xFFEBE0E2, scheme.onSurface);
        assertEquals(0xFF999999, scheme.onSurfaceVariant);
    }

    @Test
    public void defaultSchemeKeepsAccentColors() {
        ReColorScheme scheme = ReColorScheme.DEFAULT;
        assertEquals(0xFFFE679A, scheme.primary);
        assertEquals(0x1AE75688, scheme.primaryContainer);
        // 默认主题不做对比度自适应：白字是既成视觉语言
        assertEquals(0xFFEBE0E2, scheme.onPrimary);
        assertEquals(0xFFFE679A, scheme.ambient);
    }

    @Test
    public void contrastRatioMatchesWcagForBlackAndWhite() {
        assertEquals(21.0d, ReColorScheme.contrastRatio(0xFFFFFFFF, 0xFF000000), 0.01d);
        assertEquals(1.0d, ReColorScheme.contrastRatio(0xFF777777, 0xFF777777), 0.001d);
    }

    @Test
    public void compositeRespectsAlpha() {
        // 不透明前景直接返回自身
        assertEquals(0xFFFFFFFF, ReColorScheme.composite(0xFFFFFFFF, 0xFF000000));
        // 全透明前景等于背景
        assertEquals(0xFF000000, ReColorScheme.composite(0x00FFFFFF, 0xFF000000));
        // 50% 白压在黑上 ≈ 中灰
        int half = ReColorScheme.composite(0x80FFFFFF, 0xFF000000);
        int channel = half & 0xFF;
        assertTrue("50% 白应落在 127±2，实际 " + channel, channel >= 126 && channel <= 129);
    }
}
