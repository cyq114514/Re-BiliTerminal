package com.RobinNotBad.BiliClient.ui;

import android.app.Dialog;
import android.app.Instrumentation;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.activity.video.RecommendActivity;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.util.HiwearAnnouncementManager;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.*;
import org.json.*;
import static org.junit.Assert.*;

/** Run only in the offline emulator lanes. Actual onResume, windows, grid binding and pointer events. */
final class HiwearAutomaticContract {
    private static final String AUTO = SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK;
    private static final String OK = "hiwear_notice_success", FAIL = "hiwear_notice_failure";
    private static final String READ = "hiwear_notice_read", MINOR = "hiwear_notice_minor";

    private static Field field(Class<?> type, String key) throws Exception {
        Field f = type.getDeclaredField(key);
        f.setAccessible(true);
        return f;
    }

    private static JSONObject post(int id, String level, String title) throws Exception {
        return new JSONObject().put("id", id).put("timestamp", id).put("position", id)
                .put("authorName", "Qcumber100")
                .put("content", "【公告】" + title + "\n公告类型：" + level + "\n测试正文\n公告编号：T" + id);
    }

    private static Response response(Request request, String json) {
        return new Response.Builder().protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .request(request).body(ResponseBody.create(MediaType.parse("application/json"), json)).build();
    }

