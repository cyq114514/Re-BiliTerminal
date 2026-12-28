package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.settings.UpdateActivity;
import com.RobinNotBad.BiliClient.model.UpdateInfo;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 应用内自动检查更新（数据源：本仓库 cyq114514/Re-BiliTerminal 的 GitHub Releases）。
 *
 * 版本元数据来源（按默认探测顺序）：
 * - 首通道：官网 Netlify 反代的 update.json。它由境外服务器代取 release 资产，绕开
 *   「github.com 能连、release 资产域连不上」的国内网络现状（2026-11-28 无代理实测：
 *   GitHub 直连 update.json 3/3 超时 25s，官网 0.7~1.3s 返回同一份内容）。官网只提供
 *   版本元数据，下载地址仍按 fileName 重建到 GitHub/镜像，不采信它自带的 apkUrl。
 * - 主通道：release 资产 update.json（CI 发布时自动生成上传），走
 *   releases/latest/download/update.json 稳定直链。该地址在 github.com 域下，
 *   可被 ghproxy 系镜像整体前缀代理，且不占 api.github.com 的 60 次/小时限流。
 * - 兜底通道：GitHub Releases API（releases/latest），从 release 说明里的
 *   <!--ReBiliTerminal-update versionCode=... sha256=...--> 元数据注释解析版本号。
 *   老版本 release 两者皆无时 versionCode 为 0。
 * - 最后兜底：GitHub Pages 静态快照可能晚于 Release 部署，只在实时源没有可用信息时使用。
 *
 * 镜像：为国内网络环境提供可选镜像前缀（只重写 github.com 开头的 URL，applyMirror），
 * 默认直连。镜像列表放任用户选择而非硬编码，公共镜像可用性经常变化。
 *
 * 独立 OkHttpClient 的原因：更新链路必须 followRedirects(true)（GitHub 资产会 302 到
 * objects.githubusercontent.com，全局客户端的重定向白名单只放行 B 站域），且绝不注入
 * B 站 Cookie、不挂 CookieSaveInterceptor——凭证最小化，更新链路对登录态零依赖。
 * 但 TLS 兼容（API≤22 默认不启用 TLS1.2，访问 GitHub 必需）与 IPv4 DNS 仍复用全局配置。
 *
 * 下载到应用私有 cache 目录（免存储权限；放在内部 storage 而非 externalCacheDir——
 * 旧系统上外部存储的应用目录对持有写权限的其他应用并非强隔离，安装包必须放在
 * 其他进程不可写的位置），完成后做完整性校验再拉起系统安装器；支持断点续传，
 * 校验针对落盘后的完整文件（续传分片自然包含在内）。
 *
 * 完整性三道防线（防投毒/防残留坏包）：
 * 1. SHA-256 与期望大小校验：sha256 可用时必须匹配；否则退回 size 比对；两者皆无则拒绝安装；
 * 2. 安装包文件名携带版本号：上一版下载的残留包不会被误判为"本次已下载完成"；
 * 3. 签名校验：安装前比对安装包签名证书与当前应用一致，即使更新源（含镜像）被整体
 *    劫持、sha256 与包体同源被同时篡改，伪造包也无法通过安装闸门。
 */
public class UpdateManager {

    public static final String REPO_OWNER_SLASH_NAME = "cyq114514/Re-BiliTerminal";
    /**update.json 资产的稳定直链：始终指向"最新 release"上的该资产*/
    public static final String UPDATE_JSON_URL = "https://github.com/" + REPO_OWNER_SLASH_NAME + "/releases/latest/download/update.json";
    /**
     * 官网（Netlify）反代的 update.json，内容与上面的 release 资产逐字节相同。
     *
     * <p>域名与 {@code AboutActivity} / {@code CrashUploader} 里用的官网保持一致。
     * 之所以排在最前面：无代理的国内网络下 github.com 能连（302 在 0.6s 内返回），但
     * 重定向目标 release-assets.githubusercontent.com 不可达，导致 update.json 主通道
     * 实测 3/3 全部超时；官网由境外服务器代取，是唯一稳定又快（0.7~1.3s）的通道。
     * 该地址不在 github.com 域下，{@link #applyMirror(String, String)} 不会重写它。
     */
    public static final String OFFICIAL_UPDATE_JSON_URL = "https://re-biliterminal.netlify.app/api/update.json";
    static final String PAGES_UPDATE_JSON_URL = "https://cyq114514.github.io/Re-BiliTerminal/api/update.json";
    private static final String RELEASE_API = "https://api.github.com/repos/" + REPO_OWNER_SLASH_NAME + "/releases/latest";
    private static final String RELEASE_DOWNLOAD_DIR = "https://github.com/" + REPO_OWNER_SLASH_NAME + "/releases/download/";
    private static final String USER_AGENT = "Re-BiliTerminal-UpdateCheck";
    /**安装包文件名前缀（实际文件名为 前缀-版本号.apk：避免旧版本残留包被误认为本次下载完成）*/
    private static final String APK_FILE_PREFIX = "Re-BiliTerminal-update";
    /**旧版本使用的固定文件名（升级后一次性清理遗留）*/
    private static final String LEGACY_APK_FILE_NAME = "Re-BiliTerminal-update.apk";

