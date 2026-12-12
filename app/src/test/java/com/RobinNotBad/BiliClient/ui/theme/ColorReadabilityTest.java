package com.RobinNotBad.BiliClient.ui.theme;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ColorReadabilityTest {
    @Test
    public void keepsDefaultPinkAndGivesItsLabelDarkText() {
        int pink = ReColorScheme.DEFAULT.primary;
        assertEquals(0xFFFE679A, pink);
        assertEquals(ReColorScheme.SURFACE_VARIANT, ReColorScheme.readableTextOnAccent(pink));
        assertEquals(ReColorScheme.ON_SURFACE, ReColorScheme.DEFAULT.onPrimary);
    }

    @Test
    public void smallTextStaysReadableAcrossHueAndBrightness() {
        for (int r = 0; r <= 255; r += 15) {
            for (int g = 0; g <= 255; g += 15) {
                for (int b = 0; b <= 255; b += 15) {
                    int background = 0xFF000000 | r << 16 | g << 8 | b;
                    assertTrue(Integer.toHexString(background), ReColorScheme.contrastRatio(
                            ReColorScheme.readableTextOnAccent(background), background) >= 4.5d);
                }
            }
        }
    }

    @Test
    public void cardPreviewUsesTheSameOverridesAsMaterialCards() {
        int base = ReColorScheme.DEFAULT.surfaceContainer;
        assertEquals(0x4D262626, UiAlpha.cardFill(base, 0, false, 0));
        assertEquals(0x4DFFFFFF, UiAlpha.cardFill(base, 0xFFFFFFFF, false, 0));
        assertEquals(0x40FFFFFF, UiAlpha.cardFill(base, 0x80FFFFFF, false, 50));
        assertEquals(0x1F373737, UiAlpha.cardFill(base, 0, true, 50));
    }

    @Test
    public void flagsLowSecondaryOrAccentEvenWithReadableBody() {
        ThemeContrast.Report report = ThemeContrast.evaluate(ReColorScheme.DEFAULT, -1f, 0xFF575757);
        assertTrue(report.isTextReadable());
        assertTrue(report.secondaryTextContrast < ThemeContrast.TEXT_MIN);
        assertEquals(ThemeContrast.LEVEL_FAIR, report.level);
    }

    @Test
    public void paleCardAndTranslucentBrightWallpaperLowerReadability() {
        ReColorScheme scheme = ReColorScheme.DEFAULT;
        ThemeContrast.Report normal = ThemeContrast.evaluate(scheme, -1f, scheme.surfaceContainer);
        ThemeContrast.Report pale = ThemeContrast.evaluate(scheme, -1f, 0xF0FFFFFF);
        ThemeContrast.Report wallpaper = ThemeContrast.evaluate(scheme, 1f, 0x20262626);
        assertEquals(ThemeContrast.LEVEL_GOOD, normal.level);
        assertEquals(ThemeContrast.LEVEL_POOR, pale.level);
        assertEquals(ThemeContrast.LEVEL_POOR, wallpaper.level);
        assertTrue(wallpaper.summary.contains("按壁纸平均亮度估算"));
    }
}
