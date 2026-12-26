package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.*;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Layout;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.collection.LruCache;
import androidx.core.view.ViewConfigurationCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;
import androidx.viewpager.widget.ViewPager;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.reply.ReplyFragment;
import com.RobinNotBad.BiliClient.activity.settings.SettingRepliesActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingUIActivity;
import com.RobinNotBad.BiliClient.activity.video.info.VideoInfoActivity;
import com.RobinNotBad.BiliClient.adapter.viewpager.ViewPagerFragmentAdapter;
import com.RobinNotBad.BiliClient.model.ContentType;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.Stats;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.RotaryScrollHelper.RotaryPage;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Offline physical coordinate edits and synthetic crown events dispatched through the actual activity.
 * Emulator crown dispatch does not establish a physical watch encoder's behavior. */
@RunWith(AndroidJUnit4.class)
public class RotarySensitivityDeviceTest {
    private static final String LEGACY = SharedPreferencesUtil.ROTARY_SENSITIVITY;
    private static final long AID = 76002591L;
    private static final int[] INPUTS = {R.id.rotary_sensitivity_detail_input,
            R.id.rotary_sensitivity_comment_input, R.id.rotary_sensitivity_general_input};
    private static final RotaryPage[] PAGES = {RotaryPage.DETAIL, RotaryPage.COMMENT, RotaryPage.GENERAL};

