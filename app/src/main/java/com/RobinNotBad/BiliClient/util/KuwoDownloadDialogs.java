package com.RobinNotBad.BiliClient.util;

import android.app.Activity;

import com.RobinNotBad.BiliClient.api.KuwoApi;
import com.RobinNotBad.BiliClient.model.KuwoSong;

import java.util.Arrays;
import java.util.List;

/** 下载 / 缓存音质选择弹窗：列出歌曲可用档位，记住上次选择，选中后开始下载或缓存。 */
public final class KuwoDownloadDialogs {

    private KuwoDownloadDialogs() {
    }

    /** 长按歌曲「下载」：先选音质再下载。 */
    public static void chooseDownloadQuality(Activity activity, KuwoSong song) {
        choose(activity, song, false);
    }

    /** 播放器「缓存音频」：先选音质再缓存（落公共 Music 或私有目录回落）。 */
    public static void chooseCacheQuality(Activity activity, KuwoSong song) {
        choose(activity, song, true);
    }

    private static void choose(Activity activity, final KuwoSong song, final boolean cache) {
        if (activity == null || activity.isFinishing() || song == null || song.id <= 0) return;
        List<String> keys = KuwoApi.playableQualityKeys(song);
        if (keys.isEmpty()) keys = Arrays.asList("320.mp3", "128.mp3");
        final List<String> finalKeys = keys;
        final String[] labels = new String[finalKeys.size()];
        for (int i = 0; i < finalKeys.size(); i++) {
            labels[i] = KuwoApi.qualityLabel(finalKeys.get(i));
        }
        String last = KuwoDownloadManager.getPreferredDownloadQuality();
        int checked = finalKeys.indexOf(last);
        if (checked < 0) checked = 0;
        new AdaptiveDialog.Builder(activity)
                .setTitle(cache ? "缓存音质" : "下载音质")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    if (which < 0 || which >= finalKeys.size()) return;
                    String chosen = finalKeys.get(which);
                    KuwoDownloadManager.setPreferredDownloadQuality(chosen);
                    if (cache) {
                        KuwoDownloadManager.cache(activity, song, chosen);
                    } else {
                        KuwoDownloadManager.download(activity, song, chosen);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }
}
