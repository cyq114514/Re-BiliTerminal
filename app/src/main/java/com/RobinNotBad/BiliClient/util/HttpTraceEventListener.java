package com.RobinNotBad.BiliClient.util;

import java.io.IOException;

import okhttp3.Call;
import okhttp3.EventListener;

/**
 * 仅采集阶段耗时的 OkHttp EventListener：DNS / TCP / TLS / 首字节。
 *
 * <p>绑定在 {@link HttpTrace.Attempt} 上；任何回调异常都必须吞掉，绝不能影响请求本身。
 * 连接复用时，不可观测的阶段显示 n/a；firstHeaders 是到首个完整响应头的耗时，不是网络首字节。
 */
final class HttpTraceEventListener extends EventListener {

    private final HttpTrace.Attempt attempt;

    HttpTraceEventListener(HttpTrace.Attempt attempt) {
        this.attempt = attempt;
    }

    @Override
    public void dnsStart(Call call, String domainName) {
        try {
            attempt.dnsStart();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void dnsEnd(Call call, String domainName, java.util.List<java.net.InetAddress> inetAddressList) {
        try {
            attempt.dnsEnd();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void connectStart(Call call, java.net.InetSocketAddress inetSocketAddress, java.net.Proxy proxy) {
        try {
            attempt.dialStart();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void secureConnectStart(Call call) {
        try {
            attempt.tlsStart();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void secureConnectEnd(Call call, okhttp3.Handshake handshake) {
        try {
            attempt.tlsEnd();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void connectEnd(Call call, java.net.InetSocketAddress inetSocketAddress, java.net.Proxy proxy,
                           okhttp3.Protocol protocol) {
        try {
            attempt.tcpDone();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void requestHeadersStart(Call call) {
        try {
            attempt.requestHeadersStart();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void requestHeadersEnd(Call call, okhttp3.Request request) {
        try {
            attempt.requestHeadersEnd();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void responseHeadersStart(Call call) {
        try {
            attempt.responseHeadersStart();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void responseHeadersEnd(Call call, okhttp3.Response response) {
        try {
            attempt.responseHeadersEnd();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void callFailed(Call call, IOException ioe) {
        try {
            if (call != null && call.isCanceled()) attempt.markCanceled();
        } catch (Throwable ignored) {
        }
    }
}