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
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Account-private list and explicitly confirmed unblock. Do not record response bodies or credentials. */
public final class BlacklistApi {
    private static final int PAGE_SIZE = 20;
    public static final int MAX_PAGES = 500;

    private BlacklistApi() {}

    /** Separate from the shared media redirect and Cookie write-back interceptors. */
    private static final class Client {
        static final OkHttpClient INSTANCE = BlacklistTransport.build(
                NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder()), BlacklistApi::isCurrent);
    }

    public static final class Page {
        public final List<UserInfo> users;
        public final boolean last;

        private Page(List<UserInfo> users, boolean last) {
            this.users = users;
            this.last = last;
        }
    }

    public static boolean isCurrent(long mid, long generation) {
        synchronized (NetWorkUtil.class) {
            return matches(readCookie(), mid, generation);
        }
    }

    private static String readCookie() {
        return SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, "");
    }

    private static boolean matches(String cookie, long mid, long generation) {
        return mid > 0 && generation == NetWorkUtil.getAccountGeneration()
                && Long.toString(mid).equals(NetWorkUtil.getInfoFromCookie("DedeUserID", cookie))
                && !NetWorkUtil.getInfoFromCookie("SESSDATA", cookie).isEmpty();
    }

    private static String checkedCookie(long mid, long generation) throws IOException {
        synchronized (NetWorkUtil.class) {
            String cookie = readCookie();
            if (!matches(cookie, mid, generation)) throw new IOException("会话已变更");
            return cookie;
        }
    }

    public static Page fetch(long mid, long generation, int page) throws IOException, JSONException {
        if (page < 1 || page > MAX_PAGES) throw new IOException("无效页码");
        String cookie = checkedCookie(mid, generation);
        HttpUrl url = endpoint(BlacklistTransport.LIST_PATH)
                .addQueryParameter("pn", Integer.toString(page))
                .addQueryParameter("ps", Integer.toString(PAGE_SIZE)).build();
        Request request = scopedRequest(url, cookie, mid, generation).get().build();
        return parsePage(execute(request, mid, generation));
    }

    public static boolean unblock(long mid, long generation, long blockedMid) throws IOException, JSONException {
        if (blockedMid <= 0 || blockedMid == mid) return false;
        String cookie = checkedCookie(mid, generation);
        String csrf = NetWorkUtil.getInfoFromCookie("bili_jct", cookie);
        if (csrf.isEmpty()) return false;
        // Same operation and form shape as UserInfoApi.blockUser(..., false).
        FormBody body = new FormBody.Builder().add("fid", Long.toString(blockedMid))
                .add("act", "6").add("re_src", "11").add("csrf", csrf).build();
        Request request = scopedRequest(endpoint(BlacklistTransport.UNBLOCK_PATH).build(),
                cookie, mid, generation).post(body).build();
        return execute(request, mid, generation).optInt("code", -1) == 0;
    }

    private static HttpUrl.Builder endpoint(String path) {
        return new HttpUrl.Builder().scheme("https").host(BlacklistTransport.API_HOST).encodedPath(path);
    }

    private static Request.Builder scopedRequest(HttpUrl url, String cookie, long mid, long generation) {
        Request.Builder builder = new Request.Builder().url(url).header("Cookie", cookie)
                .tag(BlacklistTransport.Scope.class, new BlacklistTransport.Scope(mid, generation));
        List<String> headers = NetWorkUtil.webHeadersWithoutCookie();
        for (int i = 0; i < headers.size(); i += 2) builder.header(headers.get(i), headers.get(i + 1));
        return builder;
    }

    private static JSONObject execute(Request request, long mid, long generation) throws IOException, JSONException {
        try (Response response = Client.INSTANCE.newCall(request).execute()) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null) throw new IOException("黑名单请求失败");
            if (!isCurrent(mid, generation)) throw new IOException("会话已变更");
            String text = body.string();
            if (!isCurrent(mid, generation)) throw new IOException("会话已变更");
            return new JSONObject(text);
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
        if (rows.length() > 0 && users.isEmpty()) throw new JSONException("黑名单数据无法读取");
        return new Page(users, rows.length() < PAGE_SIZE);
    }
}
