package com.RobinNotBad.BiliClient.service;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Point;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import android.view.TextureView;
import android.view.SurfaceView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/** Test-only overlay for the existing platform Instrumentation runner on KitKat Dalvik. */
public final class LegacyIjkPlaybackTest extends Instrumentation {
    private static final String NS = "com.RobinNotBad.BiliClient.";
    private static final String LOCAL = NS + "activity.video.local.LocalListActivity";
    private static final String PLAYER = NS + "activity.player.PlayerActivity";
    private static final String AUDIO = NS + "activity.player.AudioPlayerActivity";
    private static final String CHOOSE = NS + "activity.settings.SettingPlayerChooseActivity";
    private static final int FRAME_POSITION = 1200;
    private static final String[] KEYS = {"player", "player_display", "player_codec", "player_background",
            "player_local_resume", "player_autolandscape", "ui_landscape", "dev_player_rotate_software"};
    private Bundle args;
    private Context context;
    private ClassLoader loader;
    private File evidence;
    private String mode;
    private long renderPosition = -1;

    @Override public void onCreate(Bundle arguments) {
        args = arguments;
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        int resultCode = Activity.RESULT_CANCELED;
        SharedPreferences opts = null;
        Map<String, ?> previous = null;
        try {
            check(Build.VERSION.SDK_INT == 19, "requires stock API19");
            mode = args.getString("abMode");
            if ("seed".equals(mode)) {
                context = getTargetContext();
                String digest = seedFixture(args.getString("abSha256"));
                result.putString("stream", "\nAB_RESULT seed PASS sha256=" + digest + "\n");
                resultCode = Activity.RESULT_OK;
                return;
            }
            check("audio".equals(mode) || "texture".equals(mode) || "surface".equals(mode)
                    || "route".equals(mode), "invalid mode");
            context = getTargetContext();
            loader = context.getClassLoader();
            evidence = new File(context.getFilesDir(), "ab19-evidence");
            check(evidence.isDirectory() || evidence.mkdirs(), "evidence storage unavailable");
            waitForIdleSync();
            opts = context.getSharedPreferences("default", Context.MODE_PRIVATE);
            previous = opts.getAll();
            SharedPreferences.Editor edit = opts.edit().putBoolean("player_display", !"surface".equals(mode))
                    .putBoolean("player_codec", false).putBoolean("player_background", false)
                    .putBoolean("player_local_resume", false).putBoolean("player_autolandscape", false)
                    .putBoolean("ui_landscape", false).putBoolean("dev_player_rotate_software", false);
            if ("route".equals(mode)) edit.remove("player"); else edit.putString("player", "terminalPlayer");
            check(edit.commit(), "could not set fixture preferences");
            if ("audio".equals(mode)) audio();
            else if ("route".equals(mode)) route();
            else renderer();
            result.putString("stream", "\nAB_RESULT " + mode + " PASS"
                    + (renderPosition >= 0 ? " actual=" + renderPosition : "") + "\n");
            resultCode = Activity.RESULT_OK;
        } catch (Throwable error) {
            android.util.Log.w("AB19Fixture", "Synthetic fixture observation failed", error);
            result.putString("stream", "\nAB_RESULT " + mode + " FAIL " + error + "\n");
        } finally {
            try {
                if (opts != null && previous != null) {
                    SharedPreferences.Editor restore = opts.edit();
                    for (String k : KEYS) {
                        Object value = previous.get(k);
                        if (value instanceof Boolean) restore.putBoolean(k, (Boolean) value);
                        else if (value instanceof String) restore.putString(k, (String) value);
                        else if (value == null) restore.remove(k);
                    }
                    restore.commit();
                }
            } finally { finish(resultCode, result); }
        }
    }

