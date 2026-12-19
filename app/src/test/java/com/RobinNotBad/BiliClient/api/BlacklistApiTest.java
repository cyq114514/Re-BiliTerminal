package com.RobinNotBad.BiliClient.api;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
public class BlacklistApiTest {
    private static JSONObject reply(JSONArray rows) throws JSONException {
        return new JSONObject().put("code", 0).put("data", new JSONObject().put("list", rows));
    }

    @Test public void emptyAndShortPagesEndPagination() throws JSONException {
        assertTrue(BlacklistApi.parsePage(reply(new JSONArray())).last);
        assertTrue(BlacklistApi.parsePage(new JSONObject("{\"code\":0,\"data\":{\"list\":null}}")).last);
        BlacklistApi.Page shortPage = BlacklistApi.parsePage(reply(new JSONArray()
                .put(new JSONObject().put("mid", 101L).put("uname", "Synthetic name")
                        .put("face", "https://example.invalid/avatar.png"))));
        assertEquals(1, shortPage.users.size());
        assertEquals(101L, shortPage.users.get(0).mid);
        assertEquals("Synthetic name", shortPage.users.get(0).name);
        assertTrue(shortPage.users.get(0).avatar.isEmpty()); // No fetch or disk image cache.
        assertTrue(shortPage.last);
    }

    @Test public void fullPageHasMoreAndMalformedRowsAreSkipped() throws JSONException {
        JSONArray rows = new JSONArray();
        for (int id = 1; id < 20; id++) rows.put(new JSONObject().put("mid", id));
        rows.put(new JSONObject().put("mid", -1));
        BlacklistApi.Page page = BlacklistApi.parsePage(reply(rows));
        assertFalse(page.last);
        assertEquals(19, page.users.size());
    }

    @Test(expected = JSONException.class)
    public void entirelyMalformedNonemptyRowsAreNotAnEmptyBlacklist() throws JSONException {
        BlacklistApi.parsePage(reply(new JSONArray().put(new JSONObject().put("mid", -1))));
    }

    @Test(expected = JSONException.class)
    public void serviceRejectionIsNotAnEmptyList() throws JSONException {
        BlacklistApi.parsePage(new JSONObject("{\"code\":-101}"));
    }

    @Test(expected = JSONException.class)
    public void missingListIsNotReportedAsEmpty() throws JSONException {
        BlacklistApi.parsePage(new JSONObject("{\"code\":0,\"data\":{}}"));
    }
}
