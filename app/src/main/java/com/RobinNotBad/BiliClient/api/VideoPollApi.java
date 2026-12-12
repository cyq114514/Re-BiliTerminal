package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.model.VideoPoll;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.ProtobufParser;

import java.io.IOException;
import java.util.List;

import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSource;

public final class VideoPollApi {
    private static final long MAX_RESPONSE_BYTES = 1024L * 1024;

    private VideoPollApi() {}

    /** Public read-only requests, without forwarding this app's login session. */
    public static List<VideoPoll> get(long aid, long cid) throws IOException {
        String url = "https://api.bilibili.com/x/v2/dm/web/view?type=1&oid=" + cid + "&pid=" + aid;
        try (Response response = NetWorkUtil.get(url, NetWorkUtil.webHeadersWithoutCookie())) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null) throw new IOException("No video command response");
            BufferedSource source = body.source();
            if (source.request(MAX_RESPONSE_BYTES + 1)) throw new IOException("Video command response too large");
            return ProtobufParser.parseVideoPolls(source.readByteArray());
        }
    }
}
