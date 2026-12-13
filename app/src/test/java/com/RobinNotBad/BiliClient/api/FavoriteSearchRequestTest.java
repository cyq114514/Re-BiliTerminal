package com.RobinNotBad.BiliClient.api;

import org.junit.Test;

import java.net.URI;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;

public class FavoriteSearchRequestTest {
    @Test
    public void preservesFolderSortAndPageAndEncodesKeyword() throws Exception {
        URI url = URI.create(FavoriteApi.folderVideosUrl(20261213L, 4, FavoriteApi.ORDER_VIEW, "观影 & 咖啡 +"));
        Map<String, String> query = parse(url);
        assertEquals("/x/v3/fav/resource/list", url.getPath());
        assertEquals("20261213", query.get("media_id"));
        assertEquals("4", query.get("pn"));
        assertEquals("view", query.get("order"));
        assertEquals("观影 & 咖啡 +", query.get("keyword"));
        assertEquals("web", query.get("platform"));
    }

    @Test
    public void clearKeepsExistingRequestShape() throws Exception {
        URI url = URI.create(FavoriteApi.folderVideosUrl(42, 1, FavoriteApi.ORDER_FAV_TIME, ""));
        Map<String, String> query = parse(url);
        assertEquals("", query.get("keyword"));
        assertEquals("mtime", query.get("order"));
        assertEquals("1", query.get("pn"));
    }

    private static Map<String, String> parse(URI url) throws Exception {
        Map<String, String> query = new HashMap<>();
        for (String part : url.getRawQuery().split("&")) {
            String[] keyValue = part.split("=", 2);
            query.put(keyValue[0], URLDecoder.decode(keyValue[1], "UTF-8"));
        }
        return query;
    }
}
