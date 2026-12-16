package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.CookieJar;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.ResponseBody;

/** Guest-only request to the fixed first-party live API; no login headers or redirects. */
public final class LiveGuardRankApi {
    private static final int MAX_RESPONSE = 256 * 1024;

    private static OkHttpClient anonymousClient;

    private static synchronized OkHttpClient client() {
        if (anonymousClient == null) {
            anonymousClient = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
                    .cookieJar(CookieJar.NO_COOKIES)
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .retryOnConnectionFailure(false)
                    .connectTimeout(5, TimeUnit.SECONDS)
                    .readTimeout(5, TimeUnit.SECONDS)
                    .callTimeout(8, TimeUnit.SECONDS)
                    .build();
        }
        return anonymousClient;
    }

    private LiveGuardRankApi() {}

    public static Call firstPage(long room, long anchor) {
        return client().newCall(new Request.Builder()
                .url(LiveGuardRank.firstPageUrl(room, anchor))
                .header("Accept", "application/json")
                .get()
                .build());
    }

    public static List<LiveGuardRank.Entry> read(ResponseBody body) throws IOException {
        if (body == null || body.contentLength() > MAX_RESPONSE) throw new IOException("Invalid ranking size");
        try (InputStream input = body.byteStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            int total = 0;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > MAX_RESPONSE) throw new IOException("Invalid ranking size");
                output.write(buffer, 0, count);
            }
            return LiveGuardRank.parse(output.toString("UTF-8"));
        }
    }
}
