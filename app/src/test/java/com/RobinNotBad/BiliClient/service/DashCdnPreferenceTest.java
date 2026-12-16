package com.RobinNotBad.BiliClient.service;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import okhttp3.HttpUrl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public class DashCdnPreferenceTest {
    private static HttpUrl url(String url) {
        return Objects.requireNonNull(HttpUrl.parse(url));
    }

    @Test
    public void sortsTrustedMcdnAfterConventionalWithoutRewritingSignedUrls() {
        HttpUrl mcdn = url("https://upos-a.bilivideo.com/f?os=mcdn&signed=x%2Bz");
        HttpUrl conventional = url("https://upos-a.bilivideo.com/f?os=cos");
        HttpUrl other = url("https://upos-b.bilivideo.com/f?os=cos");
        HttpUrl foreign = url("https://cdn.example.com/f");
        List<HttpUrl> urls = new ArrayList<>(Arrays.asList(mcdn, conventional, other, foreign));

        DashPlaybackProxy.preferNonMcdn(urls);

        assertEquals(Arrays.asList(conventional, other, mcdn, foreign), urls);
        assertSame(mcdn, urls.get(2));
    }

    @Test
    public void hedgeSkipsDuplicateHostWhenPossibleButKeepsOneBackup() {
        HttpUrl a = url("https://upos-a.bilivideo.com/f?sig=1");
        HttpUrl sameHost = url("https://upos-a.bilivideo.com/f?sig=2");
        HttpUrl other = url("https://upos-b.bilivideo.com/f?sig=3");
        assertEquals(2, DashPlaybackProxy.hedgeBackupIndex(Arrays.asList(a, sameHost, other)));
        assertEquals(1, DashPlaybackProxy.hedgeBackupIndex(Arrays.asList(a, sameHost)));
        assertEquals(-1, DashPlaybackProxy.hedgeBackupIndex(Collections.singletonList(a)));
    }
}
