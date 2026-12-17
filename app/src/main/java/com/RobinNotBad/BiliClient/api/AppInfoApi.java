package com.RobinNotBad.BiliClient.api;

import android.content.Context;
import android.os.Build;
import android.text.TextUtils;
import android.util.Log;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;

public class AppInfoApi {
    /**
     * 启动弹窗：免责声明 + 深夜提醒。
     *
     * <p>纯本地判断、不发网络请求，但**必须在首屏 Activity resumed 之后、在主线程调用**——
     * 它内部是 {@code startActivity(DialogActivity)}，早于首屏启动会和首屏的 startActivity 竞争，
     * 弹窗会被压在首屏下面，用户要再点一次菜单才看到（实测反馈）。
     * 调度见 {@code BiliTerminal.runAfterFirstPageResumed}。
     */
    public static void showStartupDialogs(Context context) {
        // 讲真这免责声明没啥卵用，写这个也就是半开玩笑的，难道免责声明能挡住律师函吗
        if (!SharedPreferencesUtil.getBoolean("disclaimer_shown", false)) {
            //审查反馈：标记在 showDialog 调用处同步写入，与上游语义一致。
            //此前改为 DialogActivity.onStart 才写，导致弹窗占位期间若宿主被回收/测试直接
            //launch 目标页，标记未落地、免责声明反复弹出压住目标页（圆屏冒烟 menuPage/
            //listEdges 等失败）。同步写入保证任何情况下只弹一次，不遮挡后续页面。
            MsgUtil.showDialog("免责声明", "使用前请先阅读：\n" + context.getString(R.string.about_to_uncle), 3);
            SharedPreferencesUtil.putBoolean("disclaimer_shown", true);
        }

        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NIGHT_REMINDER_ENABLE, true)) {
            Calendar calendar = Calendar.getInstance();
            int hour = calendar.get(Calendar.HOUR_OF_DAY);
            if (hour == 23 || hour <= 3) {
                MsgUtil.showDialog("温馨提醒", "夜深了，要注意休息呐~", 3);
            }
        }
    }

    /** 兼容旧调用：弹窗 + 版本检查（后台线程）。新代码请分别调用两个方法，避免弹窗抢在首屏前面。 */
    public static void check(Context context) {
        showStartupDialogs(context);
        checkVersion(context);
    }

    /** 版本/更新包检查（含网络请求，必须在后台线程调用）。 */
    public static void checkVersion(Context context) {
        try {
            int version = BiliTerminal.getVersion();
            int curr = ConfInfoApi.getDateCurr();
            int last_ver = SharedPreferencesUtil.getInt("app_version_last", 0);
            if (last_ver < version) {
                String update_apk = SharedPreferencesUtil.getString("terminal_update_pkg", "");
                if (!TextUtils.isEmpty(update_apk)) {
                    File file = new File(update_apk);
                    if (file.exists()) {
                        if (file.delete()) {
                            SharedPreferencesUtil.putString("terminal_update_pkg", "");
                            MsgUtil.showMsg("更新包已删除");
                        } else MsgUtil.showMsg("更新包删除失败");
                    } else SharedPreferencesUtil.putString("terminal_update_pkg", "");
                }
                SharedPreferencesUtil.putInt("app_version_last", version);
            }


        } catch (Exception e) {
            Log.e("debug-terminal", e.toString());
            MsgUtil.err("终端接口出现问题（不影响软件内容）", e);
        }
    }

    public static final ArrayList<String> customHeaders = new ArrayList<>() {{
        add("User-Agent");
        add(NetWorkUtil.USER_AGENT_WEB);    //防止携带b站cookies导致可能存在的开发者盗号问题（
        add("App-Info");
        try {
            add(new JSONObject()
                    .put("versionName", BuildConfig.VERSION_NAME)
                    .put("versionCode", BuildConfig.VERSION_CODE)
                    .put("isBeta", BuildConfig.BETA)
                    .put("applicationId", BuildConfig.APPLICATION_ID)
                    .put("buildType", BuildConfig.BUILD_TYPE)
                    .put("debugEnabled", BuildConfig.DEBUG)
                    .toString());
        } catch (JSONException e) {
            MsgUtil.showMsg("版本信息json生成出错\n无影响，正常情况下你应该不会遇到");
        }
        add("Device-Info");
        try {
            add(new JSONObject()
                    .put("sdk", Build.VERSION.SDK_INT)
                    .put("release", Build.VERSION.RELEASE)
                    .put("product", Build.PRODUCT)
                    .put("brand", Build.BRAND)
                    .put("device", Build.DEVICE)
                    .put("type", Build.TYPE)
                    .put("id", Build.ID)
                    .toString());
        } catch (JSONException e) {
            MsgUtil.showMsg("设备信息json生成出错\n无影响，正常情况下你应该不会遇到");
        }
    }};
}
