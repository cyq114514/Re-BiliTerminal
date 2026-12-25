package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.ImageView;

import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingMainActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingUIActivity;
import com.RobinNotBad.BiliClient.ui.widget.LensWallpaper;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.ImageSeeder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 自定义背景底图：管理「选图 → 压缩存入私有目录 → 各页面铺底 → 暗度调节」。
 *
 * <p>设计取舍：
 * <ul>
 *   <li><b>复制到私有目录</b>而不是记住相册 Uri。minSdk 19 用不了 ACTION_OPEN_DOCUMENT 的持久化授权，
 *       ACTION_GET_CONTENT 给的 Uri 在重启后随时可能失效；复制一份是唯一在老设备上稳定的做法。</li>
 *   <li><b>采样压缩后落盘</b>：背景图只需要屏幕分辨率级别，原图直接解码在老设备上极易 OOM，
 *       同时按屏幕长边采样后再存 JPEG，减少每次页面创建的解码开销。</li>
 *   <li><b>暗度用 ColorFilter</b>：比额外叠一层遮罩 View 更省一个 View 层级，
 *       也不会出现遮罩盖住内容层的问题。</li>
 * </ul>
 */
public class BackgroundManager {

    /** 开关：是否启用自定义背景底图 */
    public static final String KEY_ENABLE = "bg_image_enable";
    /** 私有目录内的背景图文件名 */
    public static final String KEY_PATH = "bg_image_path";
    /** 暗度：0-100，越大越暗 */
    public static final String KEY_DIM = "bg_image_dim";
    public static final String KEY_FIT = "bg_image_fit";

    public static WallpaperFit getFit() {
        return WallpaperFit.fromId(SharedPreferencesUtil.getInt(KEY_FIT, WallpaperFit.COVER.id));
    }

    public static void setFit(WallpaperFit fit) {
        SharedPreferencesUtil.putInt(KEY_FIT, fit.id);
    }

    /** Update only this existing presentation; never re-read source files or decode another bitmap. */
    public static void refreshFit(ViewGroup decor) {
        if (!isInstalledOn(decor)) return;
        ImageView image = (ImageView) decor.getChildAt(0);
        applyFit(image);
        if (image instanceof LensWallpaper) {
            ((LensWallpaper) image).setLensesEnabled(lensesEnabled());
        }
    }

    private static void applyFit(ImageView image) {
        ImageView.ScaleType type = getFit() == WallpaperFit.CONTAIN
                ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP;
        if (image.getScaleType() != type) image.setScaleType(type);
    }
    /**
     * 背景图主色（主题色种子）：导入时算一次落盘，冷启动零解码开销。
     * <p>0/缺省 = 没有可用颜色；是否已经算过看 {@link #KEY_SEED_DONE}。
     */
    public static final String KEY_SEED = "bg_image_seed";

    /**
     * 是否已经尝试过取色。
     *
     * <p>为什么不用「seed == 某个哨兵值」表示"算过但没取到"：种子是不透明 ARGB
     * （{@code 0xFFRRGGBB}），在 Java 里是负数，任何 int 哨兵都可能是一张图真实的主色
     * （例如纯白 {@code 0xFFFFFFFF} 恰好等于 -1）。用独立的布尔键才不会互相污染。
     */
    public static final String KEY_SEED_DONE = "bg_image_seed_done";

    /**
     * 已保存主色对应的取色算法版本。
     *
     * <p>算法改动（如 2026-11-14 从「量化簇心」换成「色相直方图」）后，旧值不再代表
     * 当前算法的主色，必须重算一次才能看到新结果。版本号对不上时，{@link #getSeed()}
     * 返回 0（先用默认配色），解码图片时后台重算，下一次启动生效。
     */
    public static final String KEY_SEED_VERSION = "bg_image_seed_ver";

    /**
     * 背景图平均相对亮度（0~1），导入时随主色一起落盘。
     *
     * <p>用途：评估"亮壁纸 + 30% 玻璃卡片"合成后文字还能不能读（见 {@code ThemeContrast}）。
     * 缺省 -1 = 还没算过；老版本导入的图在解码时补算。
     */
    public static final String KEY_LUMA = "bg_image_luma";

    /** 当前取色算法版本；改动 {@code ImageSeeder} 的选色逻辑时 +1 */
    private static final int SEED_VERSION = 3;

    private static final String FILE_NAME = "custom_background.jpg";
    /** 背景图最长边上限（像素）：超过屏幕分辨率没有意义，只会白占内存与磁盘 */
    private static final int MAX_EDGE = 1600;
    private static final Object TAG = new Object();

