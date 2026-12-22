package com.RobinNotBad.BiliClient.api;

import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** 仅为 AU 歌词服务的匿名文本读取；不继承账号请求头、Cookie 拦截器或自动跳转。 */
final class AudioLyricCdn {
    private AudioLyricCdn() {}
    static final int MAX_BYTES = 256 * 1024;
    private static final int MAX_REDIRECTS = 2;

    private static final class Client {
        static final OkHttpClient INSTANCE = anonymousClient(NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder()));
    }

    static OkHttpClient anonymousClient(OkHttpClient.Builder builder) {
        return builder.followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).cookieJar(CookieJar.NO_COOKIES)
                .authenticator(okhttp3.Authenticator.NONE).proxyAuthenticator(okhttp3.Authenticator.NONE)
                .build();
    }

    static String fetch(String raw) throws IOException {
        return fetch(raw, request -> Client.INSTANCE.newCall(request));
    }

    static String fetch(String raw, Call.Factory calls) throws IOException {
        HttpUrl url = raw == null ? null : HttpUrl.parse(raw);
        // 旧版歌单返回明文形式的 i0.hdslb.com/bfs/music/...，仅就地升级，不发 HTTP。
        if (url != null && !url.isHttps() && url.port() == 80 && url.host().equals("i0.hdslb.com")
                && url.encodedPath().startsWith("/bfs/music/"))
            url = url.newBuilder().scheme("https").port(443).build();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            AudioApi.checkLyricInterrupted();
            if (url == null || !url.isHttps() || url.port() != 443 || url.fragment() != null
                    || !url.username().isEmpty() || !url.password().isEmpty()
                    || !url.host().endsWith(".hdslb.com")) return "";
            // 每一跳重新构造裸 GET。CDN Set-Cookie 不参与本次或后续的账号请求。
            Call call = calls.newCall(new Request.Builder().url(url).build());
            call.timeout().deadlineNanoTime(deadline);
            if (System.nanoTime() >= deadline) return "";
            try (Response response = call.execute()) {
                if (response.isRedirect()) {
                    String location = response.header("Location");
                    url = location == null ? null : url.resolve(location);
                    continue;
                }
                ResponseBody body = response.body();
                if (!response.isSuccessful() || body == null || body.contentLength() > MAX_BYTES) return "";
                // chunked 和 gzip 即使没有可信 Content-Length，也不得无限读入内存。
                if (body.source().request(MAX_BYTES + 1L)) return "";
                return body.string();
            }
        }
        return "";
    }
}
