package com.RobinNotBad.BiliClient.api;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, application = android.app.Application.class)
public class SubscriptionBrowseDataTest {
    @Test
    public void separatesFolderAndSeasonIdNamespacesAndMarksUnavailableRows() throws Exception {
        JSONObject data = new JSONObject("{\"has_more\":true,\"list\":["
                + "{\"id\":7,\"type\":11,\"title\":\"Folder\"},"
                + "{\"id\":7,\"type\":21,\"title\":\"Season\",\"state\":1},"
                + "{\"id\":0,\"type\":21},{\"id\":5,\"type\":99},null]}");
        SubscriptionBrowseData.Page parsed = SubscriptionBrowseData.parseList(data);
        assertEquals(2, parsed.items.size());
        assertNotEquals(parsed.items.get(0).key(), parsed.items.get(1).key());
        assertEquals(SubscriptionBrowseData.FOLDER, parsed.items.get(0).type);
        assertEquals(SubscriptionBrowseData.SEASON, parsed.items.get(1).type);
        assertFalse(parsed.items.get(0).unavailable);
        assertTrue(parsed.items.get(1).unavailable);
        assertTrue(parsed.hasMore);
    }

    @Test
    public void abortedOrMalformedRowsDoNotImplyEndOfAPage() throws Exception {
        JSONObject folder = new JSONObject("{\"has_more\":true,\"medias\":["
                + "{\"id\":10,\"type\":21},{\"id\":0,\"type\":2}]}");
        SubscriptionBrowseData.Page parsed = SubscriptionBrowseData.parseMedia(folder, SubscriptionBrowseData.FOLDER, 1);
        assertTrue(parsed.items.isEmpty());
        assertTrue(parsed.hasMore);
    }

    @Test
    public void seasonUsesTotalWhenAvailableAndRawCountWhenUnknown() throws Exception {
        JSONObject info = new JSONObject().put("media_count", 25);
        JSONArray medias = new JSONArray().put(new JSONObject().put("id", 5).put("bvid", "BVfixture"));
        JSONObject season = new JSONObject().put("info", info).put("medias", medias);
        SubscriptionBrowseData.Page first = SubscriptionBrowseData.parseMedia(season, SubscriptionBrowseData.SEASON, 1);
        assertEquals("BVfixture", first.items.get(0).bvid);
        assertTrue(first.hasMore);
        assertFalse(SubscriptionBrowseData.parseMedia(season, SubscriptionBrowseData.SEASON, 2).hasMore);
        season.remove("info");
        assertFalse(SubscriptionBrowseData.parseMedia(season, SubscriptionBrowseData.SEASON, 1).hasMore);
        for (int i = 1; i < SubscriptionBrowseData.PAGE_SIZE; i++) medias.put(JSONObject.NULL);
        assertTrue(SubscriptionBrowseData.parseMedia(season, SubscriptionBrowseData.SEASON, 1).hasMore);
    }

    @Test
    public void hardBoundsPagesEvenWhenServiceClaimsMore() {
        assertFalse(SubscriptionBrowseData.canRequest(0));
        assertTrue(SubscriptionBrowseData.canRequest(1));
        assertTrue(SubscriptionBrowseData.canRequest(SubscriptionBrowseData.MAX_PAGES));
        assertFalse(SubscriptionBrowseData.canRequest(SubscriptionBrowseData.MAX_PAGES + 1));
    }
}
