package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.activity.result.contract.ActivityResultContracts;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.activity.image.BuiltinImagePickerActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, application = android.app.Application.class)
public class PickImageUtilTest {
    private final Context context = ApplicationProvider.getApplicationContext();

    @Test public void singleAndMultipleImageRequestsUseExplicitPrivatePickerIntents() {
        Intent single = BuiltinImagePickerActivity.intent(context, 1);
        Intent multiple = BuiltinImagePickerActivity.intent(context, 4);
        for (Intent intent : Arrays.asList(single, multiple)) {
            assertEquals(BuiltinImagePickerActivity.class.getName(), intent.getComponent().getClassName());
            assertEquals(context.getPackageName(), intent.getComponent().getPackageName());
            assertNull(intent.getAction());
        }
        assertEquals(1, single.getIntExtra("max_images", -1));
        assertEquals(4, multiple.getIntExtra("max_images", -1));
    }

    @Test public void resultContractDeduplicatesOrderedClipsAndTreatsCancellationAsEmpty() {
        Uri first = Uri.parse("content://media/external/images/media/1");
        Uri second = Uri.parse("content://media/external/images/media/2");
        ClipData clip = ClipData.newRawUri("images", first);
        clip.addItem(new ClipData.Item(second));
        clip.addItem(new ClipData.Item(first));
        Intent result = new Intent().setData(first);
        result.setClipData(clip);
        ActivityResultContracts.GetContent single = new ActivityResultContracts.GetContent();
        assertEquals(first, single.parseResult(Activity.RESULT_OK, result));
        assertNull(single.parseResult(Activity.RESULT_CANCELED, result));
        assertNull(single.parseResult(Activity.RESULT_OK, null));
        ActivityResultContracts.GetMultipleContents parser = new ActivityResultContracts.GetMultipleContents();
        assertEquals(Arrays.asList(first, second), parser.parseResult(Activity.RESULT_OK, result));
        assertTrue(parser.parseResult(Activity.RESULT_CANCELED, result).isEmpty());
    }
}
