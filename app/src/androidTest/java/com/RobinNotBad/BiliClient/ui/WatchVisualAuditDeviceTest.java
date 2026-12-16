package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.Layout;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.live.LiveGuardRankActivity;
import com.RobinNotBad.BiliClient.api.LiveGuardRankApi;
import com.RobinNotBad.BiliClient.activity.search.SearchActivity;
import com.RobinNotBad.BiliClient.activity.search.SearchVideoFragment;
import com.RobinNotBad.BiliClient.activity.settings.SettingMenuActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingUIActivity;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.ui.theme.UiAlpha;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.switchmaterial.SwitchMaterial;

import java.io.File;
import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;
import org.junit.runner.RunWith;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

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
            scenario.onActivity(WatchVisualAuditDeviceTest::assertMenuHeadingSafe);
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

    @Test(timeout = 45000)
    public void settingsSwitchRowsUseSharedGlassCardFill() {
        requireWatch();
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        String alphaKey = SharedPreferencesUtil.UI_PANEL_ALPHA;
        boolean hadAlpha = prefs.contains(alphaKey);
        int previousAlpha = prefs.getInt(alphaKey, 0);
        assertTrue(prefs.edit().putInt(alphaKey, 0).commit());
        int glassFill = androidx.core.content.ContextCompat.getColor(context, R.color.card_bg_new);
        try {
            try (ActivityScenario<SettingUIActivity> scenario = ActivityScenario.launch(
                    new Intent(context, SettingUIActivity.class))) {
                captureReachable(scenario, R.id.switch_list_edge_motion, "watch-audit-glass-appearance-rows");
                scenario.onActivity(activity -> assertSwitchCardFill(
                        activity.findViewById(R.id.switch_list_edge_motion), glassFill));
            }
            try (ActivityScenario<SettingMenuActivity> scenario = ActivityScenario.launch(
                    new Intent(context, SettingMenuActivity.class))) {
                captureReachable(scenario, R.id.menu_enabled_items, "watch-audit-glass-menu-rows");
                scenario.onActivity(activity -> {
                    ViewGroup active = activity.findViewById(R.id.menu_enabled_items);
                    ViewGroup inactive = activity.findViewById(R.id.menu_disabled_items);
                    int rows = 0;
                    for (ViewGroup section : new ViewGroup[]{active, inactive}) {
                        for (int i = 0; i < section.getChildCount(); i++) {
                            View row = section.getChildAt(i);
                            if (!(row instanceof SwitchMaterial)) continue; // Empty-state text.
                            assertSwitchCardFill(row, glassFill);
                            rows++;
                        }
                    }
                    assertTrue("Menu did not inflate its dynamic switch rows", rows > 1);
                    View row = active.getChildAt(0);
                    assertTrue(prefs.edit().putInt(alphaKey, 50).commit());
                    UiAlpha.apply(row);
                    assertSwitchCardFill(row, UiAlpha.fade(glassFill, 50));
                    assertTrue(prefs.edit().putInt(alphaKey, 0).commit());
                    UiAlpha.apply(row);
                    assertSwitchCardFill(row, glassFill);
                });
            }
        } finally {
            SharedPreferences.Editor edit = prefs.edit();
            if (hadAlpha) edit.putInt(alphaKey, previousAlpha);
            else edit.remove(alphaKey);
            edit.commit();
        }
    }

    @Test(timeout = 30000)
    public void liveGuardRankingMalformedResponseCanRetryOnWatch() throws Exception {
        requireWatch();
        Field clientField = LiveGuardRankApi.class.getDeclaredField("anonymousClient");
        clientField.setAccessible(true);
        Object previous = clientField.get(null);
        AtomicInteger requests = new AtomicInteger();
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
            String json = requests.incrementAndGet() == 1
                    ? "{\"code\":0,\"data\":{\"list\":\"bad\"}}"
                    : "{\"code\":0,\"data\":{\"list\":[null,{\"rank\":1,\"accompany\":12,"
                            + "\"uinfo\":{\"base\":{\"name\":\"测试成员\"}}}]}}";
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK")
                    .body(ResponseBody.create(MediaType.parse("application/json"), json)).build();
        }).build();
        clientField.set(null, fixture);
        try (ActivityScenario<LiveGuardRankActivity> scenario = ActivityScenario.launch(
                new Intent(context, LiveGuardRankActivity.class).putExtra("room", 111L)
                        .putExtra("anchor", 222L))) {
            UiObject2 retry = device.wait(Until.findObject(
                    By.text(context.getString(R.string.live_guard_error))), 8000);
            assertNotNull("Malformed data should present a retry action", retry);
            retry.click();
            assertTrue("Retry should render a valid ranking item", device.wait(Until.hasObject(
                    By.text(context.getString(R.string.live_guard_name, 1, "测试成员"))), 8000));
            assertEquals(2, requests.get());
            capture("watch-audit-live-guard-rank-retry");
        } finally {
            clientField.set(null, previous);
            fixture.dispatcher().executorService().shutdown();
        }
    }

    private static void assertSwitchCardFill(View row, int expected) {
        assertTrue("The card should still be the original interactive switch", row instanceof SwitchMaterial);
        Drawable background = row.getBackground();
        assertNotNull("Settings switch must have a glass background", background);
        Rect previousBounds = new Rect(background.getBounds());
        Bitmap sample = Bitmap.createBitmap(160, 80, Bitmap.Config.ARGB_8888);
        try {
            background.setBounds(0, 0, sample.getWidth(), sample.getHeight());
            background.draw(new Canvas(sample));
            int center = sample.getPixel(80, 40);
            assertTrue("Row fill must use the standard card opacity: expected="
                            + Color.alpha(expected) + ", actual=" + Color.alpha(center),
                    Math.abs(Color.alpha(expected) - Color.alpha(center)) <= 1);
            // The bitmap stores premultiplied channels; allow one rounding step at low alpha.
            assertTrue("Row fill must use the standard card gray",
                    Math.abs(Color.red(expected) - Color.red(center)) <= 4
                            && Math.abs(Color.green(expected) - Color.green(center)) <= 4
                            && Math.abs(Color.blue(expected) - Color.blue(center)) <= 4);
            assertEquals("Rounded corners should remain transparent", 0, Color.alpha(sample.getPixel(0, 0)));
        } finally {
            background.setBounds(previousBounds);
            sample.recycle();
        }
    }

    @Test(timeout = 30000)
    public void idleSearchHeaderControlsFitWatchViewport() {
        requireWatch();
        try (ActivityScenario<SearchActivity> scenario = ActivityScenario.launch(
                new Intent(context, SearchActivity.class))) {
            // The launch scenario can be RESUMED while only the async-inflate placeholder exists.
            long deadline = SystemClock.elapsedRealtime() + 10000L;
            AtomicBoolean checked = new AtomicBoolean();
            do {
                scenario.onActivity(activity -> {
                    if (!laidOut(activity, R.id.search_header)
                            || !laidOut(activity, R.id.keywordInput)
                            || !laidOut(activity, R.id.search)) return;
                    Rect header = visible(activity, R.id.search_header);
                    Rect input = visible(activity, R.id.keywordInput);
                    Rect submit = visible(activity, R.id.search);
                    assertTrue("Search button no longer shares the search row", Rect.intersects(input, submit));
                    assertTrue("Search target is outside the header", header.contains(submit.centerX(), submit.centerY()));
                    checked.set(true);
                });
                if (checked.get()) break;
                SystemClock.sleep(50L);
            } while (SystemClock.elapsedRealtime() < deadline);
            assertTrue("Search header and controls did not finish inflating and measuring", checked.get());
            capture("watch-audit-search-header-idle");
        }
    }

    @Test(timeout = 30000)
    public void searchTabsAndLocalVideoResultsHaveCompactSpacing() throws ReflectiveOperationException {
        requireWatch();
        Field results = SearchVideoFragment.class.getDeclaredField("videoCardList");
        results.setAccessible(true);
        try (ActivityScenario<SearchActivity> scenario = ActivityScenario.launch(
                new Intent(context, SearchActivity.class))) {
            long deadline = SystemClock.elapsedRealtime() + 10000L;
            AtomicBoolean seeded = new AtomicBoolean();
            AtomicBoolean checked = new AtomicBoolean();
            do {
                scenario.onActivity(activity -> {
                    View tags = activity.findViewById(R.id.search_tabs_scroll);
                    if (!laidOut(activity, R.id.searchbar) || tags == null) return;
                    for (Fragment fragment : activity.getSupportFragmentManager().getFragments()) {
                        if (!(fragment instanceof SearchVideoFragment)) continue;
                        RecyclerView list = ((SearchVideoFragment) fragment).recyclerView;
                        if (list == null || list.getAdapter() == null) continue;
                        if (seeded.compareAndSet(false, true)) {
                            activity.findViewById(R.id.history_recyclerview).setVisibility(View.GONE);
                            activity.findViewById(R.id.clear_history).setVisibility(View.GONE);
                            activity.findViewById(R.id.suggestions_recyclerview).setVisibility(View.GONE);
                            tags.setVisibility(View.VISIBLE);
                            try {
                                @SuppressWarnings("unchecked") List<VideoCard> cards =
                                        (List<VideoCard>) results.get(fragment);
                                cards.add(new VideoCard("视频结果：利兹与青鸟", "测试", "70", "", 1L, ""));
                                cards.add(new VideoCard("视频结果：第二条", "测试", "30", "", 2L, ""));
                                list.getAdapter().notifyItemRangeInserted(0, 2);
                            } catch (IllegalAccessException e) {
                                throw new AssertionError(e);
                            }
                            return;
                        }
                        RecyclerView.ViewHolder card = list.findViewHolderForAdapterPosition(0);
                        if (!laidOut(activity, R.id.search_tabs_scroll) || card == null) return;
                        View header = activity.findViewById(R.id.search_header);
                        View pager = activity.findViewById(R.id.viewPager);
                        float density = activity.getResources().getDisplayMetrics().density;
                        int separation = Math.round(density);
                        if (pager.isLayoutRequested() || list.isLayoutRequested()
                                || pager.getPaddingTop() != header.getHeight() + separation) return;
                        int[] tagsPosition = new int[2];
                        int[] barPosition = new int[2];
                        int[] cardPosition = new int[2];
                        tags.getLocationOnScreen(tagsPosition);
                        View bar = activity.findViewById(R.id.searchbar);
                        bar.getLocationOnScreen(barPosition);
                        card.itemView.getLocationOnScreen(cardPosition);
                        int gap = cardPosition[1] - tagsPosition[1] - tags.getHeight();
                        int margin = Math.round(2 * density);
                        assertEquals(barPosition[1] + bar.getHeight(), tagsPosition[1]);
                        assertTrue("First card overlaps tabs or leaves excess space: " + gap,
                                gap >= 0 && gap <= separation + margin + 1);
                        ViewGroup.MarginLayoutParams lp =
                                (ViewGroup.MarginLayoutParams) card.itemView.getLayoutParams();
                        assertEquals(margin, lp.topMargin);
                        assertEquals(margin, lp.bottomMargin);
                        checked.set(true);
                        return;
                    }
                });
                if (!checked.get()) SystemClock.sleep(50L);
            } while (!checked.get() && SystemClock.elapsedRealtime() < deadline);
            assertTrue("Search tabs and offline results did not finish laying out", checked.get());
            assertTrue("The first result is not visible to the user", device.wait(
                    androidx.test.uiautomator.Until.hasObject(androidx.test.uiautomator.By.text(
                            "视频结果：利兹与青鸟")), 8000));
            device.waitForIdle(1500);
            // Wear can still be compositing the Activity entrance transition after layout.
            SystemClock.sleep(300L);
            capture("watch-audit-search-compact-results");
        }
    }

    private static void assertMenuHeadingSafe(SettingMenuActivity activity) {
        View enabled = activity.findViewById(R.id.menu_enabled_items);
        ViewGroup column = (ViewGroup) enabled.getParent();
        int original = activity.getResources().getDimensionPixelSize(R.dimen.activity_padding_horizontal);
        ScreenProfile.Profile profile = activity.getScreenProfile();
        int expected = profile.roundUi ? profile.contentInsetH : original;
        View root = activity.findViewById(android.R.id.content);
        int left = profile.roundUi ? Math.max(original, expected - root.getPaddingLeft()) : original;
        int right = profile.roundUi ? Math.max(original, expected - root.getPaddingRight()) : original;
        assertEquals("Wrong menu left inset for this device shape", left, column.getPaddingLeft());
        assertEquals("Wrong menu right inset for this device shape", right, column.getPaddingRight());
        if (!profile.roundUi) return;
        assertTrue("Round geometry did not provide a local inset", expected > original);

        int headingIndex = column.indexOfChild(enabled) - 1;
        assertTrue("Enabled heading was removed", headingIndex >= 0);
        TextView heading = (TextView) column.getChildAt(headingIndex);
        assertEquals(activity.getString(R.string.menu_sections_enabled), heading.getText().toString());
        Layout line = heading.getLayout();
        assertNotNull("Enabled heading was not laid out", line);
        assertEquals("Enabled heading should fit on a single line", 1, line.getLineCount());
        int[] at = new int[2];
        heading.getLocationOnScreen(at);
        float textLeft = at[0] + heading.getTotalPaddingLeft() + line.getLineLeft(0);
        float textRight = at[0] + heading.getTotalPaddingLeft() + line.getLineRight(0);
        float textTop = at[1] + heading.getTotalPaddingTop() + line.getLineTop(0);
        float textBottom = at[1] + heading.getTotalPaddingTop() + line.getLineBottom(0);

        View decor = activity.getWindow().getDecorView();
        decor.getLocationOnScreen(at);
        float cx = at[0] + decor.getWidth() / 2f;
        float cy = at[1] + decor.getHeight() / 2f;
        float radius = Math.min(decor.getWidth(), decor.getHeight()) / 2f;
        assertTrue("Visible heading text would cross the physical round mask",
                Math.hypot(Math.max(Math.abs(textLeft - cx), Math.abs(textRight - cx)),
                        Math.max(Math.abs(textTop - cy), Math.abs(textBottom - cy))) <= radius);
    }

    private void requireWatch() {
        String shape = InstrumentationRegistry.getArguments().getString("watchVisualAudit");
        org.junit.Assume.assumeTrue("Run the manual watch audit only", "round".equals(shape) || "square".equals(shape));
        assertEquals("Host/AOSP round profile disagrees", "round".equals(shape), ScreenProfile.isRoundScreen(context));
        assertEquals("Default application margin must stay 0%", 0, ScreenProfile.DEFAULT_ROUND_PADDING_PERCENT);
    }

    private <A extends Activity> void captureReachable(ActivityScenario<A> scenario, int id, String shot) {
        // Settings first install a loading placeholder, then async-inflate the actual content.
        // ActivityScenario.RESUMED does not mean the control exists or has been measured yet.
        long deadline = SystemClock.elapsedRealtime() + 8000;
        AtomicBoolean scrolled = new AtomicBoolean();
        do {
            scenario.onActivity(activity -> {
                View view = activity.findViewById(id);
                if (view == null) return;
                View target = view instanceof ViewGroup && ((ViewGroup) view).getChildCount() > 0
                        ? ((ViewGroup) view).getChildAt(0) : view;
                if (target.getWidth() <= 0 || target.getHeight() <= 0) return;
                target.requestRectangleOnScreen(new Rect(0, 0, target.getWidth(), target.getHeight()), true);
                scrolled.set(true);
            });
            if (scrolled.get()) break;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < deadline);
        assertTrue("Expected control did not finish inflating and measuring: " + id, scrolled.get());
        SystemClock.sleep(250);
        scenario.onActivity(activity -> {
            View view = activity.findViewById(id);
            if (view instanceof ViewGroup && ((ViewGroup) view).getChildCount() > 0)
                view = ((ViewGroup) view).getChildAt(0);
            visible(activity, view, id);
        });
        capture(shot);
    }

    private static boolean laidOut(Activity activity, int id) {
        View view = activity.findViewById(id);
        return view != null && view.getWidth() > 0 && view.getHeight() > 0;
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
