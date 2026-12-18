package com.RobinNotBad.BiliClient.source.resolve;

import com.RobinNotBad.BiliClient.source.net.SourceHttp;
import org.junit.Test;

import java.nio.charset.Charset;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class MediaResolverRelativeUrlTest {
    private static final String ORIGINAL = "https://origin.example.test/play?id=1";
    private static final String FINAL = "https://delivery.example.test/show/page/index.html";
    private static final MediaRule RULE = new DefaultMediaRule("", "");

    private static SourceHttp.Response html(String finalUrl, String html) {
        SourceHttp.Response response = new SourceHttp.Response();
        response.contentType = "text/html; charset=UTF-8";
        response.code = 200;
        response.finalUrl = finalUrl;
        response.body = html.getBytes(Charset.forName("UTF-8"));
        return response;
    }

    @Test public void resolvesMediaRelativeToFinalResponseDirectory() {
        SourceHttp.Response page = html(FINAL,
                "<video src=\"../media/episode.mp4?part=1&amp;token=fixture\"></video>");
        assertEquals("https://delivery.example.test/show/media/episode.mp4?part=1&token=fixture",
                MediaResolver.scanResponse(page, ORIGINAL, RULE).mediaUrl);
    }

    @Test public void resolvesRootMediaOnFinalResponseHost() {
        SourceHttp.Response page = html(FINAL, "<source src=\"/media/one.m3u8\">");
        assertEquals("https://delivery.example.test/media/one.m3u8",
                MediaResolver.scanResponse(page, ORIGINAL, RULE).mediaUrl);
    }

    @Test public void resolvesDirectoryMediaWithoutLeadingDotOrSlash() {
        SourceHttp.Response page = html(FINAL, "<video src=\"media/one.mp4\"></video>");
        assertEquals("https://delivery.example.test/show/page/media/one.mp4",
                MediaResolver.scanResponse(page, ORIGINAL, RULE).mediaUrl);
    }

    @Test public void leavesAbsoluteMediaUnchangedAndDoesNotTurnHtmlIntoMedia() {
        SourceHttp.Response page = html(FINAL,
                "<a href=\"player.html?test=video.mp4\"></a><img src=\"../noise.mp4\">"
                + "<source src=\"https://media.example.test/archive/one.mp4\">");
        HtmlVideoScanner.Result result = MediaResolver.scanResponse(page, ORIGINAL, RULE);
        assertEquals("https://media.example.test/archive/one.mp4", result.mediaUrl);
        assertTrue(result.nestedUrls.isEmpty());
    }

    @Test public void noRelativeResultForUnsupportedMediaSchemeOrNonHttpsResponseBase() {
        SourceHttp.Response html = html(FINAL, "<video src=\"blob:one.mp4\"></video>");
        assertTrue(MediaResolver.scanResponse(html, ORIGINAL, RULE).mediaUrl.isEmpty());
        SourceHttp.Response unsupportedPage = html("http://delivery.example.test/show/index.html",
                "<video src=\"media/one.mp4\"></video>");
        assertTrue(MediaResolver.scanResponse(unsupportedPage, ORIGINAL, RULE).mediaUrl.isEmpty());
    }
}
