package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import okhttp3.FormBody;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Account-private relation list. Never record a response body, cookie, UID or form data. */
public final class BlacklistApi {
    private static final int PAGE_SIZE = 20;
    private static final String RELATION_ENDPOINT = "https://api.bilibili.com/x/relation/";

    private BlacklistApi() {}

    public static final class Page {
        public final List<UserInfo> users;
        public final boolean last;

        private Page(List<UserInfo> users, boolean last) {
            this.users = users;
            this.last = last;
        }
    }

    public static boolean isCurrent(long mid, long generation) {
        return mid > 0 && NetWorkUtil.getAccountGeneration() == generation
                && Long.toString(mid).equals(cookieMid(readCookie()));
    }

    private static String readCookie() {
        return SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, "");
    }

    private static String cookieMid(String cookie) {
        return NetWorkUtil.getInfoFromCookie("DedeUserID", cookie);
    }

    private static String checkedCookie(long mid, long generation) throws IOException {
        String cookie = readCookie();
        if (mid <= 0 || !Long.toString(mid).equals(cookieMid(cookie))
                || NetWorkUtil.getAccountGeneration() != generation
                || NetWorkUtil.getInfoFromCookie("SESSDATA", cookie).isEmpty()) {
            throw new IOException("会话已变更");
        }
        return cookie;
    }

    public static Page fetch(long mid, long generation, int page) throws Exception {
        String cookie = checkedCookie(mid, generation);
        final Request request = scopedRequest(RELATION_ENDPOINT + "blacks?pn=" + page + "&ps=" + PAGE_SIZE,
                cookie, generation).get().build();
        return parsePage(execute(request));
    }

    public static boolean unblock(long mid, long generation, long blockedMid) throws Exception {
        if (blockedMid <= 0 || blockedMid == mid) return false;
        String cookie = checkedCookie(mid, generation);
        String csrf = NetWorkUtil.getInfoFromCookie("bili_jct", cookie);
        if (csrf.isEmpty()) return false;
        // Same operation as UserInfoApi.blockUser(..., false), but cookie + CSRF are
        // bound to one account snapshot and this entry has no known re_src.
        FormBody body = new FormBody.Builder().add("fid", Long.toString(blockedMid))
                .add("act", "6").add("csrf", csrf).build();
        Request request = scopedRequest(RELATION_ENDPOINT + "modify", cookie, generation).post(body).build();
        return execute(request).optInt("code", -1) == 0;
    }

    private static Request.Builder scopedRequest(String url, String cookie, long generation) {
        Request.Builder builder = new Request.Builder().url(url).header("Cookie", cookie).tag(Long.class, generation);
        List<String> headers = NetWorkUtil.webHeadersWithoutCookie();
        for (int i = 0; i < headers.size(); i += 2) builder.header(headers.get(i), headers.get(i + 1));
        return builder;
    }

    private static JSONObject execute(Request request) throws IOException, JSONException {
        try (Response response = NetWorkUtil.getOkHttpInstance().newCall(request).execute()) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null) throw new IOException("黑名单请求失败");
            return new JSONObject(body.string());
        }
    }

    static Page parsePage(JSONObject root) throws JSONException {
        if (root.optInt("code", -1) != 0) throw new JSONException("黑名单请求失败");
        JSONObject data = root.getJSONObject("data");
        if (data.has("list") && data.isNull("list")) return new Page(new ArrayList<>(), true);
        JSONArray rows = data.getJSONArray("list");
        List<UserInfo> users = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || row.optLong("mid", 0) <= 0) continue;
            users.add(new UserInfo(row.optLong("mid"), row.optString("uname"), "",
                    "", 0, 0, 0, true, "", 0, "", row.optLong("mtime"), 0));
        }
        return new Page(users, rows.length() < PAGE_SIZE || users.isEmpty());
    }
}
