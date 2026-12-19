package com.RobinNotBad.BiliClient.source.resolve;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.RobinNotBad.BiliClient.source.net.UrlGuard;

import java.io.ByteArrayInputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 隐藏 WebView 嗅探：加载播放页，从网络请求里认出视频地址。
 *
 * <p>为什么必须有这一层：Animeko 的 Selector 源本来就是在 WebView 拦截器里跑
 * {@code matchVideoUrl}（{@code WebVideoMatcher.kt:18}）；实测两个国内采集站的播放页
 * HTML 里根本没有 m3u8，地址要等脚本执行后由 XHR 发出。
 *
 * <p><b>安全边界</b>：无 JS 桥、禁止文件访问与 content 访问、只允许 http/https 导航、
 * 请求 URL 一律先过 {@link MediaRule}（内部还有 {@link UrlGuard}）；不向共享 WebView 注入任何规则凭据。命中后立刻销毁 WebView，不留后台页面。
 *
 * <p><b>线程</b>：必须在主线程调用（WebView 只能在创建它的线程使用）。
 */
public final class WebViewSniffer {

    private WebViewSniffer() {
    }

    public enum Error { INVALID_PAGE, UNAVAILABLE, LOAD_FAILED, DENIED, RATE_LIMIT, NOT_FOUND, NO_MATCH }

    public interface Callback {
        /** 命中：url 已通过规则校验 */
        void onFound(String url);

        void onFail(Error error);
    }

