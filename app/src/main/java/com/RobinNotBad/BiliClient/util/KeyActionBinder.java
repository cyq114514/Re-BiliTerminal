package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.Intent;
import android.view.KeyEvent;

import com.RobinNotBad.BiliClient.activity.CalculatorActivity;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.activity.search.SearchActivity;
import com.RobinNotBad.BiliClient.activity.user.favorite.FavoriteFolderListActivity;
import com.RobinNotBad.BiliClient.activity.user.HistoryActivity;
import com.RobinNotBad.BiliClient.activity.user.MySpaceActivity;
import com.RobinNotBad.BiliClient.activity.user.WatchLaterActivity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 联动按键（1.4.5）：把实体按键映射成应用内动作，并在软件处于前台时拦截按键原本的作用。
 *
 * <p>为什么放在基类而不是各页面：手表/词典笔的按键事件先到 Activity，只有 {@code dispatchKeyEvent}
 * 能看到；各页面自己处理会漏得七零八落。{@code BaseActivity} 在分发前问一次本类，命中就消费掉。
 *
 * <p>存储格式是 {@code 键码:动作;键码:动作} 的字符串，不新增 SP 类型（老版本读到空串自然关闭）。
 * 拦截只发生在应用前台——退出应用后这些键恢复系统原义（音量键照常调音量）。
 */
public final class KeyActionBinder {

    /** 动作键（存进 SP 的稳定标识） */
    public static final String ACTION_BACK = "back";
    public static final String ACTION_MENU = "menu";
    public static final String ACTION_EXIT = "exit";
    public static final String ACTION_DISGUISE = "disguise";
    public static final String ACTION_SEARCH = "search";
    public static final String ACTION_MINE = "mine";
    public static final String ACTION_FAVORITE = "favorite";
    public static final String ACTION_HISTORY = "history";
    public static final String ACTION_WATCHING = "watching";
    /** 返回顶部：把当前页面的列表滚回顶部（通用实现，无需各页面改造） */
    public static final String ACTION_TOP = "top";
    /** 刷新：触发当前页面的下拉刷新（通用实现，无需各页面改造） */
    public static final String ACTION_REFRESH = "refresh";
    /** 播放/暂停：视频播放页控制视频，其余页面控制后台音乐播放器 */
    public static final String ACTION_PLAY_PAUSE = "play_pause";
    /** 下一集/下一曲：视频播放页切下一 P，其余页面切下一曲 */
    public static final String ACTION_NEXT_TRACK = "next_track";
    /** 上一集/上一曲：视频播放页切上一 P，其余页面切上一曲 */
    public static final String ACTION_PREV_TRACK = "prev_track";
    /** 音量+：无极模式=应用内细粒度调节媒体音量；系统模式=还原音量键原生行为 */
    public static final String ACTION_VOLUME_UP = "volume_up";
    /** 音量-：无极模式=应用内细粒度调节媒体音量；系统模式=还原音量键原生行为 */
    public static final String ACTION_VOLUME_DOWN = "volume_down";
    /** 快捷入口：呼出 qookie 右缘弧形快捷面板 */
    public static final String ACTION_QUICK_PANEL = "quick_panel";

    private static final String[] ACTION_KEYS = {
            ACTION_BACK, ACTION_MENU, ACTION_EXIT, ACTION_DISGUISE,
            ACTION_SEARCH, ACTION_MINE, ACTION_FAVORITE, ACTION_HISTORY, ACTION_WATCHING,
            ACTION_TOP, ACTION_REFRESH, ACTION_PLAY_PAUSE, ACTION_NEXT_TRACK, ACTION_PREV_TRACK,
            ACTION_VOLUME_UP, ACTION_VOLUME_DOWN, ACTION_QUICK_PANEL
    };

    private static final String[] ACTION_LABELS = {
            "返回上一级", "打开主菜单", "退出软件", "进入伪装模式",
            "搜索", "我的", "收藏夹", "历史记录", "稍后再看",
            "返回顶部", "刷新", "播放/暂停", "下一集/下一曲", "上一集/上一曲",
            "音量+", "音量-", "快捷入口"
    };

    private KeyActionBinder() {
    }

    public static String[] actionLabels() {
        return ACTION_LABELS.clone();
    }

    public static String actionKey(int index) {
        if (index < 0 || index >= ACTION_KEYS.length) return ACTION_BACK;
        return ACTION_KEYS[index];
    }

