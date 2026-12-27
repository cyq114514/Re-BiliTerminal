package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.user.favorite.FavouriteOpusListActivity;
import com.RobinNotBad.BiliClient.ui.widget.QookieQuickPanelView;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.RotaryScrollHelper;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;

/** Offline native Activity/HTTP boundary contract for the real article favorites entry. */
final class CrownPagingContract {
    private static final String PATH = "/x/polymer/web-dynamic/v1/opus/favlist";
    private static final String TITLE = "离线第2页";
    private static final String ROTARY = "ui_rotatory_enable";

    private interface Condition {
        boolean check(FavouriteOpusListActivity activity);
    }

    static void run() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        Context context = inst.getTargetContext();
        assertTrue("isolated disposable emulator only",
                "com.RobinNotBad.BiliClient.re.test".equals(context.getPackageName())
                        && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE)));
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        assertEquals("synthetic guest only", 0L, prefs.getLong(SharedPreferencesUtil.mid, 0));
        Map<String, ?> before = prefs.getAll();
        String quick = SharedPreferencesUtil.QOOKIE_QUICK_ACTIONS;
        String[] toggles = {ROTARY, SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE,
                SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE,
                SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK, SharedPreferencesUtil.UPDATE_CHECK_ON_START};
        CountDownLatch firstArrival = new CountDownLatch(1), firstRelease = new CountDownLatch(1);
        CountDownLatch secondArrival = new CountDownLatch(1), secondRelease = new CountDownLatch(1);
        AtomicInteger first = new AtomicInteger(), second = new AtomicInteger();
        AtomicInteger wrongPage = new AtomicInteger(), writes = new AtomicInteger();

        Field instance = NetWorkUtil.class.getDeclaredField("INSTANCE");
        instance.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> clients = (AtomicReference<OkHttpClient>) instance.get(null);
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request request = chain.request();
            String body = "{\"code\":-404}";
            if (!"GET".equals(request.method())) {
                writes.incrementAndGet();
            } else if ("api.bilibili.com".equals(request.url().host())
                    && PATH.equals(request.url().encodedPath())) {
                String page = request.url().queryParameter("page");
                if (!request.url().isHttps() || !"10".equals(request.url().queryParameter("page_size"))) {
                    wrongPage.incrementAndGet();
                } else if ("1".equals(page)) {
                    first.incrementAndGet();
                    firstArrival.countDown();
                    hold(firstRelease);
                    // An empty but nonterminal response is legal. It creates a real visible
                    // list at its boundary without relying on a scroll listener or fake layout.
                    body = "{\"code\":0,\"data\":{\"has_more\":true,\"items\":[]}}";
                } else if ("2".equals(page)) {
                    second.incrementAndGet();
                    secondArrival.countDown();
                    hold(secondRelease);
                    body = "{\"code\":0,\"data\":{\"has_more\":false,\"items\":[{"
                            + "\"opus_id\":\"74000582\",\"title\":\"" + TITLE + "\","
                            + "\"content\":\"offline\",\"cover\":\"\",\"time_text\":\"今天\"}]}}";
                } else {
                    wrongPage.incrementAndGet();
                }
            }
            // Every request ends at the fixture, never at a socket.
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("offline crown paging fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
        }).build();

        Field panelField = BaseActivity.class.getDeclaredField("quickPanel");
        panelField.setAccessible(true);
        Field panelScroll = QookieQuickPanelView.class.getDeclaredField("scroll");
        panelScroll.setAccessible(true);
        OkHttpClient original = clients.getAndSet(fixture);
        UiDevice device = UiDevice.getInstance(inst);
        try {
            SharedPreferences.Editor edit = prefs.edit().remove(quick);
            for (String toggle : toggles) edit.putBoolean(toggle, ROTARY.equals(toggle));
            assertTrue(edit.commit());
            try (ActivityScenario<FavouriteOpusListActivity> scenario = ActivityScenario.launch(
                    new Intent(context, FavouriteOpusListActivity.class))) {
                assertTrue("actual first page request arrived", firstArrival.await(8, TimeUnit.SECONDS));
                await(scenario, "first page visible and still refreshing", a ->
                        a.swipeRefreshLayout.isRefreshing() && a.recyclerView.isShown()
                                && a.recyclerView.getHeight() > 0
                                && !a.recyclerView.canScrollVertically(1));
                scenario.onActivity(a -> {
                    assertTrue(send(a, -1f));
                    assertEquals("do not request page 2 before the initial page", 1, a.page);
                });
                assertEquals(0, second.get());
                capture(context, device, "crown-paging-first-loading");

                firstRelease.countDown();
                await(scenario, "page 1 settled with a possible next page", a ->
                        !a.swipeRefreshLayout.isRefreshing() && !a.bottom
                                && settled(a.recyclerView) && !a.recyclerView.canScrollVertically(1));
                scenario.onActivity(a -> {
                    assertEquals(1, a.page);
                    assertTrue(send(a, 1f));
                    assertTrue(send(a, -0.00001f));
                    assertEquals("direction and subpixel events do not turn the page", 1, a.page);
                    assertTrue(send(a, 1f)); // clear any fractional movement before the owner change
                });

                // Introduce a real, separately focused native scroll container. Its tiny
                // event cannot donate a pixel to the actual favorites list on owner change.
                AtomicReference<ScrollView> previousOwner = new AtomicReference<>();
                AtomicReference<String> formerGeometry = new AtomicReference<>("not attached");
                scenario.onActivity(a -> {
                    int height = Math.max(40, a.recyclerView.getHeight() / 3);
                    int width = Math.max(40, a.recyclerView.getWidth() / 3);
                    ScrollView separate = new ScrollView(a);
                    View child = new View(a);
                    child.setFocusableInTouchMode(true);
                    // A native ScrollView measures content with UNSPECIFIED height.
                    // A plain View's LayoutParams height alone is not its desired height.
                    child.setMinimumHeight(height * 4);
                    separate.addView(child, new FrameLayout.LayoutParams(width, height * 4));
                    FrameLayout host = a.findViewById(android.R.id.content);
                    host.addView(separate, new FrameLayout.LayoutParams(width, height));
                    previousOwner.set(separate);
                });
                await(scenario, "other native scroll owner attached", a -> {
                    ScrollView v = previousOwner.get();
                    if (v == null || v.getChildCount() != 1) return false;
                    View child = v.getChildAt(0);
                    formerGeometry.set("viewport=" + v.getWidth() + "x" + v.getHeight()
                            + ", childMeasuredH=" + child.getMeasuredHeight() + ", childH=" + child.getHeight()
                            + ", attached=" + v.isAttachedToWindow() + ", shown=" + v.isShown()
                            + ", canDown=" + v.canScrollVertically(1) + ", windowFocus=" + a.hasWindowFocus());
                    return v.isAttachedToWindow() && v.isShown() && v.getWidth() > 0 && v.getHeight() > 0
                            && child.getHeight() > v.getHeight() && v.canScrollVertically(1);
                }, formerGeometry);
                scenario.onActivity(a -> {
                    ScrollView v = previousOwner.get();
                    View child = v.getChildAt(0);
                    assertTrue(child.requestFocus());
                    v.scrollTo(0, 0);
                    assertSame(child, v.findFocus());
                    assertSame("former scroll owner actually owns production root focus", child,
                            a.getWindow().getDecorView().getRootView().findFocus());
                    assertTrue(v.canScrollVertically(1));
                    System.out.println("CROWN_PAGING_OTHER_OWNER " + formerGeometry.get());
                    int offsetBefore = v.getScrollY();
                    assertTrue(sendPixels(a, .49f));
                    assertEquals("former owner did not receive a whole pixel", offsetBefore, v.getScrollY());
                    assertSame("former owner still focused after its fraction", child,
                            a.getWindow().getDecorView().getRootView().findFocus());
                    assertEquals(1, a.page);
                    ((ViewGroup) v.getParent()).removeView(v);

                    View title = a.findViewById(R.id.pageName);
                    title.setFocusableInTouchMode(true);
                    assertTrue(title.requestFocus());
                    assertSame("real focused title after transfer", title,
                            a.getWindow().getDecorView().getRootView().findFocus());
                });
                await(scenario, "primary list settled after owner transfer", a ->
                        settled(a.recyclerView) && !a.recyclerView.canScrollVertically(1)
                                && !a.swipeRefreshLayout.isRefreshing());
                scenario.onActivity(a -> {
                    assertSame("title retains production root focus after settled layout",
                            a.findViewById(R.id.pageName), a.getWindow().getDecorView().getRootView().findFocus());
                    assertTrue(sendPixels(a, .02f));
                    assertEquals("the old owner's .49 must not complete the new list's .02", 1, a.page);
                    assertEquals("cross-owner fractional carry did not issue page 2", 0, second.get());

                    // Seed carry on this list, then give the crown to the real quick panel.
                    assertTrue(send(a, 1f));
                    assertTrue(sendPixels(a, .49f));
                    assertEquals(1, a.page);
                    a.showQuickPanelFromKeyBinding();
                    QookieQuickPanelView panel = panel(panelField, a);
                    assertTrue(panel.isShowing());
                    assertTrue(send(a, 1f));
                    float beforeCrown = offset(panelScroll, panel);
                    assertTrue("real quick-panel slot moved", beforeCrown > 0);
                    assertTrue(send(a, -1f));
                    assertTrue("negative crown was consumed by quick panel",
                            offset(panelScroll, panel) < beforeCrown);
                    assertEquals("do not page the background list", 1, a.page);
                    send(a, -1f);
                    assertEquals("do not page behind the panel even at the panel's edge", 1, a.page);
                });
                assertEquals(0, second.get());
                await(scenario, "quick panel actually shown", a -> {
                    QookieQuickPanelView p = panel(panelField, a);
                    return p.isShowing() && p.isShown() && p.getWidth() > 0 && p.getAlpha() >= .99f;
                });
                capture(context, device, "crown-paging-panel");
                scenario.onActivity(BaseActivity::onBackPressed);
                await(scenario, "quick panel actually closed and list at edge", a ->
                        !panel(panelField, a).isShowing()
                                && panel(panelField, a).getVisibility() == View.GONE
                                && settled(a.recyclerView)
                                && !a.recyclerView.canScrollVertically(1)
                                && !a.swipeRefreshLayout.isRefreshing());

                scenario.onActivity(a -> {
                    assertTrue(sendPixels(a, .02f));
                    assertEquals("quick-panel handoff cannot donate old carry", 1, a.page);
                    assertEquals(0, second.get());
                    assertTrue(sendPixels(a, .49f));
                    assertEquals("own visible list's .02 + .49 requests page 2", 2, a.page);
                });
                assertTrue("actual second page request arrived", secondArrival.await(8, TimeUnit.SECONDS));
                scenario.onActivity(a -> {
                    assertTrue(a.swipeRefreshLayout.isRefreshing());
                    for (int i = 0; i < 5; i++) assertTrue(send(a, -1f));
                    assertEquals("in-flight requests are not duplicated", 2, a.page);
                });
                assertEquals(1, second.get());
                secondRelease.countDown();
                await(scenario, "real page-two row delivered and displayed", a -> {
                    RecyclerView list = a.recyclerView;
                    TextView title = list.findViewById(R.id.text_title);
                    return a.bottom && !a.swipeRefreshLayout.isRefreshing() && settled(list)
                            && list.getAdapter().getItemCount() == 1 && title != null && title.isShown()
                            && TITLE.contentEquals(title.getText())
                            && title.getGlobalVisibleRect(new Rect());
                });
                scenario.onActivity(a -> {
                    send(a, -1f);
                    assertEquals("terminal page cannot request page 3", 2, a.page);
                });
                capture(context, device, "crown-paging-second-row");
                assertEquals("one request for each page", 1, first.get());
                assertEquals(1, second.get());
                assertEquals("no alternate page", 0, wrongPage.get());
                assertEquals("no writes", 0, writes.get());
            }
        } finally {
            firstRelease.countDown();
            secondRelease.countDown();
            boolean restoredClient = clients.compareAndSet(fixture, original);
            SharedPreferences.Editor restore = prefs.edit();
            for (String toggle : toggles) {
                if (before.containsKey(toggle)) restore.putBoolean(toggle, (Boolean) before.get(toggle));
                else restore.remove(toggle);
            }
            if (before.containsKey(quick)) restore.putString(quick, (String) before.get(quick));
            else restore.remove(quick);
            assertTrue(restore.commit());
            assertTrue("restore the installed fixture client", restoredClient);
        }
    }

    private static void hold(CountDownLatch release) throws IOException {
        try {
            if (!release.await(30, TimeUnit.SECONDS)) throw new IOException("fixture latch did not release");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("fixture interrupted", e);
        }
    }

    private static boolean settled(RecyclerView list) {
        return list.isAttachedToWindow() && list.isShown() && list.getHeight() > 0
                && list.getAdapter() != null && !list.isLayoutRequested()
                && !list.hasPendingAdapterUpdates();
    }

    private static QookieQuickPanelView panel(Field field, BaseActivity activity) {
        try {
            QookieQuickPanelView panel = (QookieQuickPanelView) field.get(activity);
            assertNotNull("real quick-panel view", panel);
            return panel;
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    private static float offset(Field field, QookieQuickPanelView panel) {
        try {
            return field.getFloat(panel);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    private static void await(ActivityScenario<FavouriteOpusListActivity> scenario,
                              String explanation, Condition condition) {
        await(scenario, explanation, condition, null);
    }

    private static void await(ActivityScenario<FavouriteOpusListActivity> scenario,
                              String explanation, Condition condition,
                              AtomicReference<String> diagnostics) {
        long deadline = SystemClock.uptimeMillis() + 8000;
        while (SystemClock.uptimeMillis() < deadline) {
            AtomicBoolean result = new AtomicBoolean();
            scenario.onActivity(a -> {
                // Capture actual dimensions even if temporarily unfocused.
                boolean satisfied = condition.check(a);
                result.set(a.hasWindowFocus() && satisfied);
            });
            if (result.get()) return;
            SystemClock.sleep(50);
        }
        fail(explanation + (diagnostics == null ? "" : " (" + diagnostics.get() + ")"));
    }

    private static MotionEvent event(float axis) {
        MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
        pointer.id = 0;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.setAxisValue(MotionEvent.AXIS_SCROLL, axis);
        long now = SystemClock.uptimeMillis();
        return MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{pointer}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_ROTARY_ENCODER, 0);
    }

    private static boolean sendPixels(FavouriteOpusListActivity activity, float pixels) {
        MotionEvent sample = event(-1f);
        float perAxis;
        try {
            perAxis = RotaryScrollHelper.rotaryDeltaPx(sample, activity,
                    RotaryScrollHelper.userScrollMultiplier());
        } finally {
            sample.recycle();
        }
        assertTrue(perAxis > 0f);
        MotionEvent pulse = event(-pixels / perAxis);
        try {
            assertEquals(pixels, RotaryScrollHelper.rotaryDeltaPx(pulse, activity,
                    RotaryScrollHelper.userScrollMultiplier()), .0001f);
            return activity.dispatchGenericMotionEvent(pulse);
        } finally {
            pulse.recycle();
        }
    }

    private static boolean send(FavouriteOpusListActivity activity, float axis) {
        MotionEvent event = event(axis);
        try {
            return activity.dispatchGenericMotionEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static void capture(Context context, UiDevice device, String name) {
        assertEquals(context.getPackageName(), device.getCurrentPackageName());
        File directory = new File(context.getExternalFilesDir(null), "ui-shots");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        assertTrue("actual screenshot: " + name, device.takeScreenshot(new File(directory, name + ".png")));
    }
}
