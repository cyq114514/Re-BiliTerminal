package com.RobinNotBad.BiliClient.adapter;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.NotificationBackgroundSettingsActivity;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.util.NotifyHelper;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TestName;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class SettingsControlsTest {
    @Rule public final TestName name = new TestName();
    private Activity activity;
    private Context context;
    private SharedPreferences previous;
    private SharedPreferences prefs;

    @Before public void setUp() {
        previous = SharedPreferencesUtil.sharedPreferences;
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        context = new ContextThemeWrapper(activity, R.style.Theme_BiliClient);
        prefs = activity.getSharedPreferences("controls_" + name.getMethodName(), Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After public void tearDown() {
        activity.finish();
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test public void invalidEditRetainsLastValidNumberAndRecyclingClearsError() {
        View row = LayoutInflater.from(context).inflate(R.layout.cell_setting_input, null);
        SettingsAdapter.InputHolder holder = new SettingsAdapter.InputHolder(row);
        String key = SharedPreferencesUtil.PLAYER_QOOKIE_BG_ALPHA;
        holder.bind(new SettingSection("input_int", "透明度", key, "", "100"));
        EditText edit = row.findViewById(R.id.setting_input_edittext);
        assertFalse("绑定不应写入默认值", prefs.contains(key));
        edit.setText("0");
        assertEquals(0, prefs.getInt(key, -1));
        for (String bad : new String[]{"101", "-1", "", "99999999999999"}) {
            edit.setText(bad);
            assertNotNull("非法输入应提示 " + bad, edit.getError());
            assertEquals("非法输入应保留原值 " + bad, 0, prefs.getInt(key, -1));
        }
        holder.bind(new SettingSection("input_int", "秒数", "player_doubletap_seek_seconds", "", "10"));
        assertNull(edit.getError());
        assertFalse(prefs.contains("player_doubletap_seek_seconds"));
        assertEquals(0, prefs.getInt(key, -1));
    }

    @Test public void subtitleAllowsSignedDecimalAndOpacityRejectsOutOfRangeValues() {
        View row = LayoutInflater.from(context).inflate(R.layout.cell_setting_input, null);
        SettingsAdapter.InputHolder holder = new SettingsAdapter.InputHolder(row);
        holder.bind(new SettingSection("input_float", "字幕校准", "player_subtitle_delta", "", "0.3"));
        EditText edit = row.findViewById(R.id.setting_input_edittext);
        assertTrue((edit.getInputType() & InputType.TYPE_NUMBER_FLAG_SIGNED) != 0);
        edit.setText("-0.25");
        assertEquals(-0.25f, prefs.getFloat("player_subtitle_delta", 0f), 0f);
        holder.bind(new SettingSection("input_float", "透明度", "player_danmaku_transparency", "", "0.5"));
        assertEquals(0, edit.getInputType() & InputType.TYPE_NUMBER_FLAG_SIGNED);
        edit.setText("1.5");
        assertNotNull(edit.getError());
        assertFalse(prefs.contains("player_danmaku_transparency"));
    }

    @Test public void dashRebindsOnlyDependentRowAndStopsAfterDetach() {
        SettingSection dash = new SettingSection("switch", "DASH", IjkBackend.DASH_KEY, "", "false");
        SettingSection engine = new SettingSection("choose_dialog", "实现", IjkBackend.DASH_ENGINE_KEY,
                "下次播放生效", "1", new String[]{"原版", "新版"});
        SettingsAdapter adapter = new SettingsAdapter(context, Arrays.asList(dash, engine));
        RecyclerView list = new RecyclerView(context);
        list.setAdapter(adapter);
        ArrayList<Integer> changes = new ArrayList<>();
        adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override public void onItemRangeChanged(int start, int count, Object payload) {
                for (int i = 0; i < count; i++) changes.add(start + i);
            }
        });
        View row = LayoutInflater.from(context).inflate(R.layout.cell_setting_open, null);
        SettingsAdapter.ChooseDialogHolder holder = new SettingsAdapter.ChooseDialogHolder(row);
        TextView description = row.findViewById(R.id.setting_open_desc);
        holder.bind(engine);
        assertTrue(description.getText().toString().contains("已关闭"));
        SharedPreferencesUtil.putBoolean(dash.id, true);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(Collections.singletonList(1), changes);
        holder.bind(engine);
        assertTrue(description.getText().toString().contains("下次播放生效"));
        assertFalse(prefs.contains(engine.id));
        list.setAdapter(null);
        SharedPreferencesUtil.putBoolean(dash.id, false);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("解绑后不得继续通知旧页面", Collections.singletonList(1), changes);
    }

    @Test public void canceledWarningCannotRebindAnotherSwitch() {
        View row = LayoutInflater.from(context).inflate(R.layout.cell_setting_switch, null);
        SettingsAdapter.SwitchHolder holder = new SettingsAdapter.SwitchHolder(row);
        holder.bind(new SettingSection("switch_warn", "甲", "warn_a", "", "false",
                new String[]{"开启？", "关闭？"}));
        row.performClick();
        assertFalse(prefs.contains("warn_a"));
        holder.bind(new SettingSection("switch", "乙", "plain_b", "", "false"));
        ShadowDialog.getLatestDialog().cancel();
        shadowOf(Looper.getMainLooper()).idle();
        CompoundButton toggle = row.findViewById(R.id.setting_switch);
        assertEquals("乙", toggle.getText().toString());
        toggle.performClick();
        assertTrue(prefs.getBoolean("plain_b", false));
        assertFalse(prefs.contains("warn_a"));
    }
    /** Exercise the real settings toggle, not the helper directly. Android's
     * permission-controller dialog itself is outside a Robolectric test. */
    @Test public void notificationOptInCreatesFirstChannelAndDeniedReenableOffersSettings() {
        NotificationManager manager = (NotificationManager) activity.getSystemService(Context.NOTIFICATION_SERVICE);
        shadowOf(manager).setNotificationsEnabled(false);
        prefs.edit().putBoolean("refix_notify_enable", true).commit();
        CompoundButton toggle = bindNotificationSwitch();
        assertFalse(toggle.isChecked());
        assertNull(manager.getNotificationChannel(NotifyHelper.CHANNEL_ID));
        // CompoundButton toggles via its checked-change listener, even when
        // performClick's return value is false (there is no OnClickListener).
        toggle.performClick();
        assertTrue(toggle.isChecked());
        assertTrue(prefs.getBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, false));
        assertNotNull(manager.getNotificationChannel(NotifyHelper.CHANNEL_ID));
        // No application dialog over the first OS prompt; user may re-enable after denial.
        Dialog first = ShadowDialog.getLatestDialog();
        assertTrue(first == null || !first.isShowing());
        assertNull(shadowOf(activity).getNextStartedActivity());
        toggle.performClick();
        assertFalse(toggle.isChecked());
        assertFalse(prefs.getBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, true));
        toggle.performClick();
        assertTrue(toggle.isChecked());
        assertTrue(prefs.getBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, false));
        assertNotificationSettingsFallback();
    }

    @Test public void previouslyDeniedAppWithOtherChannelGetsImmediateSettingsFallback() {
        NotificationManager manager = (NotificationManager) activity.getSystemService(Context.NOTIFICATION_SERVICE);
        manager.createNotificationChannel(new NotificationChannel("fixture-other", "Other",
                NotificationManager.IMPORTANCE_DEFAULT));
        shadowOf(manager).setNotificationsEnabled(false);
        CompoundButton toggle = bindNotificationSwitch();
        assertFalse(toggle.isChecked());
        toggle.performClick();
        assertTrue(toggle.isChecked());
        assertTrue(prefs.getBoolean(SharedPreferencesUtil.REFIX_NOTIFY_ENABLE, false));
        assertNotNull(manager.getNotificationChannel(NotifyHelper.CHANNEL_ID));
        assertNotificationSettingsFallback();
    }

    private CompoundButton bindNotificationSwitch() {
        SettingSection notification = null;
        for (SettingSection section : NotificationBackgroundSettingsActivity.buildSections(context)) {
            if (SharedPreferencesUtil.REFIX_NOTIFY_ENABLE.equals(section.id)) notification = section;
        }
        assertNotNull(notification);
        View row = LayoutInflater.from(context).inflate(R.layout.cell_setting_switch, null);
        new SettingsAdapter.SwitchHolder(row).bind(notification);
        return row.findViewById(R.id.setting_switch);
    }

    private void assertNotificationSettingsFallback() {
        Dialog dialog = ShadowDialog.getLatestDialog();
        assertNotNull(dialog);
        assertTrue(dialog.isShowing());
        assertEquals("系统通知权限", ((TextView) dialog.findViewById(R.id.dialog_title)).getText().toString());
        LinearLayout buttons = dialog.findViewById(R.id.dialog_buttons);
        TextView open = null;
        for (int i = 0; i < buttons.getChildCount(); i++) {
            TextView text = (TextView) buttons.getChildAt(i);
            if ("系统设置".contentEquals(text.getText())) open = text;
        }
        assertNotNull(open);
        assertTrue(open.performClick());
        Intent settings = shadowOf(activity).getNextStartedActivity();
        assertNotNull(settings);
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, settings.getAction());
        assertEquals(activity.getPackageName(), settings.getStringExtra(Settings.EXTRA_APP_PACKAGE));
    }
}
