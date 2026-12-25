package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.content.Intent;

import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
import com.RobinNotBad.BiliClient.api.KuwoApi;
import com.RobinNotBad.BiliClient.model.KuwoSong;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.service.AudioPlayerService;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 酷我歌曲 → 听歌模式队列的统一出口。
 *
 * <p>与收藏夹「听全部」共用现役链路：{@code AudioQueue} + {@link AudioPlayerService} +
 * {@link AudioPlayerActivity}；列表播放与本地已下载歌曲都在这里组装 {@link VideoCard}。
 */
public final class KuwoPlayback {

    private KuwoPlayback() {
    }

    /**
     * 列表页点单首：只把这一个条目交给听歌模式，用与 B 站 au 外链相同的单曲队列
     * （{@link AudioPlayerService#startSingleAudio}），不把整页已加载的歌都塞进队列。
     */
    public static void playSingle(Context context, KuwoSong song) {
        if (context == null || song == null || song.id <= 0) return;
        VideoCard card = KuwoApi.toVideoCard(song);
        AudioPlayerService.startSingleAudio(context, card);
        context.startActivity(new Intent(context, AudioPlayerActivity.class));
    }

    /**
     * 按列表从 startIndex 开始播放（整表入队、可上下首切换；收藏夹「播放全部」/点歌、
     * 列表页「播放全部」与下载列表用）。
     */
    public static void play(Context context, List<KuwoSong> songs, int startIndex) {
        if (context == null || songs == null || songs.isEmpty()) return;
        List<VideoCard> cards = new ArrayList<>();
        int index = 0;
        for (int i = 0; i < songs.size(); i++) {
            KuwoSong song = songs.get(i);
            if (song == null || song.id <= 0) continue;
            if (i == startIndex) index = cards.size();
            cards.add(KuwoApi.toVideoCard(song));
        }
        if (cards.isEmpty()) return;
        AudioPlayerService.startQueue(context, cards, -1, "", "", index, 0);
        context.startActivity(new Intent(context, AudioPlayerActivity.class));
    }

    /** 播放已下载到本地的酷我歌曲（本地文件直读，离线可用；歌词仍按 rid 在线获取）。 */
    public static void playDownloaded(Context context,
                                      List<KuwoDownloadManager.DownloadedSong> downloads,
                                      int startIndex) {
        if (context == null || downloads == null || downloads.isEmpty()) return;
        List<VideoCard> cards = new ArrayList<>();
        int index = 0;
        for (int i = 0; i < downloads.size(); i++) {
            KuwoDownloadManager.DownloadedSong item = downloads.get(i);
            if (item == null || item.filePath == null || item.filePath.isEmpty()) continue;
            if (!new File(item.filePath).isFile()) continue;
            VideoCard card = new VideoCard();
            card.type = "audio";
            card.audioSource = "kuwo";
            card.aid = item.id;
            card.title = item.name;
            card.upName = item.artist;
            card.cover = item.cover;
            card.duration = item.durationSec;
            card.localPath = item.filePath;
            card.audioQualities = item.bitrate + "." + item.format;
            if (i == startIndex) index = cards.size();
            cards.add(card);
        }
        if (cards.isEmpty()) {
            MsgUtil.showMsg("下载文件不存在或已被删除");
            return;
        }
        AudioPlayerService.startQueue(context, cards, -1, "", "", index, 0);
        context.startActivity(new Intent(context, AudioPlayerActivity.class));
    }
}
