package com.RobinNotBad.BiliClient.util;

import android.app.Application;
import android.content.Context;
import android.util.Base64;

import androidx.test.core.app.ApplicationProvider;

import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestManager;
import com.bumptech.glide.load.engine.cache.DiskCache;
import com.bumptech.glide.request.FutureTarget;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/** A genuine Glide download-only cache entry from a synthetic, entirely local image. */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class GlideImageCacheOwnerTest {
    @Test
    public void actualGlideClearRemovesItsOwnEntryAndPreservesOtherPrivateFiles() throws Exception {
        // A previous Robolectric test may have initialized Glide in another app sandbox.
        Glide.tearDown();
        Context app = ApplicationProvider.getApplicationContext();
        File otherDir = new File(app.getCacheDir(), "incoming_video");
        assertTrue(otherDir.isDirectory() || otherDir.mkdirs());
        File sentinel = new File(otherDir, "synthetic-keep.mp4");
        byte[] keep = "not media, just a test sentinel".getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream out = new FileOutputStream(sentinel)) { out.write(keep); }
        // Synthetic one-pixel PNG; no login, URL, external service or downloaded content.
        byte[] image = Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aB1cAAAAASUVORK5CYII=", Base64.DEFAULT);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            File cached = worker.submit(() -> cache(app, image)).get(20, TimeUnit.SECONDS);
            File data = new File(app.getApplicationInfo().dataDir).getCanonicalFile();
            assertEquals(new File(data, "cache"), app.getCacheDir().getCanonicalFile());
            File expectedDir = new File(app.getCacheDir(), DiskCache.Factory.DEFAULT_DISK_CACHE_DIR).getCanonicalFile();
            assertEquals(expectedDir, cached.getCanonicalFile().getParentFile());
            assertTrue(cached.isFile());
            assertEquals("main-thread invocation is refused", GlideImageCacheCleaner.Result.FAILED,
                    GlideImageCacheCleaner.clear(app));
            assertTrue(cached.isFile());

            assertEquals(GlideImageCacheCleaner.Result.EMPTY,
                    worker.submit(() -> GlideImageCacheCleaner.clear(app)).get(10, TimeUnit.SECONDS));
            assertFalse("the real owner cached entry is gone", cached.exists());
            assertArrayEquals(keep, Files.readAllBytes(sentinel.toPath()));

            File regenerated = worker.submit(() -> cache(app, image)).get(20, TimeUnit.SECONDS);
            assertTrue("the normal Glide path still regenerates entries", regenerated.isFile());
            assertEquals(expectedDir, regenerated.getCanonicalFile().getParentFile());
            assertArrayEquals(keep, Files.readAllBytes(sentinel.toPath()));
        } finally {
            worker.shutdownNow();
            Glide.tearDown();
        }
    }

    private static File cache(Context app, byte[] image) throws Exception {
        RequestManager manager = Glide.with(app);
        FutureTarget<File> target = manager.downloadOnly().load(image).submit();
        try {
            return target.get(15, TimeUnit.SECONDS);
        } finally {
            manager.clear(target);
        }
    }
}
