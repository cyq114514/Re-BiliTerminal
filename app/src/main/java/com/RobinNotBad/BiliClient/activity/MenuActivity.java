package com.RobinNotBad.BiliClient.activity;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.util.Pair;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.lifecycle.Lifecycle;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.activity.dynamic.DynamicActivity;
import com.RobinNotBad.BiliClient.activity.live.RecommendLiveActivity;
import com.RobinNotBad.BiliClient.activity.message.MessageActivity;
import com.RobinNotBad.BiliClient.activity.search.SearchActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingMainActivity;
import com.RobinNotBad.BiliClient.activity.settings.UpdateLogActivity;
import com.RobinNotBad.BiliClient.activity.settings.login.LoginActivity;
import com.RobinNotBad.BiliClient.activity.user.MySpaceActivity;
import com.RobinNotBad.BiliClient.activity.video.BangumiActivity;
import com.RobinNotBad.BiliClient.activity.video.PopularActivity;
import com.RobinNotBad.BiliClient.activity.video.PreciousActivity;
import com.RobinNotBad.BiliClient.activity.video.HotSearchActivity;
import com.RobinNotBad.BiliClient.activity.video.RankingActivity;
import com.RobinNotBad.BiliClient.activity.video.RecommendActivity;
import com.RobinNotBad.BiliClient.activity.video.shortvideo.ShortVideoPlayerActivity;
import com.RobinNotBad.BiliClient.activity.video.TimelineActivity;
import com.RobinNotBad.BiliClient.activity.video.local.LocalListActivity;
import com.RobinNotBad.BiliClient.adapter.MenuGridAdapter;
import com.RobinNotBad.BiliClient.ui.widget.RotaryRecyclerView;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomGridManager;
import com.RobinNotBad.BiliClient.api.MessageApi;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.ResumePageUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.UpdateManager;
import com.RobinNotBad.BiliClient.util.UpdateLog;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

//菜单页面
//2023-07-14

public class MenuActivity extends BaseActivity {

    private String from;
    private MaterialButton dynamicButton;
    private MaterialButton messageButton;
    private MenuGridAdapter menuGridAdapter;
    /** 根菜单双击返回：第一次提示，2 秒内第二次才退出（兼容手表右滑模拟返回键） */
    private long lastBackPressedAt;

    /**
     * 前台未读轮询：只在菜单页可见时跑，60 秒一次。
     *
     * <p>此前未读数只在进程启动时算一次（BiliTerminal.onCreate），应用常驻、熄屏挂着时
     * 红点永远停在旧值。轮询放在菜单页而不是后台 Service：菜单不可见时没有展示需求，
     * 不该为此常驻唤醒；账号切换后下一轮自动按新 mid 取数。
     */
    private static final long UNREAD_POLL_MS = 60_000L;
    /** 两次真正请求的最小间隔：onResume 与轮询同时到期时不连发 */
    private static final long UNREAD_MIN_REFRESH_MS = 5_000L;
    private final android.os.Handler unreadHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean unreadChecking;
    private long unreadLastCheck;
    private final Runnable unreadPoll = new Runnable() {
        @Override
        public void run() {
            refreshUnreadCounts(false);
            unreadHandler.postDelayed(this, UNREAD_POLL_MS);
        }
    };

