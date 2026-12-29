package com.RobinNotBad.BiliClient.api;

import android.app.Application;
import android.content.ContentResolver;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowContentResolver;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import static org.junit.Assert.*;

/** Make the resolver return a stream with no advertised size. Real bounded copy,
 * BitmapFactory decode, original GIF/PNG bytes, JPEG encode and cleanup are exercised. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class, shadows = ImageApiSelectionTest.Documents.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ImageApiSelectionTest {
    private static final Uri SOURCE = Uri.parse("content://picker.fixture/document/selection");
    private static final int MIB = 1024 * 1024;
    private static File source;
    private static int opens;
    private Context app;
    @Implements(ContentResolver.class)
    public static class Documents extends ShadowContentResolver {
        @Implementation protected AssetFileDescriptor openAssetFileDescriptor(Uri uri, String mode) throws FileNotFoundException {
            if (!SOURCE.equals(uri) || !"r".equals(mode)) throw new FileNotFoundException();
            opens++;
            return new AssetFileDescriptor(ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY),
                    0, AssetFileDescriptor.UNKNOWN_LENGTH) {
                @Override public long getLength() { return UNKNOWN_LENGTH; }
            };
        }
    }

    @Before public void setup() throws IOException {
        app = ApplicationProvider.getApplicationContext();
        source = File.createTempFile("fixture-selected-", ".bin", app.getCacheDir());
        opens = 0;
    }
    @After public void noSnapshotSurvives() {
        assertTrue(source.delete());
        String[] files = app.getCacheDir().list((dir, name) -> name.startsWith("upload-image-"));
        assertNotNull(files);
        assertEquals(0, files.length);
    }

    private void image(Bitmap.CompressFormat format, int width) throws IOException {
        Bitmap bitmap = Bitmap.createBitmap(width, 4, Bitmap.Config.ARGB_8888);
        try (FileOutputStream output = new FileOutputStream(source)) {
            assertTrue(bitmap.compress(format, 95, output));
        } finally { bitmap.recycle(); }
    }
    private void size(long size) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(source, "rw")) { file.setLength(size); }
    }
    private static int width(ImageApi.PreparedImage result) {
        assertEquals("image/jpeg", result.mimeType);
        BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(result.data, 0, result.data.length, bounds);
        return bounds.outWidth;
    }

    @Test public void normalUnknownLengthPngAndGifPreserveExactOriginalContent() throws IOException {
        image(Bitmap.CompressFormat.PNG, 12);
        assertArrayEquals(Files.readAllBytes(source.toPath()), ImageApi.prepareImage(app, SOURCE).data);
        byte[] gif = android.util.Base64.decode("R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw==", android.util.Base64.DEFAULT);
        try (FileOutputStream output = new FileOutputStream(source)) { output.write(gif); }
        ImageApi.PreparedImage result = ImageApi.prepareImage(app, SOURCE);
        assertArrayEquals(gif, result.data); assertEquals("image/gif", result.mimeType);
        size(20L * MIB + 1);
        IOException tooLarge = assertThrows(IOException.class, () -> ImageApi.prepareImage(app, SOURCE));
        assertTrue(tooLarge.getMessage().contains("20MB"));
        assertEquals(3, opens);
    }

    @Test public void aboveRawPngCapReencodesAndAvatarKeepsItsOwnSampling() throws IOException {
        image(Bitmap.CompressFormat.PNG, 4320);
        size(8L * MIB + 1);
        assertEquals(2160, width(ImageApi.prepareImage(app, SOURCE)));
        assertEquals(1080, width(ImageApi.prepareAvatar(app, SOURCE)));
        assertEquals(2, opens);
    }

    @Test public void actualLengthNotMetadataStopsBothPublicRoutesBeforeDecode() throws IOException {
        image(Bitmap.CompressFormat.PNG, 2);
        size(25L * MIB + 1);
        IOException image = assertThrows(IOException.class, () -> ImageApi.prepareImage(app, SOURCE));
        IOException avatar = assertThrows(IOException.class, () -> ImageApi.prepareAvatar(app, SOURCE));
        assertTrue(image.getMessage().contains("25MB")); assertTrue(avatar.getMessage().contains("25MB"));
        assertEquals(2, opens);
    }

    @Test public void interruptedReadAndUndecodableInputLeaveNoPrivateSnapshot() throws IOException {
        Thread.currentThread().interrupt();
        try {
            assertThrows(java.io.InterruptedIOException.class, () -> ImageApi.prepareImage(app, SOURCE));
        } finally { Thread.interrupted(); }
        assertThrows(IOException.class, () -> ImageApi.prepareAvatar(app, SOURCE));
        assertEquals(2, opens);
    }
}
