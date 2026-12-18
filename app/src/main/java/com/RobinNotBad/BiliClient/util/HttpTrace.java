package com.RobinNotBad.BiliClient.util;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * HTTP 请求追踪的数据与格式化（纯逻辑，尽量不碰 Android API，方便单测）。
 *
 * <p>设计目标：
 * <ul>
 *     <li>默认关闭：只有 {@link NetWorkUtil#HTTP_TRACE} 为 true 时才创建追踪上下文、才做格式化与落日志；</li>
 *     <li>只读不消费：响应摘要只对明确为文本的 API/第三方响应做 {@code peekBody(512)}，
 *         媒体、DASH、CDN 流一律不碰 body；</li>
 *     <li>统一脱敏：URL 走 {@link LogSanitizer#maskUrl}，摘要走 {@link LogSanitizer#sanitize}；</li>
 *     <li>有界：单行长度、摘要长度、URL 长度都有上限。</li>
 * </ul>
 */
public final class HttpTrace {

    public static final String TYPE_API = "API";
    public static final String TYPE_VIDEO = "VIDEO_FETCH";
    public static final String TYPE_DASH = "DASH";
    public static final String TYPE_CDN = "CDN";
    public static final String TYPE_THIRD_PARTY = "THIRD_PARTY";
    public static final String TYPE_OTHER = "OTHER";

    /** 单行追踪日志上限（Logu 还会再兜一层 4000 字符）。 */
    private static final int MAX_LINE_CHARS = 1800;
    /** 响应摘要最多 peek 的字节数：绝不全量读取。 */
    private static final long MAX_PREVIEW_BYTES = 512L;
    /** 实际写进日志的摘要字符数。 */
    private static final int MAX_SUMMARY_CHARS = 400;
    /** 声明长度超过它的响应不做摘要（避免对超大响应做任何额外读取）。 */
    private static final long MAX_SUMMARY_CONTENT_LENGTH = 512L * 1024L;

    private static final AtomicInteger SEQ = new AtomicInteger(0);

    private HttpTrace() {
    }

    /** 请求链路标签（同一次请求的多次重试共享）。 */
    public static final class Chain {
        final String id;

        Chain(String id) {
            this.id = id;
        }
    }

    /** 调用方显式声明的请求类型（不声明则按 URL 推断）。 */
    public static final class Mark {
        final String type;

        public Mark(String type) {
            this.type = type;
        }
    }

    /** 单次尝试的追踪上下文。 */
    public static final class Attempt {
        final String chainId;
        final String type;
        final int number;
        private final List<String> redirects = new ArrayList<>();
        private volatile int status;
        private volatile String finalUrl;
        private volatile String errorType;
        private volatile boolean canceled;
        private long dnsStartNs;
        private long dnsMs;
        private long dialStartNs;
        private long tcpMs;
        private long tlsStartNs;
        private long tlsMs;
        private long requestHeadersStartNs;
        private long requestHeadersMs;
        private long ttfbStartNs;
        private long ttfbMs;

        Attempt(String chainId, String type, int number) {
            this.chainId = chainId;
            this.type = type;
            this.number = number;
        }

        public String chainId() {
            return chainId;
        }

        public String type() {
            return type;
        }

        public int number() {
            return number;
        }

        public boolean isCanceled() {
            return canceled;
        }

        synchronized void setStatus(int code) {
            status = code;
        }

        synchronized void setFinalUrl(String url) {
            finalUrl = url;
        }

        synchronized void setError(Throwable error) {
            if (error != null) errorType = error.getClass().getSimpleName();
        }

        synchronized void markCanceled() {
            canceled = true;
        }

        synchronized void addRedirect(int code, String location, boolean followed, String target) {
            if (redirects.size() >= 8) return;
            String safeLocation = LogSanitizer.maskUrl(location);
            if (safeLocation.length() > 220) safeLocation = safeLocation.substring(0, 220) + "…";
            String entry = code + (followed ? "->" : " x ") + safeLocation;
            if (target != null && followed) {
                String safeTarget = LogSanitizer.maskUrl(target);
                if (safeTarget.length() > 220) safeTarget = safeTarget.substring(0, 220) + "…";
                entry = entry + " -> " + safeTarget;
            }
            redirects.add(entry);
        }

        synchronized int redirectCount() {
            return redirects.size();
        }

        synchronized void dnsStart() {
            dnsStartNs = System.nanoTime();
        }

        synchronized void dnsEnd() {
            if (dnsStartNs > 0) dnsMs = (System.nanoTime() - dnsStartNs) / 1_000_000L;
        }

        synchronized void dialStart() {
            dialStartNs = System.nanoTime();
        }

        synchronized void tcpDone() {
            if (dialStartNs > 0) tcpMs = (System.nanoTime() - dialStartNs) / 1_000_000L;
        }

        synchronized void tlsStart() {
            tcpDone();
            tlsStartNs = System.nanoTime();
        }

        synchronized void tlsEnd() {
            if (tlsStartNs > 0) tlsMs = (System.nanoTime() - tlsStartNs) / 1_000_000L;
        }

        synchronized void requestHeadersStart() {
            requestHeadersStartNs = System.nanoTime();
        }

        synchronized void requestHeadersEnd() {
            if (requestHeadersStartNs > 0) {
                requestHeadersMs = (System.nanoTime() - requestHeadersStartNs) / 1_000_000L;
            }
        }

        synchronized void responseHeadersStart() {
            if (ttfbStartNs > 0) return; // 只记首跳首字节
            ttfbStartNs = System.nanoTime();
        }

        synchronized void responseHeadersEnd() {
            if (ttfbStartNs <= 0) return;
            long base = requestHeadersStartNs > 0 ? requestHeadersStartNs : ttfbStartNs;
            ttfbMs = (System.nanoTime() - base) / 1_000_000L;
        }

        synchronized String redirectSummary() {
            if (redirects.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (String r : redirects) {
                if (sb.length() > 0) sb.append(" | ");
                sb.append(r);
            }
            return sb.toString();
        }
    }

    /** 生成新的链路 ID（进程内单调、短小）。 */
    public static String nextTraceId() {
        String time = Long.toString(System.currentTimeMillis() & 0xFFFFFFFFFFL, 36);
        String seq = Integer.toString(SEQ.incrementAndGet() & 0xFFFF, 36);
        return time + "." + seq;
    }

    /** 在请求构造期打上链路标签与类型标签（仅在追踪开启时，关闭时零对象分配）。 */
    public static void tagRequest(Request.Builder builder, String type) {
        if (builder == null || !NetWorkUtil.HTTP_TRACE) return;
        builder.tag(Chain.class, new Chain(nextTraceId()));
        if (type != null) builder.tag(Mark.class, new Mark(type));
    }

    /**
     * 给已有的请求补链路/类型标签（DASH、第三方源等手动跟跳路径用）。
     * 关闭时原样返回。
     */
    public static Chain newChainIfEnabled() {
        return NetWorkUtil.HTTP_TRACE ? new Chain(nextTraceId()) : null;
    }

    public static void tagRequest(Request.Builder builder, Chain chain, String type) {
        if (builder == null || chain == null || !NetWorkUtil.HTTP_TRACE) return;
        builder.tag(Chain.class, chain);
        if (type != null) builder.tag(Mark.class, new Mark(type));
    }

    /**
     * 为一次实际执行准备请求：在追踪开启时附带本次尝试上下文（供 EventListener 采集阶段耗时）。
     * 关闭时直接返回原对象（不复制、不分配）。
     */
    public static Request wrapAttempt(Request request, int attemptNumber) {
        if (request == null || !NetWorkUtil.HTTP_TRACE) return request;
        Chain chain = request.tag(Chain.class);
        if (chain == null) chain = new Chain(nextTraceId());
        String type = classifyRequest(request);
        Attempt attempt = new Attempt(chain.id, type, attemptNumber);
        Request.Builder builder = request.newBuilder()
                .tag(Attempt.class, attempt)
                .tag(Chain.class, chain)
                .tag(Mark.class, new Mark(type));
        return builder.build();
    }

    /** 根据标签/URL 判断请求类型。 */
    public static String classifyRequest(Request request) {
        if (request == null) return TYPE_OTHER;
        Mark mark = request.tag(Mark.class);
        if (mark != null && mark.type != null) return mark.type;
        return classifyUrl(request.url().toString());
    }

    /** 按主机名粗略分类：API / CDN / 其他。 */
    public static String classifyUrl(String url) {
        HttpUrl parsed = url == null ? null : HttpUrl.parse(url);
        String host = parsed != null ? parsed.host().toLowerCase(Locale.ROOT) : "";
        if (host.endsWith(".bilivideo.com") || host.endsWith(".bilivideo.cn")
                || host.endsWith(".hdslb.com") || host.endsWith(".akamaized.net")) {
            return TYPE_CDN;
        }
        if (host.equals("bilibili.com") || host.endsWith(".bilibili.com")) {
            return TYPE_API;
        }
        return TYPE_OTHER;
    }

    /**
     * 受控响应摘要：只对明确为文本/JSON 的 API/第三方响应 peek 最多 512 字节。
     * 媒体/流式响应（视频、DASH、CDN、octet-stream、multipart、event-stream）一律返回 null，绝不触碰 body。
     */
    public static String bodySummary(Response response, String type) {
        if (response == null) return null;
        if (!TYPE_API.equals(type) && !TYPE_THIRD_PARTY.equals(type) && !TYPE_OTHER.equals(type)) return null;
        try {
            if (response.body() == null) return null;
            String contentType = response.header("Content-Type");
            if (contentType == null) return null;
            String lower = contentType.toLowerCase(Locale.ROOT);
            if (lower.startsWith("video/") || lower.startsWith("audio/") || lower.startsWith("image/")
                    || lower.contains("octet-stream") || lower.contains("multipart/")
                    || lower.contains("event-stream") || lower.contains("dash+xml")
                    || lower.contains("mpegurl")) {
                return null;
            }
            boolean textual = lower.contains("json") || lower.contains("text/") || lower.contains("xml")
                    || lower.contains("html") || lower.contains("javascript")
                    || lower.contains("x-www-form-urlencoded");
            if (!textual) return null;
            long declared = response.body().contentLength();
            if (declared > MAX_SUMMARY_CONTENT_LENGTH) return null;
            ResponseBody peek = response.peekBody(MAX_PREVIEW_BYTES);
            String raw = peek.string();
            if (raw == null || raw.isEmpty()) return null;
            return summarize(raw);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static String summarize(String raw) {
        String clean = LogSanitizer.sanitize(raw);
        StringBuilder sb = new StringBuilder(Math.min(clean.length(), MAX_SUMMARY_CHARS));
        boolean lastSpace = false;
        for (int i = 0; i < clean.length() && sb.length() < MAX_SUMMARY_CHARS; i++) {
            char c = clean.charAt(i);
            if (c == '\r' || c == '\n' || c == '\t') {
                if (!lastSpace) {
                    sb.append(' ');
                    lastSpace = true;
                }
            } else {
                sb.append(c);
                lastSpace = (c == ' ');
            }
        }
        if (clean.length() > MAX_SUMMARY_CHARS) sb.append('…');
        return sb.toString();
    }

    /** 判断异常是否属于主动取消（OkHttp Call.cancel / NetworkCallScope 取消）。 */
    public static boolean isCanceled(Throwable error, Attempt attempt) {
        if (attempt != null && attempt.isCanceled()) return true;
        if (error == null) return false;
        String message = error.getMessage();
        return error instanceof IOException && message != null
                && message.toLowerCase(Locale.ROOT).contains("cancel");
    }

    /**
     * 格式化一行追踪日志（所有 URL 已脱敏、摘要已截断）。
     * 任何异常都不外抛。
     */
    public static String formatLine(Attempt attempt, Request request, Response response,
                                    Throwable error, long elapsedMs, String summary) {
        try {
            String type = attempt != null ? attempt.type : classifyRequest(request);
            String chainId = attempt != null ? attempt.chainId : "?";
            int number = attempt != null ? attempt.number : 1;
            String method = request != null ? request.method() : (response != null ? response.request().method() : "?");
            String url = request != null ? request.url().toString()
                    : (response != null ? response.request().url().toString() : "");
            String maskedUrl = LogSanitizer.maskUrl(url);
            StringBuilder sb = new StringBuilder(160);
            sb.append("HTTP type=").append(type)
                    .append(" id=").append(chainId)
                    .append(" #").append(number)
                    .append(' ').append(method)
                    .append(' ').append(maskedUrl);
            if (response != null) {
                sb.append(" -> status=").append(response.code());
            } else if (isCanceled(error, attempt)) {
                sb.append(" -> status=CANCELED");
            } else {
                sb.append(" -> status=ERR");
            }
            sb.append(" time=").append(elapsedMs).append("ms");
            if (attempt != null) {
                sb.append(" dns=").append(attempt.dnsMs)
                        .append("ms tcp=").append(attempt.tcpMs)
                        .append("ms tls=").append(attempt.tlsMs)
                        .append("ms ttfb=").append(attempt.ttfbMs).append("ms");
                int redirects = attempt.redirectCount();
                sb.append(" redirects=").append(redirects);
                if (redirects > 0) sb.append(" chain=[").append(attempt.redirectSummary()).append(']');
            }
            String finalUrl = null;
            if (response != null) {
                finalUrl = response.request().url().toString();
            } else if (attempt != null) {
                finalUrl = attempt.finalUrl;
            }
            if (finalUrl != null && !finalUrl.equals(url)) {
                sb.append(" final=").append(LogSanitizer.maskUrl(finalUrl));
            }
            if (error != null) {
                sb.append(" err=").append(error.getClass().getSimpleName());
                String message = error.getMessage();
                if (message != null && !message.isEmpty()) {
                    String safe = LogSanitizer.sanitize(message);
                    if (safe.length() > 160) safe = safe.substring(0, 160) + "…";
                    sb.append("(").append(safe.replace(' ', '_')).append(')');
                }
            }
            if (summary != null && !summary.isEmpty()) {
                sb.append(" body=\"").append(summary).append('"');
            }
            String line = sb.toString();
            if (line.length() > MAX_LINE_CHARS) line = line.substring(0, MAX_LINE_CHARS) + "…";
            return line;
        } catch (Throwable ignored) {
            return "HTTP type=" + (attempt != null ? attempt.type : "?")
                    + " id=" + (attempt != null ? attempt.chainId : "?") + " (format failed)";
        }
    }

    /** 写出追踪日志：走现有 Logu 出口（logcat + 有界内存环 + 可选落盘），入口前已统一脱敏。 */
    public static void emit(Attempt attempt, Request request, Response response,
                            Throwable error, long elapsedMs, String summary) {
        if (!NetWorkUtil.HTTP_TRACE) return;
        try {
            Logu.httpTrace(formatLine(attempt, request, response, error, elapsedMs, summary));
        } catch (Throwable ignored) {
        }
    }
}