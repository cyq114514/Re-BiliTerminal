package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.activity.dynamic.FollowVideosActivity;
import com.RobinNotBad.BiliClient.activity.video.MovieActivity;
import com.RobinNotBad.BiliClient.activity.video.shortvideo.ShortVideoPlayerActivity;
import com.RobinNotBad.BiliClient.ui.widget.WheelMenuView;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Collections;
import java.util.Map;

/** Offline synthetic menu; block destination starts before they can load any media. */
final class MenuMediaGlyphContract {
    private static final String[] KEYS = {"short_video", "follow_videos", "movie"};
    private static final String[] LABELS = {"短片", "追更", "电影"};
    private static final int[] GLYPHS = {R.drawable.icon_menu_media_short,
            R.drawable.icon_menu_media_follow, R.drawable.icon_menu_media_film};
    private static final Class<?>[] TARGETS = {ShortVideoPlayerActivity.class,
            FollowVideosActivity.class, MovieActivity.class};

    static void run(Instrumentation inst, boolean round) {
        Context ctx = inst.getTargetContext();
        SharedPreferences prefs = ctx.getSharedPreferences("default", Context.MODE_PRIVATE);
        require("com.RobinNotBad.BiliClient.re.test".equals(ctx.getPackageName())
                && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE)),
                "requires an isolated disposable debug emulator");
        Map<String, ?> before = prefs.getAll();
        int originalConfig = ctx.getResources().getConfiguration().densityDpi;
        int originalMetrics = ctx.getResources().getDisplayMetrics().densityDpi;
        int physicalDpi = inst.getContext().getResources().getDisplayMetrics().densityDpi;
        float originalScale = prefs.getFloat("dpi", 1f);
        boolean originalForce = BiliTerminal.DPI_FORCE_CHANGE;
        require(prefs.getLong(SharedPreferencesUtil.mid, 0L) == 0L, "requires an empty test account");
        String[] keys = {"dpi", "menu_short_video", "menu_follow_videos", "menu_movie",
                ScreenProfile.KEY_MODE, ScreenProfile.KEY_ROUND_ENABLED, SharedPreferencesUtil.MENU_SORT,
                SharedPreferencesUtil.mid, SharedPreferencesUtil.last_version, SharedPreferencesUtil.UPDATE_LOG_SEEN_CODE,
                SharedPreferencesUtil.QOOKIE_MENU_ENABLE, SharedPreferencesUtil.MENU_GRID_COLUMNS,
                SharedPreferencesUtil.NEW_UI_DESIGN, SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK, SharedPreferencesUtil.UPDATE_CHECK_ON_START,
                SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE};
        try {
            require(prefs.edit().putFloat("dpi", 1.8f).putBoolean(ScreenProfile.KEY_ROUND_ENABLED, round)
                    .putString(ScreenProfile.KEY_MODE, round ? ScreenProfile.MODE_NAME_ROUND : ScreenProfile.MODE_NAME_SQUARE)
                    .putLong(SharedPreferencesUtil.mid, 1L).putString(SharedPreferencesUtil.last_version, BuildConfig.VERSION_NAME)
                    .putInt(SharedPreferencesUtil.UPDATE_LOG_SEEN_CODE, Integer.MAX_VALUE)
                    .putBoolean(SharedPreferencesUtil.HIWEAR_ANNOUNCEMENT_AUTO_CHECK, false).putBoolean(SharedPreferencesUtil.UPDATE_CHECK_ON_START, false)
                    .putBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, false)
                    .putBoolean(SharedPreferencesUtil.DYNAMIC_UPDATE_CHECK_ENABLE, false)
                    .remove(SharedPreferencesUtil.NEW_UI_DESIGN).putBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, false)
                    .putBoolean("menu_short_video", true)
                    .putBoolean("menu_follow_videos", true).putBoolean("menu_movie", true).commit(), "menu fixture");
            for (int columns : new int[]{2, 3}) for (int target = 0; target < KEYS.length; target++) {
                // Keep the target physically reachable at the center of the first bound row on a tiny round watch.
                int left = (target + 2) % 3, right = (target + 1) % 3;
                require(prefs.edit().putInt(SharedPreferencesUtil.MENU_GRID_COLUMNS, columns)
                        .putString(SharedPreferencesUtil.MENU_SORT,
                        KEYS[left] + ";" + KEYS[target] + ";" + KEYS[right]).commit(), "menu order");
                checkPage(inst, ctx, round, target, new int[]{left, target, right}, columns, physicalDpi);
            }
        } finally {
            SharedPreferences.Editor restore = prefs.edit();
            for (String key : keys) {
                Object v = before.get(key);
                if (v == null) restore.remove(key);
                else if (v instanceof String) restore.putString(key, (String) v);
                else if (v instanceof Integer) restore.putInt(key, (Integer) v);
                else if (v instanceof Boolean) restore.putBoolean(key, (Boolean) v);
                else if (v instanceof Long) restore.putLong(key, (Long) v);
                else if (v instanceof Float) restore.putFloat(key, (Float) v);
                else throw new AssertionError(key);
            }
            require(restore.commit(), "restore menu fixture");
            // The production settings path (and VersionCodenameDeviceTest) requests a real
            // density context when reverting to 1.0; restoring only the preference leaks scale.
            int[] after = new int[3];
            inst.runOnMainSync(() -> {
                try {
                    BiliTerminal.DPI_FORCE_CHANGE = true;
                    Context c = BiliTerminal.getFitDisplayContext(ctx);
                    after[0] = c.getResources().getDisplayMetrics().densityDpi;
                    after[1] = ctx.getResources().getConfiguration().densityDpi;
                    after[2] = ctx.getResources().getDisplayMetrics().densityDpi;
                } finally { BiliTerminal.DPI_FORCE_CHANGE = originalForce; }
            });
            require(after[0] == (int) (physicalDpi * originalScale)
                    && after[1] == originalConfig && after[2] == originalMetrics,
                    "density after restore=" + java.util.Arrays.toString(after)
                    + " original=" + originalConfig + "/" + originalMetrics);
        }
    }

    private static void checkPage(Instrumentation inst, Context ctx, boolean round, int target, int[] order, int columns, int physicalDpi) {
        MenuActivity menu = (MenuActivity) inst.startActivitySync(new Intent(ctx, MenuActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Instrumentation.ActivityMonitor[] monitors = new Instrumentation.ActivityMonitor[3];
        try {
            boolean[] ready = {false};
            long end = SystemClock.uptimeMillis() + 6000;
            while (!ready[0] && SystemClock.uptimeMillis() < end) {
                inst.waitForIdleSync();
                inst.runOnMainSync(() -> {
                    RecyclerView grid = menu.findViewById(R.id.menu_grid);
                    ready[0] = grid != null && menu.hasWindowFocus() && !grid.isLayoutRequested()
                            && !grid.hasPendingAdapterUpdates() && grid.findViewHolderForAdapterPosition(columns - 1) != null;
                });
                if (!ready[0]) {
                    Api28DebugWarning.acknowledge(inst);
                    SystemClock.sleep(32);
                }
            }
            if (!ready[0]) {
                final String[] state = {""};
                inst.runOnMainSync(() -> {
                    RecyclerView g = menu.findViewById(R.id.menu_grid);
                    state[0] = "shape=" + (round ? "round" : "square") + ",target=" + KEYS[target]
                            + ",focus=" + menu.hasWindowFocus() + ",finishing=" + menu.isFinishing()
                            + (g == null ? ",grid=missing" : ",grid=" + g.getWidth() + "x" + g.getHeight()
                            + ",shown=" + g.isShown() + ",layoutRequested=" + g.isLayoutRequested()
                            + ",pendingAdapter=" + g.hasPendingAdapterUpdates() + ",children=" + g.getChildCount()
                            + ",items=" + (g.getAdapter() == null ? -1 : g.getAdapter().getItemCount())
                            + ",columns=" + columns + ",holderLast=" + (g.findViewHolderForAdapterPosition(columns - 1) != null));
                });
                AccessibilityNodeInfo root = inst.getUiAutomation().getRootInActiveWindow();
                boolean ours = root != null && ctx.getPackageName().contentEquals(
                        root.getPackageName() == null ? "" : root.getPackageName());
                if (root != null) root.recycle();
                AssertionError error = new AssertionError("focused menu first row not bound: "
                        + state[0] + ",appOwnedActiveWindow=" + ours);
                if (ours) {
                    try { screenshot(inst, ctx, "menu-media-readiness-failure"); }
                    catch (AssertionError badShot) { error.addSuppressed(badShot); }
                }
                throw error;
            }
            final MenuGlyphFrame[] frame = new MenuGlyphFrame[1];
            StringBuilder maskMismatch = new StringBuilder();
            int[] xy = new int[2];
            Throwable[] problem = new Throwable[1];
            inst.runOnMainSync(() -> {
                try {
                    require(ScreenProfile.isRoundUi(menu) == round, "wrong shape");
                    RecyclerView grid = menu.findViewById(R.id.menu_grid);
                    require(menu.getResources().getDisplayMetrics().densityDpi == (int) (physicalDpi * 1.8f),
                            "1.8x not applied: " + menu.getResources().getDisplayMetrics().densityDpi + "/" + physicalDpi);
                    int[][] masks = new int[3][];
                    int[][] templates = new int[3][];
                    // Use the identical themed widget/loading path, not Resources.getDrawable()
                    // compared to AppCompatImageView.setImageResource() at different densities.
                    ImageView reference = android.view.LayoutInflater.from(grid.getContext())
                            .inflate(R.layout.cell_menu_grid, grid, false).findViewById(R.id.menu_icon);
                    for (int i = 0; i < 3; i++) {
                        require(MenuActivity.menuIconRes(KEYS[i]) == GLYPHS[i], "wrong icon resource for " + KEYS[i]);
                        reference.setImageResource(GLYPHS[i]);
                        templates[i] = foregroundMask(reference.getDrawable());
                    }
                    for (int slot = 0; slot < columns; slot++) {
                        RecyclerView.ViewHolder holder = grid.findViewHolderForAdapterPosition(slot);
                        require(holder != null, "missing grid slot " + slot);
                        View cell = holder.itemView;
                        TextView title = cell.findViewById(R.id.menu_label);
                        ImageView image = cell.findViewById(R.id.menu_icon);
                        require(LABELS[order[slot]].contentEquals(title.getText()) && image.isShown(), "wrong menu cell " + slot);
                        masks[slot] = foregroundMask(image.getDrawable());
                        int delta = difference(templates[order[slot]], masks[slot]);
                        if (delta != 0) maskMismatch.append(" slot=").append(slot).append(" key=")
                                .append(KEYS[order[slot]]).append(" diff=").append(delta)
                                .append(" bound=").append(java.util.Arrays.hashCode(masks[slot]))
                                .append(" template=").append(java.util.Arrays.hashCode(templates[order[slot]]))
                                .append(" type=").append(image.getDrawable().getClass().getSimpleName());
                        if (slot == 1) {
                            frame[0] = new MenuGlyphFrame(image, templates, target, columns == 2);
                            Rect visible = new Rect();
                            require(cell.isClickable() && image.getLocalVisibleRect(visible)
                                    && visible.width() >= 6 && visible.height() >= 6, "unreachable icon");
                            image.getLocationOnScreen(xy);
                            xy[0] += visible.centerX(); xy[1] += visible.centerY();
                        }
                    }
                    if (columns == 3) distinct(masks, 20, "grid glyphs"); // names/IDs can differ while all three render as Play.
                    if (target == 1) checkWheelTint(menu);
                } catch (Throwable t) { problem[0] = t; }
            });
            if (problem[0] != null) {
                AssertionError error = new AssertionError(problem[0]);
                captureOwnedFailure(inst, ctx, error);
                throw error;
            }
            String stem = "menu-media-" + (round ? "round" : "square")
                    + (columns == 2 ? "-2col-" + KEYS[target] : "") + "-180";
            // Two consecutive real screen captures must contain this actual bound foreground.
            Bitmap proven;
            try { proven = frame[0].await(inst, stem); }
            catch (AssertionError failure) {
                captureOwnedFailure(inst, ctx, failure);
                throw failure;
            }
            try { if (columns == 2 || target == 1) save(inst, ctx, stem, proven); }
            finally { proven.recycle(); }
            // Save the actual composited frame first: preserve the numeric discrepancy and its
            // on-screen evidence even if the separate exact bound-resource contract fails.
            require(maskMismatch.length() == 0, "canonical bound glyph mismatch:" + maskMismatch + " " + stem);
            for (int i = 0; i < 3; i++) {
                monitors[i] = inst.addMonitor(TARGETS[i].getName(), new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null), true);
            }
            long down = SystemClock.uptimeMillis();
            pointer(inst, down, MotionEvent.ACTION_DOWN, xy);
            SystemClock.sleep(45);
            pointer(inst, down, MotionEvent.ACTION_UP, xy);
            inst.waitForIdleSync();
            for (int i = 0; i < 3; i++) require(monitors[i].getHits() == (i == target ? 1 : 0),
                    "tap on " + LABELS[target] + ": " + TARGETS[i].getSimpleName() + " hits=" + monitors[i].getHits());
        } finally {
            for (Instrumentation.ActivityMonitor monitor : monitors) if (monitor != null) inst.removeMonitor(monitor);
            inst.runOnMainSync(menu::finish);
            inst.waitForIdleSync();
        }
    }

    private static void pointer(Instrumentation inst, long down, int action, int[] xy) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, xy[0], xy[1], 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { inst.sendPointerSync(event); } finally { event.recycle(); }
    }

    private static int[] foregroundMask(Drawable icon) {
        require(icon != null && icon.getConstantState() != null, "missing drawable resource state");
        // Never resize the drawable mounted in a live ImageView or reuse its platform bitmap cache.
        icon = icon.getConstantState().newDrawable().mutate();
        // Render larger than the watch raster cache, then area-sample the same canonical
        // 20x20 mask. Reading single antialias boundary pixels from an already displayed
        // VectorDrawable can differ from a freshly loaded instance on API30.
        final int side = 20, samples = 12, size = side * samples;
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        int[] scan = new int[size * samples], mask = new int[side * side];
        int lit = 0;
        try {
            icon.setBounds(0, 0, size, size);
            icon.draw(new Canvas(b));
            for (int y = 0; y < side; y++) {
                b.getPixels(scan, 0, size, 0, y * samples, size, samples);
                for (int x = 0; x < side; x++) {
                    int sum = 0;
                    for (int sy = 0; sy < samples; sy++)
                        for (int sx = 0; sx < samples; sx++) sum += scan[sy * size + x * samples + sx] >>> 24;
                    mask[y * side + x] = sum >= 128 * samples * samples ? 1 : 0;
                    lit += mask[y * side + x];
                }
            }
        } finally { b.recycle(); }
        require(lit > 15 && lit < 330, "empty/opaque glyph: " + lit);
        return mask;
    }

    // Same physical wheel slot and no labels/badges; only the actual highlighted drawable changes.
    private static void checkWheelTint(Activity owner) {
        int[][] colored = new int[3][];
        int[][] normal = new int[3][];
        for (int i = 0; i < 3; i++) {
            WheelMenuView wheel = new WheelMenuView(owner);
            wheel.setShowLabels(false);
            wheel.setItems(Collections.singletonList(new WheelMenuView.WheelItem(KEYS[i], "",
                    MenuActivity.menuIconRes(KEYS[i]))));
            wheel.layout(0, 0, 160, 160);
            normal[i] = wheelPixels(wheel);
            wheel.setHighlightedKey(KEYS[i]);
            colored[i] = wheelPixels(wheel);
            require(difference(normal[i], colored[i]) >= 12, "Qookie focus tint invisible: " + KEYS[i]);
        }
        distinct(normal, 12, "Qookie normal"); distinct(colored, 12, "Qookie highlighted");
    }

    private static int[] wheelPixels(View v) {
        Bitmap b = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888);
        try {
            v.draw(new Canvas(b)); int[] pixels = new int[160 * 160];
            b.getPixels(pixels, 0, 160, 0, 0, 160, 160); return pixels;
        } finally { b.recycle(); }
    }

    private static void distinct(int[][] pixels, int min, String where) {
        for (int a = 0; a < 3; a++) for (int b = a + 1; b < 3; b++) {
            int n = difference(pixels[a], pixels[b]);
            require(n >= min, where + " slots " + a + "/" + b + " differ by only " + n + " pixels");
        }
    }

    private static int difference(int[] a, int[] b) {
        int n = 0; for (int i = 0; i < a.length; i++) if (a[i] != b[i]) n++; return n;
    }

    private static void captureOwnedFailure(Instrumentation inst, Context ctx, AssertionError error) {
        AccessibilityNodeInfo active = inst.getUiAutomation().getRootInActiveWindow();
        boolean ours = active != null && ctx.getPackageName().contentEquals(
                active.getPackageName() == null ? "" : active.getPackageName());
        if (active != null) active.recycle();
        if (ours) try { screenshot(inst, ctx, "menu-media-readiness-failure"); }
        catch (AssertionError badShot) { error.addSuppressed(badShot); }
    }

    private static void screenshot(Instrumentation inst, Context ctx, String name) {
        Bitmap b = inst.getUiAutomation().takeScreenshot();
        require(b != null, "actual menu screenshot unavailable");
        try { save(inst, ctx, name, b); } finally { b.recycle(); }
    }

    private static void save(Instrumentation inst, Context ctx, String name, Bitmap b) {
        try {
            // Old AVDs may have no writable external volume, and Android 11 FUSE may
            // reject adb run-as reads of Android/data. Use private test-owned files on
            // both, reserving base64 for legacy ADB's unreliable binary shell channel.
            boolean legacy = inst instanceof KitkatWatchUiDeviceTest;
            File dir = new File(ctx.getFilesDir(), "menu-glyphs");
            require(dir.isDirectory() || dir.mkdirs(), "screenshot directory");
            File file = new File(dir, name + (legacy ? ".png.b64" : ".png"));
            boolean attest = legacy && android.os.Build.VERSION.SDK_INT == 21 && !name.endsWith("-failure");
            java.security.MessageDigest digest = attest ? java.security.MessageDigest.getInstance("SHA-256") : null;
            try (FileOutputStream raw = new FileOutputStream(file);
                 OutputStream out = legacy ? new android.util.Base64OutputStream(raw, android.util.Base64.NO_WRAP) : raw) {
                // Hash the original PNG stream before Base64 encoding, without another bitmap or PNG copy.
                OutputStream png = attest ? new java.security.DigestOutputStream(out, digest) : out;
                require(b.compress(Bitmap.CompressFormat.PNG, 100, png), "screenshot write");
            }
            if (attest) {
                String hex = String.format(java.util.Locale.US, "%064x", new java.math.BigInteger(1, digest.digest()));
                android.os.Bundle receipt = new android.os.Bundle();
                receipt.putString("stream", "MENU_PNG " + name + ".png " + hex + "\n");
                inst.sendStatus(0, receipt);
            }
        } catch (IOException | java.security.NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
