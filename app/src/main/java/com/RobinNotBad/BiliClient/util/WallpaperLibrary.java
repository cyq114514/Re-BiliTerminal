package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import com.RobinNotBad.BiliClient.ui.theme.ImageSeeder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** App-private wallpapers are additive and bounded. The original single-image file is never touched here. */
public final class WallpaperLibrary {
    public static final int ADD_FULL = 0;
    public static final int ADD_FAILED = -1;
    private static final String MODE = "wallpaper_library_mode";
    private static final String LAST = "wallpaper_library_last";
    private static final String INCLUDED = "wallpaper_library_included";
    private static final int SOURCE_LIMIT = 8 * 1024 * 1024;
    private static final int STORED_LIMIT = 2 * 1024 * 1024;
    private static final int MAX_SOURCE_EDGE = 8192;
    private static final int MAX_WALLPAPER_EDGE = 1280;
    private static final int METADATA_VERSION = 1;
    private static volatile int activeSlot;

    private WallpaperLibrary() {}

    /** Called only once at main-process start, before any theme/bitmap reads. */
    public static void start(Context context) {
        int mode = getMode();
        if (mode == WallpaperRotation.ORIGINAL || !BackgroundManager.isEnabled()) return;
        activeSlot = WallpaperRotation.nextSlot(mode, availableMask(context), rotationMask(),
                SharedPreferencesUtil.getInt(LAST, 0));
        if (mode == WallpaperRotation.ROTATE && activeSlot != WallpaperRotation.ORIGINAL)
            SharedPreferencesUtil.putInt(LAST, activeSlot);
    }

    public static int getActiveSlot() {
        return activeSlot;
    }

    /** Called by the serialized decoder only after it publishes a valid original bitmap. */
    static void useOriginalForCurrentProcess() {
        activeSlot = WallpaperRotation.ORIGINAL;
    }

    public static int getMode() {
        int mode = SharedPreferencesUtil.getInt(MODE, WallpaperRotation.ORIGINAL);
        return mode >= 0 && mode <= WallpaperRotation.ROTATE ? mode : WallpaperRotation.ORIGINAL;
    }

    /** Applies to the next process only, so one bitmap/color snapshot stays consistent across pages. */
    public static void setMode(int mode) {
        if (mode < 0 || mode > WallpaperRotation.ROTATE) return;
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        SharedPreferences.Editor edit = prefs.edit().putInt(MODE, mode);
        if (mode != WallpaperRotation.ORIGINAL) edit.putBoolean(BackgroundManager.KEY_ENABLE, true);
        edit.apply();
    }

    public static int rotationMask() {
        return SharedPreferencesUtil.getInt(INCLUDED, WallpaperRotation.FULL_MASK)
                & WallpaperRotation.FULL_MASK;
    }

    public static void setIncluded(int slot, boolean included) {
        if (slot < 1 || slot > WallpaperRotation.SLOTS) return;
        int bit = 1 << (slot - 1);
        int mask = rotationMask();
        SharedPreferencesUtil.putInt(INCLUDED, included ? mask | bit : mask & ~bit);
    }

    /** Bounded private-directory scan; callers use a worker except the opt-in cold-start chooser. */
    public static int availableMask(Context context) {
        int result = 0;
        for (int slot = 1; slot <= WallpaperRotation.SLOTS; slot++)
            if (file(context, slot).isFile()) result |= 1 << (slot - 1);
        return result;
    }

    static File file(Context context, int slot) {
        return new File(new File(context.getFilesDir(), "wallpaper-library"), "image-" + slot + ".jpg");
    }

    /** An on-demand thumbnail for a user-selected slot; never enters the decoration bitmap cache. */
    public static Bitmap preview(Context context, int slot) {
        if (slot < 1 || slot > WallpaperRotation.SLOTS) return null;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = 4;
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        try {
            return BitmapFactory.decodeFile(file(context, slot).getAbsolutePath(), opts);
        } catch (RuntimeException | OutOfMemoryError error) {
            return null;
        }
    }

    static int seed(int slot) {
        return SharedPreferencesUtil.getInt("wallpaper_library_meta_" + slot, 0) == METADATA_VERSION
                ? SharedPreferencesUtil.getInt("wallpaper_library_seed_" + slot, 0) : 0;
    }

    static float luma(int slot) {
        return SharedPreferencesUtil.getInt("wallpaper_library_meta_" + slot, 0) == METADATA_VERSION
                ? SharedPreferencesUtil.getFloat("wallpaper_library_luma_" + slot, -1f) : -1f;
    }

    /** Worker only. Copies from the chooser once, rejects over-limit data while streaming. */
    public static synchronized int add(Context context, Uri uri) {
        int mask = availableMask(context);
        int slot = WallpaperRotation.nextSlot(WallpaperRotation.ROTATE, ~mask,
                WallpaperRotation.FULL_MASK, 0);
        if (slot == 0) return ADD_FULL;

        File target = file(context, slot);
        File dir = target.getParentFile();
        if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) return ADD_FAILED;
        File raw = new File(dir, "pending-source");
        File compressed = new File(dir, "pending-jpeg");
        Bitmap bitmap = null;
        try {
            // Only these known, app-created staging files can be overwritten/removed on retry.
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 FileOutputStream out = new FileOutputStream(raw)) {
                if (in == null) return ADD_FAILED;
                WallpaperCopy.copy(in, out, SOURCE_LIMIT);
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(raw.getAbsolutePath(), opts);
            int edge = Math.max(opts.outWidth, opts.outHeight);
            if (opts.outWidth <= 0 || opts.outHeight <= 0 || edge > MAX_SOURCE_EDGE) return ADD_FAILED;
            opts.inSampleSize = 1;
            while (edge / opts.inSampleSize > MAX_WALLPAPER_EDGE) opts.inSampleSize *= 2;
            opts.inJustDecodeBounds = false;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            bitmap = BitmapFactory.decodeFile(raw.getAbsolutePath(), opts);
            if (bitmap == null) return ADD_FAILED;
            try (FileOutputStream out = new FileOutputStream(compressed)) {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 84, out)) return ADD_FAILED;
                out.getFD().sync();
            }
            if (compressed.length() <= 0 || compressed.length() > STORED_LIMIT) return ADD_FAILED;
            int seed = ImageSeeder.extractSeed(bitmap);
            float luma = ImageSeeder.averageLuminance(bitmap);

            // No eviction. If a different asset already occupies this path, leave it untouched.
            if (target.exists() || !compressed.renameTo(target)) return ADD_FAILED;
            SharedPreferencesUtil.getSharedPreferences().edit()
                    .putInt("wallpaper_library_seed_" + slot, seed)
                    .putFloat("wallpaper_library_luma_" + slot, luma)
                    .putInt("wallpaper_library_meta_" + slot, METADATA_VERSION)
                    .apply();
            return slot;
        } catch (IOException | RuntimeException | OutOfMemoryError error) {
            return ADD_FAILED;
        } finally {
            raw.delete();
            compressed.delete();
            if (bitmap != null) bitmap.recycle();
        }
    }

}
