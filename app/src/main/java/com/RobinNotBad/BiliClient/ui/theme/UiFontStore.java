package com.RobinNotBad.BiliClient.ui.theme;

import android.content.Context;
import android.graphics.Typeface;
import android.net.Uri;

import com.RobinNotBad.BiliClient.event.UiFontChangedEvent;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;

import org.greenrobot.eventbus.EventBus;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Only an app-private well-known file is loaded, never an arbitrary saved path. */
public final class UiFontStore {
    private static final String FILE_NAME = "appearance-font.sfnt";
    private static volatile Typeface[] faces;
    private static boolean preloaded;
    private static boolean rejected;

    private UiFontStore() {}

    static Typeface[] getFaces() {
        return faces;
    }

    public static boolean isActive() {
        return faces != null;
    }

    public static synchronized void preload(Context context) {
        if (preloaded) return;
        preloaded = true;
        Context app = context.getApplicationContext();
        CenterThreadPool.run(() -> {
            boolean notify;
            synchronized (UiFontStore.class) {
                File file = new File(app.getFilesDir(), FILE_NAME);
                if (rejected || faces != null || !file.isFile()) return;
                try {
                    faces = buildFaces(file);
                } catch (IOException | RuntimeException error) {
                    // A file valid on a previous OS may no longer parse. Do not retry this process.
                    rejected = true;
                }
                notify = faces != null;
            }
            if (notify) EventBus.getDefault().post(new UiFontChangedEvent());
        });
    }

    /** Worker thread only. A failed import never replaces the active font. */
    public static synchronized void install(Context context, Uri uri) throws IOException {
        File dir = context.getFilesDir();
        File temp = File.createTempFile("appearance-font-", ".tmp", dir);
        try {
            try (InputStream source = context.getContentResolver().openInputStream(uri);
                 FileOutputStream output = new FileOutputStream(temp)) {
                if (source == null) throw new IOException("Unable to open font");
                FontImport.copy(source, output, FontImport.MAX_BYTES);
                output.getFD().sync();
            }
            Typeface[] parsed = buildFaces(temp);
            if (!temp.renameTo(new File(dir, FILE_NAME))) throw new IOException("Unable to save font");
            faces = parsed;
            rejected = false;
        } finally {
            // Also remove the bounded temporary copy after an invalid header or parser failure.
            temp.delete();
        }
        EventBus.getDefault().post(new UiFontChangedEvent());
    }

    /** Worker thread only. */
    public static synchronized boolean clear(Context context) {
        File file = new File(context.getFilesDir(), FILE_NAME);
        if (file.exists() && !file.delete()) return false;
        faces = null;
        rejected = false;
        EventBus.getDefault().post(new UiFontChangedEvent());
        return true;
    }

    private static Typeface[] buildFaces(File file) throws IOException {
        if (file.length() < 12 || file.length() > FontImport.MAX_BYTES) throw new IOException("Invalid font size");
        Typeface face = Typeface.createFromFile(file);
        // Older Android builds silently return the system default for some malformed font files.
        if (face == null || Typeface.DEFAULT.equals(face)) throw new IOException("Android rejected this font");
        return new Typeface[]{
                Typeface.create(face, Typeface.NORMAL),
                Typeface.create(face, Typeface.BOLD),
                Typeface.create(face, Typeface.ITALIC),
                Typeface.create(face, Typeface.BOLD_ITALIC)
        };
    }
}
