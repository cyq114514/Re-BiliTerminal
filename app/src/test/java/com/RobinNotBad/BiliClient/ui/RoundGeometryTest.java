package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.util.RoundGeometry;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 圆屏几何测试。
 *
 * <p>重点不是"能算出来"，而是钉住两件事：
 * <ol>
 *   <li>已经上线验证过的四个方法数值不变（改算法不许改观感）；</li>
 *   <li>新增的 {@code contentWidthForBand} 在 384×384 圆表上反解出的内容列宽，
 *       与改造前「水平 12% + 3dp」的实测值一致。</li>
 * </ol>
 *
 * <p>用 Robolectric 而不是裸 JUnit：{@code maxCornerDepth} 的入参是
 * {@link android.graphics.Rect}，裸 JUnit 下 android.jar 的桩实现不会真正保存坐标
 * （{@code returnDefaultValues = true} 让 getter 一律返回 0），断言会全部失真。
 */
@RunWith(RobolectricTestRunner.class)
public class RoundGeometryTest {

    /** 384×384 圆表（Wear 小圆表，CI 的 round-watch 就是这个尺寸），density 2.0 */
    private static final int W = 384;
    private static final int H = 384;
    /** 内容列要在圆内保住的可视带比例，与 ScreenProfile 内部一致 */
    private static final float BAND = 0.65f;

    @Test
    public void scrollEndsUseAvailableRowWidthWithoutNarrowingIt() {
        int x = RoundGeometry.inscribedInsetPx(384);
        assertEquals(57, x);
        assertTrue(RoundGeometry.cornerDepthForSize(384 - 2 * x, 384 - 2 * x, 192, 192, 192) <= 0f);
        for (int size : new int[]{160, 192, 320, 384, 480}) {
            int rowWidth = size - 12;
            int inset = RoundGeometry.verticalInsetForWidth(size, size, rowWidth);
            assertTrue(RoundGeometry.cornerDepthForSize(rowWidth, size - 2 * inset,
                    size / 2, size / 2, size / 2) <= 0f);
        }
        assertEquals(0, RoundGeometry.verticalInsetForWidth(384, 0, 128));
    }

    @Test
    public void radiusUsesShorterSide() {
        assertEquals(192, RoundGeometry.radius(384, 384));
        assertEquals(160, RoundGeometry.radius(320, 400));
        assertEquals(0, RoundGeometry.radius(0, 384));
    }

    @Test
    public void maxHeightForWidthMatchesInscribedRectangle() {
        // r=192, half=140 -> 2*sqrt(192²-140²) = 2*131.39 = 262.78
        assertEquals(262, RoundGeometry.maxHeightForWidth(W, H, 280));
        // 271 宽时：2*sqrt(192²-135²) = 2*136.52 = 273.05
        assertEquals(273, RoundGeometry.maxHeightForWidth(W, H, 271));
        // 宽度达到直径时没有可用高度
        assertEquals(0, RoundGeometry.maxHeightForWidth(W, H, 384));
        // 宽度超出直径同样返回 0，不能返回负数
        assertEquals(0, RoundGeometry.maxHeightForWidth(W, H, 1000));
    }

    @Test
    public void verticalInsetMovesRectangleInsideCircle() {
        int width = 280;
        int inset = RoundGeometry.verticalInsetForWidth(W, H, width);
        assertEquals(61, inset);
        // 用这个内缩量摆出来的矩形，四角必须刚好不超出圆
        int height = RoundGeometry.maxHeightForWidth(W, H, width);
        assertTrue(RoundGeometry.maxCornerDepth(W, H, width, height) <= 0f);
    }

    @Test
    public void verticalInsetDegeneratesToRadiusWhenWidthTooLarge() {
        // 宽度 >= 直径时没有合法高度，退化为整个半径（保守，但不会给 0 导致内容贴边）
        assertEquals(192, RoundGeometry.verticalInsetForWidth(W, H, 400));
    }

    @Test
    public void verticalInsetCentresBandOnTallForcedRoundScreens() {
        // A rectangular phone previewing the round layout has a centred circle;
        // the safe band must account for the unused top/bottom letterbox too.
        int width = 618;
        int height = RoundGeometry.maxHeightForWidth(1080, 1920, width);
        int inset = RoundGeometry.verticalInsetForWidth(1080, 1920, width);
        assertEquals(885, height);
        // Rounding the half-difference up preserves the old square-watch
        // values and keeps the integer band fully inside the circle.
        assertEquals((1920 - height + 1) / 2, inset);
        assertTrue(RoundGeometry.maxCornerDepth(1080, 1920, width, 1920 - 2 * inset) <= 0f);
    }

    @Test
    public void maxCornerDepthIsPositiveOnlyWhenCornerOutside() {
        android.graphics.Rect inside = new android.graphics.Rect(100, 100, 200, 200);
        assertTrue(RoundGeometry.maxCornerDepth(inside, 192, 192, 192) < 0f);

        // 四角正好落在圆周上：sqrt(2)*135.76 ≈ 192
        android.graphics.Rect onEdge = new android.graphics.Rect(56, 56, 328, 328);
        float depth = RoundGeometry.maxCornerDepth(onEdge, 192, 192, 192);
        assertEquals(0f, depth, 1.5f);

        android.graphics.Rect outside = new android.graphics.Rect(0, 0, 384, 384);
        assertTrue(RoundGeometry.maxCornerDepth(outside, 192, 192, 192) > 0f);

        // 空矩形不参与判定
        assertEquals(0f, RoundGeometry.maxCornerDepth(new android.graphics.Rect(), 192, 192, 192), 0f);
    }

