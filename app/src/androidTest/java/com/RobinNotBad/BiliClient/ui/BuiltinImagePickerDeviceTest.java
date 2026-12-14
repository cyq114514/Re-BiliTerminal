package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.View;

import androidx.activity.result.contract.ActivityResultContracts;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.image.BuiltinImagePickerActivity;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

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
