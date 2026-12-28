package com.RobinNotBad.BiliClient.activity.dynamic.send;

import android.app.Activity;
import android.app.Application;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcel;
import android.os.SystemClock;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.dynamic.send.SendDynamicImageResultTest.DeferredActivity;
import com.RobinNotBad.BiliClient.activity.image.BuiltinImagePickerActivity;
import com.RobinNotBad.BiliClient.model.Stats;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.SendGuard;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.bumptech.glide.Glide;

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
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** Actual send-button admission and draft recreation; workers are counted but never executed. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class, qualifiers = "w320dp-h320dp-xhdpi",
        shadows = SendDynamicDraftLifecyclePolicyTest.Offline.class)
public class SendDynamicDraftLifecyclePolicyTest {
    private static final long EDIT_ID = 123456L;
    @Implements(value = CenterThreadPool.class, isInAndroidSdk = false)
    public static class Offline {
        static int submissions;
        static Thread admissionThread;
        @Implementation protected static void run(Runnable job) {
            // Count work admitted synchronously by the actual send click. Do
            // not retain or execute any worker, or access an external account.
            if (Thread.currentThread() == admissionThread) submissions++;
        }
    }

    private Context oldContext;
    private SharedPreferences oldPrefs, prefs;
    private Object oldForward;
    private File image;

    @Before public void setUp() throws Exception {
        Glide.tearDown();
        oldContext = BiliTerminal.context;
        oldPrefs = SharedPreferencesUtil.sharedPreferences;
        oldForward = TerminalContext.getInstance().getForwardContent();
        Context app = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = app;
        TerminalContext.getInstance().setForwardContent(null);
        prefs = app.getSharedPreferences("dynamic-draft-policy-fixture", Context.MODE_PRIVATE);
        assertTrue(prefs.edit().clear().putLong(SharedPreferencesUtil.mid, 1L)
                .putBoolean(SharedPreferencesUtil.cookie_refresh, true)
                .putBoolean("crash_report_enabled_v2", false)
                .putBoolean("crash_report_notice_v2", true)
                .putBoolean(SharedPreferencesUtil.SNACKBAR_ENABLE, false).commit());
        SharedPreferencesUtil.sharedPreferences = prefs;
        SendGuard.reset("dynamic_send");
        SendGuard.reset("dynamic_edit_" + EDIT_ID);
        Offline.submissions = 0;
        Offline.admissionThread = null;
        image = File.createTempFile("dynamic-policy-fixture-", ".png", app.getCacheDir());
        try (FileOutputStream output = new FileOutputStream(image)) {
            output.write(android.util.Base64.decode(
                    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aB1cAAAAASUVORK5CYII=",
                    android.util.Base64.DEFAULT));
        }
    }

    @After public void tearDown() {
        Glide.tearDown();
        if (image != null) image.delete();
        Offline.admissionThread = null;
        SendGuard.reset("dynamic_send");
        SendGuard.reset("dynamic_edit_" + EDIT_ID);
        if (prefs != null) prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = oldPrefs;
        BiliTerminal.context = oldContext;
        TerminalContext.getInstance().setForwardContent(oldForward);
    }

