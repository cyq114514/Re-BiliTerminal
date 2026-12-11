package com.RobinNotBad.BiliClient.activity;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.InflateException;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.settings.login.CaptchaWebViewActivity;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.WebViewCookieSync;

import java.lang.ref.WeakReference;
import java.util.Locale;

/**
 * 内置网页页（系统 WebView）。
 *
 * <p>用途：B 站 Toy 网页互动内容（{@code www.bilibili.com/toy/<slug>/index.html}）等必须在
 * 网页里才能玩/看的内容。此前这类链接统一走 {@code Intent.ACTION_VIEW} 交给系统浏览器，
 * App 里的登录态、返回栈和主题都会丢；这里用设备自带 WebView 打开，并同步 App 的 B 站 Cookie。
 *
 * <p>不跳浏览器的关键：必须设置 {@link WebViewClient}——没有它时 WebView 会把导航请求转给
 * 系统浏览器；{@link #handleUrl} 只把非 http(s) 的深链交给外部应用。
 *
 * <p>系统 WebView 缺失/被禁用时（部分手表/精简 ROM）显示指引页，不闪退。
 */
public class WebViewActivity extends BaseActivity {

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_TITLE = "title";

    /** 与网页端一致的移动端 UA；Toy 页面按移动端布局渲染 */
    private static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 10; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36";

    private WebView webView;
    private boolean initialPageReady;
    private boolean resumed;
    private ProgressBar progressBar;
    private TextView errorView;
    /** 调用方指定的标题；为空时用网页标题 */
    private String fixedTitle;
    /** 最初打开的页面；登录回跳 bilibili://root 时回到这里 */
    private String originalUrl;

    public static void start(Context context, String url) {
        start(context, url, null);
    }

    /**
     * 系统 WebView 是否可用。仅做包级探测，真正的膨胀失败由 onCreate 的 showUnavailable 兜底；
     * 这里拦截是为了避免"进入一个没有返回出口的页面"卡死用户。
     */
    private static boolean isWebViewUsable(Context context) {
        return CaptchaWebViewActivity.isWebViewAvailable();
    }

