package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.model.AudioSong;
import com.RobinNotBad.BiliClient.model.AudioStream;

/** Only the official web endpoint's standard, non-trial audio can be saved as m4a. */
final class AuCachePolicy {
    private AuCachePolicy() {}

    static boolean eligible(long sid, AudioSong song) {
        return sid > 0 && song != null && song.sid == sid && !song.isPay && song.attr == 0;
    }

    static boolean accepts(long sid, AudioStream stream) {
        return sid > 0 && stream != null && stream.sid == sid
                && stream.type == AudioStream.TYPE_192K && !stream.firstUrl().isEmpty();
    }
}
