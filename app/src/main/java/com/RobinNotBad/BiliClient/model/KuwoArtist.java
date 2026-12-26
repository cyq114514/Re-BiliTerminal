package com.RobinNotBad.BiliClient.model;

import java.io.Serializable;

/** 酷我歌手条目（来自歌手搜索 / 歌手详情头部）。 */
public class KuwoArtist implements Serializable {
    public long id;
    public String name = "";
    /** 英文名/别名 */
    public String alias = "";
    /** 地区（如「中国台湾」） */
    public String region = "";
    public String coverUrl = "";
    public long songCount;
    public long albumCount;
}
