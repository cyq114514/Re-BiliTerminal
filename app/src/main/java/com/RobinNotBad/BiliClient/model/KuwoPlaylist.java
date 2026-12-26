package com.RobinNotBad.BiliClient.model;

import java.io.Serializable;

/** 酷我歌单条目（来自歌单搜索 / 歌单详情头部）。 */
public class KuwoPlaylist implements Serializable {
    public String id = "";
    public String name = "";
    public String creator = "";
    public String coverUrl = "";
    public long songCount;
    public long playCount;
}
