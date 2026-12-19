package com.RobinNotBad.BiliClient.activity.settings;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.util.NetworkPlaybackQuality;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = android.app.Application.class)
public class DashSettingTest {
    @Test public void defaultsOffAndKeepsExplicitChoicesWhenRereadingPreferences() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences previous = SharedPreferencesUtil.sharedPreferences;
        String name = "dash-upgrade-test";
        try {
            SharedPreferences preferences = context.getSharedPreferences(name, 0);
            assertTrue(preferences.edit().clear().commit());
            SharedPreferencesUtil.sharedPreferences = preferences;
            assertFalse(IjkBackend.dashEnabled());
            assertFalse(IjkBackend.useIndexedDash());
            assertFalse(preferences.contains(IjkBackend.DASH_KEY));
            assertFalse(preferences.contains(IjkBackend.DASH_ENGINE_KEY));
            for (boolean oldChoice : new boolean[]{true, false}) {
                assertTrue(preferences.edit().putBoolean("player_dash", oldChoice).commit());
                assertFalse(IjkBackend.dashEnabled());
                assertFalse(IjkBackend.useIndexedDash());
            }
            assertTrue(preferences.edit().putBoolean("player_dash", true)
                    .putBoolean(IjkBackend.DASH_KEY, true).putInt(IjkBackend.DASH_ENGINE_KEY, 0).commit());
            SharedPreferencesUtil.sharedPreferences = context.getSharedPreferences(name, 0);
            assertTrue(IjkBackend.dashEnabled());
            assertFalse(IjkBackend.useIndexedDash());
            assertTrue(preferences.edit().putBoolean(IjkBackend.DASH_KEY, false)
                    .putInt(IjkBackend.DASH_ENGINE_KEY, IjkBackend.DASH_ENGINE_INDEXED).commit());
            SharedPreferencesUtil.sharedPreferences = context.getSharedPreferences(name, 0);
            assertFalse(IjkBackend.dashEnabled());
            assertFalse(IjkBackend.useIndexedDash());
            assertTrue(preferences.getBoolean("player_dash", false));
        } finally {
            SharedPreferencesUtil.sharedPreferences = previous;
        }
    }
    @Test public void toggleUpdatesChoicesWithoutOverwritingQuality() {
        Context context = ApplicationProvider.getApplicationContext();
        SharedPreferences previous = SharedPreferencesUtil.sharedPreferences;
        try {
            SharedPreferencesUtil.sharedPreferences = context.getSharedPreferences("dash-test", 0);
            SettingSection setting = null;
            SettingSection engine = null;
            for (SettingSection item : SettingTerminalPlayerActivity.buildSections(context)) {
                if (IjkBackend.DASH_KEY.equals(item.id)) setting = item;
                if (IjkBackend.DASH_ENGINE_KEY.equals(item.id)) engine = item;
            }
            assertNotNull(setting);
            assertNotNull(engine);
            assertEquals(String.valueOf(IjkBackend.DASH_ENGINE_INDEXED), engine.defaultValue);
            assertEquals("switch", setting.type);
            assertEquals("false", setting.defaultValue);
            assertTrue(setting.name.contains("DASH"));
            assertTrue(setting.desc.contains("番剧"));
            SharedPreferencesUtil.putInt(NetworkPlaybackQuality.DEFAULT, 116);
            assertFalse(IjkBackend.dashEnabled());
            assertFalse(SettingQualityActivity.getQnMap().containsValue(116));
            View row = LayoutInflater.from(new ContextThemeWrapper(context, R.style.Theme_BiliClient))
                    .inflate(R.layout.cell_setting_switch, null, false);
            SettingsAdapter.SwitchHolder holder = new SettingsAdapter.SwitchHolder(row);
            holder.bind(setting);
            CompoundButton toggle = row.findViewById(R.id.setting_switch);
            TextView description = row.findViewById(R.id.setting_switch_desc);
            assertFalse(toggle.isChecked());
            assertEquals(setting.desc, description.getText().toString());
            for (int dp : new int[]{144, 192, 240, 360, 640}) {
                int width = Math.round(dp * context.getResources().getDisplayMetrics().density);
                row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                row.layout(0, 0, width, row.getMeasuredHeight());
                int last = description.getLineCount() - 1;
                assertTrue(last >= 0);
                assertEquals(0, description.getLayout().getEllipsisCount(last));
                assertEquals(setting.desc.length(), description.getLayout().getLineEnd(last));
            }
            assertEquals(80, NetworkPlaybackQuality.defaultQuality(null));
            toggle.performClick();
            holder.bind(setting);
            assertTrue(toggle.isChecked());
            assertTrue(IjkBackend.useIndexedDash());
            assertTrue(SettingQualityActivity.getQnMap().containsValue(116));
            assertEquals(116, NetworkPlaybackQuality.defaultQuality(null));
            toggle.performClick();
            holder.bind(setting);
            assertFalse(toggle.isChecked());
            assertFalse(IjkBackend.dashEnabled());
            assertFalse(IjkBackend.useIndexedDash());
            assertFalse(SettingQualityActivity.getQnMap().containsValue(116));
            assertEquals(80, NetworkPlaybackQuality.defaultQuality(null));
            toggle.performClick();
            assertTrue(IjkBackend.useIndexedDash());
            assertEquals(116, NetworkPlaybackQuality.defaultQuality(null));
        } finally {
            SharedPreferencesUtil.sharedPreferences = previous;
        }
    }
}