    @Test
    public void cornerDepthForSizeEqualsRectVersion() {
        float a = RoundGeometry.cornerDepthForSize(280, 262, 192, 192, 192);
        float b = RoundGeometry.maxCornerDepth(W, H, 280, 262);
        assertEquals(b, a, 0.01f);
        // 无 Rect 版本不能在非法尺寸上抛异常或返回正数
        assertEquals(0f, RoundGeometry.cornerDepthForSize(0, 262, 192, 192, 192), 0f);
    }

    @Test
    public void isInsideCircleHandlesBoundary() {
        assertTrue(RoundGeometry.isInsideCircle(192, 192, 192, 192, 192));
        assertTrue(RoundGeometry.isInsideCircle(192 + 191, 192, 192, 192, 192));
        assertFalse(RoundGeometry.isInsideCircle(192 + 193, 192, 192, 192, 192));
        // 半径非法时不认为任何点在圆内
        assertFalse(RoundGeometry.isInsideCircle(0, 0, 0, 0, 0));
    }

    /**
     * 关键回归：新算法必须复现旧观感。
     *
     * <p>改造前 {@code BaseActivity} 是 {@code round(384*0.12)+dp2px(3)} = 46+6 = 52，
     * 内容宽 280px。新算法由 0.65 的带宽反解出 291px 列宽，(384-291)/2=46，
     * 再加同一个 3dp 余量，得到同一个 52px / 280px。
     */
    @Test
    public void contentWidthForBandReproducesLegacyColumn() {
        int width = RoundGeometry.contentWidthForBand(W, H, BAND);
        assertEquals(291, width);
        int legacyInset = Math.round(W * 0.12f) + 6;      // 46 + 3dp@2x
        int geometryInset = (W - width) / 2 + 6;           // 46 + 3dp@2x
        assertEquals(legacyInset, geometryInset);
        assertEquals(280, W - geometryInset * 2);
    }

    @Test
    public void contentWidthForBandScalesWithScreen() {
        // 320 圆表：r=160, band=208 -> 2*sqrt(160²-104²)=2*121.6=243
        assertEquals(243, RoundGeometry.contentWidthForBand(320, 320, BAND));
        // 方屏手机上带宽不再是约束：列宽收敛到屏宽本身
        int wide = RoundGeometry.contentWidthForBand(1080, 1920, BAND);
        assertTrue(wide > 0 && wide <= 1080);
    }

    @Test
    public void contentWidthForBandRejectsBadInput() {
        assertEquals(0, RoundGeometry.contentWidthForBand(0, 384, BAND));
        assertEquals(0, RoundGeometry.contentWidthForBand(384, 384, 0f));
        assertEquals(0, RoundGeometry.contentWidthForBand(384, 384, -1f));
        // 比例越界按 1.0 收口：带宽取满屏高时圆内无解，返回 0 由调用方兜底，
        // 绝不能返回一个负数或让上层算出 0 宽内容区
        assertEquals(0, RoundGeometry.contentWidthForBand(W, H, 5f));
    }

    @Test
    public void inscribedInsetFitsSquareInsideCircle() {
        // 384 直径：四边各让 384*(1-1/√2)/2 ≈ 56.2px，取整 57
        assertEquals(57, RoundGeometry.inscribedInsetPx(384));
        // 380 表盘 ≈ 55.6 → 56（RE 的 DisguiseRoundPadding 用的是同一公式）
        assertEquals(56, RoundGeometry.inscribedInsetPx(380));
        assertEquals(0, RoundGeometry.inscribedInsetPx(0));
        assertEquals(0, RoundGeometry.inscribedInsetPx(-10));
    }

    @Test
    public void heroWidthForInsetKeepsHeroInsideCircle() {
        // 40dp 内缩 @density2 = 80px，叠加顶栏约 40px 与 8dp 封面边距 => 封面顶约 136px；
        // 标题块 = 6dp 上边距 + 约 40px 标题高；容差 4px。
        int coverTop = 136, titleBlock = 52, tol = 4;
        int capped = RoundGeometry.heroWidthForInset(W, H, coverTop, 1.6f, titleBlock, tol);
        assertTrue("内缩下仍应给出正的列宽", capped > 0);
        assertTrue("内缩下英雄区应比带宽列窄", capped < RoundGeometry.contentWidthForBand(W, H, 0.70f));
        // 反代回测试口径：英雄区四角到圆心距离 <= 半径 + 容差
        double cy = H / 2d, r = Math.min(W, H) / 2d;
        double bottom = coverTop + capped / 1.6d + titleBlock;
        double dy = Math.max(Math.abs(coverTop - cy), Math.abs(bottom - cy));
        assertTrue("封面上边应在圆内",
                Math.sqrt((capped / 2d) * (capped / 2d) + (coverTop - cy) * (coverTop - cy)) <= r + tol);
        assertTrue("标题下边应在圆内",
                Math.sqrt((capped / 2d) * (capped / 2d) + dy * dy) <= r + tol);
        // 参数非法返回 0，由调用方退回默认列宽
        assertEquals(0, RoundGeometry.heroWidthForInset(0, H, coverTop, 1.6f, titleBlock, tol));
        assertEquals(0, RoundGeometry.heroWidthForInset(W, H, coverTop, 0f, titleBlock, tol));
    }
}
