package com.RobinNotBad.BiliClient.activity.settings;

import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideImageCacheCleaner;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.button.MaterialButton;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowViewRootImpl;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayDeque;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, qualifiers = "w192dp-h192dp-round-xhdpi",
        shadows = {StorageImageCacheActionTest.Work.class, StorageImageCacheActionTest.Owner.class})
public class StorageImageCacheActionTest {
    @Implements(value = CenterThreadPool.class, isInAndroidSdk = false)
    public static class Work {
        static boolean capture;
        static final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        @Implementation protected static void run(Runnable job) {
            if (capture) tasks.add(job);
        }
    }

    @Implements(value = GlideImageCacheCleaner.class, isInAndroidSdk = false)
    public static class Owner {
        static int calls;
        static GlideImageCacheCleaner.Result result;
        static int submissions;
        @Implementation protected static void submit(Context context, GlideImageCacheCleaner.Completion completion) {
            submissions++;
            assertSame(context, context.getApplicationContext());
            Work.tasks.add(() -> {
                calls++;
                completion.done(result);
            });
        }
    }

    private Context previousContext;
    private SharedPreferences previousPrefs, prefs;

    @Before public void setup() {
        previousContext = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        Context app = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = app;
        prefs = app.getSharedPreferences("storage_image_cleanup_fixture", Context.MODE_PRIVATE);
        prefs.edit().clear().putBoolean("setup", true).putBoolean("crash_report_enabled_v2", false)
                .putFloat("dpi", 1.8f).commit();
        SharedPreferencesUtil.sharedPreferences = prefs;
        Work.capture = false;
        Work.tasks.clear();
        Owner.calls = 0;
        Owner.submissions = 0;
        Owner.result = GlideImageCacheCleaner.Result.EMPTY;
    }

    @After public void restore() {
        Work.capture = false;
        Work.tasks.clear();
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previousContext;
    }

    @Test public void cancelDoesNotQueueCleanupAndConfirmationStatesScope() {
        try (ActivityController<StorageUsageActivity> controller =
                     Robolectric.buildActivity(StorageUsageActivity.class).setup()) {
            StorageUsageActivity page = controller.get();
            controller.windowFocusChanged(true);
            MaterialButton button = page.findViewById(R.id.storage_clear_image_cache);
            assertEquals("清理图片缓存", button.getText().toString());
            assertTrue(button.isEnabled());
            Work.capture = true;
            assertTrue(button.performClick());
            Dialog confirm = ownedDialog(page);
            assertNotNull(confirm);
            assertTrue(confirm.isShowing());
            String message = ((TextView) confirm.findViewById(R.id.dialog_message)).getText().toString();
            assertTrue(message.contains("Glide 图片磁盘缓存"));
            assertTrue(message.contains("不会删除已下载图片或视频"));
            assertTrue(message.contains("音频缓存"));
            assertTrue(message.contains("账号和设置"));
            assertTrue(Work.tasks.isEmpty());
            assertEquals(0, Owner.submissions);
            assertEquals(0, Owner.calls);
            focus(confirm, true);
            clickButton(confirm, "取消");
            Work.capture = false;
            assertTrue(Work.tasks.isEmpty());
            assertTrue(button.isEnabled());
            assertEquals(0, Owner.calls);
        }
    }

