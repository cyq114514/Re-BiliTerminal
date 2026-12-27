package com.RobinNotBad.BiliClient.service;

import com.RobinNotBad.BiliClient.model.AudioSong;
import com.RobinNotBad.BiliClient.model.AudioStream;

import org.junit.Test;
import static org.junit.Assert.*;

public class AuCachePolicyTest {
    @Test public void paidUnavailableOrMismatchedSongCannotStartTransfer() {
        AudioSong song = new AudioSong();
        song.sid = 123;
        assertTrue(AuCachePolicy.eligible(123, song));
        assertFalse(AuCachePolicy.eligible(124, song));
        song.isPay = true;
        assertFalse(AuCachePolicy.eligible(123, song));
        song.isPay = false;
        song.attr = 1;
        assertFalse(AuCachePolicy.eligible(123, song));
    }

    @Test public void trialMissingAndWrongStreamsCannotBePublishedAsFullAudio() {
        AudioStream stream = new AudioStream();
        stream.sid = 123;
        stream.type = AudioStream.TYPE_192K;
        assertFalse(AuCachePolicy.accepts(123, stream));
        stream.cdns.add("https://example.invalid/fixture");
        assertTrue(AuCachePolicy.accepts(123, stream));
        assertFalse(AuCachePolicy.accepts(124, stream));
        stream.type = AudioStream.TYPE_TRIAL;
        assertFalse(AuCachePolicy.accepts(123, stream));
        stream.type = AudioStream.TYPE_FLAC;
        assertFalse(AuCachePolicy.accepts(123, stream));
    }
}
