package com.RobinNotBad.BiliClient.util;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;

import androidx.annotation.NonNull;

import com.RobinNotBad.BiliClient.R;

import org.conscrypt.Conscrypt;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.security.KeyStore;
import java.security.Provider;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.zip.Inflater;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 被 luern0313 创建于 2019/10/13.
 * #以下代码来源于腕上哔哩的开源项目，感谢开源者做出的贡献！
 */

public class NetWorkUtil {
    private static final AtomicReference<OkHttpClient> INSTANCE = new AtomicReference<>();

    /**
     * HTTP 请求追踪总开关（默认关闭）。由设置项 {@code dev_http_trace} 控制，
     * 关闭时拦截器只做一次布尔判断，不分配对象、不读响应体、不改变任何请求行为。
     */
    public static volatile boolean HTTP_TRACE = false;

    public static void withCallScope(NetworkCallScope scope, Runnable work) {
        try (NetworkCallScope.Binding ignored = scope.bind()) {
            work.run();
        }
    }

    public static class Inet4Selector implements Dns {
        @NonNull
        @Override
        public List<InetAddress> lookup(@NonNull String hostname) throws UnknownHostException {
            List<InetAddress> hosts = Dns.SYSTEM.lookup(hostname);
            List<InetAddress> inet4Hosts = new ArrayList<>();
            for (InetAddress host : hosts) {
                if (host.getAddress().length == 4) inet4Hosts.add(host);
            }
            return inet4Hosts;    //筛选IPV4地址，IPV6请求有异常
        }
    }

    public static OkHttpClient getOkHttpInstance() {
        while (INSTANCE.get() == null) {
            INSTANCE.compareAndSet(null, setOkHttpSsl(new OkHttpClient.Builder())
                    .followRedirects(false)
                    //OkHttp 默认 retryOnConnectionFailure=true：连接被重置时会自行重发一次请求，
                    //而项目承诺"POST（点赞/投币/发评论/发弹幕）不重试"——弱网下服务端可能已执行成功
                    //但响应丢失，自动重发等于重复执行。幂等 GET 的重试由应用层 executeWithDoctypeRetry 负责
                    .retryOnConnectionFailure(false)
                    //最外层追踪拦截器：关闭时直接放行；开启时记录方法/脱敏URL/状态码/耗时/重定向/摘要
                    .addInterceptor(new HttpTraceInterceptor())
                    .eventListenerFactory(call -> {
                        if (!HTTP_TRACE) return okhttp3.EventListener.NONE;
                        HttpTrace.Attempt attempt = call.request().tag(HttpTrace.Attempt.class);
                        return attempt == null ? okhttp3.EventListener.NONE : new HttpTraceEventListener(attempt);
                    })
                    .addInterceptor(chain -> {
                        //手动跟跳必须在拦截器内循环：followRedirects(false) 时网络层把每个 302
                        //原样交回，chain.proceed 不会重入本拦截器，靠 request tag 累计跳数数不清
                        //（保护失效）；且跟跳前不 close 上一跳响应会泄漏连接。
                        //安全边界不变：目标必须在 B 站域名白名单内且为 https 才携带请求头跟随，
                        //否则原样返回（绝不把带 Cookie 的请求转发给任意域名，也绝不跟跳到明文 http）
                        Request request = chain.request();
                        HttpTrace.Attempt traceAttempt = request.tag(HttpTrace.Attempt.class);
                        if (traceAttempt != null) traceAttempt.redirectCoverage = true;
                        boolean accountRead = request.tag(AccountReadRequest.class) != null;
                        CommentReadAttempt comment = request.tag(CommentReadAttempt.class);
                        if (comment != null && comment.generation != accountGeneration)
                            throw new java.io.InterruptedIOException("评论会话已变更");
                        if (accountRead) requireAccountReadHop(request, request.url());
                        int hops = 0;
                        Response response = chain.proceed(request);
                        // 带资源校验符的续传请求只允许直达原始地址，不把 If-Range 转给另一资源。
                        while (response.isRedirect() && request.header("If-Range") == null
                                && request.tag(ExplicitWebSession.class) == null
                                && (comment == null || !comment.legacy)) {
                            String location = response.header("Location");
                            if (location == null) {
                                if (traceAttempt != null) traceAttempt.addRedirect(response.code(), null, false, null);
                                break;
                            }

                            //相对路径 Location 的 getScheme()/getHost() 为 null，必须判空后再比较，
                            //否则 NPE 会从拦截器直接炸掉整个请求
                            boolean isSslRedirect = false;
                            try {
                                URI redirectUri = new URI(location);
                                String scheme = redirectUri.getScheme();
                                String redirectHost = redirectUri.getHost();
                                isSslRedirect = scheme != null && !request.isHttps() && scheme.equalsIgnoreCase("https")
                                        && request.url().host().equalsIgnoreCase(redirectHost);
                            } catch (URISyntaxException ignored) {
                            }

                            if (request.url().host().equals("b23.tv") && !isSslRedirect
                                    && request.tag(RedirectHandler.class) != null) {
                                //带 handler 的调用方（短链解析）只要位置不要跟随
                                if (traceAttempt != null) traceAttempt.addRedirect(response.code(), location, false, null);
                                request.tag(RedirectHandler.class).handleRedirect(location);
                                break;
                            }

                            //resolve 同时兼容绝对与相对 Location（HttpUrl.parse 只认绝对地址）
                            HttpUrl target = request.url().resolve(location);
                            if ((!accountRead && (target == null || !target.isHttps() || !isBilibiliHost(target.host()))) || hops >= 5) {
                                if (traceAttempt != null) traceAttempt.addRedirect(response.code(), location, false, null);
                                break;
                            }
                            hops++;
                            Request follow;
                            Response next;
                            try {
                                // 私有列表不能复用普通媒体的重定向白名单；每跳只准原 API origin。
                                if (accountRead) {
                                    try { requireAccountReadHop(request, target); }
                                    catch (AccountReadRejected denied) {
                                        if (traceAttempt != null) traceAttempt.addRedirect(response.code(), location, false, null);
                                        throw denied;
                                    }
                                }
                                if (traceAttempt != null) traceAttempt.addRedirect(response.code(), location, true, target.toString());
                                if (comment != null && comment.generation != accountGeneration)
                                    throw new java.io.InterruptedIOException("评论会话已变更");
                                follow = request.newBuilder().url(target).build();
                                next = chain.proceed(follow);
                            } catch (IOException e) {
                                response.close();   //跟跳失败也不能泄漏当前响应的连接
                                throw e;
                            }
                            response.close();       //跟跳前必须关掉上一跳的响应体
                            request = follow;
                            response = next;
                        }
                        if (traceAttempt != null && response.isRedirect() && (request.header("If-Range") != null
                                || request.tag(ExplicitWebSession.class) != null || (comment != null && comment.legacy))) {
                            traceAttempt.addRedirect(response.code(), response.header("Location"), false, null);
                        }
                        return response;
                    })
                    .addInterceptor(new CookieSaveInterceptor())
                    .addNetworkInterceptor(chain -> {
                        Request request = chain.request();
                        CommentReadAttempt comment = request.tag(CommentReadAttempt.class);
                        if (comment != null && (comment.generation != accountGeneration
                                || (comment.legacy && !comment.sent.compareAndSet(false, true))))
                            throw new java.io.InterruptedIOException("评论请求已取消");
                        Response response = chain.proceed(request);
                        // OkHttp 3.x may automatically repeat a 503 with Retry-After: 0.
                        // A legacy comment page is one explicit attempt; return its status instead.
                        if (comment != null && comment.legacy && response.code() == 503)
                            return response.newBuilder().header("Retry-After", "1").build();
                        return response;
                    })
                    .dns(new Inet4Selector())
                    .pingInterval(8, TimeUnit.SECONDS)
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(16, TimeUnit.SECONDS).build());
        }
        return INSTANCE.get();
    }

