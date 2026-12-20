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
                "https://example.com/video/BV1xx411c7mD?p=2");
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
                MsgVideoLinkResolver.resolve("https://example.com/video/av170001?p=2"));
        assertNotNull("URL 路径里的 BV 应命中",
                MsgVideoLinkResolver.resolve("https://example.com/video/BV1xx411c7mD?p=2"));
    }

    @Test
    public void isVideoLinkMatchesResolveSemantics() {
        //视频链接判定需与 resolve 一致：BV/av/完整视频 URL 命中，普通链接/短链不命中。
        assertTrue(MsgVideoLinkResolver.isVideoLink("https://example.com/video/BV1xx411c7mD?p=2"));
        assertTrue(MsgVideoLinkResolver.isVideoLink("BV1GJ411x7h7"));
        assertTrue(MsgVideoLinkResolver.isVideoLink("av170001"));
        assertFalse(MsgVideoLinkResolver.isVideoLink("https://example.com/foo"));
        assertFalse(MsgVideoLinkResolver.isVideoLink("https://b23.tv/abc123")); //短链无法离线解析
        assertFalse(MsgVideoLinkResolver.isVideoLink("nav12345"));
        assertFalse(MsgVideoLinkResolver.isVideoLink(null));
    }

    @Test
    public void dialogCopyIsStable() {
        //弹窗文案是用户明确要求，钉死防止回退。
        assertEquals("请勿相信任何不明链接，避免上当受骗", MsgVideoLinkResolver.WARN_UNKNOWN_LINK);
        assertEquals("用浏览器打开", MsgVideoLinkResolver.ACTION_OPEN_BROWSER);
        assertEquals("去看看", MsgVideoLinkResolver.ACTION_GO_WATCH);
        assertEquals("取消", MsgVideoLinkResolver.ACTION_CANCEL);
    }

    @Test
    public void linkColorUsesTertiaryToDifferFromPrimary() {
        //自己发的气泡是 primary 底，链接若用 primary 会「隐身」；须取三级强调色错开。
        int primary = 0xFFFE679A;
        int tertiary = 0xFF8F7BB5;
        assertEquals(tertiary, MsgVideoLinkResolver.pickLinkColor(primary, tertiary));
    }

    @Test
    public void linkColorFallsBackWhenTertiaryEqualsPrimary() {
        //极端主题下 tertiary 退化到与 primary 同色时，必须兜底成不同色，绝不能隐身。
        int same = 0xFF123456;
        int picked = MsgVideoLinkResolver.pickLinkColor(same, same);
        assertFalse("兜底色不能与主题色相同", picked == same);
    }

    @Test
    public void linkColorIgnoresAlphaWhenComparing() {
        //只比 RGB（忽略 alpha）：RGB 相同即使 alpha 不同也视为同色，仍要兜底，
        //否则半透明 tertiary 压在 primary 气泡上还是会出现「隐身」。
        int primary = 0xFF123456;
        int tertiaryWithAlpha = 0x80123456;
        int picked = MsgVideoLinkResolver.pickLinkColor(primary, tertiaryWithAlpha);
        assertFalse("RGB 相同必须兜底，不能被 alpha 骗过", (picked & 0x00FFFFFF) == (primary & 0x00FFFFFF));
    }
}
