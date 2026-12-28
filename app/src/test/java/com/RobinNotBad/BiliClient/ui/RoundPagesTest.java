package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Looper;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementListActivity;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.activity.settings.SettingMainActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingQookiePageActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingUIActivity;
import com.RobinNotBad.BiliClient.activity.settings.setup.SetupUIActivity;
import com.RobinNotBad.BiliClient.activity.user.favorite.FavoriteVideoListActivity;
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.RoundGeometry;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, qualifiers = "w192dp-h192dp-round-xhdpi",
        shadows = RoundPagesTest.Offline.class)
public class RoundPagesTest {
    @Implements(value = CenterThreadPool.class, isInAndroidSdk = false)
    public static class Offline {
        static boolean capture;
        static final java.util.Queue<Runnable> loads = new java.util.ArrayDeque<>();
        @Implementation
        protected static void run(Runnable networkOrDatabaseJob) {
            if (capture) loads.add(networkOrDatabaseJob);
        }
    }

    private Context previous;
    private SharedPreferences previousPrefs;
    private SharedPreferences prefs;

    @Before
    public void setup() {
        previous = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        Context app = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = app;
        prefs = app.getSharedPreferences("round_pages", Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences = prefs;
        prefs.edit().clear().putBoolean("setup", true).putBoolean(SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK, false).putBoolean("crash_report_enabled_v2", false)
                .putString("last_version", BuildConfig.VERSION_NAME)
                .putBoolean(SharedPreferencesUtil.ASYNC_INFLATE_ENABLE, false)
                .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, true).commit();
    }

    @After
    public void restore() {
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previous;
    }

