package com.RobinNotBad.BiliClient.api;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 33, application = android.app.Application.class)
public class FavoriteAggregateDataTest {
    @Test
    public void capsTheOwnedFolderCatalogAndIgnoresDuplicateIds() throws Exception {
        JSONArray folders = new JSONArray().put(new JSONObject().put("id", 1));
        for (int id = 1; id <= 25; id++) folders.put(new JSONObject().put("id", id));
        FavoriteAggregateData.Catalog catalog = FavoriteAggregateData.catalog(new JSONObject().put("list", folders));
        assertEquals(FavoriteAggregateData.FOLDER_CAP, catalog.ids.size());
        assertEquals(Long.valueOf(FavoriteAggregateData.FOLDER_CAP), catalog.ids.get(catalog.ids.size() - 1));
        assertTrue(catalog.limited);
    }

    @Test
    public void deduplicatesCopiesAndUsesLatestKnownSaveTimeWithoutPreferringInvalidRows() throws Exception {
        Map<Long, FavoriteAggregateData.Item> merged = new LinkedHashMap<>();
        FavoriteAggregateData.merge(merged, parse("[{\"type\":2,\"id\":4,\"fav_time\":5,\"title\":\"Playable\"},"
                + "{\"type\":2,\"id\":7,\"fav_time\":12}]"));
        FavoriteAggregateData.merge(merged, parse("[{\"type\":21,\"id\":99,\"fav_time\":100},"
                + "{\"type\":2,\"id\":4,\"fav_time\":15,\"attr\":1,\"title\":\"Unavailable\"}]"));
        List<FavoriteAggregateData.Item> rows = FavoriteAggregateData.visible(merged);
        assertEquals(2, rows.size());
        assertEquals(4, rows.get(0).aid);
        assertEquals(15, rows.get(0).favoriteTime);
        assertFalse(rows.get(0).unavailable);
        assertEquals("Playable", rows.get(0).title);
    }

    @Test
    public void capsPaginationAndDoesNotTreatFilteredPageAsEnd() throws Exception {
        FavoriteAggregateData.Page page = parse("[{\"type\":21,\"id\":8},{\"type\":2,\"id\":0}]");
        assertTrue(page.rows.isEmpty());
        assertTrue(page.more);
        assertEquals(2, FavoriteAggregateData.nextPage(1, true));
        assertEquals(0, FavoriteAggregateData.nextPage(1, false));
        assertEquals(0, FavoriteAggregateData.nextPage(FavoriteAggregateData.PAGES_PER_FOLDER, true));
    }

    private static FavoriteAggregateData.Page parse(String rows) throws Exception {
        JSONObject result = new JSONObject().put("medias", new JSONArray(rows)).put("has_more", true);
        return FavoriteAggregateData.page(result);
    }
}
