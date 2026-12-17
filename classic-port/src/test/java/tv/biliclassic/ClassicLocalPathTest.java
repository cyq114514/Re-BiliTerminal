package tv.biliclassic;

import org.junit.Test;
import static org.junit.Assert.*;

public final class ClassicLocalPathTest {
    @Test public void capabilityIsPerProxyAndRequiredEvenForSingleFile() {
        ClassicLocalPath first = new ClassicLocalPath();
        ClassicLocalPath second = new ClassicLocalPath();
        assertNotEquals(first.prefix(), second.prefix());
        String request = "GET " + first.prefix() + "/video HTTP/1.1";
        assertEquals("GET /video HTTP/1.1", first.original(request));
        assertNull(second.original(request));
        assertNull(first.original("GET /video HTTP/1.1"));
        assertNull(first.original("POST " + first.prefix() + "/audio HTTP/1.1"));
        assertNull(first.original("GET " + first.prefix() + "/../video HTTP/1.1"));
        assertNull(first.original("GET " + first.prefix() + "/other HTTP/1.1"));
    }

    @Test public void upstreamTrackAndTsSeekPathsRemainUnchanged() {
        ClassicLocalPath path = new ClassicLocalPath();
        for (String target : new String[] {"/manifest.mpd", "/video", "/audio", "/stream?start=9000"}) {
            String original = "HEAD " + target + " HTTP/1.0";
            assertEquals(original, path.original("HEAD " + path.prefix() + target + " HTTP/1.0"));
        }
    }
}
