package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.os.Build;

import com.RobinNotBad.BiliClient.BuildConfig;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 崩溃上报：把崩溃现场写到本地文件，并尽力发送到自建收集服务（Supabase）。
 *
 * <p>设计前提（实测得出）：部分网络环境下该域名会被重置（WiFi 下截断、手机流量下正常），
 * 所以**上报失败是常态而不是异常**。因此每次崩溃都先落本地文件，再尝试上传；
 * 上传失败进入待发队列，下次冷启动补发，最多保留 {@link #MAX_PENDING} 条。
 *
 * <p>采集范围刻意收窄：机型、系统版本、应用版本、随机安装标识、堆栈、线程名、崩溃页面。
 * <b>不采集</b> IMEI / OAID / AndroidID / 账号信息（mid、Cookie）。
 */
public final class CrashUploader {

    /**
     * 自建收集服务（Supabase 表 crash_reports）。publishable key 只能插入、读不到数据。
     * 包级可见：androidTest 的 TLS 回移验证要用（docs/decisions-tls-backport.md）。
     */
    static final String DIRECT_ENDPOINT =
            "https://yiplvonquoxpfrcayozg.supabase.co/rest/v1/crash_reports";

    /**
     * 官网反代（netlify/functions/crash.mjs）。
     * 实测部分网络直连 supabase.co 会被重置/拒连（类头注释「上报失败是常态」的来源），
     * netlify 域名可达性好得多，所以先走反代、失败再回落直连。
     */
    static final String PROXY_ENDPOINT =
            "https://re-biliterminal.netlify.app/.netlify/functions/crash";
    private static final String API_KEY = "sb_publishable_c4ZISmj36Nn0stegNoAszA_SlWp-3Xr";

    private static final MediaType JSON_TYPE = MediaType.parse("application/json; charset=utf-8");

    /** 单次上报超时：崩溃路径上不能等太久 */
    private static final long TIMEOUT_SECONDS = 8;

    /**
     * 待发队列上限。弱网设备上队列经常是满的，所以入队时按优先级淘汰：
     * 先丢 p1（播放哨兵这种"可疑但证据弱"的记录），再丢最旧的 p0，避免真崩溃被挤掉。
     */
    private static final int MAX_PENDING = 8;

    /** 本地崩溃记录文件保留份数 */
    private static final int MAX_LOCAL_FILES = 20;

    /** 上传认领后缀：同一待发文件只允许一个路径 POST（防重复上报） */
    private static final String INFLIGHT_SUFFIX = ".inflight";
    /** 认领后超过这个时长仍未删除，视为进程中途死亡，下次启动收回队列 */
    private static final long INFLIGHT_STALE_MS = 10 * 60 * 1000L;

    /**
     * 单条待发记录的最大重试次数。
     * 队列里如果有一条被服务端永久拒绝（表约束不匹配、字段超长等 4xx），
     * 旧实现"首条失败就 break"会让后面所有记录永远发不出去，所以改成
     * 「跳过继续 + 计次 + 到上限丢弃并留痕」。
     *
     * <p>3 次改 20 次：实测米兔手表连续多天 TLS 握手失败，3 次启动就把现场丢了，
     * 等于对最需要排障的设备失明。4xx 仍是一次即丢（见 {@link #flushPending}），
     * 只有网络/TLS 类失败才按这个上限计数。
     */
    private static final int MAX_RETRY = 20;

    /** 安装标识键：随机 UUID，卸载重装才会变，不含任何账号信息 */
    private static final String KEY_DEVICE_ID = "crash_report_device_id";

    private static final int MAX_MESSAGE = 500;
    private static final int MAX_STACK = 32000;

    /** 崩溃时所在的页面（类名），由 Application 的 Activity 回调维护 */
    private static volatile String currentPage = "";

    /** 最近一次上传的 HTTP 状态码：-1 表示没连上（断网/DNS/被重置），由崩溃页展示便于定性 */
    private static volatile int lastHttpCode = -1;

    private static OkHttpClient client;
    private enum UploadKind {
        CRASH, USAGE;

        boolean isAllowed() {
            return this == USAGE ? CrashReportUtil.isUsageStatsEnabled() : CrashReportUtil.isEnabled();
        }
    }

    private static final java.util.Map<Call, UploadKind> activeCalls = new java.util.HashMap<>();

    static void cancelUploads() {
        cancel(UploadKind.CRASH);
    }

    static void cancelUsageStats() {
        cancel(UploadKind.USAGE);
    }

    private static void cancel(UploadKind kind) {
        synchronized (activeCalls) {
            for (java.util.Map.Entry<Call, UploadKind> entry : activeCalls.entrySet()) {
                if (entry.getValue() == kind) entry.getKey().cancel();
            }
        }
    }

    private CrashUploader() {
    }

    public static void setCurrentPage(String page) {
        currentPage = page == null ? "" : page;
    }

    /** 组装上报体。所有字段与 crash_reports 表的列一一对应。 */
    public static JSONObject buildReport(Context context, Throwable throwable,
                                         String threadName, String stackText) {
        JSONObject report = new JSONObject();
        try {
            report.put("install_id", deviceId(context));
            report.put("app_version", BuildConfig.VERSION_NAME);
            report.put("android_version", Build.VERSION.RELEASE == null ? "" : Build.VERSION.RELEASE);
            report.put("sdk_int", Build.VERSION.SDK_INT);
            report.put("device_model", Build.MODEL == null ? "" : Build.MODEL);
            report.put("crash_type", "java");
            report.put("exception_class", throwable.getClass().getName());
            report.put("message", cut(throwable.getMessage(), MAX_MESSAGE));
            report.put("stacktrace", cut(stackText, MAX_STACK));
            report.put("thread_name", threadName == null ? "" : threadName);
            report.put("page", currentPage);
        } catch (Throwable ignored) {
        }
        return report;
    }

    /**
     * 把报告写成本地文本文件，返回路径；落点不可用时返回空串。
     * 与调试日志同目录，用户用文件管理器即可取出。
     */
    public static String saveLocal(JSONObject report) {
        File dir = localDir();
        if (dir == null) return "";
        try {
            if (!dir.exists() && !dir.mkdirs()) return "";
            String name = "crash-"
                    + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.CHINA).format(new Date())
                    + ".txt";
            File file = new File(dir, name);
            writeFile(file, report.toString(2));
            cleanupLocal(dir);
            return file.getAbsolutePath();
        } catch (Throwable t) {
            CrashTrace.log("上报: 本地文件写入失败 " + t);
            return "";
        }
    }

    /** 只保留最近 20 份崩溃记录，避免长期使用把目录堆满 */
    private static void cleanupLocal(File dir) {
        try {
            File[] files = dir.listFiles((d, name) -> name.startsWith("crash-") && name.endsWith(".txt"));
            if (files == null || files.length <= MAX_LOCAL_FILES) return;
            sortByTime(files);
            for (int i = 0; i < files.length - MAX_LOCAL_FILES; i++) {
                //noinspection ResultOfMethodCallIgnored
                files[i].delete();
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 先入队再上传：即使进程在请求途中被杀，记录也已经落在待发队列里，下次启动补发。
     *
     * @return 待发队列里的那个文件；入队失败返回 null
     */
    public static File enqueue(Context context, JSONObject report) {
        return savePending(context, report);
    }

    /**
     * 尝试上传（调用方必须是后台线程）。成功则删掉对应的待发文件。
     *
     * <p>上传前先把待发文件原子改名为 {@code .inflight} 认领（见 {@link #claim(File)}）：
     * 只有认领成功的一方能 POST，其它并发路径（启动补发、崩溃页手动补发、:crash 进程）
     * 会直接跳过，避免同一个事件被提交两次。
     */
    public static boolean tryUpload(Context context, JSONObject report, File pending) {
        if (!CrashReportUtil.isEnabled()) return false;
        File claimed = claim(pending);
        if (pending != null && claimed == null) {
            CrashTrace.log("上报: 文件已被其它路径认领，跳过 " + pending.getName());
            return false;
        }
        if (upload(context, report, UploadKind.CRASH)) {
            CrashTrace.log("上报: 成功");
            //同时打一行 logcat：CrashTrace 只写偏好，连电脑排查时看 logcat 更快
            Logu.e("crash", "上报成功");
            if (claimed != null) {
                //noinspection ResultOfMethodCallIgnored
                claimed.delete();
            }
            if (pending != null) clearFail(pending);   // .fail 是按原文件名旁挂的
            return true;
        }
        releaseClaim(claimed, pending);
        CrashTrace.log("上报: 失败，保留在待发队列");
        Logu.e("crash", "上报失败，已入待发队列");
        return false;
    }

    /** 补发历史失败记录（后台线程调用）。 */
    public static void flushPending(Context context) {
        if (!CrashReportUtil.isEnabled()) return;
        File dir = pendingDir(context);
        if (dir == null) return;
        recoverStaleInflight(dir);
        File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
        if (files == null || files.length == 0) return;
        //P0 优先、P1 其次，同优先级按时间（弱网设备上队列常满，不能先发哨兵）
        sortForUpload(files);
        for (File file : files) {
            if (!CrashReportUtil.isEnabled()) return;
            //先认领再读/传：与 submit 的直传、崩溃页补发、:crash 进程互斥，
            //避免同一个待发文件被两个 POST 各发一次（线上 4 对亚秒级重复即此竞态）。
            File claimed = claim(file);
            if (claimed == null) continue;
            JSONObject report = readJson(claimed);
            if (report == null) {
                //noinspection ResultOfMethodCallIgnored
                claimed.delete();
                clearFail(file);
                continue;
            }
            if (upload(context, report, UploadKind.CRASH)) {
                //noinspection ResultOfMethodCallIgnored
                claimed.delete();
                clearFail(file);
                CrashTrace.log("上报: 补发成功 " + file.getName());
                Logu.e("crash", "补发成功 " + file.getName());
                continue;
            }
            //失败要把认领收回队列；后续计次/放弃仍按原 .json 文件名，
            //否则 .fail 旁挂文件会和待发文件对不上
            releaseClaim(claimed, file);
            if (!CrashReportUtil.isEnabled()) return;
            //旧实现"首条失败就 break"：一旦队首那条被服务端永久拒绝，后面所有记录永远发不出去。
            //现在改为逐条计次，连续失败到 MAX_RETRY 次就丢弃并留痕，保证队列能继续往前走
            int fails = bumpFail(file);
            //4xx 是服务端明确拒绝（字段/表约束不匹配），重试再多次也没用，一次就丢；
            //断网、TLS 握手失败、5xx 才按 MAX_RETRY 计次，给弱网设备留足补发机会
            boolean rejected = lastHttpCode >= 400 && lastHttpCode < 500;
            if (rejected || fails >= MAX_RETRY) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
                clearFail(file);
                CrashTrace.log("上报: 放弃 " + file.getName()
                        + (rejected ? "（服务端拒绝 HTTP " + lastHttpCode + "）"
                        : "（连续失败 " + fails + " 次，HTTP " + lastHttpCode + "）"));
                Logu.e("crash", "放弃一条记录，HTTP " + lastHttpCode);
            } else {
                CrashTrace.log("上报: 补发失败 " + file.getName() + "（第 " + fails + " 次，HTTP " + lastHttpCode + "）");
                Logu.e("crash", "补发失败，第 " + fails + " 次");
            }
        }
    }

    /** 最近一次上传的 HTTP 状态码；-1 表示请求根本没连上（断网 / DNS / 被重置） */
    public static int lastHttpCode() {
        return lastHttpCode;
    }

    /** 待发队列里还有多少条（崩溃页展示与「重新上报」用） */
    public static int pendingCount(Context context) {
        File dir = pendingDir(context);
        if (dir == null) return 0;
        File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
        return files == null ? 0 : files.length;
    }

    /**
     * 组装非 Java 崩溃类的事件（原生崩溃 / ANR / 被系统杀 / 活跃统计）。
     * 字段与 crash_reports 表一一对应，{@code exception_class} 用来放细分原因。
     */
    public static JSONObject buildEvent(Context context, String crashType, String exceptionClass,
                                        String message, String threadName, String page, String detail) {
        JSONObject report = new JSONObject();
        try {
            report.put("install_id", deviceId(context));
            report.put("app_version", BuildConfig.VERSION_NAME);
            report.put("android_version", Build.VERSION.RELEASE == null ? "" : Build.VERSION.RELEASE);
            report.put("sdk_int", Build.VERSION.SDK_INT);
            report.put("device_model", Build.MODEL == null ? "" : Build.MODEL);
            report.put("crash_type", crashType == null ? "" : crashType);
            report.put("exception_class", cut(exceptionClass, MAX_MESSAGE));
            report.put("message", cut(message, MAX_MESSAGE));
            report.put("stacktrace", cut(detail, MAX_STACK));
            report.put("thread_name", threadName == null ? "" : threadName);
            report.put("page", page == null ? "" : page);
        } catch (Throwable ignored) {
        }
        return report;
    }

    /**
     * 通用投递：入队 → 尽力上传（调用方必须是后台线程）。
     * 与 Java 崩溃的区别只是没有崩溃页要弹，所以不需要 join 等 1.5 秒。
     */
    public static boolean submit(Context context, JSONObject report) {
        if (!CrashReportUtil.isEnabled()) return false;
        File pending = enqueue(context, report);
        if (pending == null) {
            //入队失败（目录不可写）仍尽力直传，保持旧行为
            return upload(context, report, UploadKind.CRASH);
        }
        //先认领再传：+2s 的 flushPending 会看到同一个 pending 文件，
        //若这里不先摘走，弱网下两个 POST 会各插一行（线上 4 对亚秒级重复）。
        File claimed = claim(pending);
        if (claimed == null) {
            CrashTrace.log("上报: 文件已被其它路径认领，跳过重复提交 " + pending.getName());
            return true;   // 已有路径在处理，视为已提交，不再重复 POST
        }
        if (upload(context, report, UploadKind.CRASH)) {
            //noinspection ResultOfMethodCallIgnored
            claimed.delete();
            clearFail(pending);
            return true;
        }
        releaseClaim(claimed, pending);
        return false;
    }

    /**
     * 启动最早期（Application.onCreate 之前、ErrorCatch 尚未安装）的崩溃：
     * 那一刻读不到任何配置，只能把原始堆栈落到 files 下，下次冷启动再转成正式上报。
     * 这条路径<b>不受上报开关约束</b>——写本地永远允许，传不传由下一次启动时的开关决定。
     */
    public static void saveEarly(Context context, String stack) {
        try {
            File dir = new File(context.getFilesDir(), "crash_early");
            if (!dir.exists() && !dir.mkdirs()) return;
            File target = new File(dir, System.currentTimeMillis() + ".txt");
            writeFile(target, stack == null ? "" : stack);
        } catch (Throwable ignored) {
        }
    }

    /** 把上次启动的早期崩溃文件转成正式上报（冷启动后台线程调用）。 */
    public static void flushEarly(Context context, boolean authorizedAtStartup) {
        if (com.RobinNotBad.BiliClient.BuildConfig.DASH_REDIRECT_LAB) return;
        File dir = new File(context.getFilesDir(), "crash_early");
        File[] files = dir.listFiles((d, name) -> name.endsWith(".txt"));
        if (files == null || files.length == 0) return;
        sortByTime(files);
        for (File file : files) {
            String stack = readText(file);
            JSONObject report = buildEvent(context, "java-early", "EarlyStartupCrash",
                    "Application.onCreate 之前崩溃（ErrorCatch 尚未安装）", "main", "", stack);
            //本地留档 + （授权时）上报，最后才删源文件：宁可重复也不要丢
            saveLocal(report);
            if (authorizedAtStartup && CrashReportUtil.isEnabled()) submit(context, report);
            //noinspection ResultOfMethodCallIgnored
            file.delete();
            CrashTrace.log("上报: 早期崩溃已转报 " + file.getName());
        }
    }

    // ---------------------------------------------------------------- 内部实现

    /** 活跃统计单独授权，不进入崩溃队列。 */
    static boolean postUsageStats(Context context, JSONObject report) {
        return upload(context, report, UploadKind.USAGE);
    }

    private static boolean upload(Context context, JSONObject report, UploadKind kind) {
        //先反代后直连：反代没连上/5xx 才付出第二次请求的代价；
        //4xx（400/401/403/422…）是服务端明确拒绝（字段/表约束），两条路结果一致，不必再试直连。
        //404 除外：反代 404 是「函数缺失/路径错」（2026-11-14 实测 netlify 函数就挂了，curl 直测 404），
        //不是表约束拒绝——按老逻辑短路会让直连永远不被尝试，所有设备的上报一起全灭
        if (post(context, PROXY_ENDPOINT, report, kind)) return true;
        int proxyCode = lastHttpCode;
        if (proxyCode >= 400 && proxyCode < 500 && proxyCode != 404) return false;
        boolean ok = post(context, DIRECT_ENDPOINT, report, kind);
        if (!ok) {
            CrashTrace.log("上报: 反代与直连均失败（反代 HTTP " + proxyCode + "）");
        }
        return ok;
    }

    /** 包级可见：androidTest 的 TLS 回移验证直接驱动这条生产链路 */
    static boolean post(Context context, String endpoint, JSONObject report) {
        return post(context, endpoint, report, UploadKind.CRASH);
    }

    private static boolean post(Context context, String endpoint, JSONObject report, UploadKind kind) {
        if (!kind.isAllowed()) return false;
        Call call = null;
        try {
            lastHttpCode = -1;
            Request request = new Request.Builder()
                    .url(endpoint)
                    .tag(UploadKind.class, kind)
                    .addHeader("apikey", API_KEY)
                    .addHeader("Authorization", "Bearer " + API_KEY)
                    .addHeader("Prefer", "return=minimal")
                    .post(RequestBody.create(JSON_TYPE, report.toString()))
                    .build();
            OkHttpClient http = client(context);
            synchronized (activeCalls) {
                if (!kind.isAllowed()) return false;
                call = http.newCall(request);
                activeCalls.put(call, kind);
            }
            try (Response response = call.execute()) {
                lastHttpCode = response.code();
                if (!response.isSuccessful()) {
                    //以前只知道"失败"，分不清断网和有响应被拒：4xx 是服务端拒绝（字段/表约束），
                    //重试再多次也没用；5xx/超时才是网络问题。状态码必须留痕
                    CrashTrace.log("上报: HTTP " + response.code() + " " + cut(response.message(), 60));
                    Logu.e("crash", "上报失败 HTTP " + response.code());
                }
                return response.isSuccessful();
            }
        } catch (Throwable t) {
            if (!kind.isAllowed()) return false;
            //必须带 message：之前只记异常类名，出现 SSLHandshakeException 时
            //完全看不出是证书过期、SNI 被拦还是协议不支持，等于没法定位
            String detail = t.getMessage() == null ? "" : t.getMessage();
            CrashTrace.log("上报: 请求异常 " + t.getClass().getSimpleName()
                    + (detail.isEmpty() ? "" : "：" + cut(detail, 200)));
            Logu.e("crash", "上报异常 " + t.getClass().getSimpleName() + " " + cut(detail, 120));
            return false;
        } finally {
            if (call != null) {
                synchronized (activeCalls) {
                    activeCalls.remove(call);
                }
            }
        }
    }

    /** 失败计数的旁挂文件：与待发 json 同目录、同名加 .fail 后缀（不会被 .json 过滤器扫到） */
    private static File failFile(File pending) {
        return new File(pending.getParentFile(), pending.getName() + ".fail");
    }

    private static int bumpFail(File pending) {
        int fails = 1;
        try {
            File f = failFile(pending);
            if (f.exists()) {
                String text = readText(f);
                int stored = 0;
                try {
                    stored = text == null ? 0 : Integer.parseInt(text.trim());
                } catch (NumberFormatException ignored) {
                }
                fails = stored + 1;
            }
            writeFile(f, String.valueOf(fails));
        } catch (Throwable ignored) {
        }
        return fails;
    }

    private static void clearFail(File pending) {
        try {
            File f = failFile(pending);
            if (f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    private static synchronized OkHttpClient client(Context context) {
        if (client == null) {
            OkHttpClient.Builder builder = new OkHttpClient.Builder()
                    .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    //失败就是失败，不在崩溃路径上自动重试
                    .retryOnConnectionFailure(false)
                    .addNetworkInterceptor(chain -> {
                        UploadKind kind = chain.request().tag(UploadKind.class);
                        if (kind == null || !kind.isAllowed()) {
                            throw new java.io.IOException("Diagnostics upload not authorized");
                        }
                        return chain.proceed(chain.request());
                    });
            //老设备 TLS 回移（Conscrypt + 补根，仅 API≤22 生效）：兼容工厂只解决「启用 TLS1.2」，
            //但米兔手表类 ROM 的系统 OpenSSL 拿不出任何 TLS1.2+AEAD 套件，
            //两端点照样秒拒（sslv3 alert handshake failure，实测连续失败 20 次丢现场）。
            //依据与证据见 docs/decisions-tls-backport.md
            try {
                NetWorkUtil.applyCrashUploadTls(
                        context == null ? null : context.getApplicationContext(), builder);
            } catch (Throwable t) {
                Logu.e("crash", "TLS 回移初始化失败（按系统默认继续）: " + t);
            }
            client = builder.build();
        }
        return client;
    }

    /** 与调试日志同目录：Download/ReBiliDiag → Android/media/<包名> → Android/data/<包名>/files */
    private static File localDir() {
        try {
            String diag = ProgressDiag.path();
            if (diag == null || diag.isEmpty()) return null;
            //ProgressDiag.path() 返回的是文件路径，不是目录
            return new File(diag).getParentFile();
        } catch (Throwable t) {
            return null;
        }
    }

    private static File pendingDir(Context context) {
        try {
            // 不补发旧版默认开启时排队的记录。
            File dir = new File(context.getFilesDir(), "crash_pending_opt_in");
            if (!dir.exists() && !dir.mkdirs()) return null;
            return dir;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 上传认领：把 {@code *.json} 原子改名为 {@code *.json.inflight}。
     *
     * <p>同一待发文件可能被四条路径同时处理：启动直传（submit）、启动补发（flushPending）、
     * 崩溃页手动补发、{@code :crash} 进程补发。rename 在同一目录内原子，只有认领成功的一方能
     * POST，其它路径直接跳过——这是线上 4 对亚秒级重复上报（同 install、同退出时间）的修复点。
     *
     * @return 认领到的 .inflight 文件；null 表示不存在或已被别的路径认领
     */
    private static File claim(File pending) {
        if (pending == null || !pending.isFile()) return null;
        File claimed = new File(pending.getParentFile(), pending.getName() + INFLIGHT_SUFFIX);
        try {
            if (claimed.exists()) return null;
            return pending.renameTo(claimed) ? claimed : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 上传失败/放弃时把认领文件放回队列；claimed 为 null 或已删除时无事发生。 */
    private static void releaseClaim(File claimed, File pending) {
        if (claimed == null || pending == null || !claimed.exists()) return;
        try {
            if (!pending.exists()) claimed.renameTo(pending);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 回收“认领后进程被杀”留下的 .inflight 文件。
     *
     * <p>上传超时是 8s，超过 10 分钟仍停留在 .inflight 只能是进程中途死亡；
     * 放回 .json 让下次启动继续补发，避免记录永久卡死。
     */
    private static void recoverStaleInflight(File dir) {
        File[] files = dir.listFiles((d, name) -> name.endsWith(".json" + INFLIGHT_SUFFIX));
        if (files == null) return;
        long now = System.currentTimeMillis();
        for (File file : files) {
            if (now - file.lastModified() < INFLIGHT_STALE_MS) continue;
            File back = new File(dir, file.getName().substring(0,
                    file.getName().length() - INFLIGHT_SUFFIX.length()));
            try {
                if (!back.exists()) file.renameTo(back);
            } catch (Throwable ignored) {
            }
        }
    }

    private static File savePending(Context context, JSONObject report) {
        File dir = pendingDir(context);
        if (dir == null) return null;
        try {
            File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
            if (files != null && files.length >= MAX_PENDING) {
                evictOne(files);
            }
            //文件名带优先级前缀：flush 时先发 p0，队列满时先淘汰 p1
            File target = new File(dir, priorityOf(report) + "_" + System.currentTimeMillis() + ".json");
            writeFile(target, report.toString());
            return target;
        } catch (Throwable t) {
            CrashTrace.log("上报: 入队失败 " + t.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * 队列优先级：播放哨兵是"可疑但证据弱"的记录（分不清 native 崩溃/系统回收），
     * 队列满时先丢它；其余崩溃一律当 P0。
     */
    private static String priorityOf(JSONObject report) {
        String cls = report == null ? "" : report.optString("exception_class", "");
        return CrashFilter.SENTINEL_CLASS.equals(cls) ? "p1" : "p0";
    }

    /** 队列满时淘汰一条：优先 p1 里最旧的，没有 p1 才丢最旧的 p0 */
    private static void evictOne(File[] files) {
        File victim = null;
        for (File file : files) {
            if (!file.getName().startsWith("p1_")) continue;
            if (victim == null || file.lastModified() < victim.lastModified()) victim = file;
        }
        if (victim == null) {
            for (File file : files) {
                if (victim == null || file.lastModified() < victim.lastModified()) victim = file;
            }
        }
        if (victim == null) return;
        //noinspection ResultOfMethodCallIgnored
        victim.delete();
        clearFail(victim);
    }

    /** 上传顺序：P0 优先，其次 P1，同优先级内按时间升序（老版本留下的无前缀文件按 P0 处理） */
    private static void sortForUpload(File[] files) {
        Arrays.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                int pa = a.getName().startsWith("p1_") ? 1 : 0;
                int pb = b.getName().startsWith("p1_") ? 1 : 0;
                if (pa != pb) return pa - pb;
                return Long.compare(a.lastModified(), b.lastModified());
            }
        });
    }

    /**
     * 按修改时间升序。
     * 不用 {@code Comparator.comparingLong}：它是 API 24 才有的库 API，
     * 本项目 minSdk 19 且未开启 core library desugaring，低版本设备上会 NoSuchMethodError。
     */
    private static void sortByTime(File[] files) {
        Arrays.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(a.lastModified(), b.lastModified());
            }
        });
    }

    private static JSONObject readJson(File file) {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) builder.append(line);
            return new JSONObject(builder.toString());
        } catch (Throwable t) {
            return null;
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 读纯文本（早期崩溃堆栈、失败计数旁挂文件用）。失败返回 null。 */
    private static String readText(File file) {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) builder.append(line).append('\n');
            return builder.toString();
        } catch (Throwable t) {
            return null;
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void writeFile(File file, String content) throws Exception {
        FileOutputStream stream = new FileOutputStream(file);
        Writer writer = new OutputStreamWriter(stream, StandardCharsets.UTF_8);
        try {
            writer.write(content);
            writer.flush();
        } finally {
            writer.close();
        }
    }

    private static String cut(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max);
    }

    /** 首次调用生成并保存安装标识，之后稳定复用。 */
    private static String deviceId(Context context) {
        String cached = SharedPreferencesUtil.getString(KEY_DEVICE_ID, null);
        if (cached != null && !cached.isEmpty()) return cached;
        String generated = java.util.UUID.randomUUID().toString().replace("-", "");
        SharedPreferencesUtil.putString(KEY_DEVICE_ID, generated);
        return generated;
    }
}
