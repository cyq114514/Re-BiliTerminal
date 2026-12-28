package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.util.Xml;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.DownloadStorageSettingsActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingMainActivity;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SettingsBackupUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.security.MessageDigest;

/**
 * Actual Settings UI + actual singleton Glide factory across a host force-stop.
 * Runs only on the signed-out disposable legacy debug emulator. Never builds or
 * clears the disk cache, writes media, or inspects any user cache file.
 */
final class LegacyImageCacheBudgetAcceptance {
    private static final String KEY = "cache_image_limit_index";
    private static final String ENTRY = "下载与存储";
    private static final String NAME = "图片缓存上限";
    private static final String SIXTEEN = "16MB";
    private static final String DEFAULT = "64MB（默认）";
    private static final long MIB = 1024L * 1024L;
    private final Instrumentation runner;
    private final Context target;

    LegacyImageCacheBudgetAcceptance(Instrumentation runner) {
        this.runner = runner;
        target = runner.getTargetContext();
    }

    void run(Bundle args) throws Exception {
        runner.waitForIdleSync();
        check("com.RobinNotBad.BiliClient.re.test".equals(target.getPackageName())
                && ("goldfish".equals(Build.HARDWARE) || "ranchu".equals(Build.HARDWARE)),
                "disposable debug emulator required");
        String suite = args.getString("suite");
        check(suite != null && suite.matches("image-budget-(set|cold)-(square|round)"), "unexpected suite");
        boolean cold = suite.contains("-cold-");
        boolean round = suite.endsWith("-round");
        int scale = Integer.parseInt(args.getString("scale"));
        check(scale == (round ? 180 : 100), "unexpected scale");
        String shape = round ? "round" : "square";
        String stem = "image-budget-" + shape + "-" + scale;
        SharedPreferences prefs = target.getSharedPreferences("default", Context.MODE_PRIVATE);
        check(prefs == SharedPreferencesUtil.getSharedPreferences() && prefs.getLong("mid", 0L) == 0,
                "actual signed-out preference owner required");
        check(cold ? prefs.contains(KEY) && prefs.getInt(KEY, -1) == 1 : !prefs.contains(KEY),
                "unexpected persisted fixture value before real actions");
        awaitDisk(prefs, cold ? 1 : null);

        boolean oldForce = BiliTerminal.DPI_FORCE_CHANGE;
        // Save and restore only the test layout keys; stage set deliberately retains
        // the UI-written budget until stage cold. The fixture starts with no budget key.
        Object oldDpi = prefs.getAll().get("dpi");
        Object oldRound = prefs.getAll().get(ScreenProfile.KEY_ROUND_ENABLED);
        Object oldMode = prefs.getAll().get(ScreenProfile.KEY_MODE);
        Object oldLandscape = prefs.getAll().get("ui_landscape");
        Object oldAudio = prefs.getAll().get("cache_audio_limit_index");
        Activity child = null;
        String first = null, second = null;
        int width = 0, height = 0, dpi = 0;
        boolean completed = false;
        Throwable primary = null;
        try (PlayerMoreSortTouch.Pages pages = new PlayerMoreSortTouch.Pages(runner)) {
            runner.runOnMainSync(new Runnable() {
                @Override public void run() {
                    check(prefs.edit().putFloat("dpi", scale / 100f)
                            .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, round)
                            .putString(ScreenProfile.KEY_MODE, round ? ScreenProfile.MODE_NAME_ROUND : ScreenProfile.MODE_NAME_SQUARE)
                            .putBoolean("ui_landscape", false).commit(), "layout fixture save");
                    BiliTerminal.DPI_FORCE_CHANGE = true;
                }
            });

            // Glide.get returns the actual application singleton. Reading its
            // configured factory is non-destructive and does not call build().
            Object factoryBefore = actualFactory();
            verifyFactory(factoryBefore, cold ? 16 : 64);
            Activity parent = runner.startActivitySync(new Intent(target, SettingMainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            check(pages.await(runner, SettingMainActivity.class, null) == parent, "actual settings parent missing");
            int entries = pages.createdCount(DownloadStorageSettingsActivity.class);
            PlayerMoreSortTouch.tapLabel(runner, parent, ENTRY, null, null);
            child = pages.await(runner, DownloadStorageSettingsActivity.class, null);
            check(pages.createdCount(DownloadStorageSettingsActivity.class) == entries + 1, "actual settings entry did not open exactly once");
            DisplayMetrics physical = new DisplayMetrics();
            child.getWindowManager().getDefaultDisplay().getRealMetrics(physical);
            width = physical.widthPixels;
            height = physical.heightPixels;
            dpi = child.getResources().getDisplayMetrics().densityDpi;
            check(physical.densityDpi == 160 && dpi == scale * 160 / 100, "wrong physical or applied density");
            check(Build.VERSION.SDK_INT != 19 || width == 240 && height == 240, "API19 must be physical 240x240");
            check(ScreenProfile.current(child).roundUi == round, "wrong logical screen shape");

            SettingsAcceptance choice = new SettingsAcceptance(runner);
            choice.setChoiceTouchDensity(child.getResources().getDisplayMetrics().density);
            first = openBudget(child, stem, cold ? "reopened" : "before");
            checkCurrent(child, cold ? SIXTEEN : DEFAULT);
            if (cold) {
                // This is the new process and actual factory must be 16 before any
                // preference manipulation. Close dialog via physical Back.
                choice.awaitVisibleChoice(SIXTEEN, child);
                runner.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
                check(pages.await(runner, DownloadStorageSettingsActivity.class, null) == child, "cancel lost page");
                checkCurrent(child, SIXTEEN);
                awaitDisk(prefs, 1);
                verifyFactory(actualFactory(), 16);
                // Exercise the very same startup type-repair implementation with
                // an older explicit integer encoded as a string, after real cold proof.
                check(prefs.edit().putString(KEY, "2").commit(), "synthetic legacy value");
                SettingsBackupUtil.repairTypes(prefs);
                awaitDisk(prefs, 2);
                verifyFactory(actualFactory(), 16);
            } else {
                choice.tapVisibleChoice(SIXTEEN, child);
                check(pages.await(runner, DownloadStorageSettingsActivity.class, null) == child, "selection lost page");
                awaitDisk(prefs, 1);
                checkCurrent(child, SIXTEEN);
                second = openBudget(child, stem, "selected");
                // The choices persist on click; verify 32MB is reachable but leave
                // without picking it. Merely showing the dialog cannot save 32MB.
                choice.awaitVisibleChoice("32MB", child);
                runner.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
                check(pages.await(runner, DownloadStorageSettingsActivity.class, null) == child, "cancel lost page");
                checkCurrent(child, SIXTEEN);
                awaitDisk(prefs, 1);
                check(factoryBefore == actualFactory(), "live Glide was reinitialized");
                verifyFactory(factoryBefore, 64);
            }
            check(java.util.Objects.equals(oldAudio, prefs.getAll().get("cache_audio_limit_index")),
                    "unrelated audio preference changed");
            runner.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            check(pages.await(runner, SettingMainActivity.class, null) == parent, "physical Back did not return to actual parent");
            completed = true;
        } catch (Exception | Error failure) {
            completed = false;
            primary = failure;
            throw failure;
        } finally {
            // Restore fixture-owned preferences, not the rest of the emulator state.
            // Even on failure no additional budget persists into a later unrelated suite.
            final Activity ownedChild = child;
            final boolean keepBudget = completed && !cold;
            try {
                runner.runOnMainSync(new Runnable() {
                    @Override public void run() {
                        if (ownedChild != null && !ownedChild.isDestroyed() && !ownedChild.isFinishing()) ownedChild.finish();
                        SharedPreferences.Editor ed = prefs.edit();
                        restore(ed, "dpi", oldDpi);
                        restore(ed, ScreenProfile.KEY_ROUND_ENABLED, oldRound);
                        restore(ed, ScreenProfile.KEY_MODE, oldMode);
                        restore(ed, "ui_landscape", oldLandscape);
                        if (!keepBudget) ed.remove(KEY);
                        check(ed.commit(), "restore fixture keys");
                        BiliTerminal.DPI_FORCE_CHANGE = oldForce;
                    }
                });
            } catch (RuntimeException | Error cleanupFailure) {
                if (primary == null) throw cleanupFailure;
                primary.addSuppressed(cleanupFailure);
            }
        }
        awaitDisk(prefs, cold ? null : 1);
        check(java.util.Objects.equals(oldDpi,prefs.getAll().get("dpi"))
                && java.util.Objects.equals(oldRound,prefs.getAll().get(ScreenProfile.KEY_ROUND_ENABLED))
                && java.util.Objects.equals(oldMode,prefs.getAll().get(ScreenProfile.KEY_MODE))
                && java.util.Objects.equals(oldLandscape,prefs.getAll().get("ui_landscape")),
                "layout fixture restoration failed");
        String prefix = "IMAGE_BUDGET " + (cold ? "cold" : "set") + " api=" + Build.VERSION.SDK_INT
                + " shape=" + shape + " scale=" + scale + " dpi=" + dpi + " pid=" + Process.myPid()
                + " px=" + width + "x" + height;
        String witness = cold ? " entry=true stored=1 factory=16 back=true migration=2 restored=true reopened=" + first
                : " entry=true default=64 stored=1 canceled=true oldFactory=64 back=true before=" + first + " selected=" + second;
        Bundle out = new Bundle();
        out.putString("stream", "\n" + prefix + witness + "\n");
        runner.sendStatus(0, out);
    }

    private String openBudget(Activity child, final String stem, final String stage) throws Exception {
        final String[] digest = new String[1];
        PlayerMoreSortTouch.tapLabel(runner, child, NAME, new PlayerMoreSortTouch.Capture() {
            @Override public void save(Activity activity, String name, Bitmap actualFrame) throws Exception {
                if (stage.equals(name)) digest[0] = saveFrame(stem + "-" + stage + ".png", actualFrame);
            }
        }, stage);
        check(digest[0] != null, "missing original focused setting frame");
        return digest[0];
    }

    private void checkCurrent(final Activity screen, final String expected) throws Exception {
        PlayerMoreSortTouch.await(new PlayerMoreSortTouch.Check() {
            @Override public boolean test() {
                final boolean[] ok = {false};
                runner.runOnMainSync(new Runnable() {
                    @Override public void run() {
                        View title = findTitle(screen.findViewById(android.R.id.content));
                        for (View cursor = title; cursor != null;) {
                            View desc = cursor.findViewById(R.id.setting_open_desc);
                            if (desc instanceof TextView) {
                                ok[0] = ((TextView) desc).getText().toString().startsWith("当前：" + expected + "\n");
                                return;
                            }
                            ViewParent parent = cursor.getParent();
                            cursor = parent instanceof View ? (View) parent : null;
                        }
                    }
                });
                return ok[0];
            }
        }, 7000, "actual attached setting row did not show " + expected);
    }

    private static View findTitle(View root) {
        if (root instanceof TextView && root.getId() == R.id.setting_open_name
                && NAME.contentEquals(((TextView) root).getText())) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findTitle(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private Object actualFactory() throws Exception {
        return field(field(field(Glide.get(target), "engine"), "diskCacheProvider"), "factory");
    }

    private static void verifyFactory(Object factory, int mb) throws Exception {
        check(factory instanceof InternalCacheDiskCacheFactory
                && Long.valueOf(mb * MIB).equals(field(factory, "diskCacheSize")),
                "actual Glide fixed factory limit differs from expected " + mb);
    }

    private static Object field(Object object, String name) throws Exception {
        for (Class<?> type = object.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field f = type.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(object);
            } catch (NoSuchFieldException notHere) {
                // Private app/dependency fields are inspected only by this test.
            }
        }
        throw new NoSuchFieldException(name);
    }

    private void awaitDisk(SharedPreferences prefs, Integer expected) throws Exception {
        File file = new File(target.getApplicationInfo().dataDir, "shared_prefs/default.xml");
        long end = SystemClock.uptimeMillis() + 6000;
        do {
            try (FileInputStream stream = new FileInputStream(file)) {
                XmlPullParser xml = Xml.newPullParser();
                xml.setInput(stream, null);
                Integer found = null;
                int occurrences = 0;
                for (int event = xml.getEventType(); event != XmlPullParser.END_DOCUMENT; event = xml.next()) {
                    if (event != XmlPullParser.START_TAG || !KEY.equals(xml.getAttributeValue(null, "name"))) continue;
                    occurrences++;
                    if ("int".equals(xml.getName())) found = Integer.valueOf(xml.getAttributeValue(null, "value"));
                }
                // During a genuine old-string type repair the previous XML can still be present.
                if (expected == null ? occurrences == 0 && !prefs.contains(KEY)
                        : occurrences == 1 && expected.equals(found) && prefs.getInt(KEY, -1) == expected) return;
            } catch (java.io.IOException | org.xmlpull.v1.XmlPullParserException unavailable) {
                // Atomic preference writes may briefly replace the file.
            }
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError("owned budget key did not reach expected disk value");
    }

    private String saveFrame(String name, Bitmap frame) throws Exception {
        check(frame != null && frame.getWidth() > 0 && frame.getHeight() > 0, "missing compositor image");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        check(frame.compress(Bitmap.CompressFormat.PNG, 100, bytes), "cannot encode compositor image");
        byte[] png = bytes.toByteArray();
        File folder = new File(target.getFilesDir(), "image-budget");
        check(folder.isDirectory() || folder.mkdir(), "cannot create private fixture frame folder");
        try (FileOutputStream out = new FileOutputStream(new File(folder, name + ".b64"))) {
            out.write(Base64.encode(png, Base64.NO_WRAP));
        }
        StringBuilder sha = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(png)) {
            sha.append(Character.forDigit((b >>> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        }
        return sha.toString();
    }

    private static void restore(SharedPreferences.Editor editor, String key, Object value) {
        if (value == null) editor.remove(key);
        else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
        else if (value instanceof String) editor.putString(key, (String) value);
        else if (value instanceof Float) editor.putFloat(key, (Float) value);
        else if (value instanceof Integer) editor.putInt(key, (Integer) value);
        else if (value instanceof Long) editor.putLong(key, (Long) value);
        else throw new AssertionError("unexpected layout value type");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
