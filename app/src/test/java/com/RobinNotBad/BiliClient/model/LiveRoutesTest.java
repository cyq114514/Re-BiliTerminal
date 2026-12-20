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

    private static LivePlayInfo.Codec tagged(String base, String name, int quality, String host) {
        LivePlayInfo.Codec c = codec(base, route(host, "?fake=fixture"));
        c.codec_name = name;
        c.current_qn = quality;
        return c;
    }

    @Test public void equivalentHlsExposedWhenFirstFlvGroupCannotOpen() {
        String host = "https://fixture.bilivideo.com";
        LivePlayInfo.Codec a = tagged("/offline.flv", "avc", 150, host);
        LivePlayInfo.Codec b = tagged("/live.m3u8", "AVC", 150, host);
        LivePlayInfo first = streams(a);
        first.playUrl.stream = Arrays.asList(first.playUrl.stream.get(1), streams(b, b).playUrl.stream.get(1));
        assertEquals(Arrays.asList(host + "/offline.flv?fake=fixture", host + "/live.m3u8?fake=fixture"),
                LiveRoutes.from(first));
    }

    @Test public void neverMixesUnknownQualityCodecHdrDolbyAttributesOrCleartextBackups() {
        String host = "https://fixture.bilivideo.com";
        LivePlayInfo.Codec a = tagged("/offline.flv", "avc", 150, host);
        LivePlayInfo.Codec hdr = tagged("/hdr.m3u8", "avc", 150, host);
        hdr.hdr_qn = 1;
        LivePlayInfo.Codec dolby = tagged("/dolby.m3u8", "avc", 150, host);
        dolby.dolby_type = 1;
        LivePlayInfo.Codec atr = tagged("/special.m3u8", "avc", 150, host);
        atr.attr_name = "special";
        assertEquals(Collections.singletonList(host + "/offline.flv?fake=fixture"), LiveRoutes.from(streams(
               a, hdr, dolby, atr, tagged("/hevc", "hevc",150, host), tagged("/other", "avc", 80, host),
               tagged("/unknown", null, 150, host), tagged("/clear", "avc", 150, "http://test.bilivideo.com"))));
    }

    @Test public void rejectsMalformedAuthorityUserinfoAndFragments() {
        assertTrue(LiveRoutes.from(streams(codec("/room.flv",
                route("https://user@a.bilivideo.com", ""),
                route("https://a.bilivideo.com/extra", ""),
                route("https://a.bilivideo.com", "?a=1#fragment")))).isEmpty());
        assertTrue(LiveRoutes.from(streams(codec("//other.example", route("https://a.bilivideo.com", "")))).isEmpty());
        assertTrue(LiveRoutes.from(null).isEmpty());
    }

    @Test public void trustedBackupStartsFirstAndOriginalRemainsFallback() {
        String main = "https://a.bilivideo.com/live.flv?sig=z%2F8";
        String backup = "https://b.bilivideo.com/live.flv?sig=2%2Bx";
        String other = "https://c.bilivideo.com/live.m3u8";
        java.util.List<String> routes = Arrays.asList(main, backup, other);
        assertEquals(1, LiveRoutes.defaultIndex(routes, host -> host.endsWith(".bilivideo.com")));
        assertEquals(Arrays.asList(backup, main, other), LiveRoutes.selectedFirst(routes, 1));
        assertEquals(Arrays.asList(main, backup, other), LiveRoutes.selectedFirst(routes, 0));
    }

    @Test public void skipsDuplicateMalformedCleartextAndUntrustedBackups() {
        String main = "https://a.bilivideo.com/live.flv";
        java.util.List<String> routes = Arrays.asList(main, main, null, "???",
                "http://b.bilivideo.com/live.flv", "https://b.bilivideo.com.other.example/live.flv",
                "https://b.bilivideo.com/live.flv#frag", "https://user@b.bilivideo.com/live.flv",
                "https://b.bilivideo.com/live.flv");
        LiveRoutes.TrustedHost trusted = host -> host.endsWith(".bilivideo.com");
        assertEquals(8, LiveRoutes.defaultIndex(routes, trusted));
        assertEquals(0, LiveRoutes.defaultIndex(routes.subList(0, 8), trusted));
        assertEquals(0, LiveRoutes.defaultIndex(Collections.singletonList(main), trusted));
        assertEquals(0, LiveRoutes.defaultIndex(Collections.emptyList(), trusted));
    }

    @Test public void explicitRouteComesFirstWithoutChangingSourceOrder() {
        assertEquals(Arrays.asList("C", "A", "B"), LiveRoutes.selectedFirst(Arrays.asList("A", "B", "C"), 2));
        assertTrue(LiveRoutes.selectedFirst(Collections.singletonList("A"), 1).isEmpty());
    }
}
