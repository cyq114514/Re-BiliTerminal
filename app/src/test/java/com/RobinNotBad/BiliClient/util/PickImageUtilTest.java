package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.os.Process;
import android.content.Intent;
import android.net.Uri;

import androidx.activity.result.contract.ActivityResultContracts;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.activity.image.BuiltinImagePickerActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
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

    @Test public void onlyPinnedPlatformCanUseAmbientReadAndOnlyForACanonicalSystemImage() {
        ProviderInfo provider = new ProviderInfo();
        provider.packageName = "dev.rebili.fixture.media"; provider.name = provider.packageName + ".Provider";
        provider.authority = "media"; provider.exported = true;
        provider.applicationInfo = new ApplicationInfo();
        provider.applicationInfo.packageName = provider.packageName;
        provider.applicationInfo.uid = Process.myUid() + 100;
        provider.applicationInfo.flags = ApplicationInfo.FLAG_SYSTEM;
        Shadows.shadowOf(context.getPackageManager()).addOrUpdateProvider(provider);
        final boolean[] grant = {false}, storage = {true};
        Context permissions = new ContextWrapper(context) {
            @Override public int checkUriPermission(Uri uri, int pid, int uid, int mode) {
                return grant[0] && mode == Intent.FLAG_GRANT_READ_URI_PERMISSION
                        ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
            }
            @Override public int checkPermission(String name, int pid, int uid) {
                return storage[0] && android.Manifest.permission.READ_EXTERNAL_STORAGE.equals(name)
                        ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
            }
        };
        Uri valid = Uri.parse("content://media/external/images/media/7");
        assertTrue(PickImageUtil.externallyReadable(permissions, valid, true));
        assertFalse(PickImageUtil.externallyReadable(permissions, valid, false));
        for (String path : Arrays.asList("internal/images/media/7", "external/video/media/7", "external/images/media",
                "external/images/media/0", "external/images/media/7?query=x", "external/images/media/7#fragment")) {
            assertFalse(path, PickImageUtil.externallyReadable(permissions, Uri.parse("content://media/" + path), true));
        }
        storage[0] = false;
        assertFalse(PickImageUtil.externallyReadable(permissions, valid, true));
        grant[0] = true;
        assertTrue(PickImageUtil.externallyReadable(permissions, valid, false));
        assertFalse(PickImageUtil.externallyReadable(permissions, Uri.parse("file:///sdcard/example.png"), true));
        assertFalse(PickImageUtil.externallyReadable(permissions, Uri.parse("content://10@media/external/images/media/7"), true));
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
