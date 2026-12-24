package com.RobinNotBad.BiliClient.activity.video.local;

import com.RobinNotBad.BiliClient.model.LocalVideo;
import com.RobinNotBad.BiliClient.util.DownloadDestination;

import java.io.File;
import java.util.ArrayList;

/**
 * 扫描缓存目录生成 {@link LocalVideo} 列表。
 *
 * <p>缓存列表页与「缓存刷视频」信息流共用同一套目录口径：作品目录（单集
 * {@code video.mp4/audio.m4a} 或多集子目录）、跳过 {@code .DOWNLOADING} 占位、
 * 按根目录/首个分集回落封面。
 */
public final class LocalCacheScanner {
    private LocalCacheScanner() {
    }

    public static void scan(ArrayList<LocalVideo> into, File folder) {
        File[] files = folder.listFiles();
        if (files == null)
            return;

        for (File video : files) {
            if (video.isDirectory()) {
                LocalVideo localVideo = new LocalVideo();
                localVideo.directory = video;
                localVideo.lastModified = video.lastModified();
                localVideo.title = DownloadDestination.label(video);

                //作品层封面：B 站多集/单集与新版第三方单集都落在这里
                File rootCover = new File(video, "cover.png");
                localVideo.cover = rootCover.toString();

                localVideo.pageList = new ArrayList<>();
                localVideo.danmakuFileList = new ArrayList<>();
                localVideo.videoFileList = new ArrayList<>();
                localVideo.sizeList = new ArrayList<>();

                File videoFile = new File(video, "video.mp4");
                File audioFile = new File(video, "audio.m4a"); // 仅音频文件
                File danmakuFile = new File(video, "danmaku.xml");

                // 优先检查视频文件，其次检查音频文件
                File mediaFile = videoFile.exists() ? videoFile : (audioFile.exists() ? audioFile : null);

                if (mediaFile != null) {
                    File mark = new File(video, ".DOWNLOADING");
                    if (mark.exists())
                        continue;

                    //只有音频文件、没有 video.mp4：这条要收进二级「听歌模式」，不再混在视频列表
                    localVideo.audioOnly = !videoFile.exists() && audioFile.exists();
                    localVideo.sizeList.add(mediaFile.length());
                    localVideo.videoFileList.add(mediaFile.toString());
                    localVideo.danmakuFileList.add(danmakuFile.toString()); // 单集视频

                    localVideo.calcTotalSize();
                    into.add(localVideo);
                } else {
                    File[] pages = video.listFiles(); // 分页视频
                    if (pages != null) {
                        boolean allAudio = true;
                        //旧版第三方单集（以及把封面写在集目录的其他缓存）没有作品层封面：
                        //记下第一个有媒体的分集封面，循环后回落，避免卡片恒为占位图
                        File pageCover = null;
                        for (File page : pages) {
                            if (page.isDirectory()) {
                                File mark = new File(page, ".DOWNLOADING");
                                if (mark.exists())
                                    continue;

                                File pageVideoFile = new File(page, "video.mp4");
                                File pageAudioFile = new File(page, "audio.m4a"); // 仅音频文件
                                File pageDanmakuFile = new File(page, "danmaku.xml");

                                // 优先检查视频文件，其次检查音频文件
                                File pageMediaFile = pageVideoFile.exists() ? pageVideoFile
                                        : (pageAudioFile.exists() ? pageAudioFile : null);

                                if (pageMediaFile != null) {
                                    if (pageMediaFile == pageVideoFile) allAudio = false;
                                    if (pageCover == null) {
                                        File childCover = new File(page, "cover.png");
                                        if (childCover.exists()) pageCover = childCover;
                                    }
                                    localVideo.pageList.add(DownloadDestination.label(page));
                                    localVideo.sizeList.add(pageMediaFile.length());
                                    localVideo.videoFileList.add(pageMediaFile.toString());
                                    localVideo.danmakuFileList.add(pageDanmakuFile.toString());
                                }
                            }
                        }
                        if (!rootCover.exists() && pageCover != null)
                            localVideo.cover = pageCover.toString();
                        localVideo.audioOnly = allAudio && !localVideo.videoFileList.isEmpty();
                        localVideo.calcTotalSize();
                        if (localVideo.videoFileList.size() > 0)
                            into.add(localVideo);
                    }
                }
            }
        }
    }
}
