package com.RobinNotBad.BiliClient.activity.settings.login;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.InflateException;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.google.android.material.card.MaterialCardView;

import org.json.JSONObject;

/**
 * 极验人机验证页面。
 * 直接加载极验官方JS并在WebView中完成验证，不依赖任何第三方SDK（保持项目"不引依赖"的约定）。
 * 验证结果通过JS桥回传，调用方用 startActivityForResult 接收。
 */
public class CaptchaWebViewActivity extends BaseActivity {

    public static final String EXTRA_GT = "gt";
    public static final String EXTRA_CHALLENGE = "challenge";
    public static final String RESULT_CHALLENGE = "geetest_challenge";
    public static final String RESULT_VALIDATE = "geetest_validate";
    public static final String RESULT_SECCODE = "geetest_seccode";

    private static final String SAVED_ZOOM_STEPS = "captcha_zoom_steps";
    private static final int MIN_ZOOM_STEPS = -5;
    private static final int MAX_ZOOM_STEPS = 7;

    // initial-scale 只用于首次布局；动态修改它不会可靠改变当前缩放。
    // 部分旧 WebView 不对 fixed 弹层应用根节点 zoom。用不可见哨兵实测，再退回到
    // 缩放整个 body：transform 会给普通内容和 fixed 弹层建立共同的坐标系。
    private static final String VIEWPORT_SCRIPT =
            "function rootZoomScalesFixed() {\n" +
            "  var root = document.documentElement;\n" +
            "  var probe = document.createElement('div');\n" +
            "  probe.style.cssText = 'position:fixed;top:0;left:0;width:100px;height:1px;visibility:hidden;';\n" +
            "  document.body.appendChild(probe);\n" +
            "  root.style.zoom = '0.5';\n" +
            "  var scaled = probe.getBoundingClientRect().width < 75;\n" +
            "  root.style.zoom = '';\n" +
            "  document.body.removeChild(probe);\n" +
            "  return scaled;\n" +
            "}\n" +
            "var useRootZoom = rootZoomScalesFixed();\n" +
            "function setCaptchaZoom(steps) {\n" +
            "  var root = document.documentElement;\n" +
            "  var width = window.innerWidth;\n" +
            "  var height = window.innerHeight;\n" +
            "  if (!width || !height) return;\n" +
            "  var inset = roundViewport ? 0.78 : 1;\n" +
            // 极验的浮层是 fixed，#captcha 的 max-width 约束不到它。给常见 300px 级浮层留净空。
            "  var fit = Math.min(1, width * inset / 360, height * inset / 360);\n" +
            "  var scale = fit * Math.pow(1.18, steps);\n" +
            "  if (useRootZoom) {\n" +
            "    root.style.zoom = scale;\n" +
            "  } else {\n" +
            "    var body = document.body;\n" +
            "    root.style.overflow = 'hidden';\n" +
            "    body.style.width = width / scale + 'px';\n" +
            "    body.style.height = body.style.minHeight = height / scale + 'px';\n" +
            "    body.style.webkitTransformOrigin = body.style.transformOrigin = '0 0';\n" +
            "    body.style.webkitTransform = body.style.transform = 'scale(' + scale + ')';\n" +
            "  }\n" +
            "  zoomSteps = steps;\n" +
            "}\n" +
            "window.addEventListener('resize', function() { setCaptchaZoom(zoomSteps); });\n" +
            "setCaptchaZoom(zoomSteps);\n";

    //与网页端保持一致的移动端UA，避免极验按桌面版渲染
    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 10; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36";

    private WebView webView;
    private int zoomSteps;
    private boolean roundViewport;
    private MaterialCardView zoomIn;
    private MaterialCardView zoomOut;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScreenProfile.Profile profile = ScreenProfile.current(this);
        // 即使关闭了圆屏适配，物理圆屏也不能把验证页的操作键摆到表盘外。
        roundViewport = profile.deviceRound || profile.specialPagesRound;
        if (savedInstanceState != null) {
            zoomSteps = clampZoomSteps(savedInstanceState.getInt(SAVED_ZOOM_STEPS, 0));
        }
        try {
            setContentView(R.layout.activity_captcha_webview);
        } catch (InflateException e) {
            //系统 WebView 服务缺失/被禁用时，<WebView> 节点膨胀即抛异常（真机案例：M2505W1 / Android 14）
            //此时不能闪退，改为展示指引页
            Logu.e("验证码页 WebView 膨胀失败: " + e.getMessage());
            showWebViewUnavailable();
            return;
        }
        setPageName("人机验证");

