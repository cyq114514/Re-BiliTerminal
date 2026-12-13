package com.RobinNotBad.BiliClient.service;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CompoundButton;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.DownloadStorageSettingsActivity;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.DownloadSection;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = android.app.Application.class)
public class Mp4ResumeSettingTest {
    @Test public void realSwitchDefaultsOffAndOnlyIncludesSingleUgc() {
        Context app = ApplicationProvider.getApplicationContext();
        Context previousContext = BiliTerminal.context;
        SharedPreferences previous = SharedPreferencesUtil.sharedPreferences;
        try {
            BiliTerminal.context = app;
            SharedPreferencesUtil.sharedPreferences = app.getSharedPreferences("mp4-resume-test", 0);
            SettingSection entry = null;
            for (SettingSection s : DownloadStorageSettingsActivity.buildSections(app)) {
                if (SharedPreferencesUtil.DOWNLOAD_MP4_RESUME.equals(s.id)) entry = s;
            }
            assertNotNull(entry);
            assertEquals("switch", entry.type);
            View row = LayoutInflater.from(new ContextThemeWrapper(app, R.style.Theme_BiliClient))
                    .inflate(R.layout.cell_setting_switch, null, false);
            SettingsAdapter.SwitchHolder holder = new SettingsAdapter.SwitchHolder(row);
            holder.bind(entry);
            CompoundButton toggle = row.findViewById(R.id.setting_switch);
            DownloadSection task = new DownloadSection();
            task.type = "video_single";
            task.downloadType = "video";
            assertFalse(toggle.isChecked());
            assertFalse(DownloadService.resumeEnabled(task));
            toggle.performClick();
            assertTrue(DownloadService.resumeEnabled(task));
            for (String other : new String[]{"audio_only", "third_mp4", "third_hls", "video_pgc", "video_dash"}) {
                task.downloadType = other;
                assertFalse(other, DownloadService.resumeEnabled(task));
            }
            task.downloadType = "video";
            task.type = "video_multi";
            assertFalse(DownloadService.resumeEnabled(task));
            toggle.performClick();
            task.type = "video_single";
            assertFalse(DownloadService.resumeEnabled(task));
        } finally {
            SharedPreferencesUtil.sharedPreferences = previous;
            BiliTerminal.context = previousContext;
        }
    }
}
