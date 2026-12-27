package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.view.View;
import android.widget.CompoundButton;

import androidx.core.app.NotificationManagerCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.NotificationBackgroundSettingsActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingSearchActivity;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.NotifyHelper;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/** Actual settings entry and touch; the API19/21/28 notification suite separately observes live OS IDs. */
final class NotificationSettingsDeviceContract {
    private static final String LABEL = "系统通知提醒";
    private static final String OLD_KEY = "refix_notify_enable";
    private static final String KEY = SharedPreferencesUtil.REFIX_NOTIFY_ENABLE;
    private static final String[] KEYS = {OLD_KEY, KEY,
            SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE,
            SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK, SharedPreferencesUtil.UPDATE_CHECK_ON_START};

    static void run() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        Context context = inst.getTargetContext();
        UiDevice device = UiDevice.getInstance(inst);
        assertTrue("only dedicated disposable debug guest API26–32 emulator",
                BuildConfig.DEBUG && "com.RobinNotBad.BiliClient.re.test".equals(context.getPackageName())
                        && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE))
                        && Build.VERSION.SDK_INT >= 26 && Build.VERSION.SDK_INT < 33);
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        assertTrue("signed-out synthetic fixture only",
                prefs.getLong(SharedPreferencesUtil.mid, 0L) == 0L
                        && prefs.getString(SharedPreferencesUtil.cookies, "").isEmpty());
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        assertNotNull(manager);
        assertTrue("standard emulator already allows notifications; do not alter system permissions",
                NotificationManagerCompat.from(context).areNotificationsEnabled());
        assertNull("default-off must not have created this notification channel", manager.getNotificationChannel(NotifyHelper.CHANNEL_ID));
        Map<String, ?> before = prefs.getAll();
        // Old historical true is not an opt-in to the restored feature. Guest fence is also
        // in force on the host; no authenticated or background network check is needed.
        assertTrue(prefs.edit().putBoolean(OLD_KEY, true).remove(KEY)
                .putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, false)
                .putBoolean(SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE, false)
                .putBoolean(SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK, false).putBoolean(SharedPreferencesUtil.UPDATE_CHECK_ON_START, false).commit());
        try {
            List<SettingSection> sections = NotificationBackgroundSettingsActivity.buildSections(context);
            int found = -1;
            for (int i = 0; i < sections.size(); i++) {
                if (KEY.equals(sections.get(i).id)) { assertEquals(LABEL, sections.get(i).name); found = i; break; }
            }
            assertTrue("notification is indexed by the real settings screen", found >= 0);
            final int position = found;
            // The same destination/title argument as the production settings search. No direct
            // RecyclerView jump, holder injection or direct helper invocation is used in this test.
            Intent launch = new Intent(context, NotificationBackgroundSettingsActivity.class)
                    .putExtra(SettingSearchActivity.EXTRA_SCROLL_TITLE, LABEL);
            try (ActivityScenario<NotificationBackgroundSettingsActivity> scenario = ActivityScenario.launch(launch)) {
                Rect off = awaitSwitch(scenario, device, position, false);
                assertFalse("opening settings must not opt in", prefs.getBoolean(KEY, false));
                assertNull(manager.getNotificationChannel(NotifyHelper.CHANNEL_ID));
                capture(context, device, "notify-settings-default-off");
                assertTrue("real switch touch", device.click(off.centerX(), off.centerY()));
                awaitSwitch(scenario, device, position, true);
                assertTrue("explicit opt-in persisted", prefs.getBoolean(KEY, false));
                assertNotNull("actual OS channel created", manager.getNotificationChannel(NotifyHelper.CHANNEL_ID));
                assertNoGuestAlert(manager);
                capture(context, device, "notify-settings-on");
                scenario.recreate();
                Rect on = awaitSwitch(scenario, device, position, true);
                assertTrue("opt-in remains after normal recreation", prefs.getBoolean(KEY, false));
                assertTrue("real switch off touch", device.click(on.centerX(), on.centerY()));
                awaitSwitch(scenario, device, position, false);
                assertFalse("explicit opt-out persisted", prefs.getBoolean(KEY, true));
                assertNoGuestAlert(manager);
                capture(context, device, "notify-settings-disabled");
                Bundle report = new Bundle();
                report.putString("stream", "\nNOTIFY_SETTINGS_WITNESS defaultOff=true legacyTrueIgnored=true touchOn=true channel=true recreatedOn=true touchOff=true guestAlert=0\n");
                inst.sendStatus(2, report);
            }
        } finally {
            SharedPreferences.Editor restore = prefs.edit();
            for (String key : KEYS) {
                Object value = before.get(key);
                if (value == null) restore.remove(key);
                else if (value instanceof Boolean) restore.putBoolean(key, (Boolean) value);
                else if (value instanceof String) restore.putString(key, (String) value);
                else if (value instanceof Integer) restore.putInt(key, (Integer) value);
                else if (value instanceof Long) restore.putLong(key, (Long) value);
                else if (value instanceof Float) restore.putFloat(key, (Float) value);
                else throw new AssertionError("unexpected preference type in disposable fixture");
            }
            assertTrue(restore.commit());
            inst.waitForIdleSync();
            // This channel did not exist before this isolated test. No unrelated channel is touched.
            if (manager.getNotificationChannel(NotifyHelper.CHANNEL_ID) != null)
                manager.deleteNotificationChannel(NotifyHelper.CHANNEL_ID);
        }
    }

    private static Rect awaitSwitch(ActivityScenario<NotificationBackgroundSettingsActivity> scenario,
                                    UiDevice device, int position, boolean checked) {
        long end = SystemClock.uptimeMillis() + 5500;
        do {
            AtomicReference<Rect> point = new AtomicReference<>();
            scenario.onActivity(a -> {
                if (!a.hasWindowFocus() || a.recyclerView.isComputingLayout()
                        || a.recyclerView.hasPendingAdapterUpdates()) return;
                RecyclerView.ViewHolder holder = a.recyclerView.findViewHolderForAdapterPosition(position);
                if (holder == null) return;
                View view = holder.itemView.findViewById(R.id.setting_switch);
                if (!(view instanceof CompoundButton) || !view.isShown() || !view.isEnabled()) return;
                CompoundButton toggle = (CompoundButton) view;
                if (!LABEL.contentEquals(toggle.getText()) || toggle.isChecked() != checked) return;
                Rect visible = new Rect();
                if (!toggle.getGlobalVisibleRect(visible)) return;
                int[] root = new int[2];
                toggle.getRootView().getLocationOnScreen(root);
                visible.offset(root[0], root[1]);
                if (!visible.intersect(0, 0, device.getDisplayWidth(), device.getDisplayHeight())
                        || visible.width() < 12 || visible.height() < 12) return;
                // Choose an actual visible coordinate inside the physical screen's safe circle.
                int x = visible.centerX(), y = visible.centerY();
                if (a.getResources().getConfiguration().isScreenRound()) {
                    double rx = x - device.getDisplayWidth() / 2.0, ry = y - device.getDisplayHeight() / 2.0;
                    double radius = Math.min(device.getDisplayWidth(), device.getDisplayHeight()) / 2.0;
                    if (rx * rx + ry * ry >= radius * radius) return;
                }
                point.set(visible);
            });
            if (point.get() != null) return point.get();
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError("real notification switch not reachable with checked=" + checked);
    }

    private static void assertNoGuestAlert(NotificationManager manager) {
        for (StatusBarNotification record : manager.getActiveNotifications()) {
            assertFalse("guest must not post an active message notification",
                    NotifyHelper.CHANNEL_ID.equals(record.getNotification().getChannelId()));
        }
    }

    private static void capture(Context context, UiDevice device, String name) {
        assertEquals("capture only the fixture app", context.getPackageName(), device.getCurrentPackageName());
        File dir = new File(context.getExternalFilesDir(null), "ui-shots");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        assertTrue("actual notification setting screenshot", device.takeScreenshot(new File(dir, name + ".png")));
    }
}
