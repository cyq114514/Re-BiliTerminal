package com.RobinNotBad.BiliClient.activity.video.local;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;
import com.RobinNotBad.BiliClient.util.FileUtil;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/** Cache-feed artwork only: bounded decode from an opened descriptor, never a logged path model. */
public final class LocalFeedCover {
    private static final long MAX_ENCODED = 8L * 1024 * 1024;
    private LocalFeedCover() { }

    /** Worker only. Caller owns the result; absent, changed or malformed artwork is a placeholder. */
    public static Bitmap decode(String path, int targetEdge) {
        Bitmap result = null;
        try {
            if (path == null || path.isEmpty()) return null;
            File root = FileUtil.getVideoDownloadPath().getCanonicalFile();
            File requested = new File(path);
            File image = requested.getCanonicalFile();
            String prefix = root.getPath() + (root.getPath().endsWith(File.separator) ? "" : File.separator);
            if (!"cover.png".equals(image.getName()) || !"cover.png".equals(requested.getName())
                    || !image.getPath().startsWith(prefix) || !image.isFile() || !image.canRead()) return null;
            long size = image.length();
            if (size <= 0 || size > MAX_ENCODED) return null;
            int edge = Math.max(1, Math.min(1024, targetEdge));
            try (FileInputStream input = new FileInputStream(image)) {
                if (!unchanged(requested, image, input, size)) return null;
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFileDescriptor(input.getFD(), null, bounds);
                int longest = Math.max(bounds.outWidth, bounds.outHeight);
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || longest > 16384) return null;
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inPreferredConfig = Bitmap.Config.RGB_565;
                opts.inSampleSize = 1;
                while ((longest + (long) opts.inSampleSize - 1) / opts.inSampleSize > edge) opts.inSampleSize *= 2;
                input.getChannel().position(0);
                result = BitmapFactory.decodeFileDescriptor(input.getFD(), null, opts);
                if (result != null && (result.getWidth() > edge || result.getHeight() > edge
                        || !unchanged(requested, image, input, size))) {
                    result.recycle();
                    result = null;
                }
            }
            return result;
        } catch (IOException | RuntimeException | OutOfMemoryError unavailable) {
            // A path in an exception or a failed Glide String model would disclose the user's cache.
            if (result != null) result.recycle();
            return null;
        }
    }

    private static boolean unchanged(File requested, File image, FileInputStream input, long size) throws IOException {
        return image.equals(requested.getCanonicalFile()) && image.isFile() && image.length() == size
                && input.getChannel().size() == size
                && (Build.VERSION.SDK_INT < 21 || Identity21.matches(input, image));
    }

    @androidx.annotation.RequiresApi(21)
    private static final class Identity21 {
        static boolean matches(FileInputStream input, File image) throws IOException {
            try {
                android.system.StructStat fd = android.system.Os.fstat(input.getFD());
                android.system.StructStat entry = android.system.Os.stat(image.getPath());
                return android.system.OsConstants.S_ISREG(fd.st_mode)
                        && fd.st_dev == entry.st_dev && fd.st_ino == entry.st_ino;
            } catch (android.system.ErrnoException unavailable) { return false; }
        }
    }
}
