package com.RobinNotBad.BiliClient.model;

import android.os.Bundle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The same representations as the legacy quality picker, with their exact optional index hints. */
public final class DashPlaybackSelection {
    public static final String EXTRA = "com.RobinNotBad.BiliClient.dash.INDEXED_SELECTION";
    public final Track video, audio;

    private DashPlaybackSelection(Track video, Track audio) {
        this.video = video;
        this.audio = audio;
    }

    public static DashPlaybackSelection of(DashVideoStream video, DashAudioStream audio,
                                           List<String> allowedVideo, List<String> allowedAudio) {
        if (video == null || audio == null || allowedVideo.isEmpty() || allowedAudio.isEmpty()) return null;
        return new DashPlaybackSelection(new Track(ordered(video.baseUrl, video.backupUrl, allowedVideo),
                bits(video.bandwidth), video.codecs, init(video.segmentRanges), index(video.segmentRanges)),
                new Track(ordered(audio.baseUrl, audio.backupUrl, allowedAudio), bits(audio.bandwidth),
                        audio.codecs, init(audio.segmentRanges), index(audio.segmentRanges)));
    }

    private static String init(DashSegmentRanges hints) { return hints == null ? null : hints.initialization; }
    private static String index(DashSegmentRanges hints) { return hints == null ? null : hints.indexRange; }
    private static int bits(long bandwidth) {
        return bandwidth > 0 && bandwidth <= Integer.MAX_VALUE ? (int) bandwidth : 0;
    }
    private static ArrayList<String> ordered(String primary, List<String> backups, List<String> allowed) {
        ArrayList<String> ordered = new ArrayList<>(allowed.size());
        if (primary != null && allowed.contains(primary)) ordered.add(primary);
        if (backups != null) for (String url : backups)
            if (allowed.contains(url) && !ordered.contains(url)) ordered.add(url);
        for (String url : allowed) if (!ordered.contains(url)) ordered.add(url);
        return ordered;
    }

    public Bundle toBundle() {
        Bundle bundle = new Bundle();
        bundle.putBundle("v", video.toBundle());
        bundle.putBundle("a", audio.toBundle());
        return bundle;
    }

    public static DashPlaybackSelection fromBundle(Bundle bundle) {
        if (bundle == null) return null;
        Track video = Track.fromBundle(bundle.getBundle("v"));
        Track audio = Track.fromBundle(bundle.getBundle("a"));
        return video == null || audio == null ? null : new DashPlaybackSelection(video, audio);
    }

    public static final class Track {
        public final List<String> urls;
        public final int bandwidth;
        public final String codecs, initialization, indexRange;

        private Track(ArrayList<String> urls, int bandwidth, String codecs, String init, String index) {
            this.urls = Collections.unmodifiableList(urls);
            this.bandwidth = bandwidth;
            this.codecs = codecs;
            this.initialization = init;
            this.indexRange = index;
        }

        private Bundle toBundle() {
            Bundle data = new Bundle();
            data.putStringArrayList("urls", new ArrayList<>(urls));
            data.putInt("bits", bandwidth);
            data.putString("codec", codecs);
            data.putString("initialization", initialization);
            data.putString("index", indexRange);
            return data;
        }

        private static Track fromBundle(Bundle bundle) {
            if (bundle == null) return null;
            ArrayList<String> urls = bundle.getStringArrayList("urls");
            if (urls == null || urls.isEmpty()) return null;
            return new Track(urls, bundle.getInt("bits"), bundle.getString("codec"),
                    bundle.getString("initialization"), bundle.getString("index"));
        }
    }
}
