package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

/** Dedicated GETs: all-folder browsing neither mutates collections nor reads arbitrary owners. */
public final class FavoriteAggregateApi {
    private static final String ROOT = "https://api.bilibili.com";

    private FavoriteAggregateApi() {}

    public static FavoriteAggregateData.Catalog listOwnFolders(long owner, long generation)
            throws IOException, JSONException {
        if (owner <= 0) throw new IOException("Invalid account");
        NetWorkUtil.FormData query = new NetWorkUtil.FormData().setUrlParam(true)
                .put("up_mid", owner).put("pn", 1).put("ps", FavoriteAggregateData.PAGE_SIZE);
        return FavoriteAggregateData.catalog(get("/x/v3/fav/folder/created/list", query, owner, generation));
    }

    public static FavoriteAggregateData.Page listVideos(long owner, long generation, long mediaId, int page)
            throws IOException, JSONException {
        if (mediaId <= 0 || page < 1 || page > FavoriteAggregateData.PAGES_PER_FOLDER) {
            throw new IOException("Invalid favorite page");
        }
        NetWorkUtil.FormData query = new NetWorkUtil.FormData().setUrlParam(true)
                .put("media_id", mediaId).put("pn", page).put("ps", FavoriteAggregateData.PAGE_SIZE)
                .put("keyword", "").put("order", "mtime").put("type", 0).put("tid", 0).put("platform", "web");
        return FavoriteAggregateData.page(get("/x/v3/fav/resource/list", query, owner, generation));
    }

    private static JSONObject get(String path, NetWorkUtil.FormData query, long owner, long generation) throws JSONException, IOException {
        JSONObject response = NetWorkUtil.getJsonForReadAccount(ROOT + path + query, owner, generation, 2);
        JSONObject data = response.optJSONObject("data");
        if (response.optInt("code", -1) != 0 || data == null) throw new IOException("Favorites unavailable");
        return data;
    }
}
