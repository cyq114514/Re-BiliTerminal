package com.RobinNotBad.BiliClient.ui.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.view.View;
import android.widget.FrameLayout;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LensWallpaperTest {
    @Test public void zoomOnlyInsideIconAndRestoreOnDisable() {
        Context context = ApplicationProvider.getApplicationContext();
        FrameLayout root = new FrameLayout(context);
        LensWallpaper wallpaper = new LensWallpaper(context);
        root.addView(wallpaper);
        FrameLayout content = new FrameLayout(context);
        content.setId(android.R.id.content);
        root.addView(content);
        View icon = new View(context);
        icon.setId(R.id.menu_icon);
        content.addView(icon, 160, 160);
        Bitmap source = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888);
        for (int x = 0; x < 240; x++) {
            for (int y = 0; y < 240; y++) source.setPixel(x, y, Color.rgb(x, y, 0));
        }
        wallpaper.setImageBitmap(source);
        wallpaper.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
        int exact = View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY);
        root.measure(exact, exact);
        root.layout(0, 0, 240, 240);
        Bitmap output = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);
        wallpaper.draw(canvas);
        int original = Color.red(output.getPixel(140, 80));
        int outside = output.getPixel(190, 80);
        wallpaper.setLensesEnabled(true);
        wallpaper.onPreDraw();
        wallpaper.draw(canvas);
        int normal = Color.red(output.getPixel(140, 80));
        assertTrue(normal < original);
        assertEquals(outside, output.getPixel(190, 80));
        icon.setPressed(true);
        wallpaper.onPreDraw();
        wallpaper.draw(canvas);
        assertTrue(Color.red(output.getPixel(140, 80)) < normal);
        wallpaper.setLensesEnabled(false);
        wallpaper.draw(canvas);
        assertEquals(original, Color.red(output.getPixel(140, 80)));
    }
}
