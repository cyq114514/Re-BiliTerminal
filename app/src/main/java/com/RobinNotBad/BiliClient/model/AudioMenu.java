package com.RobinNotBad.BiliClient.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * B 站音乐歌单（amid）/ 音频收藏夹（mlid）。
 *
 * <p>两类 id 不要混用：
 * <ul>
 *   <li>{@link #menuId}：歌单 amid，用于 {@code h5/menus/{menuId}}、{@code web/menu/info?sid=}；</li>
 *   <li>{@link #relationId}：音频收藏夹 mlid（{@code collections/list} 的 {@code id}），
 *       用于 {@code web/collections/info?sid=}；普通歌单为 0。</li>
 * </ul>
 */
public class AudioMenu implements Serializable {
    /** 歌单 amid */
    public long menuId;
    /** 音频收藏夹 mlid（仅 collections/* 返回；普通歌单为 0） */
    public long relationId;
    public long uid;
    /** 创建者昵称 */
    public String uname = "";
    public String title = "";
    /** 封面 URL */
    public String cover = "";
    /** 简介 */
    public String intro = "";
    /**
     * 歌单属性：普通歌单 1 普通 / 2 置顶 / 5 PGC；
     * 收藏夹列表：0 普通收藏夹 / 1 默认收藏夹。
     */
    public int type;
    /** 歌曲数量 */
    public int songCount;
    /** 是否默认收藏夹（仅收藏夹语义） */
    public boolean isDefault;
    /** 0 公开 / 1 私密 */
    public int off;
    /** 创建时间（秒级时间戳） */
    public long ctime;
    public long playCount;
    public long collectCount;
    public long commentCount;
    public long shareCount;
    /** 收藏夹内歌曲 auid 列表（collections/* 返回；普通歌单为空） */
    public List<Long> sids = new ArrayList<>();
    /** 歌单内歌曲（仅 {@code getMenuDetail} / {@code h5/menus/{id}} 填充） */
    public List<AudioSong> songs = new ArrayList<>();

    /** 网页版歌单地址 */
    public String webUrl() {
        return "https://www.bilibili.com/audio/am" + menuId;
    }
}