    /**
     * 按键事件总入口：返回 true 表示已消费，调用方不要再走默认分发。
     * 只在「开关打开」且「该键确有映射」时消费；ACTION_UP 也一并吃掉，避免抬起时触发系统默认行为。
     *
     * <p>长按必须只触发一次：系统对按住的实体键会持续派发 {@code ACTION_DOWN + repeatCount>0}，
     * 若照单执行，把键映射成「返回 / 开菜单 / 退出」时会连续返回多层、连开多个菜单页。
     * 这里把 repeat 事件消费掉但不执行动作，相当于「只认按下第一下」。
     */
    public static boolean handle(Activity activity, int keyCode, KeyEvent event) {
        if (activity == null || event == null) return false;
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_KEY_BINDING_ENABLE, false)) return false;
        String action = actionFor(keyCode);
        if (action == null) return false;
        //「系统」音量模式只放行真正的音量键：音量键绑成音量动作要还原系统行为，
        //但耳机键/菜单键等其它实体键绑成音量动作仍应由本类执行，否则这些键全部失效。
        if (shouldDeferVolumeKeyToSystem(keyCode, action, volumeModeIsSystem())) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        //长按的重复事件：只消费、不执行，避免连续触发动作
        if (event.getRepeatCount() > 0) return true;
        perform(activity, action);
        return true;
    }

    public static void bind(int keyCode, String action) {
        Map<Integer, String> map = read();
        map.put(keyCode, action);
        write(map);
    }

    public static void clearAll() {
        SharedPreferencesUtil.putString(SharedPreferencesUtil.REFIX_KEY_BINDING_MAP, "");
    }

    /** 设置页展示用：「音量+ → 返回上一级」这种一行一个 */
    public static String describeBindings() {
        Map<Integer, String> map = read();
        if (map.isEmpty()) return "未绑定";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Integer, String> entry : map.entrySet()) {
            if (sb.length() > 0) sb.append("；");
            sb.append(describeKey(entry.getKey())).append(" → ").append(labelOf(entry.getValue()));
        }
        return sb.toString();
    }

    public static String describeKey(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_VOLUME_UP:
                return "音量+";
            case KeyEvent.KEYCODE_VOLUME_DOWN:
                return "音量-";
            case KeyEvent.KEYCODE_HEADSETHOOK:
                return "耳机键";
            case KeyEvent.KEYCODE_MENU:
                return "菜单键";
            case KeyEvent.KEYCODE_BACK:
                return "返回键";
            case KeyEvent.KEYCODE_CAMERA:
                return "相机键";
            case KeyEvent.KEYCODE_F1:
            case KeyEvent.KEYCODE_F2:
            case KeyEvent.KEYCODE_F3:
            case KeyEvent.KEYCODE_F4:
                return "F" + (keyCode - KeyEvent.KEYCODE_F1 + 1);
            default:
                return "键码 " + keyCode;
        }
    }

    /** 让用户按一次实体键来绑定：弹窗自己接 dispatchKeyEvent，按返回/取消退出 */
    public static void pickKey(Activity activity, KeyPicked callback) {
        if (activity == null || callback == null) return;
        final android.app.Dialog dialog = new AdaptiveDialog.Builder(activity)
                .setTitle("绑定按键")
                .setMessage("请按下要绑定的实体按键（音量键、耳机键等）。\n按返回键取消。")
                .setNegativeButton("取消", null)
                .create();
        final boolean[] picked = {false};
        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                dialog.dismiss();
                return true;
            }
            if (picked[0]) return true;
            picked[0] = true;
            dialog.dismiss();
            callback.onKey(keyCode);
            return true;
        });
        dialog.show();
    }

    // ------------------------------------------------------------------ 内部

    private static String actionFor(int keyCode) {
        return read().get(keyCode);
    }

    private static Map<Integer, String> read() {
        Map<Integer, String> result = new LinkedHashMap<>();
        String raw = SharedPreferencesUtil.getString(SharedPreferencesUtil.REFIX_KEY_BINDING_MAP, "");
        if (raw == null || raw.isEmpty()) return result;
        for (String item : raw.split(";")) {
            int split = item.indexOf(':');
            if (split <= 0) continue;
            try {
                result.put(Integer.parseInt(item.substring(0, split)), item.substring(split + 1));
            } catch (NumberFormatException ignored) {
                //脏数据直接跳过：键码解析不了说明这条映射已失效
            }
        }
        return result;
    }

    private static void write(Map<Integer, String> map) {
        StringBuilder sb = new StringBuilder();
        List<Map.Entry<Integer, String>> entries = new ArrayList<>(map.entrySet());
        for (Map.Entry<Integer, String> entry : entries) {
            if (sb.length() > 0) sb.append(';');
            sb.append(entry.getKey()).append(':').append(entry.getValue());
        }
        SharedPreferencesUtil.putString(SharedPreferencesUtil.REFIX_KEY_BINDING_MAP, sb.toString());
    }

    private static String labelOf(String action) {
        for (int i = 0; i < ACTION_KEYS.length; i++) {
            if (ACTION_KEYS[i].equals(action)) return ACTION_LABELS[i];
        }
        return action;
    }

    private static void perform(final Activity activity, String action) {
        switch (action) {
            case ACTION_BACK:
                activity.onBackPressed();
                return;
            case ACTION_EXIT:
                //直接关闭软件：先同步清空恢复栈，再结束整个任务栈，最后杀进程。
                //此前只 finishAffinity + killProcess，ResumePageUtil 的冷启动恢复链没清——
                //下次冷启动 Splash 会把退出前的页面链重建出来，表现为"退出后又回到上次页面"。
                //与菜单里的 doExit() 保持同一套干净退出流程。
                //静音起播的系统音量也要在这里先还原：杀进程不保证走播放页 onDestroy
                try {
                    com.RobinNotBad.BiliClient.util.MediaVolumeRestorer.restoreIfPending(activity);
                } catch (Throwable ignored) {
                }
                com.RobinNotBad.BiliClient.util.ResumePageUtil.clear();
                try {
                    activity.finishAffinity();
                } catch (Throwable ignored) {
                }
                activity.getWindow().getDecorView().postDelayed(() ->
                        android.os.Process.killProcess(android.os.Process.myPid()), 150);
                return;
            case ACTION_DISGUISE:
                activity.startActivity(new Intent(activity, CalculatorActivity.class));
                activity.overridePendingTransition(0, 0);
                return;
            case ACTION_MENU:
                start(activity, MenuActivity.class, null);
                return;
            case ACTION_SEARCH:
                start(activity, SearchActivity.class, null);
                return;
            case ACTION_MINE:
                start(activity, MySpaceActivity.class, null);
                return;
            case ACTION_FAVORITE:
                start(activity, FavoriteFolderListActivity.class, null);
                return;
            case ACTION_HISTORY:
                start(activity, HistoryActivity.class, null);
                return;
            case ACTION_WATCHING:
                start(activity, WatchLaterActivity.class, null);
                return;
            case ACTION_TOP:
                scrollCurrentListToTop(activity);
                return;
            case ACTION_REFRESH:
                triggerCurrentRefresh(activity);
                return;
            case ACTION_PLAY_PAUSE:
                mediaPlayPause(activity);
                return;
            case ACTION_NEXT_TRACK:
                mediaNext(activity);
                return;
            case ACTION_PREV_TRACK:
                mediaPrevious(activity);
                return;
            case ACTION_VOLUME_UP:
                adjustVolume(activity, true);
                return;
            case ACTION_VOLUME_DOWN:
                adjustVolume(activity, false);
                return;
            case ACTION_QUICK_PANEL:
                //非 BaseActivity（如播放页/伪装计算器）没有这套面板，静默忽略即可。
                if (activity instanceof com.RobinNotBad.BiliClient.activity.base.BaseActivity) {
                    ((com.RobinNotBad.BiliClient.activity.base.BaseActivity) activity)
                            .showQuickPanelFromKeyBinding();
                }
                return;
            default:
        }
    }

    /** 该动作是否为音量动作（纯逻辑，供单测钉住）。 */
    public static boolean volumeAction(String action) {
        return ACTION_VOLUME_UP.equals(action) || ACTION_VOLUME_DOWN.equals(action);
    }

    /**
     * 系统音量模式下是否把事件透传给系统（纯逻辑，供单测钉住）。
     * 只有「音量键 + 音量动作」才透传；普通实体键绑成音量动作必须照常执行。
     */
    public static boolean shouldDeferVolumeKeyToSystem(int keyCode, String action, boolean systemVolumeMode) {
        if (!systemVolumeMode || !volumeAction(action)) return false;
        return keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP
                || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN;
    }

    /** 该动作是否为「快捷入口」（纯逻辑，供单测钉住）。 */
    public static boolean quickPanelAction(String action) {
        return ACTION_QUICK_PANEL.equals(action);
    }

    /** 音量模式是否「系统」：false=无极(默认)，true=系统原生。 */
    public static boolean volumeModeIsSystem() {
        return SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.REFIX_KEY_BINDING_VOLUME_SYSTEM, false);
    }

    /**
     * 无极音量：应用内以细粒度步进调节媒体音量（一次 1 格、带 FLAG_VOLUME_FADE 平滑），
     * 让「无极」比系统原生按键更细腻。系统模式不会走到这里（{@link #handle} 已透传）。
     */
    private static void adjustVolume(Activity activity, boolean up) {
        try {
            android.media.AudioManager am = (android.media.AudioManager)
                    activity.getSystemService(android.content.Context.AUDIO_SERVICE);
            if (am == null) return;
            int direction = up ? android.media.AudioManager.ADJUST_RAISE
                    : android.media.AudioManager.ADJUST_LOWER;
            //ADJUST_RAISE/LOWER 一次一格，配合 SHOW_UI 给出系统音量条反馈；无极的细腻来自逐格而非跨档跳变
            am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, direction,
                    android.media.AudioManager.FLAG_SHOW_UI);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ 媒体播放控制
    // 用户诉求：耳机/实体键能控制视频播放器与音乐播放器。
    // 判定口径：当前前台是视频播放页 → 控制视频；其余任何页面 → 把媒体键派发给后台音乐 Service
    // （Service 是常驻前台服务，即便音乐页不在前台也能响应；未启动时这些静态调用是安全 no-op）。

    /** 视频播放页在前台时控制视频，否则控制音乐播放器。 */
    private static boolean isVideoPlayer(Activity activity) {
        return activity != null && activity.getClass().getName().endsWith(".player.PlayerActivity");
    }

    private static void mediaPlayPause(Activity activity) {
        if (isVideoPlayer(activity)) {
            ((com.RobinNotBad.BiliClient.activity.player.PlayerActivity) activity).controlVideo();
        } else {
            com.RobinNotBad.BiliClient.service.AudioPlayerService.toggle(activity);
        }
    }

    private static void mediaNext(Activity activity) {
        if (isVideoPlayer(activity)) {
            ((com.RobinNotBad.BiliClient.activity.player.PlayerActivity) activity).serviceSkipNext();
        } else {
            com.RobinNotBad.BiliClient.service.AudioPlayerService.next(activity);
        }
    }

    private static void mediaPrevious(Activity activity) {
        if (isVideoPlayer(activity)) {
            ((com.RobinNotBad.BiliClient.activity.player.PlayerActivity) activity).serviceSkipPrevious();
        } else {
            com.RobinNotBad.BiliClient.service.AudioPlayerService.previous(activity);
        }
    }

    /** 返回顶部：在当前页面的视图树里找到 RecyclerView/ScrollView，滚回顶部。 */
    private static void scrollCurrentListToTop(Activity activity) {
        android.view.View root = activity.getWindow() != null
                ? activity.getWindow().getDecorView() : null;
        android.view.View target = findFirst(root,
                androidx.recyclerview.widget.RecyclerView.class, android.widget.ScrollView.class);
        if (target instanceof androidx.recyclerview.widget.RecyclerView) {
            ((androidx.recyclerview.widget.RecyclerView) target).smoothScrollToPosition(0);
        } else if (target instanceof android.widget.ScrollView) {
            ((android.widget.ScrollView) target).smoothScrollTo(0, 0);
        }
    }

    /** 刷新统一入口：优先走列表基类的公开 triggerRefresh()，退而查找 SwipeRefreshLayout 给出可见反馈。
     *  供联动按键、快捷面板共用，避免各页面各写一套导致「只有部分页面有效」。 */
    public static void triggerCurrentRefresh(Activity activity) {
        //优先级 1：当前页是列表基类，直接调公开方法（不依赖私有方法反射，R8 后不会失效）
        if (activity instanceof com.RobinNotBad.BiliClient.activity.base.RefreshMainActivity) {
            ((com.RobinNotBad.BiliClient.activity.base.RefreshMainActivity) activity).triggerRefresh();
            return;
        }
        if (activity instanceof com.RobinNotBad.BiliClient.activity.base.RefreshListActivity) {
            if (((com.RobinNotBad.BiliClient.activity.base.RefreshListActivity) activity).triggerRefresh()) return;
        }
        //优先级 2：页面里嵌了 RefreshListFragment（ViewPager/详情页常见），触发它
        if (activity instanceof androidx.fragment.app.FragmentActivity) {
            if (triggerFragmentRefresh((androidx.fragment.app.FragmentActivity) activity)) return;
        }
        //优先级 3：兜底——找到页面里的 SwipeRefreshLayout，像手动下拉一样真正触发刷新。
        android.view.View root = activity.getWindow() != null
                ? activity.getWindow().getDecorView() : null;
        android.view.View srlView = findFirst(root,
                androidx.swiperefreshlayout.widget.SwipeRefreshLayout.class);
        if (srlView instanceof androidx.swiperefreshlayout.widget.SwipeRefreshLayout) {
            androidx.swiperefreshlayout.widget.SwipeRefreshLayout srl =
                    (androidx.swiperefreshlayout.widget.SwipeRefreshLayout) srlView;
            //真正调用页面注册的 OnRefreshListener.onRefresh()——这才是"加载数据"的回调，
            //单纯 setRefreshing(true) 只转圈不加载。
            //字段名 mListener 由 proguard-rules.pro 的 keep 规则保护，R8 后仍可用；失败则退回仅动画。
            if (!invokeSwipeRefreshListener(srl)) {
                srl.setRefreshing(true);
                srl.postDelayed(() -> srl.setRefreshing(false), 800);
            }
        }
    }

    /**
     * 反射调用 SwipeRefreshLayout 私有的 OnRefreshListener.onRefresh()，等价于用户手动下拉。
     * 成功触发返回 true；任何异常（字段被混淆/未注册监听）返回 false 让调用方退回动画兜底。
     */
    private static boolean invokeSwipeRefreshListener(
            androidx.swiperefreshlayout.widget.SwipeRefreshLayout srl) {
        try {
            java.lang.reflect.Field f = androidx.swiperefreshlayout.widget.SwipeRefreshLayout.class
                    .getDeclaredField("mListener");
            f.setAccessible(true);
            Object listener = f.get(srl);
            if (!(listener instanceof androidx.swiperefreshlayout.widget.SwipeRefreshLayout.OnRefreshListener)) {
                return false;
            }
            ((androidx.swiperefreshlayout.widget.SwipeRefreshLayout.OnRefreshListener) listener).onRefresh();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 递归查找页面里的 RefreshListFragment 并触发刷新；找到并成功触发返回 true。 */
    private static boolean triggerFragmentRefresh(androidx.fragment.app.FragmentActivity activity) {
        return triggerFragmentRefresh(activity.getSupportFragmentManager().getFragments());
    }

    private static boolean triggerFragmentRefresh(java.util.List<androidx.fragment.app.Fragment> fragments) {
        if (fragments == null) return false;
        for (androidx.fragment.app.Fragment fragment : fragments) {
            if (fragment == null) continue;
            if (fragment instanceof com.RobinNotBad.BiliClient.activity.base.RefreshListFragment
                    && ((com.RobinNotBad.BiliClient.activity.base.RefreshListFragment) fragment).triggerRefresh()) {
                return true;
            }
            try {
                if (triggerFragmentRefresh(fragment.getChildFragmentManager().getFragments())) return true;
            } catch (Throwable ignored) {
                //Fragment 未 attach 时取 childFragmentManager 可能抛，忽略
            }
        }
        return false;
    }

    @SafeVarargs
    private static <T extends android.view.View> android.view.View findFirst(
            android.view.View root, Class<? extends android.view.View>... types) {
        if (root == null) return null;
        for (Class<? extends android.view.View> type : types) {
            if (type.isInstance(root)) return root;
        }
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                android.view.View found = findFirst(group.getChildAt(i), types);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void start(Activity activity, Class<?> target, String from) {
        Intent intent = new Intent(activity, target);
        if (from != null) intent.putExtra("from", from);
        activity.startActivity(intent);
        //按键触发的跳转没有"点按"的预期，不加额外转场，避免整屏硬切
        activity.overridePendingTransition(0, 0);
    }

    /** 避免 java.util.function.IntConsumer（API 24+），minSdk 19 用自定义接口 */
    public interface KeyPicked {
        void onKey(int keyCode);
    }
}
