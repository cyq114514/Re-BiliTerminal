package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.widget.ReSwipeRefreshLayout;

import org.junit.Test;
import org.junit.runner.RunWith;

/** Runs only in the isolated legacy Android watch lab, not the regular API 26+ matrix. */
@RunWith(AndroidJUnit4.class)
public class KitkatWatchUiDeviceTest {
    @Test public void legacyProgressDiscIsActuallyDrawnWhenRefreshing() {
        assumeTrue(Build.VERSION.SDK_INT < 21);
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            Context context = new ContextThemeWrapper(instrumentation.getTargetContext(), R.style.Theme_BiliClient);
            ReSwipeRefreshLayout refresh = new ReSwipeRefreshLayout(context);
            refresh.addView(new FrameLayout(context));
            int size = View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY);
            refresh.measure(size, size);
            refresh.layout(0, 0, 240, 240);
            refresh.setColorSchemeColors(Color.BLACK);
            refresh.setRefreshing(true);
            for (int i = 0; i < refresh.getChildCount(); i++) {
                if (refresh.getChildAt(i) instanceof ImageView) {
                    ImageView indicator = (ImageView) refresh.getChildAt(i);
                    assertEquals(View.VISIBLE, indicator.getVisibility());
                    assertTrue(refresh.isRefreshing());
                    Bitmap pixels = render(indicator.getBackground());
                    assertEquals(0xFF262626, pixels.getPixel(24, 24));
                    pixels.recycle();
                    refresh.setRefreshing(false);
                    return;
                }
            }
            throw new AssertionError("Refresh indicator image was not present");
        });
    }

    @Test public void legacyPlayerVolumeResourcesRenderLightAndCentered() {
        assumeTrue(Build.VERSION.SDK_INT < 21);
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertWhiteCenter(render(context.getResources().getDrawable(R.drawable.player_volume_down)));
        assertWhiteCenter(render(context.getResources().getDrawable(R.drawable.player_volume_up)));
    }

    private static Bitmap render(Drawable drawable) {
        Bitmap bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        drawable.setBounds(0, 0, 48, 48);
        drawable.draw(new Canvas(bitmap));
        return bitmap;
    }

    private static void assertWhiteCenter(Bitmap bitmap) {
        int left = 48, top = 48, right = -1, bottom = -1, light = 0;
        for (int y = 0; y < 48; y++) {
            for (int x = 0; x < 48; x++) {
                int color = bitmap.getPixel(x, y);
                if (Color.alpha(color) < 128) continue;
                if (Color.red(color) >= 210 && Color.green(color) >= 210 && Color.blue(color) >= 210) light++;
                left = Math.min(left, x);
                right = Math.max(right, x);
                top = Math.min(top, y);
                bottom = Math.max(bottom, y);
            }
        }
        bitmap.recycle();
        assertTrue(light > 100);
        assertEquals(47, left + right, 2);
        assertEquals(47, top + bottom, 2);
    }
}
