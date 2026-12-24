package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.util.Xml;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.image.BuiltinImagePickerActivity;
import com.RobinNotBad.BiliClient.activity.settings.WallpaperLibraryActivity;
import com.RobinNotBad.BiliClient.util.BackgroundManager;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.WallpaperLibrary;
import com.RobinNotBad.BiliClient.util.WallpaperRotation;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Opt-in host phases on an isolated device: add two generated images via the app's
 * ActivityResult callback, then verify the app renders the correct wallpaper after real restarts.
 * An ActivityMonitor supplies the internal picker result; this does not claim to test the picker UI
 * or cross-UID permission transfer. Reading the resulting content:// URI uses the real provider.
 */
@RunWith(AndroidJUnit4.class)
public class WallpaperPickerRoundTripDeviceTest {
    private static final long TIMEOUT_MS = 15000;

    @Test
    public void prepareViaActivityResult() throws Exception {
        requireOptIn();
        Instrumentation instr = InstrumentationRegistry.getInstrumentation();
        Context context = instr.getTargetContext();
        assertEquals("Run only with fresh test app data", 0, WallpaperLibrary.availableMask(context));
        assertEquals("Run only with fresh test app data", WallpaperRotation.ORIGINAL,
                WallpaperLibrary.getMode());
        assertTrue("Must not overwrite existing wallpaper", !BackgroundManager.backgroundFile(context).exists());

        try (ActivityScenario<WallpaperLibraryActivity> scenario = ActivityScenario.launch(
                new Intent(context, WallpaperLibraryActivity.class))) {
            assertEquals(0, WallpaperLibrary.getActiveSlot());
            sendResult(instr, scenario, Activity.RESULT_CANCELED, null);
            assertEquals("Cancel created an entry", 0, WallpaperLibrary.availableMask(context));
            addGenerated(instr, scenario, context, Color.RED, 1);
            addGenerated(instr, scenario, context, Color.BLUE, 2);

            clickRow(scenario, context.getString(R.string.wallpaper_library_rotate), 2);
            await(() -> WallpaperLibrary.getMode() == WallpaperRotation.ROTATE);
            assertEquals("Choosing rotation should not change this process", 0, WallpaperLibrary.getActiveSlot());
        }
        // The UI completed and ActivityScenario closed normally. Verify the real
        // asynchronous preference write while this instrumentation is still alive,
        // before the host force-stops this process for the next cold launch.
        awaitPersistedRotation(context, null);
    }

    @Test
    public void verifyColdLaunchWallpaper() {
        requireOptIn();
        String arg = InstrumentationRegistry.getArguments().getString("wallpaperExpectedSlot");
        assertNotNull("Host must pass the expected slot after force-stop", arg);
        int expected = Integer.parseInt(arg);
        assertTrue(expected == 1 || expected == 2);
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals(WallpaperRotation.ROTATE, WallpaperLibrary.getMode());
        assertEquals("Wrong slot when Application initialized", expected, WallpaperLibrary.getActiveSlot());

        try (ActivityScenario<WallpaperLibraryActivity> scenario = ActivityScenario.launch(
                new Intent(context, WallpaperLibraryActivity.class))) {
            await(() -> {
                AtomicBoolean rightPixel = new AtomicBoolean();
                scenario.onActivity(activity -> {
                    ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
                    if (!BackgroundManager.isInstalledOn(decor)) return;
                    ImageView image = (ImageView) decor.getChildAt(0);
                    if (!(image.getDrawable() instanceof BitmapDrawable)) return;
                    Bitmap bitmap = ((BitmapDrawable) image.getDrawable()).getBitmap();
                    rightPixel.set(matchesFixture(bitmap, expected == 1 ? Color.RED : Color.BLUE));
                });
                return rightPixel.get();
            });
        }
        assertEquals("Navigation within the process changed selection", expected, WallpaperLibrary.getActiveSlot());
        awaitPersistedRotation(context, expected);
    }