    /**内置镜像预设（前缀 + 直连）；公共镜像可用性经常变化，用户可在检查更新页切换或自定义。
     *
     * <p>顺序即自动检查的探测顺序，同时决定官网源命中时的默认下载前缀
     * （见 {@link #officialDownloadPrefix()}）——所以排在第一位的那条会直接决定
     * "点立即更新"从哪下包，不只是影响探测快慢。
     *
     * <p>2026-11-28 无代理实测（本机 macOS，同一时段，元数据首字节 / APK 首字节）：
     * gh.acmsz.top 1.16~1.22s / 1.33s；gh-proxy.org 0.87~2.10s / 0.97s；
     * gh-proxy.com 2.22~3.02s / 2.25s（同日另一时段曾 13.5s）；gh.monlor.com 首字节 1.2s
     * 但整包抖动到 7.1s；gh.nxnow.top 8~10.6s；ghfast.top 3/3 超时（当前不可用）。
     * 据此把 acmsz 提到第一、gh-proxy.org 第二、gh-proxy.com 退到第三。全部镜像都支持
     * APK 的 Range 续传（实测 206）。
     *
     * <p>注意：镜像可用性波动极大（同一天内 gh-proxy.com 可以从 13.5s 变 2.2s；GitHub 直连
     * 也是时通时不通），这个顺序只是当前最优猜测，不是长期保证。探测本身是串行 fallback，
     * 某条变慢只影响总耗时，不影响最终能否拿到结果。*/
    public static final String[] MIRROR_PRESETS = {
            "",
            "https://gh.acmsz.top/",
            "https://gh-proxy.org/",
            "https://gh-proxy.com/",
            "https://gh.monlor.com/",
            "https://gh.nxnow.top/",
            "https://ghfast.top/"
    };
    private static final String KEY_MIRROR_PREFIX = "update_mirror_prefix";
    /**
     * 是否优先走官网反代取版本元数据（检查页「更新源」里的第一项）。默认 true。
     *
     * <p>与 {@link #KEY_MIRROR_PREFIX} 是两个正交的选择：关掉它表示"元数据不走官网"，
     * 此时回到原来的 直连 → 镜像 探测顺序；镜像前缀只决定下载地址与探测哪几个镜像。
     * 之所以单独存一个键而不是给镜像前缀塞特殊值：现有代码多处把镜像前缀当 URL 用
     * （applyMirror / hostOf / setMirrorPrefix 的 https 校验），塞特殊值会一路漏改。
     */
    private static final String KEY_OFFICIAL_FIRST = "update_official_first";
    /**用户点过"忽略此版本"的版本名（每次发现新版本只会提示一次）*/
    private static final String KEY_SKIPPED_VERSION = "update_skipped_version";

    private static final Pattern ASSET_PATH_SEGMENT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");
    private static final Pattern SHA256_VALUE = Pattern.compile("[0-9a-fA-F]{64}");
    private static final Pattern VERSION_CODE_PATTERN = Pattern.compile("versionCode\\s*=\\s*(\\d+)");
    private static final Pattern SHA256_PATTERN = Pattern.compile("sha256\\s*=\\s*([0-9a-fA-F]{64})");

    private static volatile OkHttpClient updateClient;
    private static volatile OkHttpClient metadataClient;
    private static volatile OkHttpClient shortProbeClient;
    private static volatile boolean downloadCanceled = false;
    /** 更新包下载/校验进行中：缓存清理（CacheJanitor/CacheCleaner）据此跳过 update 目录，避免删掉正在续传的文件。 */
    private static volatile boolean downloadActive = false;

    /** 更新包正在下载或校验中（同包内的缓存清理入口使用）。 */
    static boolean isDownloadActive() {
        return downloadActive;
    }
    /**上次成功拿到可用更新元数据（无论是否有新版）的时间；持久化，进程重启后仍生效*/
    private static final String KEY_LAST_AUTO_CHECK_MS = "update_last_auto_check_ms";
    /**前台两次自动检查的最小间隔：6 小时。只在前台页 resumed 时触发，不额外起定时器*/
    private static final long AUTO_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L;
    /**失败后的重试冷却：网络恢复后最多等 30 分钟，避免每次回前台都立刻重试*/
    private static final long AUTO_CHECK_RETRY_MS = 30 * 60 * 1000L;
    private static volatile boolean autoCheckInFlight = false;
    private static volatile long lastAutoAttemptMs = 0L;
    /**已发现新版但宿主页面已结束/被盖住：下次前台先补弹，不重新联网*/
    private static volatile boolean pendingPrompt = false;
    private static volatile UpdateInfo cachedInfo = null;

    public interface ProgressListener {
        void onProgress(long downloadedBytes, long totalBytes);
    }

    private static OkHttpClient client() {
        if (updateClient == null) {
            synchronized (UpdateManager.class) {
                if (updateClient == null) {
                    updateClient = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
                            .followRedirects(true)
                            .followSslRedirects(true)
                            .dns(new NetWorkUtil.Inet4Selector())
                            .connectTimeout(15, TimeUnit.SECONDS)
                            .readTimeout(60, TimeUnit.SECONDS)
                            .build();
                }
            }
        }
        return updateClient;
    }

    /**
     * 版本元数据专用 client（update.json / Release API）。与下载 {@link #client()} 的区别：
     * 元数据检查要跨 4 个源串行探测，任何一段拖太久，用户看到的就是「一直卡在检查更新中」——
     * 所以关掉连接失败静默重试（被重置的源多试一次只是把等待翻倍）、缩短读超时、
     * 加 callTimeout 总闸（DNS 挂死不受 connect/read 超时约束，只有总闸能兜底）。
     * 下载大文件不能套 callTimeout（慢网整包要远超 20 秒），所以拆成两个 client。
     */
    private static OkHttpClient metadataClient() {
        if (metadataClient == null) {
            synchronized (UpdateManager.class) {
                if (metadataClient == null) {
                    metadataClient = NetWorkUtil.setOkHttpSsl(new OkHttpClient.Builder())
                            .followRedirects(true)
                            .followSslRedirects(true)
                            .dns(new NetWorkUtil.Inet4Selector())
                            .retryOnConnectionFailure(false)
                            .connectTimeout(10, TimeUnit.SECONDS)
                            .readTimeout(15, TimeUnit.SECONDS)
                            .callTimeout(20, TimeUnit.SECONDS)
                            .build();
                }
            }
        }
        return metadataClient;
    }

