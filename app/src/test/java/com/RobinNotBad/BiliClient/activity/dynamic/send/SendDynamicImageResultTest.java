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
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.image.BuiltinImagePickerActivity;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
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
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

/** Actual compose button, picker contract, saved ActivityResult registry and preview behavior.
 * Only inflation timing is controlled so the previously crashing interleaving is deterministic. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class, qualifiers = "w320dp-h320dp-xhdpi",
        shadows = SendDynamicImageResultTest.Offline.class)
public class SendDynamicImageResultTest {
    @Implements(value = CenterThreadPool.class, isInAndroidSdk = false)
    public static class Offline {
        @Implementation protected static void run(Runnable job) {}
    }

    public static class DeferredActivity extends SendDynamicActivity {
        private int layoutId;
        private int refusedRequest = -1;
        Uri grantedDocument;
        @Override public int checkUriPermission(Uri uri, int pid, int uid, int flags) {
            if (grantedDocument != null && grantedDocument.equals(uri) && flags == Intent.FLAG_GRANT_READ_URI_PERMISSION)
                return android.content.pm.PackageManager.PERMISSION_GRANTED;
            return super.checkUriPermission(uri, pid, uid, flags);
        }
        @Override public void startActivityForResult(Intent outgoing, int code, Bundle options) {
            if (Intent.ACTION_GET_CONTENT.equals(outgoing.getAction()) || Intent.ACTION_OPEN_DOCUMENT.equals(outgoing.getAction()))
                refusedRequest = code; // Observe only. Real BaseActivity/Instrumentation owns all launches.
            super.startActivityForResult(outgoing, code, options);
        }
        private InflateCallBack deferred;

        @Override protected void onCreate(Bundle state) {
            setTheme(R.style.Theme_BiliClient);
            super.onCreate(state);
        }

        @Override protected void asyncInflate(int id, InflateCallBack callback) {
            // The real BaseActivity also installs a loading view first. Retain
            // the real SendDynamicActivity callback until explicitly released.
            setContentView(R.layout.activity_loading);
            layoutId = id;
            deferred = callback;
        }

        void bindRealComposeLayout() {
            assertNotNull("compose inflation must be pending", deferred);
            InflateCallBack callback = deferred;
            deferred = null;
            View root = getLayoutInflater().inflate(layoutId, null);
            setContentView(root);
            callback.finishInflate(root, layoutId);
        }
    }

    private Context previousContext;
    private SharedPreferences previousPrefs, prefs;
    private Object previousForward;
    private final List<File> fixtures = new ArrayList<>();

    @Before public void setUp() {
        Glide.tearDown();
        previousContext = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        previousForward = TerminalContext.getInstance().getForwardContent();
        Context app = ApplicationProvider.getApplicationContext();
        BiliTerminal.context = app;
        TerminalContext.getInstance().setForwardContent(null);
        prefs = app.getSharedPreferences("dynamic-image-result-fixture", Context.MODE_PRIVATE);
        assertTrue(prefs.edit().clear().putLong(SharedPreferencesUtil.mid, 1L)
                .putBoolean("crash_report_enabled_v2", false)
                .putBoolean("crash_report_notice_v2", true)
                .putBoolean(SharedPreferencesUtil.SNACKBAR_ENABLE, false).commit());
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After public void tearDown() {
        Glide.tearDown();
        for (File fixture : fixtures) fixture.delete();
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previousContext;
        TerminalContext.getInstance().setForwardContent(previousForward);
    }

    @Test public void pickerResultBeforeRecreatedLayoutKeepsDraftAndRemovablePreviews() throws Exception {
        Uri a = image(), b = image(), c = image();
        try (ActivityController<DeferredActivity> controller =
                     Robolectric.buildActivity(DeferredActivity.class).setup()) {
            DeferredActivity first = controller.get();
            first.bindRealComposeLayout();
            EditText draft = first.findViewById(R.id.editText);
            draft.setText("合成动态草稿");
            draft.setSelection(2);
            assertTrue(first.findViewById(R.id.optVisibility).performClick());
            assertTrue(first.findViewById(R.id.optComment).performClick());
            long schedule = System.currentTimeMillis() / 1000L + 3600;
            assertTrue(ReflectionHelpers.<Boolean>callInstanceMethod(first, "applySchedule",
                    ReflectionHelpers.ClassParameter.from(long.class, schedule)));
            String timerLabel = text(first, R.id.optTimerText);

            deliver(first, launchPicker(first, 9), Activity.RESULT_OK, result(a, b));
            assertPreviews(first, a, b);
            assertTrue(previews(first).getChildAt(0).performClick());
            assertPreviews(first, b);

            ShadowActivity.IntentForResult outstanding = launchPicker(first, 8);
            controller.recreate();
            DeferredActivity replacement = controller.get();
            assertNotSame(first, replacement);
            assertNull("the replacement preview layout has not inflated",
                    replacement.findViewById(R.id.picsLayout));
            // Old production code throws in addPicPreview here. This is the
            // actual registered launcher callback, not a direct helper call.
            deliver(replacement, outstanding, Activity.RESULT_OK, result(b, c, c));
            assertNull(replacement.findViewById(R.id.picsLayout));
            assertEquals(Arrays.asList(b, c), selected(replacement));

            // Another recreation while the layout is pending must save the
            // accumulated URI state and the previously restored draft.
            controller.recreate();
            DeferredActivity finalPage = controller.get();
            assertNotSame(replacement, finalPage);
            finalPage.bindRealComposeLayout();
            assertPreviews(finalPage, b, c);
            assertEquals("合成动态草稿", text(finalPage, R.id.editText));
            assertEquals(2, ((EditText) finalPage.findViewById(R.id.editText)).getSelectionStart());
            assertEquals("仅自己可见", text(finalPage, R.id.optVisibilityText));
            assertEquals("关闭评论", text(finalPage, R.id.optCommentText));
            assertEquals(timerLabel, text(finalPage, R.id.optTimerText));

            deliver(finalPage, launchPicker(finalPage, 7), Activity.RESULT_CANCELED, null);
            assertPreviews(finalPage, b, c);
            assertTrue(previews(finalPage).getChildAt(0).performClick());
            assertPreviews(finalPage, c);
            assertTrue(previews(finalPage).getChildAt(0).performClick());
            assertPreviews(finalPage);
            assertEquals(9, launchPicker(finalPage, 9).intent.getIntExtra("max_images", -1));
        }
    }

    @Test public void savedStateRoundTripDeliversPendingResultOnStartAndCapsUniqueImages() throws Exception {
        Uri first = image();
        Uri[] rest = new Uri[9];
        for (int i = 0; i < rest.length; i++) rest[i] = image();
        Bundle saved = new Bundle();
        ShadowActivity.IntentForResult request;
        ActivityController<DeferredActivity> previous =
                Robolectric.buildActivity(DeferredActivity.class).setup();
        try {
            DeferredActivity page = previous.get();
            page.bindRealComposeLayout();
            deliver(page, launchPicker(page, 9), Activity.RESULT_OK, result(first));
            assertPreviews(page, first);
            request = launchPicker(page, 8);
            previous.pause().stop().saveInstanceState(saved);
        } finally {
            previous.destroy();
        }
        // Model a process-state round trip without depending on a static
        // Activity, View or list from the old instance.
        Bundle state = parcelRoundTrip(saved);
        try (ActivityController<DeferredActivity> restored =
                     Robolectric.buildActivity(DeferredActivity.class).create(state)) {
            DeferredActivity page = restored.get();
            assertNull(page.findViewById(R.id.picsLayout));
            // Queue the actual AndroidX result while CREATED; it is delivered
            // on START, which still precedes our delayed compose-layout bind.
            deliver(page, request, Activity.RESULT_OK, result(rest));
            restored.start().restoreInstanceState(state).postCreate(state).resume().visible();
            assertNull(page.findViewById(R.id.picsLayout));
            page.bindRealComposeLayout();
            List<Uri> expected = new ArrayList<>();
            expected.add(first);
            expected.addAll(Arrays.asList(rest).subList(0, 8));
            assertPreviews(page, expected.toArray(new Uri[0]));
            assertTrue(previews(page).getChildAt(1).performClick());
            expected.remove(1);
            assertPreviews(page, expected.toArray(new Uri[0]));
            deliver(page, launchPicker(page, 1), Activity.RESULT_OK, result(rest[8]));
            expected.add(rest[8]);
            assertPreviews(page, expected.toArray(new Uri[0]));
        }
    }

    private Uri image() throws Exception {
        File fixture = File.createTempFile("dynamic-picker-fixture-", ".png", BiliTerminal.context.getCacheDir());
        fixtures.add(fixture);
        try (FileOutputStream out = new FileOutputStream(fixture)) {
            out.write(android.util.Base64.decode(
                    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aB1cAAAAASUVORK5CYII=",
                    android.util.Base64.DEFAULT));
        }
        return Uri.fromFile(fixture);
    }

    @Test public void optInDispatchesMultipleAndCancelNeverOpensBuiltinEvenAfterRecreation() throws Exception {
        try (ActivityController<DeferredActivity> controller = Robolectric.buildActivity(DeferredActivity.class).setup()) {
            DeferredActivity page = controller.get();
            page.bindRealComposeLayout();
            assertFalse(prefs.contains(SharedPreferencesUtil.USE_SYSTEM_IMAGE_PICKER));
            deliver(page, launchPicker(page, 9), Activity.RESULT_CANCELED, null);
            assertTrue(prefs.edit().putBoolean(SharedPreferencesUtil.USE_SYSTEM_IMAGE_PICKER, true).commit());
            assertTrue(page.findViewById(R.id.addPic).performClick());
            ShadowActivity.IntentForResult external = Shadows.shadowOf(page).getNextStartedActivityForResult();
            assertNotNull(external);
            assertEquals(Intent.ACTION_GET_CONTENT, external.intent.getAction());
            assertTrue(external.intent.hasCategory(Intent.CATEGORY_OPENABLE));
            assertEquals("image/*", external.intent.getType());
            assertTrue(external.intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false));
            controller.recreate();
            DeferredActivity replacement = controller.get();
            replacement.bindRealComposeLayout();
            deliver(replacement, external, Activity.RESULT_CANCELED, result(image()));
            assertPreviews(replacement);
            assertNull(Shadows.shadowOf(replacement).getNextStartedActivityForResult());
            assertTrue(replacement.findViewById(R.id.addPic).performClick());
            ShadowActivity.IntentForResult again = Shadows.shadowOf(replacement).getNextStartedActivityForResult();
            assertEquals(Intent.ACTION_GET_CONTENT, again.intent.getAction());
            // Stand-in grant and provider metadata; exercise the real returned ClipData and
            // compose callback (not a claim about an OEM picker or Binder grant transfer).
            android.content.pm.ProviderInfo provider = new android.content.pm.ProviderInfo();
            provider.packageName = "dev.rebili.fixture.picker"; provider.name = provider.packageName + ".Provider";
            provider.authority = "fixture-rebili-images"; provider.exported = true;
            provider.applicationInfo = new android.content.pm.ApplicationInfo();
            provider.applicationInfo.packageName = provider.packageName;
            provider.applicationInfo.uid = android.os.Process.myUid() + 100;
            Shadows.shadowOf(replacement.getPackageManager()).addOrUpdateProvider(provider);
            Uri allowed = Uri.parse("content://fixture-rebili-images/document/7");
            replacement.grantedDocument = allowed;
            deliver(replacement, again, Activity.RESULT_OK, result(image(), allowed, allowed));
            assertPreviews(replacement, allowed);
            assertTrue(previews(replacement).getChildAt(0).performClick());
            assertTrue(prefs.edit().remove(SharedPreferencesUtil.USE_SYSTEM_IMAGE_PICKER).commit());
            deliver(replacement, launchPicker(replacement, 9), Activity.RESULT_CANCELED, null);
        }
    }

    @Test public void missingExternalFallsBackOnceAndLateCancelCannotEatRealSelection() throws Exception {
        assertTrue(prefs.edit().putBoolean(SharedPreferencesUtil.USE_SYSTEM_IMAGE_PICKER, true).commit());
        try (ActivityController<DeferredActivity> controller = Robolectric.buildActivity(DeferredActivity.class).setup()) {
            DeferredActivity page = controller.get();
            page.bindRealComposeLayout();
            Shadows.shadowOf(page.getApplication()).checkActivities(true);
            assertNull(new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("image/*").resolveActivity(page.getPackageManager()));
            ShadowActivity.IntentForResult builtin = launchPicker(page, 9);
            assertTrue("framework rejected the actual external launch", page.refusedRequest >= 0);
            assertNotEquals(page.refusedRequest, builtin.requestCode);
            page.getActivityResultRegistry().dispatchResult(page.refusedRequest, Activity.RESULT_CANCELED, null);
            Uri image = image();
            deliver(page, builtin, Activity.RESULT_OK, result(image));
            assertPreviews(page, image);
            assertTrue(prefs.getBoolean(SharedPreferencesUtil.USE_SYSTEM_IMAGE_PICKER, false));
            assertNull(Shadows.shadowOf(page).getNextStartedActivityForResult());
        }
    }

    @Test public void unrelatedMissingHandlerStillShowsBaseErrorAndDoesNotOpenPicker() {
        try (ActivityController<DeferredActivity> controller = Robolectric.buildActivity(DeferredActivity.class).setup()) {
            DeferredActivity page = controller.get();
            page.bindRealComposeLayout();
            Shadows.shadowOf(page.getApplication()).checkActivities(true);
            Intent missing = new Intent("dev.rebili.fixture.NONEXISTENT");
            assertNull(missing.resolveActivity(page.getPackageManager()));
            page.startActivityForResult(missing, 7);
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            assertEquals("这台设备没有可用的选择器/应用", org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
            assertNull(Shadows.shadowOf(page).getNextStartedActivityForResult());
        }
    }

    private static Bundle parcelRoundTrip(Bundle source) {
        Parcel writer = Parcel.obtain(), reader = Parcel.obtain();
        try {
            writer.writeBundle(source);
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

    private static ShadowActivity.IntentForResult launchPicker(DeferredActivity page, int limit) {
        View button = page.findViewById(R.id.addPic);
        assertTrue(button.isEnabled() && button.performClick());
        ShadowActivity.IntentForResult launch = Shadows.shadowOf(page).getNextStartedActivityForResult();
        assertNotNull("actual compose picker launch", launch);
        assertEquals(BuiltinImagePickerActivity.class.getName(), launch.intent.getComponent().getClassName());
        assertEquals(limit, launch.intent.getIntExtra("max_images", -1));
        return launch;
    }

    private static Intent result(Uri... uris) {
        ClipData clip = ClipData.newRawUri("images", uris[0]);
        for (int i = 1; i < uris.length; i++) clip.addItem(new ClipData.Item(uris[i]));
        Intent result = new Intent().setData(uris[0]).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        result.setClipData(clip);
        return result;
    }

    private static void deliver(DeferredActivity page, ShadowActivity.IntentForResult request,
                                int code, Intent data) {
        assertTrue("actual registered picker request survives recreation",
                page.getActivityResultRegistry().dispatchResult(request.requestCode, code, data));
    }

    private static List<Uri> selected(DeferredActivity page) {
        return new ArrayList<>(ReflectionHelpers.<List<Uri>>getField(page, "imageUris"));
    }

    private static LinearLayout previews(DeferredActivity page) {
        return page.findViewById(R.id.picsLayout);
    }

    private static String text(DeferredActivity page, int id) {
        return ((TextView) page.findViewById(id)).getText().toString();
    }

    private static void assertPreviews(DeferredActivity page, Uri... expected) {
        assertEquals(Arrays.asList(expected), selected(page));
        assertEquals(expected.length, previews(page).getChildCount());
        assertEquals(expected.length == 0 ? View.GONE : View.VISIBLE,
                page.findViewById(R.id.picsPreview).getVisibility());
    }
}
