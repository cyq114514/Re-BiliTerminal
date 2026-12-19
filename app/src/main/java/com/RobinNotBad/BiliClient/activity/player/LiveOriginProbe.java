package com.RobinNotBad.BiliClient.activity.player;

import android.os.SystemClock;

import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.ProtocolException;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.security.cert.CertificateException;
import java.security.cert.CertPathValidatorException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLProtocolException;
import okhttp3.Call;
import okhttp3.CookieJar;
import okhttp3.EventListener;
import okhttp3.Handshake;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Opt-in, timing-only comparison after a terminal native live open failure. Not a fallback. */
final class LiveOriginProbe {
    private static final AtomicBoolean BUSY = new AtomicBoolean();
    private static final long TIMEOUT_MS = 6000L;
    interface WorkerStarter { void start(Runnable task); }
    private static final WorkerStarter START_DAEMON = task -> {
        Thread worker = new Thread(task, "live-origin-diagnostic");
        worker.setDaemon(true);
        worker.start();
    };
    private volatile Call call;
    private volatile boolean closed;

    static HttpUrl target(String url) {
        HttpUrl parsed = url == null ? null : HttpUrl.parse(url);
        return allowed(parsed) ? parsed : null;
    }

    private static boolean allowed(HttpUrl parsed) {
        return parsed != null && parsed.isHttps() && parsed.encodedUsername().isEmpty()
                && parsed.encodedPassword().isEmpty() && parsed.encodedFragment() == null
                && NetWorkUtil.isBilibiliHost(parsed.host());
    }

    enum InputScheme {
        http, https, unknown;

        static InputScheme of(String initialUrl) {
            HttpUrl initial = initialUrl == null ? null : HttpUrl.parse(initialUrl);
            if (initial == null) return unknown;
            return initial.isHttps() ? https : http;
        }
    }

    boolean start(HttpUrl target, InputScheme inputScheme, int nativeState) {
        return start(target, inputScheme, nativeState, START_DAEMON);
    }

    boolean start(HttpUrl target, InputScheme inputScheme, int nativeState, WorkerStarter starter) {
        if (!allowed(target) || !BUSY.compareAndSet(false, true)) return false;
        try {
            starter.start(() -> run(target, inputScheme, nativeState));
            return true;
        } catch (RuntimeException | OutOfMemoryError cannotStart) {
            // Android can throw OOM on pthread_create even without a Java heap error.
            // This optional diagnostic must not crash playback, retry, or log in this path.
            BUSY.set(false);
            return false;
        }
    }

    void cancel() {
        closed = true;
        Call active = call;
        if (active != null) active.cancel();
    }

    private void run(HttpUrl target, InputScheme inputScheme, int nativeState) {
        Timing timing = null;
        String result = "internal";
        int status = 0;
        try {
            if (closed) return;
            timing = new Timing();
            // Use Android's standard proxy/DNS and verified TLS (including the existing API <=22
            // socket compatibility). Do not use the account client, cookies, or its redirect logic.
            OkHttpClient transport = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
                    .cookieJar(CookieJar.NO_COOKIES).followRedirects(false).followSslRedirects(false)
                    .retryOnConnectionFailure(false)
                    .connectTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    .readTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    .callTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    .eventListener(timing).build();
            Call active = transport.newCall(request(target));
            call = active;
            if (closed) {
                active.cancel();
                return;
            }
            try (Response response = active.execute()) {
                status = response.code();
                result = "headers";
                // This is a comparison of connection + first headers. Cancel before closing the
                // response so an open-ended live response is neither downloaded nor drained.
                active.cancel();
            }
        } catch (IOException e) {
            if (status == 0) result = failure(e);
        } catch (RuntimeException ignored) {
            // Exception messages may contain signed paths; do not emit them.
        } catch (OutOfMemoryError noResources) {
            timing = null; // Do not allocate an error report when the diagnostic runs out of resources.
        } finally {
            call = null;
            try {
                if (timing != null && !closed && NetWorkUtil.HTTP_TRACE)
                    Logu.httpTrace(timing.summary(inputScheme, target.port() != 443, nativeState, status, result));
            } catch (OutOfMemoryError ignored) {
                // Optional report only.
            } finally {
                BUSY.set(false);
            }
        }
    }

    static Request request(HttpUrl target) {
        // FFmpeg's live HTTP open normally sends an open-ended Range before it knows seekability.
        // Mirror the public media headers, but never construct or send the user's cookie.
        return new Request.Builder().url(target).get()
                .header("User-Agent", NetWorkUtil.USER_AGENT_WEB)
                .header("Referer", "https://www.bilibili.com/")
                .header("Origin", "https://www.bilibili.com")
                .header("Range", "bytes=0-")
                .header("Accept-Encoding", "identity").build();
    }

    static String failure(IOException error) {
        if (error instanceof UnknownHostException) return "dns";
        if (error instanceof SocketTimeoutException) return "timeout";
        if (error instanceof ConnectException || error instanceof NoRouteToHostException) return "connect";
        if (error instanceof SSLPeerUnverifiedException) return "tls_peer";
        if (error instanceof SSLException) {
            Throwable cause = error.getCause();
            for (int i = 0; cause != null && i < 8; i++, cause = cause.getCause()) {
                if (cause instanceof CertificateException || cause instanceof CertPathValidatorException)
                    return "tls_certificate";
            }
            if (error instanceof SSLProtocolException) return "tls_protocol";
            if (error instanceof SSLHandshakeException) return "tls_handshake";
            return "tls";
        }
        if (error instanceof ProtocolException) return "protocol";
        if (error instanceof java.io.InterruptedIOException) return "timeout";
        return "io";
    }

    static final class Timing extends EventListener {
        private final long t0 = SystemClock.elapsedRealtime();
        private long dns = -1, tcp = -1, tls = -1, tlsReady = -1, headers = -1;
        private boolean systemProxy;

        private long elapsed() { return SystemClock.elapsedRealtime() - t0; }
        @Override public void dnsStart(Call c, String ignored) { dns = elapsed(); }
        @Override public void connectStart(Call c, InetSocketAddress ignored, Proxy proxy) {
            tcp = elapsed();
            systemProxy = proxy.type() != Proxy.Type.DIRECT;
        }
        @Override public void secureConnectStart(Call c) { tls = elapsed(); }
        @Override public void secureConnectEnd(Call c, Handshake ignored) { tlsReady = elapsed(); }
        @Override public void responseHeadersEnd(Call c, Response ignored) { headers = elapsed(); }

        String summary(InputScheme input, boolean nonDefaultPort, int nativeState, int status, String result) {
            return "LIVE-PROBE anonymous=1 input=" + input + " target=https nonDefaultPort=" + nonDefaultPort
                    + " systemProxy=" + systemProxy + " nativeOpen=" + nativeState
                    + " result=" + result + " status=" + status + " elapsedMs=" + elapsed()
                    + " dnsStartMs=" + phase(dns) + " connectStartMs=" + phase(tcp)
                    + " tlsStartMs=" + phase(tls) + " tlsEndMs=" + phase(tlsReady)
                    + " headersMs=" + phase(headers);
        }
        private static String phase(long ms) { return ms < 0 ? "na" : Long.toString(ms); }
    }
}
