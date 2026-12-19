package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 私信视频链接识别单测：视频链接/BV号/av号可跳应用内详情。 */
public class MsgVideoLinkResolverTest {

    @Test
    public void resolvesBvidFromFullUrl() {
        MsgVideoLinkResolver.Result r = MsgVideoLinkResolver.resolve(
                "https://www.bilibili.com/video/BV1xx411c7mD?p=2");
        assertNotNull(r);
        assertTrue(r.isBvid());
        assertEquals("BV1xx411c7mD", r.bvid);
    }

    @Test
    public void resolvesBareBvid() {
        MsgVideoLinkResolver.Result r = MsgVideoLinkResolver.resolve("看这个 BV1GJ411x7h7 喵");
        assertNotNull(r);
        assertTrue(r.isBvid());
        assertEquals("BV1GJ411x7h7", r.bvid);
    }

    @Test
    public void resolvesAvId() {
        MsgVideoLinkResolver.Result r = MsgVideoLinkResolver.resolve("av170001 经典");
        assertNotNull(r);
        assertFalse(r.isBvid());
        assertEquals(170001L, r.aid);
    }

    @Test
    public void ignoresNormalLinksAndText() {
        assertNull(MsgVideoLinkResolver.resolve("https://example.com/foo"));
        assertNull(MsgVideoLinkResolver.resolve("普通文本内容"));
        assertNull(MsgVideoLinkResolver.resolve(null));
        assertNull(MsgVideoLinkResolver.resolve(""));
    }
}
