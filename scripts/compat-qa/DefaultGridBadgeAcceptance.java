package com.RobinNotBad.BiliClient.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;

import androidx.recyclerview.widget.RecyclerView;
import android.view.View;
import com.RobinNotBad.BiliClient.R;
import java.util.Map;

import static org.junit.Assert.assertEquals;

import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class DefaultGridBadgeAcceptance {

    @Test
    public void sameCountAndDndUpdateOpenGrid() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);

        Map<String, ?> saved = prefs.getAll();
        String[] keys = {SharedPreferencesUtil.mid, SharedPreferencesUtil.MENU_SORT, SharedPreferencesUtil.NEW_UI_DESIGN,
                SharedPreferencesUtil.last_version, SharedPreferencesUtil.UPDATE_LOG_SEEN_CODE,
                SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, SharedPreferencesUtil.MESSAGE_UPDATE_NUM,
                SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE, SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE,
                SharedPreferencesUtil.MENU_PRIVATE_DND, SharedPreferencesUtil.UPDATE_CHECK_ON_START,
                "menu_unread_account", "menu_unread_feed"};

        // 仅在空白、隔离的模拟器使用合成账号编号。启动时关闭轮询，再模拟迟到的计数。
        assertEquals(0L, prefs.getLong(SharedPreferencesUtil.mid, 0L));
        try {
            assertTrue(prefs.edit().putLong(SharedPreferencesUtil.mid, 1L)
                    .remove(SharedPreferencesUtil.NEW_UI_DESIGN)
                    .putString(SharedPreferencesUtil.MENU_SORT, "message;dynamic")
                    .putString(SharedPreferencesUtil.last_version, BuildConfig.VERSION_NAME)
                    .putInt(SharedPreferencesUtil.UPDATE_LOG_SEEN_CODE, BuildConfig.VERSION_CODE)
                    .putInt(SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, 0)
                    .putInt(SharedPreferencesUtil.MESSAGE_UPDATE_NUM, 0)
                    .putBoolean(SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE, false)
                    .putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, false)
                    .putBoolean(SharedPreferencesUtil.MENU_PRIVATE_DND, false)
                    .putBoolean(SharedPreferencesUtil.UPDATE_CHECK_ON_START, false)
                    .remove("menu_unread_account").remove("menu_unread_feed").commit());

            try (ActivityScenario<MenuActivity> menu = ActivityScenario.launch(MenuActivity.class)) {
                expectBadge(menu, "消息", null);
                assertTrue(prefs.edit().putInt(SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, 7)
                        .putInt(SharedPreferencesUtil.MESSAGE_UPDATE_NUM, 3)
                        .putLong("menu_unread_account", 2L)
                        .putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, true).commit());
                expectBadge(menu, "消息", null);
                expectBadge(menu, "动态", "7");

                // 总数仍是 3，SharedPreferences 不会为同值写入触发计数回调。
                assertTrue(prefs.edit().putLong("menu_unread_account", 1L).commit());
                expectBadge(menu, "消息", "3");
                assertTrue(prefs.edit().putBoolean(SharedPreferencesUtil.MENU_PRIVATE_DND, true)
                        .putInt("menu_unread_feed", 1).commit());
                expectBadge(menu, "消息", "1");
                assertTrue(prefs.edit().putInt("menu_unread_feed", 2).commit());
                expectBadge(menu, "消息", "2");
                assertTrue(prefs.edit().putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, false).commit());
                expectBadge(menu, "消息", null);
                assertTrue(prefs.edit().putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, true)
                        .putBoolean(SharedPreferencesUtil.MENU_PRIVATE_DND, false).commit());
                expectBadge(menu, "消息", "3");
                assertTrue(prefs.edit().putLong(SharedPreferencesUtil.mid, 2L).commit());
                expectBadge(menu, "消息", null);
                assertTrue(prefs.edit().putLong("menu_unread_account", 2L).commit());
                expectBadge(menu, "消息", "3");
                assertTrue(prefs.edit().remove(SharedPreferencesUtil.mid).commit());
                expectBadge(menu, "消息", null);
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

    private static void expectBadge(ActivityScenario<MenuActivity> menu, String label, String expected) {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        // An idle message queue does not imply RecyclerView has consumed notifyItemChanged.
        // Wait only for outstanding layout/binding work, never poll until a desired value appears.
        boolean[] pending = {true};
        long start = android.os.SystemClock.uptimeMillis();
        while (pending[0] && android.os.SystemClock.uptimeMillis() - start < 2000) {
            menu.onActivity(a -> {
                RecyclerView grid = a.findViewById(R.id.menu_grid);
                pending[0] = grid.hasPendingAdapterUpdates() || grid.isLayoutRequested();
                if (pending[0]) android.util.Log.i("WearProbe", "grid rebind pending " + label);
            });
            if (pending[0]) android.os.SystemClock.sleep(16);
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
                assertTrue(badge.isShown() && badge.getGlobalVisibleRect(new android.graphics.Rect()));
                assertEquals(expected, badge.getText().toString());
            }
            android.util.Log.i("WearProbe", "grid " + label + " expected=" + expected + " verified");
        });
    }
}
