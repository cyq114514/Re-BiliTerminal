package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Looper;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.RoundPagesTest;
import com.RobinNotBad.BiliClient.util.AppBuvid;
import com.RobinNotBad.BiliClient.util.NetworkPlaybackQuality;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.RotaryScrollHelper;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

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
