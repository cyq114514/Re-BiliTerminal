package com.RobinNotBad.BiliClient.util;

import java.io.IOException;

import okhttp3.Interceptor;
import okhttp3.Request;
import okhttp3.Response;

/**
 * HTTP 追踪拦截器（最外层应用拦截器）。
 *
 * <p>关闭时只做一次 volatile 布尔判断后直接 {@code chain.proceed}，不分配任何对象、
 * 不读 body、不改变任何请求/响应/重试/跟跳行为。
 *
 * <p>放到最外层，看到的是重定向循环与重试后的最终响应；跟跳次数/链路由
 * {@link NetWorkUtil} 的重定向拦截器写入同一个 {@link HttpTrace.Attempt}。
 */
public final class HttpTraceInterceptor implements Interceptor {

    private final String defaultType;

    public HttpTraceInterceptor() {
        this(null);
    }

    public HttpTraceInterceptor(String defaultType) {
        this.defaultType = defaultType;
    }

    @Override
    public Response intercept(Chain chain) throws IOException {
        if (!NetWorkUtil.HTTP_TRACE) return chain.proceed(chain.request());

        Request original = chain.request();
        HttpTrace.Attempt attempt = original.tag(HttpTrace.Attempt.class);
        if (attempt == null) {
            HttpTrace.Chain traceChain = original.tag(HttpTrace.Chain.class);
            String chainId = traceChain != null ? traceChain.id : HttpTrace.nextTraceId();
            String type = defaultType != null ? defaultType : HttpTrace.classifyRequest(original);
            attempt = new HttpTrace.Attempt(chainId, type, 1);
        }
        Request traced = original;
        if (original.tag(HttpTrace.Attempt.class) == null) {
            Request.Builder builder = original.newBuilder().tag(HttpTrace.Attempt.class, attempt);
            if (defaultType != null && original.tag(HttpTrace.Mark.class) == null) {
                builder.tag(HttpTrace.Mark.class, new HttpTrace.Mark(defaultType));
            }
            traced = builder.build();
        }

        long startNs = System.nanoTime();
        Response response = null;
        Throwable failure = null;
        try {
            response = chain.proceed(traced);
            return response;
        } catch (IOException e) {
            failure = e;
            throw e;
        } catch (RuntimeException e) {
            failure = e;
            throw e;
        } catch (Error e) {
            failure = e;
            throw e;
        } finally {
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            try {
                String summary = null;
                if (response != null) {
                    attempt.setStatus(response.code());
                    attempt.setFinalUrl(response.request().url().toString());
                    summary = HttpTrace.bodySummary(response, attempt.type);
                } else {
                    attempt.setError(failure);
                }
                HttpTrace.emit(attempt, original, response, failure, elapsedMs, summary);
            } catch (Throwable ignored) {
            }
        }
    }
}