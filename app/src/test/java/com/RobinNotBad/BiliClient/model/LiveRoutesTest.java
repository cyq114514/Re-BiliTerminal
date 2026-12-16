package com.RobinNotBad.BiliClient.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class LiveRoutesTest {
    private static LivePlayInfo.Codec codec(String base, LivePlayInfo.UrlInfo... routes) {
        LivePlayInfo.Codec c = new LivePlayInfo.Codec();
        c.base_url = base;
        c.url_info = Arrays.asList(routes);
        return c;
    }

    private static LivePlayInfo.UrlInfo route(String host, String extra) {
        LivePlayInfo.UrlInfo u = new LivePlayInfo.UrlInfo();
        u.host = host;
        u.extra = extra;
        return u;
    }

    private static LivePlayInfo streams(LivePlayInfo.Codec... codecs) {
        LivePlayInfo.Format f = new LivePlayInfo.Format();
        f.codec = Arrays.asList(codecs);
        LivePlayInfo.ProtocolInfo p = new LivePlayInfo.ProtocolInfo();
        p.format = Arrays.asList(null, f);
        LivePlayInfo i = new LivePlayInfo();
        i.playUrl = new LivePlayInfo.PlayUrl();
        i.playUrl.stream = Arrays.asList(null, p);
        return i;
    }

    @Test public void emptyGroupsSkippedValidGroupKeepsHostOrderSignatureAndDedupes() {
        String one = "https://a.bilivideo.com/live/room.flv?sig=z%2F8&x=1";
        String two = "https://b.bilivideo.com/live/room.flv?sig=2%2Bx";
        LivePlayInfo.UrlInfo a = route("https://a.bilivideo.com", "?sig=z%2F8&x=1");
        assertEquals(Arrays.asList(one, two), LiveRoutes.from(streams(
                codec("/bad.flv", null, route("ftp://a.bilivideo.com", "")),
                codec("/live/room.flv", a, route("https://b.bilivideo.com/", "?sig=2%2Bx"), a),
                codec("/other.m3u8", route("https://hls.bilivideo.com", "")))));
    }

    @Test public void rejectsMalformedAuthorityUserinfoAndFragments() {
        assertTrue(LiveRoutes.from(streams(codec("/room.flv",
                route("https://user@a.bilivideo.com", ""),
                route("https://a.bilivideo.com/extra", ""),
                route("https://a.bilivideo.com", "?a=1#fragment")))).isEmpty());
        assertTrue(LiveRoutes.from(streams(codec("//other.example", route("https://a.bilivideo.com", "")))).isEmpty());
        assertTrue(LiveRoutes.from(null).isEmpty());
    }

    @Test public void explicitRouteComesFirstWithoutChangingSourceOrder() {
        assertEquals(Arrays.asList("C", "A", "B"), LiveRoutes.selectedFirst(Arrays.asList("A", "B", "C"), 2));
        assertTrue(LiveRoutes.selectedFirst(Collections.singletonList("A"), 1).isEmpty());
    }
}
