package com.RobinNotBad.BiliClient.ui.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.google.android.material.card.MaterialCardView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.GraphicsMode;

import java.lang.reflect.Field;

/**
 * 防涟漪 guard 的描边回归用例。
 *
 * <p>背景（2026-12-05 手表反馈）：Android 9 手表上收藏夹选中行没有强调色描边，一加 13 正常。
 * 根因在 {@link CardRippleGuard}：Material 1.9 把 {@code MaterialCardView} 的描边画在
 * foreground 里（foreground = LayerDrawable[RippleDrawable, foregroundContentDrawable, 选中图标]，
 * {@code setStrokeColor/Width} 只改 foregroundContentDrawable），而 guard 为防 Ripple mask
 * 位图 OOM 直接 {@code setForeground(null)}，把描边层一并摘掉了。
 *
 * <p>这里钉住：guard 生效后 foreground 必须还在、涟漪层必须被换成透明层、描边仍能画出来。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class CardRippleGuardTest {

    private static final int ACCENT = 0xFFFE679A;

    @Before
    public void setUp() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        Shadows.shadowOf(am).setIsLowRamDevice(true);
        //guard 把设备判定缓存在静态字段里；测试进程复用 JVM，必须清掉别的用例留下的结果
        resetGuardCache();
    }

    @After
    public void tearDown() throws Exception {
        //别把"低内存设备"留给后面的用例
        Context context = ApplicationProvider.getApplicationContext();
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        Shadows.shadowOf(am).setIsLowRamDevice(false);
        resetGuardCache();
    }

    private static void resetGuardCache() throws Exception {
        Field disabled = CardRippleGuard.class.getDeclaredField("disabled");
        disabled.setAccessible(true);
        disabled.set(null, null);
    }

    private MaterialCardView newClickableCard() {
        Context context = ApplicationProvider.getApplicationContext();
        Context themed = new ContextThemeWrapper(context, R.style.Theme_BiliClient);
        MaterialCardView card = (MaterialCardView) LayoutInflater.from(themed)
                .inflate(R.layout.cell_choose, null);
        //Material 在 setClickable(true) 时才把 foreground 换成带 RippleDrawable 的 LayerDrawable，
        //收藏夹行正是 bind 期 setOnClickListener 后才可点
        card.setOnClickListener(v -> {
        });
        return card;
    }

    @Test
    public void guardKeepsForegroundAndStrokeLayer() {
        MaterialCardView card = newClickableCard();
        card.setStrokeColor(ACCENT);
        card.setStrokeWidth(4);

        CardRippleGuard.apply(card);

        assertNotNull("guard 不能把整块 foreground 摘掉：描边层就在 foreground 里",
                card.getForeground());
        assertFalse("foreground 里不应再留着 RippleDrawable（mask 位图 OOM 来源）",
                containsRipple(card.getForeground()));
        assertEquals(ACCENT, card.getStrokeColor());
        assertEquals(4, card.getStrokeWidth());
    }

    @Test
    public void guardedCardStillDrawsAccentStroke() {
        MaterialCardView card = newClickableCard();
        card.setStrokeColor(ACCENT);
        card.setStrokeWidth(4);

        CardRippleGuard.apply(card);

        int w = 160;
        int h = 120;
        card.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        card.layout(0, 0, w, h);
        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        card.draw(new Canvas(bitmap));

        //描边宽 4px、向内缩 2px：左边缘中间一行应能找到接近强调色的像素
        boolean found = false;
        for (int y = 0; y < h && !found; y++) {
            for (int x = 0; x < 6 && !found; x++) {
                if (closeTo(bitmap.getPixel(x, y), ACCENT)) found = true;
            }
        }
        assertTrue("guard 生效后描边必须仍能画出来（否则手表上的选中高亮会消失）", found);
    }

    private static boolean containsRipple(Drawable drawable) {
        if (drawable instanceof RippleDrawable) return true;
        if (drawable instanceof InsetDrawable) {
            return containsRipple(((InsetDrawable) drawable).getDrawable());
        }
        if (drawable instanceof LayerDrawable) {
            LayerDrawable layers = (LayerDrawable) drawable;
            for (int i = 0; i < layers.getNumberOfLayers(); i++) {
                if (containsRipple(layers.getDrawable(i))) return true;
            }
        }
        return false;
    }

    private static boolean closeTo(int actual, int expected) {
        return Math.abs(Color.alpha(actual) - Color.alpha(expected)) < 32
                && Math.abs(Color.red(actual) - Color.red(expected)) < 32
                && Math.abs(Color.green(actual) - Color.green(expected)) < 32
                && Math.abs(Color.blue(actual) - Color.blue(expected)) < 32;
    }
}
