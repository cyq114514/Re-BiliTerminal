package com.RobinNotBad.BiliClient.api;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

@RunWith(RobolectricTestRunner.class)
public class FollowVideoFeedTest {
    private static JSONObject reply(Object more, Object cursor, JSONArray rows) throws JSONException {
        return new JSONObject().put("code", 0).put("data", new JSONObject()
                .put("has_more", more).put("offset", cursor).put("items", rows));
    }

    private static JSONObject item(String type, String id, String title, Object ad) throws JSONException {
        JSONObject archive = new JSONObject().put("bvid", id).put("title", title)
                .put("ad_info", ad).put("duration_text", "01:02:03").put("aid", 3);
        return new JSONObject().put("type", type).put("modules", new JSONObject()
                .put("module_author", new JSONObject().put("name", "Synthetic").put("mid", 2))
                .put("module_dynamic", new JSONObject().put("major", new JSONObject().put("archive", archive))));
    }

    @Test public void keepsOnlyDirectValidNonAdVideosInOriginalOrder() throws JSONException {
        JSONArray rows = new JSONArray()
                .put(item("DYNAMIC_TYPE_AV", "BV1", "First", new JSONObject()))
                .put(item("DYNAMIC_TYPE_FORWARD", "BV2", "Repost", JSONObject.NULL))
                .put(item("DYNAMIC_TYPE_AV", "BV3", "Sponsor", new JSONObject().put("ad", true)))
                .put(item("DYNAMIC_TYPE_PGC", "BV4", "Series", JSONObject.NULL))
                .put(item("DYNAMIC_TYPE_AV", "", "Broken", JSONObject.NULL))
                .put(item("DYNAMIC_TYPE_AV", "BV5", "Second", JSONObject.NULL));
        FollowVideoFeed.Page page = FollowVideoFeed.parse(reply(1, "next-cursor", rows), null);
        assertEquals("next-cursor", page.next);
        assertEquals(2, page.cards.size());
        assertEquals("BV1", page.cards.get(0).bvid);
        assertEquals("BV5", page.cards.get(1).bvid);
        assertEquals("Synthetic", page.cards.get(0).upName);
        assertEquals(3723, page.cards.get(0).duration);
    }

    @Test public void missingOrStalledCursorNeverRepeatsPage() throws JSONException {
        JSONArray empty = new JSONArray();
        assertNull(FollowVideoFeed.parse(reply(true, "same", empty), "same").next);
        assertNull(FollowVideoFeed.parse(reply(true, JSONObject.NULL, empty), null).next);
        assertNull(FollowVideoFeed.parse(reply(false, "some", empty), null).next);
    }

    @Test public void durationRejectsInvalidComponentsAndOverflow() {
        assertEquals(0, FollowVideoFeed.parseDuration("1:75"));
        assertEquals(0, FollowVideoFeed.parseDuration("-90"));
        assertEquals(0, FollowVideoFeed.parseDuration("99999999:01:01"));
        assertEquals(62, FollowVideoFeed.parseDuration("1:02"));
    }

    @Test(expected = JSONException.class)
    public void authErrorsAreNotEmptyPages() throws JSONException {
        FollowVideoFeed.parse(new JSONObject().put("code", -101), null);
    }
}