        String gt = getIntent().getStringExtra(EXTRA_GT);
        String challenge = getIntent().getStringExtra(EXTRA_CHALLENGE);

        if (gt == null || challenge == null) {
            MsgUtil.showMsg("验证参数错误");
            setResult(RESULT_CANCELED);
            finish();
            return;
        }

        try {
            initZoomControls();
            initWebView(gt, challenge);
        } catch (Exception e) {
            //膨胀成功但 WebView 运行期仍然坏掉的情况，同样兜底而不是崩
            Logu.e("验证码页 WebView 初始化失败: " + e.getMessage());
            showWebViewUnavailable();
        }
    }

    /**
     * 探测系统 WebView 是否可用，供登录流程在拉起本页前预检查。
     * 只有能确定"没有 WebView 实现"时才返回 false；其余情况（含探测异常、低版本系统）一律放行，
     * 避免误伤特殊 ROM，真正的兜底由本页的异常处理承担。
     */
    public static boolean isWebViewAvailable() {
        if (Build.VERSION.SDK_INT < 26) return true;
        try {
            return WebView.getCurrentWebViewPackage() != null;
        } catch (Exception e) {
            Logu.e("WebView 可用性探测异常，按可用放行: " + e.getMessage());
            return true;
        }
    }

    /**
     * WebView 不可用时的指引页，替代闪退。
     * 提供"打开系统设置"入口，方便用户启用 Android System WebView。
     */
    private void showWebViewUnavailable() {
        setPageName("人机验证");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        int pad = dp(24);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(0xFFF5F5F5);

        TextView title = new TextView(this);
        title.setText("无法加载人机验证");
        title.setTextSize(18f);
        title.setTextColor(0xFF333333);
        title.setGravity(Gravity.CENTER);

        TextView desc = new TextView(this);
        desc.setText("本机的系统 WebView 服务缺失、被禁用或正在更新，验证码页面无法显示。\n\n" +
                "请到系统设置中启用「Android System WebView」（或安装 Chrome）后重试。");
        desc.setTextSize(14f);
        desc.setTextColor(0xFF666666);
        desc.setGravity(Gravity.CENTER);
        desc.setPadding(0, dp(12), 0, dp(20));

        Button openSettings = new Button(this);
        openSettings.setText("打开系统设置");
        openSettings.setOnClickListener(v -> openWebViewSettings());

        Button close = new Button(this);
        close.setText("关闭");
        close.setOnClickListener(v -> {
            setResult(RESULT_CANCELED);
            finish();
        });

        root.addView(title);
        root.addView(desc);
        root.addView(openSettings);
        root.addView(close);
        setContentView(root);
    }

    /**
     * 依次尝试跳转各 WebView provider 的应用详情页，都跳不了就退到系统设置首页。
     */
    private void openWebViewSettings() {
        String[] providers = {"com.google.android.webview", "com.android.webview", "com.android.chrome"};
        for (String pkg : providers) {
            try {
                Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + pkg));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                return;
            } catch (Exception ignored) {
                //该 provider 不存在或无法打开，试下一个
            }
        }
        try {
            startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            MsgUtil.showMsg("请手动到系统设置中启用 Android System WebView");
        }
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    private void initZoomControls() {
        zoomIn = findViewById(R.id.btnZoomIn);
        zoomOut = findViewById(R.id.btnZoomOut);
        MaterialCardView zoomReset = findViewById(R.id.btnZoomReset);
        zoomIn.setOnClickListener(v -> setZoomSteps(zoomSteps + 1));
        zoomOut.setOnClickListener(v -> setZoomSteps(zoomSteps - 1));
        zoomReset.setOnClickListener(v -> setZoomSteps(0));
        updateZoomButtons();

        if (roundViewport) {
            View root = findViewById(R.id.captcha_root);
            View zoomBar = findViewById(R.id.zoomBar);
            root.addOnLayoutChangeListener((v, left, top, right, bottom,
                                              oldLeft, oldTop, oldRight, oldBottom) -> {
                int diameter = Math.min(right - left, bottom - top);
                if (diameter <= 0) return;
                RelativeLayout.LayoutParams params = (RelativeLayout.LayoutParams) zoomBar.getLayoutParams();
                int width = Math.round(diameter * 0.58f);
                int bottomMargin = Math.round(diameter * 0.11f);
                if (params.width == width && params.bottomMargin == bottomMargin) return;
                params.width = width;
                params.bottomMargin = bottomMargin;
                zoomBar.setLayoutParams(params);
            });
        }
    }

    static int clampZoomSteps(int steps) {
        return Math.max(MIN_ZOOM_STEPS, Math.min(MAX_ZOOM_STEPS, steps));
    }

    private void setZoomSteps(int steps) {
        zoomSteps = clampZoomSteps(steps);
        updateZoomButtons();
        applyZoom();
    }

    private void updateZoomButtons() {
        boolean canShrink = zoomSteps > MIN_ZOOM_STEPS;
        boolean canGrow = zoomSteps < MAX_ZOOM_STEPS;
        zoomOut.setEnabled(canShrink);
        zoomOut.setAlpha(canShrink ? 1f : 0.5f);
        zoomIn.setEnabled(canGrow);
        zoomIn.setAlpha(canGrow ? 1f : 0.5f);
    }

    private void applyZoom() {
        if (webView != null) {
            webView.evaluateJavascript("if (typeof setCaptchaZoom === 'function') setCaptchaZoom("
                    + zoomSteps + ");", null);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putInt(SAVED_ZOOM_STEPS, zoomSteps);
        super.onSaveInstanceState(outState);
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void initWebView(String gt, String challenge) {
        webView = findViewById(R.id.captchaWebView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setUseWideViewPort(true);
        //验证码页面无需本地文件访问，关掉危险开关以降低攻击面
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        if (Build.VERSION.SDK_INT >= 16) {
            settings.setAllowUniversalAccessFromFileURLs(false);
            settings.setAllowFileAccessFromFileURLs(false);
        }
        //极验脚本为https，禁止混合内容
        if (Build.VERSION.SDK_INT >= 21)
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setUserAgentString(USER_AGENT);

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        if (Build.VERSION.SDK_INT >= 21) cookieManager.setAcceptThirdPartyCookies(webView, true);

        webView.addJavascriptInterface(new CaptchaJsInterface(), "Android");
        //必须设置WebViewClient，否则页面跳转会被系统浏览器接管
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                applyZoom();
            }
        });

        webView.loadDataWithBaseURL("https://www.bilibili.com/", buildCaptchaHtml(gt, challenge), "text/html", "UTF-8", null);
    }

    private String buildCaptchaHtml(String gt, String challenge) {
        return "<!DOCTYPE html>\n" +
                "<html>\n" +
                "<head>\n" +
                "<meta charset=\"utf-8\">\n" +
                "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, minimum-scale=1.0, maximum-scale=1.0\">\n" +
                "<style>\n" +
                "  * { margin: 0; padding: 0; box-sizing: border-box; }\n" +
                "  body { display: flex; justify-content: center; align-items: center; min-height: 100vh; background: #f5f5f5; padding: 16px; }\n" +
                "  #captcha { width: 100%; max-width: 320px; }\n" +
                "  .loading { text-align: center; color: #666; padding: 40px 0; font-size: 14px; }\n" +
                "  .error { text-align: center; color: #e74c3c; padding: 40px 0; font-size: 14px; }\n" +
                "  .retry-btn { margin-top: 12px; padding: 10px 24px; background: #00a1d6; color: white; border: none; border-radius: 4px; cursor: pointer; font-size: 14px; }\n" +
                "</style>\n" +
                "</head>\n" +
                "<body>\n" +
                "<div id=\"captcha\"><div class=\"loading\">正在加载验证码...</div></div>\n" +
                "<script>\n" +
                //gt/challenge 是服务端返回值，必须转义成合法的 JS 字符串字面量再注入，
                //否则可被构造成闭合单引号注入任意 JS（ 进而调用本页的 JS 桥伪造验证结果）
                "var gt = " + JSONObject.quote(gt) + ";\n" +
                "var challenge = " + JSONObject.quote(challenge) + ";\n" +
                "var roundViewport = " + roundViewport + ";\n" +
                "var zoomSteps = " + zoomSteps + ";\n" +
                VIEWPORT_SCRIPT +
                "var captchaEl = document.getElementById('captcha');\n" +
                "\n" +
                "function loadScript(url, callback) {\n" +
                "  var script = document.createElement('script');\n" +
                "  script.type = 'text/javascript';\n" +
                "  script.src = url;\n" +
                "  script.onload = function() { callback(null); };\n" +
                "  script.onerror = function() { callback(new Error('Load failed')); };\n" +
                "  document.body.appendChild(script);\n" +
                "}\n" +
                "\n" +
                "function initCaptcha() {\n" +
                "  captchaEl.innerHTML = '<div class=\"loading\">正在加载验证码...</div>';\n" +
                "  loadScript('https://static.geetest.com/static/js/gt.0.4.9.js', function(err) {\n" +
                "    if (err) {\n" +
                "      captchaEl.innerHTML = '<div class=\"error\">加载核心库失败<br><button class=\"retry-btn\" onclick=\"initCaptcha()\">重试</button></div>';\n" +
                "      return;\n" +
                "    }\n" +
                "    loadScript('https://static.geetest.com/static/js/click.3.1.2.js', function(err2) {\n" +
                "      if (err2) {\n" +
                "        captchaEl.innerHTML = '<div class=\"error\">加载验证库失败<br><button class=\"retry-btn\" onclick=\"initCaptcha()\">重试</button></div>';\n" +
                "        return;\n" +
                "      }\n" +
                "      if (typeof initGeetest === 'undefined') {\n" +
                "        captchaEl.innerHTML = '<div class=\"error\">初始化失败<br><button class=\"retry-btn\" onclick=\"initCaptcha()\">重试</button></div>';\n" +
                "        return;\n" +
                "      }\n" +
                "      initGeetest({\n" +
                "        gt: gt,\n" +
                "        challenge: challenge,\n" +
                "        new_captcha: true,\n" +
                "        product: 'popup',\n" +
                "        offline: false,\n" +
                "        type: 'click',\n" +
                "        https: true\n" +
                "      }, function(captchaObj) {\n" +
                "        captchaEl.innerHTML = '';\n" +
                "        captchaObj.appendTo('#captcha');\n" +
                "        captchaObj.onReady(function() {});\n" +
                "        captchaObj.onSuccess(function() {\n" +
                "          var result = captchaObj.getValidate();\n" +
                "          if (result && result.geetest_validate) {\n" +
                "            var seccode = result.geetest_seccode || (result.geetest_validate + '|jordan');\n" +
                "            Android.onCaptchaResult(\n" +
                "              result.geetest_challenge || challenge,\n" +
                "              result.geetest_validate,\n" +
                "              seccode\n" +
                "            );\n" +
                "          } else {\n" +
                "            Android.onCaptchaError('验证结果为空');\n" +
                "          }\n" +
                "        });\n" +
                "        captchaObj.onError(function(err) {\n" +
                "          Android.onCaptchaError('验证失败: ' + (err && err.msg || '网络错误'));\n" +
                "        });\n" +
                "        captchaObj.verify();\n" +
                "      });\n" +
                "    });\n" +
                "  });\n" +
                "}\n" +
                "\n" +
                "initCaptcha();\n" +
                "</script>\n" +
                "</body>\n" +
                "</html>";
    }

    private class CaptchaJsInterface {
        @JavascriptInterface
        public void onCaptchaResult(String challenge, String validate, String seccode) {
            runOnUiThread(() -> {
                Intent data = new Intent();
                data.putExtra(RESULT_CHALLENGE, challenge);
                data.putExtra(RESULT_VALIDATE, validate);
                data.putExtra(RESULT_SECCODE, seccode);
                setResult(RESULT_OK, data);
                finish();
            });
        }

        @JavascriptInterface
        public void onCaptchaError(String errorMsg) {
            runOnUiThread(() -> {
                MsgUtil.showMsg(errorMsg);
                setResult(RESULT_CANCELED);
                finish();
            });
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
