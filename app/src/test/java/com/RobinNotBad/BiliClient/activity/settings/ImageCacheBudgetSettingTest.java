package com.RobinNotBad.BiliClient.activity.settings;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.RadioButton;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.AudioCacheBudget;
import com.RobinNotBad.BiliClient.util.ImageCacheBudget;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

import java.io.File;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class ImageCacheBudgetSettingTest {

    @Test public void downloadSettingsChoicePersistsOriginalIndicesAndDoesNotChangeAudio() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        ContextThemeWrapper themed = new ContextThemeWrapper(activity, R.style.Theme_BiliClient);
        SharedPreferences previousPrefs = SharedPreferencesUtil.sharedPreferences;
        Context previousContext = BiliTerminal.context;
        SharedPreferences prefs = activity.getSharedPreferences("image-budget-choice", 0);
        SharedPreferencesUtil.sharedPreferences = prefs;
        BiliTerminal.context = activity;
        String key = SharedPreferencesUtil.CACHE_IMAGE_LIMIT;
        // Synthetic paths only. Existing audio setting values must not be rewritten.
        File base = new File(activity.getCacheDir(), "fixture-download-settings");
        prefs.edit().clear()
                .putString("save_path_video", new File(base, "video").getAbsolutePath())
                .putString("save_path_pictures", new File(base, "pictures").getAbsolutePath())
                .putInt(SharedPreferencesUtil.CACHE_AUDIO_LIMIT, 2).commit();
        try {
            SettingSection budget = null, audioBudget = null;
            boolean storage = false;
            for (SettingSection section : DownloadStorageSettingsActivity.buildSections(activity)) {
                if (key.equals(section.id)) budget = section;
                if (StorageUsageActivity.class.getName().equals(section.id)) storage = true;
                if (SharedPreferencesUtil.CACHE_AUDIO_LIMIT.equals(section.id)) {
                    assertNull("audio setting must not be duplicated", audioBudget);
                    audioBudget = section;
                }
            }
            assertTrue(storage);
            assertNotNull(budget);
            assertEquals("choose_dialog", budget.type);
            assertEquals("3", budget.defaultValue);
            assertTrue(budget.desc.contains("重启") && budget.desc.contains("不保证立刻释放空间"));
            assertArrayEquals(ImageCacheBudget.labels(), (String[]) budget.extra);
            assertNotNull("both real budget options must be present", audioBudget);
            assertEquals("choose_dialog", audioBudget.type);
            assertEquals("4", audioBudget.defaultValue);
            assertArrayEquals(AudioCacheBudget.labels(), (String[]) audioBudget.extra);
            assertTrue(audioBudget.desc.contains("下次安全缓存维护") && audioBudget.desc.contains("不立即清理"));
            assertFalse("displaying the setting cannot persist a default", prefs.contains(key));

            View row = LayoutInflater.from(themed).inflate(R.layout.cell_setting_open, null);
            new SettingsAdapter.ChooseDialogHolder(row).bind(budget);
            row.performClick();
            Dialog opened = ShadowDialog.getLatestDialog();
            assertTrue(((RadioButton) choice(opened, 3).findViewById(R.id.choice_radio)).isChecked());
            choice(opened, 1).performClick();
            assertEquals(1, prefs.getInt(key, -1));
            assertEquals(2, prefs.getInt(SharedPreferencesUtil.CACHE_AUDIO_LIMIT, -1));

            row.performClick();
            opened = ShadowDialog.getLatestDialog();
            assertTrue(((RadioButton) choice(opened, 1).findViewById(R.id.choice_radio)).isChecked());
            choice(opened, 3).performClick();
            assertEquals(3, prefs.getInt(key, -1));
            assertEquals(2, prefs.getInt(SharedPreferencesUtil.CACHE_AUDIO_LIMIT, -1));

            // The formerly absent audio option must now have a working, independent
            // choice dialog: preserve the old explicit 32MB and persist a new value.
            View audioRow = LayoutInflater.from(themed).inflate(R.layout.cell_setting_open, null);
            new SettingsAdapter.ChooseDialogHolder(audioRow).bind(audioBudget);
            audioRow.performClick();
            opened = ShadowDialog.getLatestDialog();
            assertTrue(((RadioButton) choice(opened, 2).findViewById(R.id.choice_radio)).isChecked());
            choice(opened, 4).performClick();
            assertEquals(4, prefs.getInt(SharedPreferencesUtil.CACHE_AUDIO_LIMIT, -1));
            assertEquals(3, prefs.getInt(key, -1));
            audioRow.performClick();
            opened = ShadowDialog.getLatestDialog();
            assertTrue(((RadioButton) choice(opened, 4).findViewById(R.id.choice_radio)).isChecked());
            opened.cancel();
            assertEquals(4, prefs.getInt(SharedPreferencesUtil.CACHE_AUDIO_LIMIT, -1));
            assertEquals(3, prefs.getInt(key, -1));
        } finally {
            SharedPreferencesUtil.sharedPreferences = previousPrefs;
            BiliTerminal.context = previousContext;
            activity.finish();
        }
    }

    private View choice(Dialog dialog, int index) {
        RecyclerView list = dialog.findViewById(R.id.dialog_list);
        int size = View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY);
        list.measure(size, size);
        list.layout(0, 0, 640, 640);
        RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(index);
        assertNotNull("expected choice " + index + " reachable", holder);
        return holder.itemView;
    }
}
