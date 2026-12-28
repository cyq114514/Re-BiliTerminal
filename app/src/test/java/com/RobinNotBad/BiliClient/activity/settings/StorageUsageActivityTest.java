package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.AppStorageStats;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.button.MaterialButton;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowDialog;

import java.io.File;

/** 存储空间页：分类展示图片/音频/其他缓存与安装包；底部有清理入口且点击弹出确认（不真清）。 */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, qualifiers = "w320dp-h320dp-xhdpi",
        shadows = StorageUsageActivityTest.Offline.class)
public class StorageUsageActivityTest {

    /** 页面仅在后台线程做统计；本测试直接调用 renderStats，不跑真实后台任务。 */
    @Implements(value = CenterThreadPool.class, isInAndroidSdk = false)
    public static class Offline {
        @Implementation
        protected static void run(Runnable job) {
        }
    }

    private Context previousContext;
    private SharedPreferences previousPrefs;
    private SharedPreferences prefs;

    @Before
    public void setUp() {
        previousContext = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        Context app = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = app;
        prefs = app.getSharedPreferences("test_storage_usage_page", Context.MODE_PRIVATE);
        prefs.edit().clear().putBoolean("crash_report_enabled_v2", false).commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
        File none = new File(app.getCacheDir(), "no-such-storage-page-dir");
        prefs.edit().putString("save_path_video", new File(none, "video").getAbsolutePath())
                .putString("save_path_pictures", new File(none, "pictures").getAbsolutePath())
                .commit();
    }

    @After
    public void tearDown() {
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previousContext;
    }

    @Test
    public void pageListsCacheBreakdownAndClearButton() {
        try (ActivityController<StorageUsageActivity> controller =
                     Robolectric.buildActivity(StorageUsageActivity.class).setup()) {
            StorageUsageActivity page = controller.get();
            MaterialButton button = page.findViewById(R.id.clear_cache_button);
            assertNotNull("存储空间页应有清理缓存按钮", button);
            assertEquals("清理应用缓存", button.getText().toString());
            assertTrue("未在清理中时按钮可用", button.isEnabled());

            AppStorageStats stats = AppStorageStats.collect(page);
            stats.cacheBytes = 100L * 1024 * 1024;
            stats.imageBytes = 64L * 1024 * 1024;
            stats.audioBytes = 24L * 1024 * 1024;
            stats.apkBytes = 30L * 1024 * 1024;
            stats.videoBytes = 5L * 1024 * 1024;
            stats.pictureBytes = 2L * 1024 * 1024;
            page.renderStats(stats);

            String rows = allText(page.findViewById(R.id.storage_rows));
            assertTrue("应有应用缓存合计行", rows.contains("应用缓存合计"));
            assertTrue("图片缓存应单列", rows.contains("其中：图片缓存"));
            assertTrue("图片缓存值应为 64.0MB", rows.contains("64.0MB"));
            assertTrue("音频缓存应单列", rows.contains("其中：音频缓存"));
            assertTrue("音频缓存值应为 24.0MB", rows.contains("24.0MB"));
            assertTrue("其余应归入其他缓存", rows.contains("其中：其他缓存"));
            assertTrue("其他缓存应为 12.0MB（100-64-24）", rows.contains("12.0MB"));
            assertTrue("安装包应单独列出", rows.contains("安装包"));
            assertTrue(rows.contains("30.0MB"));
        }
    }

    @Test
    public void clearButtonOpensConfirmationWithoutDeletingImmediately() {
        try (ActivityController<StorageUsageActivity> controller =
                     Robolectric.buildActivity(StorageUsageActivity.class).setup()) {
            StorageUsageActivity page = controller.get();
            MaterialButton button = page.findViewById(R.id.clear_cache_button);
            button.performClick();

            Dialog dialog = ShadowDialog.getLatestDialog();
            assertNotNull("点击清理应先弹确认框", dialog);
            assertTrue(dialog.isShowing());
            TextView title = dialog.findViewById(R.id.dialog_title);
            assertNotNull(title);
            assertEquals("清理应用缓存", title.getText().toString());
            TextView message = dialog.findViewById(R.id.dialog_message);
            assertNotNull(message);
            assertTrue("确认文案应写明不会删除账号/设置/下载内容",
                    message.getText().toString().contains("不会删除登录信息"));
            dialog.dismiss();
        }
    }

    private static String allText(View root) {
        StringBuilder builder = new StringBuilder();
        collectText(root, builder);
        return builder.toString();
    }

    private static void collectText(View view, StringBuilder builder) {
        if (view instanceof TextView) {
            builder.append(((TextView) view).getText()).append('\n');
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectText(group.getChildAt(i), builder);
            }
        }
    }
}
