package com.RobinNotBad.BiliClient.hiwear;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import okhttp3.Authenticator;
import okhttp3.CookieJar;
import okhttp3.OkHttpClient;
import okhttp3.Response;

/** One wire exchange for each explicitly requested hop. No global or Bili transport changes. */
final class HiwearHttp {
    static OkHttpClient.Builder oneAttempt(OkHttpClient.Builder b,long seconds) {
        return b.cookieJar(CookieJar.NO_COOKIES).authenticator(Authenticator.NONE)
                .proxyAuthenticator(Authenticator.NONE).followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).callTimeout(seconds,TimeUnit.SECONDS)
                .addNetworkInterceptor(chain->{
                    Response response=chain.proceed(chain.request());
                    // OkHttp 3.12's HTTP 503 Retry-After: 0 follow-up ignores connection retryOff.
                    if(response.code()==503 || response.code()==408) {
                        response.close();
                        throw new IOException("HiWear 请求暂不可用");
                    }
                    return response;
                });
    }
}
