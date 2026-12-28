package com.RobinNotBad.BiliClient.ui.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** 圆形滑块 Drawable：非方形 bounds 仍按最短边画正圆，tint/alpha 生效。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CircleDrawableTest {

    private static final class Recorder extends Canvas {
        int count;
        float cx;
        float cy;
        float radius;
        int color;
        int alpha;

        @Override
        public void drawCircle(float cx, float cy, float radius, Paint paint) {
            count++;
            this.cx = cx;
            this.cy = cy;
            this.radius = radius;
            this.color = paint.getColor();
            this.alpha = paint.getAlpha();
        }
    }

    @Test
    public void nonSquareBoundsStillDrawPerfectCircle() {
        CircleDrawable d = new CircleDrawable(100, 100, Color.RED);
        d.setBounds(0, 0, 200, 100);
        Recorder canvas = new Recorder();
        d.draw(canvas);
        assertEquals(1, canvas.count);
        assertEquals(100f, canvas.cx, 0.01f);
        assertEquals(50f, canvas.cy, 0.01f);
        assertEquals(50f, canvas.radius, 0.01f);
        assertEquals(Color.RED, canvas.color);
    }

    @Test
    public void maxDiameterKeepsDotInsideLargerThumbBounds() {
        CircleDrawable d = new CircleDrawable(40, 40, 24, Color.WHITE);
        d.setBounds(0, 0, 80, 80);
        Recorder canvas = new Recorder();
        d.draw(canvas);
        assertEquals(1, canvas.count);
        assertEquals(40f, canvas.cx, 0.01f);
        assertEquals(40f, canvas.cy, 0.01f);
        assertEquals(12f, canvas.radius, 0.01f);
        assertEquals(40, d.getIntrinsicWidth());
        assertEquals(40, d.getIntrinsicHeight());
    }

    @Test
    public void tintAndAlphaAffectDrawnCircle() {
        CircleDrawable d = new CircleDrawable(20, 20, Color.WHITE);
        d.setTint(Color.GREEN);
        d.setAlpha(128);
        d.setBounds(0, 0, 50, 50);
        Recorder canvas = new Recorder();
        d.draw(canvas);
        assertEquals(1, canvas.count);
        assertEquals(25f, canvas.cx, 0.01f);
        assertEquals(25f, canvas.cy, 0.01f);
        assertEquals(25f, canvas.radius, 0.01f);
        assertEquals(128, canvas.alpha);
        assertEquals(255, Color.green(canvas.color));
        assertEquals(0, Color.red(canvas.color));
        assertEquals(0, Color.blue(canvas.color));
    }

    @Test
    public void statefulTintListUsesPressedStateColor() {
        ColorStateList states = new ColorStateList(
                new int[][]{{android.R.attr.state_pressed}, {}},
                new int[]{Color.RED, Color.BLUE});
        CircleDrawable d = new CircleDrawable(20, 20, Color.WHITE);
        d.setTintList(states);
        assertTrue(d.isStateful());
        d.setState(new int[]{android.R.attr.state_pressed});
        d.setBounds(0, 0, 20, 20);
        Recorder canvas = new Recorder();
        d.draw(canvas);
        assertEquals(Color.RED, canvas.color);
    }

    @Test
    public void emptyBoundsDrawNothing() {
        CircleDrawable d = new CircleDrawable(20, 20, Color.RED);
        d.setBounds(0, 0, 0, 0);
        Recorder canvas = new Recorder();
        d.draw(canvas);
        assertEquals(0, canvas.count);
        assertFalse(d.getIntrinsicWidth() <= 0);
        assertEquals(d.getIntrinsicWidth(), d.getIntrinsicHeight());
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void pixelsPreserveAlphaAndHonorModeAndExplicitFilter() {
        android.graphics.Bitmap image = android.graphics.Bitmap.createBitmap(80, 20,
                android.graphics.Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        CircleDrawable d = new CircleDrawable(20, 0x80ff0000);
        d.setBounds(0, 0, 80, 20);
        d.setTintList(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{0x8000ff00, Color.BLUE}));
        d.setAlpha(128);
        d.draw(canvas);
        assertEquals(32, Color.alpha(image.getPixel(40, 10)));
        assertEquals(0, image.getPixel(20, 10));
        image.eraseColor(0);
        d.setAlpha(255);
        d.setState(new int[]{android.R.attr.state_enabled});
        d.setTintMode(android.graphics.PorterDuff.Mode.SRC);
        d.draw(canvas);
        assertEquals(Color.BLUE, image.getPixel(40, 10));
        image.eraseColor(0);
        d.setColorFilter(new android.graphics.PorterDuffColorFilter(Color.YELLOW,
                android.graphics.PorterDuff.Mode.SRC));
        d.draw(canvas);
        assertEquals(Color.YELLOW, image.getPixel(40, 10));
        image.recycle();
    }
}
