package com.RobinNotBad.BiliClient.api;

import org.junit.Test;
import java.io.IOException;
import java.util.List;
import static org.junit.Assert.*;

public class LiveGuardRankTest {
    private static String row(int rank, int days, String name) {
        return "{\"rank\":" + rank + ",\"accompany\":" + days
                + ",\"uinfo\":{\"base\":{\"name\":\"" + name + "\"}}}";
    }

    @Test public void mergesAndOrdersTopThreeAndRemainingRows() throws IOException {
        List<LiveGuardRank.Entry> result = LiveGuardRank.parse("{\"code\":0,\"data\":{\"top3\":["
                + row(3, 30, "三") + "," + row(1, 100, "一") + "," + row(2, 0, "二")
                + "],\"list\":[" + row(4, 7, "四") + "," + row(1, 1, "重复") + "]}}");
        assertEquals(4, result.size());
        assertEquals("一", result.get(0).name);
        assertEquals(100, result.get(0).days);
        assertEquals(0, result.get(1).days);
        assertEquals(4, result.get(3).rank);
    }

    @Test public void toleratesMalformedMembersButSeparatesFailedFromEmpty() throws IOException {
        assertEquals(1, LiveGuardRank.parse("{\"code\":0,\"data\":{\"top3\":[null,{},"
                + row(1, 10, "有效成员") + "],\"list\":[]}}").size());
        assertTrue(LiveGuardRank.parse("{\"code\":0,\"data\":{\"top3\":[],\"list\":[]}}").isEmpty());
        assertTrue(LiveGuardRank.parse("{\"code\":0,\"data\":{\"top3\":null,\"list\":[]}}").isEmpty());
        for (String data : new String[]{"{}", "{\"top3\":{},\"list\":[]}",
                "{\"top3\":[],\"list\":\"bad\"}", "{\"top3\":[null,{},"
                        + row(99, 10, "榜单外") + "],\"list\":[]}"}) {
            assertThrows(IOException.class, () -> LiveGuardRank.parse("{\"code\":0,\"data\":" + data + "}"));
        }
        assertThrows(IOException.class, () -> LiveGuardRank.parse("{\"code\":-101,\"data\":{}}"));
        assertThrows(IOException.class, () -> LiveGuardRank.parse("{\"code\":0}"));
        assertThrows(IOException.class, () -> LiveGuardRank.parse("not json"));
    }

    @Test public void rejectsExcessiveNestingBeforeJsonParser() throws IOException {
        StringBuilder malformed = new StringBuilder("{\"code\":0,\"data\":{\"unused\":");
        for (int i = 0; i < 500; i++) malformed.append('[');
        malformed.append('0');
        for (int i = 0; i < 500; i++) malformed.append(']');
        malformed.append("}}");
        assertThrows(IOException.class, () -> LiveGuardRank.parse(malformed.toString()));
        assertEquals("[{ ]", LiveGuardRank.parse("{\"code\":0,\"data\":{\"top3\":["
                + row(1, 2, "[{ ]") + "]}}").get(0).name);
    }

    @Test public void requestsOnlyAnonymousFirstPartyFirstPage() {
        java.net.URI request = java.net.URI.create(LiveGuardRank.firstPageUrl(111, 222));
        assertEquals("https", request.getScheme());
        assertEquals("/xlive/app-room/v2/guardTab/topListNew", request.getPath());
        assertEquals("roomid=111&ruid=222&page=1&page_size=20", request.getRawQuery());
        assertNull(request.getUserInfo());
        assertThrows(IllegalArgumentException.class, () -> LiveGuardRank.firstPageUrl(0, 222));
        assertThrows(IllegalArgumentException.class, () -> LiveGuardRank.firstPageUrl(111, -1));
    }
}
