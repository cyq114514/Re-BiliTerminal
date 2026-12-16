package com.RobinNotBad.BiliClient.activity.video;

import android.content.Intent;

import com.RobinNotBad.BiliClient.model.VideoInfo;

import java.util.ArrayList;

/** Minimal playback metadata already loaded by video details; no extra note-side account lookup. */
final class PublicNoteTimeline {
    private static final String CIDS = "public_note_cids";
    private static final String NAMES = "public_note_parts";
    private static final String TITLE = "public_note_video_title";
    private static final int MAX_PARTS = 512;

    private PublicNoteTimeline() {}

    static void put(Intent intent, VideoInfo video) {
        if (video == null || video.cids == null || video.pagenames == null
                || video.cids.isEmpty() || video.cids.size() != video.pagenames.size()
                || video.cids.size() > MAX_PARTS) return;
        long[] cids = new long[video.cids.size()];
        ArrayList<String> names = new ArrayList<>(cids.length);
        for (int i = 0; i < cids.length; i++) {
            Long cid = video.cids.get(i);
            if (cid == null || cid <= 0) return;
            cids[i] = cid;
            names.add(bounded(video.pagenames.get(i)));
        }
        intent.putExtra(CIDS, cids).putStringArrayListExtra(NAMES, names)
                .putExtra(TITLE, bounded(video.title));
    }

    static VideoInfo read(Intent intent, long aid) {
        long[] cids = intent.getLongArrayExtra(CIDS);
        ArrayList<String> names = intent.getStringArrayListExtra(NAMES);
        if (aid <= 0 || cids == null || names == null || names.size() != cids.length
                || cids.length == 0 || cids.length > MAX_PARTS) return null;
        VideoInfo video = new VideoInfo();
        video.aid = aid;
        video.title = bounded(intent.getStringExtra(TITLE));
        for (int i = 0; i < cids.length; i++) {
            if (cids[i] <= 0) return null;
            video.cids.add(cids[i]);
            video.pagenames.add(bounded(names.get(i)));
        }
        return video;
    }

    private static String bounded(String text) {
        if (text == null) return "";
        return text.length() > 160 ? text.substring(0, 160) : text;
    }
}
