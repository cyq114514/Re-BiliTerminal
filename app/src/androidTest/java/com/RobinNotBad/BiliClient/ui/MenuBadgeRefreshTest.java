package com.RobinNotBad.BiliClient.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * 启动请求尚未返回就打开主菜单时，未读数在请求返回后必须即时补到菜单上。
 *
 * <p>回归 2026-11-21 反馈：刚进应用点标题栏开菜单，动态/消息红点一直不出现。
 * 这里用「先开菜单，再改 SharedPreferences」模拟后台请求迟到，检查旧版按钮及默认网格的真实徽章。
 */
@RunWith(AndroidJUnit4.class)
public class MenuBadgeRefreshTest {

    @Test
    public void lateUnreadCountsUpdateOpenMenu() throws Exception {
        verifyOpenMenu(false);
    }

    static void verifyOpenMenu(boolean grid) throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);

        Map<String, ?> saved = prefs.getAll();
        String[] keys = {SharedPreferencesUtil.mid, SharedPreferencesUtil.NEW_UI_DESIGN,
                SharedPreferencesUtil.MENU_SORT, SharedPreferencesUtil.QOOKIE_MENU_ENABLE,
                SharedPreferencesUtil.last_version, SharedPreferencesUtil.UPDATE_LOG_SEEN_CODE,
                SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, SharedPreferencesUtil.MESSAGE_UPDATE_NUM,
                SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE, SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE,
                SharedPreferencesUtil.MENU_PRIVATE_DND, SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK, SharedPreferencesUtil.UPDATE_CHECK_ON_START,
                "menu_unread_account", "menu_unread_feed", "menu_unread_direct"};

        // 仅在空白、隔离的模拟器使用合成账号编号。启动时关闭轮询，再模拟迟到的计数。
        assertEquals(0L, prefs.getLong(SharedPreferencesUtil.mid, 0L));
        try {
            SharedPreferences.Editor setup = prefs.edit();
            // This exercises the product default grid, not a forced new-UI true override.
            // Put the two real cells in the first row so watch size does not choose the target.
            if (grid) setup.remove(SharedPreferencesUtil.NEW_UI_DESIGN)
                    .putString(SharedPreferencesUtil.MENU_SORT, "message;dynamic");
            else setup.putBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, false);
            assertTrue(setup.putLong(SharedPreferencesUtil.mid, 1L)
                    .putBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, false)
                    .putString(SharedPreferencesUtil.last_version, BuildConfig.VERSION_NAME)
                    .putInt(SharedPreferencesUtil.UPDATE_LOG_SEEN_CODE, BuildConfig.VERSION_CODE)
                    .putInt(SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, 0)
                    .putInt(SharedPreferencesUtil.MESSAGE_UPDATE_NUM, 0)
                    .putBoolean(SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE, false)
                    .putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, false)
                    .putBoolean(SharedPreferencesUtil.MENU_PRIVATE_DND, false)
                    .putBoolean(SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK, false).putBoolean(SharedPreferencesUtil.UPDATE_CHECK_ON_START, false)
                    .remove("menu_unread_account").remove("menu_unread_feed").commit());

            try (ActivityScenario<MenuActivity> menu = ActivityScenario.launch(MenuActivity.class)) {
                expectMessage(menu, grid, 0);
                assertTrue(prefs.edit().putInt(SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, 7)
                        .putInt(SharedPreferencesUtil.MESSAGE_UPDATE_NUM, 3)
                        .putLong("menu_unread_account", 2L)
                        .putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, true).commit());
                expectMessage(menu, grid, 0);
                if (grid) expectGridBadge(menu, "动态", "7");
                else menu.onActivity(a -> assertTrue(buttonText(a, "dynamicButton").contains("(7)")));

                // 总数仍是 3，SharedPreferences 不会为同值写入触发计数回调。
                assertTrue(prefs.edit().putLong("menu_unread_account", 1L).commit());
                expectMessage(menu, grid, 3);
                assertTrue(prefs.edit().putBoolean(SharedPreferencesUtil.MENU_PRIVATE_DND, true)
                        .putInt("menu_unread_feed", 1).commit());
                expectMessage(menu, grid, 1);
                assertTrue(prefs.edit().putInt("menu_unread_feed", 2).commit());
                expectMessage(menu, grid, 2);
                assertTrue(prefs.edit().putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, false).commit());
                expectMessage(menu, grid, 0);
                assertTrue(prefs.edit().putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, true)
                        .putBoolean(SharedPreferencesUtil.MENU_PRIVATE_DND, false).commit());
                expectMessage(menu, grid, 3);
                assertTrue(prefs.edit().putLong(SharedPreferencesUtil.mid, 2L).commit());
                expectMessage(menu, grid, 0);
                assertTrue(prefs.edit().putLong("menu_unread_account", 2L).commit());
                expectMessage(menu, grid, 3);
                assertTrue(prefs.edit().remove(SharedPreferencesUtil.mid).commit());
                expectMessage(menu, grid, 0);
            }
        } finally {
            SharedPreferences.Editor restore = prefs.edit();
            for (String key : keys) {
                Object v = saved.get(key);
                if (v == null) restore.remove(key);
                else if (v instanceof Boolean) restore.putBoolean(key, (Boolean) v);
                else if (v instanceof Long) restore.putLong(key, (Long) v);
                else if (v instanceof Integer) restore.putInt(key, (Integer) v);
                else if (v instanceof String) restore.putString(key, (String) v);
                else throw new AssertionError("Unexpected preference type for " + key);
            }
            assertTrue(restore.commit());
        }
    }

    private static void expectMessage(ActivityScenario<MenuActivity> menu, boolean grid, int count) {
        if (grid) {
            expectGridBadge(menu, "消息", count == 0 ? null : Integer.toString(count));
            return;
        }
        String expected = count == 0 ? "消息" : "消息 ● " + count;
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        menu.onActivity(a -> assertEquals(expected, buttonText(a, "messageButton")));
    }

    private static void expectGridBadge(ActivityScenario<MenuActivity> menu, String label, String expected) {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        // An idle message queue does not imply RecyclerView has consumed notifyItemChanged.
        // Wait only for outstanding layout/binding work, never poll until a desired value appears.
        boolean[] pending = {true};
        long start = SystemClock.uptimeMillis();
        while (pending[0] && SystemClock.uptimeMillis() - start < 2000) {
            menu.onActivity(a -> {
                RecyclerView grid = a.findViewById(R.id.menu_grid);
                pending[0] = grid.hasPendingAdapterUpdates() || grid.isLayoutRequested();
            });
            if (pending[0]) SystemClock.sleep(16);
        }
        assertTrue("grid layout never settled", !pending[0]);
        menu.onActivity(a -> {
            RecyclerView grid = a.findViewById(R.id.menu_grid);
            assertTrue("grid hidden", grid.isShown());
            RecyclerView.ViewHolder holder = grid.findViewHolderForAdapterPosition("消息".equals(label) ? 0 : 1);
            assertTrue("grid item missing", holder != null);
            TextView title = holder.itemView.findViewById(R.id.menu_label);
            TextView badge = holder.itemView.findViewById(R.id.menu_badge);
            assertEquals(label, title.getText().toString());
            assertEquals(expected == null ? View.GONE : View.VISIBLE, badge.getVisibility());
            if (expected != null) {
                assertTrue(badge.isShown() && badge.getGlobalVisibleRect(new Rect()));
                assertEquals(expected, badge.getText().toString());
            }
        });
    }

    private static String buttonText(MenuActivity activity, String fieldName) {
        try {
            Field field = MenuActivity.class.getDeclaredField(fieldName);
            field.setAccessible(true);
            Object value = field.get(activity);
            assertTrue(fieldName, value instanceof TextView);
            return ((TextView) value).getText().toString();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