    /**
     * 短超时探测 client（官网源 + GitHub 直连源共用）。
     *
     * <p>这两个源都可能在「连接已建立、响应体永远不来」的状态挂住：直连是 302 之后的
     * release 资产域不可达，官网是 CDN/函数冷启动异常。用 metadataClient 的 20s 总闸
     * 会把一次不可用放大成用户可见的半分钟等待，而且这两个源后面还有镜像兜底，
     * 所以只给 8s——正常响应实测 0.7~1.4s，8s 足够覆盖抖动，也能及时让位。
     * 复用 metadataClient 的连接池（newBuilder 共享池），不额外占连接。
     */
    private static OkHttpClient shortProbeClient() {
        if (shortProbeClient == null) {
            synchronized (UpdateManager.class) {
                if (shortProbeClient == null) {
                    shortProbeClient = metadataClient().newBuilder()
                            .connectTimeout(5, TimeUnit.SECONDS)
                            .readTimeout(6, TimeUnit.SECONDS)
                            .callTimeout(8, TimeUnit.SECONDS)
                            .build();
                }
            }
        }
        return shortProbeClient;
    }

    /**当前生效的镜像前缀（空串 = 直连）。*/
    public static String getMirrorPrefix() {
        return SharedPreferencesUtil.getString(KEY_MIRROR_PREFIX, "");
    }

    /**
     * 是否优先走官网反代取版本元数据。默认 true（老用户升级后无需任何操作即可受益）。
     * 用户在「更新源」里选「直连」或某个镜像时会被置为 false。
     */
    public static boolean isOfficialFirstEnabled() {
        return SharedPreferencesUtil.getBoolean(KEY_OFFICIAL_FIRST, true);
    }

    public static void setOfficialFirstEnabled(boolean enabled) {
        SharedPreferencesUtil.putBoolean(KEY_OFFICIAL_FIRST, enabled);
    }

    /**
     * 镜像前缀只允许 https://（明文 http 前缀会让更新流量整体暴露给同网段中间人；
     * 无 scheme 的输入还会让 OkHttp Request.url() 直接抛异常）。非法输入抛
     * IllegalArgumentException，调用方（自定义镜像输入框）负责先给出可读提示。
     */
    public static void setMirrorPrefix(String prefix) {
        String value = prefix == null ? "" : prefix.trim();
        if (!value.isEmpty()) {
            if (!value.startsWith("https://"))
                throw new IllegalArgumentException("镜像前缀必须是 https:// 开头");
            if (!value.endsWith("/")) value += "/";
        }
        SharedPreferencesUtil.putString(KEY_MIRROR_PREFIX, value);
    }

    /**镜像重写：仅作用于 github.com 的下载/直链地址，前缀即完整的镜像基地址（含尾斜杠）。*/
    public static String applyMirror(String githubUrl) {
        return applyMirror(getMirrorPrefix(), githubUrl);
    }

    /** 指定前缀的镜像重写（检查更新时逐个探测内置镜像用） */
    public static String applyMirror(String prefix, String githubUrl) {
        if (prefix != null && !prefix.isEmpty() && githubUrl.startsWith("https://github.com/"))
            return prefix + githubUrl;
        return githubUrl;
    }

    public static UpdateInfo getCachedInfo() {
        return cachedInfo;
    }

