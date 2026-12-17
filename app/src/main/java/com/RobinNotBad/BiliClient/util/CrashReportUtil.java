package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.RobinNotBad.BiliClient.R;

/**
 * 崩溃上报的「开关 + 说明」入口。
 *
 * <p>上报默认关闭。旧版本的开启状态可能由应用自动写入，不能当作用户授权。
 * 新授权仅由本机首次询问或偏好设置中的明确操作写入。
 *
 * <p>真正的捕获在 {@link com.RobinNotBad.BiliClient.ErrorCatch}，组装与发送在 {@link CrashUploader}。
 */
public final class CrashReportUtil {

    /**
     * 「实验室」里的主动崩溃开关：一次性触发器，置 true 后立刻复位并抛一次真实未捕获异常。
     */
    public static final String KEY_DEBUG_CRASH = "debug_crash_test";

    static final String KEY_NOTICE_SHOWN = "crash_report_opt_in_asked";

    /**
     * 偏好监听器必须保持强引用：SharedPreferences 只持弱引用，局部变量注册完就会被回收。
     */
    private static SharedPreferences.OnSharedPreferenceChangeListener listener;

    /** 说明弹窗的宿主 Activity 弱引用：页面在弹出前被销毁时「已弹」标志会永久卡住。 */
    private static java.lang.ref.WeakReference<Activity> hostRef;

    private CrashReportUtil() {
    }

    /** 未明确开启、偏好未初始化，或值损坏时均不发送。 */
    public static boolean isEnabled() {
        return !com.RobinNotBad.BiliClient.BuildConfig.DASH_REDIRECT_LAB
                && hasExplicitOptIn(SharedPreferencesUtil.CRASH_REPORT_ENABLE);
    }

    static boolean isUsageStatsEnabled() {
        return !com.RobinNotBad.BiliClient.BuildConfig.DASH_REDIRECT_LAB
                && hasExplicitOptIn(SharedPreferencesUtil.USAGE_STATS_ENABLE);
    }

    private static boolean hasExplicitOptIn(String key) {
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        if (prefs == null) return false;
        try {
            return prefs.getBoolean(key, false);
        } catch (ClassCastException malformed) {
            return false;
        }
    }

    /** 授权只能来自本机操作，不能由设置备份带入其他安装。 */
    static boolean isDeviceConsentKey(String key) {
        return SharedPreferencesUtil.CRASH_REPORT_ENABLE.equals(key)
                || SharedPreferencesUtil.USAGE_STATS_ENABLE.equals(key)
                || KEY_NOTICE_SHOWN.equals(key);
    }

    /** 设置页开关：捕获与发送都实时读取同一个偏好。 */
    public static void setEnabled(Context context, boolean enabled) {
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.CRASH_REPORT_ENABLE, enabled);
        if (!enabled) CrashUploader.cancelUploads();
    }

    /**
     * 监听测试开关，以及设置页/设置导入关闭上报。
     */
    public static void registerPreferenceListener(Context context) {
        SharedPreferences preferences = SharedPreferencesUtil.getSharedPreferences();
        if (listener != null || preferences == null) return;
        listener = (sharedPreferences, key) -> {
            if ((key == null || SharedPreferencesUtil.CRASH_REPORT_ENABLE.equals(key)) && !isEnabled()) {
                CrashUploader.cancelUploads();
            }
            if ((key == null || SharedPreferencesUtil.USAGE_STATS_ENABLE.equals(key)) && !isUsageStatsEnabled()) {
                CrashUploader.cancelUsageStats();
            }
            if (KEY_DEBUG_CRASH.equals(key) && sharedPreferences.getBoolean(key, false)) {
                triggerTestCrash();
            }
        };
        preferences.registerOnSharedPreferenceChangeListener(listener);
    }

    /**
     * 首次安装或升级后询问是否授权。过去已经关闭过的用户不重复打扰。
     *
     * <p>挂在 {@code BaseActivity} 上：引导页只有新用户经过，老用户升级后走不到。
     * 宿主 Activity 在弹出前被销毁时，用弱引用判重，避免"标志位卡死"。
     */
    public static void askNoticeIfNeeded(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (SharedPreferencesUtil.getBoolean(KEY_NOTICE_SHOWN, false)) return;

        Activity host = hostRef == null ? null : hostRef.get();
        if (host != null && !host.isFinishing() && !host.isDestroyed()) return;

        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        if (prefs == null || prefs.contains(SharedPreferencesUtil.CRASH_REPORT_ENABLE)) return;
        boolean legacyOptOut = prefs.contains(SharedPreferencesUtil.LEGACY_CRASH_REPORT_ENABLE)
                ? !SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.LEGACY_CRASH_REPORT_ENABLE, false)
                : SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.CRASH_REPORT_ASKED, false);
        if (legacyOptOut) return;

        hostRef = new java.lang.ref.WeakReference<>(activity);
        try {
            //用自适应弹窗而非系统 AlertDialog：系统弹窗正文全是 wrap_content、没有高度上限，
            //应用内把「界面大小」调大后说明文案会顶出屏幕，按钮点不到
            AdaptiveDialog.Builder builder = new AdaptiveDialog.Builder(activity)
                    .setTitle(R.string.crash_notice_title)
                    .setMessage(activity.getString(R.string.crash_notice_message))
                    .setCancelable(false)
                    .setPositiveButton(R.string.crash_notice_enable, (dialog, which) -> decide(true))
                    .setNegativeButton(R.string.crash_notice_disable, (dialog, which) -> decide(false));
            builder.setOnDismissListener(dialog -> hostRef = null).show();
        } catch (Throwable t) {
            hostRef = null;
            CrashTrace.log("说明弹窗失败 " + t);
        }
    }

    private static void decide(boolean enabled) {
        SharedPreferences prefs = SharedPreferencesUtil.getSharedPreferences();
        if (prefs == null) return;
        prefs.edit().putBoolean(SharedPreferencesUtil.CRASH_REPORT_ENABLE, enabled)
                .putBoolean(KEY_NOTICE_SHOWN, true).apply();
    }

    /**
     * 「实验室 → 主动触发崩溃」：制造一次真实的未捕获异常，走与线上崩溃完全相同的链路。
     * 开关在触发瞬间复位，避免重启后再次崩溃形成循环；延迟 800ms 让开关先回位。
     */
    public static void triggerTestCrash() {
        SharedPreferencesUtil.putBoolean(KEY_DEBUG_CRASH, false);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            throw new RuntimeException("调试开关：用户主动触发的测试崩溃");
        }, 800);
    }
}
