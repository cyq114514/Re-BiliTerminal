package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.text.Layout;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.user.favorite.FavoriteFolderListActivity;
import com.RobinNotBad.BiliClient.activity.user.favorite.SubscriptionBrowseActivity;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.RoundGeometry;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.card.MaterialCardView;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Same scrolling card, real touch and destination through the normal activity/API entry. */
final class FavoriteSubscriptionScrollContract {
    private static final long MID = 74002431L, OTHER = MID + 1;
    private static final String TITLE = "我的订阅", CREATE = "+ 创建收藏夹";
    private static final String SUB_ROW = "离线订阅";
    private static final int FOLDERS = 18;
    private static final String COOKIE = "DedeUserID=" + MID + "; SESSDATA=favorite-scroll-fixture";

    static void run() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        Context ctx = inst.getTargetContext();
        UiDevice device = UiDevice.getInstance(inst);
        assertTrue("isolated disposable emulator only",
                "com.RobinNotBad.BiliClient.re.test".equals(ctx.getPackageName())
                        && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE)));
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        assertEquals("synthetic guest only", 0L, prefs.getLong(SharedPreferencesUtil.mid, 0));
        Map<String, ?> before = prefs.getAll();
        String[] keys = {SharedPreferencesUtil.mid, SharedPreferencesUtil.cookies,
                SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE,
                SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE,
                SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK, SharedPreferencesUtil.UPDATE_CHECK_ON_START, SharedPreferencesUtil.NEW_UI_DESIGN,
                ScreenProfile.KEY_ROUND_ENABLED, ScreenProfile.KEY_MODE, "ui_landscape", "dpi"};
        int physicalDpi = inst.getContext().getResources().getDisplayMetrics().densityDpi;
        int originalConfig = ctx.getResources().getConfiguration().densityDpi;
        int originalMetrics = ctx.getResources().getDisplayMetrics().densityDpi;
        boolean originalForce = BiliTerminal.DPI_FORCE_CHANGE;
        boolean round = ctx.getResources().getConfiguration().isScreenRound();
        AtomicInteger folders = new AtomicInteger(), subscriptions = new AtomicInteger(), writes = new AtomicInteger();
        AtomicReference<String> wrongRequest = new AtomicReference<>();
        AtomicBoolean failFolders = new AtomicBoolean();
        Field field = NetWorkUtil.class.getDeclaredField("INSTANCE");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> clients = (AtomicReference<OkHttpClient>) field.get(null);
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request req = chain.request();
            String path = req.url().encodedPath(), body = "{\"code\":-404}";
            if (!"GET".equals(req.method())) writes.incrementAndGet();
            else if ("api.bilibili.com".equals(req.url().host())) {
                if ("/x/v3/fav/folder/created/list".equals(path)) {
                    folders.incrementAndGet();
                    if (!("1".equals(req.url().queryParameter("pn"))
                            && (Long.toString(MID).equals(req.url().queryParameter("up_mid"))
                            || Long.toString(OTHER).equals(req.url().queryParameter("up_mid"))
                            || "0".equals(req.url().queryParameter("up_mid")))))
                        wrongRequest.set("invalid fixture folder query");
                    body = failFolders.get() ? "malformed-offline-folder-fixture" : folderPage();
                } else if ("/x/v3/fav/folder/collected/list".equals(path)) {
                    subscriptions.incrementAndGet();
                    if (!(req.url().isHttps() && COOKIE.equals(req.header("Cookie"))
                            && Long.toString(MID).equals(req.url().queryParameter("up_mid"))
                            && "1".equals(req.url().queryParameter("pn"))))
                        wrongRequest.set("invalid subscription account scope");
                    body = "{\"code\":0,\"data\":{\"has_more\":false,\"list\":[{\"id\":12345,"
                            + "\"type\":11,\"title\":\"" + SUB_ROW + "\",\"media_count\":3}]}}";
                }
            }
            // No request can reach a socket: all paths terminate at the fixture.
            return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                    .code(200).message("offline fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
        }).build();
        OkHttpClient previous = clients.getAndSet(fixture);
        try {
            inst.runOnMainSync(() -> {
                synchronized (NetWorkUtil.class) {
                    NetWorkUtil.bumpAccountGeneration();
                    assertTrue(prefs.edit().putLong(SharedPreferencesUtil.mid, MID)
                            .putString(SharedPreferencesUtil.cookies, COOKIE)
                            .putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, false)
                            .putBoolean(SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE, false)
                            .putBoolean(SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK, false).putBoolean(SharedPreferencesUtil.UPDATE_CHECK_ON_START, false)
                            .putBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true)
                            .putBoolean("ui_landscape", false)
                            .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, round)
                            .putString(ScreenProfile.KEY_MODE, round
                                    ? ScreenProfile.MODE_NAME_ROUND : ScreenProfile.MODE_NAME_SQUARE).commit());
                    NetWorkUtil.updateWebHeaders();
                }
            });
            long generation = NetWorkUtil.getAccountGeneration();
            for (float scale : new float[]{1f, 1.8f}) {
                inst.runOnMainSync(() -> {
                    assertTrue(prefs.edit().putFloat("dpi", scale).commit());
                    BiliTerminal.DPI_FORCE_CHANGE = true;
                });
                String prefix = "favorite-subscription-" + (round ? "round" : "square") + "-" + Math.round(scale * 100);
                int initialFolders = folders.get(), initialSubscriptions = subscriptions.get();
                try (ActivityScenario<FavoriteFolderListActivity> scenario = ActivityScenario.launch(
                        new Intent(ctx, FavoriteFolderListActivity.class))) {
                    State start = await(scenario, 8000, s -> s.idle && s.pair && s.itemCount >= FOLDERS && !s.scrollUp);
                    capture(ctx, device, prefix + "-start");
                    scenario.onActivity(activity -> {
                        assertEquals("real activity scale", (int) (physicalDpi * scale),
                                activity.getResources().getDisplayMetrics().densityDpi);
                        assertEquals("screen profile", round, ScreenProfile.isRoundLayoutEnabled(activity));
                        assertCardPair(activity);
                    });
                    assertTrue("first card and text are visible in the same list", start.ready);
                    assertEquals(initialFolders + 1, folders.get());
                    assertEquals("no subscription prefetch", initialSubscriptions, subscriptions.get());

                    // Small, deliberate swipe while both cards are attached: both row
                    // positions must move by the same amount within the same RecyclerView.
                    int drag = Math.max(start.slop * 3, Math.min(start.viewport.height() / 5, start.height / 2));
                    swipe(inst, start.viewport, drag, start.slop, false);
                    State moved = await(scenario, 5000, s -> s.idle && s.pair
                            && s.top0 < start.top0 && s.top1 < start.top1);
                    assertTrue("both sibling cards moved by the same scroll delta",
                            Math.abs((start.top0 - moved.top0) - (start.top1 - moved.top1)) <= 1);
                    capture(ctx, device, prefix + "-moved");
                    reportWitness(inst, "FAVORITE_SUBSCRIPTION_WITNESS shape=" + round + " scale=" + scale
                            + " dy=" + (start.top0 - moved.top0));

                    State away = moveUntil(scenario, inst, false, start.height);
                    assertTrue("scroll away from the subscription and create card", away.first >= 2);
                    assertFalse("subscription cannot remain pinned outside the list", away.titleAnywhere);
                    capture(ctx, device, prefix + "-away");

                    State returned = moveUntil(scenario, inst, true, start.height);
                    assertTrue("the whole real text line is readable on returning", returned.ready && returned.textFits);
                    scenario.onActivity(FavoriteSubscriptionScrollContract::assertCardPair);
                    reportWitness(inst, "FAVORITE_RETURN_READABLE scale=" + scale + " " + returned.describe());
                    assertEquals("normal scrolling must not resubmit the folder query", initialFolders + 1, folders.get());
                    capture(ctx, device, prefix + "-returned");

                    Instrumentation.ActivityMonitor monitor = inst.addMonitor(
                            SubscriptionBrowseActivity.class.getName(), null, false);
                    SubscriptionBrowseActivity destination = null;
                    try {
                        int x = returned.text.centerX(), y = returned.text.centerY();
                        assertTrue("touch lies inside actual display shape", safePoint(device, round, x, y));
                        assertTrue("physical tap on restored subscription card", device.click(x, y));
                        destination = (SubscriptionBrowseActivity) inst.waitForMonitorWithTimeout(monitor, 6000);
                        assertNotNull("real subscription screen must launch", destination);
                        final SubscriptionBrowseActivity page = destination;
                        long end = SystemClock.uptimeMillis() + 8000;
                        AtomicReference<Boolean> loaded = new AtomicReference<>(false);
                        do {
                            inst.runOnMainSync(() -> {
                                assertEquals("preserve requested account", MID,
                                        page.getIntent().getLongExtra("subscription_account", -1));
                                assertEquals("preserve captured generation", generation,
                                        page.getIntent().getLongExtra("subscription_account_generation", -1));
                                loaded.set(page.hasWindowFocus() && containsVisibleText(page.getWindow().getDecorView(), SUB_ROW));
                            });
                            if (loaded.get()) break;
                            SystemClock.sleep(100);
                        } while (SystemClock.uptimeMillis() < end);
                        assertTrue("destination displays fixture subscriptions", loaded.get());
                        assertEquals("one scoped read after tap", initialSubscriptions + 1, subscriptions.get());
                        reportWitness(inst, "FAVORITE_DESTINATION scale=" + scale + " readsDelta="
                                + (subscriptions.get()-initialSubscriptions) + " ownerAndGenerationMatched=true");
                        capture(ctx, device, prefix + "-destination");
                        device.pressBack();
                        await(scenario, 8000, s -> s.ready && s.textFits);
                    } finally {
                        inst.removeMonitor(monitor);
                        if (destination != null) {
                            final Activity page = destination;
                            inst.runOnMainSync(() -> { if (!page.isFinishing() && !page.isDestroyed()) page.finish(); });
                        }
                    }
                }
                assertEquals("no account writes", 0, writes.get());
                assertNull("unexpected fixture request", wrongRequest.get());
            }
            int reads = subscriptions.get();
            try (ActivityScenario<FavoriteFolderListActivity> other = ActivityScenario.launch(
                    new Intent(ctx, FavoriteFolderListActivity.class).putExtra("mid", OTHER).putExtra("readOnly", true))) {
                long deadline = SystemClock.uptimeMillis() + 8000;
                AtomicReference<Boolean> ready = new AtomicReference<>(false);
                do {
                    other.onActivity(activity -> {
                        RecyclerView list = activity.recyclerView;
                        if (list.getAdapter() == null || list.getAdapter().getItemCount() != FOLDERS
                                || list.findViewHolderForAdapterPosition(0) == null || !activity.hasWindowFocus()) return;
                        assertFalse(containsVisibleText(activity.getWindow().getDecorView(), TITLE));
                        assertFalse(containsVisibleText(activity.getWindow().getDecorView(), CREATE));
                        assertEquals(View.GONE, activity.findViewById(R.id.filterBar).getVisibility());
                        ready.set(true);
                    });
                    if (ready.get()) break;
                    SystemClock.sleep(100);
                } while (SystemClock.uptimeMillis() < deadline);
                assertTrue("read-only page contains only ordinary folders", ready.get());
            }
            assertEquals("no unauthorized subscription read", reads, subscriptions.get());
            reportWitness(inst, "FAVORITE_READ_ONLY privateReadsDelta=" + (subscriptions.get()-reads));
            inst.runOnMainSync(() -> assertTrue(prefs.edit().putFloat("dpi", 1f).commit()));
            verifyFirstFailureAndRetry(ctx, device, inst, round, failFolders, folders, subscriptions);
            // Enter the actual signed-out page with no credentials. It should not
            // gain any early actions if the first folder request fails.
            inst.runOnMainSync(() -> {
                synchronized (NetWorkUtil.class) {
                    NetWorkUtil.bumpAccountGeneration();
                    assertTrue(prefs.edit().putLong(SharedPreferencesUtil.mid, 0)
                            .putString(SharedPreferencesUtil.cookies, "").commit());
                    NetWorkUtil.updateWebHeaders();
                }
            });
            verifyGuestFailureAndRetry(ctx, inst, failFolders, folders, subscriptions);
            assertNull("unexpected fixture query", wrongRequest.get());
            assertEquals(0, writes.get());
        } finally {
            try { inst.runOnMainSync(() -> {
                synchronized (NetWorkUtil.class) {
                    NetWorkUtil.bumpAccountGeneration();
                    SharedPreferences.Editor restore = prefs.edit();
                    for (String key : keys) {
                        Object v = before.get(key);
                        if (v == null) restore.remove(key);
                        else if (v instanceof Boolean) restore.putBoolean(key, (Boolean) v);
                        else if (v instanceof Long) restore.putLong(key, (Long) v);
                        else if (v instanceof String) restore.putString(key, (String) v);
                        else if (v instanceof Float) restore.putFloat(key, (Float) v);
                        else throw new AssertionError("unexpected preference type: " + key);
                    }
                    assertTrue(restore.commit());
                    NetWorkUtil.updateWebHeaders();
                    try {
                        BiliTerminal.DPI_FORCE_CHANGE = true;
                        BiliTerminal.getFitDisplayContext(ctx);
                    } finally { BiliTerminal.DPI_FORCE_CHANGE = originalForce; }
                }
            }); } finally { clients.set(previous); }
            assertEquals(originalConfig, ctx.getResources().getConfiguration().densityDpi);
            assertEquals(originalMetrics, ctx.getResources().getDisplayMetrics().densityDpi);
        }
    }

    private static void verifyFirstFailureAndRetry(Context ctx, UiDevice device, Instrumentation inst,
                                                   boolean round, AtomicBoolean fail, AtomicInteger folders,
                                                   AtomicInteger subscriptions) throws Exception {
        fail.set(true);
        int initial = folders.get(), beforeSubscription = subscriptions.get();
        try (ActivityScenario<FavoriteFolderListActivity> scenario = ActivityScenario.launch(
                new Intent(ctx, FavoriteFolderListActivity.class))) {
            State failed = await(scenario, 8000, s -> s.idle && folders.get() == initial + 1
                    && s.itemCount == 1 && s.titleAnywhere && s.textFits);
            awaitNaturalBannerGone(scenario);
            failed = await(scenario, 8000, s -> s.idle && s.itemCount == 1 && s.textFits);
            scenario.onActivity(a -> {
                assertEquals(View.GONE, a.findViewById(R.id.filterBar).getVisibility());
                RecyclerView.ViewHolder header = a.recyclerView.findViewHolderForAdapterPosition(0);
                assertNotNull(header);
                assertTrue(header.itemView instanceof MaterialCardView);
                assertTrue(header.itemView.isClickable());
                assertFalse(containsVisibleText(a.getWindow().getDecorView(), CREATE));
            });
            capture(ctx, device, "favorite-subscription-" + (round ? "round" : "square") + "-first-failure");
            reportWitness(inst, "FAVORITE_FIRST_FAILURE rows=1 requestsDelta=" + (folders.get()-initial));
            // Invoke the production refresh callback (also used by actual swipe /
            // network restoration), not a replacement adapter or fake data injection.
            fail.set(false);
            scenario.onActivity(a -> assertTrue(a.triggerRefresh()));
            State recovered = await(scenario, 8000, s -> s.ready && folders.get() == initial + 2);
            scenario.onActivity(FavoriteSubscriptionScrollContract::assertCardPair);
            capture(ctx, device, "favorite-subscription-" + (round ? "round" : "square") + "-failure-recovered");
            assertEquals(beforeSubscription, subscriptions.get());
            reportWitness(inst, "FAVORITE_FAILURE_RECOVERED rows=" + recovered.itemCount
                    + " requestsDelta=" + (folders.get()-initial));
            assertFalse(failed.text.isEmpty());
            assertFalse(recovered.text.isEmpty());

            // A later failed refresh must retain all previously loaded rows.
            fail.set(true);
            scenario.onActivity(a -> assertTrue(a.triggerRefresh()));
            State lateFailure = await(scenario, 8000, s -> s.ready && folders.get() == initial + 3);
            awaitNaturalBannerGone(scenario);
            lateFailure = await(scenario, 8000, s -> s.ready && folders.get() == initial + 3);
            scenario.onActivity(FavoriteSubscriptionScrollContract::assertCardPair);
            // A session replacement even with the same uid invalidates this
            // page's captured navigation receipt. A physical tap must not launch/read.
            inst.runOnMainSync(() -> NetWorkUtil.bumpAccountGeneration());
            Instrumentation.ActivityMonitor stale = inst.addMonitor(
                    SubscriptionBrowseActivity.class.getName(), null, false);
            try {
                int x = lateFailure.text.centerX(), y = lateFailure.text.centerY();
                assertTrue(safePoint(device, round, x, y));
                assertTrue("tap an actual stale subscription card", device.click(x, y));
                Activity unexpected = inst.waitForMonitorWithTimeout(stale, 1500);
                if (unexpected != null) {
                    inst.runOnMainSync(unexpected::finish);
                    org.junit.Assert.fail("stale subscription page unexpectedly launched");
                }
                assertEquals(beforeSubscription, subscriptions.get());
                assertEquals("no requery on stale tap", initial + 3, folders.get());
                reportWitness(inst, "FAVORITE_STALE_TAP blocked=true lateFailureRows=" + lateFailure.itemCount
                        + " subscriptionReadsDelta=" + (subscriptions.get()-beforeSubscription));
            } finally {
                inst.removeMonitor(stale);
            }
        } finally { fail.set(false); }
    }

    private static void verifyGuestFailureAndRetry(Context ctx, Instrumentation inst, AtomicBoolean fail,
                                                   AtomicInteger folders, AtomicInteger subscriptions) {
        fail.set(true);
        int initial = folders.get(), beforeSubscription = subscriptions.get();
        try (ActivityScenario<FavoriteFolderListActivity> guest = ActivityScenario.launch(
                new Intent(ctx, FavoriteFolderListActivity.class))) {
            await(guest, 8000, s -> s.idle && folders.get() == initial + 1
                    && s.itemCount == 0 && !s.titleAnywhere);
            guest.onActivity(a -> {
                assertEquals(View.GONE, a.findViewById(R.id.filterBar).getVisibility());
                assertFalse(containsVisibleText(a.getWindow().getDecorView(), CREATE));
            });
            fail.set(false);
            guest.onActivity(a -> assertTrue(a.triggerRefresh()));
            await(guest, 8000, s -> s.idle && folders.get() == initial + 2
                    && s.itemCount == FOLDERS + 2 && !s.titleAnywhere);
            guest.onActivity(a -> {
                assertEquals(View.GONE, a.findViewById(R.id.filterBar).getVisibility());
                RecyclerView.ViewHolder first = a.recyclerView.findViewHolderForAdapterPosition(0);
                assertNotNull(first);
                TextView label = first.itemView.findViewById(R.id.text);
                assertEquals(CREATE, label.getText().toString());
            });
            assertEquals("guest cannot access the private subscription endpoint", beforeSubscription, subscriptions.get());
            reportWitness(inst, "FAVORITE_GUEST_RECOVERY rows=" + (FOLDERS+2) + " requestsDelta="
                    + (folders.get()-initial) + " subscriptionReadsDelta="
                    + (subscriptions.get()-beforeSubscription));
        } finally { fail.set(false); }
    }

    private static String folderPage() {
        StringBuilder b = new StringBuilder("{\"code\":0,\"data\":{\"has_more\":false,\"list\":[");
        for (int i = 0; i < FOLDERS; i++) {
            if (i != 0) b.append(',');
            b.append("{\"id\":").append(10000 + i).append(",\"fid\":").append(20000 + i)
                    .append(",\"title\":\"离线收藏夹").append(i + 1).append("\",\"attr\":2,\"media_count\":3}");
        }
        return b.append("]}}").toString();
    }

    private static void assertCardPair(FavoriteFolderListActivity activity) {
        RecyclerView list = activity.recyclerView;
        RecyclerView.ViewHolder first = list.findViewHolderForAdapterPosition(0);
        RecyclerView.ViewHolder second = list.findViewHolderForAdapterPosition(1);
        assertNotNull(first); assertNotNull(second);
        assertTrue("subscription must be bound to the scrolling adapter", first.itemView instanceof MaterialCardView);
        MaterialCardView sub = (MaterialCardView) first.itemView, create = (MaterialCardView) second.itemView;
        TextView label = sub.findViewById(R.id.text), other = create.findViewById(R.id.text);
        assertEquals(TITLE, label.getText().toString());
        assertEquals(CREATE, other.getText().toString());
        assertSame(first, list.findContainingViewHolder(label));
        assertSame(second, list.findContainingViewHolder(other));
        assertEquals(View.GONE, activity.findViewById(R.id.filterBar).getVisibility());
        assertTrue("real visible border", sub.getStrokeWidth() > 0);
        assertEquals(create.getStrokeWidth(), sub.getStrokeWidth());
        assertEquals(create.getStrokeColor(), sub.getStrokeColor());
        assertEquals(create.getCardBackgroundColor().getDefaultColor(), sub.getCardBackgroundColor().getDefaultColor());
        assertEquals(create.getRadius(), sub.getRadius(), 0.01f);
        assertEquals(create.getHeight(), sub.getHeight());
        assertEquals(other.getTextSize(), label.getTextSize(), 0.01f);
        assertEquals(other.getCurrentTextColor(), label.getCurrentTextColor());
        assertTrue(sub.isClickable());
        assertNotNull(label.getLayout());
        assertEquals(1, label.getLayout().getLineCount());
        assertEquals(0, label.getLayout().getEllipsisCount(0));
    }

    // The actual error toast/snackbar is not disabled or dismissed for a screenshot.
    private static void awaitNaturalBannerGone(ActivityScenario<FavoriteFolderListActivity> scenario) {
        SystemClock.sleep(4000); // longer than the normal Snackbar/long Toast duration
        long deadline = SystemClock.uptimeMillis() + 5000;
        do {
            AtomicBoolean gone = new AtomicBoolean();
            scenario.onActivity(a -> {
                View banner = a.findViewById(com.google.android.material.R.id.snackbar_text);
                gone.set(a.hasWindowFocus() && (banner == null || !banner.isShown()
                        || screenVisible(banner).isEmpty()));
            });
            if (gone.get()) return;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("natural error banner did not clear");
    }

    private interface Condition { boolean reached(State state); }
    private static final class State {
        final Rect viewport = new Rect(), text = new Rect(), textClip = new Rect();
        int first, top0, top1, height, slop, itemCount, centerY, remainingUp = -1;
        boolean idle, pair, ready, titleAnywhere, scrollUp, scrollDown, round, textFits;
        String describe() {
            return "first=" + first + " text=" + text.toShortString() + " clip="
                    + textClip.toShortString() + " viewport=" + viewport.toShortString()
                    + " wholeText=" + textFits + " round=" + round
                    + " scrollUp=" + scrollUp + " remainingUp=" + remainingUp;
        }
    }

    private static State observe(ActivityScenario<FavoriteFolderListActivity> scenario) {
        State state = new State();
        scenario.onActivity(a -> {
            RecyclerView list = a.recyclerView;
            LinearLayoutManager manager = (LinearLayoutManager) list.getLayoutManager();
            state.first = manager.findFirstVisibleItemPosition();
            state.itemCount = list.getAdapter() == null ? 0 : list.getAdapter().getItemCount();
            state.idle = a.hasWindowFocus() && !list.isLayoutRequested() && !list.isComputingLayout()
                    && list.getScrollState() == RecyclerView.SCROLL_STATE_IDLE && !list.hasPendingAdapterUpdates()
                    && !a.swipeRefreshLayout.isRefreshing();
            state.titleAnywhere = containsVisibleText(a.getWindow().getDecorView(), TITLE);
            state.scrollUp = list.canScrollVertically(-1);
            state.scrollDown = list.canScrollVertically(1);
            state.viewport.set(screenVisible(list));
            ScreenProfile.Profile profile = ScreenProfile.current(a);
            state.round = profile.roundUi && a.getResources().getConfiguration().isScreenRound();
            state.centerY = profile.heightPx / 2;
            state.slop = ViewConfiguration.get(a).getScaledTouchSlop();
            RecyclerView.ViewHolder first = list.findViewHolderForAdapterPosition(0);
            RecyclerView.ViewHolder second = list.findViewHolderForAdapterPosition(1);
            if (first != null) {
                state.top0 = first.itemView.getTop();
                state.height = first.itemView.getHeight();
                RecyclerView.LayoutParams lp = (RecyclerView.LayoutParams) first.itemView.getLayoutParams();
                state.remainingUp = Math.max(0, list.getPaddingTop() - manager.getDecoratedTop(first.itemView)
                        + lp.topMargin);
                TextView label = first.itemView.findViewById(R.id.text);
                if (label != null && TITLE.contentEquals(label.getText())) inspectTextLine(label, profile, state);
            }
            if (second != null) state.top1 = second.itemView.getTop();
            state.pair = first != null && second != null && state.height > 0;
            state.ready = state.idle && state.pair && list.getAdapter() != null
                    && list.getAdapter().getItemCount() == FOLDERS + 4 && state.textFits;
        });
        return state;
    }

    private static State await(ActivityScenario<FavoriteFolderListActivity> scenario, long timeout, Condition cond) {
        long deadline = SystemClock.uptimeMillis() + timeout;
        State state;
        do {
            state = observe(scenario);
            if (cond.reached(state)) return state;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("subscription scrolling state not reached: " + state.describe()
                + " pair=" + state.pair + " idle=" + state.idle
                + " top0/1=" + state.top0 + "/" + state.top1 + " title=" + state.titleAnywhere);
    }

    // BEGIN FAVORITE RETURN TRAVEL
    // The list starts with a measured subscription row. Once that row is
    // detached above the viewport, at least its own height has scrolled away.
    // Use that conservative step until position zero gives an exact offset.
    static int returnTravel(int requested, int remainingUp, int firstHeight, int slop) {
        if (remainingUp < 0 && firstHeight <= slop + 1) throw new AssertionError("no safe subscription drag");
        return Math.min(requested, remainingUp < 0 ? firstHeight : remainingUp + slop + 1);
    }
    // END FAVORITE RETURN TRAVEL

    private static State moveUntil(ActivityScenario<FavoriteFolderListActivity> scenario, Instrumentation inst,
                                   boolean back, int firstHeight) {
        for (int i = 0; i < 40; i++) {
            State state = await(scenario, 5000, s -> s.idle && !s.viewport.isEmpty());
            if (back ? state.ready : state.first >= 2 && !state.titleAnywhere) return state;
            boolean downward = back && (!state.round || state.text.isEmpty() || state.text.centerY() <= state.centerY);
            assertTrue("no more actual list travel before readable subscription: " + state.describe(),
                    downward ? state.scrollUp : state.scrollDown);
            int distance = back && state.first <= 1
                    ? Math.max(state.slop * 2 + 4, state.viewport.height() / 8)
                    : state.viewport.height() / 3;
            // Approach the readable band without converting a return swipe into
            // another pull-to-refresh: constrain finger travel to remaining scroll + slop.
            if (downward)
                distance = returnTravel(distance, state.remainingUp, firstHeight, state.slop);
            if (back && state.round && !state.text.isEmpty() && !state.textFits)
                distance = Math.min(distance, Math.abs(state.text.centerY()-state.centerY) + state.slop + 2);
            distance = Math.max(state.slop + 2, distance);
            reportWitness(inst, "FAVORITE_RETURN_GEOMETRY " + state.describe() + " distance=" + distance);
            swipe(inst, state.viewport, distance, state.slop, downward);
        }
        throw new AssertionError("physical swipes could not " + (back ? "restore readable title" : "hide") + " subscription card");
    }

    // Prove the real rendered line, not just the clipped TextView rectangle.
    // Transform layout text corners through the view matrices and compare them
    // with the physical ancestor clip and the displayed screen's safe circle.
    private static void inspectTextLine(TextView label, ScreenProfile.Profile profile, State state) {
        Layout layout = label.getLayout();
        if (layout == null || layout.getLineCount() == 0 || !label.isAttachedToWindow()) return;
        state.textClip.set(screenVisible(label));
        Rect physical = new Rect(0, 0, profile.widthPx, profile.heightPx);
        int inside = 0;
        for (int line=0; line<layout.getLineCount(); line++) {
            float x = label.getCompoundPaddingLeft()-label.getScrollX();
            float y = label.getTotalPaddingTop()-label.getScrollY();
            float l = Math.min(layout.getLineLeft(line),layout.getLineRight(line));
            float r = Math.max(layout.getLineLeft(line),layout.getLineRight(line));
            Rect box = screenLineBox(label,x+l,y+layout.getLineTop(line),
                    x+r,y+layout.getLineBottom(line));
            state.text.union(box);
            if (!box.isEmpty() && state.textClip.contains(box) && state.viewport.contains(box)
                    && physical.contains(box) && layout.getEllipsisCount(line)==0
                    && (!state.round || RoundGeometry.maxCornerDepth(box,profile.widthPx/2,
                            profile.heightPx/2,profile.radius)<=0f)) inside++;
        }
        state.textFits = label.isShown() && inside==layout.getLineCount()
                && layout.getLineEnd(layout.getLineCount()-1)==label.getText().length();
    }

    private static Rect screenVisible(View view) {
        Rect result = new Rect();
        if (!view.getGlobalVisibleRect(result)) { result.setEmpty(); return result; }
        int[] origin = new int[2];
        view.getRootView().getLocationOnScreen(origin);
        result.offset(origin[0],origin[1]);
        return result;
    }

    private static Rect screenLineBox(View view,float l,float t,float r,float b) {
        float[] points = {l,t,r,t,r,b,l,b,0f,0f};
        for (View v=view;v!=null;) {
            v.getMatrix().mapPoints(points);
            android.view.ViewParent parent = v.getParent();
            v = parent instanceof View ? (View) parent : null;
        }
        int[] origin = new int[2];
        view.getLocationOnScreen(origin);
        float dx=origin[0]-points[8], dy=origin[1]-points[9];
        float left=Float.POSITIVE_INFINITY, top=Float.POSITIVE_INFINITY;
        float right=Float.NEGATIVE_INFINITY, bottom=Float.NEGATIVE_INFINITY;
        for (int i=0;i<8;i+=2) {
            left=Math.min(left,points[i]+dx); right=Math.max(right,points[i]+dx);
            top=Math.min(top,points[i+1]+dy); bottom=Math.max(bottom,points[i+1]+dy);
        }
        return new Rect((int)Math.floor(left),(int)Math.floor(top),
                (int)Math.ceil(right),(int)Math.ceil(bottom));
    }

    // The measured B run's tiny 40-step swipe legitimately reached the folder's
    // long-press action before crossing touch slop on a loaded emulator. Reuse the
    // same OS event sequence as ReplyLoadedCountContract.shortReturnDrag: do not
    // disable folder long press, invoke a click listener, jump the list or dismiss an
    // unexpected window. Queue DOWN and an initial MOVE across slop consecutively.
    private static void swipe(Instrumentation inst, Rect viewport, int distance, int slop, boolean down) {
        int travel = Math.min(distance, 2 * viewport.height() / 3);
        assertTrue("real touch travel must cross slop", travel > slop + 1);
        int top = viewport.centerY() - travel / 2, bottom = top + travel;
        int x = viewport.centerX(), y = down ? top : bottom, direction = down ? 1 : -1;
        assertTrue("physical drag inside actual list bounds", viewport.contains(x, top)
                && viewport.contains(x, bottom));
        int firstMove = slop + 1;
        final long time = SystemClock.uptimeMillis();
        boolean pointerDown = injectTouch(inst, time, MotionEvent.ACTION_DOWN, x, y, false);
        assertTrue("favorite DOWN not injected", pointerDown);
        try {
            assertTrue("favorite MOVE across slop not injected",
                    injectTouch(inst,time,MotionEvent.ACTION_MOVE,x,y+direction*firstMove,false));
            reportWitness(inst, "FAVORITE_TOUCH direction=" + direction + " travelPx=" + travel
                    + " slopPx=" + slop + " viewport=" + viewport.toString()
                    + " firstMovePx=" + firstMove + " initialQueueMs=" + (SystemClock.uptimeMillis()-time));
            int previous = firstMove;
            for (int step=1;step<=3;step++) {
                int next = firstMove+(travel-firstMove)*step/3;
                if (next == previous) continue;
                SystemClock.sleep(20);
                assertTrue("favorite continuation MOVE not injected",
                        injectTouch(inst,time,MotionEvent.ACTION_MOVE,x,y+direction*next,true));
                previous = next;
            }
            // A stationary 160 ms tail prevents fling overshoot during return-to-top.
            for (int hold=0;hold<4;hold++) {
                SystemClock.sleep(40);
                assertTrue("favorite stationary MOVE not injected",
                        injectTouch(inst,time,MotionEvent.ACTION_MOVE,x,y+direction*travel,true));
            }
            assertTrue("favorite UP not injected",
                    injectTouch(inst,time,MotionEvent.ACTION_UP,x,y+direction*travel,true));
            pointerDown=false;
        } finally {
            if (pointerDown) {
                try { injectTouch(inst,time,MotionEvent.ACTION_CANCEL,x,y+direction*travel,true); }
                catch (RuntimeException ignored) { }
            }
        }
    }

    // Retain the actual stage evidence in the raw instrumentation report even if
    // logcat wraps later in a long run, as in ReplyLoadedCountContract.
    private static void reportWitness(Instrumentation inst, String line) {
        android.os.Bundle status = new android.os.Bundle();
        status.putString("stream", "\n" + line + "\n");
        inst.sendStatus(2, status);
        System.out.println(line);
    }

    private static boolean injectTouch(Instrumentation inst,long down,int action,int x,int y,boolean sync) {
        MotionEvent event = MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { return inst.getUiAutomation().injectInputEvent(event,sync); }
        finally { event.recycle(); }
    }

    private static boolean safePoint(UiDevice device, boolean round, int x, int y) {
        int w = device.getDisplayWidth(), h = device.getDisplayHeight();
        if (x < 0 || x >= w || y < 0 || y >= h) return false;
        double dx = x - w / 2.0, dy = y - h / 2.0;
        return !round || dx * dx + dy * dy < Math.pow(Math.min(w, h) / 2.0, 2);
    }

    private static boolean containsVisibleText(View view, String text) {
        if (!view.isShown() || !view.getGlobalVisibleRect(new Rect())) return false;
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
                if (containsVisibleText(group.getChildAt(i), text)) return true;
        }
        return false;
    }

    private static void capture(Context ctx, UiDevice device, String name) {
        assertEquals("capture only the fixture app", ctx.getPackageName(), device.getCurrentPackageName());
        File dir = new File(ctx.getExternalFilesDir(null), "ui-shots");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        assertTrue("capture actual page: " + name, device.takeScreenshot(new File(dir, name + ".png")));
    }
}
