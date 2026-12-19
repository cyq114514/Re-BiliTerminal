package com.RobinNotBad.BiliClient.api;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Authenticator;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Private relation traffic must never follow redirects or resend a confirmed write. */
final class BlacklistTransport {
    static final String API_HOST = "api.bilibili.com";
    static final String LIST_PATH = "/x/relation/blacks";
    static final String UNBLOCK_PATH = "/x/relation/modify";

    interface CurrentAccount { boolean matches(long mid, long generation); }

    static final class Scope {
        final long mid, generation;
        final AtomicBoolean writeSent = new AtomicBoolean();

        Scope(long mid, long generation) {
            this.mid = mid;
            this.generation = generation;
        }
    }

    private BlacklistTransport() {}

    static OkHttpClient build(OkHttpClient.Builder builder, CurrentAccount accounts) {
        return builder.followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .authenticator(Authenticator.NONE)
                .proxyAuthenticator(Authenticator.NONE)
                .cookieJar(CookieJar.NO_COOKIES)
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(16, TimeUnit.SECONDS)
                // Validate before dialing and again before each wire attempt.
                .addInterceptor(chain -> {
                    requireCurrent(chain.request(), accounts);
                    return chain.proceed(chain.request());
                })
                .addNetworkInterceptor(wireGuard(accounts))
                .build();
    }

    static Interceptor wireGuard(CurrentAccount accounts) {
        return chain -> {
            Request request = chain.request();
            Scope scope = requireCurrent(request, accounts);
            // OkHttp can internally follow a 503 Retry-After: 0 even with connection retries off.
            if ("POST".equals(request.method()) && !scope.writeSent.compareAndSet(false, true)) {
                throw new IOException("不重复发送解除拉黑请求");
            }
            return chain.proceed(request);
        };
    }

    private static Scope requireCurrent(Request request, CurrentAccount accounts) throws IOException {
        Scope scope = request.tag(Scope.class);
        if (scope == null || !allowed(request) || !accounts.matches(scope.mid, scope.generation)) {
            throw new IOException("会话已变更或黑名单请求无效");
        }
        return scope;
    }

    private static boolean allowed(Request request) {
        HttpUrl url = request.url();
        if (!url.isHttps() || !API_HOST.equals(url.host()) || url.port() != 443) return false;
        return "GET".equals(request.method()) && LIST_PATH.equals(url.encodedPath())
                || "POST".equals(request.method()) && UNBLOCK_PATH.equals(url.encodedPath());
    }
}
