package com.RobinNotBad.BiliClient.ui;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;

/**
 * Build assembleDebugAndroidTest with -PkitkatWatchUiTest; use adb shell am instrument
 * against the resulting KitkatWatchUiDeviceTest component.
 * The AndroidX runner can fail while loading its secondary DEX on Dalvik API 19.
 */
public final class KitkatWatchUiDeviceTest extends Instrumentation {
    @Override public void onCreate(Bundle args) { start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            if (Build.VERSION.SDK_INT != 19) throw new AssertionError("expected API 19");
            waitForIdleSync();
            final Throwable[] error = new Throwable[1];
            runOnMainSync(new Runnable() {
                @Override public void run() {
                    try {
                        checkRefresh();
                        status("PASS legacyProgressDiscIsActuallyDrawnWhenRefreshing");
                        checkVolume();
                        status("PASS legacyPlayerVolumeResourcesRenderLightAndCentered");
                    } catch (Throwable t) { error[0] = t; }
                }
            });
            if (error[0] != null) throw error[0];
            result.putString("stream", "OK (2 tests) SDK 19 " + Build.CPU_ABI);
            finish(Activity.RESULT_OK, result);
        } catch (Throwable t) {
            result.putString("stream", "FAIL: " + android.util.Log.getStackTraceString(t));
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void status(String msg) {
        Bundle b = new Bundle();
        b.putString("stream", msg + "\n");
        sendStatus(0, b);
    }

    private void checkRefresh() throws Exception {
        Context context = getTargetContext();
        int theme = lookup(context, "style", "Theme.BiliClient");
        context = new ContextThemeWrapper(context, theme);
        Class<?> type = context.getClassLoader()
                .loadClass("com.RobinNotBad.BiliClient.ui.widget.ReSwipeRefreshLayout");
        ViewGroup refresh = (ViewGroup) type.getConstructor(Context.class).newInstance(context);
        refresh.addView(new FrameLayout(context));
        int size = View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY);
        refresh.measure(size, size);
        refresh.layout(0, 0, 240, 240);
        type.getMethod("setColorSchemeColors", int[].class)
                .invoke(refresh, (Object) new int[]{Color.BLACK});
        type.getMethod("setRefreshing", boolean.class).invoke(refresh, true);
        for (int i = 0; i < refresh.getChildCount(); i++) {
            if (!(refresh.getChildAt(i) instanceof ImageView)) continue;
            ImageView indicator = (ImageView) refresh.getChildAt(i);
            check(indicator.getVisibility() == View.VISIBLE, "refresh indicator hidden");
            check((Boolean) type.getMethod("isRefreshing").invoke(refresh), "not refreshing");
            Bitmap pixels = render(indicator.getBackground());
            int pixel = pixels.getPixel(24, 24);
            pixels.recycle();
            check(pixel == 0xff262626, "incorrect refresh background: " + Integer.toHexString(pixel));
            type.getMethod("setRefreshing", boolean.class).invoke(refresh, false);
            return;
        }
        throw new AssertionError("refresh indicator missing");
    }

    private void checkVolume() {
        Context c = getTargetContext();
        whiteCenter(render(c.getResources().getDrawable(lookup(c, "drawable", "player_volume_down"))));
        whiteCenter(render(c.getResources().getDrawable(lookup(c, "drawable", "player_volume_up"))));
    }
    private static int lookup(Context context, String type, String name) {
        int id = context.getResources().getIdentifier(name, type, context.getPackageName());
        check(id != 0, "resource missing: " + name);
        return id;
    }

    private static Bitmap render(Drawable drawable) {
        Bitmap bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        drawable.setBounds(0, 0, 48, 48);
        drawable.draw(new Canvas(bitmap));
        return bitmap;
    }

    private static void whiteCenter(Bitmap bitmap) {
        int left = 48, top = 48, right = -1, bottom = -1, light = 0;
        for (int y = 0; y < 48; y++) {
            for (int x = 0; x < 48; x++) {
                int color = bitmap.getPixel(x, y);
                if (Color.alpha(color) < 128) continue;
                if (Color.red(color) >= 210 && Color.green(color) >= 210
                        && Color.blue(color) >= 210) light++;
                left = Math.min(left, x);
                right = Math.max(right, x);
                top = Math.min(top, y);
                bottom = Math.max(bottom, y);
            }
        }
        bitmap.recycle();
        check(light > 100, "not enough light pixels: " + light);
        check(Math.abs(left + right - 47) <= 2 && Math.abs(top + bottom - 47) <= 2,
                "icon off-center");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
