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
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.view.ContextThemeWrapper;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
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

    // The real Settings input row uses actionDone even for hardware Enter.
    // A deliberately unrequestable FOCUS_DOWN result models precisely the
    // Android TextView.onKeyUp failure condition; it does not claim to identify
    // the original watch's particular next focus target.
    private static class EnterHost extends LinearLayout {
        EditText editor;
        SettingsAdapter.InputHolder holder;
        View next;
        int searches;

        EnterHost(Context context) {
            super(context);
            setOrientation(VERTICAL);
        }

        @Override public View focusSearch(View focused, int direction) {
            if (focused == editor && direction == View.FOCUS_DOWN) {
                searches++;
                return next;
            }
            return super.focusSearch(focused, direction);
        }
    }

    private EnterHost actualNumberInput(boolean nextCanFocus) {
        EnterHost host = new EnterHost(context);
        View row = LayoutInflater.from(context).inflate(R.layout.cell_setting_input, host, false);
        SettingsAdapter.InputHolder holder = new SettingsAdapter.InputHolder(row);
        host.holder = holder;
        holder.bind(new SettingSection("input_int", "快进快退秒数",
                "player_doubletap_seek_seconds", "", "10"));
        host.addView(row);
        host.editor = row.findViewById(R.id.setting_input_edittext);
        host.next = new View(context);
        host.next.setFocusable(nextCanFocus);
        host.next.setFocusableInTouchMode(nextCanFocus);
        host.addView(host.next, new LinearLayout.LayoutParams(100, 100));
        activity.setContentView(host);
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue("actual setting editor must take focus", host.editor.requestFocus());
        assertTrue(host.editor.isFocused());
        assertEquals(EditorInfo.IME_ACTION_DONE, host.editor.getImeOptions() & EditorInfo.IME_MASK_ACTION);
        assertFalse(host.editor.hasOnClickListeners());
        host.editor.setText("15");
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
        assertSame("actual FOCUS_DOWN search must use the supplied next view",
                host.next, host.editor.focusSearch(View.FOCUS_DOWN));
        host.searches = 0;
        return host;
    }

    private void actualEnter(EditText editor) {
        long now = SystemClock.uptimeMillis();
        assertTrue(editor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_ENTER, 0)));
        assertTrue(editor.dispatchKeyEvent(new KeyEvent(now, now + 10, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_ENTER, 0)));
    }

    @Test public void numberEditorBareEnterDoesNotCrashOnRejectedNextFocus() {
        EnterHost host = actualNumberInput(false);
        assertFalse("fixture target really must reject focus", host.next.requestFocus(View.FOCUS_DOWN));
        assertTrue(host.editor.isFocused());
        // Before the fix, the actual Android TextView hardware ENTER path
        // throws the same IllegalStateException as the API 27 crash report.
        actualEnter(host.editor);
        assertEquals("one real focus search", 1, host.searches);
        assertTrue("a rejected focus move must keep the existing editor", host.editor.isFocused());
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
    }

    @Test public void numberEditorBareEnterKeepsNormalFocusNavigation() {
        EnterHost host = actualNumberInput(true);
        actualEnter(host.editor);
        assertEquals("one real focus search", 1, host.searches);
        assertTrue("a valid next view must still receive focus", host.next.isFocused());
        assertFalse(host.editor.isFocused());
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
    }

    @Test public void numberEditorEnterWithoutNextViewKeepsSavedValue() {
        EnterHost host = actualNumberInput(false);
        host.next = null;
        actualEnter(host.editor);
        assertEquals(1, host.searches);
        assertTrue(host.editor.isFocused());
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
    }

    @Test public void realImeDoneDoesNotBecomeHardwareFocusAdvance() {
        EnterHost host = actualNumberInput(true);
        host.editor.onEditorAction(EditorInfo.IME_ACTION_DONE);
        assertEquals(0, host.searches);
        assertTrue(host.editor.isFocused());
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
    }

    @Test public void recycledMultilineEditorStillInsertsEnter() {
        EnterHost host = actualNumberInput(false);
        host.holder.bind(new SettingSection("input_string", "弹幕屏蔽词", "danmaku_blocked_words", "", ""));
        host.editor.setText("test");
        host.editor.setSelection(host.editor.length());
        host.searches = 0;
        long now = SystemClock.uptimeMillis();
        host.editor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0));
        host.editor.dispatchKeyEvent(new KeyEvent(now, now + 10, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0));
        assertEquals("test\n", host.editor.getText().toString());
        assertEquals("test\n", prefs.getString("danmaku_blocked_words", ""));
        assertEquals(0, host.searches);
    }

    @Test public void canceledEnterDoesNotAdvanceFocus() {
        EnterHost host = actualNumberInput(true);
        long now = SystemClock.uptimeMillis();
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_ENTER, 0, 0, 0, 0, 0)));
        host.editor.dispatchKeyEvent(new KeyEvent(now, now + 10, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_ENTER, 0, 0, 0, 0, KeyEvent.FLAG_CANCELED));
        assertEquals(0, host.searches);
        assertTrue(host.editor.isFocused());
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
    }

    @Test public void generatedImeEnterAlsoHandlesRejectedFocus() {
        EnterHost host = actualNumberInput(false);
        long now = SystemClock.uptimeMillis();
        int flags = KeyEvent.FLAG_EDITOR_ACTION | KeyEvent.FLAG_SOFT_KEYBOARD;
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_ENTER, 0, 0, 0, 0, flags)));
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now + 10, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_ENTER, 0, 0, 0, 0, flags)));
        assertEquals(1, host.searches);
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
    }

    @Test public void enterReleaseAfterRebindDoesNotMoveNewItemFocus() {
        EnterHost host = actualNumberInput(true);
        long now = SystemClock.uptimeMillis();
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_ENTER, 0)));
        host.holder.bind(new SettingSection("input_int", "字幕竖直偏移", "player_subtitle_offset_y", "", "0"));
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now + 10, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_ENTER, 0)));
        assertEquals(0, host.searches);
        assertTrue(host.editor.isFocused());
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
        assertFalse(prefs.contains("player_subtitle_offset_y"));
    }

    @Test public void frameworkGeneratedEnterUsesSharedEventTimeNotDownTime() {
        EnterHost host = actualNumberInput(false);
        long now = SystemClock.uptimeMillis();
        int flags = KeyEvent.FLAG_EDITOR_ACTION | KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE;
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_ENTER, 0, 0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags)));
        // Android 8.1 TextView.onEditorAction constructs UP(nowLater, originalEventTime).
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now + 20, now, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_ENTER, 0, 0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags)));
        assertEquals("the real generated pair still tries its one next focus", 1, host.searches);
        assertTrue(host.editor.isFocused());
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
    }

    @Test public void unmatchedGeneratedEnterReleaseDoesNotNavigate() {
        EnterHost host = actualNumberInput(true);
        long now = SystemClock.uptimeMillis();
        int flags = KeyEvent.FLAG_EDITOR_ACTION | KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE;
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_ENTER, 0, 0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags)));
        assertEquals(0, host.searches);
        assertTrue(host.editor.isFocused());
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_ENTER, 0, 0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags)));
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now + 20, now + 10, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_ENTER, 0, 0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags)));
        assertEquals("neither timestamp matches the owned generated DOWN", 0, host.searches);
        assertTrue(host.editor.isFocused());
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
    }

    @Test public void generatedEnterWithDifferentDeviceCannotClaimHeldEditor() {
        EnterHost host = actualNumberInput(true);
        long now = SystemClock.uptimeMillis();
        int flags = KeyEvent.FLAG_EDITOR_ACTION | KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE;
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_ENTER, 0, 0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags)));
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now + 20, now, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_ENTER, 0, 0, 0, 0, flags)));
        assertEquals("same generation timestamp is not enough across devices", 0, host.searches);
        assertTrue(host.editor.isFocused());
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
    }

    @Test public void generatedEnterReleaseAfterRebindCannotNavigate() {
        EnterHost host = actualNumberInput(true);
        long now = SystemClock.uptimeMillis();
        int flags = KeyEvent.FLAG_EDITOR_ACTION | KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE;
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_ENTER, 0, 0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags)));
        host.holder.bind(new SettingSection("input_int", "字幕竖直偏移", "player_subtitle_offset_y", "", "0"));
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now + 20, now, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_ENTER, 0, 0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags)));
        assertEquals(0, host.searches);
        assertTrue(host.editor.isFocused());
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
        assertFalse(prefs.contains("player_subtitle_offset_y"));
    }

    @Test public void heldEnterRepeatAfterRebindDoesNotArmNewNumericRow() {
        EnterHost host = actualNumberInput(true);
        long now = SystemClock.uptimeMillis();
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_ENTER, 0)));
        host.holder.bind(new SettingSection("input_int", "字幕竖直偏移", "player_subtitle_offset_y", "", "0"));
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now + 50, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_ENTER, 1)));
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now + 60, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_ENTER, 0)));
        assertEquals(0, host.searches);
        assertTrue(host.editor.isFocused());
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
        assertFalse(prefs.contains("player_subtitle_offset_y"));
    }

    @Test public void heldEnterRepeatCannotInsertNewlineIntoRecycledMultilineRow() {
        EnterHost host = actualNumberInput(false);
        long now = SystemClock.uptimeMillis();
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_ENTER, 0)));
        host.holder.bind(new SettingSection("input_string", "弹幕屏蔽词", "danmaku_blocked_words", "", ""));
        host.editor.setText("keep");
        host.editor.setSelection(host.editor.length());
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now + 50, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_ENTER, 1)));
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now + 60, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_ENTER, 0)));
        assertEquals("keep", host.editor.getText().toString());
        assertEquals("keep", prefs.getString("danmaku_blocked_words", ""));
        assertEquals(0, host.searches);
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
    }

    @Test public void standalonePhysicalReleaseRetainsNativeFocusBehavior() {
        EnterHost host = actualNumberInput(true);
        long now = SystemClock.uptimeMillis();
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_ENTER, 0)));
        assertEquals("the ordinary native focus search is not intercepted", 1, host.searches);
        assertTrue(host.next.isFocused());
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
    }

    @Test public void repeatWithoutInitialDownCannotArmFocusMove() {
        EnterHost host = actualNumberInput(true);
        long now = SystemClock.uptimeMillis();
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now + 50, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_ENTER, 1)));
        assertTrue(host.editor.dispatchKeyEvent(new KeyEvent(now, now + 60, KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_ENTER, 0)));
        assertEquals(0, host.searches);
        assertTrue(host.editor.isFocused());
        assertEquals(15, prefs.getInt("player_doubletap_seek_seconds", -1));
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
