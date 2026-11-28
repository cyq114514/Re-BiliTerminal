package com.RobinNotBad.BiliClient.api;

import android.net.Uri;
import android.os.Build;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.model.bgm.BgmSubject;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Bangumi 元数据 API（只读公开数据）。
 *
 * <p><b>为什么必须自建 OkHttpClient</b>：{@link NetWorkUtil} 的全局客户端会把 B 站 Cookie /
 * Origin / Referer 注入每个请求，且关闭了重定向跟随并只允许跳回 B 站域。拿它请求 api.bgm.tv
 * 等于把 SESSDATA 交给第三方，所以这里一切从零构建：不带 Cookie、只走 https、独立 UA。
 *
 * <p><b>接口源</b>：国内网络普遍无法直连 api.bgm.tv，主通道是自建反代的<b>新通道 rb</b>
 * （{@link #BASE_RB}，文档：{@code 接入文档new.md}）。新通道由服务端签发身份：客户端自生成
 * 32 位 hex 的 {@code device}，用共享密钥对 {@code v1|device|platform|ver|ts} 做 HMAC-SHA256
 * 向 {@code /rb/enroll} 换一个长期令牌，之后每个业务请求带 {@code X-RB-Token}/{@code X-RB-Ver}/
 * {@code X-RB-Platform}（见 {@link #client()} 与 {@link #ensureToken()}）。密钥编进
 * {@code BuildConfig.BGM_RB_SECRET}（local.properties / CI secret 注入，不入库）。
 *
 * <p>旧通道 {@link #BASE_PROXY}（{@code /basic} + Basic 头）保留为第二候选：新通道 enroll 失败
 * （429 限速 / 密钥旋转 / enforce 下 401）时还能降级，服务端下线旧通道后删掉这一个常量即可。
 *
 * <p>逐个候选真实请求，第一个成功者被记住 24 小时（见 {@link #candidateBases()}）。
 *
 * <p><b>封面显示仍走 wsrv，缓存下载走反代</b>：{@link #imageFor(String, int)} 生成的展示地址
 * 维持 wsrv.nl（令牌不能发给第三方图片代理）；但**缓存封面下载**走已鉴权的
 * {@code /rbp/lain}（{@link #downloadCover}），因为 wsrv 在部分国内移动网络会被
 * TLS reset / 403（2026-11-29 真机取证）。两条链路互不影响。
 */
public class BgmApi {

    /** 反代根：只开放 8443（HTTPS/HTTP2），域名证书正常。文档给的 IP 兜底（证书 6 天）未接入 */
    private static final String PROXY_ROOT = "https://bangumi.moe.zsapp.asia:8443";
    /** 新通道：nginx 把 {@code /rbp} 整段剥掉再转发上游，所以路径前缀在客户端侧拼、上游看到原路径 */
    private static final String BASE_RB = PROXY_ROOT + "/rbp";
    /** 旧通道（Basic 鉴权），保留为降级候选；服务端下线后删掉即可，无需动其他代码 */
    private static final String BASE_PROXY = PROXY_ROOT + "/basic";
    /** enroll 自助注册端点（无令牌，走 HMAC 签名） */
    private static final String ENROLL_URL = PROXY_ROOT + "/rb/enroll";
    private static final String PROXY_HOST = "bangumi.moe.zsapp.asia";
    private static final int PROXY_PORT = 8443;
    private static final String BASE_DIRECT = "https://api.bgm.tv";
    /** 仅用于热门榜单（反代没有榜单接口）；通用 /v0 路径在它上面会 401 */
    private static final String BASE_KAZUMI = "https://api.kazumi.fyi";
    /** 旧通道按设备去重统计的标识（可伪造，仅旧通道用）：一台设备一个固定值 */
    private static final String DEVICE_ID_KEY = "bgm_device_id";
    /** 新通道设备标识：服务端只认 {@code [0-9a-f]{16,64}}，本客户端生成 32 位 hex 后永不改变 */
    private static final String RB_DEVICE_KEY = "rb_device";
    /** 新通道令牌：长期有效，401 时才重新 enroll */
    private static final String RB_TOKEN_KEY = "rb_token";
    /** enroll 返回的 tid，仅用于日志/排障展示，不参与请求 */
    private static final String RB_TID_KEY = "rb_tid";
    private static final String RB_DEVICE_RE = "[0-9a-f]{16,64}";
    private static final char[] HEX_DIGITS = "0123456789abcdef".toCharArray();

    /** 服务端把 search 的 limit 硬钳在 20（请求 100 也只回 20），分页必须按 20 走 */
    public static final int PAGE_SIZE = 20;
    /** 单季全量上限：一季约 170 条，9 页；留余量到 12 页防接口行为变化后死循环 */
    private static final int MAX_PAGES = 12;
    private static final long MAX_BODY_BYTES = 2L * 1024 * 1024;
    private static final String ACTIVE_BASE_KEY = "active_base";
    private static final long BASE_TTL_MS = 24L * 60 * 60 * 1000;

    public static final long TTL_SEASON = 6L * 60 * 60 * 1000;
    public static final long TTL_SUBJECT = 24L * 60 * 60 * 1000;
    public static final long TTL_CALENDAR = 6L * 60 * 60 * 1000;

    private static final Object CLIENT_LOCK = new Object();
    private static volatile OkHttpClient client;
    private static volatile String activeBase;
    private static volatile String deviceIdCache;
    private static volatile String rbDeviceCache;
    /** 进程内令牌缓存；null 表示「还没读过/已失效」，由 {@link #ensureToken()} 补 */
    private static volatile String rbTokenCache;

    private BgmApi() {
    }

    // ==================== 网络底座 ====================

    /**
     * 反代对 JSON 接口做 UA 白名单：必须以 {@code ReBiliClient/} 开头（区分大小写），否则 403。
     * 同一个 UA 对 api.bgm.tv 与 kazumi 同样合法，没必要按域名分支。
     */
    private static String userAgent() {
        return "ReBiliClient/" + BuildConfig.VERSION_NAME
                + " (ReBiliTerminal; Android " + Build.VERSION.SDK_INT + ")";
    }

    /** 反代凭证：完整请求头值（含 "Basic " 前缀）；空字符串 = 未配置，反代不可用 */
    private static String proxyAuth() {
        String auth = BuildConfig.BGM_PROXY_AUTH;
        return auth == null ? "" : auth.trim();
    }

    public static boolean isProxyConfigured() {
        return !proxyAuth().isEmpty();
    }

    private static boolean isProxyUrl(HttpUrl url) {
        return url != null && url.isHttps() && url.port() == PROXY_PORT
                && PROXY_HOST.equalsIgnoreCase(url.host());
    }

    /** 新通道（{@code /rbp/} 前缀）的请求：只有这一族带令牌头，{@code /rb/enroll} 不带 */
    private static boolean isRbUrl(HttpUrl url) {
        return isProxyUrl(url) && url.encodedPath().startsWith("/rbp/");
    }

    /** 新通道 enroll 密钥（app_secret）；空字符串 = 未配置，新通道不进候选 */
    private static String rbSecret() {
        String secret = BuildConfig.BGM_RB_SECRET;
        return secret == null ? "" : secret.trim();
    }

    public static boolean isRbConfigured() {
        return !rbSecret().isEmpty();
    }

    /** 裸版本号：服务端要求 ≤24 字符且不带 {@code ReBiliClient/} 前缀（否则版本分布混进脏值） */
    private static String versionName() {
        String ver = BuildConfig.VERSION_NAME;
        if (ver == null || ver.isEmpty()) return "unknown";
        return ver.length() > 24 ? ver.substring(0, 24) : ver;
    }

    /**
     * 设备标识：一台设备固定一个 UUID。
     *
     * <p>为什么存主配置而不是 {@link BgmCache}：BgmCache 有按写入时间淘汰季度键的逻辑，
     * 设备标识被顺手淘汰就会让服务端把同一台设备算成新设备。
     * 取不到存储时退回进程内随机值——只影响“有多少台设备”这项统计，不影响功能。
     */
    private static String deviceId() {
        String cached = deviceIdCache;
        if (cached != null) return cached;
        synchronized (CLIENT_LOCK) {
            if (deviceIdCache == null) {
                String value = null;
                try {
                    value = SharedPreferencesUtil.getString(DEVICE_ID_KEY, null);
                } catch (Throwable ignored) {
                }
                if (value == null || value.isEmpty()) {
                    value = UUID.randomUUID().toString();
                    try {
                        SharedPreferencesUtil.putString(DEVICE_ID_KEY, value);
                    } catch (Throwable ignored) {
                    }
                }
                deviceIdCache = value;
            }
            return deviceIdCache;
        }
    }

    /**
     * 新通道设备标识：32 位小写 hex，生成后永久固定（重装 App 才换新的，服务端按「一台新装」处理）。
     *
     * <p>为什么不用 IMEI / AndroidID / OAID：Android 10+ 拿不到，且按接入文档口径这类硬件标识
     * 本就不该由客户端采集。服务端只做格式校验（{@code [0-9a-f]{16,64}}），内容纯随机。
     *
     * <p>存主配置的理由同 {@link #deviceId()}：被 BgmCache 的淘汰逻辑顺手清掉，就会凭空多出一台设备。
     */
    private static String rbDevice() {
        String cached = rbDeviceCache;
        if (cached != null) return cached;
        synchronized (CLIENT_LOCK) {
            if (rbDeviceCache == null) {
                String value = null;
                try {
                    value = SharedPreferencesUtil.getString(RB_DEVICE_KEY, null);
                } catch (Throwable ignored) {
                }
                if (value == null || !value.matches(RB_DEVICE_RE)) {
                    byte[] bytes = new byte[16];
                    new SecureRandom().nextBytes(bytes);
                    StringBuilder builder = new StringBuilder(32);
                    for (byte b : bytes) {
                        builder.append(HEX_DIGITS[(b >> 4) & 0xF]).append(HEX_DIGITS[b & 0xF]);
                    }
                    value = builder.toString();
                    try {
                        SharedPreferencesUtil.putString(RB_DEVICE_KEY, value);
                    } catch (Throwable ignored) {
                    }
                }
                rbDeviceCache = value;
            }
            return rbDeviceCache;
        }
    }

    /** 读本地令牌（绝不发起网络）：拦截器只能走这条，否则会在拦截器里嵌套一次 enroll */
    private static String rbToken() {
        String token = rbTokenCache;
        if (token != null) return token.isEmpty() ? null : token;
        synchronized (CLIENT_LOCK) {
            if (rbTokenCache == null) {
                String stored = null;
                try {
                    stored = SharedPreferencesUtil.getString(RB_TOKEN_KEY, null);
                } catch (Throwable ignored) {
                }
                rbTokenCache = stored == null ? "" : stored.trim();
            }
            return rbTokenCache.isEmpty() ? null : rbTokenCache;
        }
    }

    /**
     * 确保新通道有令牌：首次启动或令牌失效时 enroll 一次。
     *
     * <p>失败直接抛 {@link IOException}：调用方（{@link #request}）把它当成「该接口源不可用」，
     * 顺序退到旧 {@code /basic} 通道再退直连——enroll 挂掉不该让番剧库整块不可用。
     */
    private static void ensureToken() throws IOException {
        if (!isRbConfigured()) throw new IOException("未配置 BGM_RB_SECRET");
        if (rbToken() != null) return;
        synchronized (CLIENT_LOCK) {
            if (rbToken() != null) return;
            enroll();
        }
    }

    private static void invalidateToken() {
        synchronized (CLIENT_LOCK) {
            rbTokenCache = "";
        }
        try {
            SharedPreferencesUtil.putString(RB_TOKEN_KEY, "");
        } catch (Throwable ignored) {
        }
    }

    /**
     * 自助注册：{@code POST /rb/enroll}，签名 {@code HMAC_SHA256(secret, "v1|device|platform|ver|ts")}。
     *
     * <p>时序坑：{@code ver} 参与签名，必须与 body 里上报的是**同一个字符串**，所以这里只取一次变量。
     * {@code ts} 是 Unix 秒，服务端要求与服务端时间相差 ≤900 秒，设备时间乱调会得到 {@code stale_ts}
     * ——失败原因写进异常与日志，不静默。
     */
    private static void enroll() throws IOException {
        String device = rbDevice();
        String ver = versionName();
        String ts = String.valueOf(System.currentTimeMillis() / 1000);
        String sig = hmacSha256Hex(rbSecret(), "v1|" + device + "|android|" + ver + "|" + ts);

        JSONObject payload = new JSONObject();
        try {
            payload.put("device", device);
            payload.put("platform", "android");
            payload.put("ver", ver);
            payload.put("ts", ts);
            payload.put("sig", sig);
            //渠道统计用；本包只从仓库 Release 分发，固定 site
            payload.put("channel", "site");
        } catch (JSONException e) {
            throw new IOException("enroll 请求构造失败", e);
        }

        String text = execute(ENROLL_URL, "POST", payload.toString());
        try {
            JSONObject root = new JSONObject(text);
            if (!root.optBoolean("ok", false)) {
                throw new IOException("enroll 被拒：" + root.optString("err", "unknown"));
            }
            String token = root.optString("token", "").trim();
            if (token.isEmpty()) throw new IOException("enroll 未返回令牌");
            String tid = root.optString("tid", "");
            rbTokenCache = token;
            try {
                SharedPreferencesUtil.putString(RB_TOKEN_KEY, token);
                if (!tid.isEmpty()) SharedPreferencesUtil.putString(RB_TID_KEY, tid);
            } catch (Throwable ignored) {
            }
            //W 级：正式包里 V/D/I 都被开关关掉，只有 W/E 一定进 logcat，真机排障靠它确认身份链路
            Logu.w("bgm-api", "enroll 成功 tid=" + tid + " mode=" + root.optString("mode", ""));
        } catch (JSONException e) {
            throw new IOException("enroll 响应解析失败", e);
        }
    }

    /** 小写十六进制 HMAC-SHA256（服务端是 {@code hmac.compare_digest(want, sig.lower())}） */
    private static String hmacSha256Hex(String key, String message) throws IOException {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes("UTF-8"), "HmacSHA256"));
            byte[] digest = mac.doFinal(message.getBytes("UTF-8"));
            StringBuilder builder = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                builder.append(HEX_DIGITS[(b >> 4) & 0xF]).append(HEX_DIGITS[b & 0xF]);
            }
            return builder.toString();
        } catch (Exception e) {
            throw new IOException("enroll 签名计算失败", e);
        }
    }

    private static OkHttpClient client() {
        if (client != null) return client;
        synchronized (CLIENT_LOCK) {
            if (client == null) {
                client = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
                        //跟随重定向有风险（反代可能把人带到任意域），但取封面确实需要跟一跳
                        //同 host 的 https 302；凭据只在网络拦截器里按目标 host 精确附加，跟到外域也不会带出去
                        .followRedirects(true)
                        .followSslRedirects(true)
                        .retryOnConnectionFailure(true)
                        //鉴权头必须挂网络拦截器：应用拦截器只跑第一次请求，302 之后的第二跳
                        //收不到头（旧通道文档第 6 节专门警告的坑）；网络拦截器对每一跳都执行
                        .addNetworkInterceptor(chain -> {
                            Request request = chain.request();
                            HttpUrl url = request.url();
                            if (!isProxyUrl(url)) return chain.proceed(request);
                            Request.Builder builder = request.newBuilder()
                                    .header("User-Agent", userAgent());
                            if (isRbUrl(url)) {
                                //新通道把身份放在请求头里（auth_request 子请求带不了 body/URI）。
                                //只读进程内缓存，不发网络：enroll 自己也要走这个 client，否则自我递归。
                                //令牌不会外泄：重定向到 lain.bgm.tv 时 host 不匹配，这一跳不再进入本分支
                                String token = rbTokenCache;
                                if (token != null && !token.isEmpty()) {
                                    builder.header("X-RB-Token", token);
                                }
                                builder.header("X-RB-Ver", versionName())
                                        .header("X-RB-Platform", "android");
                            } else if (!url.encodedPath().startsWith("/rb/")) {
                                //旧通道三件套；/rb/enroll 是自助注册，既不需要 Basic 也不该带设备头
                                builder.header("X-Rebili-Device", deviceId());
                                String auth = proxyAuth();
                                if (!auth.isEmpty()) builder.header("Authorization", auth);
                            }
                            return chain.proceed(builder.build());
                        })
                        .connectTimeout(6, TimeUnit.SECONDS)
                        .readTimeout(10, TimeUnit.SECONDS)
                        .dns(new NetWorkUtil.Inet4Selector())
                        .build();
            }
            return client;
        }
    }

    /**
     * 候选 base，按「最可能可用」排序。
     *
     * <p>顺序理由：目标用户在国内，api.bgm.tv 既被 DNS 污染又被限流，所以反代排前面；
     * 直连垫底（海外用户/开代理的用户命中它）。反代凭据没注入时不把反代放进候选——
     * 放进去只会白打一次 401。用户显式指定时只试那一个，
     * 避免「设置成直连却偷偷走反代」这种不可预期的行为。
     */
    private static List<String> candidateBases() {
        List<String> bases = new ArrayList<>();
        String mode = SharedPreferencesUtil.getString(SharedPreferencesUtil.BGM_BASE_MODE, "auto");
        if (!"auto".equals(mode)) {
            bases.add(toBase(mode));
            return bases;
        }

        String remembered = activeBase;
        if (remembered == null) remembered = BgmCache.get(ACTIVE_BASE_KEY);
        if (remembered != null && BgmCache.isFresh(ACTIVE_BASE_KEY, BASE_TTL_MS)
                && isKnownBase(remembered)) {
            bases.add(remembered);
        }
        //kazumi 不进通用候选：它的 /v0/* 需要自己的 AppID 签名（实测 401），只有
        ///kazumi/v1/popular/subjects 免签可用，热门榜仍固定用它，见 getPopular()
        //新通道优先：带身份、服务端长期方案；旧 /basic 留作第二候选，服务端下线后再删
        if (isRbConfigured() && !bases.contains(BASE_RB)) bases.add(BASE_RB);
        if (isProxyConfigured() && !bases.contains(BASE_PROXY)) bases.add(BASE_PROXY);
        if (!bases.contains(BASE_DIRECT)) bases.add(BASE_DIRECT);
        return bases;
    }

    private static boolean isKnownBase(String base) {
        //只认当前三套（新通道 / 旧通道 / 直连）。历史版本把 api.bgmapi.com / api.kazumi.fyi
        //记进过 active_base，升级后必须判为无效，否则 24 小时内还会继续往已弃用的镜像打请求
        return BASE_RB.equals(base) || BASE_PROXY.equals(base) || BASE_DIRECT.equals(base);
    }

    private static String toBase(String mode) {
        switch (mode) {
            case "direct":
                return BASE_DIRECT;
            case "proxy":
            case "bgmapi":
            case "kazumi":
            default:
                //旧版本的 bgmapi/kazumi 模式值一并映射到反代；两种反代凭据都缺时退回直连，
                //而不是让用户看到整页错误
                if (isRbConfigured()) return BASE_RB;
                return isProxyConfigured() ? BASE_PROXY : BASE_DIRECT;
        }
    }

    /** 当前实际生效的 base；null 表示还没成功过任何一次请求 */
    public static String getActiveBase() {
        String base = activeBase;
        if (base == null) base = BgmCache.get(ACTIVE_BASE_KEY);
        return isKnownBase(base) ? base : null;
    }

    public static boolean isUsingMirror() {
        String base = getActiveBase();
        return base != null && !BASE_DIRECT.equals(base);
    }

    private static String request(String pathAndQuery, String method, String jsonBody)
            throws IOException {
        List<String> bases = candidateBases();
        IOException last = null;
        StringBuilder tried = new StringBuilder();

        for (String base : bases) {
            String url = base + pathAndQuery;
            try {
                String body;
                if (BASE_RB.equals(base)) {
                    //新通道：先确保有令牌（首次启动 enroll 一次）。enroll 失败会抛 IOException，
                    //由外层 catch 记成「该源不可用」并继续下一个候选，不影响整页
                    ensureToken();
                    try {
                        body = execute(url, method, jsonBody);
                    } catch (RbAuthException e) {
                        //令牌被吊销/轮换（服务端 401）：清本地令牌、重新 enroll 后只重发一次。
                        //仍然失败就抛给外层换源，不做无限重试
                        Logu.w("bgm-api", "新通道 401，重新 enroll：" + e.getMessage());
                        invalidateToken();
                        ensureToken();
                        body = execute(url, method, jsonBody);
                    }
                } else {
                    body = execute(url, method, jsonBody);
                }
                if (!base.equals(activeBase)) {
                    activeBase = base;
                    BgmCache.put(ACTIVE_BASE_KEY, base);
                    //用 W 级：V/D/I 在正式包里被开关关掉，只有 W/E 一定进 logcat，
                    //否则用户真机出问题时无法确认到底走了哪个接口源
                    Logu.w("bgm-api", "接口源=" + base);
                }
                return body;
            } catch (IOException e) {
                last = e;
                if (tried.length() > 0) tried.append(" | ");
                tried.append(hostOf(base)).append(':').append(e.getMessage());
            } catch (Throwable t) {
                last = new IOException(t.getMessage(), t);
                if (tried.length() > 0) tried.append(" | ");
                tried.append(hostOf(base)).append(':').append(t.getClass().getSimpleName());
            }
        }
        Logu.e("bgm-api", "全部接口源失败：" + tried);
        throw new IOException("Bangumi 接口不可用（" + tried + "）", last);
    }

    private static String hostOf(String base) {
        try {
            return Uri.parse(base).getHost();
        } catch (Throwable t) {
            return base;
        }
    }

    private static Request buildBgmRequest(String url, String method, String jsonBody) {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", userAgent())
                .header("Accept", "application/json")
                //绝不带 Cookie：这是第三方域名，且本接口不需要登录态
                .header("Cache-Control", "no-store");

        if ("POST".equals(method)) {
            RequestBody body = RequestBody.create(
                    MediaType.parse("application/json; charset=utf-8"),
                    jsonBody == null ? "{}" : jsonBody);
            builder.post(body);
        } else {
            builder.get();
        }
        return builder.build();
    }

    private static String execute(String url, String method, String jsonBody) throws IOException {
        Response response = null;
        try {
            response = client().newCall(buildBgmRequest(url, method, jsonBody)).execute();
            if (response.code() == 429) {
                //反代按 IP 限流（JSON 8 请求/秒，突发 20），文档要求退避重试。
                //只退避一次：全部 Bangumi 接口都是只读请求，重发安全；再失败就交给上层换源
                response.close();
                response = null;
                try {
                    Thread.sleep(800);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                response = client().newCall(buildBgmRequest(url, method, jsonBody)).execute();
            }
            int code = response.code();
            //反代把几种拒绝分得很清楚：先判 UA（403），再判凭证（401），enroll 另有 400/403 带 err 字段。
            //文案写进异常是为了让真机 logcat 一眼看出该改 UA、该换密钥还是该查签名/时间窗
            if (code == 401) {
                if (isRbUrl(HttpUrl.parse(url))) {
                    //新通道令牌无效（吊销/轮换/enforce）：交给 request() 重新 enroll 后重发一次
                    throw new RbAuthException("HTTP 401（新通道令牌失效：" + errorSnippet(response) + "）");
                }
                throw new IOException("HTTP 401（反代凭证缺失或已失效）");
            }
            if (code == 403) {
                String detail = errorSnippet(response);
                throw new IOException("HTTP 403（" + (detail.isEmpty() ? "User-Agent 未通过反代白名单" : detail) + "）");
            }
            if (code != 200) {
                String detail = errorSnippet(response);
                throw new IOException("HTTP " + code + (detail.isEmpty() ? "" : "（" + detail + "）"));
            }

            ResponseBody body = response.body();
            if (body == null) throw new IOException("空响应");
            long declared = body.contentLength();
            if (declared > MAX_BODY_BYTES) throw new IOException("响应过大 " + declared);

            String text = body.string();
            if (text == null || text.isEmpty()) throw new IOException("空响应体");
            if (text.length() > MAX_BODY_BYTES) throw new IOException("响应过大 " + text.length());
            return text;
        } finally {
            if (response != null) response.close();
        }
    }

    /** 取错误响应体前 120 字符：enroll 的 {@code err} 字段（bad_sig / stale_ts / ip_rate）靠它进日志 */
    private static String errorSnippet(Response response) {
        try {
            ResponseBody body = response.body();
            if (body == null) return "";
            String text = body.string();
            if (text == null) return "";
            text = text.trim().replace('\n', ' ');
            return text.length() > 120 ? text.substring(0, 120) : text;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 新通道 401：令牌失效，调用方负责清令牌 + 重新 enroll 后重发一次 */
    private static class RbAuthException extends IOException {
        RbAuthException(String message) {
            super(message);
        }
    }

    // ==================== 季度计算 ====================

    /** @return {year, quarter}，quarter ∈ 1..4，按自然季度（1-3/4-6/7-9/10-12） */
    public static int[] currentSeason() {
        Calendar calendar = Calendar.getInstance();
        int month = calendar.get(Calendar.MONTH) + 1;
        return new int[]{calendar.get(Calendar.YEAR), (month - 1) / 3 + 1};
    }

    public static int[] shiftSeason(int year, int quarter, int delta) {
        int index = year * 4 + (quarter - 1) + delta;
        return new int[]{index / 4, index % 4 + 1};
    }

    /** 季度起止（左闭右开），用于 air_date 过滤 */
    public static String[] seasonRange(int year, int quarter) {
        Calendar calendar = Calendar.getInstance();
        calendar.clear();
        calendar.set(year, (quarter - 1) * 3, 1);
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        String start = format.format(calendar.getTime());
        calendar.add(Calendar.MONTH, 3);
        return new String[]{start, format.format(calendar.getTime())};
    }

    /** 中文季度名：1 月=冬、4 月=春、7 月=夏、10 月=秋 */
    public static String seasonLabel(int year, int quarter) {
        String season;
        switch (quarter) {
            case 1:
                season = "冬";
                break;
            case 2:
                season = "春";
                break;
            case 3:
                season = "夏";
                break;
            default:
                season = "秋";
                break;
        }
        return year + "年" + season + "季";
    }

    // ==================== 关键词搜索 ====================

    /**
     * 按关键词搜 Bangumi 番剧条目（type=2）。
     *
     * <p>为什么第三方源入口要先过 Bangumi：站点搜索结果没有封面、标题脏（「第X季 1080P」），
     * 直接展示既难看也难判断匹配；Bangumi 提供封面 + 规范标题 + 别名，正好当「元数据层」，
     * 用户点卡片后再去各站点嗅探片源（与 RE 的「Bangumi 卡片 → 私有侧选源」一致）。
     *
     * <p>服务端 limit 被钳在 20（见 {@link #PAGE_SIZE}），按 offset 翻页。
     */
    public static List<BgmSubject> searchSubjects(String keyword, int offset, boolean allowCache)
            throws IOException {
        String kw = keyword == null ? "" : keyword.trim();
        if (kw.isEmpty()) return new ArrayList<>();
        String cacheKey = "search_" + Integer.toHexString(kw.hashCode()) + "_o" + offset;
        if (allowCache && BgmCache.isFresh(cacheKey, TTL_SUBJECT)) {
            String cached = BgmCache.get(cacheKey);
            if (cached != null) {
                try {
                    return parseSubjectArray(new JSONArray(cached));
                } catch (JSONException ignored) {
                    //缓存坏了继续走网络
                }
            }
        }
        try {
            JSONObject filter = new JSONObject();
            filter.put("type", new JSONArray().put(2));
            filter.put("nsfw", false);
            JSONObject body = new JSONObject();
            body.put("keyword", kw);
            body.put("sort", "match");
            body.put("filter", filter);

            String text = request("/v0/search/subjects?limit=" + PAGE_SIZE + "&offset=" + offset,
                    "POST", body.toString());
            JSONObject root = new JSONObject(text);
            JSONArray data = root.optJSONArray("data");
            List<BgmSubject> list = new ArrayList<>();
            if (data != null) {
                for (int i = 0; i < data.length(); i++) {
                    JSONObject item = data.optJSONObject(i);
                    if (item == null) continue;
                    list.add(parseSubject(item, false));
                }
            }
            if (allowCache && !list.isEmpty()) {
                BgmCache.put(cacheKey, listToJson(list));
            }
            return list;
        } catch (JSONException e) {
            throw new IOException("Bangumi 搜索参数构造失败", e);
        }
    }

    // ==================== 季度列表 ====================

    public static class SeasonPage {
        public final List<BgmSubject> list = new ArrayList<>();
        public int total = 0;
        public int offset = 0;
        public boolean hasMore = false;
    }

    private static String seasonCacheKey(int year, int quarter, int offset) {
        return "season_" + year + "Q" + quarter + "_o" + offset;
    }

    public static String seasonFullCacheKey(int year, int quarter) {
        return "season_" + year + "Q" + quarter + "_full";
    }

    /**
     * 拉取某季度的一页。
     *
     * @param offset 从 0 开始，步长 {@link #PAGE_SIZE}
     */
    public static SeasonPage getSeasonPage(int year, int quarter, int offset, boolean allowCache)
            throws IOException {
        if (allowCache) {
            String cached = BgmCache.get(seasonCacheKey(year, quarter, offset));
            if (cached != null) {
                try {
                    return parseSeasonPage(cached, offset);
                } catch (JSONException ignored) {
                    //缓存坏了就当没有，继续走网络
                }
            }
        }

        String[] range = seasonRange(year, quarter);
        JSONObject filter = new JSONObject();
        try {
            filter.put("type", new JSONArray().put(2));
            filter.put("air_date", new JSONArray().put(">=" + range[0]).put("<" + range[1]));
            //NSFW 条目默认不展示（手表端场景不适合），需要时再放开
            filter.put("nsfw", false);

            JSONObject body = new JSONObject();
            body.put("keyword", "");
            body.put("sort", "rank");
            body.put("filter", filter);

            String path = "/v0/search/subjects?limit=" + PAGE_SIZE + "&offset=" + offset;
            String text = request(path, "POST", body.toString());
            SeasonPage page = parseSeasonPage(text, offset);
            BgmCache.put(seasonCacheKey(year, quarter, offset), text);
            return page;
        } catch (JSONException e) {
            throw new IOException("Bangumi 请求参数构造失败", e);
        }
    }

    private static SeasonPage parseSeasonPage(String text, int offset) throws JSONException {
        JSONObject root = new JSONObject(text);
        SeasonPage page = new SeasonPage();
        page.offset = offset;
        page.total = root.optInt("total", 0);

        JSONArray data = root.optJSONArray("data");
        if (data != null) {
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                if (item == null) continue;
                page.list.add(parseSubject(item, false));
            }
        }
        page.hasMore = data != null && data.length() >= PAGE_SIZE
                && (page.total <= 0 || offset + PAGE_SIZE < page.total);
        return page;
    }

    /** 读整季缓存（忽略 TTL）：用于接口不可用/未联网时先把上次数据上屏 */
    public static List<BgmSubject> readCachedSeason(int year, int quarter) {
        String cached = BgmCache.get(seasonFullCacheKey(year, quarter));
        if (cached == null) return new ArrayList<>();
        try {
            return parseSubjectArray(new JSONArray(cached));
        } catch (JSONException e) {
            return new ArrayList<>();
        }
    }

    /**
     * 拉整季（翻页），供「按开播日期/评分/名称」本地排序与星期筛选使用。
     *
     * <p>为什么整季拉：季度只有 ~170 条，但服务端 sort 只支持 match/heat/rank/score，
     * 不支持按开播日期。要满足「默认按开播日期」且分页不串序，只能本地排序。
     * 12 页 × 300ms 间隔 ≈ 4 秒，只在后台做，且缓存 6 小时。
     *
     * @param forceRefresh 下拉刷新时传 true：跳过缓存逐页重取
     * @param cancelled    由调用方提供，返回 true 时中断（切季度/退出页面）
     */
    public static List<BgmSubject> getSeasonAll(int year, int quarter, boolean forceRefresh,
                                                CancelSignal cancelled, Progress progress)
            throws IOException {
        String fullKey = seasonFullCacheKey(year, quarter);
        if (!forceRefresh && BgmCache.isFresh(fullKey, TTL_SEASON)) {
            List<BgmSubject> list = readCachedSeason(year, quarter);
            if (!list.isEmpty()) return list;
        }

        List<BgmSubject> all = new ArrayList<>();
        int offset = 0;
        for (int page = 0; page < MAX_PAGES; page++) {
            if (cancelled != null && cancelled.isCancelled()) break;
            SeasonPage result = getSeasonPage(year, quarter, offset, !forceRefresh);
            all.addAll(result.list);
            if (progress != null) progress.onProgress(all.size(), result.total);
            if (!result.hasMore || result.list.isEmpty()) break;
            offset += PAGE_SIZE;
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }

        if (all.isEmpty()) throw new IOException("该季度没有取到番剧数据");

        JSONArray array = new JSONArray();
        for (BgmSubject subject : all) array.put(toJson(subject));
        BgmCache.put(fullKey, array.toString());
        return all;
    }

    public interface CancelSignal {
        boolean isCancelled();
    }

    public interface Progress {
        void onProgress(int loaded, int total);
    }

    // ==================== 详情 ====================

    public static BgmSubject getSubject(long id, boolean allowCache) throws IOException {
        String key = "subject_" + id;
        if (allowCache) {
            String cached = BgmCache.get(key);
            if (cached != null) {
                try {
                    return parseSubject(new JSONObject(cached), true);
                } catch (JSONException ignored) {
                }
            }
        }
        String text = request("/v0/subjects/" + id, "GET", null);
        try {
            BgmSubject subject = parseSubject(new JSONObject(text), true);
            BgmCache.put(key, text);
            return subject;
        } catch (JSONException e) {
            throw new IOException("Bangumi 条目解析失败", e);
        }
    }

    // ==================== 每日放送（星期归属） ====================

    /**
     * 取「本周在播」条目的放送星期映射：subjectId → 1..7。
     *
     * <p>为什么不用开播日期推算：新番开播日与固定放送星期并不等价（首播可能是特番），
     * 需求明确禁止把未知/不确定的条目塞进某个星期。calendar 是官方给出的唯一权威来源。
     *
     * <p><b>为什么优先 /p1/calendar</b>：反代只转发 {@code /v0}、{@code /p1}、{@code /lain} 三类路径，
     * 官方的老 {@code /calendar} 不在保护范围内，实测直接断连（curl 返回 000）。p1 的同名接口
     * 返回结构不同（{@code {"1":[{"subject":{"id":…},"watchers":…}]}}），所以这里按响应首字符
     * 自动判形：{@code {} → p1}、{@code [] → 老版}。直连 api.bgm.tv 时 p1 会 404，自动退回老接口。
     */
    public static Map<Long, Integer> getCalendarWeekdays(boolean allowCache) throws IOException {
        String key = "calendar_weekday";
        String text = null;
        if (allowCache && BgmCache.isFresh(key, TTL_CALENDAR)) text = BgmCache.get(key);

        if (text == null) {
            try {
                text = request("/p1/calendar", "GET", null);
            } catch (IOException p1Error) {
                Logu.w("bgm-api", "p1/calendar 不可用，退回 /calendar：" + p1Error.getMessage());
                text = request("/calendar", "GET", null);
            }
            BgmCache.put(key, text);
        }

        Map<Long, Integer> map = new HashMap<>();
        try {
            String trimmed = text.trim();
            if (trimmed.startsWith("{")) parseCalendarP1(new JSONObject(trimmed), map);
            else parseCalendarLegacy(new JSONArray(trimmed), map);
        } catch (JSONException e) {
            throw new IOException("Bangumi 放送表解析失败", e);
        }
        return map;
    }

    /** p1 结构：{"1":[{subject:{id},watchers}], …, "7":[…]}，键就是放送星期 */
    private static void parseCalendarP1(JSONObject root, Map<Long, Integer> map) {
        Iterator<String> keys = root.keys();
        while (keys.hasNext()) {
            String weekdayKey = keys.next();
            int weekday;
            try {
                weekday = Integer.parseInt(weekdayKey);
            } catch (NumberFormatException e) {
                continue;
            }
            if (weekday < 1 || weekday > 7) continue;
            JSONArray items = root.optJSONArray(weekdayKey);
            if (items == null) continue;
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                JSONObject subject = item.optJSONObject("subject");
                long id = subject == null ? 0 : subject.optLong("id", 0);
                if (id > 0) map.put(id, weekday);
            }
        }
    }

    /** 老结构：[{weekday:{id},items:[{id}]}] */
    private static void parseCalendarLegacy(JSONArray days, Map<Long, Integer> map) {
        for (int i = 0; i < days.length(); i++) {
            JSONObject day = days.optJSONObject(i);
            if (day == null) continue;
            JSONObject weekday = day.optJSONObject("weekday");
            int id = weekday == null ? 0 : weekday.optInt("id", 0);
            if (id < 1 || id > 7) continue;
            JSONArray items = day.optJSONArray("items");
            if (items == null) continue;
            for (int j = 0; j < items.length(); j++) {
                JSONObject item = items.optJSONObject(j);
                if (item == null) continue;
                map.put(item.optLong("id", 0), id);
            }
        }
    }

    // ==================== 热门番组 ====================

    /** 热门榜单单页条数：3 列布局下 60 条≈20 行，滑动两屏才触发续拉 */
    public static final int POPULAR_PAGE_SIZE = 60;
    private static final String POPULAR_PATH = "/kazumi/v1/popular/subjects";

    /**
     * 热门番组（对标 Kazumi 的「热门番组」页）。
     *
     * <p>数据源两级：
     * ①Kazumi 镜像的榜单接口 {@code /kazumi/v1/popular/subjects}（实测 200，支持 limit/offset，
     *   字段为驼峰 nameCN/metaTags，platform 是对象）。反代只转发 /v0、/p1、/lain，没有榜单接口，
     *   所以这一级保持原样，不随接口源切换而变；
     * ②Kazumi 不可用时退回 v0 搜索按排名取（{@code sort=rank} + tag=日本，走当前接口源）。
     * 第二条只是兜底，条数受服务端 limit=20 钳制，所以一次最多 20 条。
     */
    public static List<BgmSubject> getPopular(int limit, int offset) throws IOException {
        try {
            String text = requestAbsolute(BASE_KAZUMI + POPULAR_PATH
                    + "?limit=" + limit + "&offset=" + offset);
            List<BgmSubject> list = parsePopular(text);
            if (!list.isEmpty()) return list;
        } catch (IOException e) {
            Logu.w("bgm-api", "热门榜单镜像失败：" + e.getMessage());
        }
        return searchByRank(limit, offset);
    }

    private static List<BgmSubject> searchByRank(int limit, int offset) throws IOException {
        int pageSize = Math.min(limit, PAGE_SIZE);
        try {
            JSONObject filter = new JSONObject();
            filter.put("type", new JSONArray().put(2));
            filter.put("tag", new JSONArray().put("日本"));
            //排名区间与 Kazumi 官方同款：跳过 rank<=1 的极端条目，避免首页被同几部霸榜
            filter.put("rank", new JSONArray().put(">1").put("<=3000"));
            filter.put("nsfw", false);

            JSONObject body = new JSONObject();
            body.put("keyword", "");
            body.put("sort", "rank");
            body.put("filter", filter);

            String text = request("/v0/search/subjects?limit=" + pageSize + "&offset=" + offset,
                    "POST", body.toString());
            JSONArray data = new JSONObject(text).optJSONArray("data");
            return data == null ? new ArrayList<>() : parseSubjectArray(data);
        } catch (JSONException e) {
            throw new IOException("热门兜底请求构造失败", e);
        }
    }

    /** 镜像榜单响应：可能是 {data:[...]}，也可能直接是数组 */
    private static List<BgmSubject> parsePopular(String text) throws IOException {
        List<BgmSubject> list = new ArrayList<>();
        try {
            JSONArray data;
            String trimmed = text.trim();
            if (trimmed.startsWith("[")) {
                data = new JSONArray(trimmed);
            } else {
                JSONObject root = new JSONObject(trimmed);
                data = root.optJSONArray("data");
            }
            if (data == null) throw new IOException("热门榜单结构异常");

            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                if (item == null) continue;
                BgmSubject subject = new BgmSubject();
                subject.id = item.optLong("id", 0);
                if (subject.id <= 0) continue;
                subject.name = item.optString("name", "");
                //镜像用驼峰 nameCN，官方用 name_cn，两个都认
                subject.nameCn = item.optString("nameCN", item.optString("name_cn", ""));
                subject.nsfw = item.optBoolean("nsfw", false);
                if (subject.nsfw) continue;

                JSONObject images = item.optJSONObject("images");
                if (images != null) {
                    subject.coverGrid = normalizeImage(images.optString("grid", ""), subject.id, "grid");
                    subject.coverCommon = normalizeImage(images.optString("common", ""), subject.id, "common");
                    subject.coverLarge = normalizeImage(images.optString("large", ""), subject.id, "large");
                }

                JSONObject rating = item.optJSONObject("rating");
                if (rating != null) {
                    subject.score = rating.optDouble("score", 0);
                    subject.rank = rating.optInt("rank", 0);
                    subject.ratingTotal = rating.optInt("total", 0);
                }

                JSONObject platform = item.optJSONObject("platform");
                if (platform != null) subject.platform = platform.optString("typeCN",
                        platform.optString("type", ""));
                else subject.platform = item.optString("platform", "");

                JSONArray tags = item.optJSONArray("metaTags");
                if (tags != null) {
                    for (int j = 0; j < tags.length() && subject.tags.size() < 12; j++) {
                        String tag = tags.optString(j, "");
                        if (!tag.isEmpty()) subject.tags.add(tag);
                    }
                }
                list.add(subject);
            }
        } catch (JSONException e) {
            throw new IOException("热门榜单解析失败", e);
        }
        return list;
    }

    private static String requestAbsolute(String url) throws IOException {
        return execute(url, "GET", null);
    }

    /**
     * 图片地址归一化：只做 http→https 与空值兜底，<b>不套代理</b>。
     *
     * <p>为什么不在解析时就套 wsrv：解析结果会写进本地缓存，读缓存时又要走一遍解析，
     * 于是"代理套代理"（wsrv?url=wsrv?url=…）——第二轮拿不到原图，只能出裂图或缩略图。
     * 代理必须留到真正加载的那一刻，并且要带上目标宽度。
     */
    private static String normalizeImage(String raw, long subjectId, String kind) {
        String url = raw == null ? "" : raw.trim();
        if (url.isEmpty()) {
            if (subjectId > 0) url = BASE_DIRECT + "/v0/subjects/" + subjectId + "/image?type=" + kind;
            else return "";
        }
        if (url.startsWith("http://")) url = "https://" + url.substring("http://".length());
        return url;
    }

    /**
     * 加载用地址：按目标显示宽度向图片代理取图。
     *
     * <p>Bangumi 的 images 是固定档位（grid 100px / common 400px / large 原图），
     * 卡片宽度却随列数变化：拿 100px 放大必糊，直接下原图又浪费流量。
     * 这里统一按像素宽请求（wsrv 会自动缩放到 w 指定的宽度）。
     * 用户关掉图片代理时原样返回，不破坏地址。
     *
     * <p><b>为什么显示不走反代</b>：反代图片要带 {@code X-RB-Token}，不能把令牌拼进交给
     * Glide 的 URL（会被当成普通图片地址外发）；显示继续走 wsrv，用户关掉图片代理时原样返回。
     * 缓存封面下载由 {@link #downloadCover} 单独走反代（见 {@link #coverProxyUrl}），不经过这里。
     */
    public static String imageFor(String raw, int widthPx) {
        String url = raw == null ? "" : raw.trim();
        if (url.isEmpty()) return "";
        if (url.startsWith("http://")) url = "https://" + url.substring("http://".length());
        //已经是代理地址就不要再包一层（幂等）
        if (url.startsWith("https://wsrv.nl/?")) return url;
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.BGM_IMAGE_PROXY, true)) return url;

        String source = url.startsWith("https://") ? url.substring("https://".length()) : url;
        StringBuilder builder = new StringBuilder("https://wsrv.nl/?url=")
                .append(source.replace("&", "%26"));
        if (widthPx > 0) builder.append("&w=").append(widthPx).append("&output=webp&q=88");
        return builder.toString();
    }

    /** 封面文件上限：正常 Bangumi 原图几百 KB，超过这个数按异常响应处理，避免写爆缓存目录 */
    private static final long MAX_COVER_BYTES = 8L * 1024 * 1024;

    /**
     * 把 Bangumi 图床地址映射到反代的 {@code /rbp} 图片路由；不是 Bangumi 图返回空串。
     *
     * <p>wsrv.nl 在部分国内移动网络会被 TLS reset / 403（2026-11-29 真机取证：封面 URL
     * 正确但两次下载都失败、size=0；反代 {@code /rbp/lain/…} 同网实测 200 + image/jpeg）。
     * 因此缓存封面时优先走反代，wsrv/直连只作为兜底。
     *
     * <p>支持三种输入：{@code lain.bgm.tv} 原图、{@code api.bgm.tv/v0/…/image}、
     * 已包一层的 {@code wsrv.nl/?url=…}（先拆出内层地址）。反代根路径 {@code /rbp}
     * 由 nginx 剥掉再转发，所以客户端拼 {@code /rbp/lain/…}，上游看到 {@code /lain/…}。
     */
    public static String coverProxyUrl(String raw) {
        String url = raw == null ? "" : raw.trim();
        if (url.isEmpty()) return "";
        if (url.startsWith("http://")) url = "https://" + url.substring("http://".length());

        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null) return "";
        //wsrv 只取内层原始地址；内层可能不带 scheme（imageFor 生成时就去掉了 https://）
        if ("wsrv.nl".equalsIgnoreCase(parsed.host())) {
            String inner = parsed.queryParameter("url");
            if (inner == null || inner.trim().isEmpty()) return "";
            inner = inner.trim();
            if (inner.startsWith("http://")) inner = "https://" + inner.substring("http://".length());
            if (!inner.startsWith("https://")) inner = "https://" + inner;
            parsed = HttpUrl.parse(inner);
            if (parsed == null) return "";
        }

        String host = parsed.host();
        String path = parsed.encodedPath();
        String query = parsed.query() == null ? "" : "?" + parsed.encodedQuery();
        //已经是反代图片地址（含 /rbp/v0 的 302 入口）：不要再套一层
        if (PROXY_HOST.equalsIgnoreCase(host) && path.startsWith("/rbp/")) return parsed.toString();
        if ("lain.bgm.tv".equalsIgnoreCase(host))
            return BASE_RB + "/lain" + path + query;
        if ("api.bgm.tv".equalsIgnoreCase(host) && path.startsWith("/v0/"))
            return BASE_RB + path + query;
        return "";
    }

    /**
     * 下载 Bangumi 封面到本地：走已鉴权的反代客户端（自动带 X-RB-Token，跟随同 host 302）。
     *
     * <p>先写 {@code .part} 再改名，失败不会留下半张图让 Glide 当成有效封面；
     * 响应为空、非图片、超过上限都判失败。
     *
     * @return true = file 已写入非空图片
     */
    public static boolean downloadCover(String raw, File file) {
        String url = coverProxyUrl(raw);
        if (url.isEmpty() || file == null) return false;

        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            Logu.w("bgm-cover", "封面目录创建失败：" + parent);
            return false;
        }
        File part = new File(file.getPath() + ".part");

        Response response = null;
        InputStream inputStream = null;
        FileOutputStream outputStream = null;
        try {
            Request request = new Request.Builder()
                    .url(url)
                    .header("User-Agent", userAgent())
                    .header("Accept", "image/*,*/*;q=0.8")
                    .build();
            response = client().newCall(request).execute();
            if (!response.isSuccessful() || response.body() == null) {
                Logu.w("bgm-cover", "HTTP " + response.code() + " host="
                        + (HttpUrl.parse(url) == null ? "?" : HttpUrl.parse(url).host()));
                return false;
            }
            String contentType = response.header("Content-Type");
            if (contentType != null
                    && !contentType.toLowerCase(Locale.ROOT).startsWith("image/")
                    && !contentType.toLowerCase(Locale.ROOT).startsWith("application/octet-stream")) {
                Logu.w("bgm-cover", "响应不是图片：" + contentType);
                return false;
            }

            inputStream = response.body().byteStream();
            outputStream = new FileOutputStream(part);
            byte[] buffer = new byte[16 * 1024];
            long total = 0;
            int len;
            while ((len = inputStream.read(buffer)) != -1) {
                total += len;
                if (total > MAX_COVER_BYTES) {
                    Logu.w("bgm-cover", "封面超过上限：" + total);
                    return false;
                }
                outputStream.write(buffer, 0, len);
            }
            outputStream.flush();
            if (total <= 0) {
                Logu.w("bgm-cover", "封面响应为空");
                return false;
            }
            if (file.exists() && !file.delete()) return false;
            if (!part.renameTo(file)) {
                Logu.w("bgm-cover", "封面改名失败：" + file);
                return false;
            }
            return true;
        } catch (IOException e) {
            Logu.w("bgm-cover", "封面下载异常 " + e.getClass().getSimpleName()
                    + " host=" + (HttpUrl.parse(url) == null ? "?" : HttpUrl.parse(url).host()));
            return false;
        } finally {
            if (inputStream != null) {
                try {
                    inputStream.close();
                } catch (IOException ignored) {
                }
            }
            if (outputStream != null) {
                try {
                    outputStream.close();
                } catch (IOException ignored) {
                }
            }
            if (response != null) response.close();
            //改名成功后 part 已不存在；失败/未完成时清掉临时文件
            if (part.exists()) part.delete();
        }
    }

    /** 热门榜缓存：6 小时内不重复请求，超时才后台刷新（榜单不会分钟级变化） */
    public static final long TTL_POPULAR = 6L * 60 * 60 * 1000;

    public static String listToJson(List<BgmSubject> list) {
        JSONArray array = new JSONArray();
        for (BgmSubject subject : list) array.put(toJson(subject));
        return array.toString();
    }

    public static List<BgmSubject> parseCachedList(String json) {
        if (json == null || json.isEmpty()) return new ArrayList<>();
        try {
            return parseSubjectArray(new JSONArray(json));
        } catch (JSONException e) {
            return new ArrayList<>();
        }
    }

    // ==================== 解析 ====================

    private static BgmSubject parseSubject(JSONObject item, boolean detail) {
        BgmSubject subject = new BgmSubject();
        subject.id = item.optLong("id", 0);
        subject.name = item.optString("name", "");
        subject.nameCn = item.optString("name_cn", "");
        subject.summary = item.optString("summary", "");
        subject.date = item.optString("date", "");
        subject.platform = item.optString("platform", "");
        subject.nsfw = item.optBoolean("nsfw", false);
        subject.totalEpisodes = item.optInt("total_episodes", 0);

        JSONObject images = item.optJSONObject("images");
        if (images != null) {
            subject.coverGrid = normalizeImage(images.optString("grid", ""), subject.id, "grid");
            subject.coverCommon = normalizeImage(images.optString("common", ""), subject.id, "common");
            subject.coverLarge = normalizeImage(images.optString("large", ""), subject.id, "large");
        }

        JSONObject rating = item.optJSONObject("rating");
        if (rating != null) {
            subject.score = rating.optDouble("score", 0);
            subject.rank = rating.optInt("rank", 0);
            subject.ratingTotal = rating.optInt("total", 0);
        }

        subject.airWeekday = item.optInt("air_weekday", 0);
        if (subject.airWeekday < 1 || subject.airWeekday > 7) subject.airWeekday = 0;

        JSONArray tags = item.optJSONArray("tags");
        if (tags != null) {
            for (int i = 0; i < tags.length() && i < 12; i++) {
                JSONObject tag = tags.optJSONObject(i);
                if (tag == null) continue;
                String name = tag.optString("name", "");
                if (!name.isEmpty()) subject.tags.add(name);
            }
        }

        if (detail) parseInfobox(item.optJSONArray("infobox"), subject);
        return subject;
    }

    /** 详情 infobox：放送星期是 air_weekday 缺失时的唯一可信补充来源 */
    private static void parseInfobox(JSONArray infobox, BgmSubject subject) {
        if (infobox == null) return;
        for (int i = 0; i < infobox.length(); i++) {
            JSONObject entry = infobox.optJSONObject(i);
            if (entry == null) continue;
            String key = entry.optString("key", "");
            Object value = entry.opt("value");

            if ("放送星期".equals(key) && subject.airWeekday == 0) {
                subject.airWeekday = parseWeekday(String.valueOf(value));
            } else if ("别名".equals(key) && value instanceof JSONArray) {
                JSONArray array = (JSONArray) value;
                for (int j = 0; j < array.length() && subject.aliases.size() < 8; j++) {
                    JSONObject alias = array.optJSONObject(j);
                    String text = alias == null ? "" : alias.optString("v", "");
                    if (!text.isEmpty()) subject.aliases.add(text);
                }
            }
        }
    }

    /** "星期五" / "每周五" / "周五" → 5；识别不出返回 0 */
    public static int parseWeekday(String text) {
        if (text == null) return 0;
        String value = text.trim();
        if (value.isEmpty()) return 0;
        String[] names = {"一", "二", "三", "四", "五", "六", "日"};
        for (int i = 0; i < names.length; i++) {
            if (value.contains(names[i])) return i + 1;
        }
        if (value.contains("天")) return 7;
        return 0;
    }

    // ==================== 排序 ====================

    public static final int SORT_DATE = 0;
    public static final int SORT_RANK = 1;
    public static final int SORT_NAME = 2;

    /** 默认按开播日期（早→晚），无日期的排末尾：季初先播的番先看到，符合发现新番的顺序 */
    public static void sort(List<BgmSubject> list, final int mode) {
        if (list == null || list.size() < 2) return;
        Collections.sort(list, new Comparator<BgmSubject>() {
            @Override
            public int compare(BgmSubject a, BgmSubject b) {
                switch (mode) {
                    case SORT_RANK: {
                        int rankA = a.rank > 0 ? a.rank : Integer.MAX_VALUE;
                        int rankB = b.rank > 0 ? b.rank : Integer.MAX_VALUE;
                        if (rankA != rankB) return Integer.compare(rankA, rankB);
                        return compareDate(a, b);
                    }
                    case SORT_NAME:
                        return a.title().compareToIgnoreCase(b.title());
                    default:
                        return compareDate(a, b);
                }
            }
        });
    }

    private static int compareDate(BgmSubject a, BgmSubject b) {
        boolean emptyA = a.date == null || a.date.isEmpty();
        boolean emptyB = b.date == null || b.date.isEmpty();
        if (emptyA && emptyB) return a.title().compareToIgnoreCase(b.title());
        if (emptyA) return 1;
        if (emptyB) return -1;
        int result = a.date.compareTo(b.date);
        return result != 0 ? result : a.title().compareToIgnoreCase(b.title());
    }

    /** 按星期筛选；weekday=0 表示「全部」。未知放送星期的条目只在「全部」出现 */
    public static List<BgmSubject> filterByWeekday(List<BgmSubject> source, int weekday) {
        if (source == null) return new ArrayList<>();
        if (weekday < 1 || weekday > 7) return source;
        List<BgmSubject> result = new ArrayList<>();
        for (BgmSubject subject : source) {
            if (subject.airWeekday == weekday) result.add(subject);
        }
        return result;
    }

    // ==================== 序列化（整季缓存用） ====================

    private static List<BgmSubject> parseSubjectArray(JSONArray array) {
        List<BgmSubject> list = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item != null) list.add(parseSubject(item, false));
        }
        return list;
    }

    private static JSONObject toJson(BgmSubject subject) {
        JSONObject item = new JSONObject();
        try {
            item.put("id", subject.id);
            item.put("name", subject.name);
            item.put("name_cn", subject.nameCn);
            item.put("summary", subject.summary);
            item.put("date", subject.date);
            item.put("platform", subject.platform);
            item.put("nsfw", subject.nsfw);
            item.put("total_episodes", subject.totalEpisodes);
            item.put("air_weekday", subject.airWeekday);

            JSONObject images = new JSONObject();
            images.put("grid", subject.coverGrid);
            images.put("common", subject.coverCommon);
            images.put("large", subject.coverLarge);
            item.put("images", images);

            JSONObject rating = new JSONObject();
            rating.put("score", subject.score);
            rating.put("rank", subject.rank);
            rating.put("total", subject.ratingTotal);
            item.put("rating", rating);

            JSONArray tags = new JSONArray();
            for (String tag : subject.tags) tags.put(tag);
            item.put("tags", tags);
        } catch (JSONException ignored) {
        }
        return item;
    }

    /** 仅供调试：当前接口源与候选顺序 */
    public static Map<String, String> debugInfo() {
        Map<String, String> info = new LinkedHashMap<>();
        //不打印凭据/令牌本身，只打印"是否已注入"与 tid，避免把密钥抄进日志或用户反馈截图
        info.put("rbConfigured", String.valueOf(isRbConfigured()));
        info.put("proxyConfigured", String.valueOf(isProxyConfigured()));
        info.put("activeBase", String.valueOf(getActiveBase()));
        StringBuilder candidates = new StringBuilder();
        for (String base : candidateBases()) {
            if (candidates.length() > 0) candidates.append(" → ");
            candidates.append(baseLabel(base));
        }
        info.put("candidates", candidates.toString());
        String tid = null;
        try {
            tid = SharedPreferencesUtil.getString(RB_TID_KEY, "");
        } catch (Throwable ignored) {
        }
        if (tid != null && !tid.isEmpty()) info.put("rbTid", tid);
        return info;
    }

    /** 调试展示用短名：两个反代同 host，只打域名区分不出来 */
    private static String baseLabel(String base) {
        if (BASE_RB.equals(base)) return "rb";
        if (BASE_PROXY.equals(base)) return "basic";
        if (BASE_DIRECT.equals(base)) return "direct";
        return hostOf(base);
    }
}
