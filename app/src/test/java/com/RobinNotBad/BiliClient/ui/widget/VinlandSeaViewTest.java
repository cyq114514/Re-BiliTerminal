package com.RobinNotBad.BiliClient.ui.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 「文兰」插画的几何与取色回归：高度跟随宽度保持 2:1，画面各区域确实是登记表里的那组颜色。
 * 用 Robolectric 的原生图形实际绘制后逐点取色，不靠肉眼或截图。
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class VinlandSeaViewTest {

    private static VinlandSeaView view() {
        return new VinlandSeaView(ApplicationProvider.getApplicationContext());
    }

    private static int exactly(int size) {
        return View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY);
    }

    private static int unspecified() {
        return View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
    }

    @Test
    public void heightFollowsWidthAtTwoToOne() {
        VinlandSeaView view = view();
        int[][] sizes = {{1000, 500}, {280, 140}, {333, 167}, {1, 1}};
        for (int[] size : sizes) {
            view.measure(exactly(size[0]), unspecified());
            assertEquals("宽 " + size[0], size[0], view.getMeasuredWidth());
            assertEquals("宽 " + size[0] + " 的高应为宽的一半", size[1], view.getMeasuredHeight());
        }
    }

    @Test
    public void respectsParentHeightLimits() {
        VinlandSeaView view = view();
        //父容器限高：不超过上限
        view.measure(exactly(600), View.MeasureSpec.makeMeasureSpec(120, View.MeasureSpec.AT_MOST));
        assertEquals(120, view.getMeasuredHeight());
        //父容器明确指定高度（比如代码里写死）：照办，不硬撑回 2:1
        view.measure(exactly(600), exactly(200));
        assertEquals(200, view.getMeasuredHeight());
    }

    @Test
    public void sceneIsDrawnWithTheCodenamePalette() {
        VinlandSeaView view = view();
        view.layout(0, 0, 1000, 500);
        Bitmap bitmap = Bitmap.createBitmap(1000, 500, Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));

        assertColor("月亮", 0xFFD5D2BA, bitmap.getPixel(762, 146));
        assertColor("船帆挂在桅杆右侧", 0xFFD2D6D6, bitmap.getPixel(520, 300));
        assertColor("船身", 0xFF101820, bitmap.getPixel(500, 411));
        assertColor("近处的山", 0xFF344B5C, bitmap.getPixel(80, 300));
        assertColor("远处左边的山从近山的峰谷间露出", 0xFF526F8C, bitmap.getPixel(150, 268));
        assertColor("远处左边的山（第二处）", 0xFF526F8C, bitmap.getPixel(400, 275));
        assertColor("远处右边的山", 0xFF526F8C, bitmap.getPixel(880, 300));
        assertColor("海面", 0xFF233D50, bitmap.getPixel(60, 480));
        //渐变两端：顶端与卡片同色系，海平线上方最亮（x=610 这一段没有山）
        assertColor("天空顶端", 0xFF101820, bitmap.getPixel(560, 2));
        assertColor("海平线上方", 0xFF69869D, bitmap.getPixel(610, 338));
        //小圆角：四个角之外基本透明（留出抗锯齿边缘），紧挨圆角的中点基本不透明
        assertTrue("左上角应在圆角外：" + Integer.toHexString(bitmap.getPixel(0, 0)),
                (bitmap.getPixel(0, 0) >>> 24) <= 0x40);
        assertTrue("右下角应在圆角外：" + Integer.toHexString(bitmap.getPixel(999, 499)),
                (bitmap.getPixel(999, 499) >>> 24) <= 0x40);
        assertTrue((bitmap.getPixel(0, 3) >>> 24) >= 0xE0);
        assertTrue((bitmap.getPixel(999, 496) >>> 24) >= 0xE0);
    }

    @Test
    public void sceneScalesWithTheView() {
        VinlandSeaView view = view();
        view.layout(0, 0, 280, 140);
        Bitmap bitmap = Bitmap.createBitmap(280, 140, Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        assertColor("月亮随画面缩放", 0xFFD5D2BA, bitmap.getPixel(213, 42));
        assertColor("船帆随画面缩放", 0xFFD2D6D6, bitmap.getPixel(151, 98));
        assertColor("海面随画面缩放", 0xFF233D50, bitmap.getPixel(17, 135));
    }

    private static void assertColor(String what, int expected, int actual) {
        //渐变带抖动，各通道允许 3 级误差；纯色块应完全一致
        int tolerance = 3;
        String message = what + "：期望 " + Integer.toHexString(expected) + "，实际 " + Integer.toHexString(actual);
        assertEquals(message, 0xFF, actual >>> 24);
        assertTrue(message, Math.abs(((expected >> 16) & 0xFF) - ((actual >> 16) & 0xFF)) <= tolerance);
        assertTrue(message, Math.abs(((expected >> 8) & 0xFF) - ((actual >> 8) & 0xFF)) <= tolerance);
        assertTrue(message, Math.abs((expected & 0xFF) - (actual & 0xFF)) <= tolerance);
    }
}
