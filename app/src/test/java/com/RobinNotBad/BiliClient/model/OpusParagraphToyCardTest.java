package com.RobinNotBad.BiliClient.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * Opus/专栏链接卡片里的 Toy（EVA3_TOY）解析。
 *
 * <p>此前 {@code analyzeLinkCard} 没有这个 case，Toy 卡片会被当成未知类型丢弃
 * （{@code content=null} → 段落不渲染）。这里钉住字段名：{@code card.eva3_toy.info}
 * 下的 {@code title/poster/stat_text/up.name/jump_uri}，别按其它卡片的 {@code jump_url} 写。
 */
@RunWith(RobolectricTestRunner.class)
public class OpusParagraphToyCardTest {

    @Test
    public void parsesEva3ToyLinkCard() throws Exception {
        JSONObject info = new JSONObject()
                .put("title", "鼠鼠好帮手")
                .put("poster", "https://i0.hdslb.com/bfs/archive/toy.jpg")
                .put("stat_text", "12.3万游玩")
                .put("jump_uri", "https://m.bilibili.com/toy/shushu/index.html")
                .put("up", new JSONObject().put("name", "某UP"));

        JSONObject card = new JSONObject()
                .put("type", OpusParagraph.LINK_CARD_TYPE_EVA3_TOY)
                .put("eva3_toy", new JSONObject().put("info", info));

        JSONObject para = new JSONObject()
                .put("para_type", OpusParagraph.TYPE_LINK_CARD)
                .put("link_card", new JSONObject().put("card", card));

        OpusParagraph paragraph = new OpusParagraph(para);

        assertTrue("Toy 卡片必须被解析成 LinkCard，而不是被当作未知类型丢弃",
                paragraph.content instanceof OpusParagraph.LinkCard);
        OpusParagraph.LinkCard link = (OpusParagraph.LinkCard) paragraph.content;
        assertEquals(OpusParagraph.LINK_CARD_TYPE_EVA3_TOY, link.linkCardType);
        assertEquals("鼠鼠好帮手", link.title);
        assertEquals("https://i0.hdslb.com/bfs/archive/toy.jpg", link.cover);
        assertEquals("https://m.bilibili.com/toy/shushu/index.html", link.jumpUrl);
        assertEquals("某UP · 12.3万游玩", link.desc);
        assertTrue(link.clickable());
    }

    @Test
    public void toyCardWithoutJumpUriIsNotClickable() throws Exception {
        JSONObject card = new JSONObject()
                .put("type", OpusParagraph.LINK_CARD_TYPE_EVA3_TOY)
                .put("eva3_toy", new JSONObject().put("info", new JSONObject()
                        .put("title", "无地址")
                        .put("poster", "https://i0.hdslb.com/bfs/archive/toy.jpg")));

        JSONObject para = new JSONObject()
                .put("para_type", OpusParagraph.TYPE_LINK_CARD)
                .put("link_card", new JSONObject().put("card", card));

        OpusParagraph paragraph = new OpusParagraph(para);

        assertTrue(paragraph.content instanceof OpusParagraph.LinkCard);
        OpusParagraph.LinkCard link = (OpusParagraph.LinkCard) paragraph.content;
        assertEquals("无地址", link.title);
        assertTrue(!link.clickable());
    }
}