    public synchronized static OkHttpClient.Builder setOkHttpSsl(OkHttpClient.Builder okhttpBuilder) {
        if (Build.VERSION.SDK_INT > 22) return okhttpBuilder;
        try {
            //老设备 TLS 协议兼容仍走 SSLSocketFactoryCompat（启用 TLSv1.1/1.2），
            //但证书校验必须用系统默认 TrustManager——此前传入的空实现 trust-all
            //会让 API≤22 设备信任任意自签证书，登录 Cookie 可被同网段中间人整体窃取
            javax.net.ssl.TrustManagerFactory tmf = javax.net.ssl.TrustManagerFactory.getInstance(
                    javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
            tmf.init((java.security.KeyStore) null);
            final X509TrustManager systemTrustManager = (X509TrustManager) tmf.getTrustManagers()[0];
            final SSLSocketFactory sslSocketFactory = new SSLSocketFactoryCompat(systemTrustManager);
            okhttpBuilder.sslSocketFactory(sslSocketFactory, systemTrustManager);
        } catch (Exception e) {
            //初始化失败不能退化成 trust-all：抛出让调用方拿到明确的初始化错误
            throw new RuntimeException(e);
        }
        return okhttpBuilder;
    }

    /**
     * 给某个独立 OkHttpClient 装「系统根 + 内置补根」的信任库（不按 SDK 版本限制）。
     * 供访问非 B 站站点（如 HiWear 论坛）使用：对方用 Let's Encrypt 新根签发时，
     * 老设备系统 CA 库缺根会直接握手失败，这里补上内置根；API≤22 仍套 TLS1.2 兼容工厂。
     * 任何失败都退回 {@link #setOkHttpSsl}。
     */
    public static OkHttpClient.Builder applyExtraRoots(OkHttpClient.Builder builder) {
        Context context = com.RobinNotBad.BiliClient.BiliTerminal.context;
        if (context == null) return setOkHttpSsl(builder);
        try {
            X509TrustManager tm = mergedTrustManager(context);
            if (Build.VERSION.SDK_INT <= 22) {
                builder.sslSocketFactory(new SSLSocketFactoryCompat(tm), tm);
            } else {
                SSLContext sslContext = SSLContext.getInstance("TLS");
                sslContext.init(null, new TrustManager[]{tm}, null);
                builder.sslSocketFactory(sslContext.getSocketFactory(), tm);
            }
        } catch (Throwable ignored) {
            return setOkHttpSsl(builder);
        }
        return builder;
    }

    /**
     * 崩溃上报通道专用的老设备 TLS 回移（API≤22）：内嵌 Conscrypt（BoringSSL），
     * 让拿不出 TLS1.2+AEAD 套件的裁剪 ROM 也能与反代/直连两端点完成握手。
     *
     * <p>为什么只在 CrashUploader 用、不放进 {@link #setOkHttpSsl}：
     * B 站 API 在这些设备上当前是通的，不动全局栈、不扩大回归面（docs/decisions-tls-backport.md）。
     *
     * <p>三个关键点：
     * <ul>
     * <li>provider 用显式实例传给 SSLContext.getInstance，不做全局 insertProviderAt——
     *     进程级 JCA 默认序不变，Glide、全局 client 等其它路径零影响；</li>
     * <li>证书校验走「系统根 + 内置补根」合并 KeyStore（见 {@link #mergedTrustManager}）：
     *     Conscrypt 只换 socket 不换信任库，4.4 系统库缺 DigiCert Global Root G2
     *     （\*.netlify.app 证书链的根，Android 5.0 才入库），不补会改死在 Trust anchor；</li>
     * <li>不再套 {@link SSLSocketFactoryCompat}：它按系统 socket 的协议表 setEnabledProtocols，
     *     会把 Conscrypt 的 TLS1.3 限回去。</li>
     * </ul>
     *
     * <p>任何初始化失败都回落 {@link #setOkHttpSsl}（TLS1.1/1.2 开关 + 系统信任）：
     * 上报失败是常态，但通道初始化必须是可诊断的降级，不能抛异常。
     */
    public static void applyCrashUploadTls(Context context, OkHttpClient.Builder builder) {
        applyCrashUploadTls(context, builder, false);
    }

    /**
     * {@code bypassSdkGate=true} 仅供仪器化测试在 API24+ 模拟器上强制验证同一份接线
     * （Apple Silicon 模拟器只有 arm64 镜像、装不了 ≤22 的复现环境，见 androidTest）。
     *
     * @return true = Conscrypt 工厂已装上；false = 走了回落或未生效
     */
    static boolean applyCrashUploadTls(Context context, OkHttpClient.Builder builder,
                                       boolean bypassSdkGate) {
        if (Build.VERSION.SDK_INT > 22 && !bypassSdkGate) return false;   //5.0+ 系统栈够用
        try {
            Provider provider = Conscrypt.newProvider();
            SSLContext sslContext = SSLContext.getInstance("TLS", provider);
            final X509TrustManager trustManager = mergedTrustManager(context);
            sslContext.init(null, new TrustManager[]{trustManager}, null);
            builder.sslSocketFactory(sslContext.getSocketFactory(), trustManager);
            //socket 工厂类名进追踪日志：验收时凭它证明 Conscrypt 真的生效了
            CrashTrace.log("上报: TLS 栈已切换 Conscrypt（"
                    + sslContext.getSocketFactory().getClass().getName() + "）");
            return true;
        } catch (Throwable t) {
            CrashTrace.log("上报: Conscrypt 初始化失败，回落兼容工厂 " + t);
            Logu.e("crash", "Conscrypt 初始化失败，回落兼容工厂 " + t);
            try {
                setOkHttpSsl(builder);
            } catch (Throwable ignored) {
            }
            return false;
        }
    }

    /**
     * 系统 AndroidCAStore 全量根 + 内置 PEM 合并成一颗 TrustManager，
     * 校验逻辑完全交给平台 PKIX（TrustManagerFactory），不手写任何验证路径。
     *
     * <p>内置两枚根（官方源下载、SHA-256 指纹核对后入库）：
     * <ul>
     * <li>DigiCert Global Root G2——\*.netlify.app 的根，Android 5.0 才进系统库，4.4 缺；</li>
     * <li>ISRG Root X1——Let's Encrypt 站点通用保险，以后换反代平台时兜底；</li>
     * <li>ISRG Root YR——Let's Encrypt 2026 年新根（Root YR 交叉签名），
     *     *.hiwear.net 当前证书链由它签发，老设备/裁剪 ROM 系统 CA 库没有会报
     *     Trust anchor for certification path not found。</li>
     * </ul>
     */
    private static X509TrustManager mergedTrustManager(Context context) throws Exception {
        KeyStore merged = KeyStore.getInstance(KeyStore.getDefaultType());
        merged.load(null, null);
        //1) 系统全部根证书原样保留：这些设备还会访问其它 https 站点，不能收窄信任面
        KeyStore system = KeyStore.getInstance("AndroidCAStore");
        system.load(null, null);
        Enumeration<String> aliases = system.aliases();
        while (aliases.hasMoreElements()) {
            String alias = aliases.nextElement();
            //targetSdk 26 起默认不信任用户自装 CA；AndroidCAStore 会同时列出 user: 条目，必须跳过
            if (alias != null && alias.startsWith("user:")) continue;
            Certificate cert = system.getCertificate(alias);
            if (cert != null) merged.setCertificateEntry("sys_" + alias, cert);
        }
        //2) 内置补根
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        int[] bundledRoots = {R.raw.digicert_global_root_g2, R.raw.isrg_root_x1, R.raw.isrg_root_yr};
        for (int rawId : bundledRoots) {
            InputStream in = context.getResources().openRawResource(rawId);
            try {
                for (Certificate cert : factory.generateCertificates(in)) {
                    merged.setCertificateEntry("bundled_" + rawId + "_" + merged.size(), cert);
                }
            } finally {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
        javax.net.ssl.TrustManagerFactory tmf = javax.net.ssl.TrustManagerFactory.getInstance(
                javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(merged);
        return (X509TrustManager) tmf.getTrustManagers()[0];
    }

    public static JSONObject getJson(String url) throws IOException, JSONException {
        return getJson(url, webHeaders, 0);
    }

    public static JSONObject getJson(String url, ArrayList<String> headers) throws IOException, JSONException {
        return getJson(url, headers, 0);
    }

    /**
     * 指定 JSON GET 的总尝试次数（含首次请求），传 <= 0 时使用全局配置（默认 5）。
     * 已带自身重试/降级逻辑的接口（如评论的 WBI 主备双路）可传较小值。
     */
    public static JSONObject getJson(String url, ArrayList<String> headers, int maxRetryTimes) throws IOException, JSONException {
        String bodyString = getBodyStringWithDoctypeRetry(url, headers, maxRetryTimes);
        if (bodyString != null) return new JSONObject(bodyString);
        throw new JSONException("在访问" + url + "时返回数据为空");
    }

    /**
     * GET for account-owned lists. Bind the Cookie and request generation in the
     * account-switch lock, then release it before the network operation.
     */
    public static JSONObject getJsonForReadAccount(String url, long mid, long generation, int maxTries)
            throws IOException, JSONException {
        JSONObject result = readJsonForAccount(buildReadAccountRequest(url, mid, generation), generation, maxTries);
        if (!isCurrentReadAccount(mid, generation)) throw new IOException("会话已变更");
        return result;
    }

    static JSONObject readJsonForAccount(Request request, long generation, int maxTries)
            throws IOException, JSONException {
        if (generation != accountGeneration) throw new IOException("会话已变更");
        String body = getBodyStringWithDoctypeRetry(request, maxTries, true);
        if (body == null || generation != accountGeneration) throw new IOException("会话已变更或返回为空");
        return new JSONObject(body);
    }

    public static synchronized boolean isCurrentReadAccount(long mid, long generation) {
        String cookie = SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, "");
        return mid > 0 && generation == accountGeneration
                && Long.toString(mid).equals(getInfoFromCookie("DedeUserID", cookie))
                && !getInfoFromCookie("SESSDATA", cookie).isEmpty();
    }

    static final String ACCOUNT_READ_API_HOST = "api.bilibili.com";

    static boolean isReadAccountOrigin(HttpUrl target) {
        return target != null && target.isHttps() && ACCOUNT_READ_API_HOST.equals(target.host())
                && target.port() == 443;
    }

    private enum AccountReadRequest { INSTANCE, PRIVATE_UNREAD }

    static final String PRIVATE_UNREAD_URL =
            "https://api.vc.bilibili.com/session_svr/v1/session_svr/single_unread";

    static boolean isPrivateUnreadTarget(HttpUrl target) {
        return target != null && PRIVATE_UNREAD_URL.equals(target.toString());
    }

    /** Exact single-unread endpoint only; no broad api.vc origin permission. */
    public static JSONObject getPrivateUnreadForReadAccount(long mid, long generation, int maxTries)
            throws IOException, JSONException {
        JSONObject result = readJsonForAccount(buildPrivateUnreadRequest(mid, generation), generation, maxTries);
        if (!isCurrentReadAccount(mid, generation)) throw new IOException("会话已变更");
        return result;
    }

    static synchronized Request buildPrivateUnreadRequest(long mid, long generation) throws IOException {
        if (!isCurrentReadAccount(mid, generation)) throw new IOException("会话已变更");
        String cookie = SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, "");
        Request.Builder request = new Request.Builder().url(PRIVATE_UNREAD_URL).get()
                .tag(Long.class, generation).tag(AccountReadRequest.class, AccountReadRequest.PRIVATE_UNREAD)
                .header("Cookie", cookie);
        ArrayList<String> headers = webHeadersWithoutCookie();
        for (int i = 0; i < headers.size(); i += 2) request.addHeader(headers.get(i), headers.get(i + 1));
        return request.build();
    }

    private static final class AccountReadRejected extends IOException {
        AccountReadRejected() { super("只读请求的来源或账号已变更"); }
    }

    private static void requireAccountReadHop(Request request, HttpUrl target) throws AccountReadRejected {
        Long generation = request.tag(Long.class);
        AccountReadRequest scope = request.tag(AccountReadRequest.class);
        boolean targetAllowed = scope == AccountReadRequest.PRIVATE_UNREAD
                ? isPrivateUnreadTarget(target) : isReadAccountOrigin(target);
        if (generation == null || generation != accountGeneration || !targetAllowed) {
            throw new AccountReadRejected();
        }
    }

    static Request.Builder markReadAccount(Request.Builder request, long generation) {
        return request.tag(Long.class, generation).tag(AccountReadRequest.class, AccountReadRequest.INSTANCE);
    }

    static synchronized Request buildReadAccountRequest(String url, long mid, long generation) throws IOException {
        HttpUrl target = HttpUrl.parse(url);
        if (!isReadAccountOrigin(target) || !isCurrentReadAccount(mid, generation)) {
            throw new IOException("无效的只读请求或会话已变更");
        }
        String cookie = SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, "");
        Request.Builder request = markReadAccount(new Request.Builder().url(target).get(), generation)
                .header("Cookie", cookie);
        ArrayList<String> headers = webHeadersWithoutCookie();
        for (int i = 0; i < headers.size(); i += 2) request.addHeader(headers.get(i), headers.get(i + 1));
        return request.build();
    }

    public static JSONObject getJsonNoCookie(String url) throws IOException, JSONException {
        String bodyString = getBodyStringWithDoctypeRetry(url, webHeadersWithoutCookie());
        if (bodyString != null) return new JSONObject(bodyString);
        throw new JSONException("在访问" + url + "时返回数据为空");
    }

    public static JSONObject getJsonPrivacy(String url) throws IOException, JSONException {
        ArrayList<String> headers = new ArrayList<>(webHeaders);
        //按 key 定位 Cookie 项，不依赖固定下标（webHeaders 的第 0/1 项不保证永远是 Cookie）
        for (int i = 0; i < headers.size(); i += 2)
            if (headers.get(i).equalsIgnoreCase("Cookie")) headers.set(i + 1, CookieGenerator.getCookieString(false));
        String bodyString = getBodyStringWithDoctypeRetry(url, headers);
        if (bodyString != null) return new JSONObject(bodyString);
        throw new JSONException("在访问" + url + "时返回数据为空");
    }

    /**当前全局请求头的副本，但剥离 Cookie（媒体/公开资源的请求不应携带登录会话）。*/
    public static ArrayList<String> webHeadersWithoutCookie() {
        ArrayList<String> snapshot = webHeaders;
        ArrayList<String> headers = new ArrayList<>(snapshot.size());
        for (int i = 0; i < snapshot.size(); i += 2) {
            if (snapshot.get(i).equalsIgnoreCase("Cookie")) continue;
            headers.add(snapshot.get(i));
            headers.add(snapshot.get(i + 1));
        }
        return headers;
    }

    public static Response get(String url) throws IOException {
        return get(url, webHeaders);
    }

    public static Response get(String url, ArrayList<String> headers) throws IOException {
        return get(url, headers, null);
    }

    public static Response get(String url, ArrayList<String> headers, RedirectHandler redirectHandler) throws IOException {
        return executeWithDoctypeRetry(getOkHttpInstance(), buildGetRequest(url, headers, redirectHandler));
    }

    /** Status-aware API callers own their retry budget; do not retry an HTML denial here. */
    public static Response getApiOnce(String url, ArrayList<String> headers) throws IOException {
        if (NetworkCallScope.cancellingScope() || Thread.currentThread().isInterrupted())
            throw new java.io.InterruptedIOException("请求已取消");
        return executeApiOnce(buildGetRequest(url, headers, null));
    }

    // Only comment page reads share this generation guard. Generic media/API callers are unchanged.
    static final class CommentReadAttempt {
        final long generation;
        final boolean legacy;
        final java.util.concurrent.atomic.AtomicBoolean sent = new java.util.concurrent.atomic.AtomicBoolean();
        CommentReadAttempt(long generation, boolean legacy) {
            this.generation = generation;
            this.legacy = legacy;
        }
    }

    static synchronized Request buildCommentReadRequest(String url, long expectedGeneration, boolean legacy)
            throws IOException {
        HttpUrl target = HttpUrl.parse(url);
        String path = target == null ? "" : target.encodedPath();
        boolean validPath = legacy ? "/x/v2/reply".equals(path)
                : ("/x/v2/reply/wbi/main".equals(path) || "/x/v2/reply/main".equals(path)
                    || "/x/v2/reply/count".equals(path) || "/x/web-interface/nav".equals(path));
        if (expectedGeneration != accountGeneration || !isReadAccountOrigin(target) || !validPath)
            throw new java.io.InterruptedIOException("评论请求或会话已变更");
        // updateWebHeaders and account switches share this lock. Copy/tag the same session.
        return buildGetRequest(url, webHeaders, null).newBuilder()
                .tag(Long.class, expectedGeneration)
                .tag(CommentReadAttempt.class, new CommentReadAttempt(expectedGeneration, legacy)).build();
    }

    public static Response getCommentApiOnce(String url, long expectedGeneration, boolean legacy) throws IOException {
        if (NetworkCallScope.cancellingScope() || Thread.currentThread().isInterrupted())
            throw new java.io.InterruptedIOException("请求已取消");
        return executeApiOnce(buildCommentReadRequest(url, expectedGeneration, legacy));
    }

    public static JSONObject getCommentMetadataJson(String url, long generation) throws IOException, JSONException {
        Request request = buildCommentReadRequest(url, generation, false);
        String body = getBodyStringWithDoctypeRetry(request, 0, true);
        if (body == null || generation != accountGeneration) throw new IOException("评论会话已变更或返回为空");
        return new JSONObject(body);
    }

    private static Response executeApiOnce(Request request) throws IOException {
        try {
            return NetworkCallScope.scopedCall(getOkHttpInstance(), HttpTrace.wrapAttempt(request, 1)).execute();
        } catch (IOException e) {
            if (NetworkCallScope.cancellingScope())
                throw new java.io.InterruptedIOException("请求已取消");
            throw e;
        }
    }

    /** Media has its own bounded retry policy; do not repeat a large GET as an API request. */
    public static Response getMediaOnce(String url, ArrayList<String> headers) throws IOException {
        // Preserve the same scoped client, cookie generation and redirect policy.
        // 追踪开关开启时也只记录脱敏 URL/状态/耗时（VIDEO_FETCH 类型），绝不 peek 媒体响应体。
        Request.Builder request = new Request.Builder().url(url).get().tag(Long.class, accountGeneration);
        for (int i = 0; i < headers.size(); i += 2)
            request.addHeader(headers.get(i), headers.get(i + 1));
        HttpTrace.tagRequest(request, HttpTrace.TYPE_VIDEO);
        return NetworkCallScope.scopedCall(getOkHttpInstance(), HttpTrace.wrapAttempt(request.build(), 1)).execute();
    }

    private static Request buildGetRequest(String url, ArrayList<String> headers, RedirectHandler redirectHandler) {
        //URL 里可能带 csrf/wbi 等敏感 query，与 body 一样脱敏后再进日志
        if (Logu.LOGD_ENABLED) Logu.d("get-url", HttpTrace.origin(url));
        Request.Builder requestBuilder = new Request.Builder().url(url).get();
        for (int i = 0; i < headers.size(); i += 2)
            requestBuilder.addHeader(headers.get(i), headers.get(i + 1));
        if (redirectHandler != null) requestBuilder.tag(RedirectHandler.class, redirectHandler);
        if (HTTP_TRACE) HttpTrace.tagRequest(requestBuilder, HttpTrace.classifyUrl(url));
        return requestBuilder
                //记录发出时的账号代际，切号后到达的旧账号响应不再回写 Cookie（见 saveCookiesFromResponse）
                .tag(Long.class, accountGeneration)
                .build();
    }

    public static Response post(String url, String data, List<String> headers, String contentType) throws IOException {
        //URL 同样可能带 csrf 等敏感 query（多个接口把 csrf 拼在 query 里），一并脱敏
        if (Logu.LOGD_ENABLED) Logu.d("post-url", HttpTrace.origin(url));
        OkHttpClient client = getOkHttpInstance();
        RequestBody body = RequestBody.create(MediaType.parse(contentType + "; charset=utf-8"), data);
        Request.Builder requestBuilder = new Request.Builder().url(url).post(body);
        for (int i = 0; i < headers.size(); i += 2) {
            String key = headers.get(i);
            String val = headers.get(i + 1);
            if (key.equalsIgnoreCase("Content-Type")) val = contentType;
            requestBuilder.addHeader(key, val);
        }
        if (HTTP_TRACE) HttpTrace.tagRequest(requestBuilder, HttpTrace.classifyUrl(url));
        Request request = requestBuilder
                //记录发出时的账号代际，切号后到达的旧账号响应不再回写 Cookie（见 saveCookiesFromResponse）
                .tag(Long.class, accountGeneration)
                .build();
        //POST（点赞/投币/发弹幕等）不重试：弱网下服务端可能已执行成功但响应丢失，重试会造成重复动作
        return executeWithDoctypeRetry(client, request, false);
    }

    public static Response post(String url, String data, List<String> headers) throws IOException {
        return post(url, data, headers, "application/x-www-form-urlencoded");
    }

    public static Response postJson(String url, String data, List<String> headers) throws IOException {
        return post(url, data, headers, "application/json");
    }

    public static Response postJson(String url, String data) throws IOException {
        return post(url, data, webHeaders, "application/json");
    }

    public static Response post(String url, String data) throws IOException {
        return post(url, data, webHeaders);
    }

    private static Response executeWithDoctypeRetry(OkHttpClient client, Request request) throws IOException {
        return executeWithDoctypeRetry(client, request, true);
    }

    /**
     * retryEnabled=false 时只请求一次。GET 幂等可安全重试；POST 不重试（见 post()）。
     */
    private static Response executeWithDoctypeRetry(OkHttpClient client, Request request, boolean retryEnabled) throws IOException {
        int maxTimes = retryEnabled
                ? Math.max(1, SharedPreferencesUtil.getInt(SharedPreferencesUtil.API_RETRY_MAX_TIMES, 5))
                : 1;
        float intervalSeconds = SharedPreferencesUtil.getFloat(SharedPreferencesUtil.API_RETRY_INTERVAL_SECONDS, 0.1f);
        long intervalMillis = Math.max(0L, (long) (intervalSeconds * 1000));

        IOException latestException = null;
        Response latestResponse = null;

        for (int attempt = 1; attempt <= maxTimes; attempt++) {
            if (latestResponse != null) {
                latestResponse.close();
                latestResponse = null;
            }

            try {
                if (NetworkCallScope.cancellingScope()) throw new IOException("请求已取消");
                Request attemptRequest = HttpTrace.wrapAttempt(request, attempt);
                latestResponse = NetworkCallScope.scopedCall(client, attemptRequest).execute();
                if (!isDoctypeResponse(latestResponse)) {
                    return latestResponse;
                }
            } catch (IOException e) {
                if (NetworkCallScope.cancellingScope()) throw e;
                latestException = e;
            }

            if (attempt < maxTimes && intervalMillis > 0) {
                if (latestResponse != null) {
                    latestResponse.close();
                    latestResponse = null;
                }
                try {
                    NetworkCallScope.retryDelay(intervalMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        if (latestResponse != null) return latestResponse;
        if (latestException != null) throw latestException;
        throw new IOException("请求失败");
    }

    private static String getBodyStringWithDoctypeRetry(String url, ArrayList<String> headers) throws IOException {
        return getBodyStringWithDoctypeRetry(url, headers, 0);
    }

    private static String getBodyStringWithDoctypeRetry(String url, ArrayList<String> headers, int maxRetryTimes) throws IOException {
        return getBodyStringWithDoctypeRetry(buildGetRequest(url, headers, null), maxRetryTimes, false);
    }

    private static String getBodyStringWithDoctypeRetry(Request request, int maxRetryTimes, boolean accountBound) throws IOException {
        int maxTimes = maxRetryTimes > 0 ? maxRetryTimes
                : Math.max(1, SharedPreferencesUtil.getInt(SharedPreferencesUtil.API_RETRY_MAX_TIMES, 5));
        float intervalSeconds = SharedPreferencesUtil.getFloat(SharedPreferencesUtil.API_RETRY_INTERVAL_SECONDS, 0.1f);
        long intervalMillis = Math.max(0L, (long) (intervalSeconds * 1000));

        OkHttpClient client = getOkHttpInstance();
        String latestBodyString = null;
        for (int attempt = 0; attempt < maxTimes; attempt++) {
            Long generation = request.tag(Long.class);
            if (accountBound && (generation == null || generation != accountGeneration)) {
                throw new IOException("会话已变更");
            }
            Response response = null;
            IOException callFailure = null;
            try {
                // 这里直接执行一次 HTTP 调用；不能再走内部自带重试的 get()。
                if (NetworkCallScope.cancellingScope()) throw new IOException("请求已取消");
                Request attemptRequest = HttpTrace.wrapAttempt(request, attempt + 1);
                response = NetworkCallScope.scopedCall(client, attemptRequest).execute();
            } catch (IOException e) {
                if (e instanceof AccountReadRejected || attempt == maxTimes - 1
                        || NetworkCallScope.cancellingScope() || Thread.currentThread().isInterrupted()) throw e;
                callFailure = e;
            }

            if (response != null) {
                // Scope stricter status/HTML handling only to comment metadata, not
                // existing account-bound reads (e.g. notifications). Never trust a
                // JSON-looking body from a rejected HTTP request or retry an HTML rejection.
                if (request.tag(CommentReadAttempt.class) != null && !response.isSuccessful()) {
                    int status = response.code();
                    response.close();
                    throw new IOException("评论元数据 HTTP " + status);
                }
                // 保留读取响应体时发生的 IOException 行为，不把它误当作 HTML 软失败。
                try (ResponseBody body = response.body()) {
                    if (body == null) {
                        latestBodyString = null;
                        continue;
                    }
                    latestBodyString = body.string();
                }
                if (request.tag(CommentReadAttempt.class) != null && isDoctypeResponse(latestBodyString))
                    throw new IOException("评论元数据返回 HTML");
                if (!isDoctypeResponse(latestBodyString)) return latestBodyString;
            }

            if (Thread.currentThread().isInterrupted()) break;
            if (attempt < maxTimes - 1 && intervalMillis > 0) {
                try {
                    NetworkCallScope.retryDelay(intervalMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    if (callFailure != null) throw callFailure;
                    break;
                }
            }
        }
        return latestBodyString;
    }

    private static boolean isDoctypeResponse(String responseBody) {
        if (responseBody == null) return false;
        return responseBody.trim().toLowerCase(Locale.ROOT).startsWith("<!doctype");
    }

    private static boolean isDoctypeResponse(Response response) {
        if (response == null || response.body() == null) return false;
        try {
            ResponseBody peekBody = response.peekBody(128);
            return isDoctypeResponse(peekBody.string());
        } catch (Exception ignored) {
            return false;
        }
    }


    public static byte[] readStream(InputStream inStream) throws IOException {
        ByteArrayOutputStream outStream = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int len;
        while ((len = inStream.read(buffer)) != -1) {
            outStream.write(buffer, 0, len);
        }
        outStream.close();
        inStream.close();
        return outStream.toByteArray();
    }

    public static byte[] uncompress(byte[] inputByte) throws IOException {
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream(inputByte.length);
        Inflater inflater = new Inflater(true);
        try {
            inflater.setInput(inputByte);
            byte[] buffer = new byte[4 * 1024];
            while (!inflater.finished()) {
                if (inflater.needsInput() || inflater.needsDictionary()) break;   //数据不完整时避免空转
                int count = inflater.inflate(buffer);
                outputStream.write(buffer, 0, count);
            }
        } catch (Exception e) {
            Logu.e("NetWorkUtil", "uncompress failed");
        } finally {
            inflater.end();    //释放底层zlib的native内存
        }
        byte[] output = outputStream.toByteArray();
        outputStream.close();
        return output;
    }

    public static String getInfoFromCookie(String name, String cookie) {
        String[] cookies = cookie.split("; ");
        for (String i : cookies) {
            //每条cookie形态为 name=value，应以前缀匹配，避免 name 是其他cookie名的子串时误中
            if (i.startsWith(name + "="))
                return i.substring(name.length() + 1);
        }
        return "";
    }

    /**
     * 实时登录 mid：优先从实时 Cookie 派生，取不到再退回本地快照。
     *
     * 为什么不能直接用本地快照 {@code SharedPreferencesUtil.mid}：它只在"登录成功"那一刻写入，
     * 之后 Cookie 轮换、多账号切换、换设备恢复备份都会让它与真实登录态错位（甚至为 0）。
     * 观看进度的读与写都以 mid 为前提，错位时的表现就是"已登录却被判未登录"，而且是静默的：
     * 读取一律返回 0（续播永远从头开始），上报一律跳过。上报链路早已改成从实时 Cookie 派生
     * （见仓库说明里的 1.0.2-fix1 一节），读取链路必须用同一口径，
     * 否则就会出现"写进去了、读却读不到"的错位。
     */
    public static long getLoginMid() {
        String midStr = getInfoFromCookie("DedeUserID",
                SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, ""));
        if (midStr != null && !midStr.isEmpty()) {
            try {
                return Long.parseLong(midStr);
            } catch (NumberFormatException ignored) {
                //Cookie 形态异常时退回本地快照，不能因为一次解析失败就把整条链路判为未登录
            }
        }
        return SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
    }

    /** 实时 CSRF（bili_jct）：同样优先实时 Cookie，退回本地快照。 */
    public static String getLoginCsrf() {
        String csrf = getInfoFromCookie("bili_jct",
                SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, ""));
        if (csrf != null && !csrf.isEmpty()) return csrf;
        return SharedPreferencesUtil.getString(SharedPreferencesUtil.csrf, "");
    }

    /** 是否已登录（以实时 Cookie 为准）。 */
    public static boolean isLoggedIn() {
        return getLoginMid() != 0;
    }

    /**POST/URL body 日志脱敏：统一委托给 LogSanitizer（单一真相，覆盖查询串/Cookie/JSON/编码形态）。*/
    public static String maskSensitiveData(String data) {
        if (data == null) return null;
        return LogSanitizer.sanitize(data);
    }

    /**
     * 账号代际号：每次写入全局登录态（切号/登录）时自增。
     * 请求发出时把当前代际打进 tag，响应回写 Cookie 前校验——
     * 切号瞬间在途的旧账号响应（如旧账号的 SESSDATA 轮换 Set-Cookie）会被整体丢弃，
     * 不再把旧账号的 Cookie 合并进新账号的会话。
     */
    private static volatile long accountGeneration = 0;

    public static long getAccountGeneration() {
        return accountGeneration;
    }

    public static synchronized void bumpAccountGeneration() {
        accountGeneration++;
    }

    static synchronized WebSession captureWebSession() {
        return new WebSession(accountGeneration,
                SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0L),
                SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, ""),
                SharedPreferencesUtil.getString(SharedPreferencesUtil.refresh_token, ""));
    }

    /**
     * 仅给 Passport/Web 会话操作使用。不跟跳，不自动重发 POST，不写全局 Cookie；
     * 调用方按本次响应和会话代际验证后再成对提交。
     */
    public static Response requestWebSession(String url, String form, String cookies) throws IOException {
        HttpUrl target = HttpUrl.parse(url);
        if (target == null || !target.isHttps()
                || (!"passport.bilibili.com".equals(target.host()) && !"www.bilibili.com".equals(target.host()))) {
            throw new IOException("无效的会话接口");
        }
        Request.Builder request = new Request.Builder().url(target)
                .tag(ExplicitWebSession.class, ExplicitWebSession.INSTANCE);
        List<String> headers = webHeadersWithoutCookie();
        for (int i = 0; i < headers.size(); i += 2) {
            if (!headers.get(i).equalsIgnoreCase("Content-Type")) {
                request.addHeader(headers.get(i), headers.get(i + 1));
            }
        }
        if (target.encodedPath().startsWith("/x/passport-login/web/qrcode/")) {
            request.header("Sec-Fetch-Site", "same-site")
                    .header("Sec-Fetch-Mode", "cors")
                    .header("Sec-Fetch-Dest", "empty");
        }
        if (!cookies.isEmpty()) request.header("Cookie", cookies);
        if (form != null) request.post(RequestBody.create(
                MediaType.parse("application/x-www-form-urlencoded; charset=utf-8"), form));
        HttpTrace.tagRequest(request, HttpTrace.TYPE_API);
        return executeWithDoctypeRetry(getOkHttpInstance(), request.build(), form == null);
    }

    private enum ExplicitWebSession { INSTANCE }

    private static void saveCookiesFromResponse(Response response) {
        if (response.request().tag(ExplicitWebSession.class) != null) return;
        List<String> newCookies = response.headers("Set-Cookie");

        //如果没有新cookies，直接返回
        if (newCookies.isEmpty()) return;
        //旧账号时代发出的请求，其 Set-Cookie 属于旧账号会话，切号后到达必须丢弃
        Long requestGeneration = response.request().tag(Long.class);

        synchronized (NetWorkUtil.class) {
            //代际比对必须与 Cookie 合并在同一把锁内：放在锁外时，切号（在别处自增代际）
            //可能发生在"检查通过"与"合并写入"之间，旧账号的 Set-Cookie 仍会混进新会话（TOCTOU）
            if (requestGeneration != null && requestGeneration != accountGeneration) {
                Logu.d("cookie-skip", "stale generation, response discarded");
                return;
            }

            String cookiesStr = SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, "");
            ArrayList<String> oldCookies = (cookiesStr.equals("") ? new ArrayList<>() : new ArrayList<>(Arrays.asList(cookiesStr.split("; "))));  //转list

            for (String newCookie : newCookies) {  //对每一条新cookie遍历

                Cookies cookies = new Cookies(newCookie);
                if (cookies.containsKey("Domain")) {
                    String domain = cookies.get("Domain");
                    String d = domain == null ? "" : domain.toLowerCase(Locale.ROOT);
                    if (d.startsWith(".")) d = d.substring(1);
                    //域属性校验必须带点后缀匹配：endsWith("bilibili.com") 会把 evilbilibili.com 放进来，
                    //浏览器语义是"该域及其子域"，等价于 d.equals("bilibili.com") || d.endsWith(".bilibili.com")
                    if (!(d.equals("bilibili.com") || d.endsWith(".bilibili.com")))
                        continue;
                } else if (!isApiHost(response.request().url().host())) {
                    //无 Domain 属性的 Set-Cookie 按响应来源校验，且必须是主站/API 域：
                    //isBilibiliHost 放行的 CDN 域（hdslb/bilivideo/akamai）只用于媒体请求头与
                    //重定向跟随，绝不允许它们写全局会话——被劫持的 CDN 返回
                    //Set-Cookie: SESSDATA=... 可整体覆盖主站登录态
                    continue;
                }

                int index = newCookie.indexOf("; ");
                if (index != -1) newCookie = newCookie.substring(0, index);  //如果没有分号不做处理

                index = newCookie.indexOf("=") + 1;
                if (index == 0) continue;   //如果没有等号，跳过

                String key = newCookie.substring(0, index);    //key=
                //不打印 cookie 内容（含登录凭证），只记键名
                Logu.d("newCookie", newCookie.substring(0, Math.max(key.length() - 1, 0)));

                boolean added = false;
                for (int i = 0; i < oldCookies.size(); i++) {  //查找旧cookie表有没有
                    String oldCookie = oldCookies.get(i);
                    //必须前缀匹配：contains会把 sid= 误匹配到 b_lsid= 之类的项，导致互相覆盖
                    if (oldCookie.startsWith(key)) {
                        oldCookies.set(i, newCookie);    //有的话直接换掉
                        added = true;
                        break;
                    }
                }
                if (!added) {
                    oldCookies.add(newCookie);  //没有就加项
                }
            }

            StringBuilder setCookies = new StringBuilder();
            for (String setCookie : oldCookies) {
                setCookies.append(setCookie).append("; ");
            }
            //如果一次setCookies都没有，就不要存了， 因为是个空字符串
            if (setCookies.length() >= 2) {
                //不打印完整 cookie 串（含 SESSDATA 等登录凭证）
                Logu.d("save-result", "cookie jar updated, " + oldCookies.size() + " items");
                SharedPreferencesUtil.putString(SharedPreferencesUtil.cookies, setCookies.substring(0, setCookies.length() - 2));
                //csrf（bili_jct）会随 Set-Cookie 轮换，而写操作读的是本地快照：
                //不同步就会出现"Cookie 里是新值、表单里是旧值"，服务端一律返回 -111（csrf 校验失败）。
                //这里与 Cookie 同锁写入，避免轮换后一段时间内的写操作必然失败
                String freshCsrf = getInfoFromCookie("bili_jct",
                        SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, ""));
                if (freshCsrf != null && !freshCsrf.isEmpty())
                    SharedPreferencesUtil.putString(SharedPreferencesUtil.csrf, freshCsrf);
                //只重建请求头，不触发 ensureCookies：本方法跑在 OkHttp 拦截器线程上，
                //嵌套网络请求会在弱网下递归占用请求线程并拖慢所有接口
                updateWebHeaders();
            }
        }
    }

