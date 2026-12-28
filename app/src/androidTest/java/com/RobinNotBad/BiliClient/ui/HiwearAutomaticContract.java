package com.RobinNotBad.BiliClient.ui;

import android.app.Dialog;
import android.app.Instrumentation;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.text.Layout;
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
        String[] keys = {AUTO, OK, FAIL, READ, MINOR, "hiwear_notice_important", SharedPreferencesUtil.MENU_SORT,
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
            assertTrue(p.edit().remove(AUTO).remove(OK).remove(FAIL).remove(READ).remove(MINOR).remove("hiwear_notice_important")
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
                String exact = "," + android.util.Base64.encodeToString(
                        "Qcumber100:T2".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        android.util.Base64.NO_WRAP) + ",";
                assertEquals("only the visibly confirmed latest notice is read", exact, p.getString(READ, ""));
                String minor = "," + android.util.Base64.encodeToString(
                        "Qcumber100:T3".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        android.util.Base64.NO_WRAP) + ",";
                assertEquals("minor token remains distinct", minor, p.getString(MINOR, ""));
                assertTrue(HiwearAnnouncementManager.hasUnreadMinorNotice());
            }
            try (ActivityScenario<MenuActivity> menu = ActivityScenario.launch(MenuActivity.class)) {
                MenuBadgeRefreshTest.expectGridBadge(menu, "公告", "1");
                assertEquals("no extra resume query", 4, calls.get());
                runner.runOnMainSync(() -> p.edit().putBoolean(AUTO, false).apply());
                MenuBadgeRefreshTest.expectGridBadge(menu, "公告", "1");
                assertFalse(p.getBoolean(AUTO, true));
                assertEquals(4, calls.get());
                assertTrue(HiwearAnnouncementManager.hasUnreadNotice());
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

    private static TextView find(View v, String label) {
        if (v instanceof TextView && label.contentEquals(((TextView)v).getText())) return (TextView)v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView child = find(group.getChildAt(i), label);
                if (child != null) return child;
            }
        }
        return null;
    }

    private static Rect visible(View view, View root, DisplayMetrics metrics) {
        Rect r = new Rect();
        if (!view.isShown() || view.getRootView() != root || !view.getGlobalVisibleRect(r)) return new Rect();
        int[] origin = new int[2];
        root.getLocationOnScreen(origin);
        r.offset(origin[0], origin[1]);
        if (!r.intersect(0, 0, metrics.widthPixels, metrics.heightPixels)) return new Rect();
        for (View v = view; v.getParent() instanceof View; ) {
            v = (View)v.getParent();
            if (v instanceof android.widget.ScrollView) {
                v.getLocationOnScreen(origin);
                Rect padded = new Rect(origin[0] + v.getPaddingLeft(), origin[1] + v.getPaddingTop(),
                        origin[0] + v.getWidth() - v.getPaddingRight(), origin[1] + v.getHeight() - v.getPaddingBottom());
                if (!r.intersect(padded)) return new Rect();
            }
        }
        return r;
    }

    /** The focused popup must contain a complete unclipped text range, not merely a visible widget. */
    private static Rect ink(TextView text, View root, DisplayMetrics metrics,
                            int start, int end, boolean round) {
        Layout layout = text.getLayout();
        if (layout == null || end <= start || !text.isShown()) return new Rect();
        Rect clip = visible(text, root, metrics);
        Rect result = new Rect();
        int[] xy = new int[2];
        text.getLocationOnScreen(xy);
        int left = xy[0] + text.getCompoundPaddingLeft() - text.getScrollX();
        int top = xy[1] + text.getTotalPaddingTop() - text.getScrollY();
        int first = layout.getLineForOffset(start), last = layout.getLineForOffset(end - 1);
        for (int line = first; line <= last; line++) {
            if (layout.getEllipsisCount(line) != 0) return new Rect();
            Rect row = new Rect(left + (int)Math.floor(layout.getLineLeft(line)),
                    top + layout.getLineTop(line), left + (int)Math.ceil(layout.getLineRight(line)),
                    top + layout.getLineBottom(line));
            if (row.isEmpty() || !clip.contains(row) || !safe(row, metrics, round)) return new Rect();
            result.union(row);
        }
        return result;
    }

    private static boolean safe(Rect r, DisplayMetrics m, boolean round) {
        if (r.isEmpty() || r.left < 0 || r.top < 0 || r.right > m.widthPixels || r.bottom > m.heightPixels)
            return false;
        if (!round) return true;
        double cx = m.widthPixels / 2.0, cy = m.heightPixels / 2.0;
        double radius = Math.min(m.widthPixels, m.heightPixels) / 2.0 - 1;
        double dx = Math.max(Math.abs(r.left-cx), Math.abs(r.right-cx));
        double dy = Math.max(Math.abs(r.top-cy), Math.abs(r.bottom-cy));
        return dx * dx + dy * dy <= radius * radius;
    }

    private static final class Witness {
        final Dialog dialog;
        final View root;
        final IBinder token;
        final Rect bounds;
        final Rect glyph;
        final int x, y;
        Witness(Dialog d, View r, IBinder t, Rect b, Rect g) {
            dialog=d; root=r; token=t; bounds=new Rect(b); glyph=new Rect(g);
            x=g.centerX(); y=g.centerY();
        }
        boolean same(Witness other) {
            return other != null && dialog == other.dialog && root == other.root && token == other.token
                    && bounds.equals(other.bounds) && glyph.equals(other.glyph);
        }
    }

    private static void tapPopup(Instrumentation runner, String label) throws Exception {
        Field field = field(HiwearAnnouncementManager.class, "dialog");
        DisplayMetrics metrics = new DisplayMetrics();
        ((WindowManager)runner.getTargetContext().getSystemService(android.content.Context.WINDOW_SERVICE))
                .getDefaultDisplay().getRealMetrics(metrics);
        boolean[] witnessed = {false};
        Witness[] previous = {null}, found = {null};
        Dialog[] owner = {null};
        IBinder[] ownerToken = {null};
        long[] stable = {0};
        long deadline = SystemClock.uptimeMillis() + 15000;
        while (found[0] == null && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(80);
            runner.runOnMainSync(() -> {
                Dialog popup;
                try { popup = (Dialog)field.get(null); }
                catch (IllegalAccessException bad) { throw new AssertionError(bad); }
                if (popup == null || !popup.isShowing() || popup.getWindow() == null) {
                    stable[0]=0; previous[0]=null; return;
                }
                View root = popup.getWindow().getDecorView();
                IBinder token = root.getWindowToken();
                if (!root.hasWindowFocus() || token == null || !root.isAttachedToWindow()) {
                    stable[0]=0; previous[0]=null; return;
                }
                if (owner[0] != popup || ownerToken[0] != token) {
                    witnessed[0]=false; stable[0]=0; previous[0]=null; owner[0]=popup; ownerToken[0]=token;
                }
                TextView message = root.findViewById(R.id.dialog_message);
                TextView button = find(root, label);
                if (message == null || button == null || !button.isClickable() || !button.isEnabled()
                        || button.getWindowToken() != token || message.getWindowToken() != token) {
                    stable[0]=0; previous[0]=null; return;
                }
                boolean round = com.RobinNotBad.BiliClient.util.ScreenProfile.isRoundScreen(root.getContext());
                String text = message.getText().toString();
                if (!text.startsWith("LATEST\n")) throw new AssertionError("wrong important notice");
                if (!witnessed[0]) {
                    if (ink(message, root, metrics, 0, "LATEST".length(), round).isEmpty()) {
                        message.requestRectangleOnScreen(new Rect(0,0,message.getWidth(),message.getLineHeight()),true);
                        return;
                    }
                    witnessed[0]=true;
                }
                Rect bounds=visible(button,root,metrics);
                Rect glyph=ink(button,root,metrics,0,label.length(),round);
                if (glyph.isEmpty() || !bounds.contains(glyph)
                        || !safe(new Rect(glyph.centerX()-1,glyph.centerY()-1,glyph.centerX()+2,glyph.centerY()+2),
                        metrics, round)) {
                    button.requestRectangleOnScreen(new Rect(0,0,button.getWidth(),button.getHeight()),true);
                    stable[0]=0; previous[0]=null; return;
                }
                Witness now = new Witness(popup,root,token,bounds,glyph);
                if (!now.same(previous[0])) { previous[0]=now; stable[0]=SystemClock.uptimeMillis(); return; }
                if (SystemClock.uptimeMillis()-stable[0] >= 500) found[0]=now;
            });
        }
        assertNotNull("same focused announcement, complete label and stable hit region: " + label, found[0]);
        assertTrue("same-window latest title before touch", witnessed[0]);
        Witness hit=found[0];
        // Never substitute a direct click/dismiss or a second touch for a failed actual interaction.
        runner.runOnMainSync(() -> {
            try {
                assertSame("original dialog",hit.dialog,field.get(null));
                assertSame("original window token",hit.token,hit.root.getWindowToken());
                assertTrue(hit.root.hasWindowFocus());
                TextView button=find(hit.root,label);
                assertNotNull(button);
                assertEquals(hit.bounds,visible(button,hit.root,metrics));
            } catch (IllegalAccessException bad) { throw new AssertionError(bad); }
        });
        long down=SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,hit.x,hit.y,0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            runner.sendPointerSync(event);
            event.recycle();
            SystemClock.sleep(80);
        }
        boolean[] dismissed={false};
        deadline=SystemClock.uptimeMillis()+3000;
        while (!dismissed[0] && SystemClock.uptimeMillis()<deadline) {
            runner.runOnMainSync(() -> {
                try {
                    Object current=field.get(null);
                    assertTrue("no replacement popup after single touch",current==null || current==hit.dialog);
                    dismissed[0]=current==null && !hit.dialog.isShowing();
                } catch (IllegalAccessException bad) { throw new AssertionError(bad); }
            });
            if (!dismissed[0]) SystemClock.sleep(60);
        }
        assertTrue("single owned touch dismissed popup: " + label
                + " hit=" + hit.x + "," + hit.y + " target=" + hit.bounds + " glyph=" + hit.glyph,
                dismissed[0]);
    }
}