    /**
     * 设备是否具备 WebView（Wear OS 上常为空）。
     *
     * <p>API 26 起才能查当前 WebView 包名；更低版本无法预判，只能按「可能有」处理，
     * 真正的失败由 {@link #sniff} 里的 try/catch 兜住并回报给用户。
     */
    public static boolean available() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                return WebView.getCurrentWebViewPackage() != null;
            } catch (Throwable t) {
                return false;
            }
        }
        return true;
    }

    public static void sniff(final Activity activity, final String pageUrl, final MediaRule rule,
                             final String userAgent, final String cookies,
                             final long timeoutMs, final Callback callback) {
        start(activity, pageUrl, rule, userAgent, cookies, timeoutMs, callback);
    }

    /** Must be created and cancelled on the main looper. Cancellation never reports a failure. */
    @SuppressLint("SetJavaScriptEnabled")
    public static Runnable start(final Activity activity, final String pageUrl, final MediaRule rule,
                             final String userAgent, final String cookies,
                             final long timeoutMs, final Callback callback) {
        if (activity == null || pageUrl == null || pageUrl.isEmpty()) {
            failOnce(callback, Error.INVALID_PAGE);
            return () -> {};
        }
        if (!safeHttps(pageUrl)) {
            failOnce(callback, Error.INVALID_PAGE);
            return () -> {};
        }
        final Handler handler = new Handler(Looper.getMainLooper());
        final AtomicBoolean finished = new AtomicBoolean();
        final WebView[] holder = new WebView[1];

        final AtomicBoolean cancelled = new AtomicBoolean();
        final AtomicBoolean loaded = new AtomicBoolean();
        Runnable timeout = () -> {
            if (!finished.compareAndSet(false, true)) return;
            destroy(holder[0]);
            holder[0] = null;
            failOnce(callback, loaded.get() ? Error.NO_MATCH : Error.LOAD_FAILED);
        };

        try {
            WebView webView = new WebView(activity);
            holder[0] = webView;
            WebSettings settings = webView.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(false);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setLoadsImagesAutomatically(false);
            settings.setBlockNetworkImage(true);
            settings.setMediaPlaybackRequiresUserGesture(true);
            if (userAgent != null && !userAgent.trim().isEmpty())
                settings.setUserAgentString(userAgent.trim());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP)
                settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN)
                settings.setAllowFileAccessFromFileURLs(false);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN)
                settings.setAllowUniversalAccessFromFileURLs(false);

            // Do not import rule cookies into the system-wide WebView cookie store.

            webView.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, String url) {
                    //只允许页面内部继续 http/https；intent://、market:// 一律拒绝
                    return !safeHttps(url);
                }

                @Override
                public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
                    return check(url, false);  // 旧接口无法确认请求方法，保留原加载行为
                }

                @Override
                @androidx.annotation.RequiresApi(21)
                public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                    if (request == null || request.getUrl() == null) return null;
                    return check(request.getUrl().toString(), "GET".equalsIgnoreCase(request.getMethod()));
                }

                private WebResourceResponse check(String url, boolean get) {
                    if (finished.get() || !safeHttps(url)) return new WebResourceResponse("text/plain", null,
                            new ByteArrayInputStream(new byte[0]));
                    String hit;
                    try {
                        hit = rule == null ? null : rule.matchVideo(url);
                    } catch (Throwable t) {
                        return null;
                    }
                    if (hit == null) return null;
                    // 拦截在 WebView IO 线程，销毁和回调必须回主线程，与超时只允许一方完成。
                    if (finished.compareAndSet(false, true)) {
                        handler.post(() -> {
                            handler.removeCallbacks(timeout);
                            destroy(holder[0]);
                            holder[0] = null;
                            if (!cancelled.get() && callback != null) callback.onFound(hit);
                        });
                    }
                    // 返回 null 会让 WebView 和代理同时下载同一份清单。只终止已命中的直链 GET。
                    if (get && hit.equals(url) && url.toLowerCase(java.util.Locale.ROOT).contains(".m3u8")) {
                        return new WebResourceResponse("application/octet-stream", null,
                                new ByteArrayInputStream(new byte[0]));
                    }
                    return null;
                }

                @Override
                public void onPageFinished(WebView view, String url) {
                    //页面加载完不等于流已发出：播放器常在 finished 之后再 XHR，
                    //记录已加载状态，等到超时再判断是否未命中
                    if (!finished.get() && safeHttps(url)) loaded.set(true);
                }

                @Override
                public void onReceivedError(WebView view, int code, String description, String url) {
                    abort(Error.LOAD_FAILED);
                }

                @Override
                @androidx.annotation.RequiresApi(23)
                public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                    if (!request.isForMainFrame()) return;
                    int status = response.getStatusCode();
                    if (status == 429) abort(Error.RATE_LIMIT);
                    else if (status == 404 || status == 410) abort(Error.NOT_FOUND);
                    else if (status == 401 || status == 402 || status == 403 || status == 407
                            || status == 451 || status == 468) abort(Error.DENIED);
                    else abort(Error.LOAD_FAILED);
                }

                private void abort(Error error) {
                    // Main document only. Never include the failing address or error text.
                    if (!finished.compareAndSet(false, true)) return;
                    handler.removeCallbacks(timeout);
                    handler.post(() -> {
                        destroy(holder[0]);
                        holder[0] = null;
                        if (!cancelled.get()) failOnce(callback, error);
                    });
                }
            });

            ViewGroup.LayoutParams params = new ViewGroup.LayoutParams(1, 1);
            ViewGroup root = activity.findViewById(android.R.id.content);
            if (root != null) root.addView(webView, params);

            Map<String, String> headers = new LinkedHashMap<>();
            if (userAgent != null && !userAgent.trim().isEmpty())
                headers.put("User-Agent", userAgent.trim());
            String origin = UrlGuard.originOf(pageUrl);
            if (!origin.isEmpty()) headers.put("Referer", origin + "/");
            webView.loadUrl(pageUrl, headers);

            handler.postDelayed(timeout, timeoutMs <= 0 ? 15000 : timeoutMs);
        } catch (Throwable t) {
            //Wear OS 等没有 WebView 实现的设备会在这里抛
            if (!finished.compareAndSet(false, true)) return () -> {};
            destroy(holder[0]);
            holder[0] = null;
            failOnce(callback, Error.UNAVAILABLE);
        }
        return () -> {
            cancelled.set(true);
            finished.set(true);
            handler.removeCallbacks(timeout);
            destroy(holder[0]);
            holder[0] = null;
        };
    }

    private static boolean safeHttps(String url) {
        return url != null && url.regionMatches(true, 0, "https://", 0, 8) && UrlGuard.isAllowed(url);
    }

    private static void destroy(WebView webView) {
        if (webView == null) return;
        try {
            ViewGroup parent = (ViewGroup) webView.getParent();
            if (parent != null) parent.removeView(webView);
            webView.stopLoading();
            webView.setWebViewClient(null);
            webView.loadUrl("about:blank");
            webView.destroy();
        } catch (Throwable ignored) {
            //销毁失败不影响结果
        }
    }

    private static void failOnce(Callback callback, Error reason) {
        if (callback != null) callback.onFail(reason);
    }
}