    /**
     * 动态/消息未读数由启动后的后台任务写入 SharedPreferences。
     *
     * <p>用户可能在应用刚进来（请求还没回来）就点标题栏开菜单：此时 onCreate/onResume
     * 读到的都是旧值（通常是 0），之后请求完成也没有任何东西通知菜单，红点就一直不出现。
     * 监听这两个 key，请求一回来就把角标补上；新旧两版菜单共用 {@link #refreshBadges()}。
     */
    private final SharedPreferences.OnSharedPreferenceChangeListener badgePrefListener =
            new SharedPreferences.OnSharedPreferenceChangeListener() {
                @Override
                public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
                    if (SharedPreferencesUtil.DYNAMIC_UPDATE_NUM.equals(key)
                            || SharedPreferencesUtil.MESSAGE_UPDATE_NUM.equals(key)) {
                        runOnUiThread(MenuActivity.this::refreshBadges);
                    }
                }
            };

    /**
     * 在排序设置和Splash中使用到的，
     * 需要使用排序，故用了LinkedHashMap
     * 请不要让它的顺序被打乱（
     */
    public static final Map<String, Pair<String, Class<? extends InstanceActivity>>> btnNames = new LinkedHashMap<>() {{
        put("recommend", new Pair<>("推荐", RecommendActivity.class));
        put("bangumi", new Pair<>("番剧", BangumiActivity.class));
        put("short_video", new Pair<>("短视频", ShortVideoPlayerActivity.class));
        put("popular", new Pair<>("热门", PopularActivity.class));
        put("hotsearch", new Pair<>("热搜", HotSearchActivity.class));
        put("precious", new Pair<>("入站必刷", PreciousActivity.class));
        put("ranking", new Pair<>("全站排行榜", RankingActivity.class));
        put("live", new Pair<>("直播", RecommendLiveActivity.class));
        put("timeline", new Pair<>("时间线", TimelineActivity.class));
        put("search", new Pair<>("搜索", SearchActivity.class));
        put("dynamic", new Pair<>("动态", DynamicActivity.class));
        put("myspace", new Pair<>("我的", MySpaceActivity.class));
        put("message", new Pair<>("消息", MessageActivity.class));
        put("local", new Pair<>("缓存", LocalListActivity.class));
        put("settings", new Pair<>("设置", SettingMainActivity.class));
    }};

    long time;

    @SuppressLint({"MissingInflatedId", "InflateParams"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_menu);

        //先注册再读未读数：后台任务可能在 onCreate 期间就把新值写进来，避免读到旧值又漏掉通知
        SharedPreferences badgePrefs = SharedPreferencesUtil.getSharedPreferences();
        if (badgePrefs != null) badgePrefs.registerOnSharedPreferenceChangeListener(badgePrefListener);


        time = System.currentTimeMillis();
        Log.e("debug", "MenuActivity onCreate: " + time);

        Intent intent = getIntent();
        from = intent.getStringExtra("from");
        if (from != null) {
            Log.d("debug-menu", from);
            if (btnNames.containsKey(from))
                setPageName(Objects.requireNonNull(btnNames.get(from)).first);
        }

        findViewById(R.id.top).setOnClickListener(view -> finish());

        List<String> btnList;

        String sortConf = SharedPreferencesUtil.getString(SharedPreferencesUtil.MENU_SORT, "");
        Log.e("debug_sort", sortConf);

        btnList = parseSortConf(sortConf);

        if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) {
            btnList.add(0, "login");
            btnList.remove("dynamic");
            btnList.remove("message");
            btnList.remove("myspace");
        }

        //入口开关：默认值见各项第二个参数，用户可在「设置 → 菜单」里关掉
        if (!SharedPreferencesUtil.getBoolean("menu_bangumi", true)) btnList.remove("bangumi");
        if (!SharedPreferencesUtil.getBoolean("menu_short_video", true)) btnList.remove("short_video");
        if (!SharedPreferencesUtil.getBoolean("menu_popular", true)) btnList.remove("popular");
        if (!SharedPreferencesUtil.getBoolean("menu_hotsearch", true)) btnList.remove("hotsearch");
        if (!SharedPreferencesUtil.getBoolean("menu_precious", false)) btnList.remove("precious");
        if (!SharedPreferencesUtil.getBoolean("menu_ranking", false)) btnList.remove("ranking");
        if (!SharedPreferencesUtil.getBoolean("menu_live", false)) btnList.remove("live");
        if (!SharedPreferencesUtil.getBoolean("menu_timeline", false)) btnList.remove("timeline");

        btnList.add("exit"); //如果你希望用户手动把退出按钮排到第一个（

        LinearLayout layout = findViewById(R.id.menu_layout);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);

        boolean newUi = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true);
        int dynamicUpdateNum = SharedPreferencesUtil.getInt(SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, 0);
        int messageUpdateNum = SharedPreferencesUtil.getInt(SharedPreferencesUtil.MESSAGE_UPDATE_NUM, 0);

        if (newUi) {
            //新版美学：圆形描边按钮网格（图标 + 标签 + 更新数粉色徽章）
            RotaryRecyclerView menuGrid = findViewById(R.id.menu_grid);
            menuGrid.setVisibility(View.VISIBLE);
            findViewById(R.id.menu_scroll).setVisibility(View.GONE);
            menuGrid.setLayoutManager(new CustomGridManager(this,
                    SharedPreferencesUtil.getBoolean("ui_landscape", false) ? 3 : 2));
            //菜单是静态内容：关掉默认 item 动画避免 notifyDataSetChanged 时整格交叉淡入，
            //setHasFixedSize 减少不必要的整表布局请求，低配手表上更顺
            menuGrid.setItemAnimator(null);
            menuGrid.setHasFixedSize(true);
            menuGridAdapter = new MenuGridAdapter(new MenuGridAdapter.OnMenuClickListener() {
                @Override
                public void onMenuClick(String key) {
                    killAndJump(key);
                }

                @Override
                public boolean onMenuLongClick(String key) {
                    return handleMenuLongClick(key);
                }
            });
            menuGrid.setAdapter(menuGridAdapter);

            List<MenuGridAdapter.MenuEntry> entries = new ArrayList<>();
            for (String btn : btnList) {
                int badge = 0;
                if (btn.equals("dynamic") && dynamicUpdateNum > 0) badge = dynamicUpdateNum;
                else if (btn.equals("message") && messageUpdateNum > 0) badge = messageUpdateNum;
                String label = btn.equals("exit") ? "退出"
                        : btn.equals("login") ? "登录"
                        : Objects.requireNonNull(btnNames.get(btn)).first;
                entries.add(new MenuGridAdapter.MenuEntry(btn, label, menuIconRes(btn), badge));
            }
            menuGridAdapter.setEntries(entries);

        } else {
            for (String btn : btnList) {
                MaterialButton materialButton = new MaterialButton(this);
                switch (btn) {
                    case "exit":
                        materialButton.setText("退出");
                        break;
                    case "login":
                        materialButton.setText("登录");
                        break;
                    case "dynamic":
                        String btnText = Objects.requireNonNull(btnNames.get(btn)).first;
                        dynamicButton = materialButton;
                        if (dynamicUpdateNum > 0) {
                            btnText = btnText + " (" + dynamicUpdateNum + ")";
                        }
                        materialButton.setText(btnText);
                        break;
                    case "message":
                        String messageBtnText = Objects.requireNonNull(btnNames.get(btn)).first;
                        messageButton = materialButton;
                        if (messageUpdateNum > 0) {
                            messageBtnText = messageBtnText + " (" + messageUpdateNum + ")";
                        }
                        materialButton.setText(messageBtnText);
                        break;
                    default:
                        materialButton.setText(Objects.requireNonNull(btnNames.get(btn)).first);
                        break;
                }
                materialButton.setOnClickListener(view -> killAndJump(btn));
                // 长按"推荐"刷新视频
                if (btn.equals("recommend")) {
                    materialButton.setOnLongClickListener(view -> handleMenuLongClick(btn));
                }
                layout.addView(materialButton, params);
            }
        }

        //把 onCreate 期间可能刚刚返回的未读数补到菜单上（旧版按钮/新版徽章都走这里）
        refreshBadges();

        //首次安装/升级到新版本后，首次进入主菜单时自动打开当前版本的更新日志
        String lastVersion = SharedPreferencesUtil.getString(SharedPreferencesUtil.last_version, "");
        if (!BuildConfig.VERSION_NAME.equals(lastVersion)) {
            SharedPreferencesUtil.putString(SharedPreferencesUtil.last_version, BuildConfig.VERSION_NAME);
            int logIndex = UpdateLog.indexOf(BuildConfig.VERSION_NAME);
            if (logIndex >= 0) {
                Intent logIntent = new Intent(this, UpdateLogActivity.class);
                logIntent.putExtra("version_index", logIndex);
                startActivity(logIntent);
            }
        }

        Log.e("debug", "MenuActivity onCreate in: " + (System.currentTimeMillis() - time));
    }

    @Override
    protected void onStart() {
        super.onStart();
        Log.e("debug", "MenuActivity onStart in: " + (System.currentTimeMillis() - time));
    }

    @Override
    protected void onResume() {
        super.onResume();
        //自动检查更新：回到主菜单才触发（UpdateManager 内部读开关、6h 节流、失败重试），
        //不在播放/看图页弹更新框，避免打断正在做的事；常驻进程回前台也能重新检查
        UpdateManager.autoCheck(this);
        Log.e("debug", "MenuActivity onResume in: " + (System.currentTimeMillis() - time));
        refreshBadges();
        //回前台补一次未读数，然后按 60s 轮询；onPause 里会摘掉
        refreshUnreadCounts(true);
        unreadHandler.removeCallbacks(unreadPoll);
        unreadHandler.postDelayed(unreadPoll, UNREAD_POLL_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        unreadHandler.removeCallbacks(unreadPoll);
    }

    /**
     * 拉一次消息 + 私信未读。
     *
     * @param force true = 忽略最小间隔（回前台时用）
     */
    private void refreshUnreadCounts(boolean force) {
        if (unreadChecking) return;
        long now = System.currentTimeMillis();
        if (!force && now - unreadLastCheck < UNREAD_MIN_REFRESH_MS) return;
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.MESSAGE_UPDATE_CHECK_ENABLE, true)) return;
        if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) return;
        unreadChecking = true;
        unreadLastCheck = now;
        CenterThreadPool.run(() -> {
            int total;
            try {
                total = MessageApi.checkMessageUnread() + MessageApi.checkPrivateMsgUnread();
            } catch (Exception e) {
                //失败保持旧值：不能把红点误清零（启动时那次检查就是失败写 0，用户会以为消息读完了）
                unreadChecking = false;
                return;
            }
            unreadChecking = false;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                //走 SP 写入而不是直接刷 UI：badgePrefListener 已经在监听这个 key，
                //写一次就能同时更新新旧两版菜单，也顺带通知别的页面（消息页关掉红点等）
                SharedPreferencesUtil.putInt(SharedPreferencesUtil.MESSAGE_UPDATE_NUM, total);
            });
        });
    }

    /** 把最新的动态/消息未读数刷到菜单（新版徽章与旧版按钮共用）。 */
    private void refreshBadges() {
        if (isFinishing() || isDestroyed()) return;

        int dynamicNum = SharedPreferencesUtil.getInt(SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, 0);
        int messageNum = SharedPreferencesUtil.getInt(SharedPreferencesUtil.MESSAGE_UPDATE_NUM, 0);

        if (menuGridAdapter != null) {
            //新版菜单：更新数以徽章形式刷新
            menuGridAdapter.updateBadge("dynamic", dynamicNum);
            menuGridAdapter.updateBadge("message", messageNum);
        }
        if (dynamicButton != null) {
            String btnText = Objects.requireNonNull(btnNames.get("dynamic")).first;
            if (dynamicNum > 0) btnText = btnText + " (" + dynamicNum + ")";
            dynamicButton.setText(btnText);
        }
        if (messageButton != null) {
            String messageBtnText = Objects.requireNonNull(btnNames.get("message")).first;
            if (messageNum > 0) messageBtnText = messageBtnText + " (" + messageNum + ")";
            messageButton.setText(messageBtnText);
        }
    }

    @Override
    protected void onDestroy() {
        SharedPreferences badgePrefs = SharedPreferencesUtil.getSharedPreferences();
        if (badgePrefs != null) badgePrefs.unregisterOnSharedPreferenceChangeListener(badgePrefListener);
        super.onDestroy();
    }

    //长按"推荐"刷新视频（新旧两版菜单共用）
    private boolean handleMenuLongClick(String key) {
        if (!"recommend".equals(key)) return false;
        if (key.equals(from)) {
            //当前已在推荐页，发送刷新广播
            //顶部不一定是推荐页（可能是搜索/动态等其他 InstanceActivity），盲转 ClassCastException；认准实例再刷新
            if (BiliTerminal.getInstanceActivityOnTop() instanceof RecommendActivity) {
                ((RecommendActivity) BiliTerminal.getInstanceActivityOnTop()).refreshRecommend();
            }
            finish();
        } else {
            killAndJump(key);
        }
        return true;
    }

    //新版菜单图标映射：优先复用项目现有矢量图标，缺失的（火焰/趋势/直播）为本次新增
    private int menuIconRes(String key) {
        switch (key) {
            case "recommend":
                return R.drawable.icon_home;
            case "bangumi":
                return R.drawable.icon_bangumi;
            case "short_video":
                return R.drawable.icon_play_16;
            case "popular":
                return R.drawable.icon_fire;
            case "hotsearch":
                return R.drawable.icon_trending;
            case "precious":
                return R.drawable.icon_bv;
            case "ranking":
                return R.drawable.icon_star;
            case "live":
                return R.drawable.icon_live;
            case "timeline":
                return R.drawable.icon_time;
            case "search":
                return R.drawable.icon_search;
            case "dynamic":
                return R.drawable.icon_followings;
            case "myspace":
            case "login":
                return R.drawable.icon_person;
            case "message":
                return R.drawable.icon_reply;
            case "local":
                return R.drawable.icon_download;
            case "settings":
                return R.drawable.icon_setting;
            case "exit":
                return R.drawable.icon_logout;
            default:
                return R.drawable.icon_menu;
        }
    }

    @Override
    public void onBackPressed() {
        //沿用「禁用返回键」开关：开启时返回仍然不退出，只能用菜单里的退出按钮
        if (SharedPreferencesUtil.getBoolean("back_disable", false)) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastBackPressedAt < 2000) {
            super.onBackPressed();
            return;
        }
        lastBackPressedAt = now;
        MsgUtil.showMsg("再滑一次退出应用");
    }

    /** 菜单里的「退出」：先确认再杀进程。 */
    private void confirmExit() {
        new AdaptiveDialog.Builder(this)
                .setTitle("退出应用")
                .setMessage("确定要退出 Re：哔哩终端 吗？")
                .setPositiveButton("退出", (dialog, which) -> doExit())
                .setNegativeButton("取消", null)
                .show();
    }

    private void doExit() {
        InstanceActivity instance = BiliTerminal.getInstanceActivityOnTop();
        if (instance != null && !instance.isDestroyed()) instance.finish();
        //主动退出属于正常退出任务，onDestroy 来不及执行（进程被杀），
        //这里必须先清掉冷启动恢复记录，否则下次打开会回到退出前的页面
        ResumePageUtil.clear();
        Process.killProcess(Process.myPid());
    }

    private void killAndJump(String name) {
        if ("exit".equals(name)) {
            confirmExit();
            return;
        }
        if (btnNames.containsKey(name)) {
            Class<? extends InstanceActivity> target = Objects.requireNonNull(btnNames.get(name)).second;
            InstanceActivity top = BiliTerminal.getInstanceActivityOnTop();
            //只有「点的正是菜单打开时所在的那一页，且那一页真的还活着」才只关菜单回旧页。
            //页面若已 self-finish（如短视频页 exitToMenu），instance 会是已销毁对象或另一页：
            //此时必须按普通跳转处理，否则只 finish 菜单 → 任务栈为空 → 用户看到应用直接退出。
            boolean canReturnToExisting = Objects.equals(name, from)
                    && top != null && !top.isDestroyed() && target.isInstance(top);
            if (!canReturnToExisting) {
                if (top != null && !top.isDestroyed()) top.finish();

                Intent intent = new Intent();
                intent.setClass(MenuActivity.this, target);
                intent.putExtra("from", name);
                startActivity(intent);
                //这里原来调 Glide.get(...).clearMemory()：主线程全量释放位图 + 触发 GC，
                //正好压在切页转场动画上（低端机肉眼可见地顿一下），且返回时整屏图要重新解码。
                //列表页退出后其位图由 LRU 自然回收，不需要每次切页都手动清。
            }
        } else {
            switch (name) {
                case "exit": //退出按钮已在方法入口二次确认
                    break;
                case "login": //登录按钮
                    Intent intent = new Intent();
                    intent.setClass(MenuActivity.this, LoginActivity.class);
                    startActivity(intent);
                    break;
            }
        }
        finish();
    }

    /**
     * 解析「菜单排序」配置。
     *
     * <p>老实现要求「配置项数 == btnNames.size()」，于是每加一个菜单项，所有人的自定义顺序都会被打回
     * 默认顺序。这里改成：只校验每一项都是已知 key（脏配置才回默认），然后把本次新增的项按默认顺序
     * 补到末尾——加「短视频」入口不会再把老用户的排序清掉。
     */
    private List<String> parseSortConf(String sortConf) {
        if (TextUtils.isEmpty(sortConf)) return getDefaultSortList();
        List<String> parsed = new ArrayList<>();
        for (String name : sortConf.split(";")) {
            if (TextUtils.isEmpty(name)) continue;
            if (!btnNames.containsKey(name)) return getDefaultSortList();
            if (!parsed.contains(name)) parsed.add(name);
        }
        for (String name : getDefaultSortList()) {
            if (!parsed.contains(name)) parsed.add(name);
        }
        return parsed;
    }

    private List<String> getDefaultSortList() {
        return new ArrayList<>() {{
            add("recommend");
            add("bangumi");
            add("short_video");
            add("popular");
            add("hotsearch");
            add("precious");
            add("ranking");
            add("live");
            add("timeline");
            add("search");
            add("dynamic");
            add("myspace");
            add("message");
            add("local");
            add("settings");
        }};
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) finish();
        return super.onKeyDown(keyCode, event);
    }
}

