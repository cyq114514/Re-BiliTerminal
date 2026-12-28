package com.RobinNotBad.BiliClient.ui;

import android.app.Instrumentation;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/** API19 hosted, signed-out instrumentation only. Never capture or re-render a frame. */
final class LegacyQookieTransferFixture {
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int[] SIZES = {32767, 32768, 32769, 65535, 65536, 65537};
    private static final String[] SUFFIXES = {"hud-135", "hud-148", "hud-150",
            "wheel-102-off", "wheel-102-on", "wheel-113-off", "wheel-113-on", "wheel-113-rotated-on",
            "fan-102-off", "fan-102-on", "fan-113-off", "fan-113-on", "fan-113-rotated-on"};

    private LegacyQookieTransferFixture() {}

    private static Context isolated(Instrumentation runner) {
        Context context = runner.getTargetContext();
        if (Build.VERSION.SDK_INT != 19 || !BuildConfig.DEBUG
                || !"com.RobinNotBad.BiliClient.re.test".equals(context.getPackageName())
                || !(Build.PRODUCT.contains("sdk") || Build.FINGERPRINT.contains("generic"))
                || context.getSharedPreferences("default", Context.MODE_PRIVATE)
                        .getLong(SharedPreferencesUtil.mid, 0L) != 0L)
            throw new AssertionError("not a signed-out API19 debug emulator fixture");
        return context;
    }

    private static File directory(Instrumentation runner, String name, boolean fresh) throws Exception {
        Context context = isolated(runner);
        return LegacyQookieSources.directory(new File(context.getApplicationInfo().dataDir),
                context.getFilesDir(), name, fresh);
    }

    // The API 19 runner and UI thread share one fixed directory per instrumentation.
    private static volatile File renderRoot;

    static void beginRender(Instrumentation runner) throws Exception {
        renderRoot = directory(runner, "qookie-geometry", true);
    }

    static File renderTarget(File files, String filename, boolean fresh) throws Exception {
        return LegacyQookieSources.renderTarget(renderRoot, files, filename, fresh);
    }

    static void preflight(Instrumentation runner) throws Exception {
        File directory = directory(runner, "qookie-transfer-fixture", true);
        byte[] buffer = new byte[4096];
        for (int size : SIZES) {
            String name = "bytes-" + size + ".bin";
            File output = LegacyQookieSources.regular(directory, name, true);
            try (FileOutputStream stream = new FileOutputStream(output)) {
                for (int offset = 0; offset < size;) {
                    int count = Math.min(buffer.length, size - offset);
                    for (int i = 0; i < count; i++) buffer[i] = (byte) ((offset + i) * 131 + 17);
                    stream.write(buffer, 0, count);
                    offset += count;
                }
            }
            if (output.length() != size) throw new AssertionError("preflight source length");
            emit(runner, directory, name, name);
        }
    }

    private static List<String> shotNames() {
        List<String> names = new ArrayList<>();
        for (int width : new int[]{240, 320}) {
            for (int dpi : new int[]{160, 288}) {
                for (String suffix : SUFFIXES) names.add("qookie-" + width + "x240-" + dpi + "-" + suffix + ".png");
            }
        }
        for (int radius : new int[]{135, 148, 150}) {
            String base = "qookie-window-240x240-288-hud-" + radius;
            names.add(base + ".png");
            for (int percent : new int[]{0, 25, 75, 100}) names.add(base + "-seek-" + percent + ".png");
        }
        for (String style : new String[]{"wheel", "fan"})
            names.add("qookie-240x240-288-" + style + "-113-default-10-on.png");
        if (names.size() != 69) throw new AssertionError("Qookie source inventory");
        return names;
    }

    /** Independent binding to final private encoded bytes, after the existing renderer succeeds. */
    static void emitSources(Instrumentation runner) throws Exception {
        File directory = directory(runner, "qookie-geometry", false);
        if (!directory.equals(renderRoot)) throw new AssertionError("render directory changed");
        for (String name : shotNames()) emit(runner, directory, name, name + ".b64");
    }

    /** Second instrumentation: read only the closed originals, never launch a renderer. */
    static String serve(Instrumentation runner, Bundle args) throws Exception {
        isolated(runner);
        String mode = args.getString("qookieMode");
        List<String> filenames = new ArrayList<>();
        final File directory;
        if ("preflight".equals(mode)) {
            directory = directory(runner, "qookie-transfer-fixture", false);
            for (int size : SIZES) filenames.add("bytes-" + size + ".bin");
        } else if ("capture".equals(mode)) {
            directory = directory(runner, "qookie-geometry", false);
            for (String name : shotNames()) filenames.add(name + ".b64");
        } else {
            throw new AssertionError("unexpected Qookie socket fixture");
        }
        try {
            LegacyQookieSocketSession.serve(runner, args, mode, directory, filenames);
        } finally {
            args.remove("qookieToken");
        }
        return mode;
    }

    private static void emit(Instrumentation runner, File directory, String name, String filename) throws Exception {
        byte[] buffer = new byte[8192];
        final char[] hex = "0123456789abcdef".toCharArray();
        File file = LegacyQookieSources.regular(directory, filename, false);
        long expected = file.length(), count = 0;
        if (!file.isFile() || expected <= 0 || expected > MAX_BYTES)
            throw new AssertionError("invalid final Qookie source file");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream stream = new FileInputStream(file)) {
            LegacyQookieSources.regular(directory, filename, false);
            int n;
            while ((n = stream.read(buffer)) != -1) {
                count += n;
                if (count > expected) throw new AssertionError("Qookie source grew");
                digest.update(buffer, 0, n);
            }
        }
        LegacyQookieSources.regular(directory, filename, false);
        if (count != expected || file.length() != expected)
            throw new AssertionError("Qookie source changed");
        StringBuilder hash = new StringBuilder(64);
        for (byte b : digest.digest()) {
            hash.append(hex[(b & 255) >>> 4]).append(hex[b & 15]);
        }
        Bundle receipt = new Bundle();
        receipt.putString("stream", "LEGACY_QOOKIE_SOURCE " + name + " length=" + count + " sha=" + hash);
        runner.sendStatus(0, receipt);
    }
}
