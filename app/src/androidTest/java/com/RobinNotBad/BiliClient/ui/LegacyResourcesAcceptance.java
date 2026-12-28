package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.search.SearchActivity;
import com.RobinNotBad.BiliClient.thirdparty.mcu.quantize.QuantizerCelebi;
import com.RobinNotBad.BiliClient.thirdparty.mcu.score.Score;
import com.RobinNotBad.BiliClient.ui.theme.ImageSeeder;
import com.RobinNotBad.BiliClient.ui.theme.TonalPalette;
import com.RobinNotBad.BiliClient.ui.widget.ColorPickerView;
import com.RobinNotBad.BiliClient.util.GlobalUnreadBubble;

/** Run on a clean isolated device with the legacy instrumentation runner. */
final class LegacyResourcesAcceptance {
    private final Instrumentation runner;

    LegacyResourcesAcceptance(Instrumentation runner) {
        this.runner = runner;
    }

    static void seed(Instrumentation runner) {
        Context context = runner.getTargetContext();
        // Exercise resources, not first-run consent. Match CodenameAcceptance's signed-out,
        // explicitly opted-out fixture before SearchActivity or MenuActivity can show a notice.
        runner.waitForIdleSync();
        // The swipe hint and the versioned SearchActivity guide use different keys.
        // A clean resource fixture has already read this exact current guide; otherwise
        // TutorialActivity legitimately becomes the focused window instead of Search.
        String searchGuide = context.getResources().getStringArray(R.array.tutorial_list)[4];
        int searchVersion = context.getResources().getStringArray(R.array.tutorial_search).length;
        require("search".equals(searchGuide) && searchVersion>0, "search tutorial configuration");
        require(context.getSharedPreferences("default", 0).edit().putBoolean("setup", true)
                .putBoolean("crash_report_enabled_v2", false).putBoolean("crash_report_notice_v2", true)
                .putBoolean("usage_stats_enabled_v2", false).putBoolean("night_reminder_enable", false)
                .putBoolean("disclaimer_shown", true).putBoolean("async_inflate_enable", false)
                .putInt("update_log_seen_code", Integer.MAX_VALUE).putBoolean("hiwear_announcement_auto_check", false).putBoolean("update_check_on_start", false)
                .putBoolean("tutorial_pager_SearchActivity", false)
                .putInt(com.RobinNotBad.BiliClient.helper.TutorialProgress.guideKey(searchGuide), searchVersion)
                .commit(), "preferences");
    }