    // 解码全局串行，后续页面复用同一张图；页面读取快照不参与写锁。
    private static final ExecutorService DECODER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "wallpaper-decode");
        t.setDaemon(true);
        return t;
    });
    private static final Object FILE_COMMIT = new Object();
    private static final DecodeCache<Bitmap> CACHE = new DecodeCache<>();

    static final class DecodeCache<T> {
        static final class Snapshot<T> {
            final long generation;
            final T value;
            Snapshot(long generation, T value) {
                this.generation = generation;
                this.value = value;
            }
        }

        private volatile Snapshot<T> current = new Snapshot<>(0, null);

        Snapshot<T> read() { return current; }

        synchronized void invalidate() {
            current = new Snapshot<>(current.generation + 1, null);
        }

        synchronized boolean publish(long generation, T value) {
            if (generation != current.generation || current.value != null) return false;
            current = new Snapshot<>(generation, value);
            return true;
        }
    }

    private BackgroundManager() {
    }

    public static boolean isEnabled() {
        return SharedPreferencesUtil.getBoolean(KEY_ENABLE, false);
    }

    /** 当前暗度（0-100，越界会被夹到范围内） */
    public static int getDim() {
        int dim = SharedPreferencesUtil.getInt(KEY_DIM, 30);
        return Math.max(0, Math.min(100, dim));
    }

    public static File backgroundFile(Context context) {
        return new File(context.getFilesDir(), FILE_NAME);
    }

    private static File backgroundFileForSlot(Context context, int slot) {
        return slot == WallpaperRotation.ORIGINAL ? backgroundFile(context) : WallpaperLibrary.file(context, slot);
    }

    public static boolean hasImage(Context context) {
        int slot = WallpaperLibrary.getActiveSlot();
        return backgroundFileForSlot(context, slot).isFile()
                || (slot != WallpaperRotation.ORIGINAL && backgroundFile(context).isFile());
    }

    private static Bitmap decodeFile(Context context, int slot) {
        File file = backgroundFileForSlot(context, slot);
        if (!file.isFile()) return null;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
    }

    /**
     * 把用户选中的图片复制并压缩到私有目录。
     * <p>必须在后台线程调用（有 IO 与解码）。
     *
     * @return 是否成功
     */
    public static boolean importImage(Context context, Uri uri) {
        if (context == null || uri == null) return false;
        InputStream in = null;
        File staging = null;
        Bitmap bitmap = null;
        final long requestVersion = CACHE.read().generation;
        try {
            //第一遍只读尺寸，用于算采样率
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            in = context.getContentResolver().openInputStream(uri);
            BitmapFactory.decodeStream(in, null, bounds);
            closeQuietly(in);
            in = null;
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false;

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = calcSampleSize(bounds.outWidth, bounds.outHeight, MAX_EDGE);
            opts.inPreferredConfig = Bitmap.Config.RGB_565;   //背景不做透明，RGB_565 省一半内存
            in = context.getContentResolver().openInputStream(uri);
            bitmap = BitmapFactory.decodeStream(in, null, opts);
            if (bitmap == null) return false;

            File target = backgroundFile(context);
            staging = File.createTempFile("wallpaper-", ".jpg", target.getParentFile());
            try (FileOutputStream out = new FileOutputStream(staging)) {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)) return false;
            }
            int seed = ImageSeeder.extractSeed(bitmap);
            float luma = ImageSeeder.averageLuminance(bitmap);

            // 文件替换与颜色记录一起发布，不把未写完的图片交给读者。
            synchronized (FILE_COMMIT) {
                if (CACHE.read().generation != requestVersion || !staging.renameTo(target)) return false;
                CACHE.invalidate();
                android.content.SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
                if (prefs != null) prefs.edit().putString(KEY_PATH, target.getAbsolutePath())
                        .putInt(KEY_SEED, seed).putFloat(KEY_LUMA, luma)
                        .putBoolean(KEY_SEED_DONE, true).putInt(KEY_SEED_VERSION, SEED_VERSION).apply();
            }
            return true;
        } catch (Throwable e) {
            Logu.e("background", "导入背景图失败：" + e);
            return false;
        } finally {
            closeQuietly(in);
            if (bitmap != null) bitmap.recycle();
            if (staging != null) staging.delete();
        }
    }

    /** 删除已保存的背景图并关闭开关；由调用方安排在后台。 */
    public static void clear(Context context) {
        synchronized (FILE_COMMIT) {
            File file = backgroundFile(context);
            if (file.isFile() && !file.delete()) Logu.e("background", "删除背景图失败");
            CACHE.invalidate();
            android.content.SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
            if (prefs != null) prefs.edit().putString(KEY_PATH, "").putBoolean(KEY_ENABLE, false)
                    .remove(KEY_SEED).remove(KEY_LUMA).remove(KEY_SEED_DONE).remove(KEY_SEED_VERSION).apply();
        }
    }

    /**
     * 背景图主色，供主题色当种子用。
     *
     * <p>只有「启用背景图 + 有图 + 取到了可用颜色」三者同时成立才返回非 0；
     * 其余情况调用方应回退默认主题色。所有读取都是 SharedPreferences（内存缓存），
     * 可以在主线程调用——开屏页的 AmbientBackground 每帧都可能问一次。
     *
     * @return 不透明 ARGB；0 表示不可用
     */
    public static int getSeed() {
        if (!isEnabled()) return 0;
        int slot = WallpaperLibrary.getActiveSlot();
        if (slot != WallpaperRotation.ORIGINAL) return WallpaperLibrary.seed(slot);
        //算法升级后旧主色作废：先回退默认配色，等解码时重算，下一次启动换成新颜色
        if (SharedPreferencesUtil.getInt(KEY_SEED_VERSION, 0) != SEED_VERSION) return 0;
        int seed = SharedPreferencesUtil.getInt(KEY_SEED, 0);
        //注意不能写 seed > 0：不透明 ARGB 是 0xFFRRGGBB，在 Java 里恒为负数
        if (seed == 0) return 0;
        return 0xFF000000 | (seed & 0x00FFFFFF);
    }

    /**
     * 背景图的实际平均亮度（已按「暗度」折算），供可读性评估用。
     *
     * <p>暗度是黑色遮罩，合成后 RGB 近似按 {@code 1 - dim} 缩放，因此亮度也按同一系数近似。
     * 这是**估算**，不追求逐像素精确——它只用来判断"文字会不会读不清"这一档粒度。
     *
     * @return 0~1；未启用背景图 / 没有图 / 还没算过时返回 -1
     */
    public static float getEffectiveLuminance() {
        if (!isEnabled()) return -1f;
        int slot = WallpaperLibrary.getActiveSlot();
        float luma = slot == WallpaperRotation.ORIGINAL
                ? SharedPreferencesUtil.getFloat(KEY_LUMA, -1f) : WallpaperLibrary.luma(slot);
        if (luma < 0f) return -1f;
        float dim = getDim() / 100f;
        return Math.max(0f, Math.min(1f, luma * (1f - dim)));
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (Exception ignored) {
        }
    }

    /** 计算 inSampleSize：结果保证解码后的最长边 >= maxEdge 的最小 2 的幂 */
    private static int calcSampleSize(int width, int height, int maxEdge) {
        int sample = 1;
        int longest = Math.max(width, height);
        while (longest / sample > maxEdge) sample *= 2;
        return Math.max(1, sample);
    }

    /** 仅在单一解码线程读取磁盘，未变化的图片只解码一次。 */
    private static DecodeCache.Snapshot<Bitmap> decode(Context context, long generation) {
        DecodeCache.Snapshot<Bitmap> snapshot = CACHE.read();
        if (snapshot.generation != generation || snapshot.value != null) return snapshot;
        Bitmap bitmap = null;
        boolean published = false;
        try {
            int selectedSlot = WallpaperLibrary.getActiveSlot();
            WallpaperDecodeFallback.Result<Bitmap> decoded = WallpaperDecodeFallback.decode(
                    selectedSlot, slot -> decodeFile(context, slot));
            bitmap = decoded.value;
            if (bitmap == null) return snapshot;
            boolean seedNeeded = decoded.slot == WallpaperRotation.ORIGINAL
                    && (!SharedPreferencesUtil.getBoolean(KEY_SEED_DONE, false)
                    || SharedPreferencesUtil.getInt(KEY_SEED_VERSION, 0) != SEED_VERSION);
            int seed = seedNeeded ? ImageSeeder.extractSeed(bitmap) : 0;
            float luminance = seedNeeded ? ImageSeeder.averageLuminance(bitmap) : -1f;
            // 只在最后发布时加锁；耗时的解码和取色都在锁之外。
            synchronized (FILE_COMMIT) {
                published = CACHE.publish(generation, bitmap);
                if (!published) return CACHE.read();
                if (decoded.slot != selectedSlot) WallpaperLibrary.useOriginalForCurrentProcess();
                android.content.SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
                if (seedNeeded && prefs != null) {
                    prefs.edit().putInt(KEY_SEED, seed).putFloat(KEY_LUMA, luminance)
                            .putBoolean(KEY_SEED_DONE, true).putInt(KEY_SEED_VERSION, SEED_VERSION).apply();
                }
                return CACHE.read();
            }
        } catch (RuntimeException | OutOfMemoryError e) {
            Logu.e("background", "解码背景图失败：" + e);
            return CACHE.read();
        } finally {
            // 发布过的位图可能仍被可见页面使用，不回收。
            if (bitmap != null && !published) bitmap.recycle();
        }
    }

    /**
     * 装饰层第 0 层是否已经是本类铺的底图。
     *
     * <p>纯 tag 判断（无 IO、无 IPC）：给 {@code BaseActivity.installAmbient} 的快路径用——
     * 那一层每次 onStart 都要检查一次，不能再走 {@link #install} 里的 SP/文件/IPC。
     */
    public static boolean isInstalledOn(ViewGroup decor) {
        return decor != null && decor.getChildCount() > 0 && decor.getChildAt(0).getTag() == TAG;
    }

    /**
     * 在页面上铺底图。成功时返回 true，调用方应据此跳过自己的氛围背景层。
     *
     * @param decor Activity 的 DecorView；加到 index 0 才能垫在内容层之下
     */
    public static boolean install(Activity activity, ViewGroup decor) {
        if (activity == null || decor == null) return false;
        if (!isEnabled()) return false;
        //播放器/看图等全屏页保持干净：它们由 NoSwipe 主题标识，与氛围背景的排除口径一致
        if (isFullscreenPage(activity)) return false;
        //文件不存在就不铺，省掉一次注定失败的解码探测
        if (!hasImage(activity)) return false;

        //同一页面重复调用时不要叠多张（配置变更/切页都可能再走一次 onCreate）
        if (decor.getChildCount() > 0 && decor.getChildAt(0).getTag() == TAG) {
            ImageView existing = (ImageView) decor.getChildAt(0);
            applyFit(existing);
            applyDim(existing);
            if (existing.getDrawable() == null) loadInto(existing, activity);
            return true;
        }

        ImageView image;
        if (activity instanceof SettingMainActivity || activity instanceof SettingUIActivity
                || (activity instanceof MenuActivity && !MenuActivity.shouldUseQookieWheel(activity))) {
            LensWallpaper wallpaper = new LensWallpaper(activity);
            wallpaper.setLensesEnabled(lensesEnabled());
            image = wallpaper;
        } else {
            image = new ImageView(activity);
        }
        image.setTag(TAG);
        applyFit(image);
        applyDim(image);
        decor.addView(image, 0, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        loadInto(image, activity);
        return true;
    }

    /**
     * 把背景图填进 ImageView。
     *
     * <p>解码放到后台线程：1600px 级别的 JPEG 解码在低配机/手表上有肉眼可见的卡顿，
     * 而 {@link #install} 是在 Activity.onCreate（主线程）里被调用的。
     * 代价是首次进入页面时背景会稍晚一点出现；命中进程内缓存时同步填，没有这个延迟。
     *
     * <p>用主线程 Handler 而不是 {@code View.post}：后者在视图尚未 attach 时会把任务压进
     * 一个待执行队列，若这个 View 始终没被 attach 就永远不会执行。
     */
    private static void loadInto(ImageView image, Context context) {
        final Context appContext = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        final DecodeCache.Snapshot<Bitmap> snapshot = CACHE.read();
        if (snapshot.value != null) {
            image.setImageBitmap(snapshot.value);
            return;
        }
        final WeakReference<ImageView> owner = new WeakReference<>(image);
        final long generation = snapshot.generation;
        DECODER.execute(() -> {
            if (owner.get() == null) return;
            DecodeCache.Snapshot<Bitmap> result = decode(appContext, generation);
            if (result.value == null || result.generation != generation) return;
            new Handler(Looper.getMainLooper()).post(() -> {
                ImageView view = owner.get();
                if (view != null && view.getTag() == TAG && result == CACHE.read() && isEnabled()) {
                    view.setImageBitmap(result.value);
                }
            });
        });
    }

    private static boolean lensesEnabled() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.UI_LIQUID_GLASS, false)
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true)
                && SharedPreferencesUtil.getInt(SharedPreferencesUtil.UI_PANEL_ALPHA, 0) < 100;
    }

    /** 把暗度换算成黑色叠加强度。0 时清掉滤镜，让原图明亮显示 */
    private static void applyDim(ImageView image) {
        int dim = getDim();
        if (dim <= 0) {
            image.setColorFilter(null);
            return;
        }
        int alpha = dim * 255 / 100;
        image.setColorFilter(new PorterDuffColorFilter(Color.argb(alpha, 0, 0, 0),
                PorterDuff.Mode.SRC_OVER));
    }

    private static boolean isFullscreenPage(Activity activity) {
        try {
            android.content.pm.ActivityInfo info =
                    activity.getPackageManager().getActivityInfo(activity.getComponentName(), 0);
            return info.theme == R.style.Theme_NoSwipe || info.theme == R.style.Theme_NoSwipe_AppCompat;
        } catch (Throwable e) {
            return false;
        }
    }

    /** 供设置页展示当前状态用 */
    public static String describeState(Context context) {
        if (!isEnabled()) return "未启用";
        int slot = WallpaperLibrary.getActiveSlot();
        if (slot != WallpaperRotation.ORIGINAL)
            return context.getString(R.string.wallpaper_library_active, slot);
        return hasImage(context) ? "已设置底图，暗度 " + getDim() + "%" : "已启用但还没有选择图片";
    }
}
