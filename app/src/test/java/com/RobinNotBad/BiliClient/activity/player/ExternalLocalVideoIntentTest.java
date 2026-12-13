package com.RobinNotBad.BiliClient.activity.player;

import android.content.Intent;
import android.content.Context;
import android.net.Uri;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ExternalLocalVideoIntentTest {
    private Intent intent(String uri) {
        return new Intent(Intent.ACTION_VIEW)
                .setDataAndType(Uri.parse(uri), "video/mp4")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    @Test public void acceptsOnlyExplicitMp4ContentViewWithReadFlag() {
        Intent good = intent("content://other.provider/file/1");
        assertEquals(good.getData(), ExternalLocalVideoActivity.acceptedUri(good));
        good.setFlags(0);
        assertNull(ExternalLocalVideoActivity.acceptedUri(good));
        good = intent("content://other.provider/file/1").setAction(Intent.ACTION_SEND);
        assertNull(ExternalLocalVideoActivity.acceptedUri(good));
        good.setAction(Intent.ACTION_VIEW).setDataAndType(good.getData(), "video/x-matroska");
        assertNull(ExternalLocalVideoActivity.acceptedUri(good));
    }

    @Test public void acceptsOnlyCanonicalPrivateImportFiles() throws IOException {
        Context context = RuntimeEnvironment.getApplication();
        File cache = context.getCacheDir().getCanonicalFile();
        File stash = new File(cache, "incoming_video");
        assertTrue(stash.isDirectory() || stash.mkdirs());
        File notImported = File.createTempFile("incoming-", ".mp4", cache);
        File imported = File.createTempFile("incoming-", ".mp4", stash);
        assertEquals(imported, IncomingVideoCache.checkedCacheFile(context, imported.getPath()));
        assertThrows(IOException.class, () -> IncomingVideoCache.checkedCacheFile(context, notImported.getPath()));
        String exactAlias = new File(stash, "../incoming_video/" + imported.getName()).getPath();
        assertThrows(IOException.class, () -> IncomingVideoCache.checkedCacheFile(context, exactAlias));
    }

    @Test public void rejectsFilePathsRemoteUrlsAndCrossUserAuthorities() {
        assertNull(ExternalLocalVideoActivity.acceptedUri(intent("file:///sdcard/movie.mp4")));
        assertNull(ExternalLocalVideoActivity.acceptedUri(intent("https://example.invalid/movie.mp4")));
        assertNull(ExternalLocalVideoActivity.acceptedUri(intent("content://10@other.provider/movie.mp4")));
        assertNull(ExternalLocalVideoActivity.acceptedUri(intent("content://other.provider/movie.mp4#fragment")));
    }
}