    @Test
    public void sensitivityFieldsAcceptRealTouchAndEditsAtNormalAndHighScale() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        Context ctx = inst.getTargetContext();
        UiDevice device = UiDevice.getInstance(inst);
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        assertDisposable(ctx, prefs);
        Map<String, ?> before = prefs.getAll();
        String[] keys = {LEGACY, PAGES[0].prefKey(), PAGES[1].prefKey(), PAGES[2].prefKey(),
                "ui_rotatory_recycler", "ui_rotatory_scroll", "dpi", "ui_landscape",
                ScreenProfile.KEY_ROUND_ENABLED, ScreenProfile.KEY_MODE};
        boolean round = Build.VERSION.SDK_INT >= 23 && ctx.getResources().getConfiguration().isScreenRound();
        int physicalDpi = inst.getContext().getResources().getDisplayMetrics().densityDpi;
        int originalConfig = ctx.getResources().getConfiguration().densityDpi;
        int originalMetrics = ctx.getResources().getDisplayMetrics().densityDpi;
        int originalActivityDpi = (int) (physicalDpi * prefs.getFloat("dpi", 1f));
        boolean originalForce = BiliTerminal.DPI_FORCE_CHANGE;
        // Cleanup must prove the next real Activity has the restored density. As a resource,
        // a cleanup failure is attached to the first failure instead of masking it.
        try (AutoCloseable cleanup = () -> {
            final int[] fitted = {-1, -1};
            restore(prefs, before, keys);
            // Rebuild a REAL fresh Activity while the app's normal density override is active.
            // The old test restored the flag too early: its next real Activity inherited 1.8x.
            // The first activity must prove both fitted metrics and configuration before
            // restoring the flag; a second ordinary launch independently verifies cleanup.
            try {
                inst.runOnMainSync(() -> {
                    BiliTerminal.DPI_FORCE_CHANGE = true;
                    fitted[0] = BiliTerminal.getFitDisplayContext(ctx).getResources().getDisplayMetrics().densityDpi;
                });
                assertEquals("actual fitted display metrics", originalActivityDpi, fitted[0]);
                try (ActivityScenario<SettingRepliesActivity> rebuilt = ActivityScenario.launch(
                        new Intent(ctx, SettingRepliesActivity.class))) {
                    rebuilt.onActivity(a -> {
                        fitted[0] = a.getResources().getDisplayMetrics().densityDpi;
                        fitted[1] = a.getResources().getConfiguration().densityDpi;
                    });
                }
                assertEquals("real activity rebuilding fitted metrics", originalActivityDpi, fitted[0]);
                assertEquals("real activity rebuilding fitted configuration", originalActivityDpi, fitted[1]);
            } finally {
                inst.runOnMainSync(() -> BiliTerminal.DPI_FORCE_CHANGE = originalForce);
            }
            try (ActivityScenario<SettingRepliesActivity> restored = ActivityScenario.launch(
                    new Intent(ctx, SettingRepliesActivity.class))) {
                restored.onActivity(a -> {
                    fitted[0] = a.getResources().getDisplayMetrics().densityDpi;
                    fitted[1] = a.getResources().getConfiguration().densityDpi;
                });
            }
            inst.waitForIdleSync();
            assertEquals("fresh activity display metrics after high scale", originalActivityDpi, fitted[0]);
            assertEquals("fresh activity configuration after high scale", originalActivityDpi, fitted[1]);
            assertEquals("target configuration restored through actual context creation",
                    originalConfig, ctx.getResources().getConfiguration().densityDpi);
            assertEquals("target display metrics unchanged", originalMetrics, ctx.getResources().getDisplayMetrics().densityDpi);
            assertEquals("force setting restored", originalForce, BiliTerminal.DPI_FORCE_CHANGE);
            Map<String, ?> after = prefs.getAll();
            for (String key : keys) assertEquals("actual preference restored " + key, before.get(key), after.get(key));
            witness(inst, "ROTARY_DENSITY_RESTORED freshActivity=" + fitted[0] + " freshConfig=" + fitted[1]
                    + " appConfig=" + originalConfig + " appMetrics=" + originalMetrics);
        }) {
            assertTrue(prefs.edit().putInt(LEGACY, 85)
                    .remove(PAGES[0].prefKey()).remove(PAGES[1].prefKey()).remove(PAGES[2].prefKey())
                    .putBoolean("ui_landscape", false)
                    .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, round)
                    .putString(ScreenProfile.KEY_MODE, round
                            ? ScreenProfile.MODE_NAME_ROUND : ScreenProfile.MODE_NAME_SQUARE).commit());
            int[] expected = {85, 85, 85};
            for (float scale : new float[]{1f, 1.8f}) {
                inst.runOnMainSync(() -> {
                    assertTrue(prefs.edit().putFloat("dpi", scale).commit());
                    BiliTerminal.DPI_FORCE_CHANGE = true;
                });
                String[] typed = scale == 1f ? new String[]{"999", "55", "3"}
                        : new String[]{"10", "150", "100"};
                int[] saved = scale == 1f ? new int[]{150,55,10} : new int[]{10,150,100};
                for (int index = 0; index < INPUTS.length; index++) {
                    int id = INPUTS[index];
                    final int[] current = expected.clone();
                    try (ActivityScenario<SettingUIActivity> scenario = ActivityScenario.launch(
                            new Intent(ctx, SettingUIActivity.class)
                                    .putExtra("settings_ui_anchor", R.id.rotary_sensitivity_container))) {
                        String prefix = "rotary-" + (round ? "round" : "square") + "-" + (int)(scale * 100)
                                + "-" + PAGES[index].id;
                        // The label and editor may require different scroll positions at 1.8x.
                        // Prove every glyph corner within the circular viewport, then reach the
                        // actual editor without bypassing touch/scroll or requiring one compact frame.
                        reach(scenario, ctx, device, id, round, true, PAGES[index].label, prefix + "-label");
                        capture(ctx, device, prefix + "-label");
                        Rect touch = reach(scenario, ctx, device, id, round, false, PAGES[index].label, prefix + "-editor");
                        scenario.onActivity(a -> {
                            assertEquals("actual applied density", (int) (physicalDpi * scale),
                                    a.getResources().getDisplayMetrics().densityDpi);
                            assertEquals("actual layout shape", round, ScreenProfile.isRoundLayoutEnabled(a));
                            for (int n = 0; n < INPUTS.length; n++) {
                                EditText input = a.findViewById(INPUTS[n]);
                                assertEquals("restored tier " + n, String.valueOf(current[n]), input.getText().toString());
                            }
                        });
                        capture(ctx, device, prefix + "-editor");
                        assertTrue("coordinate touch", device.click(touch.centerX(), touch.centerY()));
                        scenario.onActivity(a -> {
                            EditText input = a.findViewById(id);
                            assertTrue("touch must actually focus the intended input", input.hasFocus() && input.isFocused());
                        });
                        // Hardware key events operate the focused widget's real editing path; no setText.
                        assertTrue(device.pressKeyCode(KeyEvent.KEYCODE_MOVE_END));
                        for (int n = 0; n < 4; n++) assertTrue(device.pressKeyCode(KeyEvent.KEYCODE_DEL));
                        for (char digit : typed[index].toCharArray())
                            assertTrue(device.pressKeyCode(KeyEvent.KEYCODE_0 + digit - '0'));
                        String raw = typed[index];
                        scenario.onActivity(a -> {
                            EditText input = a.findViewById(id);
                            assertEquals("typed digits in intended editor", raw, input.getText().toString());
                            assertTrue(input.hasFocus());
                        });
                        // onPause is the ordinary save-on-leave path.
                        scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED);
                    }
                    expected[index] = saved[index];
                    assertEquals("changed tier persisted", saved[index], prefs.getInt(PAGES[index].prefKey(), -1));
                    for (int n = 0; n < PAGES.length; n++) {
                        if (n != index && prefs.contains(PAGES[n].prefKey()))
                            assertEquals("other tier not changed", expected[n], prefs.getInt(PAGES[n].prefKey(), -1));
                    }
                    assertEquals("legacy stored value unchanged", 85, prefs.getInt(LEGACY, -1));
                    witness(inst, "ROTARY_FIELD " + PAGES[index].id + " scale=" + scale
                            + " fullLabelVisible=true actualTouch=true raw=" + typed[index] + " stored=" + saved[index]);
                }
            }
        }
    }

    private static void capture(Context context, UiDevice device, String name) {
        File dir = new File(context.getExternalFilesDir(null), "ui-shots");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        assertEquals("capture only the actual fixture app", context.getPackageName(), device.getCurrentPackageName());
        assertTrue("actual setting screenshot " + name, device.takeScreenshot(new File(dir, name + ".png")));
    }

    /** Local point transformed through every ancestor's matrix and scrolling to physical pixels. */
    private static float[] screenPoint(View view, float x, float y) {
        float[] point = {x, y};
        View child = view;
        while (child.getParent() instanceof View) {
            View parent = (View) child.getParent();
            child.getMatrix().mapPoints(point);
            point[0] += child.getLeft() - parent.getScrollX();
            point[1] += child.getTop() - parent.getScrollY();
            child = parent;
        }
        int[] location = new int[2];
        child.getLocationOnScreen(location);
        point[0] += location[0];
        point[1] += location[1];
        return point;
    }

    private static boolean visibleCorner(TextView text, float x, float y, Rect clip,
                                         UiDevice device, boolean round) {
        float[] point = screenPoint(text, x, y);
        int px = (int) Math.floor(point[0]), py = (int) Math.floor(point[1]);
        return clip.contains(px, py) && safePoint(device, round, px, py);
    }

    /** Check all line boxes in the actual transformed viewport, not unscaled layout widths. */
    private static boolean allTextVisible(TextView text, Layout layout, Rect clip,
                                          UiDevice device, boolean round) {
        float alpha = 1f;
        for (View v = text; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null)
            alpha *= v.getAlpha();
        if (alpha <= 0.01f) return false;
        float originX = text.getCompoundPaddingLeft() - text.getScrollX();
        int originY = text.getTotalPaddingTop() - text.getScrollY();
        for (int line = 0; line < layout.getLineCount(); line++) {
            float left = originX + layout.getLineLeft(line);
            float right = Math.max(left, originX + layout.getLineRight(line) - 1f);
            int top = originY + layout.getLineTop(line);
            int bottom = Math.max(top, originY + layout.getLineBottom(line) - 1);
            if (!visibleCorner(text, left, top, clip, device, round)
                    || !visibleCorner(text, right, top, clip, device, round)
                    || !visibleCorner(text, left, bottom, clip, device, round)
                    || !visibleCorner(text, right, bottom, clip, device, round)) return false;
        }
        return true;
    }

    private static Rect reach(ActivityScenario<SettingUIActivity> scenario, Context context,
                              UiDevice device, int id, boolean round, boolean readLabel,
                              String intendedLabel, String diagnosticName) {
        long end = SystemClock.uptimeMillis() + 18000;
        int drags = 0;
        AtomicReference<String> evidence = new AtomicReference<>("no layout");
        do {
            AtomicReference<Rect> point = new AtomicReference<>(), viewport = new AtomicReference<>();
            AtomicInteger distance = new AtomicInteger(), slop = new AtomicInteger();
            scenario.onActivity(a -> {
                slop.set(ViewConfiguration.get(a).getScaledTouchSlop());
                EditText input = a.findViewById(id);
                View port = a.findViewById(R.id.scrollView);
                if (input == null || port == null || !a.hasWindowFocus() || input.getHeight() == 0
                        || input.getWidth() == 0 || port.isLayoutRequested()) return;
                Rect frame = screenRect(port);
                if (frame == null || !frame.intersect(0, 0, device.getDisplayWidth(), device.getDisplayHeight()))
                    return;
                viewport.set(frame);
                assertTrue("three digits fit the editor", input.getPaint().measureText("150")
                        <= input.getWidth() - input.getCompoundPaddingLeft() - input.getCompoundPaddingRight());
                ViewGroup row = (ViewGroup) input.getParent();
                TextView label = (TextView) row.getChildAt(0);
                assertTrue("intended complete label", label.getText().toString().startsWith(intendedLabel + "（"));
                Layout labelLayout = label.getLayout();
                if (labelLayout == null || labelLayout.getLineCount() == 0) return;
                assertEquals("complete wrapping label", label.length(), labelLayout.getLineEnd(labelLayout.getLineCount() - 1));
                for (int line = 0; line < labelLayout.getLineCount(); line++)
                    assertEquals("label must not ellipsize", 0, labelLayout.getEllipsisCount(line));

                TextView target = readLabel ? label : input;
                Layout layout = target.getLayout();
                if (layout == null || layout.getLineCount() == 0) return;
                assertEquals("entire value or label measured", target.length(), layout.getLineEnd(layout.getLineCount() - 1));
                for (int line = 0; line < layout.getLineCount(); line++)
                    assertEquals("no truncated text", 0, layout.getEllipsisCount(line));

                Rect clip = screenRect(target);
                boolean inFrame = clip != null && clip.intersect(frame);
                int top = readLabel ? target.getTotalPaddingTop() - target.getScrollY() + layout.getLineTop(0) : 0;
                int bottom = readLabel ? target.getTotalPaddingTop() - target.getScrollY()
                        + layout.getLineBottom(layout.getLineCount() - 1) : target.getHeight();
                float y0 = screenPoint(target, target.getWidth() / 2f, top)[1];
                float y1 = screenPoint(target, target.getWidth() / 2f, bottom)[1];
                boolean readable = inFrame && allTextVisible(target, layout, clip, device, round);
                boolean touchable = inFrame && clip.width() >= 20 && clip.height() >= 16
                        && clip.height() >= 0.7f * Math.abs(y1 - y0)
                        && safePoint(device, round, clip.centerX(), clip.centerY());
                if (readable && (readLabel || touchable)) {
                    point.set(clip);
                    return;
                }

                // Center the transformed line/field extent to avoid comparing local heights
                // with clipped, physically scaled edge-card geometry.
                int half = Math.min(Math.round(Math.abs(y1 - y0) / 2f), frame.height() / 2);
                int center = Math.max(frame.top + half,
                        Math.min(frame.bottom - half, device.getDisplayHeight() / 2));
                int dy = Math.round((y0 + y1) / 2f) - center;
                if (dy == 0) dy = y0 < frame.top ? -8 : 8;
                distance.set(dy);
                evidence.set("viewport=" + frame + " actualClip=" + clip + " physicalY=" + y0 + ".." + y1
                        + " lineCount=" + layout.getLineCount() + " textVisible=" + readable
                        + " delta=" + dy + " actualWidth=" + target.getWidth());
            });
            if (point.get() != null) return point.get();
            Rect frame = viewport.get();
            if (frame != null && drags < 24 && distance.get() != 0 && frame.height() > 55) {
                int x = frame.centerX(), sign = Integer.signum(distance.get());
                int max = Math.max(0, Math.min(frame.height() / 2,
                        2 * Math.min(frame.centerY() - frame.top, frame.bottom - 1 - frame.centerY())));
                // At 1.8x the old 30px drag was consumed by scaled touch slop. Compensate
                // the measured slop without lowering the required label/editor geometry.
                int amount = Math.min(max, Math.max(slop.get() + 8, Math.abs(distance.get()) + slop.get() + 4));
                int y0, y1;
                do {
                    y0 = frame.centerY() + sign * amount / 2;
                    y1 = y0 - sign * amount;
                    if (safePoint(device, round, x, y0) && safePoint(device, round, x, y1)) break;
                    amount--;
                } while (amount > slop.get() + 2);
                if (amount > slop.get() + 2) {
                    Point start = new Point(x, y0), stop = new Point(x, y1);
                    witness(InstrumentationRegistry.getInstrumentation(), "ROTARY_DRAG id=" + id
                            + " label=" + readLabel + " slop=" + slop.get() + " amount=" + amount
                            + " before=" + evidence.get());
                    // Hold at the endpoint of this real drag to avoid fling past a tall row.
                    assertTrue("real scroll towards rotary setting", device.swipe(new Point[]{start, stop, stop}, 24));
                    drags++;
                }
            }
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < end);
        AssertionError failure = new AssertionError("actual rotary " + (readLabel ? "label" : "editor")
                + " not fully visible/reachable id=" + id + " drags=" + drags + " " + evidence.get());
        try {
            if (context.getPackageName().equals(device.getCurrentPackageName()))
                capture(context, device, diagnosticName + "-unreachable");
        } catch (Throwable diagnosticFailure) { failure.addSuppressed(diagnosticFailure); }
        throw failure;
    }

    private static Rect screenRect(View v) {
        Rect visible = new Rect();
        if (!v.isShown() || !v.getGlobalVisibleRect(visible)) return null;
        int[] root = new int[2];
        v.getRootView().getLocationOnScreen(root);
        visible.offset(root[0], root[1]);
        return visible;
    }

    private static boolean safePoint(UiDevice device, boolean round, int x, int y) {
        int w = device.getDisplayWidth(), h = device.getDisplayHeight();
        if (x < 0 || x >= w || y < 0 || y >= h) return false;
        if (!round) return true;
        double dx = x - w / 2.0, dy = y - h / 2.0;
        double r = Math.min(w, h) / 2.0 - 3;
        return dx * dx + dy * dy < r * r;
    }

    @Test
    public void selectedDetailAndCommentTabsUseOwnSensitivityAndNeverScrollHiddenSibling() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        Context ctx = inst.getTargetContext();
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        assertDisposable(ctx, prefs);
        Map<String, ?> before = prefs.getAll();
        String[] keys = {"ui_rotatory_enable", PAGES[0].prefKey(), PAGES[1].prefKey(), PAGES[2].prefKey(),
                "tutorial_ver_video", "tutorial_pager_VideoInfoActivity", "related_enable", "tags_enable"};
        Field networkField = NetWorkUtil.class.getDeclaredField("INSTANCE");
        networkField.setAccessible(true);
        @SuppressWarnings("unchecked")
        AtomicReference<OkHttpClient> clients = (AtomicReference<OkHttpClient>) networkField.get(null);
        AtomicInteger replyReads = new AtomicInteger(), writes = new AtomicInteger();
        OkHttpClient fixture = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request r = chain.request();
            String path = r.url().encodedPath(), body = "{\"code\":-404}";
            int code = 404;
            if (!"GET".equals(r.method())) writes.incrementAndGet();
            else if ("api.bilibili.com".equals(r.url().host())) {
                if ("/x/web-interface/nav".equals(path)) {
                    String image = "https://fixture.invalid/00000000000000000000000000000000.png";
                    body = "{\"code\":0,\"data\":{\"wbi_img\":{\"img_url\":\"" + image
                            + "\",\"sub_url\":\"" + image + "\"}}}";
                    code = 200;
                } else if (("/x/v2/reply/wbi/main".equals(path) || "/x/v2/reply/main".equals(path))
                        && Long.toString(AID).equals(r.url().queryParameter("oid"))) {
                    replyReads.incrementAndGet();
                    StringBuilder rows = new StringBuilder();
                    for (int row = 0; row < 40; row++) {
                        if (row != 0) rows.append(',');
                        rows.append("{\"rpid\":").append(76002600 + row)
                                .append(",\"content\":{\"message\":\"crown fixture row ").append(row)
                                .append("\\nline two\\nline three\"},\"rcount\":0,\"replies\":[]}");
                    }
                    body = "{\"code\":0,\"data\":{\"cursor\":{\"all_count\":40,\"is_begin\":true,\"is_end\":true},"
                            + "\"replies\":[" + rows + "]}}";
                    code = 200;
                }
            }
            return new Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code)
                    .message("offline crown fixture")
                    .body(ResponseBody.create(MediaType.parse("application/json"), body)).build();
        }).build();
        OkHttpClient previous = clients.getAndSet(fixture);
        Field cacheField = TerminalContext.class.getDeclaredField("contentLruCache");
        cacheField.setAccessible(true);
        @SuppressWarnings("unchecked")
        LruCache<String, Object> cache = (LruCache<String, Object>) cacheField.get(TerminalContext.getInstance());
        String cacheKey = ContentType.Video.getTypeCode() + "_" + AID;
        try {
            assertTrue(prefs.edit().putBoolean("ui_rotatory_enable", true)
                    .putInt(PAGES[0].prefKey(), 10).putInt(PAGES[1].prefKey(), 150)
                    .putInt(PAGES[2].prefKey(), 65).putInt("tutorial_ver_video", Integer.MAX_VALUE)
                    .putBoolean("tutorial_pager_VideoInfoActivity", false)
                    .putBoolean("related_enable", false).putBoolean("tags_enable", false).commit());
            VideoInfo info = new VideoInfo() {
                @Override public PlayerData toPlayerData(int index) {
                    PlayerData data = super.toPlayerData(index);
                    data.videoUrl = "https://fixture.invalid/local-not-played.mp4";
                    data.timeStamp = System.currentTimeMillis();
                    return data;
                }
            };
            info.aid = AID;
            info.bvid = "BV1Crown2591";
            info.epid = -1;
            info.title = "Crown routed tabs";
            info.cover = info.timeDesc = info.argueMsg = "";
            info.duration = "01:30";
            StringBuilder description = new StringBuilder();
            for (int line = 0; line < 90; line++) description.append("offline detail text ").append(line).append('\n');
            info.description = description.toString();
            info.stats = new Stats(); info.stats.reply = 40;
            info.cids.add(2L); info.pagenames.add(info.title);
            cache.put(cacheKey, info);
            try (ActivityScenario<VideoInfoActivity> scenario = ActivityScenario.launch(
                    new Intent(ctx, VideoInfoActivity.class).putExtra("aid", AID))) {
                long deadline = SystemClock.uptimeMillis() + 12000;
                AtomicReference<View[]> ready = new AtomicReference<>();
                do {
                    scenario.onActivity(a -> {
                        ViewPager pager = a.findViewById(R.id.viewPager);
                        if (!(pager.getAdapter() instanceof ViewPagerFragmentAdapter)) return;
                        ViewPagerFragmentAdapter adapter = (ViewPagerFragmentAdapter) pager.getAdapter();
                        Fragment main = adapter.getFragment(0), reply = adapter.getFragment(1);
                        if (main == null || main.getView() == null || !(reply instanceof ReplyFragment)
                                || reply.getView() == null || !main.getView().isShown()) return;
                        View detail = main.getView().findViewById(R.id.scrollView);
                        RecyclerView comments = ((ReplyFragment) reply).recyclerView;
                        if (detail == null || detail.getHeight() < 1 || comments == null || comments.getHeight() < 1
                                || comments.getAdapter() == null || comments.getAdapter().getItemCount() < 40) return;
                        ready.set(new View[]{pager, main.getView(), detail, comments});
                    });
                    if (ready.get() != null) break;
                    SystemClock.sleep(80);
                } while (SystemClock.uptimeMillis() < deadline);
                assertNotNull("actual detail & comment fragments with rendered fixture rows", ready.get());
                ViewPager pager = (ViewPager) ready.get()[0];
                View detail = ready.get()[2];
                RecyclerView comments = (RecyclerView) ready.get()[3];
                // Expand the real description (same click listener as a user) before checking scroll range.
                scenario.onActivity(a -> assertTrue(ready.get()[1].findViewById(R.id.description).performClick()));
                inst.waitForIdleSync();
                AtomicInteger commentPixels = new AtomicInteger();
                RecyclerView.OnScrollListener listener = new RecyclerView.OnScrollListener() {
                    @Override public void onScrolled(RecyclerView rv, int dx, int dy) { commentPixels.addAndGet(dy); }
                };
                scenario.onActivity(a -> {
                    View title = a.findViewById(R.id.pageName);
                    title.setFocusableInTouchMode(true); assertTrue(title.requestFocus());
                    comments.addOnScrollListener(listener);
                    assertTrue(detail.canScrollVertically(1));
                    assertTrue(comments.canScrollVertically(1));
                    detail.scrollTo(0, 0);
                    float factor = ViewConfigurationCompat.getScaledVerticalScrollFactor(ViewConfiguration.get(a), a);
                    assertTrue(factor > 0);
                    assertTrue(sendCrown(a, -1f));
                    assertEquals("detail uses 10%, not comment or general", Math.round(factor * 2 * 0.10f), detail.getScrollY());
                    assertEquals("offscreen comments did not move", 0, commentPixels.get());
                    detail.scrollTo(0, Integer.MAX_VALUE);
                    assertFalse("detail at true terminal edge", detail.canScrollVertically(1));
                    assertTrue(sendCrown(a, -1f));
                    assertEquals("boundary cannot move hidden comments", 0, commentPixels.get());
                    pager.setCurrentItem(1, false);
                    // Both tabs are once again scrollable, which exposes whole-decor search errors.
                    detail.scrollTo(0, 0);
                    assertTrue(detail.canScrollVertically(1));
                    assertTrue(title.requestFocus());
                });
                inst.waitForIdleSync();
                scenario.onActivity(a -> {
                    View title = a.findViewById(R.id.pageName);
                    assertTrue(title.requestFocus());
                    assertEquals(1, pager.getCurrentItem());
                    float factor = ViewConfigurationCompat.getScaledVerticalScrollFactor(ViewConfiguration.get(a), a);
                    int beforeComment = commentPixels.get(), beforeDetail = detail.getScrollY();
                    assertTrue(sendCrown(a, -1f));
                    assertEquals("comment uses 150%, not detail or general",
                            Math.round(factor * 2 * 1.50f), commentPixels.get() - beforeComment);
                    assertEquals("offscreen detail did not move", beforeDetail, detail.getScrollY());
                    ((LinearLayoutManager) comments.getLayoutManager())
                            .scrollToPositionWithOffset(comments.getAdapter().getItemCount() - 1, 0);
                });
                inst.waitForIdleSync();
                scenario.onActivity(a -> {
                    assertTrue(a.findViewById(R.id.pageName).requestFocus());
                    if (comments.canScrollVertically(1)) comments.scrollBy(0, 1000000);
                    assertFalse("comment fixture is at actual bottom", comments.canScrollVertically(1));
                    int beforeDetail = detail.getScrollY(), beforeComment = commentPixels.get();
                    assertTrue(sendCrown(a, -1f));
                    assertEquals("comment boundary cannot move hidden detail", beforeDetail, detail.getScrollY());
                    assertEquals("already terminal list did not move", beforeComment, commentPixels.get());
                    comments.removeOnScrollListener(listener);
                });
                assertTrue("actual fixture comments were fetched", replyReads.get() > 0);
                assertEquals("fixture must not perform writes", 0, writes.get());
                witness(inst, "ROTARY_DETAIL_ROUTE detail10=true comments150=true inactiveUnchanged=true bothBoundaries=true");
            }
        } finally {
            cache.remove(cacheKey);
            clients.set(previous);
            restore(prefs, before, keys);
        }
    }

    private static boolean sendCrown(BaseActivity activity, float axis) {
        MotionEvent.PointerProperties property = new MotionEvent.PointerProperties(); property.id = 0;
        MotionEvent.PointerCoords coordinates = new MotionEvent.PointerCoords();
        coordinates.setAxisValue(MotionEvent.AXIS_SCROLL, axis);
        long now = SystemClock.uptimeMillis();
        MotionEvent ev = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{property}, new MotionEvent.PointerCoords[]{coordinates},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_ROTARY_ENCODER, 0);
        try { return activity.dispatchGenericMotionEvent(ev); } finally { ev.recycle(); }
    }

    private static void assertDisposable(Context ctx, SharedPreferences prefs) {
        assertTrue("disposable emulator fixture only",
                "com.RobinNotBad.BiliClient.re.test".equals(ctx.getPackageName())
                        && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE)));
        assertEquals("synthetic guest only", 0L, prefs.getLong(SharedPreferencesUtil.mid, 0L));
    }

    private static void restore(SharedPreferences prefs, Map<String, ?> before, String[] keys) {
        SharedPreferences.Editor ed = prefs.edit();
        for (String key : keys) {
            Object v = before.get(key);
            if (v == null) ed.remove(key);
            else if (v instanceof Boolean) ed.putBoolean(key, (Boolean) v);
            else if (v instanceof Integer) ed.putInt(key, (Integer) v);
            else if (v instanceof Float) ed.putFloat(key, (Float) v);
            else if (v instanceof String) ed.putString(key, (String) v);
            else throw new AssertionError("unexpected fixture preference type " + key);
        }
        assertTrue(ed.commit());
    }

    private static void witness(Instrumentation inst, String text) {
        Bundle status = new Bundle();
        status.putString("stream", "\n" + text + "\n");
        inst.sendStatus(2, status);
    }
}