    private String seedFixture(String expected) throws Exception {
        check(expected != null && expected.matches("[0-9a-f]{64}"), "invalid fixture digest");
        check((NS + "re.test").equals(context.getPackageName()), "not the debug fixture target");
        long deadline = SystemClock.elapsedRealtime() + 12_000L;
        String state = Environment.getExternalStorageState();
        while (!Environment.MEDIA_MOUNTED.equals(state) && SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(250);
            state = Environment.getExternalStorageState();
        }
        check(Environment.MEDIA_MOUNTED.equals(state), "primary media not writable after mount wait: " + state);
        log("Synthetic fixture primary storage mounted");
        File root = Environment.getExternalStorageDirectory().getCanonicalFile();
        File parent = new File(root, "Android/media/" + context.getPackageName());
        check(parent.equals(parent.getCanonicalFile()), "unexpected cache directory alias");
        check(parent.isDirectory() || parent.mkdirs(), "cannot create app's cache parent");
        File leaf = new File(parent, "AB19-FIXTURE");
        check(leaf.mkdir(), "fixture already exists or app cannot write app's cache");
        File temporary = new File(leaf, "video.partial");
        File clip = new File(leaf, "video.mp4");
        try (InputStream input = getContext().getAssets().open("ab19-reference.mp4");
             FileOutputStream output = new FileOutputStream(temporary)) {
            byte[] buffer = new byte[8192];
            int length;
            int count = 0;
            while ((length = input.read(buffer)) != -1) {
                count += length;
                check(count <= 2 * 1024 * 1024, "fixture exceeds size budget");
                output.write(buffer, 0, length);
            }
            output.getFD().sync();
        }
        check(expected.equals(sha256(temporary)), "synthetic asset digest mismatch");
        check(!clip.exists() && temporary.renameTo(clip), "could not publish fresh fixture");
        String actual = sha256(clip);
        check(expected.equals(actual), "published fixture digest mismatch");
        return actual;
    }