    private static void requireOptIn() {
        assumeTrue("Run through the dedicated wallpaper fixture script",
                "1".equals(InstrumentationRegistry.getArguments().getString("wallpaperFixture")));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue("Dedicated disposable debug emulator only",
                "com.RobinNotBad.BiliClient.re.test".equals(context.getPackageName())
                        && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE)));
        assertTrue("Signed-out synthetic fixture only",
                SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0L) == 0L
                        && SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, "").isEmpty());
    }

    // A SharedPreferences.getInt() read alone can see the in-memory value before
    // apply() reaches disk. Observe only the two rotation integers in the actual
    // app-private file; never write preferences, dump its contents, or fake a slot.
    private static void awaitPersistedRotation(Context context, Integer expectedLast) {
        File xml = new File(context.getApplicationInfo().dataDir, "shared_prefs/default.xml");
        File backup = new File(xml.getPath() + ".bak");
        long started = SystemClock.uptimeMillis();
        do {
            if (rotationIsPersisted(xml, backup, expectedLast)) {
                android.os.Bundle report = new android.os.Bundle();
                report.putString("stream", "\nWALLPAPER_DISK_WITNESS mode=6 last="
                        + (expectedLast == null ? "not-required-in-prepare" : expectedLast)
                        + " elapsedMs=" + (SystemClock.uptimeMillis()-started) + "\n");
                InstrumentationRegistry.getInstrumentation().sendStatus(2, report);
                return;
            }
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis()-started < TIMEOUT_MS);
        throw new AssertionError("Actual rotation preferences did not persist before next cold launch (mode=6, last="
                + (expectedLast == null ? "not-required-in-prepare" : expectedLast) + ")");
    }

    private static boolean rotationIsPersisted(File xml, File backup, Integer expectedLast) {
        // SharedPreferencesImpl uses a backup during writes; don't accept a partially
        // published file, and require full XML parsing rather than a text substring.
        if (backup.exists() || !xml.isFile() || xml.length() > 1024 * 1024) return false;
        Integer mode = null, last = null;
        boolean map = false;
        try (FileInputStream input = new FileInputStream(xml)) {
            XmlPullParser parser = Xml.newPullParser();
            parser.setInput(input, "UTF-8");
            for (int event = parser.getEventType(); event != XmlPullParser.END_DOCUMENT; event = parser.next()) {
                if (event != XmlPullParser.START_TAG) continue;
                if (parser.getDepth() == 1) {
                    if (map || !"map".equals(parser.getName())) return false;
                    map = true;
                }
                String key = parser.getAttributeValue(null, "name");
                if (!"wallpaper_library_mode".equals(key) && !"wallpaper_library_last".equals(key)) continue;
                if (parser.getDepth() != 2 || !"int".equals(parser.getName())) return false;
                int value = Integer.parseInt(parser.getAttributeValue(null, "value"));
                if ("wallpaper_library_mode".equals(key)) {
                    if (mode != null) return false;
                    mode = value;
                } else {
                    if (last != null) return false;
                    last = value;
                }
            }
        } catch (IOException | XmlPullParserException | NumberFormatException incompleteWrite) {
            return false;
        }
        return map && !backup.exists() && Integer.valueOf(WallpaperRotation.ROTATE).equals(mode)
                && (expectedLast == null || expectedLast.equals(last));
    }

    private static void addGenerated(Instrumentation instr, ActivityScenario<WallpaperLibraryActivity> scenario,
                                     Context context, int color, int slot) throws Exception {
        File parent = new File(context.getCacheDir(), "terminal");
        assertTrue(parent.isDirectory() || parent.mkdirs());
        File file = File.createTempFile("wallpaper-fixture-", ".png", parent);
        Bitmap bitmap = Bitmap.createBitmap(80, 96, Bitmap.Config.ARGB_8888);
        try {
            bitmap.eraseColor(color);
            try (FileOutputStream output = new FileOutputStream(file)) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
            }
            Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".FileProvider", file);
            Intent data = new Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            sendResult(instr, scenario, Activity.RESULT_OK, data);
            File directory = new File(context.getFilesDir(), "wallpaper-library");
            File asset = new File(directory, "image-" + slot + ".jpg");
            await(() -> asset.isFile() && !new File(directory, "pending-source").exists()
                    && !new File(directory, "pending-jpeg").exists());
            Bitmap persisted = BitmapFactory.decodeFile(asset.getAbsolutePath());
            assertNotNull("App published a file that does not decode", persisted);
            try {
                assertTrue("The picker result was not the intended image", matchesFixture(persisted, color));
            } finally {
                persisted.recycle();
            }
        } finally {
            bitmap.recycle();
            file.delete();
        }
    }

    private static void sendResult(Instrumentation instr, ActivityScenario<WallpaperLibraryActivity> scenario,
                                   int resultCode, Intent data) throws Exception {
        Instrumentation.ActivityMonitor monitor =
                instr.addMonitor(BuiltinImagePickerActivity.class.getName(),
                        new Instrumentation.ActivityResult(resultCode, data), true);
        try {
            clickRow(scenario, instr.getTargetContext().getString(R.string.wallpaper_library_add), -1);
            await(() -> monitor.getHits() == 1);
            instr.waitForIdleSync();
        } finally {
            instr.removeMonitor(monitor);
        }
    }

    private static void clickRow(ActivityScenario<WallpaperLibraryActivity> scenario, String label, int position) {
        scenario.onActivity(activity -> {
            RecyclerView list = activity.findViewById(R.id.recyclerView);
            list.scrollToPosition(position < 0 ? list.getAdapter().getItemCount() - 1 : position);
        });
        await(() -> {
            AtomicBoolean clicked = new AtomicBoolean();
            scenario.onActivity(activity -> {
                RecyclerView list = activity.findViewById(R.id.recyclerView);
                for (int index = 0; index < list.getChildCount(); index++) {
                    TextView row = (TextView) list.getChildAt(index);
                    if (label.contentEquals(row.getText()) && row.isEnabled()) {
                        clicked.set(row.performClick());
                        return;
                    }
                }
            });
            return clicked.get();
        });
    }

    private static boolean matchesFixture(Bitmap image, int expected) {
        int pixel = image.getPixel(image.getWidth() / 2, image.getHeight() / 2);
        return Math.abs(Color.red(pixel) - Color.red(expected))
                + Math.abs(Color.blue(pixel) - Color.blue(expected))
                + Math.abs(Color.green(pixel) - Color.green(expected)) < 45;
    }

    private interface Check { boolean ready(); }

    private static void await(Check check) {
        long timeout = SystemClock.elapsedRealtime() + TIMEOUT_MS;
        do {
            if (check.ready()) return;
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < timeout);
        throw new AssertionError("Timed out waiting for wallpaper picker / render state");
    }
}