    @Test public void uploadingDraftDoesNotPermitSecondSubmissionAfterRecreationPastGuardWindow() {
        try (ActivityController<DeferredActivity> controller =
                     Robolectric.buildActivity(DeferredActivity.class).setup()) {
            DeferredActivity first = controller.get();
            first.bindRealComposeLayout();
            pickOne(first);
            ((EditText) first.findViewById(R.id.editText)).setText("合成待提交图片");
            assertTrue(first.findViewById(R.id.optVisibility).performClick());
            assertEquals(0, Offline.submissions);
            tapSend(first);
            assertEquals("one actual upload worker admitted", 1, Offline.submissions);
            assertTrue(ReflectionHelpers.<Boolean>getField(first, "sending"));

            pastSendGuard();
            controller.recreate();
            DeferredActivity replacement = controller.get();
            assertNotSame(first, replacement);
            // A regression would offer the old draft with sending=false.
            // Try that real path if exposed; the shadow never executes work.
            if (!replacement.isFinishing()) {
                replacement.bindRealComposeLayout();
                tapSend(replacement);
            }
            assertEquals("no second upload after the guard window", 1, Offline.submissions);
            assertTrue("uncertain previous submission returns instead of reopening the draft", replacement.isFinishing());
            assertTrue(ReflectionHelpers.<List<Uri>>getField(replacement, "imageUris").isEmpty());
            assertNull(replacement.findViewById(R.id.send));
        }
        // There is no process-global pending lock blocking a deliberate new draft.
        try (ActivityController<DeferredActivity> fresh =
                     Robolectric.buildActivity(DeferredActivity.class).setup()) {
            DeferredActivity page = fresh.get();
            page.bindRealComposeLayout();
            pickOne(page);
            tapSend(page);
            assertEquals("a subsequent explicit fresh draft is still admitted", 2, Offline.submissions);
        }
    }

    @Test public void editingSubmissionDoesNotRestartAfterParcelledStateRestore() {
        Intent intent = new Intent().putExtra("editId", EDIT_ID).putExtra("editText", "本地合成原文");
        Bundle saved = new Bundle();
        ActivityController<DeferredActivity> previous = Robolectric.buildActivity(DeferredActivity.class, intent).setup();
        try {
            DeferredActivity first = previous.get();
            first.bindRealComposeLayout();
            assertEquals(View.GONE, first.findViewById(R.id.addPic).getVisibility());
            ((EditText) first.findViewById(R.id.editText)).setText("本地合成修改");
            tapSend(first);
            assertEquals(1, Offline.submissions);
            pastSendGuard();
            previous.pause().stop().saveInstanceState(saved);
            assertFalse(saved.containsKey("send_dynamic.images"));
            assertFalse(saved.containsKey("send_dynamic.text"));
            assertTrue(saved.getBoolean("send_dynamic.in_flight", false));
        } finally {
            previous.destroy();
        }
        // Recover a parcelled Bundle rather than any old Activity instance.
        try (ActivityController<DeferredActivity> restored =
                     Robolectric.buildActivity(DeferredActivity.class, intent).setup(parcelRoundTrip(saved))) {
            DeferredActivity replacement = restored.get();
            if (!replacement.isFinishing()) {
                replacement.bindRealComposeLayout();
                tapSend(replacement);
            }
            assertTrue(replacement.isFinishing());
            assertEquals("no second edit worker", 1, Offline.submissions);
            assertNull(replacement.findViewById(R.id.send));
        }
    }

    private static Bundle parcelRoundTrip(Bundle saved) {
        Parcel writer = Parcel.obtain(), reader = Parcel.obtain();
        try {
            writer.writeBundle(saved);
            byte[] bytes = writer.marshall();
            reader.unmarshall(bytes, 0, bytes.length);
            reader.setDataPosition(0);
            Bundle restored = reader.readBundle(DeferredActivity.class.getClassLoader());
            assertNotNull(restored);
            return restored;
        } finally {
            writer.recycle();
            reader.recycle();
        }
    }

    @Test public void normalSavedImagesAndOptionsAreNotRestoredIntoEditOrForward() {
        Bundle saved = normalDraftState();
        Intent edit = new Intent().putExtra("editId", EDIT_ID).putExtra("editText", "仅编辑文本");
        try (ActivityController<DeferredActivity> controller =
                     Robolectric.buildActivity(DeferredActivity.class, edit).setup(parcelRoundTrip(saved))) {
            DeferredActivity page = controller.get();
            page.bindRealComposeLayout();
            assertNotImageCompose(page);
            assertEquals("仅编辑文本", text(page, R.id.editText));
        }
        VideoInfo forward = new VideoInfo();
        forward.title = "本地合成转发";
        forward.cover = "";
        forward.stats = new Stats();
        UserInfo author = new UserInfo();
        author.name = "本地合成作者";
        forward.staff.add(author);
        TerminalContext.getInstance().setForwardContent(forward);
        try (ActivityController<DeferredActivity> controller =
                     Robolectric.buildActivity(DeferredActivity.class).setup(parcelRoundTrip(saved))) {
            DeferredActivity page = controller.get();
            page.bindRealComposeLayout();
            assertNotImageCompose(page);
            // A recreated forward page may lose its old non-persistable
            // display object. That must not turn it into a new image post.
            controller.recreate();
            controller.get().bindRealComposeLayout();
            assertNotImageCompose(controller.get());
        }
        assertEquals(0, Offline.submissions);
    }

