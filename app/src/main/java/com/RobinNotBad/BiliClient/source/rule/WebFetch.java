package com.RobinNotBad.BiliClient.source.rule;

import com.RobinNotBad.BiliClient.source.model.SourceException;
import com.RobinNotBad.BiliClient.source.net.SourceHttp;
import com.RobinNotBad.BiliClient.util.Logu;

import org.jsoup.nodes.Document;

import java.io.IOException;
import java.util.Map;

/**
 * 请求 + 异常归类的公共入口。
 *
 * <p>把「哪个阶段、什么错、算不算可切换」固化成一处，避免每个源各写一遍 try/catch
 * 导致日志口径不一致（出问题时定不到阶段）。日志只打 host 与状态码，
 * 不打完整 URL（query 里可能带 token 类参数）。
 *
 * <p>鉴权、限流和法律限制响应直接终止，不重试或解析响应体。
 */
public final class WebFetch {


    private WebFetch() {
    }

    /**
     * 页面抓取结果：状态码 + 解析出的 DOM。
     *
     * <p>为什么要把状态码带回来：非 2xx 也允许解析，但最后什么都没解析到时，
     * 上屏原因必须能区分「站点拒绝(403)」和「站点改版(选择器对不上)」。
     */
    public static final class Html {
        public final int code;
        /** 解析失败时为 null */
        public final Document document;
        private final String error;

        Html(int code, Document document, String error) {
            this.code = code;
            this.document = document;
            this.error = error == null ? "" : error;
        }

        public boolean hasDocument() {
            return document != null;
        }

        public boolean httpOk() {
            return code >= 200 && code < 300;
        }

        /** 解析不出内容时可上屏的原因：先报状态码，再报解析错误 */
        public String failureReason() {
            if (code > 0 && !httpOk()) return "HTTP " + code;
            return error.isEmpty() ? "页面解析失败" : error;
        }
    }

    public static SourceHttp.Response get(String url, Map<String, String> headers,
                                          String sourceName, SourceException.Phase phase)
            throws SourceException {
        return get(url, headers, sourceName, phase, 0);
    }

    /**
     * @param timeoutMs 整次调用超时；0 表示用客户端默认（解析阶段用默认，搜索阶段用短超时）
     */
    public static SourceHttp.Response get(String url, Map<String, String> headers,
                                          String sourceName, SourceException.Phase phase, long timeoutMs)
            throws SourceException {
        SourceHttp.Response response = executeGet(url, headers, sourceName, phase, timeoutMs);
        // Never retry, parse or present an access-control/rate-limit response as media.
        if (isProviderRefusal(response.code)) throw SourceException.http(sourceName,phase,response.code);
        if (!response.isSuccessful()) {
            //只留证据、不抛：调用方先解析，解析不出再按这个状态码报错
            Logu.w("third", sourceName + " " + phase.label + " HTTP " + response.code + "，继续尝试解析");
        }
        return response;
    }

    static boolean isProviderRefusal(int code) {
        switch (code) {
            case 401: case 402: case 403: case 407: case 429: case 451: case 468: return true;
            default: return false;
        }
    }

    private static SourceHttp.Response executeGet(String url, Map<String, String> headers,
                                                  String sourceName, SourceException.Phase phase,
                                                  long timeoutMs) throws SourceException {
        long start = System.currentTimeMillis();
        try {
            SourceHttp.Response response = timeoutMs > 0
                    ? SourceHttp.get(url, headers, timeoutMs)
                    : SourceHttp.get(url, headers);
            long cost = System.currentTimeMillis() - start;
            Logu.d("third", sourceName + " " + phase.label + " " + response.code
                    + " " + cost + "ms " + com.RobinNotBad.BiliClient.source.net.UrlGuard.hostOf(url));
            return response;
        } catch (SecurityException e) {
            Logu.e("third", sourceName + " " + phase.label + " 地址被拒绝：" + e.getClass().getSimpleName());
            throw new SourceException(phase, SourceException.Kind.CONFIG, sourceName,
                    "地址不合法：" + e.getMessage(), e);
        } catch (IOException e) {
            Logu.w("third", sourceName + " " + phase.label + " 网络失败：" + e.getClass().getSimpleName());
            throw new SourceException(phase, SourceException.Kind.NETWORK, sourceName,
                    "网络错误：" + describe(e), e);
        }
    }

    /**
     * POST 保持严格语义：调用方（目前只有订阅/接口类）拿的是结构化数据，
     * 非 2xx 的响应体不可信，直接抛比让上层解析一段错误页更清楚。
     */
    public static SourceHttp.Response post(String url, Map<String, String> headers,
                                           String contentType, String body,
                                           String sourceName, SourceException.Phase phase)
            throws SourceException {
        long start = System.currentTimeMillis();
        try {
            SourceHttp.Response response = SourceHttp.post(url, headers, contentType, body);
            long cost = System.currentTimeMillis() - start;
            Logu.d("third", sourceName + " " + phase.label + " " + response.code
                    + " " + cost + "ms " + com.RobinNotBad.BiliClient.source.net.UrlGuard.hostOf(url));
            if (!response.isSuccessful())
                throw SourceException.http(sourceName, phase, response.code);
            return response;
        } catch (SecurityException e) {
            Logu.e("third", sourceName + " " + phase.label + " 地址被拒绝：" + e.getClass().getSimpleName());
            throw new SourceException(phase, SourceException.Kind.CONFIG, sourceName,
                    "地址不合法：" + e.getMessage(), e);
        } catch (IOException e) {
            Logu.w("third", sourceName + " " + phase.label + " 网络失败：" + e.getClass().getSimpleName());
            throw new SourceException(phase, SourceException.Kind.NETWORK, sourceName,
                    "网络错误：" + describe(e), e);
        }
    }

    /**
     * 抓取普通响应并解析 DOM；访问拒绝直接抛出带状态码的异常。
     *
     * <p>调用方拿到结果后自己决定：解析出内容就照常走；什么都没解析到再用
     * {@link Html#failureReason()} 报错（非 2xx 会报状态码，否则报解析错误）。
     */
    public static Html getHtml(String url, Map<String, String> headers,
                               String sourceName, SourceException.Phase phase, long timeoutMs)
            throws SourceException {
        SourceHttp.Response response = get(url, headers, sourceName, phase, timeoutMs);
        try {
            Document document = response.parseHtml();
            if (document == null) return new Html(response.code, null, "空文档");
            return new Html(response.code, document, "");
        } catch (Throwable t) {
            //jsoup 解析异常不是网络问题：把状态码一起带回去，便于判断是不是站点回了错误页
            return new Html(response.code, null, "HTML 解析失败");
        }
    }

    private static String describe(IOException e) {
        return e.getClass().getSimpleName();
    }
}
