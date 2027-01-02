package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.RoundPagesTest;
import com.RobinNotBad.BiliClient.util.AppBuvid;
import com.RobinNotBad.BiliClient.util.NetworkPlaybackQuality;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.SettingsBackupUtil;
import com.RobinNotBad.BiliClient.util.RotaryScrollHelper;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class, qualifiers = "w240dp-h240dp-notround-mdpi",
        shadows = RoundPagesTest.Offline.class)
public class SettingsNavigationTest {
    private Context previous;
    private SharedPreferences previousPrefs;
    private SharedPreferences prefs;
    private boolean forceDpi;

    @Before
    public void prepare() {
        previous = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        forceDpi = BiliTerminal.DPI_FORCE_CHANGE;
        BiliTerminal.context = ApplicationProvider.getApplicationContext();
        prefs = BiliTerminal.context.getSharedPreferences("settings_navigation", Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences = prefs;
        prefs.edit().clear().putBoolean("setup", true).putBoolean("crash_report_enabled_v2", false)
                .putString("last_version", BuildConfig.VERSION_NAME)
                .putBoolean(SharedPreferencesUtil.ASYNC_INFLATE_ENABLE, false).commit();
    }

    @After
    public void restore() {
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previous;
        BiliTerminal.DPI_FORCE_CHANGE = forceDpi;
    }

    @Test
    public void homeKeepsAccountPrivateAndOffersDirectGroups() {
        try (var controller = Robolectric.buildActivity(SettingMainActivity.class).setup()) {
            SettingMainActivity home = controller.get();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(View.GONE, home.findViewById(R.id.login_cookie).getVisibility());
            assertEquals(View.GONE, home.findViewById(R.id.test).getVisibility());
            for (SettingsNavigation.Page page : SettingsNavigation.PAGES) {
                if (page.card == 0) continue;
                View card = home.findViewById(page.card);
                assertNotNull(page.title, card);
                assertEquals(page.title, ((TextView) card.findViewById(R.id.setting_open_name)).getText().toString());
                assertTrue(page.title, card.performClick());
                Intent destination = Shadows.shadowOf(home).getNextStartedActivity();
                assertEquals(page.title, page.target.getName(), destination.getComponent().getClassName());
            }
            assertTrue(home.findViewById(R.id.audioSetting).performClick());
            Intent audio = Shadows.shadowOf(home).getNextStartedActivity();
            assertEquals(SettingTerminalPlayerActivity.class.getName(), audio.getComponent().getClassName());
            assertEquals("音量与音频", audio.getStringExtra("settings_group"));
            assertTrue(home.findViewById(R.id.networkSetting).performClick());
            Intent network = Shadows.shadowOf(home).getNextStartedActivity();
            assertEquals(SettingLaboratoryActivity.class.getName(), network.getComponent().getClassName());
            assertEquals("网络请求", network.getStringExtra("settings_group"));
        }
    }

    /** Follow the real dialog rows by label. Compact mode may insert a scrollable title/cancel. */
    private void pickHomeAction(String label) {
        View action = homeAction(label);
        assertNotNull("Action not reachable: " + label, action);
        assertTrue(label, action.performClick());
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private View homeAction(String label) {
        Dialog dialog = ShadowDialog.getLatestDialog();
        assertTrue("shown: " + label, dialog.isShowing());
        RecyclerView list = dialog.findViewById(R.id.dialog_list);
        LinearLayoutManager manager = (LinearLayoutManager) list.getLayoutManager();
        int width = View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY);
        int height = View.MeasureSpec.makeMeasureSpec(130, View.MeasureSpec.EXACTLY);
        for (int pos = 0; pos < list.getAdapter().getItemCount(); pos++) {
            manager.scrollToPositionWithOffset(pos, 0);
            list.measure(width, height);
            list.layout(0, 0, 200, 130);
            RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(pos);
            assertNotNull("All editor rows must be examined, including when checking absence: " + pos, holder);
            TextView title = holder.itemView.findViewById(R.id.choice_text);
            if (title != null && label.contentEquals(title.getText())) {
                return holder.itemView;
            }
        }
        return null;
    }

    @Test public void customHomeMovesOriginalRouteAndPreservesGatesThenRestoresWithoutWritesOnCancel() {
        String key = SharedPreferencesUtil.SETTINGS_HOME_LAYOUT;
        try (var controller = Robolectric.buildActivity(SettingMainActivity.class).setup()) {
            SettingMainActivity home = controller.get();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            LinearLayout rows = home.findViewById(R.id.settingsHomeRows);
            View editor = home.findViewById(R.id.editSettingsHome);
            View audio = home.findViewById(R.id.audioSetting);
            int oldPosition = rows.indexOfChild(audio);
            int count = rows.getChildCount();
            editor.performClick();
            pickHomeAction("播放与音频");
            pickHomeAction("分类下移");
            ShadowDialog.getLatestDialog().cancel();
            assertFalse(prefs.contains(key));
            assertEquals(oldPosition, rows.indexOfChild(audio));

            editor.performClick();
            pickHomeAction("播放与音频");
            pickHomeAction("音量与音频");
            pickHomeAction("移动到其他分类");
            pickHomeAction("外观与交互");
            pickHomeAction("保存排列");
            assertTrue(prefs.contains(key));
            assertEquals(count, rows.getChildCount());
            assertEquals(rows.indexOfChild(home.findViewById(R.id.homeGroupAccount)) - 1, rows.indexOfChild(audio));
            assertEquals(View.GONE, home.findViewById(R.id.login_cookie).getVisibility());
            assertEquals(View.GONE, home.findViewById(R.id.test).getVisibility());
            assertTrue(audio.performClick());
            Intent route = Shadows.shadowOf(home).getNextStartedActivity();
            assertEquals(SettingTerminalPlayerActivity.class.getName(), route.getComponent().getClassName());
            assertEquals("音量与音频", route.getStringExtra("settings_group"));
        }

        try (var again = Robolectric.buildActivity(SettingMainActivity.class).setup()) {
            SettingMainActivity home = again.get();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            LinearLayout rows = home.findViewById(R.id.settingsHomeRows);
            View editor = rows.findViewById(R.id.editSettingsHome);
            View audio = rows.findViewById(R.id.audioSetting);
            int custom = rows.indexOfChild(audio);
            assertEquals(rows.indexOfChild(home.findViewById(R.id.homeGroupAccount)) - 1, custom);
            editor.performClick();
            pickHomeAction("恢复默认排列");
            ShadowDialog.getLatestDialog().cancel();
            assertEquals(custom, rows.indexOfChild(audio));
            assertTrue(prefs.contains(key));
            editor.performClick();
            pickHomeAction("恢复默认排列");
            pickHomeAction("保存排列");
            assertFalse(prefs.contains(key));
            assertEquals(rows.indexOfChild(home.findViewById(R.id.homeGroupAppearance)) - 1, rows.indexOfChild(audio));
            assertEquals(0, rows.indexOfChild(home.findViewById(R.id.searchSetting)));
            assertEquals(rows.getChildCount() - 1, rows.indexOfChild(editor));
        }
    }

    /** Capture the real, already-bound AdaptiveDialog choice callback, not a fresh
     * adapter lookup after detach. The holder position may become NO_POSITION
     * after close; a previously admitted callback must still be denied by the owner.
     */
    private Runnable captureHomeChoice(String label) throws Exception {
        Dialog owner = ShadowDialog.getLatestDialog();
        RecyclerView list = owner.findViewById(R.id.dialog_list);
        View row = homeAction(label);
        assertNotNull(row);
        RecyclerView.Adapter<?> adapter = list.getAdapter();
        assertNotNull(adapter);
        RecyclerView.ViewHolder holder = list.getChildViewHolder(row);
        int position = holder.getAdapterPosition();
        assertTrue("actual bound row before closure", position != RecyclerView.NO_POSITION);
        java.lang.reflect.Method header = adapter.getClass().getDeclaredMethod("headerCount");
        header.setAccessible(true);
        int index = position - (Integer) header.invoke(adapter);
        java.lang.reflect.Field items = adapter.getClass().getDeclaredField("items");
        items.setAccessible(true);
        String[] labels = (String[]) items.get(adapter);
        assertTrue(index >= 0 && index < labels.length);
        assertEquals(label, labels[index]);
        java.lang.reflect.Field field = adapter.getClass().getDeclaredField("pick");
        field.setAccessible(true);
        Object admittedChoice = field.get(adapter);
        assertNotNull(admittedChoice);
        java.lang.reflect.Method dispatch = field.getType().getDeclaredMethod("onPick", int.class, adapter.getClass());
        dispatch.setAccessible(true);
        return () -> {
            try {
                // Exact production boundary after a valid row delivers its position:
                // AdapterPick -> current ChoiceAdapter selection -> itemPickListener.
                dispatch.invoke(admittedChoice, index, adapter);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("Could not deliver the retained actual choice callback", e);
            }
        };
    }

    @Test public void closedOrSupersededHomeDraftCannotDispatchSavedRow() throws Exception {
        String key = SharedPreferencesUtil.SETTINGS_HOME_LAYOUT;
        try (var controller = Robolectric.buildActivity(SettingMainActivity.class).setup()) {
            SettingMainActivity home = controller.get();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            View editor = home.findViewById(R.id.editSettingsHome);
            for (int close = 0; close < 3; close++) {
                editor.performClick();
                pickHomeAction("播放与音频");
                pickHomeAction("分类下移");
                Runnable admitted = captureHomeChoice("保存排列");
                Dialog closed = ShadowDialog.getLatestDialog();
                if (close == 0) closed.cancel();
                else if (close == 1) closed.onBackPressed();
                else closed.dismiss();
                assertFalse(closed.isShowing());
                // Same turn, before a posted dismiss listener can invalidate the draft.
                admitted.run();
                assertFalse("Cancelled or closed draft cannot write", prefs.contains(key));
                Shadows.shadowOf(Looper.getMainLooper()).idle();
            }

            editor.performClick();
            pickHomeAction("播放与音频");
            pickHomeAction("分类下移");
            Runnable backgroundedSave = captureHomeChoice("保存排列");
            Dialog backgrounded = ShadowDialog.getLatestDialog();
            controller.pause();
            assertFalse(backgrounded.isShowing());
            backgroundedSave.run();
            assertFalse("Paused owner's draft cannot write", prefs.contains(key));
            controller.resume();
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            editor.performClick();
            Dialog first = ShadowDialog.getLatestDialog();
            Runnable previousChoice = captureHomeChoice("播放与音频");
            pickHomeAction("播放与音频"); // actual current RecyclerView row, unchanged
            Dialog next = ShadowDialog.getLatestDialog();
            assertTrue(next != first && next.isShowing());
            previousChoice.run();
            assertTrue("A duplicate callback must not replace the current menu",
                    ShadowDialog.getLatestDialog() == next && next.isShowing());
            pickHomeAction("分类下移");
            pickHomeAction("保存排列");
            assertTrue("An explicit current Save must still persist", prefs.contains(key));
        }
    }

    @Test public void importedHiddenCardsKeepAccessConditionsAndBecomeEditableWhenAuthorized() {
        String key = SharedPreferencesUtil.SETTINGS_HOME_LAYOUT;
        String layout = "v1;homeGroupAppearance:test,login_cookie,account_switch,uiSetting";
        prefs.edit().putLong("mid", 0L).putBoolean("developer", false)
                .putBoolean("player_dash_manual_v2", true).putFloat("player_volume_gain", 0.75f)
                .putBoolean("cover_play_enable", true).commit();
        assertEquals(1, SettingsBackupUtil.importFromJson("{\"settings_home_layout_v1\":\"" + layout + "\"}"));
        try (var controller = Robolectric.buildActivity(SettingMainActivity.class).setup()) {
            SettingMainActivity home = controller.get();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            LinearLayout rows = home.findViewById(R.id.settingsHomeRows);
            int group = rows.indexOfChild(home.findViewById(R.id.homeGroupAppearance));
            assertEquals(group + 1, rows.indexOfChild(home.findViewById(R.id.test)));
            assertEquals(group + 2, rows.indexOfChild(home.findViewById(R.id.login_cookie)));
            assertEquals(group + 3, rows.indexOfChild(home.findViewById(R.id.account_switch)));
            for (int id : new int[]{R.id.test, R.id.login_cookie, R.id.account_switch}) {
                View hidden = home.findViewById(id);
                assertEquals(View.GONE, hidden.getVisibility());
                hidden.performClick(); // Even a synthetic stale click cannot open a restricted route.
                assertNull(Shadows.shadowOf(home).getNextStartedActivity());
            }
            assertEquals(View.VISIBLE, home.findViewById(R.id.login).getVisibility());
            home.findViewById(R.id.editSettingsHome).performClick();
            pickHomeAction("外观与交互");
            for (String label : new String[]{"功能测试", "查看登录信息", "账号切换"}) {
                assertNull("unauthorized editor row " + label, homeAction(label));
            }
            ShadowDialog.getLatestDialog().cancel();

            // Synthetic prefs only; no network, cookie, actual account or target activity is opened.
            controller.pause();
            prefs.edit().putLong("mid", 991L).putBoolean("developer", true).commit();
            controller.resume();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            for (int id : new int[]{R.id.test, R.id.login_cookie, R.id.account_switch}) {
                assertEquals(View.VISIBLE, home.findViewById(id).getVisibility());
            }
            assertEquals(View.GONE, home.findViewById(R.id.login).getVisibility());
            home.findViewById(R.id.editSettingsHome).performClick();
            pickHomeAction("外观与交互");
            assertNotNull(homeAction("查看登录信息"));
            assertNotNull(homeAction("账号切换"));
            pickHomeAction("功能测试");
            pickHomeAction("移动到其他分类");
            pickHomeAction("网络与诊断");
            pickHomeAction("保存排列");
            assertEquals(rows.indexOfChild(home.findViewById(R.id.homeGroupPlayback)) - 1,
                    rows.indexOfChild(home.findViewById(R.id.prefSetting)));
            int network = rows.indexOfChild(home.findViewById(R.id.homeGroupNetwork));
            assertEquals(network + 3, rows.indexOfChild(home.findViewById(R.id.test)));
            assertTrue(prefs.contains(key));
            home.findViewById(R.id.editSettingsHome).performClick();
            pickHomeAction("恢复默认排列");
            pickHomeAction("保存排列");
            assertFalse(prefs.contains(key));
            assertEquals(991L, prefs.getLong("mid", 0));
            assertTrue(prefs.getBoolean("developer", false));
            assertTrue(prefs.getBoolean("player_dash_manual_v2", false));
            assertEquals(0.75f, prefs.getFloat("player_volume_gain", 0f), 0f);
            assertTrue(prefs.getBoolean("cover_play_enable", false));
            assertEquals(View.VISIBLE, home.findViewById(R.id.test).getVisibility());
            assertEquals(View.VISIBLE, home.findViewById(R.id.account_switch).getVisibility());
            assertEquals(View.GONE, home.findViewById(R.id.login).getVisibility());
        }
    }

    @Test public void settingsSearchOpensEditorOnlyOnceAfterHomeOwnsFocus() {
        Intent route;
        try (var search = Robolectric.buildActivity(SettingSearchActivity.class).setup()) {
            route = clickResult(search.get(), SettingsHomeLayoutEditor.TITLE);
            assertEquals(SettingMainActivity.class.getName(), route.getComponent().getClassName());
            assertTrue(route.getBooleanExtra(SettingsHomeLayoutEditor.OPEN_EDITOR, false));
        }
        try (var home = Robolectric.buildActivity(SettingMainActivity.class, route).setup()) {
            home.windowFocusChanged(true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Dialog opened = ShadowDialog.getLatestDialog();
            assertNotNull(opened);
            assertTrue(opened.isShowing());
            assertNotNull(opened.findViewById(R.id.dialog_list));
            opened.cancel();
            home.windowFocusChanged(false);
            home.windowFocusChanged(true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertFalse(opened.isShowing());
            // No second modal was created when focus returned after cancellation.
            assertTrue(opened == ShadowDialog.getLatestDialog());
            assertFalse(prefs.contains(SharedPreferencesUtil.SETTINGS_HOME_LAYOUT));
        }
    }

    private Intent clickResult(SettingSearchActivity page, String title) {
        ((EditText) page.findViewById(R.id.searchInput)).setText(title);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        RecyclerView results = page.findViewById(R.id.recyclerView);
        assertEquals("应仅有一个结果 " + title, 1, results.getAdapter().getItemCount());
        RecyclerView.ViewHolder row = results.findViewHolderForAdapterPosition(0);
        assertNotNull("结果必须可见 " + title, row);
        assertEquals(title, ((TextView) row.itemView.findViewById(R.id.resultTitle)).getText().toString());
        assertTrue(row.itemView.performClick());
        return Shadows.shadowOf(page).getNextStartedActivity();
    }

    @Test
    public void searchIsReadOnlyAndPreservesDestinationArguments() {
        try (var controller = Robolectric.buildActivity(SettingSearchActivity.class).setup()) {
            SettingSearchActivity search = controller.get();
            Intent dash = clickResult(search, "启用 DASH 播放");
            assertEquals(SettingTerminalPlayerActivity.class.getName(), dash.getComponent().getClassName());
            assertEquals("解码与渲染", dash.getStringExtra("settings_group"));
            assertEquals("启用 DASH 播放", dash.getStringExtra(SettingSearchActivity.EXTRA_SCROLL_TITLE));
            Intent wifi = clickResult(search, "Wi-Fi 清晰度");
            assertEquals(SettingQualityActivity.class.getName(), wifi.getComponent().getClassName());
            assertEquals(NetworkPlaybackQuality.WIFI, wifi.getStringExtra(NetworkPlaybackQuality.EXTRA_KEY));
            Intent rotary = clickResult(search, "表冠灵敏度");
            assertEquals(R.id.rotary_sensitivity_container, rotary.getIntExtra(SettingUIActivity.EXTRA_ANCHOR, 0));
            Intent device = clickResult(search, "推荐请求设备标识");
            assertEquals(RecommendSearchSettingsActivity.class.getName(), device.getComponent().getClassName());
            assertFalse("仅搜索不得生成持久设备标识", prefs.contains(AppBuvid.KEY));
        }
    }

    @Test
    public void rotarySensitivityInputsClampAndSavePerPage() {
        try (var controller = Robolectric.buildActivity(SettingUIActivity.class).setup()) {
            SettingUIActivity ui = controller.get();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            EditText detail = ui.findViewById(R.id.rotary_sensitivity_detail_input);
            EditText comment = ui.findViewById(R.id.rotary_sensitivity_comment_input);
            EditText general = ui.findViewById(R.id.rotary_sensitivity_general_input);
            assertEquals("100", detail.getText().toString());
            assertEquals("100", comment.getText().toString());
            assertEquals("100", general.getText().toString());
            detail.setText("999");
            comment.setText("55");
            general.setText("3");
            controller.pause();
            assertEquals(150, prefs.getInt("ui_rotatory_sensitivity_detail", -1));
            assertEquals(55, prefs.getInt("ui_rotatory_sensitivity_comment", -1));
            assertEquals(10, prefs.getInt("ui_rotatory_sensitivity_general", -1));
            assertEquals("150", detail.getText().toString());
            assertEquals("10", general.getText().toString());
            assertFalse("旧版按页面细分的键不应再出现", prefs.contains("ui_rotatory_sensitivity_video"));
            assertFalse("旧版按页面细分的键不应再出现", prefs.contains("ui_rotatory_sensitivity_qookie_more"));
            controller.resume();
        }
    }

    @Test
    public void showingMigratedValuesAndInvalidInputNeverCreatesOverrides() {
        prefs.edit().putFloat("ui_rotatory_scroll", 0.25f).commit();
        try (var controller = Robolectric.buildActivity(SettingUIActivity.class).setup()) {
            SettingUIActivity ui = controller.get();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            EditText detail = ui.findViewById(R.id.rotary_sensitivity_detail_input);
            EditText comment = ui.findViewById(R.id.rotary_sensitivity_comment_input);
            EditText general = ui.findViewById(R.id.rotary_sensitivity_general_input);
            assertEquals("50", detail.getText().toString());
            assertEquals("50", comment.getText().toString());
            assertEquals("50", general.getText().toString());
            detail.setText("");
            controller.pause();
            assertEquals("50", detail.getText().toString());
            for (RotaryScrollHelper.RotaryPage page : RotaryScrollHelper.RotaryPage.values()) {
                assertFalse(prefs.contains(page.prefKey()));
            }
            assertEquals(0.25f, prefs.getFloat("ui_rotatory_scroll", 0f), 0f);
            controller.resume();
        }
    }

    @Test
    public void pausingAppearanceSavesEditsAndLeavesMissingValuesUnset() {
        prefs.edit().putInt(SharedPreferencesUtil.UI_ANIM_SCALE, 125).commit();
        try (var controller = Robolectric.buildActivity(SettingUIActivity.class).setup()) {
            SettingUIActivity ui = controller.get();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            ((EditText) ui.findViewById(R.id.ui_card_radius_input)).setText("14");
            ((EditText) ui.findViewById(R.id.ui_anim_scale_input)).setText("151");
            controller.pause();
            assertEquals(14, prefs.getInt(SharedPreferencesUtil.UI_CARD_RADIUS, -1));
            assertEquals(125, prefs.getInt(SharedPreferencesUtil.UI_ANIM_SCALE, -1));
            assertFalse("不应把默认缩放写入旧配置", prefs.contains("dpi"));
            assertFalse("不应把默认表冠灵敏度写入旧配置", prefs.contains(SharedPreferencesUtil.ROTARY_SENSITIVITY));
            for (RotaryScrollHelper.RotaryPage page : RotaryScrollHelper.RotaryPage.values()) {
                assertFalse("不应把默认页面灵敏度写入配置 " + page, prefs.contains(page.prefKey()));
            }
            assertFalse("不应把默认透明度写入旧配置", prefs.contains(SharedPreferencesUtil.UI_PANEL_ALPHA));
            controller.resume();
        }
    }
}
