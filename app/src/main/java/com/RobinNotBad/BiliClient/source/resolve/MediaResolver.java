package com.RobinNotBad.BiliClient.source.resolve;

import com.RobinNotBad.BiliClient.source.ThirdPartySource;
import com.RobinNotBad.BiliClient.source.model.SourceChannel;
import com.RobinNotBad.BiliClient.source.model.SourceEpisode;
import com.RobinNotBad.BiliClient.source.model.SourceException;
import com.RobinNotBad.BiliClient.source.model.SourceInfo;
import com.RobinNotBad.BiliClient.source.model.SourceMedia;
import com.RobinNotBad.BiliClient.source.model.SourceSubject;
import com.RobinNotBad.BiliClient.source.net.SourceHttp;
import com.RobinNotBad.BiliClient.source.net.UrlGuard;
import com.RobinNotBad.BiliClient.source.rule.RuleLimits;
import com.RobinNotBad.BiliClient.source.rule.WebFetch;
import com.RobinNotBad.BiliClient.util.Logu;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 把「一集」解析成可播放的 {@link SourceMedia}。
 *
 * <p>只做不需要 WebView 的部分：抓剧集页 HTML → 扫地址 → 命中即返回；命不中再跟进嵌套页。
 * 需要 WebView 的情况返回 {@link Outcome#needWebView}，由调用方决定要不要走
 * {@link WebViewSniffer}（默认关，见方案 D1）。
 *
 * <p><b>阻塞调用</b>：必须在后台线程执行。
 */
public final class MediaResolver {

    private MediaResolver() {
    }

    public static final class Outcome {
        public SourceMedia media;
        public int httpStatus;
        public SourceException.Kind errorKind;
        /** 失败原因（人类可读，不含完整 URL） */
        public String reason = "";
        /** true 表示「纯 HTTP 这一级确实找不到，需要网页嗅探才有机会」 */
        public boolean needWebView;
        public final List<SourceMedia> alternates = new java.util.ArrayList<>(2);
        /** 扫到的嵌套播放页，供 WebView 直接加载 */
        public final List<String> nestedUrls = new java.util.ArrayList<>();
    }

    public static Outcome resolve(SourceInfo info, ThirdPartySource source, SourceSubject subject,
                                  SourceChannel channel, SourceEpisode episode) {
        Outcome outcome = new Outcome();
        if (source == null || episode == null) {
            outcome.reason = "参数不完整";
            return outcome;
        }
        MediaRule rule = source.mediaRule();
        String name = info == null ? "" : info.displayName();

        //剧集页里直接给了媒体地址：先验一遍规则，避免把网页当直链
        if (episode.directMediaUrl != null && !episode.directMediaUrl.isEmpty()) {
            String hit = rule.matchVideo(episode.directMediaUrl);
            if (hit != null) {
                outcome.media = build(info, subject, channel, episode, hit, rule);
                reportSuccess(outcome.media, "剧集自带直链");
                return outcome;
            }
        }

        String pageUrl = episode.pageUrl == null ? "" : episode.pageUrl.trim();
        if (pageUrl.isEmpty()) {
            outcome.reason = "该集没有页面地址";
            return outcome;
        }
        if (pageUrl.toLowerCase(Locale.ROOT).startsWith("http://")) {
            outcome.reason = "该集是明文 http 地址，本端只支持 https 源";
            return outcome;
        }

        // 选择器把 href 存在 pageUrl，可能已经是媒体。不要把播放列表或视频当 HTML 扫描。
        if (isEpisodeMedia(pageUrl, rule)) {
            outcome.media = build(info, subject, channel, episode, pageUrl, rule);
            reportSuccess(outcome.media, "选集直链");
            return outcome;
        }

        Scanned scanned;
        try {
            scanned = scanPage(pageUrl, pageUrl, rule, name);
        } catch (SourceException e) {
            outcome.errorKind = e.kind;
            outcome.httpStatus = e.httpStatus;
            outcome.reason = "播放页请求失败";
            Logu.w("third-resolve", "stage=fetch error=" + e.kind);
            return outcome;
        }
        outcome.httpStatus = scanned.code;
        if (!scanned.httpOk()) {
            outcome.reason = "播放页请求失败（HTTP " + scanned.code + "）";
            return outcome;
        }
        if (scanned.result.mediaUrl != null && !scanned.result.mediaUrl.isEmpty()) {
            outcome.media = build(info, subject, channel, episode, scanned.result.mediaUrl, rule);
            for (String other : scanned.result.declared)
                if (!other.equals(scanned.result.mediaUrl)) outcome.alternates.add(build(info, subject, channel, episode, other, rule));
            reportSuccess(outcome.media, "HTML:" + scanned.result.via);
            return outcome;
        }
        if (com.RobinNotBad.BiliClient.source.net.PlaybackRequestScope.metadataOnly()) return outcome;
        outcome.nestedUrls.addAll(scanned.result.nestedUrls);

        //嵌套播放页：只在规则显式开启时跟进，最多一层。
        //上游允许两层，但每多一层就多一次整页请求（1~3s），用户感知是「点了一直转」，
        //所以这里收紧到一层：一层拿不到就交给网页嗅探，比串行等两层更快。
        int followed = 0;
        for (String nested : scanned.result.nestedUrls) {
            if (followed >= 1) break;
            followed++;
            try {
                Scanned inner = scanPage(nested, pageUrl, rule, name);
                if (!inner.httpOk()) {
                    outcome.httpStatus = inner.code;
                    outcome.reason = "嵌套播放页请求失败（HTTP " + inner.code + "）";
                    return outcome;
                }
                if (inner.result.mediaUrl != null && !inner.result.mediaUrl.isEmpty()) {
                    outcome.media = build(info, subject, channel, episode, inner.result.mediaUrl, rule);
                    for (String other : inner.result.declared)
                        if (!other.equals(inner.result.mediaUrl)) outcome.alternates.add(build(info, subject, channel, episode, other, rule));
                    reportSuccess(outcome.media, "嵌套页:" + inner.result.via);
                    return outcome;
                }
                for (String deeper : inner.result.nestedUrls) {
                    if (!outcome.nestedUrls.contains(deeper)) outcome.nestedUrls.add(deeper);
                }
            } catch (SourceException e) {
                outcome.errorKind = e.kind;
                outcome.httpStatus = e.httpStatus;
                outcome.reason = "嵌套播放页请求失败";
                return outcome;
            }
        }

        // Only a successful ordinary document can use the optional WebView resolver.
        outcome.needWebView = true;
        //上屏原因要带上状态码，否则「页面里没有地址」会把 403 掩盖成「站点改版」
        outcome.reason = scanned.httpOk()
                ? "页面里没有可直接播放的地址（多数站点要等脚本执行后才有流）"
                : "页面返回 HTTP " + scanned.code + "，且没有可直接播放的地址";
        Logu.w("third-resolve", "stage=scan result=" + (scanned.httpOk() ? "empty" : "http_error")
                + " HTTP=" + scanned.code
                + " 嵌套候选=" + outcome.nestedUrls.size() + " 需嗅探=" + outcome.needWebView);
        return outcome;
    }

    static boolean isEpisodeMedia(String url, MediaRule rule) {
        return url.regionMatches(true, 0, "https://", 0, 8)
                && MediaUrls.isDirectMedia(url) && UrlGuard.isAllowed(url)
                && url.equals(rule.matchVideo(url));
    }

    /** 一次播放页抓取的产物：扫描结果 + HTTP 状态码（用于区分「站点拒绝」与「页面里真的没有流」） */
    private static final class Scanned {
        final HtmlVideoScanner.Result result;
        final int code;

        Scanned(HtmlVideoScanner.Result result, int code) {
            this.result = result;
            this.code = code;
        }

        boolean httpOk() {
            return code >= 200 && code < 300;
        }
    }

    /**
     * 解析结果落 W 级日志：正式包 {@code Logu.LOGD_ENABLED=false}，V/D/I 一律不进 logcat，
     * 之前「解析成功但播不了」在真机上没有任何一行可查的证据。
     * 只记录解析阶段和媒体类型，不输出地址、源名称或请求头。
     */
    private static void reportSuccess(SourceMedia media, String via) {
        if (media == null) return;
        Logu.w("third-resolve", "stage=resolve result=ok via=" + via
                + " mime=" + media.mimeType);
    }

    private static Scanned scanPage(String url, String cookieOrigin, MediaRule rule, String sourceName)
            throws SourceException {
        Map<String, String> headers = new LinkedHashMap<>();
        String ua = rule.playPageUserAgent();
        if (ua != null && !ua.isEmpty()) headers.put("User-Agent", ua);
        String origin = UrlGuard.originOf(url);
        if (!origin.isEmpty()) headers.put("Referer", origin + "/");
        String cookies = rule.playPageCookies();
        if (cookies != null && !cookies.trim().isEmpty() && sameHttpsOrigin(cookieOrigin, url))
            headers.put("Cookie", cookies.trim().replace('\n', ';'));
        //刻意拿原始文本而不是 jsoup 重新序列化后的 DOM：脚本里的 `\/`、未闭合标签
        //会在序列化时被改写，正则反而抓不到原样的地址
        SourceHttp.Response response = WebFetch.get(url, headers, sourceName,
                SourceException.Phase.RESOLVE, RuleLimits.RESOLVE_PAGE_TIMEOUT_MS);
        return new Scanned(response.code >= 200 && response.code < 300
                ? scanResponse(response, url, rule) : new HtmlVideoScanner.Result(), response.code);
    }

    /** A relative reference belongs to the page that was actually received after redirects. */
    static HtmlVideoScanner.Result scanResponse(SourceHttp.Response response, String requestedUrl, MediaRule rule) {
        String effectiveUrl = response.finalUrl == null || response.finalUrl.isEmpty()
                ? requestedUrl : response.finalUrl;
        if (effectiveUrl == null || !effectiveUrl.toLowerCase(Locale.ROOT).startsWith("https://")
                || !UrlGuard.isAllowed(effectiveUrl)) {
            return new HtmlVideoScanner.Result();
        }
        return HtmlVideoScanner.scan(response.text(), effectiveUrl, rule);
    }

    /**
     * 把「已确认可播的地址」包装成 {@link SourceMedia}（给 WebView 嗅探用）。
     *
     * @return 地址未通过规则校验时返回 null
     */
    public static SourceMedia fromUrl(SourceInfo info, SourceSubject subject, SourceEpisode episode,
                                      String mediaUrl, MediaRule rule) {
        if (rule == null) return null;
        String hit = rule.matchVideo(mediaUrl);
        if (hit == null) return null;
        SourceMedia media = build(info, subject, null, episode, hit, rule);
        reportSuccess(media, "网页嗅探");
        return media;
    }

    private static SourceMedia build(SourceInfo info, SourceSubject subject, SourceChannel channel,
                                     SourceEpisode episode, String mediaUrl, MediaRule rule) {
        SourceMedia media = new SourceMedia();
        media.mediaUrl = mediaUrl;
        media.mimeType = MediaUrls.mimeOf(mediaUrl);
        media.pageUrl = episode.pageUrl;
        media.sourceId = info == null ? "" : info.id;
        media.subjectKey = subject == null ? "" : subject.key();
        media.episodeId = episode.id();
        if (rule != null) {
            Map<String, String> headers = rule.videoHeaders();
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    if ("Cookie".equalsIgnoreCase(entry.getKey()) && !sameHttpsOrigin(episode.pageUrl, mediaUrl)) continue;
                    media.addHeader(entry.getKey(), entry.getValue());
                }
            }
        }
        //播放页地址本身是最可靠的 Referer：很多站点只校验「同站」
        if (!media.headers.containsKey("Referer") && episode.pageUrl != null && !episode.pageUrl.isEmpty()) {
            String origin = UrlGuard.originOf(episode.pageUrl);
            if (!origin.isEmpty()) media.addHeader("Referer", origin + "/");
        }
        return media;
    }

    static boolean sameHttpsOrigin(String a, String b) {
        String origin = UrlGuard.originOf(a);
        return origin.startsWith("https://") && origin.equals(UrlGuard.originOf(b));
    }
}
