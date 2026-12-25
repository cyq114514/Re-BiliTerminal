package com.RobinNotBad.BiliClient.model;

import java.io.Serializable;

/** 酷我专辑条目（来自专辑搜索 / 专辑详情头部）。 */
public class KuwoAlbum implements Serializable {
    public String id = "";
    public String name = "";
    public String artist = "";
    public String coverUrl = "";
    public String publishDate = "";
    public long songCount;
}
