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
    private boolean wheelOnly;
    private String hiwearScale;
    private String hiwearAccountScale;
    private String hiwearAutoSuite, hiwearAutoScale;
    private boolean legacyResources;
    private boolean qookieTransferPreflight;
    private boolean menuGlyphs;
    private boolean notifications;
    private String playerMoreScale;
    private boolean commentPaging;
    private String watchLaterSuite, watchLaterScale;
    private boolean rotarySensitivity;
    private Bundle qookieTransferArgs;
    private Bundle settingsArgs;
    private Bundle imageBudgetArgs;
    private Bundle recommendCardsArgs;
    private Bundle codenameArgs;
    private Bundle pullArgs;
    private String shortMediaCase;
    private String offlineFeedShape;
    private boolean offlineAcore;

    @Override public void onCreate(Bundle args) {
        if (args != null && "hiwear-manual".equals(args.getString("suite"))) hiwearScale = args.getString("scale");
        if (args != null && "hiwear-account".equals(args.getString("suite"))) hiwearAccountScale = args.getString("scale");
        if (args != null && args.getString("suite", "").startsWith("hiwear-auto-")) {
            hiwearAutoSuite = args.getString("suite"); hiwearAutoScale = args.getString("scale");
        }
        wheelOnly = args != null && "wheel".equals(args.getString("suite"));
        boolean settings = args != null && "settings".equals(args.getString("suite"));
        boolean codename = args != null && "codename".equals(args.getString("suite"));
        boolean recommendCards = args != null && "recommend-cards".equals(args.getString("suite"));
        if (settings) settingsArgs = args;
        if (args != null && args.getString("suite", "").startsWith("image-budget-")) imageBudgetArgs = args;
        if (codename) codenameArgs = args;
        if (recommendCards) recommendCardsArgs = args;
        if (args != null && "compactRefresh".equals(args.getString("suite"))) pullArgs = args;
        if (args != null && "short-media".equals(args.getString("suite"))) shortMediaCase = args.getString("case");
        if (args != null && "offline-cache-feed".equals(args.getString("suite"))) {
            offlineFeedShape = args.getString("shape");
            offlineAcore = OfflineAcoreCrash.VALUE.equals(args.getString(OfflineAcoreCrash.ARG));
        }
        legacyResources = args != null && "legacy-resources".equals(args.getString("suite"));
        qookieTransferPreflight = args != null && "qookie-transfer-preflight".equals(args.getString("suite"));
        if (args != null && "qookie-transfer-send".equals(args.getString("suite"))) qookieTransferArgs = args;
        menuGlyphs = args != null && "menu-glyphs".equals(args.getString("suite"));
        notifications = args != null && "notifications".equals(args.getString("suite"));
        if (args != null && "player-more-sort".equals(args.getString("suite"))) playerMoreScale = args.getString("scale");
        commentPaging = args != null && "comment-paging".equals(args.getString("suite"));
        if (args != null && args.getString("suite", "").startsWith("watch-later-")) {
            watchLaterSuite = args.getString("suite");
            watchLaterScale = args.getString("scale");
        }
        rotarySensitivity = args != null && "rotary-sensitivity".equals(args.getString("suite"));
        if (hiwearAutoSuite != null || hiwearAccountScale != null || hiwearScale != null || watchLaterSuite != null || playerMoreScale != null || commentPaging || rotarySensitivity || notifications || menuGlyphs || legacyResources || qookieTransferPreflight || qookieTransferArgs != null || settings || imageBudgetArgs != null || codename || recommendCards || pullArgs != null || shortMediaCase != null || offlineFeedShape != null) {
            // Apps install their own secondary DEX, not this separate instrumentation APK. The
            // framework runner is not AndroidJUnitRunner: attach both APKs before using helpers.
            if (Build.VERSION.SDK_INT < 21) {
                androidx.multidex.MultiDex.installInstrumentation(getContext(), getTargetContext());
            }
        }
        start();
    }
    // Test-only passive observation of the real targeted Activity pause. Never
    // call a lifecycle method ourselves or intercept the normal Instrumentation.
    interface PauseObservation {
        void beforePause(Activity activity);
        void afterPause(Activity activity);
    }
    private volatile PauseObservation rotaryPauseObservation;
    void setRotaryPauseObservation(PauseObservation observation) {
        rotaryPauseObservation = observation;
    }
    @Override public void callActivityOnPause(Activity activity) {
        PauseObservation observation = rotaryPauseObservation;
        if (observation != null) observation.beforePause(activity);
        try { super.callActivityOnPause(activity); }
        finally { if (observation != null) observation.afterPause(activity); }
    }

    @Override public boolean onException(Object obj, Throwable e) {
        if (pullArgs != null) KitkatPullRefreshAcceptance.recordCrash(e);
        return super.onException(obj, e);
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            if (hiwearAutoSuite != null) {
                LegacyResourcesAcceptance.seed(this);
                if (!"180".equals(hiwearAutoScale) || !hiwearAutoSuite.matches("hiwear-auto-(square|round)"))
                    throw new IllegalArgumentException("unexpected automatic HiWear fixture");
                HiwearLegacyAutomaticContract.run(this, hiwearAutoSuite.endsWith("-round") ? "round" : "square");
                result.putString("stream", "PASS " + hiwearAutoSuite.replace('-', ' ') + " SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (hiwearAccountScale != null) {
                LegacyResourcesAcceptance.seed(this);
                if (!"100".equals(hiwearAccountScale) && !"180".equals(hiwearAccountScale))
                    throw new IllegalArgumentException("unexpected HiWear account scale");
                float scale = Integer.parseInt(hiwearAccountScale)/100f;
                com.RobinNotBad.BiliClient.hiwear.HiwearAccountUiContract.run(this, scale, "square");
                com.RobinNotBad.BiliClient.hiwear.HiwearAccountUiContract.run(this, scale, "round");
                result.putString("stream", "PASS hiwear account SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (hiwearScale != null) {
                LegacyResourcesAcceptance.seed(this);
                if (!"100".equals(hiwearScale) && !"180".equals(hiwearScale))
                    throw new IllegalArgumentException("unexpected announcement scale");
                float scale = Integer.parseInt(hiwearScale)/100f;
                HiwearManualAnnouncementContract.run(this, scale, "square");
                HiwearManualAnnouncementContract.run(this, scale, "round");
                result.putString("stream", "PASS hiwear manual SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (watchLaterSuite != null) {
                LegacyResourcesAcceptance.seed(this);
                if (!watchLaterSuite.matches("watch-later-(options|removal)-(square|round)")
                        || watchLaterScale == null || !watchLaterScale.matches("100|150|180"))
                    throw new IllegalArgumentException("unexpected watch-later fixture");
                new WatchLaterMenuContract(this, watchLaterSuite.endsWith("-round"),
                        Integer.parseInt(watchLaterScale), watchLaterSuite.contains("-removal-")).run();
                result.putString("stream", "PASS " + watchLaterSuite.replace('-', ' ') + " SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (rotarySensitivity) {
                LegacyResourcesAcceptance.seed(this);
                new LegacyRotarySensitivityAcceptance(this).run();
                result.putString("stream", "PASS rotary sensitivity SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (playerMoreScale != null) {
                LegacyResourcesAcceptance.seed(this);
                if (!"100".equals(playerMoreScale) && !"180".equals(playerMoreScale))
                    throw new IllegalArgumentException("unexpected player More scale");
                PlayerMoreSortTouch.runSettings(this, Integer.parseInt(playerMoreScale)/100f, true);
                result.putString("stream", "PASS player more sort SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (notifications) {
                LegacyResourcesAcceptance.seed(this);
                new NotificationAcceptance(this).run();
                result.putString("stream", "PASS notifications SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (commentPaging) {
                LegacyResourcesAcceptance.seed(this);
                new LegacyCommentPagingAcceptance(this).run();
                result.putString("stream", "PASS comment paging SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (menuGlyphs) {
                LegacyResourcesAcceptance.seed(this);
                MenuMediaGlyphContract.run(this, false);
                MenuMediaGlyphContract.run(this, true);
                result.putString("stream", "PASS menu glyphs SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (imageBudgetArgs != null) {
                LegacyResourcesAcceptance.seed(this);
                new LegacyImageCacheBudgetAcceptance(this).run(imageBudgetArgs);
                result.putString("stream", "PASS " + imageBudgetArgs.getString("suite").replace('-', ' ')
                        + " SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (qookieTransferArgs != null) {
                String mode = LegacyQookieTransferFixture.serve(this, qookieTransferArgs);
                result.putString("stream", "PASS qookie transfer transport " + mode + " SDK 19");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (qookieTransferPreflight) {
                LegacyQookieTransferFixture.preflight(this);
                result.putString("stream", "PASS qookie transfer preflight SDK 19");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (legacyResources) {
                if (Build.VERSION.SDK_INT == 19) LegacyQookieTransferFixture.beginRender(this);
                new LegacyResourcesAcceptance(this).run();
                if (Build.VERSION.SDK_INT == 19) LegacyQookieTransferFixture.emitSources(this);
                result.putString("stream", "PASS legacy resources SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (offlineFeedShape != null) {
                if (!"square".equals(offlineFeedShape) && !"round".equals(offlineFeedShape))
                    throw new IllegalArgumentException("unknown offline feed shape");
                OfflineFeedPlaybackDeviceTest.run(this, "round".equals(offlineFeedShape), offlineAcore);
                result.putString("stream", "PASS offline-cache-feed " + offlineFeedShape + " SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (shortMediaCase != null) {
                if ("enhanced".equals(shortMediaCase)) {
                    ShortVideoLoadDeviceTest.enhanced(this);
                } else if (!"expiry".equals(shortMediaCase) && !"manual".equals(shortMediaCase))
                    throw new IllegalArgumentException("unknown short-media case");
                else ShortVideoLoadDeviceTest.run(this, "manual".equals(shortMediaCase));
                result.putString("stream", "PASS short-media " + shortMediaCase + " SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (recommendCardsArgs != null) {
                new RecommendCardsAcceptance(this).run(recommendCardsArgs);
                result.putString("stream", "PASS recommendation cards SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (settingsArgs != null) {
                new SettingsAcceptance(this).run(settingsArgs);
                result.putString("stream", "PASS settings SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (codenameArgs != null) {
                new CodenameAcceptance(this).run(codenameArgs);
                result.putString("stream", "PASS codename SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (pullArgs != null) {
                new KitkatPullRefreshAcceptance(this).run(pullArgs);
                result.putString("stream", "PASS compactRefresh SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (wheelOnly) {
                checkWheel();
                result.putString("stream", "PASS wheel SDK " + Build.VERSION.SDK_INT);
                finish(Activity.RESULT_OK, result);
                return;
            }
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

    // Keep AndroidX and app types out of the Dalvik runner's startup DEX.
    private void checkWheel() throws Exception {
        Context c = getTargetContext();
        check(c.getSharedPreferences("default", 0).edit()
                .putBoolean("setup", true).putInt("update_log_seen_code", Integer.MAX_VALUE)
                .putBoolean("player_qookie_global_enable", true).putBoolean("qookie_menu_enable", true)
                .putBoolean("ui_disable_animation", false).putInt("ui_anim_scale", 100)
                .putString("menu_sort", "recommend;popular;hotsearch;short_video;bangumi;settings;search;local")
                .putBoolean("menu_popular", true).putBoolean("menu_hotsearch", true)
                .putBoolean("menu_short_video", true).putBoolean("menu_bangumi", true).commit(), "prefs");
        final Activity activity = startActivitySync(new android.content.Intent()
                .setClassName(c, "com.RobinNotBad.BiliClient.activity.MenuActivity")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        waitForIdleSync();
        android.os.SystemClock.sleep(1000);
        final Throwable[] failure = new Throwable[1];
        runOnMainSync(new Runnable() {
            @Override public void run() {
                try {
                    java.lang.reflect.Field field = activity.getClass().getDeclaredField("wheelMenu");
                    field.setAccessible(true);
                    View wheel = (View) field.get(activity);
                    check(wheel != null && wheel.isShown() && wheel.getAlpha() == 1f
                            && wheel.getScaleX() == 1f, "wheel not visible");
                    java.lang.reflect.Field page = activity.getClass().getDeclaredField("wheelPage");
                    page.setAccessible(true);
                    int w = wheel.getWidth(), h = wheel.getHeight();
                    Bitmap pixels = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(pixels);
                    for (int direction : new int[]{1, -1}) {
                        float y = h / 2f + direction * Math.min(w, h) * 1.25f * 111f / 440f;
                        long now = android.os.SystemClock.uptimeMillis();
                        for (int action = 0; action <= 1; action++) {
                            android.view.MotionEvent event = android.view.MotionEvent.obtain(
                                    now, now, action, w / 2f, y, 0);
                            wheel.dispatchTouchEvent(event);
                            event.recycle();
                        }
                        int expected = direction == 1 ? 1 : 0;
                        check(page.getInt(activity) == expected, "wrong page");
                        float progress = (Float) wheel.getClass().getMethod("getPageTurnProgress").invoke(wheel);
                        check(progress < 1f, "fade not running");
                        pixels.eraseColor(Color.TRANSPARENT);
                        wheel.draw(canvas);
                        boolean drawn = false;
                        for (int x = 0; x < w; x += 2) {
                            if (Color.alpha(pixels.getPixel(x, (int) y)) > 0) drawn = true;
                        }
                        check(drawn, "empty wheel frame");
                        status("PASS animated page " + expected + " progress=" + progress);
                    }
                    pixels.recycle();
                } catch (Throwable t) { failure[0] = t; }
                finally { activity.finish(); }
            }
        });
        if (failure[0] != null) throw new AssertionError(failure[0]);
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