    @Test public void menuOpensAnonymousListAndDetailWithZoomAndCanonicalOriginal() throws Exception {
        prefs.edit().putBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, false)
                .putBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, false).commit();
        prefs.edit().putBoolean("hiwear_login_prompt_shown", true)
                .putBoolean(SharedPreferencesUtil.QOOKIE_QUICK_ENABLE, false).commit();
        Intent launch;
        try (var controller = Robolectric.buildActivity(MenuActivity.class).setup()) {
            MenuActivity menu = controller.get();
            android.widget.LinearLayout layout = menu.findViewById(R.id.menu_layout);
            boolean clicked = false;
            for (int i = 0; i < layout.getChildCount(); i++) {
                View child = layout.getChildAt(i);
                if (child instanceof TextView && "公告".contentEquals(((TextView) child).getText())) {
                    clicked = child.performClick();
                    break;
                }
            }
            assertTrue("announcement menu action", clicked);
            launch = Shadows.shadowOf(menu).getNextStartedActivity();
            assertEquals(HiwearAnnouncementListActivity.class.getName(), launch.getComponent().getClassName());
        }
        java.lang.reflect.Field client = HiwearAnnouncementApi.class.getDeclaredField("client");
        client.setAccessible(true);
        Object previousClient = client.get(null);
        String response = "{\"result\":true,\"totalPostNum\":1,\"posts\":[{\"authorName\":\"Qcumber100\","
                + "\"id\":42,\"position\":1,\"timestamp\":1,\"content\":\"【公告】合成标题\\n正文\\n公告编号：T\"}]}";
        client.set(null, new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            assertEquals(HiwearAnnouncementApi.ENDPOINT, chain.request().url().toString());
            assertEquals(null, chain.request().header("Cookie"));
            assertEquals(null, chain.request().header("Authorization"));
            return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200).message("fixture").body(okhttp3.ResponseBody.create(
                            okhttp3.MediaType.parse("application/json"), response)).build();
        }).build());
        try (var controller = Robolectric.buildActivity(HiwearAnnouncementListActivity.class, launch).create()) {
            // Run just the list's explicit load under the synthetic transport. Other jobs remain inert.
            Offline.capture = true;
            controller.start();
            Offline.capture = false;
            controller.resume().visible();
            assertEquals(1, Offline.loads.size());
            Offline.loads.remove().run();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            HiwearAnnouncementListActivity page = controller.get();
            android.widget.LinearLayout rows = page.findViewById(R.id.hiwear_announcement_attachment_actions);
            assertEquals(1, rows.getChildCount());
            assertTrue(((TextView) rows.getChildAt(0)).getText().toString().contains("未读 · 合成标题"));
            rows.getChildAt(0).performClick();
            TextView body = page.findViewById(R.id.hiwear_announcement_body);
            assertTrue(body.getText().toString().contains("论坛作者：Qcumber100"));
            float before = body.getTextSize();
            rows.getChildAt(0).performClick();
            assertTrue(body.getTextSize() > before);
            rows.getChildAt(2).performClick();
            Intent original = Shadows.shadowOf(page).getNextStartedActivity();
            assertEquals("https://bbs.hiwear.net/posts/42/", original.getDataString());
            assertTrue("no implicit read on detail entry", !prefs.contains("hiwear_notice_read"));
            page.findViewById(R.id.hiwear_announcement_load).performClick();
            int width = page.getWindow().getDecorView().getWidth();
            float y = page.getWindow().getDecorView().getHeight() / 2f;
            android.view.MotionEvent down = android.view.MotionEvent.obtain(0,0,0,width*.75f,y,0);
            android.view.MotionEvent move = android.view.MotionEvent.obtain(0,60,2,width*.1f,y,0);
            page.dispatchTouchEvent(down);
            page.dispatchTouchEvent(move);
            down.recycle();
            move.recycle();
            Intent profile = Shadows.shadowOf(page).getNextStartedActivity();
            assertEquals(com.RobinNotBad.BiliClient.hiwear.HiwearAccountActivity.class.getName(),
                    profile.getComponent().getClassName());
            assertTrue(profile.getBooleanExtra("show_profile",false));
        } finally {
            Offline.capture = false;
            Offline.loads.clear();
            client.set(null, previousClient);
        }
    }

    @Test public void announcementHistoryTraversesBothDirectionsAndRetainsRowsWhenRequestFails() throws Exception {
        prefs.edit().putBoolean("hiwear_login_prompt_shown", true).commit();
        java.lang.reflect.Field client=HiwearAnnouncementApi.class.getDeclaredField("client");
        client.setAccessible(true); Object old=client.get(null);
        java.util.List<Integer> requested=new java.util.ArrayList<>();
        java.util.concurrent.atomic.AtomicBoolean failNext=new java.util.concurrent.atomic.AtomicBoolean();
        client.set(null,new okhttp3.OkHttpClient.Builder().addInterceptor(chain -> {
            assertEquals(HiwearAnnouncementApi.ENDPOINT,chain.request().url().toString());
            assertEquals(null,chain.request().header("Cookie"));
            assertEquals(null,chain.request().header("Authorization"));
            okio.Buffer body=new okio.Buffer();chain.request().body().writeTo(body);
            try{
                int end=new org.json.JSONObject(body.readUtf8()).getJSONObject("params").getInt("lastNum");
                requested.add(end);
                org.json.JSONObject post=new org.json.JSONObject().put("id",end).put("timestamp",end)
                        .put("position",end).put("authorName","Qcumber100").put("content",
                                "【公告】合成 "+end+"\n正文\n公告编号：N"+end);
                String json=new org.json.JSONObject().put("result",true).put("totalPostNum",140)
                        .put("posts",new org.json.JSONArray().put(post)).toString();
                return new okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(failNext.getAndSet(false)?503:200).message("fixture")
                        .body(okhttp3.ResponseBody.create(okhttp3.MediaType.parse("application/json"),json)).build();
            }catch(org.json.JSONException invalid){throw new java.io.IOException(invalid);}
        }).build());
        try(var controller=Robolectric.buildActivity(HiwearAnnouncementListActivity.class).create()){
            Offline.capture=true; controller.start(); Offline.capture=false;
            controller.resume().visible();
            completeAnnouncementLoad();
            HiwearAnnouncementListActivity page=controller.get();
            android.widget.LinearLayout rows=page.findViewById(R.id.hiwear_announcement_attachment_actions);
            assertTrue(((TextView)rows.getChildAt(0)).getText().toString().contains("合成 140"));
            failNext.set(true); clickAnnouncementAction(rows,"更早公告");
            completeAnnouncementLoad();
            assertTrue("failed request leaves previous row",((TextView)rows.getChildAt(0)).getText().toString().contains("合成 140"));
            clickAnnouncementAction(rows,"更早公告");
            completeAnnouncementLoad();
            assertTrue("older batch shown",hasAnnouncementAction(rows,"未读 · 合成 80"));
            clickAnnouncementAction(rows,"较新一批");
            completeAnnouncementLoad();
            assertTrue("same latest batch restored",hasAnnouncementAction(rows,"未读 · 合成 140"));
            assertEquals(java.util.Arrays.asList(1,140,120,100,80,80,60,40,140,120,100),requested);
        }finally{
            Offline.capture=false;Offline.loads.clear();client.set(null,old);
        }
    }

    private static void completeAnnouncementLoad(){
        assertEquals(1,Offline.loads.size());
        Offline.loads.remove().run();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private static boolean hasAnnouncementAction(android.widget.LinearLayout rows,String label){
        for(int i=0;i<rows.getChildCount();i++){
            View child=rows.getChildAt(i);
            if(child instanceof TextView && ((TextView)child).getText().toString().startsWith(label))return true;
        }
        return false;
    }

    private static void clickAnnouncementAction(android.widget.LinearLayout rows,String label){
        for(int i=0;i<rows.getChildCount();i++){
            View child=rows.getChildAt(i);
            if(child instanceof TextView && ((TextView)child).getText().toString().startsWith(label)){
                Offline.capture=true;
                try{assertTrue(child.performClick());}finally{Offline.capture=false;}
                return;
            }
        }
        throw new AssertionError("missing history action: "+label);
    }

    @Test
    public void wheelVisibilityAndSwipeFollowActualMenu() throws Exception {
        java.lang.reflect.Field field = MenuActivity.class.getDeclaredField("wheelMenu");
        field.setAccessible(true);
        prefs.edit().putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, true).commit();
        for (boolean enabled : new boolean[]{true, false}) {
            for (boolean disabled : new boolean[]{true, false}) {
                prefs.edit().putBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, enabled)
                        .putBoolean(SharedPreferencesUtil.DISABLE_ANIMATION, disabled).commit();
                try (var controller = Robolectric.buildActivity(MenuActivity.class).setup()) {
                    MenuActivity menu = controller.get();
                    android.util.TypedValue swipe = new android.util.TypedValue();
                    assertTrue(menu.getTheme().resolveAttribute(android.R.attr.windowSwipeToDismiss, swipe, true));
                    assertEquals(!enabled, swipe.data != 0);
                    View wheel = (View) field.get(menu);
                    assertEquals(enabled, wheel != null);
                    if (enabled) {
                        if (!disabled) wheel.animate().cancel();
                        assertEquals(1f, wheel.getAlpha(), 0f);
                        assertEquals(1f, wheel.getScaleX(), 0f);
                        assertEquals(1f, wheel.getScaleY(), 0f);
                    }
                }
            }
        }
    }

    @Test
    public void roundPagesUseFullWidth() {
        pages(true, 0, 0);
    }

    @Test
    @Config(qualifiers = "w160dp-h160dp-round-mdpi")
    public void classicSmallWatch() {
        prefs.edit().putBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, false).commit();
        pages(true, 0, 0);
    }

    @Test
    public void manualMarginsAreExact() {
        pages(true, 5, 10);
    }

    @Test
    @Config(qualifiers = "w192dp-h192dp-notround-xhdpi")
    public void squareWatchKeepsLayout() {
        pages(false, 0, 0);
    }

    @Test
    @Config(qualifiers = "w160dp-h160dp-round-mdpi")
    public void largeTextAndThreeColumns() {
        float previousScale = RuntimeEnvironment.getFontScale();
        try {
            RuntimeEnvironment.setFontScale(1.3f);
            prefs.edit().putInt(SharedPreferencesUtil.MENU_GRID_COLUMNS, 3).commit();
            pages(true, 0, 0);
        } finally {
            RuntimeEnvironment.setFontScale(previousScale);
        }
    }

    @Test
    @Config(qualifiers = "w180dp-h180dp-notround-xhdpi")
    public void squareDownloadTitleAndActionsDoNotCompete() {
        prefs.edit().putBoolean(ScreenProfile.KEY_ROUND_ENABLED, false).commit();
        try (var controller = Robolectric.buildActivity(DownloadListActivity.class).setup()) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(200, java.util.concurrent.TimeUnit.MILLISECONDS);
            Activity page = controller.get();
            TextView title = page.findViewById(R.id.pageName);
            View actions = page.findViewById(R.id.download_actions);
            assertTrue(actions.getTop() >= title.getBottom());
            assertTrue(title.getLayout().getEllipsisCount(0) == 0);
            assertTrue(title.getWidth() > title.getCompoundPaddingLeft());
            assertTrue(actions.getBottom() <= page.findViewById(R.id.top).getHeight());
            assertTrue(page.findViewById(R.id.top).performClick());
            assertTrue(page.isFinishing());
        }
    }

    private void assertInside(View view) {
        Rect bounds = new Rect();
        assertTrue(view.getGlobalVisibleRect(bounds));
        assertEquals(view.getHeight(), bounds.height());
        assertEquals(view.getWidth(), bounds.width());
        int radius = view.getRootView().getWidth() / 2;
        float depth = RoundGeometry.maxCornerDepth(bounds, radius, radius, radius);
        assertTrue(view.getContext() + " " + view.getId() + " " + bounds + " r=" + radius,
                depth <= 1);
    }

    @Test
    @Config(qualifiers = "w480dp-h800dp-notround-mdpi")
    public void tallForcedRoundMenuStartsWithAnnouncementBadgeInsideArc() {
        prefs.edit().putString(ScreenProfile.KEY_MODE, "round")
                .putBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true)
                .putString(SharedPreferencesUtil.MENU_SORT, "announcement")
                .putBoolean(SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK, true)
                .putLong("hiwear_notice_success", System.currentTimeMillis())
                .putString("hiwear_notice_minor", ",fixture,").commit();
        try (var ctl = Robolectric.buildActivity(MenuActivity.class).setup()) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(150, java.util.concurrent.TimeUnit.MILLISECONDS);
            RecyclerView grid = ctl.get().findViewById(R.id.menu_grid);
            View cell = grid.getLayoutManager().findViewByPosition(1);
            assertEquals("公告", ((TextView)cell.findViewById(R.id.menu_label)).getText().toString());
            View badge = cell.findViewById(R.id.menu_badge);
            Rect bounds = new Rect();
            assertTrue(badge.getGlobalVisibleRect(bounds));
            assertEquals(badge.getHeight(), bounds.height());
            assertTrue(bounds.toString(), RoundGeometry.maxCornerDepth(bounds,240,400,238) <= 0);
        }
    }

    private void pages(boolean round, int h, int v) {
        prefs.edit().putInt("paddingH_percent", h).putInt("paddingV_percent", v).commit();
        for (Class<? extends Activity> type : java.util.List.of(MenuActivity.class, SettingMainActivity.class,
                FavoriteVideoListActivity.class, DownloadListActivity.class)) {
            Intent intent = new Intent(BiliTerminal.context, type).putExtra("name", "很长很长很长很长的收藏夹名称");
            try (var controller = Robolectric.buildActivity(type, intent).setup()) {
                Activity activity = controller.get();
                Shadows.shadowOf(Looper.getMainLooper()).idle();
                ScreenProfile.Profile profile = ScreenProfile.current(activity);
                assertEquals(type.getName(), round, profile.roundUi);
                View root = activity.findViewById(android.R.id.content);
                assertEquals(type.getName(), profile.widthPx * h / 100, root.getPaddingLeft());
                assertEquals(root.getPaddingLeft(), root.getPaddingRight());
                assertEquals(type.getName(), profile.heightPx * v / 100, root.getPaddingTop());
                assertEquals(root.getPaddingTop(), root.getPaddingBottom());
                int id = type == MenuActivity.class
                        ? (prefs.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true) ? R.id.menu_grid : R.id.menu_scroll)
                        : type == SettingMainActivity.class ? R.id.scrollView : R.id.recyclerView;
                View list = activity.findViewById(id);
                assertTrue(type.getName(), list.isShown());
                assertEquals(type.getName(), root.getWidth() - 2 * root.getPaddingLeft(), list.getWidth());
                if (round && v == 0) {
                    Shadows.shadowOf(Looper.getMainLooper()).idleFor(100, java.util.concurrent.TimeUnit.MILLISECONDS);
                    assertTrue(type.getName(), list.getPaddingBottom() > 0);
                    assertInside(activity.findViewById(R.id.pageName));
                    if (type == FavoriteVideoListActivity.class) {
                        TextView title = activity.findViewById(R.id.pageName);
                        int available = title.getWidth() - title.getCompoundPaddingLeft() - title.getCompoundPaddingRight();
                        assertTrue("收藏夹至少保留两个字和省略号", available >= title.getPaint().measureText("很长…"));
                    } else if (type == DownloadListActivity.class) {
                        assertInside(activity.findViewById(R.id.download_search));
                        assertInside(activity.findViewById(R.id.btn_batch));
                    } else if (type == SettingMainActivity.class) {
                        // 设置搜索有意保留整行卡片触区；卡片背景可触及圆边，
                        // 但文字必须完整在圆内，且下方继续验证卡片能启动搜索。
                        android.view.ViewGroup card = activity.findViewById(R.id.searchSetting);
                        assertTrue(card.isShown());
                        assertInside(card.getChildAt(0));
                    } else if (id == R.id.menu_scroll) {
                        list.scrollTo(0, 10000);
                        android.view.ViewGroup column = activity.findViewById(R.id.menu_layout);
                        assertInside(column.getChildAt(column.getChildCount() - 1));
                    } else if (id == R.id.menu_grid) {
                        RecyclerView grid = (RecyclerView) list;
                        grid.scrollBy(0, 10000);
                        View last = grid.getLayoutManager().findViewByPosition(grid.getAdapter().getItemCount() - 1);
                        assertInside(last.findViewById(R.id.menu_label));
                        assertInside(last.findViewById(R.id.menu_icon));
                    }
                }
                if (type == SettingMainActivity.class) assertTrue(activity.findViewById(R.id.searchSetting).performClick());
                if (type == DownloadListActivity.class) assertTrue(activity.findViewById(R.id.download_search).performClick());
            }
        }
    }

    @Test
    public void setupAndSettingsSwitchAndRestore() {
        for (Class<? extends Activity> type : java.util.List.of(SetupUIActivity.class, SettingUIActivity.class)) {
            prefs.edit().remove("paddingH_percent").remove("paddingV_percent")
                    .remove("other_paddingH_percent").remove("other_paddingV_percent")
                    .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, false).commit();
            try (var controller = Robolectric.buildActivity(type).setup()) {
                Activity activity = controller.get();
                Shadows.shadowOf(Looper.getMainLooper()).idle();
                TextView horizontal = activity.findViewById(R.id.ui_padding_horizontal);
                TextView vertical = activity.findViewById(R.id.ui_padding_vertical);
                View toggle = activity.findViewById(R.id.switch_round);
                horizontal.setText("7");
                vertical.setText("9");
                toggle.performClick();
                assertEquals("0", horizontal.getText().toString());
                assertEquals("0", vertical.getText().toString());
                horizontal.setText("5");
                vertical.setText("15");
                toggle.performClick();
                assertEquals("7", horizontal.getText().toString());
                assertEquals("9", vertical.getText().toString());
                toggle.performClick();
                assertEquals("5", horizontal.getText().toString());
                assertEquals("15", vertical.getText().toString());
                activity.findViewById(type == SetupUIActivity.class ? R.id.reset : R.id.restore_ui_padding).performClick();
                assertEquals("0", horizontal.getText().toString());
                assertEquals("0", vertical.getText().toString());
            }
        }
    }

    @Test
    @Config(qualifiers = "w192dp-h320dp-round-xhdpi")
    public void qookiePageInsetStaysStableDuringCrownScrollAndLoadTip() {
        prefs.edit()
                .putBoolean(SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE, true)
                .putInt(SharedPreferencesUtil.SCREEN_CENTER_GAP_DP, 40)
                .putBoolean(SharedPreferencesUtil.PAGE_ECHO_TIPS, false).commit();
        try (var controller = Robolectric.buildActivity(SettingQookiePageActivity.class).setup()) {
            SettingQookiePageActivity page = controller.get();
            View decor = page.getWindow().getDecorView();
            lay(decor, 384, 640);
            RecyclerView list = page.findViewById(R.id.recyclerView);
            int top = list.getPaddingTop();
            int bottom = list.getPaddingBottom();
            assertEquals(80, top);
            assertEquals(80, bottom);
            for (int i = 0; i < 6; i++) {
                MotionEvent event = crown(i % 2 == 0 ? -1f : 1f);
                page.dispatchGenericMotionEvent(event);
                event.recycle();
                Shadows.shadowOf(Looper.getMainLooper()).idle();
                assertEquals("表冠滚动中顶部内缩应保持", top, list.getPaddingTop());
                assertEquals("表冠滚动中底部内缩应保持", bottom, list.getPaddingBottom());
                assertTrue(!list.getClipToPadding());
            }
            // 滚到底后末尾内缩空白应完整可见；模拟底部加载提示条出现使列表变矮，
            // 内缩距离与底部留白都不能被裁掉一截。
            list.scrollBy(0, 100000);
            lay(decor, 384, 640);
            View last = list.getChildAt(list.getChildCount() - 1);
            assertEquals("滚到底应露出完整底部内缩", list.getHeight() - bottom, last.getBottom());
            page.findViewById(R.id.loadMoreTip).setVisibility(View.VISIBLE);
            lay(decor, 384, 640);
            assertEquals(top, list.getPaddingTop());
            assertEquals(bottom, list.getPaddingBottom());
            View lastAfterTip = list.getChildAt(list.getChildCount() - 1);
            assertEquals("加载提示条出现后底部内缩不能只露一截",
                    list.getHeight() - bottom, lastAfterTip.getBottom());
            assertTrue(!list.canScrollVertically(1));
            page.findViewById(R.id.loadMoreTip).setVisibility(View.GONE);
            lay(decor, 384, 640);
            assertEquals(top, list.getPaddingTop());
            assertEquals(bottom, list.getPaddingBottom());
        }
    }

    private static MotionEvent crown(float axis) {
        MotionEvent.PointerProperties props = new MotionEvent.PointerProperties();
        props.id = 0;
        props.toolType = MotionEvent.TOOL_TYPE_UNKNOWN;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.setAxisValue(MotionEvent.AXIS_SCROLL, axis);
        long now = android.os.SystemClock.uptimeMillis();
        return MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{props}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_ROTARY_ENCODER, 0);
    }

    private static void lay(View decor, int width, int height) {
        decor.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, width, height);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }
}
