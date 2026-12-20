package com.RobinNotBad.BiliClient.source.resolve;
import org.junit.Test;
import static org.junit.Assert.*;
public class PlaybackMimeTest {
    @Test public void extensionBelongsToPathNotQueryFragmentOrHost() {
        assertEquals("video/mp4", MediaUrls.mimeOf("https://fixture.invalid/A.MP4?ref=b.m3u8#c.flv"));
        assertEquals(0, MediaUrls.rank("https://fixture.invalid/main.M3U8?name=.mp4"));
        assertEquals("", MediaUrls.mimeOf("https://fixture.invalid/player?file=stream.m3u8"));
        assertFalse(MediaUrls.isDirectMedia("https://domain.mp4"));
        assertTrue(MediaUrls.isDirectMedia("v.mp4#x"));
    }
}
