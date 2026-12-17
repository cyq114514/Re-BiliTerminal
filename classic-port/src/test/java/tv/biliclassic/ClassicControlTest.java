package tv.biliclassic;

import java.lang.reflect.Method;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import org.junit.Test;
import tv.biliclassic.api.PlayerApi;
import tv.biliclassic.model.Bangumi;
import tv.biliclassic.model.PlayerData;
import static org.junit.Assert.*;

/** Checks the host adapter AND the actual d91aa33 code materialized by this build. */
public final class ClassicControlTest {
    @Test public void onlyOfficialHttpsApiOriginsGetCookies() throws Exception {
        assertTrue(ClassicOrigins.credential(new URL("https://api.bilibili.com/x/player/wbi/playurl")));
        assertTrue(ClassicOrigins.credential(new URL("https://API.BILIBILI.COM:443/pgc/player/web/playurl")));
        for (String s : Arrays.asList("http://api.bilibili.com/", "https://user@api.bilibili.com/",
                "https://api.bilibili.com:8443/", "https://api.bilibili.com.evil.invalid/",
                "https://foo.bilivideo.com/", "https://www.bilibili.com/", "https://i0.hdslb.com/")) {
            assertFalse(s, ClassicOrigins.credential(new URL(s)));
        }
    }

    @Test public void neitherMediaNorApiCanRedirectOutsideAllowlist() throws Exception {
        for (String s : Arrays.asList("http://v.bilivideo.com/a", "https://127.0.0.1/",
                "https://[::1]/a", "https://bad..bilivideo.com/", "https://notbilivideo.com/",
                "https://user@cache.bilivideo.com/", "https://v.bilivideo.com@evil.invalid/",
                "file:///data/local/example", "https://v.bilivideo.com./")) {
            URL url = new URL(s);
            assertFalse(s, ClassicOrigins.media(url));
            assertFalse(s, ClassicOrigins.api(url));
        }
    }

    @Test public void customPortCdnIsPlayableWithoutCredentials() throws Exception {
        for (String s : Arrays.asList("https://edge.mountaintoys.cn:4483/v",
                "https://a.mcdn.bilivideo.cn:8082/v", "https://upos-sz-mirror.bilivideo.com/v")) {
            assertTrue(ClassicOrigins.media(new URL(s)));
            assertFalse(ClassicOrigins.credential(new URL(s)));
        }
        assertFalse(ClassicOrigins.media(new URL("https://api.bilibili.com/")));
    }

    @Test public void instrumentationIsRequiredBeforeLoopbackCanEverBeEnabled() throws Exception {
        assertThrows(SecurityException.class, () -> ClassicSession.loopbackFixture(null, 12345));
        assertFalse(ClassicSession.validMedia(new URL("http://127.0.0.1:12345/")));
        assertTrue(ClassicSession.readOnly());
    }

    @Test public void episodesUseExactIdNotArrayIndexOrHeading() {
        Bangumi series = new Bangumi();
        series.sectionList = new ArrayList<>();
        series.sectionList.add(null);
        Bangumi.Section section = new Bangumi.Section();
        series.sectionList.add(section);
        section.episodeList = new ArrayList<>();
        Bangumi.Episode heading = new Bangumi.Episode();
        heading.id = 80;
        heading.isDivider = true;
        Bangumi.Episode other = new Bangumi.Episode();
        other.id = 65;
        Bangumi.Episode target = new Bangumi.Episode();
        target.id = 80;
        target.cid = 4;
        section.episodeList.addAll(Arrays.asList(null, heading, other, target));
        assertSame(target, ClassicPlayback.findEpisode(series, 80));
        assertNull(ClassicPlayback.findEpisode(series, 1));
        assertNull(ClassicPlayback.findEpisode(null, 80));
    }

    @Test public void upstreamResumeOnlyAppliesToMatchingPartAndIsMilliseconds() {
        ClassicDetail detail = new ClassicDetail(null, null);
        PlayerData data = new PlayerData(PlayerData.TYPE_VIDEO);
        data.cidHistory = 2;
        data.progress = 64800;
        assertEquals(64800, detail.computeResumeMs(data, 2));
        assertEquals(0, detail.computeResumeMs(data, 1));
        assertEquals(0, detail.computeResumeMs(null, 2));
        data.progress = -1;
        assertEquals(0, detail.computeResumeMs(data, 2));
    }

    @Test public void sameVideoButDifferentQualityFormatOrPartNeverSharesPlayurl() throws Exception {
        Method key = PlayerApi.class.getDeclaredMethod("buildCacheKey", PlayerData.class, boolean.class);
        key.setAccessible(true);
        PlayerData data = new PlayerData(PlayerData.TYPE_VIDEO);
        data.aid = 123; data.cid = 124; data.qn = 80;
        assertEquals(1, SettingsActivity.getPlayStreamFormat());
        Object mp4 = key.invoke(null, data, false);
        Object dash = key.invoke(null, data, true);
        assertNotEquals(mp4, dash);
        data.qn = 64;
        assertNotEquals(dash, key.invoke(null, data, true));
        data.qn = 80; data.cid = 125;
        assertNotEquals(mp4, key.invoke(null, data, false));
        data.cid = 124; data.type = PlayerData.TYPE_BANGUMI;
        assertNotEquals(mp4, key.invoke(null, data, false));
    }
}
