package com.RobinNotBad.BiliClient.source.resolve;

import com.RobinNotBad.BiliClient.source.animeko.AnimekoSelectorSource;
import com.RobinNotBad.BiliClient.source.model.SourceInfo;
import com.google.gson.JsonObject;

import org.junit.Test;

import static org.junit.Assert.*;

public class AnimekoEpisodeMediaTest {
    private static final String PAGE = "https://fixture.example/watch";
    private static final String MEDIA = "https://fixture.example/vip/index.m3u8?key=fixture";
    // v1.5.2 内置订阅中的嵌套页表达式，按覆盖安装保留的 rawConfig 重新构造源。
    private static final String NESTED = "^.+(m3u8|vip|xigua\\.php).+\\?";

    private static MediaRule rule(String nested, String video) {
        JsonObject match = new JsonObject();
        match.addProperty("enableNestedUrl", true);
        match.addProperty("matchNestedUrl", nested);
        if (video != null) match.addProperty("matchVideoUrl", video);
        JsonObject search = new JsonObject();
        search.add("matchVideo", match);
        JsonObject arguments = new JsonObject();
        arguments.add("searchConfig", search);
        JsonObject raw = new JsonObject();
        raw.add("arguments", arguments);
        SourceInfo info = new SourceInfo();
        info.rawConfig = raw.toString();
        return new AnimekoSelectorSource(info).mediaRule();
    }

    @Test public void oldNestedPatternDoesNotSwallowSignedMedia() {
        MediaRule rule = rule(NESTED, "m3u8");
        HtmlVideoScanner.Result result = HtmlVideoScanner.scan(
                "<video src='" + MEDIA + "'></video>", PAGE, rule);
        assertEquals(MEDIA, result.mediaUrl);
        assertTrue(result.nestedUrls.isEmpty());
        assertTrue(MediaResolver.isEpisodeMedia(MEDIA, rule));
        assertTrue(MediaResolver.isEpisodeMedia("https://fixture.example/one.m3u8", rule));
    }

    @Test public void realPlayerPageRemainsNestedAndEmptyPageRemainsEmpty() {
        MediaRule rule = rule(NESTED, "m3u8");
        String page = "https://fixture.example/vip/player.php?v=one.m3u8";
        assertTrue(rule.isNestedPage(page));
        assertNull(rule.matchVideo(page));
        assertFalse(MediaResolver.isEpisodeMedia(page, rule));
        assertTrue(HtmlVideoScanner.scan("", PAGE, rule).mediaUrl.isEmpty());
    }

    @Test public void respectsCustomRulesAndGuards() {
        assertFalse(MediaResolver.isEpisodeMedia(MEDIA, rule("vip", "m3u8")));
        assertFalse(MediaResolver.isEpisodeMedia(MEDIA, rule(NESTED, "mp4")));
        assertFalse(MediaResolver.isEpisodeMedia(MEDIA, rule(NESTED, "")));
        assertFalse(MediaResolver.isEpisodeMedia(MEDIA, rule(NESTED, "[")));
        assertTrue(MediaResolver.isEpisodeMedia(MEDIA, rule(NESTED, null)));
        MediaRule rule = rule(NESTED, "m3u8");
        assertFalse(MediaResolver.isEpisodeMedia("https://127.0.0.1/one.m3u8", rule));
        assertFalse(MediaResolver.isEpisodeMedia("http://fixture.example/one.m3u8", rule));
        assertNull(rule.matchVideo("https://localhost/vip/index.m3u8?key=fixture"));
    }
}