    private static String sha256(File path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(path)) {
            byte[] buffer = new byte[8192];
            int length;
            while ((length = input.read(buffer)) != -1) digest.update(buffer, 0, length);
        }
        StringBuilder result = new StringBuilder(64);
        for (byte value : digest.digest()) {
            result.append(Character.forDigit((value & 255) >>> 4, 16));
            result.append(Character.forDigit(value & 15, 16));
        }
        return result.toString();
    }

    private Activity local() {
        Intent intent = new Intent().setClassName(context.getPackageName(), LOCAL)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return startActivitySync(intent);
    }

    // Fresh installs show this app-owned modal over the cache. Handle only
    // the exact first-party notice, using the same opt-out button a user sees.
    private void awaitCacheFocusAfterCrashNotice(Activity activity) throws Exception {
        SharedPreferences preferences = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        String title = activity.getString(id(activity, "string", "crash_notice_title"));
        String disable = activity.getString(id(activity, "string", "crash_notice_disable"));
        final boolean[] tapped = {false};
        waitFor(() -> {
            if (preferences.getBoolean("crash_report_notice_121", false)) {
                return preferences.contains("crash_report_enable")
                        && !preferences.getBoolean("crash_report_enable", true)
                        && ui(() -> activity.getWindow().getDecorView().hasWindowFocus());
            }
            if (tapped[0]) return false;
            Rect button = visibleNoticeButton(title, disable);
            if (button != null) {
                screenshot("crash-notice-before-opt-out");
                log("Opting out via the visible crash-report notice button");
                sendTap(button.exactCenterX(), button.exactCenterY());
                tapped[0] = true;
            }
            return false;
        }, 8000, "cache window did not gain focus after the verified crash-report opt-out");
        waitForIdleSync();
    }

    private Rect visibleNoticeButton(String title, String label) {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        if (root == null) return null;
        try {
            String target = context.getPackageName();
            if (root.getPackageName() == null || !target.contentEquals(root.getPackageName())) return null;
            int window = root.getWindowId();
            if (findExactNoticeNode(root, title, target, window, false) == null) return null;
            return findExactNoticeNode(root, label, target, window, true);
        } finally { root.recycle(); }
    }

    private Rect findExactNoticeNode(AccessibilityNodeInfo root, String text, String target,
                                     int window, boolean button) {
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(text);
        Rect match = null;
        try {
            for (AccessibilityNodeInfo node : nodes) {
                if (node.getWindowId() != window || node.getPackageName() == null
                        || !target.contentEquals(node.getPackageName()) || node.getText() == null
                        || !text.contentEquals(node.getText()) || !node.isVisibleToUser()) continue;
                if (button && (!node.isEnabled() || !node.isClickable())) continue;
                Rect bounds = new Rect();
                node.getBoundsInScreen(bounds);
                int min = button ? minimumTapSize() : 1;
                if (bounds.width() < min || bounds.height() < min) continue;
                if (match != null) return null;
                match = bounds;
            }
        } finally {
            for (AccessibilityNodeInfo node : nodes) node.recycle();
        }
        return match;
    }

    private Activity enter(Activity from, String label, String expected, String evidenceName) throws Exception {
        ActivityMonitor monitor = addMonitor(expected, null, false);
        try {
            awaitCacheFocusAfterCrashNotice(from);
            View entry = "AB19-FIXTURE".equals(label)
                    ? ui(() -> find(from.getWindow().getDecorView(), label))
                    : awaitEntry(from, label);
            tapCacheEntry(from, entry, label, evidenceName);
            Activity activity = monitor.waitForActivityWithTimeout(7000);
            check(activity != null, "did not reach " + expected);
            waitForIdleSync();
            return activity;
        } finally { removeMonitor(monitor); }
    }

    private void audio() throws Exception {
        Activity cache = local();
        Activity player = null;
        try {
            player = enter(cache, "听视频", AUDIO, "audio-cache-entry");
            final Activity active = player;
            Class<?> service = loader.loadClass(NS + "service.AudioPlayerService");
            Method playing = service.getMethod("isPlaying");
            Method clock = service.getMethod("getPositionMs");
            waitFor(() -> Boolean.TRUE.equals(playing.invoke(null)) && position(clock, null) >= 400,
                    10000, "cached audio queue did not start");
            awaitAudioControlFocus(active);
            screenshot("audio-controls");
            View toggle = ui(() -> active.findViewById(id(active, "btnPlay")));
            tap(toggle, "pause must be visible without scrolling");
            waitFor(() -> Boolean.FALSE.equals(playing.invoke(null)), 2500, "tap did not pause");
            long stopped = position(clock, null);
            SystemClock.sleep(1000);
            check(Math.abs(position(clock, null) - stopped) <= 180, "pause did not hold the audio clock");
            screenshot("audio-paused");
            tap(toggle, "resume must remain tappable");
            waitFor(() -> Boolean.TRUE.equals(playing.invoke(null)) && position(clock, null) > stopped + 300,
                    4000, "tap did not resume advancing audio");
            screenshot("audio-resumed");
        } finally {
            if (player != null) {
                try { loader.loadClass(NS + "service.AudioPlayerService").getMethod("stopService", Context.class)
                        .invoke(null, context); }
                finally { end(player); }
            }
            end(cache);
        }
    }

    private void awaitAudioControlFocus(Activity activity) throws Exception {
        final boolean[] acknowledged = {false};
        waitFor(() -> {
            Rect button = visibleNoticeButton("听歌快速加载已开启", "知道了");
            if (button != null) {
                if (!acknowledged[0]) {
                    log("Acknowledging the visible first-use audio cache information");
                    sendTap(button.exactCenterX(), button.exactCenterY());
                    acknowledged[0] = true;
                }
                return false;
            }
            return ui(() -> activity.getWindow().getDecorView().hasWindowFocus());
        }, 8000, "cached audio controls did not regain focus after the first-use information");
        waitForIdleSync();
    }

    private void route() throws Exception {
        Activity cache = local();
        Activity player = null;
        ActivityMonitor chooser = addMonitor(CHOOSE, null, false);
        try {
            try {
                player = enter(cache, "AB19-FIXTURE", PLAYER, "route-cache-entry");
            } catch (AssertionError error) {
                screenshot("route-failure");
                if (chooser.getHits() > 0) throw new AssertionError("cache opened player chooser with no preference set");
                throw error;
            }
            Activity active = player;
            waitFor(() -> nativePosition(active) >= 400, 12000, "cache fallback did not start");
            screenshot("route-player");
            check(!context.getSharedPreferences("default", Context.MODE_PRIVATE).contains("player"),
                    "cache fallback overwrote selected player preference");
        } finally {
            Activity chooserActivity = chooser.getLastActivity();
            removeMonitor(chooser);
            if (chooserActivity != null) end(chooserActivity);
            if (player != null) end(player);
            end(cache);
        }
    }

    private void renderer() throws Exception {
        Activity cache = local();
        Activity player = null;
        try {
            player = enter(cache, "AB19-FIXTURE", PLAYER, mode + "-cache-entry");
            final Activity active = player;
            waitFor(() -> nativePosition(active) >= 300, 12000, "local player clock did not advance");
            boolean texture = "texture".equals(mode);
            Object view = field(active, texture ? "textureView" : "surfaceView");
            check(texture ? view instanceof TextureView : view instanceof SurfaceView, "wrong actual renderer");
            ui(() -> { call(active, "seekToPosition", long.class, (long) FRAME_POSITION); return null; });
            // Both renderers request 1200 ms in the same magenta interval, and actual
            // paused clocks are logged. Do not compare mismatched clocks silently.
            waitFor(() -> Math.abs(nativePosition(active) - FRAME_POSITION) <= 200,
                    4500, "clock did not reach requested comparison position");
            ui(() -> { call(active, "playerPause", null, null); return null; });
            long paused = nativePosition(active);
            SystemClock.sleep(350);
            Bitmap frame = screenshot(mode + "-1200ms");
            try {
                check(Math.abs(paused - FRAME_POSITION) <= 250, "paused clock outside requested tolerance: " + paused);
                check(Math.abs(nativePosition(active) - paused) <= 180, "native clock did not stay paused");
                check(magenta(frame), "synthetic magenta frame not observed in compositor");
                renderPosition = paused;
                log("AB_RENDER " + mode + " requested=" + FRAME_POSITION + " actual=" + paused);
            } finally { frame.recycle(); }
        } finally {
            if (player != null) end(player);
            end(cache);
        }
    }

    private Bitmap screenshot(String name) throws Exception {
        Bitmap image = getUiAutomation().takeScreenshot();
        check(image != null, "compositor screenshot unavailable: " + name);
        try (FileOutputStream output = new FileOutputStream(new File(evidence, name + ".png"))) {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, output), "could not write PNG");
        }
        return image;
    }

    private static boolean magenta(Bitmap image) {
        int w = image.getWidth(), h = image.getHeight();
        int hit = 0, samples = 0;
        for (int y = h * 40 / 100; y < h * 60 / 100; y += 3) {
            for (int x = w * 35 / 100; x < w * 65 / 100; x += 3) {
                int p = image.getPixel(x, y);
                if (Color.red(p) > 165 && Color.green(p) < 90 && Color.blue(p) > 165) hit++;
                samples++;
            }
        }
        return samples > 0 && hit * 4 >= samples * 3;
    }

    private View awaitEntry(Activity activity, String name) throws Exception {
        final AtomicReference<View> found = new AtomicReference<>();
        waitFor(() -> { found.set(ui(() -> find(activity.getWindow().getDecorView(), name))); return found.get() != null; },
                8500, "cache card missing: " + name);
        return found.get();
    }

    private static View find(View view, String name) {
        if (view instanceof TextView && name.contentEquals(((TextView) view).getText()) && view.isShown()) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View candidate = find(group.getChildAt(i), name);
                if (candidate != null) return candidate;
            }
        }
        return null;
    }

    // A card's label can be smaller than the actual touch region. Scope this
    // to cache navigation; the player's pause/resume still uses its own bounds.
    private void tapCacheEntry(Activity activity, View view, String label, String evidenceName) throws Exception {
        Point hit = cacheEntryHit(activity, view, label);
        // The synthetic video sits below the cache shortcuts on a 240px
        // screen. Scroll the real list; do not assume that isShown means visible.
        if ("AB19-FIXTURE".equals(label)) {
            for (int attempt = 0; hit == null && attempt < 4; attempt++) {
                if (!swipeCacheList(activity)) break;
                SystemClock.sleep(350);
                waitForIdleSync();
                hit = cacheEntryHit(activity, ui(() -> find(activity.getWindow().getDecorView(), label)), label);
            }
        }
        screenshot(evidenceName);
        check(hit != null, "no visible enabled clickable cache row for exact label " + label);
        sendTap(hit.x, hit.y);
    }

    private boolean swipeCacheList(Activity activity) throws Exception {
        Rect visible = ui(() -> {
            View list = activity.findViewById(id(activity, "recyclerView"));
            return list != null && list.isShown() && list.isEnabled() && list.hasWindowFocus()
                    && list.canScrollVertically(1) ? visibleScreenRect(list) : new Rect();
        });
        if (visible.width() < minimumTapSize() || visible.height() < 3 * minimumTapSize()) return false;
        float x = visible.exactCenterX();
        float from = visible.top + visible.height() * 0.82f;
        float to = visible.top + visible.height() * 0.20f;
        long down = SystemClock.uptimeMillis();
        sendSwipeEvent(down, MotionEvent.ACTION_DOWN, x, from);
        for (int i = 1; i <= 8; i++) {
            SystemClock.sleep(30);
            sendSwipeEvent(down, MotionEvent.ACTION_MOVE, x, from + (to - from) * i / 8f);
        }
        sendSwipeEvent(down, MotionEvent.ACTION_UP, x, to);
        log("Scrolled real cache list to look for the synthetic video card");
        return true;
    }

    private void sendSwipeEvent(long down, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        try { sendPointerSync(event); }
        finally { event.recycle(); }
    }

    private Point cacheEntryHit(Activity activity, View view, String label) throws Exception {
        int min = minimumTapSize();
        return ui(() -> {
            View decor = activity.getWindow().getDecorView();
            if (!(view instanceof TextView) || view.getRootView() != decor || !view.isAttachedToWindow()
                    || !label.contentEquals(((TextView) view).getText()) || !view.isEnabled()) return null;
            Rect text = visibleScreenRect(view);
            if (text.isEmpty()) return null;
            View row = view;
            for (int depth = 0; depth <= 6 && row != null && row != decor; depth++) {
                if (!row.isEnabled() || row.getRootView() != decor
                        || row.getWindowToken() != view.getWindowToken()) return null;
                if (row.isClickable()) {
                    Rect bounds = visibleScreenRect(row);
                    if (!row.hasOnClickListeners() || bounds.width() < min || bounds.height() < min
                            || !bounds.contains(text.centerX(), text.centerY())) return null;
                    log("cache tap " + label + " text=" + text + " target=" + bounds);
                    return new Point(text.centerX(), text.centerY());
                }
                ViewParent parent = row.getParent();
                row = parent instanceof View ? (View) parent : null;
            }
            return null;
        });
    }

    private static Rect visibleScreenRect(View view) {
        Rect visible = new Rect();
        if (!view.isShown() || !view.getLocalVisibleRect(visible)) {
            visible.setEmpty();
            return visible;
        }
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        visible.offset(location[0], location[1]);
        return visible;
    }

    private int minimumTapSize() {
        return Math.round(20f * context.getResources().getDisplayMetrics().density);
    }

    private void tap(View view, String why) throws Exception {
        check(view != null, "missing " + why);
        Rect rect = ui(() -> visibleScreenRect(view));
        int min = minimumTapSize();
        check(rect.width() >= min && rect.height() >= min, "not tappable: " + why + " " + rect);
        sendTap(rect.exactCenterX(), rect.exactCenterY());
    }

    private void sendTap(float x, float y) {
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(now, now + 35, MotionEvent.ACTION_UP, x, y, 0);
        try { sendPointerSync(down); sendPointerSync(up); }
        finally { down.recycle(); up.recycle(); }
    }

    private static int id(Activity activity, String name) {
        return id(activity, "id", name);
    }
    private static int id(Activity activity, String type, String name) {
        return activity.getResources().getIdentifier(name, type, activity.getPackageName());
    }
    private long nativePosition(Activity player) throws Exception {
        return ui(() -> {
            Object backend = field(player, "ijkPlayer");
            if (backend == null) return 0L;
            return position(backend.getClass().getMethod("getCurrentPosition"), backend);
        });
    }
    private static long position(Method clock, Object target) throws Exception {
        return ((Number) clock.invoke(target)).longValue();
    }
    private static Object field(Activity activity, String name) throws Exception {
        Field f = activity.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(activity);
    }
    private static void call(Activity activity, String name, Class<?> argType, Object value) throws Exception {
        Method method = argType == null ? activity.getClass().getDeclaredMethod(name)
                : activity.getClass().getDeclaredMethod(name, argType);
        method.setAccessible(true);
        if (argType == null) method.invoke(activity); else method.invoke(activity, value);
    }
    private void end(Activity activity) { runOnMainSync(activity::finish); }

    private interface Condition { boolean get() throws Exception; }
    private interface Computation<T> { T get() throws Exception; }
    private static void waitFor(Condition condition, long timeout, String why) throws Exception {
        long deadline = SystemClock.elapsedRealtime() + timeout;
        do {
            if (condition.get()) return;
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError(why);
    }
    private <T> T ui(Computation<T> task) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> error = new AtomicReference<>();
        runOnMainSync(() -> {
            try { result.set(task.get()); } catch (Exception failure) { error.set(failure); }
        });
        if (error.get() != null) throw error.get();
        return result.get();
    }
    private static void check(boolean allowed, String why) {
        if (!allowed) throw new AssertionError(why);
    }
    private static void log(String line) { android.util.Log.i("AB19Fixture", line); }
}
