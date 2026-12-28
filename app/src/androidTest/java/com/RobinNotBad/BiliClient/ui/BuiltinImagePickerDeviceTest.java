package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.contract.ActivityResultContracts;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.activity.dynamic.send.SendDynamicActivity;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.RobinNotBad.BiliClient.activity.image.BuiltinImagePickerActivity;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.InputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.io.OutputStream;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.OkHttpClient;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class BuiltinImagePickerDeviceTest {
    @Test public void returnsLocalSingleAndMultipleImagesWithoutASystemPicker() throws Exception {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Uri red = null;
        Uri blue = null;
        try {
            red = insertFixture(target, 0xFFE22B30);
            blue = insertFixture(target, 0xFF2387DD);
            try (ActivityScenario<BuiltinImagePickerActivity> single = ActivityScenario.launchActivityForResult(
                    BuiltinImagePickerActivity.intent(target, 1))) {
                clickImage(single, red);
                assertEquals(Activity.RESULT_OK, single.getResult().getResultCode());
                Uri picked = single.getResult().getResultData().getData();
                assertNotNull(picked);
                assertEquals(ContentUris.parseId(red), ContentUris.parseId(picked));
                try (InputStream image = target.getContentResolver().openInputStream(picked)) {
                    Bitmap decoded = BitmapFactory.decodeStream(image);
                    assertNotNull(decoded);
                    try { assertEquals(0xFFE22B30, decoded.getPixel(1, 1)); }
                    finally { decoded.recycle(); }
                }
            }

            try (ActivityScenario<BuiltinImagePickerActivity> multiple = ActivityScenario.launchActivityForResult(
                    BuiltinImagePickerActivity.intent(target, 2))) {
                clickImage(multiple, blue);
                clickImage(multiple, red);
                multiple.onActivity(activity -> {
                    View done = activity.findViewById(R.id.builtin_picker_done);
                    assertTrue(done.isShown() && done.isEnabled());
                    assertTrue(done.performClick());
                });
                assertEquals(Activity.RESULT_OK, multiple.getResult().getResultCode());
                Intent result = multiple.getResult().getResultData();
                java.util.List<Uri> uris = new ActivityResultContracts.GetMultipleContents()
                        .parseResult(Activity.RESULT_OK, result);
                assertEquals(2, uris.size());
                assertEquals(ContentUris.parseId(blue), ContentUris.parseId(uris.get(0)));
                assertEquals(ContentUris.parseId(red), ContentUris.parseId(uris.get(1)));
            }

            try (ActivityScenario<BuiltinImagePickerActivity> cancel = ActivityScenario.launchActivityForResult(
                    BuiltinImagePickerActivity.intent(target, 2))) {
                clickImage(cancel, blue);
                cancel.onActivity(Activity::finish);
                assertEquals(Activity.RESULT_CANCELED, cancel.getResult().getResultCode());
            }
        } finally {
            if (red != null) target.getContentResolver().delete(red, null, null);
            if (blue != null) target.getContentResolver().delete(blue, null, null);
        }
    }

    /** Real Compose -> private picker -> decoded previews, recreation and removal, never publish. */
    @Test public void dynamicComposeKeepsRealPickedImagesAfterRecreation() throws Exception {
        Instrumentation runner = InstrumentationRegistry.getInstrumentation();
        Context target = runner.getTargetContext();
        assertTrue("disposable signed-out test emulator required", BuildConfig.DEBUG
                && "com.RobinNotBad.BiliClient.re.test".equals(target.getPackageName())
                && ("goldfish".equals(android.os.Build.HARDWARE) || "ranchu".equals(android.os.Build.HARDWARE)));
        SharedPreferences prefs = target.getSharedPreferences("default", Context.MODE_PRIVATE);
        assertSame(prefs, SharedPreferencesUtil.getSharedPreferences());
        String mid = SharedPreferencesUtil.mid;
        boolean hadMid = prefs.contains(mid);
        assertEquals(0L, prefs.getLong(mid, 0L));
        assertNull(TerminalContext.getInstance().getForwardContent());
        Uri red = null, blue = null;
        Throwable primary = null;
        OfflineComposeClient offline = null;
        try {
            offline = new OfflineComposeClient();
            // Only the local UID admission check is synthetic; no cookie or
            // account request is supplied, and the content is never submitted.
            assertTrue(prefs.edit().putLong(mid, 1L).commit());
            red = insertFixture(target, 0xFFE22B30);
            blue = insertFixture(target, 0xFF2387DD);
            try (ActivityScenario<SendDynamicActivity> compose = ActivityScenario.launch(
                    new Intent(target, SendDynamicActivity.class))) {
                awaitCompose(compose, new int[0]);
                Instrumentation.ActivityMonitor monitor = runner.addMonitor(
                        BuiltinImagePickerActivity.class.getName(), null, false);
                try {
                    compose.onActivity(activity -> {
                        ((EditText) activity.findViewById(R.id.editText)).setText("合成动态草稿");
                        assertTrue(activity.findViewById(R.id.optVisibility).performClick());
                        assertTrue(activity.findViewById(R.id.addPic).performClick());
                    });
                    Activity picker = runner.waitForMonitorWithTimeout(monitor, 10000);
                    assertTrue("actual compose launched private picker", picker instanceof BuiltinImagePickerActivity);
                    clickImage(runner, picker, blue);
                    clickImage(runner, picker, red);
                    runner.runOnMainSync(() -> {
                        View done = picker.findViewById(R.id.builtin_picker_done);
                        assertNotNull(done);
                        assertTrue(done.isEnabled() && done.performClick());
                    });
                } finally {
                    runner.removeMonitor(monitor);
                }
                awaitCompose(compose, new int[]{0xFF2387DD, 0xFFE22B30});
                compose.recreate();
                awaitCompose(compose, new int[]{0xFF2387DD, 0xFFE22B30});
                compose.onActivity(activity -> {
                    assertEquals("合成动态草稿", ((EditText) activity.findViewById(R.id.editText)).getText().toString());
                    assertEquals("仅自己可见", ((TextView) activity.findViewById(R.id.optVisibilityText)).getText().toString());
                    LinearLayout row = activity.findViewById(R.id.picsLayout);
                    assertTrue(row.getChildAt(0).performClick());
                });
                awaitCompose(compose, new int[]{0xFFE22B30});
                compose.onActivity(activity -> {
                    LinearLayout row = activity.findViewById(R.id.picsLayout);
                    assertTrue(row.getChildAt(0).performClick());
                });
                awaitCompose(compose, new int[0]);
            }
        } catch (Exception | Error failure) {
            primary = failure;
            throw failure;
        } finally {
            boolean restored = false, redGone = red == null, blueGone = blue == null, offlineRestored = offline == null;
            try {
                SharedPreferences.Editor edit = prefs.edit();
                if (hadMid) edit.putLong(mid, 0L); else edit.remove(mid);
                restored = edit.commit();
            } catch (Throwable ignored) { /* keep original assertion */ }
            try { if (red != null) redGone = target.getContentResolver().delete(red, null, null) == 1; }
            catch (Throwable ignored) { /* keep original assertion */ }
            try { if (blue != null) blueGone = target.getContentResolver().delete(blue, null, null) == 1; }
            catch (Throwable ignored) { /* keep original assertion */ }
            // Keep the network block installed until the synthetic UID is gone.
            try {
                if (offline != null) {
                    offline.close();
                    offlineRestored = offline.requests.get() == 0;
                }
            } catch (Throwable ignored) { /* keep original assertion */ }
            if (!restored || !redGone || !blueGone || !offlineRestored) {
                AssertionError cleanup = new AssertionError("synthetic compose fixture cleanup or offline proof incomplete");
                if (primary == null) throw cleanup;
                try { primary.addSuppressed(cleanup); }
                catch (Throwable ignored) { /* the original test failure remains primary */ }
            }
        }
    }

    /** No actual request is needed by Compose or the local picker. Reject any
     * unexpected app OkHttp request before DNS/network, then restore the owner. */
    private static final class OfflineComposeClient implements AutoCloseable {
        final AtomicInteger requests = new AtomicInteger();
        final AtomicReference<OkHttpClient> slot;
        final OkHttpClient block, previous;

        @SuppressWarnings("unchecked") OfflineComposeClient() throws Exception {
            Field field = NetWorkUtil.class.getDeclaredField("INSTANCE");
            field.setAccessible(true);
            slot = (AtomicReference<OkHttpClient>) field.get(null);
            block = new OkHttpClient.Builder().addInterceptor(chain -> {
                requests.incrementAndGet();
                throw new IOException("synthetic compose device test is offline");
            }).build();
            previous = slot.getAndSet(block);
        }

        @Override public void close() {
            assertTrue("offline fixture no longer owns client", slot.compareAndSet(block, previous));
        }
    }

    private static void awaitCompose(ActivityScenario<SendDynamicActivity> compose, int[] colors) {
        long limit = SystemClock.elapsedRealtime() + 10000;
        while (SystemClock.elapsedRealtime() < limit) {
            AtomicBoolean ready = new AtomicBoolean();
            compose.onActivity(activity -> {
                LinearLayout row = activity.findViewById(R.id.picsLayout);
                View preview = activity.findViewById(R.id.picsPreview);
                View add = activity.findViewById(R.id.addPic);
                if (row == null || preview == null || add == null || !activity.hasWindowFocus()
                        || !add.isEnabled() || row.getChildCount() != colors.length
                        || preview.getVisibility() != (colors.length == 0 ? View.GONE : View.VISIBLE)) return;
                for (int i = 0; i < colors.length; i++) {
                    View child = row.getChildAt(i);
                    if (!(child instanceof ImageView) || !(((ImageView) child).getDrawable() instanceof BitmapDrawable)) return;
                    Bitmap bitmap = ((BitmapDrawable) ((ImageView) child).getDrawable()).getBitmap();
                    if (bitmap == null || bitmap.isRecycled()) return;
                    Bitmap readable = bitmap.getConfig() == Bitmap.Config.HARDWARE
                            ? bitmap.copy(Bitmap.Config.ARGB_8888, false) : bitmap;
                    if (readable == null) return;
                    int actual;
                    try { actual = readable.getPixel(readable.getWidth() / 2, readable.getHeight() / 2); }
                    finally { if (readable != bitmap) readable.recycle(); }
                    if (Math.abs(android.graphics.Color.red(actual) - android.graphics.Color.red(colors[i])) > 16
                            || Math.abs(android.graphics.Color.green(actual) - android.graphics.Color.green(colors[i])) > 16
                            || Math.abs(android.graphics.Color.blue(actual) - android.graphics.Color.blue(colors[i])) > 16) return;
                }
                ready.set(true);
            });
            if (ready.get()) return;
            SystemClock.sleep(100);
        }
        fail("actual compose preview count, visibility or decoded synthetic image did not match");
    }

    private static void clickImage(Instrumentation runner, Activity picker, Uri uri) {
        long id = ContentUris.parseId(uri);
        long limit = SystemClock.elapsedRealtime() + 10000;
        while (SystemClock.elapsedRealtime() < limit) {
            AtomicBoolean clicked = new AtomicBoolean();
            runner.runOnMainSync(() -> {
                RecyclerView grid = picker.findViewById(R.id.recyclerView);
                if (grid == null || !picker.hasWindowFocus()) return;
                RecyclerView.ViewHolder row = grid.findViewHolderForItemId(id);
                if (row != null) clicked.set(row.itemView.performClick());
            });
            if (clicked.get()) return;
            SystemClock.sleep(100);
        }
        fail("actual compose picker did not show synthetic image");
    }

    private static Uri insertFixture(Context target, int color) throws Exception {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, "picker-fixture-" + UUID.randomUUID() + ".png");
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ReBiliPickerFixture");
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = target.getContentResolver().insert(
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values);
        assertNotNull(uri);
        Bitmap bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
        try (OutputStream output = target.getContentResolver().openOutputStream(uri)) {
            assertNotNull(output);
            bitmap.eraseColor(color);
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } catch (Exception | AssertionError failure) {
            target.getContentResolver().delete(uri, null, null);
            throw failure;
        } finally {
            bitmap.recycle();
        }
        values.clear();
        values.put(MediaStore.Images.Media.IS_PENDING, 0);
        try {
            assertEquals(1, target.getContentResolver().update(uri, values, null, null));
        } catch (RuntimeException | AssertionError failure) {
            target.getContentResolver().delete(uri, null, null);
            throw failure;
        }
        return uri;
    }

    private static void clickImage(ActivityScenario<BuiltinImagePickerActivity> scenario, Uri uri) {
        long id = ContentUris.parseId(uri);
        long limit = SystemClock.elapsedRealtime() + 10000;
        while (SystemClock.elapsedRealtime() < limit) {
            AtomicBoolean clicked = new AtomicBoolean();
            scenario.onActivity(activity -> {
                RecyclerView grid = activity.findViewById(R.id.recyclerView);
                RecyclerView.ViewHolder row = grid.findViewHolderForItemId(id);
                if (row != null) clicked.set(row.itemView.performClick());
            });
            if (clicked.get()) return;
            SystemClock.sleep(100);
        }
        fail("Synthetic image is missing from the built-in picker");
    }
}