    public static void start(Context context, String url, @Nullable String title) {
        if (context == null || url == null) return;
        String target = normalize(url);
        if (target.isEmpty()) return;
        //系统无 WebView 时不要进入本页：一旦进入，&lt;WebView&gt; 膨胀失败或空页面在
        //「禁用返回键」开关下会卡死（用户反馈：进去了出不来，只能强制关软件）。
        //在入口直接拦截并提示，页面都不会打开，自然不存在"出不来"。
        if (!isWebViewUsable(context)) {
            MsgUtil.showMsg("当前系统未安装 WebView 组件，无法打开网页\n请在系统设置中启用 Android System WebView");
            return;
        }
        Intent intent = new Intent(context, WebViewActivity.class);
        intent.putExtra(EXTRA_URL, target);
        if (title != null && !title.isEmpty()) intent.putExtra(EXTRA_TITLE, title);
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
        } catch (ActivityNotFoundException e) {
            MsgUtil.showMsg("打不开网页");
        }
    }

    /**
     * 统一补协议；{@code bilibili://browser/?url=...} 这类深链先取出真正要加载的网页地址。
     *
     * @return 可交给 WebView 的地址；取不到返回空串
     */
    public static String normalize(String url) {
        if (url == null) return "";
        String text = url.trim();
        if (text.isEmpty()) return "";
        if (text.startsWith("bilibili://")) {
            try {
                String inner = Uri.parse(text).getQueryParameter("url");
                if (inner != null && !inner.isEmpty()) text = inner.trim();
            } catch (Throwable ignored) {
            }
        }
        if (text.startsWith("//")) return "https:" + text;
        if (!text.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*")) return "https://" + text;
        return text;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        String url = normalize(getIntent().getStringExtra(EXTRA_URL));
        fixedTitle = getIntent().getStringExtra(EXTRA_TITLE);
        originalUrl = url;

        if (url.isEmpty()) {
            showUnavailable("网页地址无效");
            return;
        }
        if (!CaptchaWebViewActivity.isWebViewAvailable()) {
            showUnavailable(null);
            return;
        }

        long started = SystemClock.uptimeMillis();
        Logu.d("webview", "开始加载系统 WebView");
        try {
            setContentView(R.layout.activity_webview);
        } catch (InflateException e) {
            //系统 WebView 服务缺失/被禁用时，<WebView> 节点膨胀即抛异常
            Logu.e("webview", "WebView 膨胀失败：" + e.getMessage());
            showUnavailable(null);
            return;
        }

        Logu.d("webview", "系统 WebView 加载耗时 " + (SystemClock.uptimeMillis() - started) + "ms");
        setPageName(fixedTitle != null && !fixedTitle.isEmpty() ? fixedTitle : "网页");

        View top = findViewById(R.id.top);
        if (top != null) top.setOnClickListener(v -> navigateBack());

        progressBar = findViewById(R.id.webProgress);
        errorView = findViewById(R.id.webError);
        if (progressBar != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            progressBar.setProgressTintList(ColorStateList.valueOf(ThemeManager.getPrimary()));
        }
        if (errorView != null) {
            errorView.setOnClickListener(v -> {
                errorView.setVisibility(View.GONE);
                if (webView != null) webView.reload();
            });
        }

        webView = findViewById(R.id.webView);
        if (webView == null) {
            showUnavailable(null);
            return;
        }
        initWebView();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void initWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setLoadsImagesAutomatically(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        //Toy 可能有音效/动画，不要求用户先点一下才播放
        settings.setMediaPlaybackRequiresUserGesture(false);
        //网页没有上传本地文件的需求，关掉危险开关降低攻击面
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        //target=_blank/window.open 交给 onWindowCreate 接回当前页，不新开浏览器（API 1+）
        settings.setSupportMultipleWindows(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setUserAgentString(USER_AGENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            //Toy 页可能加载 http 图片/音频；兼容模式只放宽混合内容，不关同源策略
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        }

        webView.setBackgroundColor(Color.BLACK);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String target) {
                return handleUrl(view, target);
            }

            @Override
            public void onPageFinished(WebView view, String target) {
                if (progressBar != null) progressBar.setVisibility(View.GONE);
            }

            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                //只处理主文档失败：子资源 404 不应该盖住已经渲染出来的页面
                if (failingUrl == null || view.getUrl() == null || !failingUrl.equals(view.getUrl())) return;
                if (progressBar != null) progressBar.setVisibility(View.GONE);
                if (errorView != null) errorView.setVisibility(View.VISIBLE);
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (progressBar == null) return;
                if (newProgress >= 100) {
                    progressBar.setVisibility(View.GONE);
                } else {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(newProgress);
                }
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                if ((fixedTitle == null || fixedTitle.isEmpty()) && title != null && !title.isEmpty()) {
                    setPageName(title);
                }
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                //target=_blank/window.open：不新开浏览器，把目标地址接回当前 WebView
                WebView popup = new WebView(WebViewActivity.this);
                popup.setWebViewClient(new WebViewClient() {
                    @Override
                    public void onPageStarted(WebView v, String target, Bitmap favicon) {
                        loadFromPopup(v, target);
                    }

                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, String target) {
                        loadFromPopup(v, target);
                        return true;
                    }
                });
                try {
                    WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                    transport.setWebView(popup);
                    resultMsg.sendToTarget();
                    return true;
                } catch (Throwable t) {
                    popup.destroy();
                    return false;
                }
            }

            @Override
            public void onCloseWindow(WebView window) {
                //登录/授权页用 window.close() 收尾时回到 Toy 页，而不是让内置页停在空白或退出
                reloadOriginal();
            }
        });

        webView.setDownloadListener((target, userAgent, contentDisposition, mimeType, contentLength) -> {
            //下载属于离开网页的独立动作，交给系统下载器/浏览器；网页内的游玩不受影响
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(target)));
            } catch (ActivityNotFoundException e) {
                MsgUtil.showMsg("没有可下载此文件的应用");
            }
        });

        // 登录态就绪后才发出首个网页请求。排队期间页面仍可返回。
        WeakReference<WebViewActivity> owner = new WeakReference<>(this);
        WebViewCookieSync.sync(manager -> {
            WebViewActivity activity = owner.get();
            if (activity != null) activity.onCookiesReady(manager);
        });
    }

    private void onCookiesReady(@Nullable CookieManager manager) {
        if (webView == null || isFinishing() || isDestroyed()) return;
        if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                manager.setAcceptThirdPartyCookies(webView, true);
            } catch (RuntimeException | LinkageError e) {
                Logu.e("webview", "设置网页 Cookie 策略失败：" + e.getClass().getSimpleName());
            }
        }
        initialPageReady = true;
        openInitialPageIfReady();
    }

    private void openInitialPageIfReady() {
        if (!resumed || !initialPageReady || webView == null || isFinishing()) return;
        initialPageReady = false;
        webView.loadUrl(originalUrl);
    }

    private void loadFromPopup(WebView popup, String target) {
        if (target != null && !target.startsWith("about:")) {
            //走同一套 URL 分流：http(s) 载入当前页，深链/外部 scheme 不在主 WebView 里硬加载
            if (!handleUrl(webView != null ? webView : popup, target) && webView != null) {
                webView.loadUrl(target);
                if (progressBar != null) progressBar.setVisibility(View.VISIBLE);
            }
        }
        try {
            popup.stopLoading();
            popup.destroy();
        } catch (Throwable ignored) {
        }
    }

    /**
     * @return true = 已消费（不再交给 WebView）；false = 继续在当前 WebView 内加载
     */
    private boolean handleUrl(WebView view, String target) {
        if (target == null || target.isEmpty()) return false;
        Uri uri;
        try {
            uri = Uri.parse(target);
        } catch (Throwable t) {
            return false;
        }
        String scheme = uri.getScheme();
        if (scheme == null) return false;
        scheme = scheme.toLowerCase(Locale.ROOT);

        switch (scheme) {
            case "http":
            case "https":
            case "about":
            case "data":
            case "blob":
                //站内导航/页面内跳转都留在 WebView，绝不交给系统浏览器
                return false;
            case "intent":
                return handleIntent(view, target);
            case "bilibili":
                return handleBilibiliScheme(view, uri);
            default:
                break;
        }

        //非 B 站深链（tel/mailto/weixin/alipays 等）才交给系统
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException e) {
            MsgUtil.showMsg("没有可处理此链接的应用！");
        } catch (Throwable t) {
            Logu.e("webview", "打开外部链接失败：" + t);
        }
        return true;
    }

    /**
     * B 站网页里的 intent:// 深链。
     *
     * <p>登录/唤端链路会带 {@code intent://...;package=tv.danmaku.bili}，直接 startActivity 会把用户
     * 丢到 B 站 App 或浏览器（表现就是「点登录直接退出去」）。这里优先取 intent 里的 http(s) 地址
     * 或 {@code browser_fallback_url} 留在 WebView；目标是 B 站 App 又没有网页兜底时只提示，不跳走。
     */
    private boolean handleIntent(WebView view, String target) {
        try {
            Intent intent = Intent.parseUri(target, Intent.URI_INTENT_SCHEME);
            String data = intent.getDataString();
            if (data != null && (data.startsWith("http://") || data.startsWith("https://"))) {
                view.loadUrl(data);
                return true;
            }
            String fallback = intent.getStringExtra("browser_fallback_url");
            if (fallback != null && !fallback.isEmpty()) {
                view.loadUrl(fallback);
                return true;
            }
            String pkg = intent.getPackage();
            ComponentName component = intent.getComponent();
            String componentPkg = component != null ? component.getPackageName() : null;
            if ("tv.danmaku.bili".equals(pkg) || "tv.danmaku.bili".equals(componentPkg)) {
                MsgUtil.showMsg("该操作需要在哔哩哔哩 App 内完成");
                return true;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Throwable t) {
            MsgUtil.showMsg("无法打开外部应用");
        }
        return true;
    }

    /**
     * B 站自定义 scheme（{@code bilibili://...}）。
     *
     * <p>不能把未知深链交给系统：登录成功回跳、唤端按钮都会走这里，交给系统就等于退出内置页。
     * 能还原成网页地址的还原，登录类深链落到 passport 网页登录，{@code bilibili://root}
     * 视为「登录/操作完成，回到原页面」，其余只提示不跳走。
     */
    private boolean handleBilibiliScheme(WebView view, Uri uri) {
        String inner = uri.getQueryParameter("url");
        if (inner != null && !inner.isEmpty()) {
            view.loadUrl(inner);
            return true;
        }

        String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
        if ("root".equals(host)) {
            reloadOriginal();
            return true;
        }
        if ("login".equals(host) || "passport".equals(host)
                || (uri.getPath() != null && uri.getPath().startsWith("/login"))) {
            //B 站 H5 登录页：留在 WebView 里完成，登录成功后 Cookie 会写进 WebView
            view.loadUrl("https://passport.bilibili.com/login");
            return true;
        }

        String web = toWebUrl(uri);
        if (web != null) {
            view.loadUrl(web);
            return true;
        }

        Logu.d("webview", "忽略未映射的 B 站深链：" + uri);
        MsgUtil.showMsg("该操作需要在哔哩哔哩 App 内完成");
        return true;
    }

    /** 把常见 B 站深链还原成网页地址；还原不了返回 null（包级可见便于单测） */
    @Nullable
    static String toWebUrl(Uri uri) {
        String host = uri.getHost();
        if (host == null) return null;
        String path = uri.getPath() != null ? uri.getPath() : "";
        String last = lastSegment(path);
        switch (host) {
            case "video":
                return last == null ? null : "https://www.bilibili.com/video/" + last;
            case "space":
                return last == null ? null : "https://space.bilibili.com/" + last;
            case "live":
                return last == null ? null : "https://live.bilibili.com/" + last;
            case "toy": {
                //bilibili://toy/detail/{id}?toy_origin_url=...：分享/跳转时带了原始网页地址
                String origin = uri.getQueryParameter("toy_origin_url");
                if (origin != null && !origin.isEmpty()) return origin;
                return last == null ? null : "https://www.bilibili.com/toy/" + last + "/index.html";
            }
            default:
                return null;
        }
    }

    @Nullable
    private static String lastSegment(String path) {
        String p = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        int index = p.lastIndexOf('/');
        String last = index >= 0 ? p.substring(index + 1) : p;
        return last.isEmpty() ? null : last;
    }

    /** 登录/操作回跳 bilibili://root：重新加载最初打开的页面，让它读到新 Cookie */
    private void reloadOriginal() {
        if (webView != null && originalUrl != null && !originalUrl.isEmpty()) {
            if (progressBar != null) progressBar.setVisibility(View.VISIBLE);
            webView.loadUrl(originalUrl);
        }
    }

    private void navigateBack() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            finish();
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            //先退网页历史，再退页面
            webView.goBack();
            return;
        }
        //无 WebView 的指引页（webView==null）：绕过全局「禁用返回键」开关直接退出，
        //否则用户会被困在这个页面（用户反馈"进去了出不来"）。
        if (webView == null) {
            finish();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onPause() {
        resumed = false;
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (webView != null) webView.onResume();
        openInitialPageIfReady();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            try {
                webView.stopLoading();
                webView.loadUrl("about:blank");
                webView.setWebChromeClient(null);
                webView.setWebViewClient(null);
                webView.removeAllViews();
                webView.destroy();
            } catch (Throwable t) {
                Logu.e("webview", "释放 WebView 失败：" + t);
            }
            webView = null;
        }
        super.onDestroy();
    }

    /** 系统 WebView 缺失/被禁用时的指引页，替代闪退 */
    private void showUnavailable(@Nullable String message) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(0xFF101012);

        TextView tip = new TextView(this);
        tip.setText(message != null ? message : "系统 WebView 不可用\n请安装或启用 Android System WebView");
        tip.setTextColor(0xFFEBE0E2);
        tip.setTextSize(14);
        tip.setGravity(Gravity.CENTER);
        root.addView(tip);

        Button settings = new Button(this);
        settings.setText("打开系统设置");
        settings.setOnClickListener(v -> openWebViewSettings());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = pad;
        root.addView(settings, params);

        //返回出口：本页没有常规顶栏返回键，且全局「禁用返回键」开关会让系统返回失效，
        //用户曾因此在无 WebView 的页面上卡死只能强关软件。这里显式 finish() 兜底。
        Button back = new Button(this);
        back.setText("返回");
        back.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        backParams.topMargin = pad / 2;
        root.addView(back, backParams);

        setContentView(root);
    }

    private void openWebViewSettings() {
        String[] providers = {"com.google.android.webview", "com.android.webview", "com.android.chrome"};
        for (String pkg : providers) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            } catch (Throwable ignored) {
                //该 provider 不存在或无法打开，试下一个
            }
        }
        try {
            startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable e) {
            MsgUtil.showMsg("请手动到系统设置中启用 Android System WebView");
        }
    }
}