    private Bundle normalDraftState() {
        Bundle state = new Bundle();
        ActivityController<DeferredActivity> controller = Robolectric.buildActivity(DeferredActivity.class).setup();
        try {
            DeferredActivity page = controller.get();
            page.bindRealComposeLayout();
            pickOne(page);
            assertTrue(page.findViewById(R.id.optVisibility).performClick());
            assertTrue(page.findViewById(R.id.optComment).performClick());
            assertEquals("仅自己可见", text(page, R.id.optVisibilityText));
            assertEquals("关闭评论", text(page, R.id.optCommentText));
            assertTrue(ReflectionHelpers.<Boolean>callInstanceMethod(page, "applySchedule",
                    ReflectionHelpers.ClassParameter.from(long.class, System.currentTimeMillis() / 1000L + 3600)));
            assertNotEquals("定时发布：关", text(page, R.id.optTimerText));
            ((EditText) page.findViewById(R.id.editText)).setText("正常草稿");
            controller.pause().stop().saveInstanceState(state);
            return state;
        } finally {
            controller.destroy();
        }
    }

    private void pickOne(DeferredActivity page) {
        assertTrue(page.findViewById(R.id.addPic).performClick());
        ShadowActivity.IntentForResult request = Shadows.shadowOf(page).getNextStartedActivityForResult();
        assertNotNull(request);
        assertEquals(BuiltinImagePickerActivity.class.getName(), request.intent.getComponent().getClassName());
        Uri uri = Uri.fromFile(image);
        Intent picked = new Intent().setData(uri);
        picked.setClipData(ClipData.newRawUri("images", uri));
        assertTrue(page.getActivityResultRegistry().dispatchResult(request.requestCode, Activity.RESULT_OK, picked));
        assertEquals(1, ((LinearLayout) page.findViewById(R.id.picsLayout)).getChildCount());
    }

    private static void tapSend(DeferredActivity page) {
        Offline.admissionThread = Thread.currentThread();
        try { assertTrue(page.findViewById(R.id.send).performClick()); }
        finally { Offline.admissionThread = null; }
    }

    private static void pastSendGuard() {
        long before = SystemClock.uptimeMillis();
        ShadowSystemClock.advanceBy(4, TimeUnit.SECONDS);
        assertTrue(SystemClock.uptimeMillis() - before > 3000);
    }

    private static String text(DeferredActivity page, int id) {
        return ((TextView) page.findViewById(id)).getText().toString();
    }

    private static void assertNotImageCompose(DeferredActivity page) {
        List<Uri> list = ReflectionHelpers.getField(page, "imageUris");
        assertTrue(list.isEmpty());
        assertEquals(View.GONE, page.findViewById(R.id.addPic).getVisibility());
        assertEquals(View.GONE, page.findViewById(R.id.optVisibility).getVisibility());
        assertEquals(View.GONE, page.findViewById(R.id.optComment).getVisibility());
        assertEquals(View.GONE, page.findViewById(R.id.optTimer).getVisibility());
        assertEquals(View.GONE, page.findViewById(R.id.picsPreview).getVisibility());
        assertEquals("所有人可见", text(page, R.id.optVisibilityText));
        assertEquals("允许评论", text(page, R.id.optCommentText));
        assertEquals("定时发布：关", text(page, R.id.optTimerText));
    }
}
