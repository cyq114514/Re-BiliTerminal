package com.RobinNotBad.BiliClient.model;

import java.util.ArrayList;
import java.util.List;

/**
 * 音乐（音频 au）播放队列（进程内单例，仿 {@link AudioQueue}）。
 *
 * <p>音乐页把整个歌单的 {@link AudioSong} 塞进来，播放器只认 sid 与队列顺序；
 * 流地址每次播放前重新取（数小时过期），队列里不存 URL。
 */
public class MusicQueue {
    private static final MusicQueue INSTANCE = new MusicQueue();

    public static MusicQueue get() {
        return INSTANCE;
    }

    private final List<AudioSong> items = new ArrayList<>();
    private int index = 0;

    private MusicQueue() {
    }

    public synchronized void setQueue(List<AudioSong> songs, int startIndex) {
        items.clear();
        if (songs != null) {
            for (AudioSong song : songs) {
                if (song != null && song.sid > 0) items.add(song);
            }
        }
        if (items.isEmpty()) index = 0;
        else index = Math.max(0, Math.min(startIndex, items.size() - 1));
    }

    public synchronized void setSingle(AudioSong song) {
        items.clear();
        if (song != null && song.sid > 0) items.add(song);
        index = 0;
    }

    public synchronized boolean isEmpty() {
        return items.isEmpty();
    }

    public synchronized int size() {
        return items.size();
    }

    public synchronized int getIndex() {
        if (items.isEmpty()) return 0;
        if (index < 0) index = 0;
        if (index >= items.size()) index = items.size() - 1;
        return index;
    }

    public synchronized AudioSong current() {
        if (items.isEmpty()) return null;
        return items.get(getIndex());
    }

    public synchronized AudioSong get(int position) {
        if (position < 0 || position >= items.size()) return null;
        return items.get(position);
    }

    /** 是否存在同 sid 的队列项（用于从外部链接进播放器时复用单曲队列） */
    public synchronized int indexOfSid(long sid) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).sid == sid) return i;
        }
        return -1;
    }

    public synchronized int setIndex(int newIndex) {
        if (items.isEmpty()) {
            index = 0;
            return 0;
        }
        index = ((newIndex % items.size()) + items.size()) % items.size();
        return index;
    }

    /** 前进/后退 delta 项（循环），返回新的当前项；空队列返回 null */
    public synchronized AudioSong move(int delta) {
        if (items.isEmpty()) return null;
        index = ((index + delta) % items.size() + items.size()) % items.size();
        return items.get(index);
    }

    public synchronized List<AudioSong> snapshot() {
        return new ArrayList<>(items);
    }
}
