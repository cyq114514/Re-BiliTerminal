package com.RobinNotBad.BiliClient.classic.diag;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.UUID;

/** Only the settings screen calls this. Neither sharing nor an external file picker is mandatory. */
public final class ClassicExport {
    private ClassicExport() {}
    private static final String DIRECTORY = "ReBiliClassicLab";

    public static final class Saved {
        public final String path;
        public final Uri uri;
        public final boolean publicFile;
        Saved(String path, Uri uri, boolean publicFile) {
            this.path = path;
            this.uri = uri;
            this.publicFile = publicFile;
        }
    }

    public static boolean needsPermission(Context context) {
        return Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT < 29 &&
                context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED;
    }

    /** Called off the main thread, only after an explicit save click. */
    public static Saved save(Context context, boolean all) throws IOException {
        String name = "Classic-" + (all ? "all-" : "latest-") + System.currentTimeMillis()
                + "-" + UUID.randomUUID().toString().substring(0,8) + ".zip";
        try (SessionJournal.Snapshot snapshot = ClassicDiag.snapshot(all)) {
            try {
                if (Build.VERSION.SDK_INT >= 29) return Downloads.save(context, snapshot, name);
                if (!needsPermission(context)) {
                    File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                    if (dir != null) return legacy(context, snapshot, name, new File(dir, DIRECTORY), true);
                }
            } catch (IOException | RuntimeException storageFailure) {
                // Do not re-use a partially consumed snapshot. Open a fresh one below.
            }
        }
        File ext = null;
        try { ext = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS); }
        catch (RuntimeException ignored) { /* Some watches have no external volume. */ }
        if (ext != null) {
            try (SessionJournal.Snapshot copy = ClassicDiag.snapshot(all)) {
                return legacy(context, copy, name, new File(ext, DIRECTORY), false);
            } catch (IOException | RuntimeException unmounted) { /* Final fallback: app files. */ }
        }
        try (SessionJournal.Snapshot copy = ClassicDiag.snapshot(all)) {
            return legacy(context, copy, name, new File(context.getFilesDir(), "terminal/" + DIRECTORY), false);
        }
    }

    @SuppressWarnings("deprecation")
    private static Saved legacy(Context context, SessionJournal.Snapshot snapshot,
                                String name, File dir, boolean visible) throws IOException {
        if ((!dir.isDirectory() && !dir.mkdirs()) ||
                !dir.getCanonicalFile().equals(new File(dir.getParentFile().getCanonicalFile(), DIRECTORY))) {
            throw new IOException("storage unavailable");
        }
        File result = new File(dir, name);
        File pending = File.createTempFile(".classic-", ".part", dir);
        try {
            try (FileOutputStream output = new FileOutputStream(pending)) { snapshot.zip(output); }
            if (result.exists() || !pending.renameTo(result)) throw new IOException("save failed");
        } finally { if (pending.exists()) pending.delete(); }
        Uri share = null;
        try { share = FileProvider.getUriForFile(context, context.getPackageName() + ".FileProvider", result); }
        catch (RuntimeException unsupportedProvider) { /* The local file is still valid. */ }
        return new Saved(result.getAbsolutePath(),share,visible);
    }

    @android.annotation.TargetApi(29)
    private static final class Downloads {
        static Saved save(Context context, SessionJournal.Snapshot snapshot, String name) throws IOException {
            ContentResolver resolver = context.getContentResolver();
            String sub = Environment.DIRECTORY_DOWNLOADS + "/" + DIRECTORY + "/";
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, sub);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("no downloads volume");
            boolean published = false;
            try {
                try (OutputStream output = resolver.openOutputStream(uri, "w")) {
                    if (output == null) throw new IOException("no output stream");
                    snapshot.zip(output);
                }
                v.clear();
                v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                if (resolver.update(uri,v,null,null) != 1) throw new IOException("publish failed");
                published = true;
                return new Saved(sub + name,uri,true);
            } finally {
                if (!published) {
                    try { resolver.delete(uri,null,null); } catch (RuntimeException ignored) {}
                }
            }
        }
    }
}