    @SuppressWarnings("unchecked")
    static void run(Instrumentation runner) throws Exception {
        assertTrue("isolated debug emulator only", ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE))
                && "com.RobinNotBad.BiliClient.re.test".equals(runner.getTargetContext().getPackageName()));
        SharedPreferences p = SharedPreferencesUtil.getSharedPreferences();
        assertEquals(0L, p.getLong(SharedPreferencesUtil.mid, 0));
        Map<String, ?> before = p.getAll();
        String[] keys = {AUTO, OK, FAIL, READ, MINOR, SharedPreferencesUtil.MENU_SORT,
                SharedPreferencesUtil.NEW_UI_DESIGN, SharedPreferencesUtil.QOOKIE_MENU_ENABLE,
                SharedPreferencesUtil.last_version, SharedPreferencesUtil.UPDATE_LOG_SEEN_CODE,
                "menu_announcement", "tutorial_ver_recommend", "home_app_recommend", "home_app_recommend_sign",
                SharedPreferencesUtil.UPDATE_CHECK_ON_START, SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE,
                SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE};
        AtomicInteger calls = new AtomicInteger();
        JSONArray posts = new JSONArray().put(post(3, "次要公告", "MINOR")).put(post(1, "重要公告", "OLD"))
                .put(post(4, "未知", "UNKNOWN")).put(post(2, "重要公告", "LATEST"));
        String payload = new JSONObject().put("result", true).put("totalPostNum", 4).put("posts", posts).toString();
        Field client = field(HiwearAnnouncementApi.class, "client");
        Object old = client.get(null);
        AtomicReference<OkHttpClient> bili = (AtomicReference<OkHttpClient>) field(NetWorkUtil.class, "INSTANCE").get(null);
        OkHttpClient saved = bili.getAndSet(new OkHttpClient.Builder().addInterceptor(chain ->
                response(chain.request(), "{\"code\":0,\"data\":{\"items\":[]}}")).build());
        try {
            client.set(null, new OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES).addInterceptor(chain -> {
                assertEquals(HiwearAnnouncementApi.ENDPOINT, chain.request().url().toString());
                assertNull(chain.request().header("Cookie"));
                assertNull(chain.request().header("Authorization"));
                okio.Buffer body = new okio.Buffer();
                chain.request().body().writeTo(body);
                assertTrue(body.readUtf8().contains("\"getThread\""));
                calls.incrementAndGet();
                return response(chain.request(), payload);
            }).build());
            assertTrue(p.edit().remove(AUTO).remove(OK).remove(FAIL).remove(READ).remove(MINOR)
                    .putString(SharedPreferencesUtil.MENU_SORT, "announcement").putBoolean("menu_announcement", true)
                    .putBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true)
                    .putBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, false)
                    .putString(SharedPreferencesUtil.last_version, BuildConfig.VERSION_NAME)
                    .putInt(SharedPreferencesUtil.UPDATE_LOG_SEEN_CODE, Integer.MAX_VALUE)
                    .putInt("tutorial_ver_recommend", 999).putBoolean("home_app_recommend", true)
                    .putBoolean("home_app_recommend_sign", false)
                    .putBoolean(SharedPreferencesUtil.UPDATE_CHECK_ON_START, false)
                    .putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, false)
                    .putBoolean(SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE, false).commit());
            assertFalse(p.contains(AUTO));
            try (ActivityScenario<MenuActivity> menu = ActivityScenario.launch(MenuActivity.class)) {
                tapPopup(runner, "稍后");
                assertEquals(2, calls.get());
                assertTrue("successful anonymous lookup persisted", p.contains(OK) && !p.contains(FAIL));
                assertFalse(p.contains(READ));
                MenuBadgeRefreshTest.expectGridBadge(menu, "公告", "1");
            }
            assertTrue(p.edit().remove(OK).commit());
            try (ActivityScenario<RecommendActivity> home = ActivityScenario.launch(RecommendActivity.class)) {
                tapPopup(runner, "已读");
                assertEquals(4, calls.get());
                assertTrue("visible confirmation persisted", !p.getString(READ, "").isEmpty());
                assertTrue(HiwearAnnouncementManager.hasUnreadMinorNotice());
            }
            try (ActivityScenario<MenuActivity> menu = ActivityScenario.launch(MenuActivity.class)) {
                MenuBadgeRefreshTest.expectGridBadge(menu, "公告", "1");
                assertEquals("no extra resume query", 4, calls.get());
                runner.runOnMainSync(() -> p.edit().putBoolean(AUTO, false).apply());
                MenuBadgeRefreshTest.expectGridBadge(menu, "公告", null);
                assertTrue(p.edit().remove(OK).remove(READ).commit());
                runner.runOnMainSync(() -> p.edit().putBoolean(AUTO, true).apply());
                Field showing = field(HiwearAnnouncementManager.class, "dialog");
                long deadline = SystemClock.uptimeMillis() + 15000;
                Dialog[] observed = {null};
                while (observed[0] == null && SystemClock.uptimeMillis() < deadline) {
                    runner.runOnMainSync(() -> {
                        try {
                            Dialog d = (Dialog) showing.get(null);
                            if (d != null && d.isShowing() && d.getWindow().getDecorView().hasWindowFocus())
                                observed[0] = d;
                        } catch (IllegalAccessException bad) { throw new AssertionError(bad); }
                    });
                    SystemClock.sleep(50);
                }
                assertNotNull("enabled generation displayed focused prompt", observed[0]);
                runner.runOnMainSync(() -> p.edit().putBoolean(AUTO, false).apply());
                runner.waitForIdleSync();
                assertFalse("OFF dismisses current dialog", observed[0].isShowing());
                assertFalse("OFF is not a read receipt", p.contains(READ));
                assertEquals(6, calls.get());
            }
        } finally {
            runner.waitForIdleSync();
            SharedPreferences.Editor restore = p.edit();
            for (String key : keys) {
                Object value = before.get(key);
                if (value == null) restore.remove(key);
                else if (value instanceof String) restore.putString(key, (String)value);
                else if (value instanceof Boolean) restore.putBoolean(key, (Boolean)value);
                else if (value instanceof Integer) restore.putInt(key, (Integer)value);
                else if (value instanceof Long) restore.putLong(key, (Long)value);
                else throw new AssertionError(key);
            }
            assertTrue(restore.commit());
            runner.waitForIdleSync();
            client.set(null, old);
            bili.set(saved);
        }
    }

    private static TextView find(View v, String contains) {
        if (v instanceof TextView && ((TextView)v).getText().toString().contains(contains)) return (TextView)v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView child = find(group.getChildAt(i), contains);
                if (child != null) return child;
            }
        }
        return null;
    }

    private static void tapPopup(Instrumentation runner, String label) throws Exception {
        Field field = field(HiwearAnnouncementManager.class, "dialog");
        int[] xy = new int[2];
        boolean[] ready = {false}, witnessed = {false};
        long[] stable = {0L};
        long deadline = SystemClock.uptimeMillis() + 15000;
        while (!ready[0] && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(80);
            runner.runOnMainSync(() -> {
                Dialog popup;
                try { popup = (Dialog)field.get(null); }
                catch (Exception bad) { throw new AssertionError(bad); }
                if (popup == null || !popup.isShowing()) return;
                View root = popup.getWindow().getDecorView();
                if (!root.hasWindowFocus()) return;
                TextView message = find(root, "LATEST"), button = find(root, label);
                if (message == null || button == null || !button.isClickable() || !button.isEnabled()) return;
                Rect visible = new Rect();
                if (!witnessed[0]) {
                    if (!message.isShown() || !message.getLocalVisibleRect(visible)) {
                        message.requestRectangleOnScreen(new Rect(0, 0, message.getWidth(), message.getLineHeight()), true);
                        return;
                    }
                    witnessed[0] = true;
                }
                if (!button.isShown() || !button.getLocalVisibleRect(visible)
                        || visible.height() < button.getHeight() / 2) {
                    button.requestRectangleOnScreen(new Rect(0,0,button.getWidth(),button.getHeight()), true);
                    return;
                }
                if (stable[0] == 0) stable[0] = SystemClock.uptimeMillis();
                if (SystemClock.uptimeMillis() - stable[0] < 350) return;
                button.getLocationOnScreen(xy);
                xy[0] += visible.centerX();
                xy[1] += visible.centerY();
                ready[0] = true;
            });
        }
        assertTrue("focused latest announcement and visible " + label, ready[0]);
        assertTrue("message was visible before touch", witnessed[0]);
        long down = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, xy[0], xy[1], 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            runner.sendPointerSync(event);
            event.recycle();
            SystemClock.sleep(80);
        }
        runner.waitForIdleSync();
        assertNull("touch dismissed popup", field.get(null));
    }
}
