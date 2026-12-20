package com.RobinNotBad.BiliClient.source.play;

import com.RobinNotBad.BiliClient.source.SourceManager;
import com.RobinNotBad.BiliClient.source.model.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class EpisodeReceiptTest {
    @Test public void directPlayerHeadersExcludeSiteCredentialsAndSignedPageQueries() {
        SourceMedia media = new SourceMedia();
        media.addHeader("Cookie", "sample=private-marker");
        media.addHeader("Referer", "https://test.invalid/show?ticket=private-marker");
        media.addHeader("User-Agent","fixture-agent");
        media.addHeader("Accept","ok\r\nprivate-marker");
        String sent = ThirdPartyPlayback.directHeaders(media);
        assertFalse(sent.contains("private-marker"));
        assertTrue(sent.contains("https://test.invalid/")); assertTrue(sent.contains("fixture-agent"));
    }

    @Test public void renderedDescriptorIsSingleUseAndCatalogBound() {
        SourceManager m = SourceManager.get();
        String source = "receipt-fixture", page = "fixture-episode";
        long generation = m.catalogGeneration();
        SourceMedia media = new SourceMedia();
        m.putMediaIfCurrent(generation, source, page, media);
        assertSame(media, m.takeMedia(source,page));
        assertNull(m.takeMedia(source,page));
        m.resetCatalogState();
        m.putMediaIfCurrent(generation, source, page, media);
        assertNull(m.takeMedia(source,page));
        media.expireAt = 1L;
        m.putMediaIfCurrent(m.catalogGeneration(),source,page,media);
        assertNull(m.takeMedia(source,page));
    }
    @Test public void cancelledOrMismatchedHandoffCannotCacheUnrenderedMedia() {
        SourceManager m = SourceManager.get();
        SourceInfo info = new SourceInfo(); info.id = "pending-test";
        SourceEpisode ep = new SourceEpisode(); ep.pageUrl="fixture-page";
        SourceChannel line = new SourceChannel(); line.id="fixture-channel";
        EpisodePlaybackSession.Route r = new EpisodePlaybackSession.Route(info,new SourceSubject(),line,ep);
        SourceMedia media=new SourceMedia();
        ThirdPartyPlayback.rememberPending(40,m.catalogGeneration(),r,media);
        assertNull(m.takeMedia(info.id,ep.pageUrl));
        ThirdPartyPlayback.forget(40);
        ThirdPartyPlayback.firstFrame(40,line.id);
        ThirdPartyPlayback.rememberPending(41,m.catalogGeneration(),r,media);
        ThirdPartyPlayback.firstFrame(41,"not-this-route");
        assertNull(m.takeMedia(info.id,ep.pageUrl));
    }
}
