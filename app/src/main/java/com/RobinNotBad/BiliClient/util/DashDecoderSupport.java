package com.RobinNotBad.BiliClient.util;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.os.Build;

import com.RobinNotBad.BiliClient.model.DashVideoStream;

/** 普通 AVC 保留旧设备软解路径，高帧率、4K 和 HEVC 先核对硬解能力。 */
public final class DashDecoderSupport {
    private DashDecoderSupport() {}

    public static boolean supports(DashVideoStream track) {
        if (track.codecid != 7 && track.codecid != 12) return false;
        if (track.codecid == 7 && track.id != 74 && track.id < 116) return true;
        if (Build.VERSION.SDK_INT < 21 || track.width <= 0 || track.height <= 0
                || !SharedPreferencesUtil.getBoolean("player_codec", true)) return false;
        return Api21.supports(track);
    }

    @android.annotation.TargetApi(21)
    private static final class Api21 {
        static boolean supports(DashVideoStream track) {
            String mime = track.codecid == 12 ? "video/hevc" : "video/avc";
            double fps = track.id == 74 || track.id == 116 ? 60 : 30;
            if (track.frameRate != null && !track.frameRate.isEmpty()) {
                try {
                    String[] parts = track.frameRate.split("/", 2);
                    double rate = Double.parseDouble(parts[0]) / (parts.length == 2 ? Double.parseDouble(parts[1]) : 1);
                    if (rate > 0 && rate <= 240) fps = rate;
                } catch (NumberFormatException ignored) {}
            }
            for (MediaCodecInfo codec : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (codec.isEncoder()) continue;
                String name = codec.getName();
                if (Build.VERSION.SDK_INT >= 29 ? !codec.isHardwareAccelerated()
                        : name.startsWith("OMX.google.") || name.startsWith("c2.android.")) continue;
                try {
                    MediaCodecInfo.VideoCapabilities caps = codec.getCapabilitiesForType(mime).getVideoCapabilities();
                    if (caps != null && caps.areSizeAndRateSupported(track.width, track.height, fps)) return true;
                } catch (IllegalArgumentException unsupported) {
                    // 当前解码器不支持对应 MIME。
                }
            }
            return false;
        }
    }
}
