package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.search.SearchActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingMenuActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingUIActivity;
import com.RobinNotBad.BiliClient.util.ScreenProfile;

import java.io.File;

import org.junit.Test;
import org.junit.runner.RunWith;

/** Extra screenshots and concrete control geometry for the explicit two-watch audit. */
@RunWith(AndroidJUnit4.class)
public class WatchVisualAuditDeviceTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final UiDevice device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());

    @Test(timeout = 30000)
    public void menuCustomizationHasTwoReachableSections() {
        requireWatch();
        try (ActivityScenario<SettingMenuActivity> scenario = ActivityScenario.launch(
                new Intent(context, SettingMenuActivity.class))) {
            captureReachable(scenario, R.id.menu_enabled_items, "watch-audit-menu-enabled");
            captureReachable(scenario, R.id.menu_disabled_items, "watch-audit-menu-hidden");
        }
    }

    @Test(timeout = 30000)
    public void appearanceSettingsOpenActualWallpaperLibrary() {
        requireWatch();
        try (ActivityScenario<SettingUIActivity> scenario = ActivityScenario.launch(
                new Intent(context, SettingUIActivity.class))) {
            captureReachable(scenario, R.id.btn_wallpaper_library, "watch-audit-appearance");
            scenario.onActivity(activity -> assertTrue(activity.findViewById(R.id.btn_wallpaper_library).performClick()));
            assertTrue("The wallpaper library was not opened", device.wait(
                    androidx.test.uiautomator.Until.hasObject(androidx.test.uiautomator.By.text(
                            context.getString(R.string.wallpaper_library_title))), 8000));
            capture("watch-audit-wallpaper-library");
            device.pressBack();
        }
    }

    @Test(timeout = 30000)
    public void idleSearchHeaderControlsFitWatchViewport() {
        requireWatch();
        try (ActivityScenario<SearchActivity> scenario = ActivityScenario.launch(
                new Intent(context, SearchActivity.class))) {
            scenario.onActivity(activity -> {
                Rect header = visible(activity, R.id.search_header);
                Rect input = visible(activity, R.id.keywordInput);
                Rect submit = visible(activity, R.id.search);
                assertTrue("Search button no longer shares the search row", Rect.intersects(input, submit));
                assertTrue("Search target is outside the header", header.contains(submit.centerX(), submit.centerY()));
            });
            capture("watch-audit-search-header-idle");
        }
    }

    private void requireWatch() {
        String shape = InstrumentationRegistry.getArguments().getString("watchVisualAudit");
        org.junit.Assume.assumeTrue("Run the manual watch audit only", "round".equals(shape) || "square".equals(shape));
        assertEquals("Host/AOSP round profile disagrees", "round".equals(shape), ScreenProfile.isRoundScreen(context));
        assertEquals("Default application margin must stay 0%", 0, ScreenProfile.DEFAULT_ROUND_PADDING_PERCENT);
    }

    private <A extends Activity> void captureReachable(ActivityScenario<A> scenario, int id, String shot) {
        scenario.onActivity(activity -> {
            View view = activity.findViewById(id);
            assertNotNull("Missing expected control " + id, view);
            View targeted = view instanceof ViewGroup && ((ViewGroup) view).getChildCount() > 0
                    ? ((ViewGroup) view).getChildAt(0) : view;
            targeted.requestRectangleOnScreen(new Rect(0, 0, targeted.getWidth(), targeted.getHeight()), true);
        });
        SystemClock.sleep(250);
        scenario.onActivity(activity -> {
            View view = activity.findViewById(id);
            if (view instanceof ViewGroup && ((ViewGroup) view).getChildCount() > 0)
                view = ((ViewGroup) view).getChildAt(0);
            visible(activity, view, id);
        });
        capture(shot);
    }

    private static Rect visible(Activity activity, int id) {
        View view = activity.findViewById(id);
        return visible(activity, view, id);
    }

    private static Rect visible(Activity activity, View view, int id) {
        assertNotNull("Missing expected control " + id, view);
        Rect rect = new Rect();
        Point offset = new Point();
        assertTrue("Control is outside the visible viewport " + id,
                view.isShown() && view.getGlobalVisibleRect(rect, offset) && rect.width() > 0 && rect.height() > 0);
        ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
        Rect bounds = new Rect();
        assertTrue(decor.getGlobalVisibleRect(bounds));
        int centerX = offset.x + view.getWidth() / 2;
        int centerY = offset.y + view.getHeight() / 2;
        assertTrue("Unclipped control center lies outside its visible region " + id,
                rect.contains(centerX, centerY));
        return rect;
    }

    private void capture(String name) {
        File parent = new File(context.getExternalFilesDir(null), "ui-shots");
        assertTrue(parent.isDirectory() || parent.mkdirs());
        assertTrue("Screenshot failed: " + name, device.takeScreenshot(new File(parent, name + ".png")));
    }
}
