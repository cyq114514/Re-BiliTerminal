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

import androidx.core.graphics.drawable.DrawableCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.search.SearchActivity;
import com.RobinNotBad.BiliClient.thirdparty.mcu.quantize.QuantizerCelebi;
import com.RobinNotBad.BiliClient.thirdparty.mcu.score.Score;
import com.RobinNotBad.BiliClient.ui.theme.ImageSeeder;
import com.RobinNotBad.BiliClient.ui.theme.TonalPalette;
import com.RobinNotBad.BiliClient.ui.widget.CircleDrawable;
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
                checkCircleThumbTint();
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
        verifyManualImageCache(context);
    }

    /** Genuine legacy-device touch + Glide owner fixture; never use an existing image entry. */
    private void verifyManualImageCache(Context context) {
        android.content.SharedPreferences prefs = context.getSharedPreferences("default", 0);
        require(com.RobinNotBad.BiliClient.BuildConfig.DEBUG
                && "com.RobinNotBad.BiliClient.re.test".equals(context.getPackageName())
                && ("goldfish".equals(android.os.Build.HARDWARE)
                || "ranchu".equals(android.os.Build.HARDWARE)), "disposable synthetic debug emulator required");
        require(prefs == com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.getSharedPreferences()
                && prefs.getLong(com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.mid, 0) == 0L,
                "actual signed-out preference owner required");
        final String mode = com.RobinNotBad.BiliClient.util.ScreenProfile.KEY_MODE;
        final String shape = com.RobinNotBad.BiliClient.util.ScreenProfile.KEY_ROUND_ENABLED;
        Object oldScale = prefs.getAll().get("dpi");
        Object oldMode = prefs.getAll().get(mode);
        Object oldRound = prefs.getAll().get(shape);
        Object oldLandscape = prefs.getAll().get("ui_landscape");
        boolean oldForce = com.RobinNotBad.BiliClient.BiliTerminal.DPI_FORCE_CHANGE;
        java.io.File sentinel = null;
        try {
            java.io.File data = new java.io.File(context.getApplicationInfo().dataDir).getCanonicalFile();
            java.io.File root = context.getCacheDir().getCanonicalFile();
            require(new java.io.File(data, "cache").equals(root), "private synthetic root");
            java.io.File owner = new java.io.File(root,
                    com.bumptech.glide.load.engine.cache.DiskCache.Factory.DEFAULT_DISK_CACHE_DIR);
            require(owner.equals(owner.getCanonicalFile()), "synthetic owner path");
            requireOnlyFixture(owner, null); // Fail before creating anything if existing entries are present.
            sentinel = java.io.File.createTempFile("cleanup-fixture-", ".keep", root);
            byte[] keep = "synthetic non-Glide sentinel".getBytes("UTF-8");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(sentinel)) { out.write(keep); }
            byte[] image = android.util.Base64.decode(
                    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aB1cAAAAASUVORK5CYII=",
                    android.util.Base64.DEFAULT);
            java.io.File cached = writeImageFixture(context, image);
            // Reuse only the verified synthetic entry across the two independent,
            // genuinely rendered square/forced-round screens. No other data is touched.
            for (boolean round : new boolean[]{false, true}) {
                require(cached.getParentFile().getCanonicalFile().equals(owner) && cached.isFile(),
                        "real Glide entry missing");
                requireOnlyFixture(owner, cached);
                float scale = round ? 1.8f : 1f;
                runner.runOnMainSync(() -> {
                    require(prefs.edit().putFloat("dpi", scale).putBoolean(shape, round)
                            .putString(mode, round
                                    ? com.RobinNotBad.BiliClient.util.ScreenProfile.MODE_NAME_ROUND
                                    : com.RobinNotBad.BiliClient.util.ScreenProfile.MODE_NAME_SQUARE)
                            .putBoolean("ui_landscape", false).commit(), "cleanup fixture layout");
                    com.RobinNotBad.BiliClient.BiliTerminal.DPI_FORCE_CHANGE = true;
                });
                Activity page = runner.startActivitySync(new Intent(context,
                        com.RobinNotBad.BiliClient.activity.settings.StorageUsageActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                try {
                    int[] geometry = {0, 0, 0};
                    runner.runOnMainSync(() -> {
                        require(com.RobinNotBad.BiliClient.util.ScreenProfile.isRoundUi(page) == round,
                                "actual storage page shape");
                        android.util.DisplayMetrics physical = new android.util.DisplayMetrics();
                        page.getWindowManager().getDefaultDisplay().getRealMetrics(physical);
                        // Match the existing Legacy runner's real profile, not an artificial
                        // wm size override. Only KitKat has a physical 240x240 framebuffer.
                        int api = android.os.Build.VERSION.SDK_INT;
                        int expectedWidth = api == 19 ? 240 : api == 21 ? 480 : 360;
                        int expectedHeight = api == 19 ? 240 : api == 21 ? 800 : 360;
                        require((api == 19 || api == 21 || api == 28)
                                        && physical.widthPixels == expectedWidth && physical.heightPixels == expectedHeight,
                                "physical Legacy storage fixture geometry");
                        geometry[0] = physical.widthPixels;
                        geometry[1] = physical.heightPixels;
                        geometry[2] = page.getResources().getDisplayMetrics().densityDpi;
                        require(physical.densityDpi == 160 && geometry[2] == Math.round(160 * scale),
                                "actual storage page density");
                    });
                    String stem = "storage-image-clear-" + (round ? "round-180" : "square-100");
                    openCleanupDialog(page, !round);
                    touchConfirmation(page, "取消", context, null, geometry);
                    require(cached.isFile(), "cancel deleted the synthetic entry");
                    checkSentinel(sentinel, keep);
                    runner.runOnMainSync(() -> require(page.findViewById(R.id.storage_image_cleanup_status)
                            .getVisibility() == View.GONE, "cancel submitted cleanup"));

                    openCleanupDialog(page, false);
                    require(cached.isFile(), "entry disappeared before confirmation");
                    requireOnlyFixture(owner, cached);
                    String confirmSha = touchConfirmation(page, "清理", context, stem + "-confirm.png", geometry);
                    String[] status = {""};
                    PlayerMoreSortTouch.await(() -> {
                        runner.runOnMainSync(() -> status[0] = ((android.widget.TextView) page.findViewById(
                                R.id.storage_image_cleanup_status)).getText().toString());
                        return status[0].equals("清理完成，检查时图片磁盘缓存为空。");
                    }, 10000, "manual owner cleanup not verified empty");
                    require(!cached.exists(), "real confirmed clear retained synthetic entry");
                    checkSentinel(sentinel, keep);
                    // A statistics refresh can move the status. Reach its real text by
                    // physical scrolling, without changing programmatic scroll position.
                    reachStorageView(page, R.id.storage_image_cleanup_status, false);
                    String resultSha = saveCleanupResultFrame(context, page, stem + "-result.png", geometry);
                    cached = writeImageFixture(context, image);
                    require(cached.isFile() && cached.getParentFile().getCanonicalFile().equals(owner),
                            "normal Glide cache no longer regenerates");
                    requireOnlyFixture(owner, cached);
                    checkSentinel(sentinel, keep);
                    android.os.Bundle evidence = new android.os.Bundle();
                    evidence.putString("stream", "\nSTORAGE_IMAGE_CLEAR api=" + android.os.Build.VERSION.SDK_INT
                            + " shape=" + (round ? "round" : "square")
                            + " scale=" + (round ? 180 : 100) + " dpi=" + geometry[2]
                            + " px=" + geometry[0] + "x" + geometry[1] + " pid=" + android.os.Process.myPid()
                            + " cancel=true confirm=true rebuilt=true sentinel=true before=" + confirmSha
                            + " after=" + resultSha + " retired=true warning=" + (!round && warningMatched) + "\n");
                    runner.sendStatus(0, evidence);
                } finally {
                    runner.runOnMainSync(page::finish);
                    runner.waitForIdleSync();
                    awaitRetired(page);
                }
            }
        } catch (Exception failure) {
            throw new AssertionError(failure);
        } finally {
            boolean cleaned = sentinel == null || sentinel.delete(); // only our unique synthetic sentinel
            runner.runOnMainSync(() -> {
                android.content.SharedPreferences.Editor edit = prefs.edit();
                restoreLayoutValue(edit, "dpi", oldScale);
                restoreLayoutValue(edit, mode, oldMode);
                restoreLayoutValue(edit, shape, oldRound);
                restoreLayoutValue(edit, "ui_landscape", oldLandscape);
                require(edit.commit(), "restore cleanup fixture layout");
                com.RobinNotBad.BiliClient.BiliTerminal.DPI_FORCE_CHANGE = oldForce;
            });
            runner.waitForIdleSync();
            require(cleaned, "synthetic sentinel cleanup");
        }
    }

    private static void restoreLayoutValue(android.content.SharedPreferences.Editor edit, String key, Object value) {
        if (value == null) edit.remove(key);
        else if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
        else if (value instanceof Float) edit.putFloat(key, (Float) value);
        else if (value instanceof String) edit.putString(key, (String) value);
        else throw new AssertionError("unexpected synthetic layout preference type");
    }

    private static void checkSentinel(java.io.File sentinel, byte[] keep) throws Exception {
        require(sentinel.isFile() && sentinel.length() == keep.length, "unrelated file altered");
        byte[] actual = new byte[keep.length];
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(sentinel))) {
            in.readFully(actual);
            require(in.read() == -1 && java.util.Arrays.equals(keep, actual), "sentinel contents changed");
        }
    }

    private static java.io.File writeImageFixture(Context context, byte[] image) throws Exception {
        com.bumptech.glide.RequestManager manager = com.bumptech.glide.Glide.with(context.getApplicationContext());
        com.bumptech.glide.request.FutureTarget<java.io.File> target =
                manager.downloadOnly().load(image).submit();
        try {
            return target.get(15, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            manager.clear(target);
        }
    }

    private static void requireOnlyFixture(java.io.File owner, java.io.File fixture) throws Exception {
        if (!owner.exists()) {
            require(fixture == null, "missing owner for synthetic fixture");
            return;
        }
        require(owner.isDirectory() && owner.equals(owner.getCanonicalFile()), "owner path changed");
        java.io.File[] entries = owner.listFiles();
        require(entries != null && entries.length <= 4, "non-fixture image cache present");
        for (java.io.File entry : entries) {
            String name = entry.getName();
            require(entry.equals(entry.getCanonicalFile()) && entry.isFile()
                    && ("journal".equals(name) || "journal.tmp".equals(name) || "journal.bkp".equals(name)
                    || (fixture != null && fixture.getCanonicalFile().equals(entry.getCanonicalFile()))),
                    "existing non-fixture Glide entry; refusing actual cleanup");
        }
    }

    // finish() can return before the previous instance of the same activity loses
    // its window. Do not switch the profile underneath that still-attached decor.
    private void awaitRetired(Activity previous) throws Exception {
        boolean[] retired = {false};
        PlayerMoreSortTouch.await(() -> {
            runner.runOnMainSync(() -> retired[0] = previous.isDestroyed()
                    && !previous.getWindow().getDecorView().isAttachedToWindow());
            return retired[0];
        }, 5000, "storage fixture page not retired");
    }

    private boolean warningChecked, warningMatched;

    private android.graphics.Rect reachStorageView(Activity page, int controlId, boolean first) throws Exception {
        long deadline = android.os.SystemClock.uptimeMillis() + 10000;
        boolean[] warningCandidate = {false};
        boolean[] state = {false, false, false};
        int[] rows = {0};
        try {
            PlayerMoreSortTouch.await(() -> {
                runner.runOnMainSync(() -> {
                    state[0] = page.hasWindowFocus();
                    state[1] = page.isFinishing();
                    state[2] = page.isDestroyed();
                    rows[0] = ((ViewGroup) page.findViewById(R.id.storage_rows)).getChildCount();
                    warningCandidate[0] = first && android.os.Build.VERSION.SDK_INT == 28
                            && !state[0] && !state[1] && !state[2] && rows[0] >= 9
                            && page.getWindow().getDecorView().isAttachedToWindow()
                            && ((androidx.lifecycle.LifecycleOwner) page).getLifecycle().getCurrentState()
                            == androidx.lifecycle.Lifecycle.State.RESUMED && cleanupDialog(page) == null;
                });
                // Only the exact AOSP debuggable-app warning, once before any user
                // action. A match is never proof that our page has regained focus.
                if (warningCandidate[0] && !warningChecked && android.os.SystemClock.uptimeMillis() < deadline) {
                    warningChecked = true;
                    warningMatched = Api28DebugWarning.acknowledge(runner);
                }
                return state[0] && !state[1] && !state[2] && rows[0] >= 9
                        && android.os.SystemClock.uptimeMillis() < deadline;
            }, 10000, "storage page and actual statistics not ready");
        } catch (AssertionError timeout) {
            // These are the scalars from the final actual poll. Diagnostics cannot
            // replace the original readiness failure, even under low memory.
            AssertionError reported = timeout;
            try {
                reported = new AssertionError("STORAGE_CLEAR_READY " + cleanupFixtureProfile(page) + " focus=" + state[0]
                        + " finishing=" + state[1] + " destroyed=" + state[2] + " rows=" + rows[0]
                        + " owner=" + cleanupRootCategory(page), timeout);
            } catch (Throwable diagnosticUnavailable) {
                // Preserve the original primary assertion on any evidence failure.
            }
            throw reported;
        }
        View[] views = new View[2];
        runner.runOnMainSync(() -> {
            views[0] = page.findViewById(controlId);
            views[1] = page.findViewById(R.id.scroll);
        });
        View button = views[0], scroll = views[1];
        require(button != null && scroll != null, "missing real storage views");
        android.graphics.Rect hit = null;
        for (int i = 0; i < 24 && hit == null; i++) {
            android.graphics.Rect candidate = PlayerMoreSortTouch.visible(runner, page, button);
            if (candidate != null && candidate.height() >= button.getHeight()) hit = candidate;
            else {
                android.graphics.Rect viewport = PlayerMoreSortTouch.visible(runner, page, scroll);
                require(viewport != null, "storage scroll not focused");
                int[] pos = new int[2];
                int[] height = {0};
                runner.runOnMainSync(() -> {
                    button.getLocationOnScreen(pos);
                    height[0] = button.getHeight();
                });
                int x = viewport.centerX();
                int start = viewport.top + viewport.height() * 2 / 3;
                int end = viewport.top + viewport.height() / 3;
                if (pos[1] + height[0] / 2 < viewport.centerY()) {
                    int reverse = start; start = end; end = reverse;
                }
                PlayerMoreSortTouch.await(() -> PlayerMoreSortTouch.currentWindow(runner, page) >= 0,
                        4000, "storage scroll has no exact current app window");
                PlayerMoreSortTouch.drag(runner, x, start, x, end, 0);
            }
        }
        require(hit != null, "storage control unreachable by real touch scrolling");
        final android.graphics.Rect[] prior = {hit};
        PlayerMoreSortTouch.await(() -> {
            android.graphics.Rect actual = PlayerMoreSortTouch.visible(runner, page, button);
            boolean stable = actual != null && actual.equals(prior[0])
                    && actual.height() >= button.getHeight();
            prior[0] = actual;
            return stable;
        }, 2500, "storage control did not settle naturally");
        if (controlId == R.id.storage_clear_image_cache)
            require(prior[0].width() >= 22 && prior[0].height() >= 22, "storage entry touch target too small");
        return prior[0];
    }

    private static String cleanupFixtureProfile(Activity page) {
        return "shape=" + (com.RobinNotBad.BiliClient.util.ScreenProfile.isRoundUi(page) ? "round" : "square")
                + " dpi=" + page.getResources().getDisplayMetrics().densityDpi;
    }

    /** Failure-only, one active-root classification without reading any node text. */
    private String cleanupRootCategory(Activity page) {
        android.view.accessibility.AccessibilityNodeInfo root = null;
        try {
            root = runner.getUiAutomation().getRootInActiveWindow();
            if (root == null) return "none";
            CharSequence pkg = root.getPackageName();
            if (pkg == null) return "unknown";
            if (page.getPackageName().contentEquals(pkg)) return "app";
            if ("android".contentEquals(pkg)) return "android";
            if ("com.android.systemui".contentEquals(pkg)) return "systemui";
            if ("com.android.launcher".contentEquals(pkg) || "com.android.launcher2".contentEquals(pkg)
                    || "com.android.launcher3".contentEquals(pkg)) return "launcher";
            return "other";
        } catch (RuntimeException unavailable) {
            return "unknown";
        } finally {
            if (root != null) root.recycle();
        }
    }

    private void openCleanupDialog(Activity page, boolean first) throws Exception {
        reachStorageView(page, R.id.storage_clear_image_cache, first);
        // The old raw rectangle touch did not establish the settled glyph nor
        // stable active window before injection. Use the existing exact focused
        // compositor/glyph route (no second touch) for this physical activation.
        PlayerMoreSortTouch.tapLabel(runner, page, "清理图片缓存", null, null);
        try {
            PlayerMoreSortTouch.await(() -> {
                android.app.Dialog[] dialog = {null};
                runner.runOnMainSync(() -> dialog[0] = cleanupDialog(page));
                return confirmationWindowOwned(page, dialog[0]);
            }, 5000, "actual cleanup confirmation not focused and owned");
        } catch (AssertionError failure) {
            AssertionError reported = failure;
            try {
                reported = new AssertionError("storage confirmation after touch " + cleanupFocusDiagnostic(page), failure);
            } catch (Throwable diagnosticUnavailable) {
                // A failed post-touch diagnostic must not obscure the primary red.
            }
            throw reported;
        }
    }

    /** Only persist an original compositor frame from the proved target owner. */
    private String writeCleanupFrame(Context context, Bitmap frame, String name, int[] geometry) throws Exception {
        require(name.matches("storage-image-clear-(square-100|round-180)-(confirm|result)[.]png"),
                "unexpected synthetic frame name");
        require(frame != null && frame.getWidth() == geometry[0] && frame.getHeight() == geometry[1],
                "actual storage compositor frame mismatch");
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        require(frame.compress(Bitmap.CompressFormat.PNG, 100, bytes), "storage compositor encode failed");
        byte[] png = bytes.toByteArray();
        java.io.File folder = new java.io.File(context.getFilesDir(), "storage-image-clear");
        require(folder.isDirectory() || folder.mkdir(), "storage evidence folder");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(new java.io.File(folder, name + ".b64"))) {
            out.write(android.util.Base64.encode(png, android.util.Base64.NO_WRAP));
        }
        StringBuilder sha = new StringBuilder();
        for (byte b : java.security.MessageDigest.getInstance("SHA-256").digest(png)) {
            sha.append(Character.forDigit((b >>> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        }
        return sha.toString();
    }

    private String saveCleanupResultFrame(Context context, Activity page, String name, int[] geometry) throws Exception {
        android.os.IBinder owner = requireCleanupResultOwner(page);
        Bitmap frame = OfflineFeedDeviceEvidence.capture(runner, page);
        try {
            require(requireCleanupResultOwner(page) == owner, "storage result window changed during capture");
            return writeCleanupFrame(context, frame, name, geometry);
        } finally { if (frame != null) frame.recycle(); }
    }

    private android.os.IBinder requireCleanupResultOwner(Activity page) {
        View[] target = {null};
        android.os.IBinder[] token = {null};
        runner.runOnMainSync(() -> {
            require(!page.isFinishing() && !page.isDestroyed(), "storage result page retired");
            View status = page.findViewById(R.id.storage_image_cleanup_status);
            require(page.hasWindowFocus() && status.isShown()
                    && ((android.widget.TextView) status).getText().toString()
                    .equals("清理完成，检查时图片磁盘缓存为空。"), "storage result frame no longer owned");
            target[0] = status;
            token[0] = page.getWindow().getDecorView().getWindowToken();
            require(token[0] != null, "storage result window token unavailable");
        });
        require(PlayerMoreSortTouch.currentWindow(runner, page) >= 0, "storage result not in exact active owner");
        android.graphics.Rect hit = PlayerMoreSortTouch.visible(runner, page, target[0]);
        require(hit != null && hit.height() >= Math.min(24, target[0].getHeight()), "storage result clipped");
        return token[0];
    }

    private android.app.Dialog cleanupDialog(Activity page) {
        try {
            java.lang.reflect.Field field = page.getClass().getDeclaredField("confirmation");
            field.setAccessible(true);
            return (android.app.Dialog) field.get(page); // Observe the real dialog only; don't mutate it.
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static boolean confirmationFocused(android.app.Dialog dialog) {
        return dialog != null && dialog.isShowing() && dialog.getWindow() != null
                && dialog.getWindow().getDecorView().isAttachedToWindow()
                && dialog.getWindow().getDecorView().hasWindowFocus();
    }

    private int confirmationWindow(Activity page, android.app.Dialog expected) {
        int[] id = {-1};
        runner.runOnMainSync(() -> {
            if (expected == null || cleanupDialog(page) != expected || !confirmationFocused(expected)) return;
            android.view.accessibility.AccessibilityNodeInfo node =
                    expected.getWindow().getDecorView().createAccessibilityNodeInfo();
            if (node != null) try { id[0] = node.getWindowId(); } finally { node.recycle(); }
        });
        return id[0];
    }

    private boolean confirmationWindowOwned(Activity page, android.app.Dialog dialog) {
        int expected = confirmationWindow(page, dialog);
        if (expected < 0) return false;
        android.view.accessibility.AccessibilityNodeInfo root = runner.getUiAutomation().getRootInActiveWindow();
        if (root == null) return false;
        try {
            return root.refresh() && root.getWindowId() == expected && root.isVisibleToUser()
                    && page.getPackageName().contentEquals(root.getPackageName() == null ? "" : root.getPackageName())
                    && confirmationWindow(page, dialog) == expected;
        } finally { root.recycle(); }
    }

    /** Only fixed focus/lifecycle booleans after failure, never unknown window contents. */
    private String cleanupFocusDiagnostic(Activity page) {
        String[] state = {""};
        runner.runOnMainSync(() -> {
            View button = page.findViewById(R.id.storage_clear_image_cache);
            android.app.Dialog dialog = cleanupDialog(page);
            View decor = dialog == null || dialog.getWindow() == null ? null : dialog.getWindow().getDecorView();
            state[0] = "pageFocus=" + page.hasWindowFocus() + " finishing=" + page.isFinishing()
                    + " destroyed=" + page.isDestroyed() + " button=" + (button != null)
                    + " shown=" + (button != null && button.isShown())
                    + " enabled=" + (button != null && button.isEnabled())
                    + " dialog=" + (dialog != null) + " showing=" + (dialog != null && dialog.isShowing())
                    + " attached=" + (decor != null && decor.isAttachedToWindow())
                    + " dialogFocus=" + (decor != null && decor.hasWindowFocus());
        });
        return state[0];
    }

    /** Local snapshot of a single actual confirmation and its own layout. */
    private static final class StorageConfirmTarget {
        View root;
        android.widget.TextView button;
        android.widget.ScrollView scroll;
        android.os.IBinder token;
        android.graphics.Rect full = new android.graphics.Rect(), clip = new android.graphics.Rect(),
                viewport = new android.graphics.Rect();
        int scrollY;
        boolean layout, up, down;
        OfflineFeedDeviceEvidence.EntryTarget glyph;

        boolean sameGeometry(StorageConfirmTarget other) {
            return other != null && root == other.root && button == other.button && scroll == other.scroll
                    && token != null && token == other.token && scrollY == other.scrollY
                    && layout == other.layout && up == other.up && down == other.down
                    && full.equals(other.full) && clip.equals(other.clip) && viewport.equals(other.viewport);
        }

        boolean sameGlyph(StorageConfirmTarget other) {
            return sameGeometry(other) && glyph != null && glyph.same(other.glyph);
        }
    }

    private static boolean descendantOf(View child, View parent) {
        for (View view = child; view != null; view = view.getParent() instanceof View ? (View) view.getParent() : null)
            if (view == parent) return true;
        return false;
    }

    // BEGIN STORAGE CONFIRMATION VIEWPORT
    private static void clipConfirmationBody(View scrolling, android.graphics.Rect viewport) {
        // dialog_scroll uses the platform default clipping. Conservatively
        // exclude all padding even on KitKat, which has no framework getter.
        int[] origin = new int[2];
        scrolling.getLocationOnScreen(origin);
        int left = origin[0] + scrolling.getPaddingLeft();
        int top = origin[1] + scrolling.getPaddingTop();
        int right = origin[0] + scrolling.getWidth() - scrolling.getPaddingRight();
        int bottom = origin[1] + scrolling.getHeight() - scrolling.getPaddingBottom();
        if (left >= right || top >= bottom || !viewport.intersect(left, top, right, bottom))
            viewport.setEmpty();
    }
    // END STORAGE CONFIRMATION VIEWPORT

    // Instrumentation.runOnMainSync does not propagate an exception from
    // its Runnable to the caller. Re-throw the very same test failure on
    // the runner thread so its original stack survives in the result.
    private void inspectConfirmation(Runnable probe) {
        Throwable[] thrown = {null};
        runner.runOnMainSync(() -> {
            try { probe.run(); }
            catch (RuntimeException | Error failure) { thrown[0] = failure; }
        });
        if (thrown[0] instanceof Error) throw (Error) thrown[0];
        if (thrown[0] != null) throw (RuntimeException) thrown[0];
    }

    private StorageConfirmTarget confirmationTarget(Activity page, android.app.Dialog dialog, String action) {
        return confirmationTarget(page, dialog, action, true);
    }

    private StorageConfirmTarget confirmationTarget(Activity page, android.app.Dialog dialog, String action,
                                                     boolean withGlyph) {
        StorageConfirmTarget[] result = {null};
        inspectConfirmation(() -> {
            if (cleanupDialog(page) != dialog || !confirmationFocused(dialog)) return;
            View root = dialog.getWindow().getDecorView();
            View found = cleanupButton(root, action);
            if (!(found instanceof android.widget.TextView) || found.getRootView() != root
                    || !found.isAttachedToWindow() || !found.isClickable() || !found.isEnabled()
                    || found.getWindowToken() != root.getWindowToken() || root.getWindowToken() == null) return;
            StorageConfirmTarget out = new StorageConfirmTarget();
            out.root = root;
            out.button = (android.widget.TextView) found;
            out.token = root.getWindowToken();
            int[] xy = new int[2]; found.getLocationOnScreen(xy);
            out.full.set(xy[0], xy[1], xy[0] + found.getWidth(), xy[1] + found.getHeight());
            out.layout = !root.isLayoutRequested() && !found.isLayoutRequested();
            OfflineFeedDeviceEvidence.screenBounds(found, out.clip);
            View scrolling = root.findViewById(R.id.dialog_scroll);
            // Some AdaptiveDialog configurations intentionally move both original
            // buttons into the message scroll. Only that actual ancestry licenses
            // a gesture; never scroll another window or a fixed foot bar.
            if (scrolling instanceof android.widget.ScrollView && scrolling.getRootView() == root
                    && scrolling.isAttachedToWindow() && scrolling.getWindowToken() == out.token
                    && descendantOf(found, scrolling)) {
                out.scroll = (android.widget.ScrollView) scrolling;
                out.layout &= !scrolling.isLayoutRequested();
                out.scrollY = scrolling.getScrollY();
                out.up = scrolling.canScrollVertically(-1);
                out.down = scrolling.canScrollVertically(1);
                if (OfflineFeedDeviceEvidence.screenBounds(scrolling, out.viewport)) {
                    clipConfirmationBody(scrolling, out.viewport);
                    if (!out.clip.intersect(out.viewport)) out.clip.setEmpty();
                } else out.clip.setEmpty();
            }
            android.util.DisplayMetrics physical = new android.util.DisplayMetrics();
            page.getWindowManager().getDefaultDisplay().getRealMetrics(physical);
            if (!out.clip.intersect(0, 0, physical.widthPixels, physical.heightPixels)) out.clip.setEmpty();
            if (!out.viewport.isEmpty() && !out.viewport.intersect(0, 0, physical.widthPixels, physical.heightPixels))
                out.viewport.setEmpty();
            if (withGlyph && out.layout && found.isShown() && found.hasWindowFocus()
                    && out.clip.width() >= 22 && out.clip.height() >= 22
                    && out.clip.height() >= Math.min(24, found.getHeight())) {
                out.glyph = OfflineFeedDeviceEvidence.completeOwnedTextGlyph(page, root, out.button, out.clip);
            }
            result[0] = out;
        });
        return result[0];
    }

    private String confirmationTargetDiagnostic(Activity page, android.app.Dialog dialog, String action) {
        StorageConfirmTarget s = confirmationTarget(page, dialog, action, false);
        if (s == null) return "owner=" + cleanupRootCategory(page) + " target=false";
        return "owner=" + cleanupRootCategory(page) + " target=true size=" + s.full.width() + "x" + s.full.height()
                + " clip=" + s.clip.width() + "x" + s.clip.height() + " viewport=" + s.viewport.width()
                + "x" + s.viewport.height() + " scroll=" + (s.scroll != null) + " y=" + s.scrollY
                + " up=" + s.up + " down=" + s.down + " settled=" + s.layout;
    }

    private void scrollToConfirmationAction(Activity page, android.app.Dialog dialog, String action,
                                            StorageConfirmTarget before) throws Exception {
        require(before.scroll != null && before.layout && !before.viewport.isEmpty(), "no owned confirmation body");
        boolean forward = before.full.centerY() > before.viewport.centerY();
        require(forward ? before.down : before.up, "confirmation action still clipped at real scroll boundary");
        int slop = android.view.ViewConfiguration.get(before.scroll.getContext()).getScaledTouchSlop();
        int x = before.viewport.centerX(), top = before.viewport.top + 1, bottom = before.viewport.bottom - 2;
        while (top < bottom && !OfflineFeedDeviceEvidence.inside(page, x, top)) top++;
        while (bottom > top && !OfflineFeedDeviceEvidence.inside(page, x, bottom)) bottom--;
        require(bottom - top > slop + 3, "confirmation body has no safe physical scroll span");
        int residual = Math.abs(before.full.centerY() - before.viewport.centerY());
        require(residual > slop, "clipped confirmation target has no useful scroll displacement");
        int travel = Math.min(bottom - top, Math.max(slop + 3, residual + slop));
        int start = forward ? bottom : top, end = start + (forward ? -travel : travel);
        require(confirmationWindowOwned(page, dialog) && before.sameGeometry(confirmationTarget(page, dialog, action, false)),
                "confirmation scroll geometry or owner changed before DOWN");
        require(confirmationWindowOwned(page, dialog), "confirmation active owner changed before scroll DOWN");
        long now = android.os.SystemClock.uptimeMillis();
        boolean pending = false;
        try {
            PlayerMoreSortTouch.event(runner, now, android.view.MotionEvent.ACTION_DOWN, x, start);
            pending = true;
            for (int i = 1; i <= 5; i++) {
                android.os.SystemClock.sleep(35);
                PlayerMoreSortTouch.event(runner, now, android.view.MotionEvent.ACTION_MOVE, x, start + (end-start)*i/5);
            }
            android.os.SystemClock.sleep(100);
            StorageConfirmTarget inFlight = confirmationTarget(page, dialog, action, false);
            require(inFlight != null && inFlight.root == before.root && inFlight.token == before.token
                    && inFlight.scroll == before.scroll && confirmationWindowOwned(page, dialog),
                    "confirmation scroll owner changed before UP");
            PlayerMoreSortTouch.event(runner, now, android.view.MotionEvent.ACTION_UP, x, end);
            pending = false;
        } catch (RuntimeException | Error failed) {
            if (pending) try {
                PlayerMoreSortTouch.event(runner, now, android.view.MotionEvent.ACTION_CANCEL, x, end);
            } catch (Throwable cancelUnavailable) {
                // Best-effort termination of an already failed pointer stream;
                // never append arbitrary cleanup exception contents or lose the
                // actual primary gesture failure.
            }
            throw failed;
        }
        runner.waitForIdleSync();
        PlayerMoreSortTouch.await(() -> {
            StorageConfirmTarget after = confirmationTarget(page, dialog, action, false);
            return after != null && after.scroll == before.scroll && after.root == before.root
                    && after.token == before.token && (forward ? after.scrollY > before.scrollY : after.scrollY < before.scrollY)
                    && confirmationWindowOwned(page, dialog);
        }, 2000, "actual confirmation body scroll did not move in the chosen direction");
    }

    private StorageConfirmTarget revealConfirmationAction(Activity page, android.app.Dialog dialog,
                                                           String action) throws Exception {
        long deadline = android.os.SystemClock.uptimeMillis() + 15000;
        int gestures = 0;
        StorageConfirmTarget previous = null;
        do {
            StorageConfirmTarget sample = confirmationTarget(page, dialog, action);
            if (sample == null || !sample.layout || !confirmationWindowOwned(page, dialog)
                    || !sample.sameGeometry(previous)) {
                previous = sample;
                android.os.SystemClock.sleep(100);
                continue;
            }
            if (sample.glyph != null || previous.glyph != null) {
                if (sample.glyph != null && sample.sameGlyph(previous)) return sample;
                previous = sample;
                android.os.SystemClock.sleep(100);
                continue;
            }
            if (sample.scroll == null || gestures >= 12) break;
            // Natural layout and scroll position were stationary across two actual
            // samples. The following stroke is real input, never scrollTo or a retry
            // of the destructive action.
            scrollToConfirmationAction(page, dialog, action, sample);
            gestures++;
            previous = null;
            android.os.SystemClock.sleep(100);
        } while (android.os.SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("actual complete confirmation glyph and 22px target unreachable");
    }

    private String touchConfirmation(Activity page, String action, Context context, String frameName,
                                     int[] geometry) throws Exception {
        android.app.Dialog[] shown = {null};
        runner.runOnMainSync(() -> shown[0] = cleanupDialog(page));
        android.app.Dialog dialog = shown[0];
        require(dialog != null, "actual cleanup confirmation missing");
        require(confirmationWindowOwned(page, dialog), "actual cleanup confirmation not owned");
        StorageConfirmTarget stable = null, previous = null;
        String sha = null;
        try {
            revealConfirmationAction(page, dialog, action);
            long deadline = android.os.SystemClock.uptimeMillis() + 6000;
            do {
                StorageConfirmTarget before = confirmationTarget(page, dialog, action);
                if (before == null || before.glyph == null || !confirmationWindowOwned(page, dialog)) {
                    previous = null;
                    android.os.SystemClock.sleep(90);
                    continue;
                }
                Bitmap frame = OfflineFeedDeviceEvidence.capture(runner, page);
                try {
                    StorageConfirmTarget after = confirmationTarget(page, dialog, action);
                    boolean exactFrame = frame != null && frame.getWidth() == geometry[0] && frame.getHeight() == geometry[1]
                            && before.sameGlyph(after) && confirmationWindowOwned(page, dialog);
                    double[] score = exactFrame ? before.glyph.score(frame) : new double[]{-1, -1};
                    boolean pass = exactFrame && score[0] >= .45 && score[1] >= 20;
                    if (pass && before.sameGlyph(previous)) {
                        stable = after;
                        // Confirm and result are the two mandatory original frames
                        // for this shape. Cancel has the same actual two-frame glyph
                        // proof and one physical touch, but no extra exported image.
                        if (frameName != null) sha = writeCleanupFrame(context, frame, frameName, geometry);
                        break;
                    }
                    previous = pass ? before : null;
                } finally { if (frame != null) frame.recycle(); }
                android.os.SystemClock.sleep(100);
            } while (android.os.SystemClock.uptimeMillis() < deadline);
            require(stable != null && stable.glyph != null, "confirmation target did not render stable real glyph");
            require((frameName == null || sha != null) && stable.sameGlyph(confirmationTarget(page, dialog, action))
                    && confirmationWindowOwned(page, dialog), "confirmation target or owner changed before DOWN");
            int x = stable.glyph.x, y = stable.glyph.y;
            require(stable.clip.contains(x, y) && OfflineFeedDeviceEvidence.inside(page, x, y),
                    "confirmation glyph outside measured safe touch target");
            long now = android.os.SystemClock.uptimeMillis();
            boolean pending = false;
            try {
                PlayerMoreSortTouch.event(runner, now, android.view.MotionEvent.ACTION_DOWN, x, y);
                pending = true;
                android.os.SystemClock.sleep(60);
                require(confirmationWindowOwned(page, dialog)
                        && stable.sameGeometry(confirmationTarget(page, dialog, action, false)),
                        "confirmation target changed during single press");
                PlayerMoreSortTouch.event(runner, now, android.view.MotionEvent.ACTION_UP, x, y);
                pending = false;
            } catch (RuntimeException | Error failed) {
                if (pending) try {
                    PlayerMoreSortTouch.event(runner, now, android.view.MotionEvent.ACTION_CANCEL, x, y);
                } catch (Throwable cancelUnavailable) {
                    // Best-effort termination of an already failed pointer stream;
                    // never append arbitrary cleanup exception contents or lose the
                    // actual primary gesture failure.
                }
                throw failed;
            }
            runner.waitForIdleSync();
            PlayerMoreSortTouch.await(() -> {
                boolean[] closed = {false};
                runner.runOnMainSync(() -> closed[0] = !dialog.isShowing());
                return closed[0];
            }, 5000, "cleanup dialog did not dismiss after single real touch");
            return sha;
        } catch (AssertionError failed) {
            AssertionError reported = failed;
            try {
                reported = new AssertionError("STORAGE_CLEAR_ACTION " + cleanupFixtureProfile(page)
                        + " action=" + ("取消".equals(action) ? "cancel" : "confirm")
                        + " " + confirmationTargetDiagnostic(page, dialog, action), failed);
            } catch (Throwable diagnosticUnavailable) {
                // Evidence is optional on a red; the actual action assertion is not.
            }
            throw reported;
        }
    }

    private static View cleanupButton(View root, String label) {
        if (root instanceof com.google.android.material.button.MaterialButton
                && label.contentEquals(((android.widget.TextView) root).getText())) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = cleanupButton(group.getChildAt(i), label);
                if (found != null) return found;
            }
        }
        return null;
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
        try {
            awaitRetired(page);
        } catch (Exception failure) {
            throw new AssertionError(failure);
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

    // Exercise the public AndroidX wrapper on KitKat and platform tint on newer devices.
    private static void checkCircleThumbTint() {
        Drawable thumb = DrawableCompat.wrap(new CircleDrawable(16, Color.WHITE));
        thumb.setBounds(0, 0, 32, 16);
        Bitmap pixels = Bitmap.createBitmap(32, 16, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(pixels);
            for (int color : new int[]{Color.RED, Color.BLUE}) {
                DrawableCompat.setTint(thumb, color);
                pixels.eraseColor(Color.TRANSPARENT);
                thumb.draw(canvas);
                require(pixels.getPixel(16, 8) == color, "circle thumb tint did not update");
                require(pixels.getPixel(3, 8) == Color.TRANSPARENT, "circle thumb stretched");
            }
        } finally {
            pixels.recycle();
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
