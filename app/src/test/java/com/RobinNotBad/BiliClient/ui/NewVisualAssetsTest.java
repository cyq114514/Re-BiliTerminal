package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;

import androidx.appcompat.content.res.AppCompatResources;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 新增矢量图标/应用图标渲染冒烟：路径写错时 drawable 仍能 inflate，但画出来是空的。
 *
 * <p>这里逐个画到 48×48 位图并检查存在不透明像素；不评价形状，只挡住“图标根本不显示”。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class NewVisualAssetsTest {

    private static final int[] NEW_ICONS = {
            R.drawable.icon_sound_cut,
            R.drawable.icon_sound_add,
            R.drawable.icon_subtitle,
            R.drawable.icon_danmaku_toggle,
            R.drawable.icon_loop,
            R.drawable.icon_loop_one,
            R.drawable.icon_rotate,
            R.drawable.icon_more_square,
            R.drawable.icon_media_previous,
            R.drawable.icon_media_next,
            R.drawable.icon_lock,
    };

    @Test
    public void newPlayerIconsDrawSomething() {
        Context context = ApplicationProvider.getApplicationContext();
        for (int id : NEW_ICONS) {
            Drawable drawable = AppCompatResources.getDrawable(context, id);
            assertNotNull("drawable 加载失败: " + id, drawable);
            Bitmap bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            drawable.setBounds(0, 0, 48, 48);
            drawable.draw(canvas);
            assertTrue("图标画出来是空的: " + id, hasVisiblePixel(bitmap));
        }
    }

    @Test
    public void appIconDrawsSomething() {
        Context context = ApplicationProvider.getApplicationContext();
        Drawable icon = AppCompatResources.getDrawable(context, R.mipmap.icon);
        assertNotNull(icon);
        Bitmap bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        icon.setBounds(0, 0, 48, 48);
        icon.draw(canvas);
        assertTrue(hasVisiblePixel(bitmap));
    }

    private static boolean hasVisiblePixel(Bitmap bitmap) {
        int[] pixels = new int[bitmap.getWidth() * bitmap.getHeight()];
        bitmap.getPixels(pixels, 0, bitmap.getWidth(), 0, 0,
                bitmap.getWidth(), bitmap.getHeight());
        for (int pixel : pixels) {
            if ((pixel >>> 24) != 0) return true;
        }
        return false;
    }
}