package com.RobinNotBad.BiliClient.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * B 站音乐（音频区 au）单曲。
 *
 * <p>字段由 {@code api/AudioApi} 从三种返回结构归一：经典 {@code web/song/info}、
 * 移动页 {@code h5/menus/{id}} 的 songsList、以及 {@code music-service/web/song/upper}。
 * 单位统一：{@link #duration} 秒、{@link #publishTime}/{@link #ctime} 秒级时间戳。
 */
public class AudioSong implements Serializable {
    /** 音频 auid（链接 au{id} 的数字部分） */
    public long sid;
    /** UP 主 mid */
    public long uid;
    /** UP 主昵称 */
    public String uname = "";
    /** 作者/歌手展示名 */
    public String author = "";
    public String title = "";
    /** 封面 URL */
    public String cover = "";
    /** 简介 */
    public String intro = "";
    /** LRC 歌词文件 URL（可能为空） */
    public String lyricUrl = "";
    /** 时长（秒） */
    public int duration;
    /** 来源类型（原字段 crtype / cr_type） */
    public int crtype;
    /** 关联稿件 avid（无则 0） */
    public long aid;
    /** 关联稿件 bvid（无则空串） */
    public String bvid = "";
    /** 关联稿件 cid（无则 0） */
    public long cid;
    /** 投稿时间（秒级时间戳；原字段 passtime / pass_time / ctime） */
    public long publishTime;
    /** 创建时间（秒级时间戳） */
    public long ctime;
    public long playCount;
    public long collectCount;
    public long commentCount;
    public long shareCount;
    /** 投币数（原字段 coin_num） */
    public long coinCount;
    /** 是否 PGC 音频（h5 字段 is_pgc） */
    public boolean isPgc;
    /** 是否付费音频（h5 字段 is_pay） */
    public boolean isPay;
    /** 上下架/属性原始值（attr，0 为正常） */
    public int attr;
    /** TAG 列表（默认空；getTags 单独拉取，不随歌单/详情下发） */
    public List<String> tags = new ArrayList<>();

    /** 网页版音频页地址 */
    public String webUrl() {
        return "https://www.bilibili.com/audio/au" + sid;
    }

    /** 音频页地址（移动端会重定向到 m.bilibili.com） */
    public String mobileUrl() {
        return "https://m.bilibili.com/audio/au" + sid;
    }
}
