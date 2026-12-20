package com.RobinNotBad.BiliClient.source.resolve;

import com.RobinNotBad.BiliClient.source.animeko.AnimekoMediaRule;
import com.RobinNotBad.BiliClient.source.animeko.AnimekoSelectorConfig;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

// MacCmsPlayer uses Android JSONObject, which the plain JVM android.jar stubs cannot parse.
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, application = android.app.Application.class)
public class DeclaredMediaTest {
    private static final String ROOT = "https://fixture.example";
    private static final String PAGE = ROOT + "/show/page";
    private final MediaRule rule = new AnimekoMediaRule(new AnimekoSelectorConfig());

    private String scan(String html) {
        return HtmlVideoScanner.scan(html, PAGE, rule).mediaUrl;
    }

    @Test public void boundedAlternativesExcludeArbitraryLinksAndDuplicates() {
        HtmlVideoScanner.Result out = HtmlVideoScanner.scan("<a href='/other.m3u8'>link</a>"
                + "<video src='/main.mp4'><source src='/a.m3u8'><source src='/a.m3u8'>"
                + "<source src='/b.m3u8'><source src='/c.mp4'><source src='/d.flv'>", PAGE, rule);
        assertEquals(java.util.Arrays.asList(ROOT+"/a.m3u8",ROOT+"/b.m3u8",ROOT+"/main.mp4"), out.declared);
        assertEquals(out.declared.get(0), out.mediaUrl);
    }

    @Test public void resolvesBaseAndDecodesAttributesOnlyOnce() {
        assertEquals(ROOT + "/vod/main.m3u8?a=%2B+%26&b=2&amp;c=3", scan(
                "<base href='../vod/'><video><source src='main.m3u8?a=%2B+%26&#x26;b=2&amp;amp;c=3'></video>"));
        assertEquals(ROOT + "/show/v.m3u8?x=1&y=2", scan("<video src='v.m3u8?x=1&#038;y=2'>"));
    }

    @Test public void foreignUnsafeAndCredentialedBasesCannotRedirectTheRequest() {
        for (String base : new String[]{"https://elsewhere.example/", ROOT + ":444/",
                "http://fixture.example/", "https://127.0.0.1/", "https://user@fixture.example/p/"}) {
            assertEquals(ROOT + "/show/main.m3u8", scan("<base href='" + base + "'><video src='main.m3u8'>"));
        }
        assertEquals("", scan("<video src='blob:one.mp4'>"));
        assertEquals("", scan("<source src='https://127.0.0.1/a.m3u8'>"));
    }

    @Test public void explicitPlayerThenDeclaredMediaThenFallback() {
        String links = "<a href='/old.m3u8'>old</a><video src='/current.mp4'>";
        assertEquals(ROOT + "/current.mp4", scan(links));
        assertEquals(ROOT + "/chosen.m3u8", scan(links + "<source src='/chosen.m3u8'>"));
        assertEquals(ROOT + "/configured.m3u8", scan(links
                + "<script>var player_aaaa={\"url\":\"https://fixture.example/configured.m3u8\"};</script>"));
        assertEquals(ROOT + "/old.m3u8", scan("<a href='/old.m3u8'>fallback</a><video src='blob:none'>"));
        AnimekoSelectorConfig config = new AnimekoSelectorConfig();
        config.search.matchVideo.matchVideoUrl = "m3u8";
        assertEquals(ROOT + "/old.m3u8", HtmlVideoScanner.scan(links, PAGE, new AnimekoMediaRule(config)).mediaUrl);
    }
}
