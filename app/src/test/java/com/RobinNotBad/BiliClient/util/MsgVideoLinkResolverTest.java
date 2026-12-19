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

    @Test
    public void ignoresAvAndBvEmbeddedInWords() {
        //审查修复：av/BV 必须独立成词，否则会误高亮并跳转到无关视频。
        assertNull("nav12345 不应被当成 av 号", MsgVideoLinkResolver.resolve("nav12345"));
        assertNull("sav7788 不应被当成 av 号", MsgVideoLinkResolver.resolve("sav7788"));
        assertNull("java170001 不应被当成 av 号", MsgVideoLinkResolver.resolve("java170001"));
        assertNull("av170001abc 后缀跟字母不应匹配", MsgVideoLinkResolver.resolve("av170001abc"));
        assertNull("xxBV1xx411c7mD 前缀跟字母不应匹配", MsgVideoLinkResolver.resolve("xxBV1xx411c7mD"));
        //独立的 av/BV 仍应命中（含中文紧邻、URL 问号后缀）
        assertNotNull("中文紧邻的 av 应命中", MsgVideoLinkResolver.resolve("看这个av170001"));
        assertNotNull("URL 路径里的 av 应命中",
                MsgVideoLinkResolver.resolve("https://www.bilibili.com/video/av170001?p=2"));
        assertNotNull("URL 路径里的 BV 应命中",
                MsgVideoLinkResolver.resolve("https://www.bilibili.com/video/BV1xx411c7mD?p=2"));
    }
}
