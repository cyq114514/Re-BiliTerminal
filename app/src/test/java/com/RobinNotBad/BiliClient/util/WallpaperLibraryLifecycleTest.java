package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class WallpaperLibraryLifecycleTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private Context context;
    private SharedPreferences previousPrefs;

    @Before public void setUp() throws Exception {
        File base = temporary.newFolder();
        context = new ContextWrapper(RuntimeEnvironment.getApplication()) {
            @Override public File getFilesDir() { return base; }
        };
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = context.getSharedPreferences(
                "wallpaper-library-test", Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences.edit().clear().commit();
        resetProcessSnapshot();
    }

    @After public void tearDown() throws Exception {
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        resetProcessSnapshot();
    }

    @Test public void unreadableInputDoesNotCommitAnyAssetOrDeleteOriginal() throws Exception {
        File original = BackgroundManager.backgroundFile(context);
        assertTrue(original.createNewFile());
        assertEquals(WallpaperLibrary.ADD_FAILED, WallpaperLibrary.add(context,
                Uri.fromFile(new File(context.getFilesDir(), "missing-source.jpg"))));
        File library = WallpaperLibrary.file(context, 1).getParentFile();
        assertFalse(new File(library, "pending-source").exists());
        assertFalse(new File(library, "pending-jpeg").exists());
        assertEquals(0, WallpaperLibrary.availableMask(context));
        assertTrue(original.isFile());
        assertEquals(WallpaperRotation.ORIGINAL, WallpaperLibrary.getMode());
    }

    @Test public void stagingWriteFailureDoesNotEvictExistingSlot() throws Exception {
        File existing = WallpaperLibrary.file(context, 1);
        assertTrue(existing.getParentFile().mkdirs());
        try (FileOutputStream out = new FileOutputStream(existing)) {
            out.write(new byte[] {1, 2, 3});
        }
        // An occupied staging path deterministically fails the same FileOutputStream step as
        // a permissions/storage error; this is not a simulation of a genuinely full device.
        File staging = new File(existing.getParent(), "pending-source");
        assertTrue(staging.mkdir());
        File source = temporary.newFile();
        Uri uri = Uri.fromFile(source);
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            assertNotNull("The input is readable so only the intended staging step fails", input);
        }
        assertEquals(WallpaperLibrary.ADD_FAILED, WallpaperLibrary.add(context, uri));
        assertEquals(3, existing.length());
        assertFalse(WallpaperLibrary.file(context, 2).exists());
        assertFalse(new File(existing.getParent(), "pending-jpeg").exists());
        assertEquals(1, WallpaperLibrary.availableMask(context));
    }

    @Test public void modeChangesAreDeferredAndRotationRemembersLastColdStart() throws Exception {
        File first = WallpaperLibrary.file(context, 1);
        assertTrue(first.getParentFile().mkdirs());
        // Only existence is checked by the chooser; rendering is not exercised here.
        assertTrue(first.createNewFile());
        assertTrue(WallpaperLibrary.file(context, 3).createNewFile());
        WallpaperLibrary.start(context);
        assertEquals(0, WallpaperLibrary.getActiveSlot());
        WallpaperLibrary.setMode(WallpaperRotation.ROTATE);
        assertEquals(0, WallpaperLibrary.getActiveSlot());

        simulateColdStart();
        assertEquals(1, WallpaperLibrary.getActiveSlot());
        simulateColdStart();
        assertEquals(3, WallpaperLibrary.getActiveSlot());
        WallpaperLibrary.setIncluded(3, false);
        assertEquals(3, WallpaperLibrary.getActiveSlot());
        simulateColdStart();
        assertEquals(1, WallpaperLibrary.getActiveSlot());
        WallpaperLibrary.setMode(WallpaperRotation.ORIGINAL);
        assertEquals(1, WallpaperLibrary.getActiveSlot());
        simulateColdStart();
        assertEquals(0, WallpaperLibrary.getActiveSlot());
    }


    @Test public void invalidImageBytesDoNotPublishSlotOrLeaveStagingFiles() throws Exception {
        File source = temporary.newFile();
        try (FileOutputStream out = new FileOutputStream(source)) {
            out.write(new byte[] {1, 2, 3});
        }
        File original = BackgroundManager.backgroundFile(context);
        assertTrue(original.createNewFile());
        Uri uri = Uri.fromFile(source);
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            assertNotNull(input);
            assertEquals(1, input.read());
        }
        assertEquals(WallpaperLibrary.ADD_FAILED, WallpaperLibrary.add(context, uri));
        File directory = WallpaperLibrary.file(context, 1).getParentFile();
        assertTrue(directory.isDirectory());
        assertFalse(new File(directory, "pending-source").exists());
        assertFalse(new File(directory, "pending-jpeg").exists());
        assertEquals(0, WallpaperLibrary.availableMask(context));
        assertTrue(original.isFile());
    }

    @Test public void realDecodeUsesOriginalWhenColdStartSelectedCorruptSlot() throws Exception {
        File original = BackgroundManager.backgroundFile(context);
        Bitmap sample = Bitmap.createBitmap(12, 16, Bitmap.Config.ARGB_8888);
        try (FileOutputStream out = new FileOutputStream(original)) {
            sample.eraseColor(Color.RED);
            assertTrue(sample.compress(Bitmap.CompressFormat.JPEG, 90, out));
        } finally {
            sample.recycle();
        }
        File slot = WallpaperLibrary.file(context, 1);
        assertTrue(slot.getParentFile().mkdirs());
        try (FileOutputStream out = new FileOutputStream(slot)) {
            out.write(new byte[] {1, 2, 3});
        }
        WallpaperLibrary.setMode(WallpaperRotation.ROTATE);
        simulateColdStart();
        assertEquals(1, WallpaperLibrary.getActiveSlot());

        Field cacheField = BackgroundManager.class.getDeclaredField("CACHE");
        cacheField.setAccessible(true);
        BackgroundManager.DecodeCache<?> cache = (BackgroundManager.DecodeCache<?>) cacheField.get(null);
        Method decode = BackgroundManager.class.getDeclaredMethod("decode", Context.class, long.class);
        decode.setAccessible(true);
        cache.invalidate();
        try {
            decode.invoke(null, context, cache.read().generation);
            Bitmap output = (Bitmap) cache.read().value;
            assertNotNull("The original JPEG should be rendered when the slot cannot decode", output);
            assertEquals(12, output.getWidth());
            assertEquals(16, output.getHeight());
            assertTrue(Color.red(output.getPixel(6, 8)) > 200);
            assertEquals(WallpaperRotation.ORIGINAL, WallpaperLibrary.getActiveSlot());
            assertEquals(WallpaperRotation.ROTATE, WallpaperLibrary.getMode());
            assertEquals(3, slot.length());
            assertTrue(original.isFile());
        } finally {
            cache.invalidate();
        }
    }

    private void simulateColdStart() throws Exception {
        resetProcessSnapshot();
        WallpaperLibrary.start(context);
    }

    private static void resetProcessSnapshot() throws Exception {
        Field active = WallpaperLibrary.class.getDeclaredField("activeSlot");
        active.setAccessible(true);
        active.setInt(null, WallpaperRotation.ORIGINAL);
    }
}