    /**
     * 重定向跟随与 Cookie 来源校验共用的域名白名单：B 站主站、短链、视频/图片 CDN。
     * 手动跟随重定向的调用方（如 OpusApi 的网页抓取）也必须用本校验，保证带 Cookie 的请求不出域。
     */
    public static boolean isBilibiliHost(String host) {
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT);
        //akamai 镜像必须用精确主机名：akamaized.net 是 Akamai 的共享域而非 B 站资产，
        //后缀放行等于允许任意 *.akamaized.net 收到带 Cookie 的跟随跳转、并向全局 Cookie 注入数据
        //.bilivideo.cn 必须放行：B 站现在的 PCDN 音视频流大量走 *.mcdn.bilivideo.cn:8082，
        //它是 B 站自有域名（与 .bilivideo.com 同级），既用于"媒体请求头"也用于下载候选判定。
        //注意这不等于放行任意 CDN：第三方 PCDN（如 *.edge.mountaintoys.cn:4483）仍不在此列，
        //那条路径由 DownloadService 用"不带 Cookie"的方式单独处理。
        return h.equals("b23.tv") || h.equals("bilibili.com") || h.endsWith(".bilibili.com")
                || h.endsWith(".bilivideo.com") || h.endsWith(".bilivideo.cn") || h.endsWith(".hdslb.com")
                || BILIBILI_AKAMAI_MIRROR_HOSTS.contains(h);
    }

    /**
     * Cookie 接受域（比 isBilibiliHost 更严）：只有主站/API 域可以往全局 Cookie 注入数据。
     * isBilibiliHost 额外放行的 CDN 域（hdslb/bilivideo/akamai）仅用于媒体请求头与重定向
     * 跟随，不能作为会话写入方。
     */
    public static boolean isApiHost(String host) {
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals("bilibili.com") || h.endsWith(".bilibili.com");
    }

    /**B 站视频 CDN 在 Akamai 上的已知镜像主机，有新增镜像时在这里补。*/
    private static final List<String> BILIBILI_AKAMAI_MIRROR_HOSTS = Arrays.asList(
            "upos-sz-mirrorakam.akamaized.net",
            "upos-hz-mirrorakam.akamaized.net");

    /**
     * 存储单个Cookie
     *
     * @param key 键
     * @param val 值
     */
    public static void putCookie(String key, String val) {
        synchronized (NetWorkUtil.class) {
            Cookies cookies = new Cookies(SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, ""));
            cookies.set(key, val);
            SharedPreferencesUtil.putString(SharedPreferencesUtil.cookies, cookies.toString());
            //锁内只做 SharedPreferences 写入；刷新请求头（可能触发 buvid/bili_ticket 的网络请求）
            //必须在锁外做，否则 getCookies() 的调用方（如弹幕连接）会被网络超时锁死数分钟
        }
        updateWebHeaders();
    }

    /**
     * 存储Cookies（覆盖写入）
     *
     * @param cookies cookies
     */
    public static void setCookies(Cookies cookies) {
        synchronized (NetWorkUtil.class) {
            SharedPreferencesUtil.putString(SharedPreferencesUtil.cookies, cookies.toString());
        }
        updateWebHeaders();
    }

    /**
     * 获取存储的Cookies
     *
     * @return 存储的Cookies
     */
    public static Cookies getCookies() {
        synchronized (NetWorkUtil.class) {
            return new Cookies(SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, ""));
        }
    }

    public static final String USER_AGENT_WEB = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.6261.95 Safari/537.36";
    //volatile + 整表替换（copy-on-write）：请求线程会按索引遍历本表，
    //拦截器线程更新 Cookie 时不能原地 set（旧值可见性无保证），必须重建列表整体替换引用，
    //读线程拿到的引用要么是旧快照要么是新快照，永远不会读到半更新的表
    public static volatile ArrayList<String> webHeaders = new ArrayList<>() {{
        add("Cookie");
        add(SharedPreferencesUtil.getString(SharedPreferencesUtil.cookies, ""));

        add("Origin");
        add("https://www.bilibili.com");

        add("Referer");
        add("https://www.bilibili.com/");

        add("User-Agent");
        add(USER_AGENT_WEB);

        add("Sec-Ch-Ua");
        add("\"Chromium\";v=\"122\", \"Not(A:Brand\";v=\"24\", \"Google Chrome\";v=\"122\"");

        add("Sec-Ch-Ua-Platform");
        add("\"Windows\"");

        add("Sec-Ch-Ua-Mobile");
        add("?0");
    }};

    /**
     * 补齐 buvid3/bili_ticket 等设备 Cookie 后刷新请求头。涉及网络请求，只能在后台线程调用。
     * 显式的初始化时机（Splash、登录成功）调用这个；其余场景一律用 {@link #updateWebHeaders()}。
     */
    public static void refreshHeaders() {
        CookieGenerator.ensureCookies();
        updateWebHeaders();
    }

    /**
     * 当前是否有可用网络（纯本地查询，不产生任何请求，毫秒级返回）。
     *
     * <p>用途：开屏页要在"联网"与"离线"之间做分叉。原实现靠真正发一次请求、等它超时来感知离线，
     * 连接超时 8s、读超时 16s，断网冷启动就得干等这么久。这里先瞬时判断，
     * 离线直接走本地兜底；判断不出来（无权限/异常）时按"有网"处理，退回原来的失败路径。
     *
     * <p>不用 API 23 的 NetworkCapabilities：那套类型在老系统上不存在，
     * 方法体里引用它会连累整个方法在老机器上被校验拒绝。
     */
    @SuppressWarnings("deprecation")
    public static boolean isNetworkAvailable(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            NetworkInfo info = cm.getActiveNetworkInfo();
            return info != null && info.isConnected();
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * 仅根据当前存储的 Cookie 重建请求头，不做任何网络请求。
     * CookieSaveInterceptor / putCookie / setCookies 必须走这里：
     * 它们运行在 OkHttp 线程上，若触发 ensureCookies 的嵌套网络请求，会递归占用请求线程并拖慢所有接口。
     */
    public static synchronized void updateWebHeaders() {
        ArrayList<String> updated = new ArrayList<>(webHeaders);
        updated.set(1, CookieGenerator.getCookieString(true));
        webHeaders = updated;
    }

    /**对 URL 参数值做表单编码；null 返回空串，编码失败原样返回（不应发生）。*/
    public static String urlEncode(String value) {
        if (value == null) return "";
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return value;
        }
    }

    public static class FormData {
        private final Map<String, String> data;
        private boolean isUrlParam;

        public FormData() {
            data = new HashMap<>();
        }

        public FormData remove(String key) {
            data.remove(key);
            return this;
        }

        public FormData put(String key, Object value) {
            data.put(key, String.valueOf(value));
            return this;
        }

        public FormData setUrlParam(boolean isUrlParam) {
            this.isUrlParam = isUrlParam;
            return this;
        }

        @NonNull
        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();

            if (isUrlParam) sb.append("?");

            try {
                for (String key : data.keySet()) {
                    if (sb.length() > (isUrlParam ? 1 : 0)) {
                        sb.append("&");
                    }
                    sb.append(URLEncoder.encode(key, "UTF-8"));
                    sb.append("=");
                    sb.append(URLEncoder.encode(data.get(key), "UTF-8"));
                }
            } catch (UnsupportedEncodingException e) {
                throw new RuntimeException(e);
            }

            return sb.toString();
        }
    }

    public interface RedirectHandler {
        void handleRedirect(String location);
    }

    private static class CookieSaveInterceptor implements Interceptor {
        @NonNull
        @Override
        public Response intercept(Chain chain) throws IOException {
            Response response = chain.proceed(chain.request());
            saveCookiesFromResponse(response);
            return response;
        }
    }

}
