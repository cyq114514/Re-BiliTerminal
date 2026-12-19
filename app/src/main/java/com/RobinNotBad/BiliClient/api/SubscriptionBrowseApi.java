package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;

/** GET-only integration for "My subscriptions"; never writes favorites or subscription state. */
public final class SubscriptionBrowseApi {
    private static final String HOST = "https://api.bilibili.com";

    private SubscriptionBrowseApi() {}

    public static SubscriptionBrowseData.Page readPage(long mid, long generation, int type, long id, int page)
            throws IOException, JSONException {
        if (mid <= 0 || !SubscriptionBrowseData.canRequest(page)) throw new IOException("Invalid page");
        NetWorkUtil.FormData query = new NetWorkUtil.FormData().setUrlParam(true)
                .put("pn", page).put("ps", SubscriptionBrowseData.PAGE_SIZE).put("platform", "web");
        String path;
        if (type == 0) {
            path = "/x/v3/fav/folder/collected/list";
            query.put("up_mid", mid);
        } else if (type == SubscriptionBrowseData.SEASON && id > 0) {
            path = "/x/space/fav/season/list";
            query.put("season_id", id);
        } else if (type == SubscriptionBrowseData.FOLDER && id > 0) {
            path = "/x/v3/fav/resource/list";
            query.put("media_id", id).put("order", "mtime").put("type", 0).put("tid", 0).put("keyword", "");
        } else {
            throw new IOException("Unsupported subscription type");
        }
        JSONObject response = NetWorkUtil.getJsonForReadAccount(HOST + path + query, mid, generation, 2);
        JSONObject data = response.optJSONObject("data");
        if (response.optInt("code", -1) != 0 || data == null) {
            throw new IOException("Subscription page unavailable");
        }
        return type == 0 ? SubscriptionBrowseData.parseList(data)
                : SubscriptionBrowseData.parseMedia(data, type, page);
    }
}
