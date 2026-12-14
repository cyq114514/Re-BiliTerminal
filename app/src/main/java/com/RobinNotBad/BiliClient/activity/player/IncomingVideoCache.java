package com.RobinNotBad.BiliClient.activity.player;

import android.content.ContentResolver;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.os.CancellationSignal;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Normalizes one explicitly granted regular-file slice into an app-private MP4. */
final class IncomingVideoCache {
    static final String EXTRA_IMPORTED_VIDEO = "incoming_local_video";
    private static final long MIB = 1024L * 1024;
    static final long MAX_FILE_BYTES = 256L * MIB;
    private static final long MAX_TOTAL_BYTES = 512L * MIB;
    private static final long KEEP_FREE_BYTES = 64L * MIB;
    private static final long MAX_AGE_MS = 24L * 60 * 60 * 1000;

    private IncomingVideoCache() {}

    private static File directory(Context context) {
        return new File(context.getCacheDir(), "incoming_video");
    }

    static File checkedCacheFile(Context context, String path) throws IOException {
        if (path == null) throw new IOException("Missing import");
        File claimed = new File(path);
        File actual = claimed.getCanonicalFile();
        if (!actual.equals(claimed) || !directory(context).getCanonicalFile().equals(actual.getParentFile())
                || !validName(actual.getName()) || !actual.isFile()) throw new IOException("Missing import");
        return actual;
    }

    private static boolean validName(String name) {
        return name.startsWith("incoming-") && name.endsWith(".mp4");
    }

    private static long purgeExpiredAndCount(File directory) {
        File[] files = directory.listFiles();
        if (files == null) return MAX_TOTAL_BYTES;
        long cutoff = System.currentTimeMillis() - MAX_AGE_MS;
        long used = 0;
        for (File file : files) {
            if (!validName(file.getName()) || !file.isFile()) continue;
            if (file.lastModified() < cutoff && file.delete()) continue;
            used = Math.min(MAX_TOTAL_BYTES, used + Math.min(MAX_TOTAL_BYTES, file.length()));
        }
        return used;
    }

    static File copyFrom(Context context, Uri uri, CancellationSignal signal,
                         IncomingMp4Copy.CancelCheck cancel) throws IOException {
        File folder = directory(context).getCanonicalFile();
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("No cache");
        long used = purgeExpiredAndCount(folder);
        ContentResolver resolver = context.getContentResolver();
        File target = null;
        boolean success = false;
        try {
            AssetFileDescriptor opened = resolver.openAssetFileDescriptor(uri, "r", signal);
            if (opened == null) throw new IOException("No file");
            try (AssetFileDescriptor asset = opened) {
                long regularSize = asset.getParcelFileDescriptor().getStatSize();
                long offset = asset.getStartOffset();
                if (regularSize < 0 || offset < 0 || offset > regularSize) {
                    // Do not read unbounded content streams/pipes from another app.
                    throw new IOException("Expected regular file");
                }
                long available = regularSize - offset;
                long declared = asset.getDeclaredLength();
                long length = declared < 0 ? available : declared;
                if ((declared < 0 && offset != 0) || length > available || length < IncomingMp4Copy.HEADER_SIZE
                        || length > MAX_FILE_BYTES || length > MAX_TOTAL_BYTES - used
                        || folder.getUsableSpace() < KEEP_FREE_BYTES + length) {
                    throw new IOException("File size or available space");
                }
                target = File.createTempFile("incoming-", ".mp4", folder);
                try (InputStream input = asset.createInputStream();
                     FileOutputStream output = new FileOutputStream(target)) {
                    IncomingMp4Copy.copy(input, output, length, MAX_FILE_BYTES, cancel);
                }
            }
            if (cancel.cancelled()) throw new IOException("Cancelled");
            success = true;
            return target;
        } finally {
            if (!success && target != null) target.delete();
        }
    }
}