    @Test public void onlyExplicitConfirmationRunsOwnerOnceAndDisplaysFailureHonestly() {
        try (ActivityController<StorageUsageActivity> controller =
                     Robolectric.buildActivity(StorageUsageActivity.class).setup()) {
            StorageUsageActivity page = controller.get();
            controller.windowFocusChanged(true);
            MaterialButton button = page.findViewById(R.id.storage_clear_image_cache);
            TextView result = page.findViewById(R.id.storage_image_cleanup_status);
            Owner.result = GlideImageCacheCleaner.Result.FAILED;
            button.performClick();
            Work.capture = true;
            focus(ownedDialog(page), true);
            clickButton(ownedDialog(page), "清理");
            Work.capture = false;
            assertFalse(button.isEnabled());
            assertEquals(1, Work.tasks.size());
            Work.capture = true;
            button.performClick(); // Even an injected duplicate activation cannot queue another job.
            Work.capture = false;
            assertEquals(1, Work.tasks.size());
            assertEquals(1, Owner.submissions);
            assertEquals(0, Owner.calls);
            assertTrue(result.getText().toString().contains("正在"));
            Work.tasks.remove().run(); // Fake only the owner; no real user files or network.
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1, Owner.calls);
            assertTrue(button.isEnabled());
            assertTrue(result.getText().toString().contains("失败"));
            assertTrue(Work.tasks.isEmpty());
        }
    }

    @Test public void residualCacheIsNotReportedAsAllCleared() {
        try (ActivityController<StorageUsageActivity> controller =
                     Robolectric.buildActivity(StorageUsageActivity.class).setup()) {
            StorageUsageActivity page = controller.get();
            controller.windowFocusChanged(true);
            Owner.result = GlideImageCacheCleaner.Result.REMAINING;
            page.findViewById(R.id.storage_clear_image_cache).performClick();
            Work.capture = true;
            focus(ownedDialog(page), true);
            clickButton(ownedDialog(page), "清理");
            Work.capture = false;
            assertEquals(1, Work.tasks.size());
            Work.tasks.remove().run();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            TextView status = page.findViewById(R.id.storage_image_cleanup_status);
            assertTrue(status.getText().toString().contains("仍检测到图片缓存"));
            assertFalse(status.getText().toString().contains("未发现剩余文件"));
            assertEquals(1, Owner.calls);
        }
    }

    @Test public void unfocusedOrStoppedConfirmationCannotAuthorizeCleanup() {
        try (ActivityController<StorageUsageActivity> controller =
                     Robolectric.buildActivity(StorageUsageActivity.class).setup()) {
            StorageUsageActivity page = controller.get();
            controller.windowFocusChanged(true);
            MaterialButton button = page.findViewById(R.id.storage_clear_image_cache);
            button.performClick();
            Dialog first = ownedDialog(page);
            focus(first, false);
            clickButton(first, "清理");
            assertEquals(0, Owner.submissions);
            controller.windowFocusChanged(true);
            button.performClick();
            Dialog stale = ownedDialog(page);
            focus(stale, true);
            View stalePositive = findButton(stale.getWindow().getDecorView(), "清理");
            assertNotNull(stalePositive);
            controller.pause().stop();
            assertFalse(stale.isShowing());
            stalePositive.performClick();
            assertEquals(0, Owner.submissions);
            assertTrue(Work.tasks.isEmpty());
        }
    }

    @Test public void confirmedBackgroundCompletionDoesNotRestartScanUntilVisibleAgain() {
        try (ActivityController<StorageUsageActivity> controller =
                     Robolectric.buildActivity(StorageUsageActivity.class).setup()) {
            StorageUsageActivity page = controller.get();
            controller.windowFocusChanged(true);
            page.findViewById(R.id.storage_clear_image_cache).performClick();
            Dialog dialog = ownedDialog(page);
            focus(dialog, true);
            clickButton(dialog, "清理");
            assertEquals(1, Owner.submissions);
            controller.pause().stop();
            assertNull(ReflectionHelpers.getField(page, "activeScan"));
            Work.tasks.remove().run();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(1, Owner.calls);
            assertNull("background must not start a scan", ReflectionHelpers.getField(page, "activeScan"));
            controller.restart().start().resume();
            assertNotNull(ReflectionHelpers.getField(page, "activeScan"));
            TextView status = page.findViewById(R.id.storage_image_cleanup_status);
            assertTrue(status.getText().toString().contains("图片磁盘缓存为空"));
            assertTrue(page.findViewById(R.id.storage_clear_image_cache).isEnabled());
        }
    }

    private static Dialog ownedDialog(StorageUsageActivity page) {
        Dialog dialog = ReflectionHelpers.getField(page, "confirmation");
        assertNotNull("the page's current confirmation exists", dialog);
        assertSame("fixture operates only on the exact shown confirmation", dialog, ShadowDialog.getLatestDialog());
        return dialog;
    }

    private static void focus(Dialog dialog, boolean focused) {
        View decor = dialog.getWindow().getDecorView();
        // Robolectric's own ActivityController.windowFocusChanged flushes the
        // pending window traversal before it accesses a ViewRoot. Dialog.show()
        // likewise schedules this work; a synchronous performClick need not
        // have attached its new window yet. Drive the real test window, never
        // shadow every window as focused.
        org.robolectric.shadows.ShadowLooper main = Shadows.shadowOf(Looper.getMainLooper());
        Object root = ReflectionHelpers.callInstanceMethod(decor, "getViewRootImpl");
        if (root == null) {
            main.idle();
            root = ReflectionHelpers.callInstanceMethod(decor, "getViewRootImpl");
            if (root == null) {
                main.idleFor(100, java.util.concurrent.TimeUnit.MILLISECONDS);
                root = ReflectionHelpers.callInstanceMethod(decor, "getViewRootImpl");
            }
            assertNotNull("the shown dialog must have its own real test ViewRoot after bounded traversal", root);
            ShadowViewRootImpl resize = Shadow.extract(root);
            resize.callDispatchResized();
        }
        assertTrue(dialog.isShowing() && decor.isAttachedToWindow() && decor.isShown());
        ShadowViewRootImpl shadow = Shadow.extract(root);
        shadow.callWindowFocusChanged(focused);
        main.idle();
        assertSame("the same shown dialog root", root, ReflectionHelpers.callInstanceMethod(decor, "getViewRootImpl"));
        assertEquals("simulated focus event on the shown dialog decor", focused, decor.hasWindowFocus());
    }

    private static void clickButton(Dialog dialog, String label) {
        View found = findButton(dialog.getWindow().getDecorView(), label);
        assertNotNull("缺少弹窗操作：" + label, found);
        assertTrue(found.performClick());
    }

    private static View findButton(View current, String label) {
        if (current instanceof MaterialButton && label.contentEquals(((MaterialButton) current).getText()))
            return current;
        if (current instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) current;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findButton(group.getChildAt(i), label);
                if (found != null) return found;
            }
        }
        return null;
    }
}