    /**当前已安装的 versionCode。*/
    public static long getInstalledVersionCode() {
        try {
            PackageInfo info = BiliTerminal.context.getPackageManager()
                    .getPackageInfo(BiliTerminal.context.getPackageName(), 0);
            return info.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    /**当前已安装的版本名（如 1.1.4）。*/
    public static String getInstalledVersionName() {
        try {
            PackageInfo info = BiliTerminal.context.getPackageManager()
                    .getPackageInfo(BiliTerminal.context.getPackageName(), 0);
            return info.versionName;
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 拉取最新版本信息：官网反代 → update.json 直连/镜像 → Releases API → Pages 静态兜底。
     * 网络失败抛 IOException；全部通道都拿不到版本元数据时返回 versionCode=0 的
     * {@link UpdateInfo}（isUsable()==false，只够展示"发布页/日志"，无法自动比较版本）。
     */
    /**
     * 逐源探测的回调：检查页用它把「正在尝试哪个源」刷到界面上，
     * 避免串行探测期间长时间无反馈被当成卡死。autoCheck 等静默路径传 null。
     */
    public interface SourceListener {
        void onTrying(String sourceName);
    }

    public static UpdateInfo fetchLatest() throws IOException {
        return fetchLatest(null);
    }

    public static UpdateInfo fetchLatest(SourceListener listener) throws IOException {
        UpdateInfo info = null;
        //首要通道：官网反代。无代理的国内网络下它比 GitHub 直连快一个数量级甚至唯一可用，
        //拿到可用元数据就直接返回——绝大多数用户本来就"没有新版"，不该为此等镜像探测。
        //用户可在「更新源」里显式关掉（选直连 / 某个镜像），此时完全按原顺序探测。
        boolean officialFirst = isOfficialFirstEnabled();
        if (officialFirst) {
            if (listener != null) listener.onTrying("官网");
            try {
                info = fetchViaOfficialSite();
            } catch (IOException e) {
                Logu.d("update", "官网源失败：" + e.getMessage());
            }
            if (info != null) {
                cachedInfo = info;
                return info;
            }
        }

        //元数据信任与镜像分离：官网不可用时退回 update.json 直连（镜像无法伪造直连拿到
        //的哈希），直连失败才退回镜像取元数据；即便镜像同时篡改了哈希与 APK 包体，
        //安装前的签名校验（verifyApkSignature）仍会拦下伪造包。
        //候选源：直连 → 用户选择的镜像 → 没选镜像时依次试内置镜像
        //（国内默认配置下直连几乎必然失败，不探测镜像的话"启动检查更新"等于不可用）
        String lastSourceError = "无可用 update.json";
        for (String prefix : checkSources()) {
            if (listener != null) listener.onTrying(sourceName(prefix));
            try {
                info = fetchViaUpdateJson(prefix);
            } catch (IOException e) {
                //该源不可达：记下最后一条，换下一个；最终错误会带进自动检查日志
                lastSourceError = sourceName(prefix) + ": " + e.getMessage();
                Logu.d("update", "源 " + sourceName(prefix) + " 失败：" + e.getMessage());
            }
            if (info != null) break;
        }
        if (info != null) {
            cachedInfo = info;
            return info;
        }
        if (listener != null) listener.onTrying("GitHub API");
        IOException apiError = null;
        try {
            info = fetchViaApi();
        } catch (IOException e) {
            apiError = e;
        }

        // Pages 是发布后的静态快照，不能挡住实时源的新版本。明确选择直连/镜像时不探测官网。
        if (officialFirst && (info == null || !info.isUsable()
                || (info.size <= 0 && !hasSha256(info)))) {
            if (listener != null) listener.onTrying("GitHub Pages");
            try {
                UpdateInfo snapshot = fetchUpdateJsonFrom(PAGES_UPDATE_JSON_URL,
                        shortProbeClient(), officialDownloadPrefix());
                if (snapshot != null) {
                    cachedInfo = snapshot;
                    return snapshot;
                }
            } catch (IOException e) {
                Logu.d("update", "GitHub Pages 源失败：" + e.getMessage());
            }
        }
        if (apiError != null) {
            throw new IOException(apiError.getMessage()
                    + "（update.json 源均失败，最后：" + lastSourceError + "）", apiError);
        }
        cachedInfo = info;
        return info;
    }

    private static boolean hasSha256(UpdateInfo info) {
        return info.sha256 != null && SHA256_VALUE.matcher(info.sha256).matches();
    }

    /**源的展示名：空串 = 直连，镜像取 host*/
    private static String sourceName(String prefix) {
        if (prefix == null || prefix.isEmpty()) return "直连";
        String host = prefix.replaceFirst("^https?://", "");
        int slash = host.indexOf('/');
        return slash == -1 ? host : host.substring(0, slash);
    }

    /** 检查更新的候选源：空串表示直连；配了镜像就只跟用户的选择（尊重手动设置） */
    private static String[] checkSources() {
        String user = getMirrorPrefix();
        if (!user.isEmpty()) return new String[]{"", user};
        java.util.List<String> list = new java.util.ArrayList<>();
        list.add("");
        for (String preset : MIRROR_PRESETS) {
            if (!preset.isEmpty()) list.add(preset);
        }
        return list.toArray(new String[0]);
    }

    /**
     * 官网反代 update.json。与 {@link #fetchViaUpdateJson(String)} 共用解析逻辑，
     * 区别只有两点：走短超时 client、下载前缀不能用官网地址（见 {@link #officialDownloadPrefix()}）。
     */
    private static UpdateInfo fetchViaOfficialSite() throws IOException {
        return fetchUpdateJsonFrom(OFFICIAL_UPDATE_JSON_URL, shortProbeClient(), officialDownloadPrefix());
    }

    /**
     * 官网元数据源对应的下载前缀：用户显式选过镜像就尊重用户；没选时用内置镜像里排第一的
     * 那个（{@link #MIRROR_PRESETS} 的顺序即维护者按可用性排的探测顺序）。
     *
     * <p>没有退回直连：无代理网络下 release 资产域实测 15s 超时、0 字节，把用户丢给直连
     * 等于"点了立即更新必然失败"。包体无论从哪个前缀下载，安装前都要过
     * {@link #verifyApkIntegrity} 的哈希/大小与签名双校验，所以这里的选择不影响安全性。
     */
    static String officialDownloadPrefix() {
        String user = getMirrorPrefix();
        if (!user.isEmpty()) return user;
        for (String preset : MIRROR_PRESETS) {
            if (!preset.isEmpty()) return preset;
        }
        return "";
    }

    /**release 资产 update.json。prefix 为空表示直连。资产不存在/不含文件名时返回 null 走兜底。*/
    private static UpdateInfo fetchViaUpdateJson(String prefix) throws IOException {
        //下载地址：用户手动选了镜像就始终走用户的镜像（旧行为，下载更快也更容易成功）；
        //没选镜像（自动探测）时才跟随本次真正取到元数据的那个源
        String downloadPrefix = getMirrorPrefix();
        if (downloadPrefix.isEmpty()) downloadPrefix = prefix;
        //直连这一源用短超时：无代理网络下 302 之后会挂在 release 资产域上，等满 20s
        //才轮到镜像。镜像源仍用 metadataClient（部分镜像首页响应就要 13s，不能掐）
        OkHttpClient client = prefix == null || prefix.isEmpty() ? shortProbeClient() : metadataClient();
        return fetchUpdateJsonFrom(applyMirror(prefix, UPDATE_JSON_URL), client, downloadPrefix);
    }

    /**
     * 从任意 update.json 地址解析版本元数据。
     *
     * @param downloadPrefix APK 下载地址的前缀（用户镜像 / 内置镜像 / 空串直连），
     *                       与元数据来源解耦：官网来的元数据也不会把下载引到官网上。
     */
    private static UpdateInfo fetchUpdateJsonFrom(String url, OkHttpClient client, String downloadPrefix) throws IOException {
        Request request = new Request.Builder().url(url).header("User-Agent", USER_AGENT).build();
        try (Response response = client.newCall(request).execute()) {
            try (ResponseBody body = response.body()) {
                if (response.code() == 404) return null;   //最新 release 还没上传 update.json：走 API 兜底
                if (!response.isSuccessful() || body == null)
                    throw new IOException("HTTP " + response.code());
                JSONObject json = new JSONObject(body.string());
                UpdateInfo info = new UpdateInfo();
                info.versionCode = json.optLong("versionCode", 0);
                info.versionName = json.optString("versionName", "");
                info.tagName = json.optString("tagName", info.versionName.isEmpty() ? "" : "v" + info.versionName);
                info.notes = json.optString("notes", "");
                info.releaseUrl = json.optString("htmlUrl", "https://github.com/" + REPO_OWNER_SLASH_NAME + "/releases/latest");
                info.sha256 = json.optString("sha256", null);
                info.size = json.optLong("size", -1);
                String fileName = json.optString("fileName", "");
                // 发布资产按 tag 固定。静态快照或缓存旧了，也绝不能下载 latest 的另一版 APK。
                long parsedVersion = VersionNameUtil.parse(info.versionName);
                if (info.versionName.isEmpty() || !ASSET_PATH_SEGMENT.matcher(info.tagName).matches()
                        || !ASSET_PATH_SEGMENT.matcher(fileName).matches()
                        || !fileName.toLowerCase(Locale.ROOT).endsWith(".apk")
                        || fileName.toLowerCase(Locale.ROOT).contains("unsigned")
                        || (info.versionCode <= 0 && parsedVersion < 0)
                        || (info.size <= 0 && !hasSha256(info))) return null;
                if (!hasSha256(info)) info.sha256 = null;
                info.apkUrl = applyMirror(downloadPrefix, RELEASE_DOWNLOAD_DIR + info.tagName + "/" + fileName);
                return info;
            } catch (org.json.JSONException | NumberFormatException e) {
                return null;   //内容异常当资产缺失处理，走 API 兜底
            }
        }
    }

    /**兜底通道：GitHub Releases API，版本元数据取自 release 说明里的注释。*/
    private static UpdateInfo fetchViaApi() throws IOException {
        Request request = new Request.Builder()
                .url(RELEASE_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", USER_AGENT)
                .build();
        try (Response response = metadataClient().newCall(request).execute()) {
            try (ResponseBody body = response.body()) {
                if (!response.isSuccessful() || body == null)
                    throw new IOException("HTTP " + response.code() + (response.code() == 403 ? "（可能触发了接口频率限制）" : ""));
                UpdateInfo info = parseRelease(new JSONObject(body.string()));
                if (info.apkUrl != null && !info.apkUrl.isEmpty()) info.apkUrl = applyMirror(info.apkUrl);
                return info;
            } catch (org.json.JSONException e) {
                throw new IOException("更新信息解析失败", e);
            }
        }
    }

    private static UpdateInfo parseRelease(JSONObject release) throws org.json.JSONException {
        UpdateInfo info = new UpdateInfo();
        info.tagName = release.optString("tag_name", "");
        info.releaseUrl = release.optString("html_url", "");
        info.notes = release.optString("body", "");
        info.versionName = info.tagName.startsWith("v") ? info.tagName.substring(1) : info.tagName;

        //从资产里挑出可安装的 APK（过滤 unsigned 包：未签名无法覆盖安装）
        org.json.JSONArray assets = release.optJSONArray("assets");
        for (int i = 0; assets != null && i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String name = asset.optString("name", "").toLowerCase(Locale.ROOT);
            String url = asset.optString("browser_download_url", "");
            if (url.isEmpty()) continue;
            if (name.endsWith(".apk") && !name.contains("unsigned")) {
                if (info.apkUrl == null || info.apkUrl.isEmpty()) {
                    info.apkUrl = url;
                    //API 兜底通道的完整性兜底依据：GitHub 一直提供资产 size，
                    //较新的 API 还提供 digest（格式 sha256:xxxx），元数据注释缺失时至少能校验大小
                    info.size = asset.optLong("size", -1);
                    String digest = asset.optString("digest", "");
                    if (digest.startsWith("sha256:")) info.sha256 = digest.substring("sha256:".length());
                }
            }
        }

        //机器可读元数据：release 说明里的 <!--ReBiliTerminal-update versionCode=... sha256=...-->
        long versionCode = 0;
        String sha256 = null;
        int metaStart = info.notes.indexOf("ReBiliTerminal-update");
        if (metaStart != -1) {
            int metaEnd = info.notes.indexOf("-->", metaStart);
            String meta = info.notes.substring(metaStart,
                    metaEnd == -1 ? Math.min(metaStart + 500, info.notes.length()) : metaEnd);
            Matcher codeMatcher = VERSION_CODE_PATTERN.matcher(meta);
            if (codeMatcher.find()) versionCode = parseLong(codeMatcher.group(1));
            Matcher shaMatcher = SHA256_PATTERN.matcher(meta);
            if (shaMatcher.find()) sha256 = shaMatcher.group(1);
        }
        info.versionCode = versionCode;
        if (sha256 != null) info.sha256 = sha256;
        if (!hasSha256(info)) info.sha256 = null;
        return info;
    }

    private static long parseLong(String str) {
        try {
            return Long.parseLong(str);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * 该 release 是否是一个可提示的更新（元数据齐全、有 APK、版本比当前新）。
     * 判断依据：versionName 语义化比较（版本名是每次发版必然变化的字段，
     * 从根上规避 versionCode 重复的历史问题）；版本名任一侧解析失败时退回 versionCode 比较。
     */
    public static boolean isNewer(UpdateInfo info) {
        if (info == null || !info.isUsable()) return false;
        long latest = VersionNameUtil.parse(info.versionName);
        long installed = VersionNameUtil.parse(getInstalledVersionName());
        if (latest >= 0 && installed >= 0) return latest > installed;
        return info.versionCode > 0 && info.versionCode > getInstalledVersionCode();
    }

    /**
     * 前台静默自动检查：由推荐页 / 主菜单的 onResume 在回到首页时调用。
     *
     * <p>触发规则（修 2026-11-21 反馈「开了自动更新仍收不到」）：
     * - 开关在方法内统一判断，任何调用方都不能绕过「启动时检查更新」；
     * - 上次成功检查 6 小时内不重复联网；失败不写成功时间，下次前台（30 分钟冷却后）自动重试；
     * - 失败只写 Logu，不弹提示；发现新版但宿主页面已结束时，缓存提示等下次前台补弹。
     */
    public static void autoCheck(final Activity activity) {
        if (activity == null) return;
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.UPDATE_CHECK_ON_START, true)) return;

        //上次已经查到新版但没弹出来（宿主页在请求返回前结束/被盖住）：先补弹，不重新联网
        if (pendingPrompt && cachedInfo != null && isNewer(cachedInfo)) {
            String skipped = SharedPreferencesUtil.getString(KEY_SKIPPED_VERSION, "");
            if (cachedInfo.versionName.equals(skipped)) {
                pendingPrompt = false;
            } else {
                pendingPrompt = false;
                showPrompt(activity, cachedInfo);
                return;
            }
        }

        long now = System.currentTimeMillis();
        long lastSuccess = SharedPreferencesUtil.getLong(KEY_LAST_AUTO_CHECK_MS, 0L);
        if (!shouldCheck(true, autoCheckInFlight, now, lastSuccess, lastAutoAttemptMs)) return;

        autoCheckInFlight = true;
        lastAutoAttemptMs = now;
        CenterThreadPool.run(() -> {
            try {
                UpdateInfo info = fetchLatest();
                if (info == null || !info.isUsable()) {
                    //元数据拿到但不可用（缺 versionName/APK）：不算成功，下次前台重试
                    Logu.e("update", "自动检查未拿到可用版本信息（versionName / APK 资产缺失）");
                    return;
                }
                SharedPreferencesUtil.putLong(KEY_LAST_AUTO_CHECK_MS, System.currentTimeMillis());
                if (!isNewer(info)) {
                    deleteOldApkFile();   //已是最新：顺手清理残留的更新包
                    return;
                }
                if (info.versionName.equals(SharedPreferencesUtil.getString(KEY_SKIPPED_VERSION, ""))) return;

                activity.runOnUiThread(() -> {
                    if (activity.isDestroyed() || activity.isFinishing()) {
                        pendingPrompt = true;   //留住，下次前台补弹
                        return;
                    }
                    showPrompt(activity, info);
                });
            } catch (Exception e) {
                //自动检查不打扰用户，但必须留日志：此前完全静默，线上无法判断是网络还是元数据问题
                Logu.e("update", "自动检查失败：" + e);
            } finally {
                autoCheckInFlight = false;
            }
        });
    }

    private static void showPrompt(final Activity activity, final UpdateInfo info) {
        if (activity.isDestroyed() || activity.isFinishing()) {
            pendingPrompt = true;
            return;
        }
        //自适应弹窗：更新说明是多行长文本且带三个按钮，系统弹窗在放大界面后
        //按钮会被顶出屏幕（三按钮还会被系统改成竖排，进一步挤掉正文）
        new AdaptiveDialog.Builder(activity)
                .setTitle("发现新版本 " + info.versionName)
                .setMessage(buildShortNotes(info))
                .setPositiveButton("立即更新", (dialog, which) ->
                        activity.startActivity(new Intent(activity, UpdateActivity.class)))
                .setNeutralButton("忽略此版本", (dialog, which) ->
                        SharedPreferencesUtil.putString(KEY_SKIPPED_VERSION, info.versionName))
                .setNegativeButton("以后再说", null)
                .show();
    }

    /**
     * 自动检查的节流判定（抽成纯函数便于 JVM 单测）。
     *
     * @param lastSuccessMs 上次成功检查时间；0 表示从未成功
     * @param lastAttemptMs 上次尝试时间；失败后 30 分钟内不再重试
     */
    static boolean shouldCheck(boolean enabled, boolean inFlight, long now,
                               long lastSuccessMs, long lastAttemptMs) {
        if (!enabled || inFlight) return false;
        if (lastSuccessMs > now) return true;   //系统时间回拨：当作需要检查
        if (lastAttemptMs > 0 && now - lastAttemptMs < AUTO_CHECK_RETRY_MS) return false;
        return lastSuccessMs <= 0 || now - lastSuccessMs >= AUTO_CHECK_INTERVAL_MS;
    }

    /** 用户重新打开「启动时检查更新」时调用：清掉忽略版本、重置节流，下一次前台立即检查。 */
    public static void onAutoCheckEnabled() {
        SharedPreferencesUtil.putString(KEY_SKIPPED_VERSION, "");
        SharedPreferencesUtil.putLong(KEY_LAST_AUTO_CHECK_MS, 0L);
        lastAutoAttemptMs = 0L;
        pendingPrompt = false;
    }

    private static String buildShortNotes(UpdateInfo info) {
        String notes = info.notes == null ? "" : info.notes
                .replace("<!--ReBiliTerminal-update", "").replaceAll("-->\\s*$", "").trim();
        if (notes.length() > 500) notes = notes.substring(0, 500) + "……";
        return "最新版本：" + info.versionName + "\n当前版本：" + getInstalledVersionName() + "\n\n" + notes;
    }

    /**
     * 下载目标目录。必须用内部 cacheDir（其他进程不可写）：externalCacheDir 在
     * 旧系统 + 老式存储授权下，同设备其他应用有能力放入同名文件，若被直接复用为
     * "已下载完成"的安装包，等于给同设备恶意 App 开了以本应用身份投递 APK 的口子。
     */
    private static File updateDir(Context context) {
        File dir = new File(context.getCacheDir(), "update");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    /**本次更新对应的安装包文件（文件名携带版本号，残留包不会被误认为新版本的下载结果）。*/
    public static File getApkFile(Context context, UpdateInfo info) {
        String version = info == null || info.versionName == null ? "" : info.versionName.trim();
        return new File(updateDir(context), apkFileName(version));
    }

    /** 版本号 → 安装包文件名（过滤非法字符；版本为空时用 unknown）。 */
    private static String apkFileName(String version) {
        String raw = version == null ? "" : version.trim();
        StringBuilder name = new StringBuilder(APK_FILE_PREFIX);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '.' || c == '-') name.append(c);
        }
        if (name.length() == APK_FILE_PREFIX.length()) name.append("-unknown");
        name.append(".apk");
        return name.toString();
    }

    /**
     * 当前已安装版本对应的安装包文件（不创建目录）。
     * 更新安装完成后，新版本首次启动时由 CacheJanitor 回收该文件；版本名取不到时返回 null。
     */
    static File installedVersionApkFile(Context context) {
        if (context == null) return null;
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (info == null || info.versionName == null || info.versionName.trim().isEmpty()) return null;
            return new File(new File(context.getCacheDir(), "update"), apkFileName(info.versionName));
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 清理更新目录中的所有残留安装包（旧版本文件、校验失败被跳过删除的半成品等）。
     * 顺带删除旧版本使用的固定文件名残留与外部缓存目录里的历史文件。
     */
    public static void deleteOldApkFile() {
        try {
            File dir = updateDir(BiliTerminal.context);
            File[] files = dir.listFiles();
            if (files != null) for (File f : files) f.delete();
            //旧版本下载目录在 externalCacheDir/update：迁移到内部存储后一次性清理
            File legacyBase = BiliTerminal.context.getExternalCacheDir();
            if (legacyBase != null) new File(new File(legacyBase, "update"), LEGACY_APK_FILE_NAME).delete();
        } catch (Exception ignored) {
        }
    }

    public static void cancelDownload() {
        downloadCanceled = true;
    }

    /**
     * 公共 Download 目录下的导出位置：Download/Re-BiliTerminal/<同名>.apk。
     * 用户反馈：部分设备（Wear OS 等）拉不起系统安装器，只能拿安装包源文件调试安装，
     * 所以校验通过的包要额外存一份到公共目录。
     */
    public static File exportedApkFile(Context context, UpdateInfo info) {
        //targetSdk 26 走 legacy 存储视图，旧 File API 在各手表系统上都可写
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "Re-BiliTerminal");
        return new File(dir, getApkFile(context, info).getName());
    }

    /**
     * 把已通过校验的安装包复制到公共 Download 目录。放在 verifyApkIntegrity 之后是
     * 刻意的：公共目录里的文件其他应用可读可替换，绝不能出现未验证的包，否则等于
     * 给"下到一半被换掉的半成品"开了展示位。无存储权限/空间不足时静默放弃，
     * 内部的安装主流程不受影响。
     */
    private static void exportVerifiedApkToDownloads(UpdateInfo info, File apkFile) {
        try {
            File target = exportedApkFile(BiliTerminal.context, info);
            File dir = target.getParentFile();
            if (dir == null || (!dir.exists() && !dir.mkdirs())) return;
            if (target.exists()) target.delete();   //同版本重下/续传后覆盖旧导出
            InputStream in = new FileInputStream(apkFile);
            try {
                OutputStream out = new FileOutputStream(target);
                try {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                    out.flush();
                } finally {
                    out.close();
                }
            } finally {
                in.close();
            }
        } catch (Exception ignored) {
            //导出是附加能力：权限没给/空间不足都不打扰用户，安装走内部文件
        }
    }

    /**
     * 下载更新包（断点续传 + 流式完整性校验）。
     * 校验失败/取消时抛 IOException 并清理半成品，调用方在后台线程调用。
     */
    public static File downloadApk(Context context, UpdateInfo info, ProgressListener listener) throws IOException {
        downloadActive = true;
        try {
            return downloadApkInternal(context, info, listener);
        } finally {
            downloadActive = false;
        }
    }

    private static File downloadApkInternal(Context context, UpdateInfo info, ProgressListener listener) throws IOException {
        downloadCanceled = false;
        File file = getApkFile(context, info);
        File dir = updateDir(context);

        //清掉其他版本号的残留安装包（上一版本的包对本版下载没有续传价值）
        File[] stale = dir.listFiles();
        if (stale != null) for (File f : stale) if (!f.equals(file)) f.delete();

        long existing = file.exists() ? file.length() : 0;
        Request.Builder requestBuilder = new Request.Builder().url(info.apkUrl).header("User-Agent", USER_AGENT);
        if (existing > 0) requestBuilder.header("Range", "bytes=" + existing + "-");

        Response response = client().newCall(requestBuilder.build()).execute();
        try {
            if (existing > 0 && response.code() == 416) {
                //Range 起点越界（本地残片比服务器文件还长，旧包重进/新版更小都会命中）：
                //从不清文件重下会永远 416，删掉残片全量重启
                response.close();
                file.delete();
                existing = 0;
                response = client().newCall(new Request.Builder().url(info.apkUrl).header("User-Agent", USER_AGENT).build()).execute();
                if (!response.isSuccessful())
                    throw new IOException("下载失败：HTTP " + response.code());
            } else if (existing > 0 && response.code() == 200) {
                //服务器忽略 Range 返回了全量 200：必须丢弃残片从头写，否则产出永久损坏的 APK
                response.close();
                file.delete();
                existing = 0;
                response = client().newCall(new Request.Builder().url(info.apkUrl).header("User-Agent", USER_AGENT).build()).execute();
                if (!response.isSuccessful())
                    throw new IOException("下载失败：HTTP " + response.code());
            } else if (!response.isSuccessful() && response.code() != 206) {
                throw new IOException("下载失败：HTTP " + response.code());
            }

            ResponseBody body = response.body();
            if (body == null) throw new IOException("下载失败：响应体为空");
            boolean append = existing > 0 && response.code() == 206;
            long total = append ? existing + Math.max(0, body.contentLength()) : Math.max(0, body.contentLength());

            InputStream input = body.byteStream();
            OutputStream output = new FileOutputStream(file, append);
            long read = existing;   //声明在内层 try 之外：下载结束后还要上报最终进度
            try {
                byte[] buffer = new byte[8192];
                int count;
                long lastReport = 0;
                while ((count = input.read(buffer)) != -1) {
                    if (downloadCanceled) throw new IOException("下载已取消");
                    output.write(buffer, 0, count);
                    read += count;
                    long now = System.currentTimeMillis();
                    if (now - lastReport >= 200) {
                        lastReport = now;
                        listener.onProgress(read, total);
                    }
                }
                output.flush();
            } finally {
                try {
                    output.close();
                } catch (IOException ignored) {
                }
                input.close();
            }

            listener.onProgress(read, read);

            //完整性 + 签名双校验（详见 verifyApkIntegrity）：不通过会删文件并抛异常
            verifyApkIntegrity(context, info, file);
            //校验通过后才导出到公共 Download 目录：导出失败不影响安装主流程
            exportVerifiedApkToDownloads(info, file);
            return file;
        } catch (IOException e) {
            downloadCanceled = false;
            throw e;
        } finally {
            response.close();
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format(Locale.ROOT, "%02x", b));
        return sb.toString();
    }

    private static String sha256Of(File file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (Exception e) {
            throw new IOException("设备不支持 SHA-256", e);
        }
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) digest.update(buf, 0, n);
        } catch (IOException e) {
            throw e;
        }
        return toHex(digest.digest());
    }

    /**
     * 安装前的完整性闸门：sha256 可用必须匹配（不匹配 = 包体损坏或被篡改）；
     * 无 sha256 时退回期望大小比对；两者皆无（更新源连校验信息都不给）直接拒绝安装。
     * 通过后再校验签名证书与当前应用一致（防更新源被整体劫持后"合法哈希+恶意包体"）。
     * 失败时删除文件并抛 IOException，在后台线程调用。
     */
    public static void verifyApkIntegrity(Context context, UpdateInfo info, File file) throws IOException {
        boolean checked = false;
        if (info.sha256 != null && info.sha256.length() == 64) {
            String actual = sha256Of(file);
            if (!actual.equalsIgnoreCase(info.sha256)) {
                file.delete();
                throw new IOException("更新包校验失败（SHA-256 不符），已删除下载内容，请重试");
            }
            checked = true;
        }
        if (!checked && info.size > 0) {
            if (file.length() != info.size) {
                file.delete();
                throw new IOException("更新包校验失败（大小不符），已删除下载内容，请重试");
            }
            checked = true;
        }
        if (!checked) {
            file.delete();
            throw new IOException("更新源未提供完整性校验信息，已中止安装。可到发布页手动下载安装包");
        }
        verifyApkSignature(context, file);
    }

    /**
     * 校验安装包的签名证书与当前已安装应用一致。更新链路的最终防线：无论哈希来自
     * 直连还是镜像（镜像被劫持时哈希与包体可能被同时篡改），伪造包都因签名对不上
     * 而无法以本应用的身份被安装。
     */
    public static void verifyApkSignature(Context context, File apkFile) throws IOException {
        try {
            PackageInfo apkInfo = context.getPackageManager().getPackageArchiveInfo(
                    apkFile.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_SIGNATURES);
            if (apkInfo == null) throw new IOException("安装包无法解析（可能已损坏），已中止安装");
            Set<String> apkCerts = certHashes(apkInfo);
            Set<String> installedCerts = certHashes(context.getPackageManager().getPackageInfo(
                    context.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_SIGNATURES));
            if (apkCerts.isEmpty() || installedCerts.isEmpty() || !apkCerts.equals(installedCerts)) {
                apkFile.delete();
                throw new IOException("安装包签名与当前应用不一致（疑似被篡改），已中止安装并删除该包");
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("安装包签名校验失败，已中止安装", e);
        }
    }

    private static Set<String> certHashes(PackageInfo info) throws Exception {
        Set<String> hashes = new LinkedHashSet<>();
        Signature[] sigs = null;
        if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null)
            sigs = info.signingInfo.getApkContentsSigners();
        else if (info.signatures != null)
            sigs = info.signatures;
        if (sigs != null) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (Signature sig : sigs)
                hashes.add(toHex(digest.digest(sig.toByteArray())));
        }
        return hashes;
    }

    /**拉起系统安装器。Android 8+ 先检查"安装未知应用"授权，未授予时引导到设置页。*/
    public static void installApk(Activity activity, File apkFile) {
        if (Build.VERSION.SDK_INT >= 26) {
            if (!activity.getPackageManager().canRequestPackageInstalls()) {
                MsgUtil.showMsg("请先允许本应用\"安装未知应用\"，再重新点击安装");
                try {
                    activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + activity.getPackageName())));
                } catch (Exception e) {
                    //个别 ROM 没有该设置页：退回应用详情页
                    activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + activity.getPackageName())));
                }
                return;
            }
        }

        Uri uri;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".FileProvider", apkFile);
        } else {
            uri = Uri.fromFile(apkFile);
        }
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        activity.startActivity(intent);
    }
}
