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
import android.widget.TextView;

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
public class AudioCacheBudgetSettingTest {
    @Test public void realChoiceDialogKeepsDefaultAbsentAndPersistsOnlyExplicitSelection() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        ContextThemeWrapper themed = new ContextThemeWrapper(activity, R.style.Theme_BiliClient);
        Context previousContext = BiliTerminal.context;
        SharedPreferences previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferences prefs = activity.getSharedPreferences("audio-budget-setting-fixture", 0);
        BiliTerminal.context = activity;
        SharedPreferencesUtil.sharedPreferences = prefs;
        String key = SharedPreferencesUtil.CACHE_AUDIO_LIMIT;
        File root = new File(activity.getCacheDir(), "synthetic-setting-paths");
        prefs.edit().clear().putString("save_path_video", new File(root, "video").getAbsolutePath())
                .putString("save_path_pictures", new File(root, "pictures").getAbsolutePath())
                .putInt(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, 2).commit();
        try {
            SettingSection budget = null, imageBudget = null;
            for (SettingSection s : DownloadStorageSettingsActivity.buildSections(activity)) {
                if (key.equals(s.id)) budget = s;
                if (SharedPreferencesUtil.CACHE_IMAGE_LIMIT.equals(s.id)) {
                    assertNull("image setting must not be duplicated", imageBudget);
                    imageBudget = s;
                }
            }
            assertNotNull(budget);
            assertEquals("choose_dialog", budget.type);
            assertEquals("4", budget.defaultValue);
            assertArrayEquals(AudioCacheBudget.labels(), (String[]) budget.extra);
            assertTrue(budget.desc.contains("下次安全缓存维护") && budget.desc.contains("不立即清理"));
            assertNotNull("both real budget options must be present", imageBudget);
            assertEquals("choose_dialog", imageBudget.type);
            assertEquals("3", imageBudget.defaultValue);
            assertArrayEquals(ImageCacheBudget.labels(), (String[]) imageBudget.extra);
            assertTrue(imageBudget.desc.contains("重启") && imageBudget.desc.contains("不保证立刻释放空间"));
            View row = LayoutInflater.from(themed).inflate(R.layout.cell_setting_open, null);
            new SettingsAdapter.ChooseDialogHolder(row).bind(budget);
            assertTrue(((TextView) row.findViewById(R.id.setting_open_desc)).getText().toString()
                    .startsWith("当前：80MB"));
            assertFalse(prefs.contains(key));

            row.performClick();
            Dialog dialog = ShadowDialog.getLatestDialog();
            assertTrue(((RadioButton) choice(dialog, 4).findViewById(R.id.choice_radio)).isChecked());
            dialog.cancel();
            assertFalse("cancel cannot materialize a default", prefs.contains(key));

            row.performClick();
            dialog = ShadowDialog.getLatestDialog();
            choice(dialog, 1).performClick();
            assertEquals(1, prefs.getInt(key, -1));
            assertEquals(2, prefs.getInt(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, -1));
            row.performClick();
            dialog = ShadowDialog.getLatestDialog();
            assertTrue(((RadioButton) choice(dialog, 1).findViewById(R.id.choice_radio)).isChecked());
            choice(dialog, 0).performClick();
            assertEquals(0, prefs.getInt(key, -1));

            row.performClick();
            dialog = ShadowDialog.getLatestDialog();
            choice(dialog, 4).performClick();
            assertEquals(4, prefs.getInt(key, -1));
            assertEquals(2, prefs.getInt(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, -1));

            // Preserve the merged image policy and its independent, real dialog.
            View imageRow = LayoutInflater.from(themed).inflate(R.layout.cell_setting_open, null);
            new SettingsAdapter.ChooseDialogHolder(imageRow).bind(imageBudget);
            imageRow.performClick();
            dialog = ShadowDialog.getLatestDialog();
            assertTrue(((RadioButton) choice(dialog, 2).findViewById(R.id.choice_radio)).isChecked());
            choice(dialog, 1).performClick();
            assertEquals(1, prefs.getInt(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, -1));
            assertEquals(4, prefs.getInt(key, -1));
            imageRow.performClick();
            dialog = ShadowDialog.getLatestDialog();
            assertTrue(((RadioButton) choice(dialog, 1).findViewById(R.id.choice_radio)).isChecked());
            dialog.cancel();
            assertEquals(1, prefs.getInt(SharedPreferencesUtil.CACHE_IMAGE_LIMIT, -1));
            assertEquals(4, prefs.getInt(key, -1));
        } finally {
            SharedPreferencesUtil.sharedPreferences = previous;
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
        assertNotNull("choice must be attached", holder);
        return holder.itemView;
    }
}