    void run() {
        seed(runner);
        Context context = runner.getTargetContext();
        Activity activity = runner.startActivitySync(new Intent(context, SearchActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        runner.waitForIdleSync();
        Throwable[] failure = new Throwable[1];
        runner.runOnMainSync(() -> {
            try {
                checkIcon(activity.findViewById(R.id.sortButton), "search");
                FrameLayout parent = new FrameLayout(activity);
                checkIcon(activity.getLayoutInflater().inflate(R.layout.fragment_user_video, parent, false)
                        .findViewById(R.id.sortButton), "user videos");
                checkIcon(activity.getLayoutInflater().inflate(R.layout.cell_share_user, parent, false)
                        .findViewById(R.id.share_check), "share");
                checkIcon(activity.getLayoutInflater().inflate(R.layout.item_search_sort_option, parent, false)
                        .findViewById(R.id.option_check), "sort option");
                View dialog = activity.getLayoutInflater().inflate(R.layout.dialog_share_to_msg, parent, false);
                ViewGroup close = dialog.findViewById(R.id.btn_close);
                ViewGroup more = dialog.findViewById(R.id.btn_more);
                checkIcon((ImageView) close.getChildAt(0), "close");
                checkIcon((ImageView) ((ViewGroup) more.getChildAt(0)).getChildAt(0), "more");

                ViewGroup content = activity.findViewById(android.R.id.content);
                int before = content.getChildCount();
                GlobalUnreadBubble.show(activity, 3, 1, 1, 1);
                require(content.getChildCount() == before + 1, "missing unread bubble");
                GlobalUnreadBubble.dismiss();
                require(content.getChildCount() == before, "stale unread bubble");

                // HCT red is about 27 degrees, HSV fallback would have hue zero.
                TonalPalette palette = TonalPalette.of(Color.RED, 0);
                require(palette.hue() > 26 && palette.hue() < 29 && palette.chroma() > 100, "HCT fallback");
                int redTone = palette.tone(50);
                require(Color.red(redTone) > 230 && Color.red(redTone) < 250 && Color.green(redTone) < 16
                        && Color.blue(redTone) < 16, "unexpected HCT red tone");
                // Load the image path and the rarely used quantizer on Dalvik, not just on the JVM.
                Bitmap wallpaper = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
                wallpaper.eraseColor(Color.GREEN);
                int seed = ImageSeeder.extractSeed(wallpaper);
                require(Color.green(seed) > Color.red(seed) && Color.green(seed) > Color.blue(seed),
                        "green wallpaper lost its hue");
                wallpaper.eraseColor(Color.GRAY);
                require(ImageSeeder.extractSeed(wallpaper) == 0, "gray wallpaper picked a color");
                wallpaper.recycle();
                int[] pixels = {Color.RED, Color.RED, Color.GREEN, Color.BLUE};
                require(Score.score(QuantizerCelebi.quantize(pixels, 3))
                        .equals(java.util.Arrays.asList(Color.RED, Color.GREEN, Color.BLUE)), "seed order");
                ColorPickerView picker = new ColorPickerView(activity);
                picker.layout(0, 0, 240, 240);
                Bitmap surface = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(surface);
                picker.setColor(Color.RED);
                picker.draw(canvas);
                int red = surface.getPixel(170, 55);
                picker.setColor(Color.BLUE);
                picker.draw(canvas);
                int blue = surface.getPixel(170, 55);
                require(Color.red(red) > Color.blue(red) && Color.blue(blue) > Color.red(blue), "stale hue");
                require(Color.blue(blue) > Color.blue(surface.getPixel(170, 130)), "missing value gradient");
                surface.recycle();
            } catch (Throwable e) {
                failure[0] = e;
            }
        });
        try {
            if (failure[0] != null) throw new AssertionError(failure[0]);
            // Instrumentation thread must wait for a natural attached window layout and
            // TextView's own pre-draw scrolling before capturing the real HUD pixels.
            QookieGeometryEvidence.render(runner, activity);
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally {
            runner.runOnMainSync(activity::finish);
        }
        verifyStorageStats(context);
    }

    /** Actual API 19/21/28 page and file-metadata path, with synthetic local cache only. */
    private void verifyStorageStats(Context context) {
        runner.waitForIdleSync();
        android.content.SharedPreferences prefs = context.getSharedPreferences("default", 0);
        String oldVideo = prefs.getString("save_path_video", null);
        String oldPicture = prefs.getString("save_path_pictures", null);
        java.io.File fixture = null;
        Activity page = null;
        try {
            // Disallowed path: the page must display unavailable, not a fabricated zero.
            String privatePath = new java.io.File(context.getFilesDir(), "storage-fixture-no-downloads").getPath();
            require(prefs.edit().putString("save_path_video", privatePath)
                    .putString("save_path_pictures", privatePath).commit(), "storage preferences");
            java.io.File nested = new java.io.File(context.getCacheDir(), "update");
            require(nested.isDirectory() || nested.mkdirs(), "storage fixture directory");
            fixture = java.io.File.createTempFile("storage-stat-", ".apk", nested);
            try (java.io.FileOutputStream output = new java.io.FileOutputStream(fixture)) {
                output.write(new byte[4096]);
            }
            com.RobinNotBad.BiliClient.util.AppStorageStats measured =
                    com.RobinNotBad.BiliClient.util.AppStorageStats.collect(context);
            require(measured.apkBytes >= 4096, "nested APK missing from actual storage measurement");
            require(measured.videoCoverage == com.RobinNotBad.BiliClient.util.AppStorageStats.Coverage.UNAVAILABLE,
                    "private custom path must not be assigned a size");
            page = runner.startActivitySync(new Intent(context,
                    com.RobinNotBad.BiliClient.activity.settings.StorageUsageActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            final Activity opened = page;
            final String[] rows = {""};
            long deadline = android.os.SystemClock.elapsedRealtime() + 7000;
            do {
                runner.runOnMainSync(() -> {
                    StringBuilder buffer = new StringBuilder();
                    collectText(opened.findViewById(R.id.storage_rows), buffer);
                    rows[0] = buffer.toString();
                });
                if (rows[0].contains("视频缓存\n未取得") && rows[0].contains("安装包\n")
                        && rows[0].contains("其中：其他缓存")) break;
                android.os.SystemClock.sleep(40);
            } while (android.os.SystemClock.elapsedRealtime() < deadline);
            require(rows[0].contains("统计状态\n部分结果"), "storage partial status missing");
            require(rows[0].contains("视频缓存\n未取得") && rows[0].contains("图片下载\n未取得"),
                    "storage unknown path displayed as zero");
            require(rows[0].contains("其中：图片缓存") && rows[0].contains("其中：音频缓存")
                    && rows[0].contains("其中：其他缓存"), "storage category rows missing");
            require(rows[0].contains("安装包\n") && !rows[0].contains("安装包\n未取得"),
                    "storage nested APK row unavailable");
            require(fixture.length() == 4096, "read-only stats changed fixture");
            android.util.Log.i("StorageStatsEvidence", "PASS storage categories and unknown roots SDK "
                    + android.os.Build.VERSION.SDK_INT);
        } catch (Exception failure) {
            throw new AssertionError(failure);
        } finally {
            if (page != null) runner.runOnMainSync(page::finish);
            // This is only the unique synthetic file created by this test, never a user cache.
            boolean cleaned = fixture == null || fixture.delete();
            android.content.SharedPreferences.Editor editor = prefs.edit();
            if (oldVideo == null) editor.remove("save_path_video"); else editor.putString("save_path_video", oldVideo);
            if (oldPicture == null) editor.remove("save_path_pictures"); else editor.putString("save_path_pictures", oldPicture);
            require(editor.commit(), "restore storage preferences");
            require(cleaned, "storage fixture cleanup");
        }
    }

    private static void collectText(View view, StringBuilder out) {
        if (view instanceof android.widget.TextView)
            out.append(((android.widget.TextView) view).getText()).append('\n');
        else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectText(group.getChildAt(i), out);
        }
    }

    private static void checkIcon(ImageView image, String name) {
        require(image != null && image.getDrawable() != null, "missing icon " + name);
        Drawable d = image.getDrawable();
        Bitmap bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, 48, 48);
        d.draw(new Canvas(bitmap));
        int pixels = 0;
        for (int x = 0; x < 48; x++) {
            for (int y = 0; y < 48; y++) {
                if (Color.alpha(bitmap.getPixel(x, y)) > 128) pixels++;
            }
        }
        bitmap.recycle();
        require(pixels > 20 && pixels < 2000, "empty or opaque box " + name + " pixels=" + pixels);
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
