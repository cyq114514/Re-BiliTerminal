package com.RobinNotBad.BiliClient.classic.diag;

import android.app.ActivityManager;
import android.content.Context;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;

import com.RobinNotBad.BiliClient.BuildConfig;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Public device capabilities only. No Android ID, serial, network address, account or file names. */
final class ClassicDevice {
    private ClassicDevice() {}

    static Map<String,Object> base() {
        Map<String,Object> d = new LinkedHashMap<>();
        d.put("sdk", Build.VERSION.SDK_INT);
        d.put("android", label(Build.VERSION.RELEASE));
        d.put("model", label(Build.MODEL));
        d.put("abi", label(Build.CPU_ABI));
        d.put("version", BuildConfig.VERSION_NAME);
        d.put("version_code", BuildConfig.VERSION_CODE);
        d.put("build", BuildConfig.BUILD_TYPE);
        return d;
    }

    static Map<String,Object> withMemory(Context app, Map<String,Object> d) {
        Map<String,Object> m = new LinkedHashMap<>(d);
        Runtime r = Runtime.getRuntime();
        m.put("heap_max_bytes", r.maxMemory());
        m.put("heap_used_bytes", r.totalMemory()-r.freeMemory());
        try {
            ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            if (am != null) {
                am.getMemoryInfo(mi);
                m.put("memory_available_bytes", mi.availMem);
                m.put("memory_total_bytes", mi.totalMem);
                m.put("low_memory", mi.lowMemory);
            }
        } catch (RuntimeException ignored) { m.put("memory_probe", "unavailable"); }
        return m;
    }

    private static String label(String value) {
        if (value == null || value.length() > 96) return "unknown";
        return value.replaceAll("[^a-zA-Z0-9_ .()/-]", "_");
    }

    @SuppressWarnings("deprecation")
    static Map<String,Object> capture() {
        Map<String,Object> d = base();
        List<Map<String,Object>> entries = new ArrayList<>();
        d.put("decoders", entries);
        try {
            int count = Math.min(192, MediaCodecList.getCodecCount());
            for (int i=0; i<count && entries.size()<72; i++) {
                try {
                    MediaCodecInfo info = MediaCodecList.getCodecInfoAt(i);
                    if (info.isEncoder()) continue;
                    for (String mime : info.getSupportedTypes()) {
                        String type = mime.toLowerCase(Locale.ROOT);
                        if (!type.startsWith("video/") && !type.startsWith("audio/")) continue;
                        Map<String,Object> codec = new LinkedHashMap<>();
                        codec.put("name", label(info.getName()));
                        codec.put("type", label(type));
                        codec.put("hardware", Build.VERSION.SDK_INT >= 29 ? Api29.hw(info) : "unknown");
                        if (Build.VERSION.SDK_INT >= 21 && type.startsWith("video/")) {
                            try { Api21.profile(info, mime, codec); }
                            catch (RuntimeException ignored) { codec.put("video_limits", "unknown"); }
                        }
                        entries.add(codec);
                        if (entries.size() == 72) break;
                    }
                } catch (RuntimeException | LinkageError ignored) { d.put("decoder_probe", "partial"); }
            }
        } catch (RuntimeException | LinkageError ignored) { d.put("decoder_probe", "unavailable"); }
        return d;
    }

    @android.annotation.TargetApi(21)
    private static final class Api21 {
        static void profile(MediaCodecInfo info, String mime, Map<String,Object> output) {
            MediaCodecInfo.VideoCapabilities caps = info.getCapabilitiesForType(mime).getVideoCapabilities();
            if (caps != null) {
                output.put("1080p30", caps.areSizeAndRateSupported(1920,1080,30));
                output.put("1080p60", caps.areSizeAndRateSupported(1920,1080,60));
                output.put("2160p30", caps.areSizeAndRateSupported(3840,2160,30));
            }
        }
    }

    @android.annotation.TargetApi(29)
    private static final class Api29 {
        static boolean hw(MediaCodecInfo info) { return info.isHardwareAccelerated(); }
    }
}
