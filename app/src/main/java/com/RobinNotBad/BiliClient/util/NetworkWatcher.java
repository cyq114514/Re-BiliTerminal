package com.RobinNotBad.BiliClient.util;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;

import com.RobinNotBad.BiliClient.event.NetworkRestoredEvent;

import org.greenrobot.eventbus.EventBus;

/**
 * 断网恢复提示：网络从「不可用」回到「可用」时弹一条提示。
 *
 * <p>用 {@code CONNECTIVITY_ACTION} 广播而不是 NetworkCallback：minSdk 19，回调式 API 要 21+，
 * 而且这只是一条提示，广播的实时性完全够用。只在真实发生「断开 → 恢复」时提示，
 * 冷启动时状态从「未知」变成「已连接」不算恢复，避免每次开应用都弹一次。
 *
 * <p>注册在 Application（见 {@code BiliTerminal}），全应用生效，页面切换不影响。
 */
public final class NetworkWatcher extends BroadcastReceiver {

    private static NetworkWatcher instance;
    /** 上一次的可用状态；null 表示还没收到过广播（冷启动状态） */
    private static Boolean lastAvailable;
    /** 本次失联期间是否已经提示过，避免同一次恢复弹多条 */
    private static boolean notifiedForThisOutage;

    private NetworkWatcher() {
    }

    public static void install(Context context) {
        if (context == null || instance != null) return;
        instance = new NetworkWatcher();
        try {
            IntentFilter filter = new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION);
            context.getApplicationContext().registerReceiver(instance, filter);
        } catch (Throwable t) {
            Logu.w("network", "断网提示注册失败：" + t);
            instance = null;
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            NetworkInfo info = cm.getActiveNetworkInfo();
            boolean available = info != null && info.isConnected();
            Boolean previous = lastAvailable;
            lastAvailable = available;

            if (!available) {
                //断开：这次失联还没提示过，等恢复时再提示一次
                notifiedForThisOutage = false;
                return;
            }
            if (previous == null) return;          //冷启动首次广播：不提示
            if (previous) return;                  //一直是通的：不提示
            if (notifiedForThisOutage) return;
            notifiedForThisOutage = true;
            //设置项可关：默认开。关掉后既不提示也不刷新页面
            if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_NETWORK_RESTORE_TOAST, true)) return;
            MsgUtil.showMsg("网络已恢复连接");
            //通知当前页面刷新（sticky：页面即使此刻未注册，onResume 也能补消费）
            EventBus.getDefault().postSticky(new NetworkRestoredEvent());
        } catch (Throwable t) {
            Logu.w("network", "断网提示处理失败：" + t);
        }
    }
}
