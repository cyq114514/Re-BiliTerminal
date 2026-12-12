package com.RobinNotBad.BiliClient.model;

import java.util.ArrayList;
import java.io.File;

public class LocalVideo {
    public String cover;
    public String title;
    public File directory;
    public ArrayList<String> pageList;
    public ArrayList<String> videoFileList;
    public ArrayList<String> danmakuFileList;
    public ArrayList<Long> sizeList;
    public long size;
    /** 缓存目录的修改时间：缓存列表按"下载时间"排序用，不参与播放 */
    public long lastModified;
    /** 整条缓存只有音频（没有 video.mp4）；单集看 audio.m4a，多 P 需全部为音频 */
    public boolean audioOnly;

    public LocalVideo() {
    }

    public void calcTotalSize() {
        size = 0;
        for (long pageSize : sizeList) {
            size += pageSize;
        }
    }
}
