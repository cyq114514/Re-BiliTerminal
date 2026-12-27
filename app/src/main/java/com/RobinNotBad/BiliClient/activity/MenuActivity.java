package com.RobinNotBad.BiliClient.activity;

import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.util.Log;
import android.util.Pair;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.widget.RelativeLayout;
import android.widget.LinearLayout;

import androidx.lifecycle.Lifecycle;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.api.MessageApi;
import com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementListActivity;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.activity.dynamic.DynamicActivity;
import com.RobinNotBad.BiliClient.activity.dynamic.FollowVideosActivity;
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
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.RotaryRecyclerView;
import com.RobinNotBad.BiliClient.ui.widget.WheelMenuView;
import com.RobinNotBad.BiliClient.util.QookieWheelPaging;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomGridManager;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.MenuVisibility;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.ResumePageUtil;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.HiwearAnnouncementManager;
import com.RobinNotBad.BiliClient.util.UpdateManager;
import com.RobinNotBad.BiliClient.util.UpdateLog;
import com.RobinNotBad.BiliClient.util.UpdateLogPolicy;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

//菜单页面
//2023-07-14

public class MenuActivity extends BaseActivity {

    /** 测33：本页实际使用 qookie 环形菜单时参与「qookie 主题全局豁免」。 */
    @Override
    protected boolean isQookieStyledPage() {
        return shouldUseQookieWheel(this);
    }

    public static boolean shouldUseQookieWheel(android.content.Context context) {
        android.view.accessibility.AccessibilityManager am =
                (android.view.accessibility.AccessibilityManager) context.getSystemService(ACCESSIBILITY_SERVICE);
        boolean touchExploration = am != null && am.isTouchExplorationEnabled();
        return QookieWheelPaging.shouldUseWheel(
                SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false),
                SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, false),
                touchExploration);
    }

    private static final String MORE_MENU_KEY = "__hidden_menu";

    // —— A5：表冠滚动菜单三种模式 ——
    public static final int CROWN_MODE_OFF = 0;      // 关
    public static final int CROWN_MODE_BUTTONS = 1;  // 滚动按钮
    public static final int CROWN_MODE_PAGE = 2;     // 翻页
    private static final long CROWN_BUTTON_THROTTLE_MS = 90L;
    private static final long CROWN_PAGE_THROTTLE_MS = 420L;

    /** 归一化表冠模式：非法值回落到「关」。纯函数供单测。 */
    public static int normalizeCrownMode(int mode) {
        return (mode == CROWN_MODE_BUTTONS || mode == CROWN_MODE_PAGE) ? mode : CROWN_MODE_OFF;
    }

    /** 表冠轴向 → 方向：axis<0(列表向下)为 +1(下翻/下一按钮)，axis>0 为 -1；0 不动。纯函数供单测。 */
    public static int crownAxisDir(float axis) {
        if (axis < 0f) return 1;
        if (axis > 0f) return -1;
        return 0;
    }
    private final List<String> hiddenMenuKeys = new ArrayList<>();

    private String from;
    private MaterialButton dynamicButton;
    private MaterialButton announcementButton;
    private MaterialButton messageButton;
    private MenuGridAdapter menuGridAdapter;
    private final Handler unreadHandler = new Handler(Looper.getMainLooper());
    private final Runnable pollUnread = new Runnable() {
        @Override
        public void run() {
            CenterThreadPool.run(MessageApi::refreshMenuUnread);
            unreadHandler.postDelayed(this, 30_000L);
        }
    };
    /** 根菜单双击返回：第一次提示，2 秒内第二次才退出（兼容手表右滑模拟返回键） */
    private long lastBackPressedAt;
    private int wheelPage;
    private WheelMenuView wheelMenu;
    /** A5：表冠滚动菜单的节流时间戳，避免一次物理拨动连翻多页/连跳多按钮。 */
    private long lastWheelCrownMs = 0L;
    private boolean wheelClosing;
    private View standardMenu;
    private List<String> wheelKeys;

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
                            || MessageApi.affectsMenuUnreadCount(key)
                            || HiwearAnnouncementManager.affectsBadge(key)) {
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
        put("music", new Pair<>("音乐", com.RobinNotBad.BiliClient.activity.music.MusicHomeActivity.class));
        put("movie", new Pair<>("电影", com.RobinNotBad.BiliClient.activity.video.MovieActivity.class));
        put("short_video", new Pair<>("短视频", ShortVideoPlayerActivity.class));
        put("popular", new Pair<>("热门", PopularActivity.class));
        put("hotsearch", new Pair<>("热搜", HotSearchActivity.class));
        put("precious", new Pair<>("入站必刷", PreciousActivity.class));
        put("ranking", new Pair<>("全站排行榜", RankingActivity.class));
        put("live", new Pair<>("直播", RecommendLiveActivity.class));
        put("timeline", new Pair<>("时间线", TimelineActivity.class));
        put("search", new Pair<>("搜索", SearchActivity.class));
        put("dynamic", new Pair<>("动态", DynamicActivity.class));
        put("follow_videos", new Pair<>("关注投稿", FollowVideosActivity.class));
        put("myspace", new Pair<>("我的", MySpaceActivity.class));
        put("message", new Pair<>("消息", MessageActivity.class));
        put("announcement", new Pair<>("公告", HiwearAnnouncementListActivity.class));
        put("local", new Pair<>("缓存", LocalListActivity.class));
        put("settings", new Pair<>("设置", SettingMainActivity.class));
    }};

    long time;

    @SuppressLint({"MissingInflatedId", "InflateParams"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // 在窗口创建前决定主题，布局使用同一份无障碍与偏好快照。
        boolean useWheel = isQookieStyledPage();
        if (useWheel) setTheme(R.style.Theme_BiliClient_Fullscreen);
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

        // 短视频右滑后菜单可能已是任务栈最后一页，点标题不能意外回到系统界面。
        findViewById(R.id.top).setOnClickListener(view -> {
            if (!isTaskRoot()) finish();
        });

        List<String> btnList;

        String sortConf = SharedPreferencesUtil.getString(SharedPreferencesUtil.MENU_SORT, "");
        Log.e("debug_sort", sortConf);

        btnList = parseSortConf(sortConf);

        boolean signedIn = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) != 0;
        java.util.Iterator<String> it = btnList.iterator();
        while (it.hasNext()) {
            String key = it.next();
            if (!MenuVisibility.allowed(key, signedIn)) it.remove();
            else if (!MenuVisibility.enabled(key)) {
                hiddenMenuKeys.add(key);
                it.remove();
            }
        }
        if (!signedIn) btnList.add(0, "login");
        if (!hiddenMenuKeys.isEmpty() && SharedPreferencesUtil.getBoolean(MenuVisibility.KEY_SHOW_MORE, false)) {
            btnList.add(MORE_MENU_KEY);
        }

        btnList.add("exit"); //如果你希望用户手动把退出按钮排到第一个（

        LinearLayout layout = findViewById(R.id.menu_layout);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);

        boolean newUi = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true);
        allowRoundEdgeScroll(findViewById(newUi ? R.id.menu_grid : R.id.menu_scroll));
        int dynamicUpdateNum = SharedPreferencesUtil.getInt(SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, 0);
        int messageUpdateNum = MessageApi.getMenuUnreadCount();

        if (newUi) {
            //新版美学：圆形描边按钮网格（图标 + 标签 + 更新数粉色徽章）
            RotaryRecyclerView menuGrid = findViewById(R.id.menu_grid);
            menuGrid.setVisibility(View.VISIBLE);
            findViewById(R.id.menu_scroll).setVisibility(View.GONE);
            //菜单列数可在界面设置里切换（2/3，默认 2；脏值回退 2），
            //不再随横竖屏在 2/3 列间跳变，保证排布可预期。
            //格子宽度 match_parent 由 spanCount 均分，2/3 列均自适应，无需改动 cell_menu_grid.xml。
            int menuColumns = SharedPreferencesUtil.getInt(SharedPreferencesUtil.MENU_GRID_COLUMNS, 2);
            if (menuColumns != 2 && menuColumns != 3) menuColumns = 2;
            CustomGridManager gridManager = new CustomGridManager(this, menuColumns);
            menuGrid.setLayoutManager(gridManager);
            if (savedInstanceState == null && !useWheel && getScreenProfile().roundUi
                    && getScreenProfile().heightPx > getScreenProfile().widthPx) {
                // A forced circle on a tall screen includes the letterbox above the arc.
                // The first layout precedes allowRoundEdgeScroll's padding adjustment.
                // Re-anchor only a fresh grid whose first row remained above that inset.
                menuGrid.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                    @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                         int ol, int ot, int or, int ob) {
                        View first = gridManager.findViewByPosition(0);
                        if (first == null) return;
                        v.removeOnLayoutChangeListener(this);
                        if (gridManager.getDecoratedTop(first) < v.getPaddingTop())
                            gridManager.scrollToPositionWithOffset(0, 0);
                    }
                });
            }
            // 160dp 圆表三列时，每格扣除左右留白后不足 40dp。
            int menuIconSizeDp = 0;
            if (menuColumns == 3 && getScreenProfile().roundUi) {
                int gridWidth = window_width - menuGrid.getPaddingLeft() - menuGrid.getPaddingRight();
                int cellPadding = getResources().getDimensionPixelSize(R.dimen.activity_padding_horizontal);
                int available = gridWidth / menuColumns - 2 * cellPadding;
                menuIconSizeDp = Math.max(32, Math.min(40,
                        (int) (available / getResources().getDisplayMetrics().density)));
            }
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
            }, menuIconSizeDp);
            menuGrid.setAdapter(menuGridAdapter);

            List<MenuGridAdapter.MenuEntry> entries = new ArrayList<>();
            for (String btn : btnList) {
                int badge = 0;
                if (btn.equals("dynamic") && dynamicUpdateNum > 0) badge = dynamicUpdateNum;
                else if (btn.equals("message") && messageUpdateNum > 0) badge = messageUpdateNum;
                else if (btn.equals("announcement")
                        && HiwearAnnouncementManager.hasUnreadMinorNotice()) badge = 1;
                String label = wheelLabel(btn);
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
                    case "announcement":
                        announcementButton = materialButton;
                        updateLegacyNoticeBadge();
                        break;
                    case "message":
                        messageButton = materialButton;
                        updateLegacyMessageBadge(messageUpdateNum);
                        break;
                    default:
                        materialButton.setText(wheelLabel(btn));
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

        if (useWheel) {
            setupWheelMenu(btnList, findViewById(newUi ? R.id.menu_grid : R.id.menu_scroll));
        }

        //把 onCreate 期间可能刚刚返回的未读数补到菜单上（旧版按钮/新版徽章都走这里）
        refreshBadges();

        maybeShowUpgradeLog();

        Log.e("debug", "MenuActivity onCreate in: " + (System.currentTimeMillis() - time));
    }

    private void maybeShowUpgradeLog() {
        // 「last_version」是旧版 String 键，原类型保留；内部构建号另存为 Int。
        final int current = BuildConfig.VERSION_CODE;
        int seen = SharedPreferencesUtil.getInt(SharedPreferencesUtil.UPDATE_LOG_SEEN_CODE, -1);
        if (seen >= current) return;
        String legacy = seen <= 0
                ? SharedPreferencesUtil.getString(SharedPreferencesUtil.last_version, "") : "";
        boolean installedOverOld = seen <= 0 && legacy.isEmpty() && wasPackageUpdated();
        boolean upgraded = UpdateLogPolicy.isUpgrade(current, seen, BuildConfig.VERSION_NAME,
                legacy, installedOverOld);
        SharedPreferencesUtil.getSharedPreferences().edit()
                .putInt(SharedPreferencesUtil.UPDATE_LOG_SEEN_CODE, current)
                .putString(SharedPreferencesUtil.last_version, BuildConfig.VERSION_NAME)
                .apply();
        int logIndex = UpdateLog.indexOf(BuildConfig.VERSION_NAME);
        if (upgraded && logIndex >= 0) {
            Intent logIntent = new Intent(this, UpdateLogActivity.class);
            logIntent.putExtra("version_index", logIndex);
            startActivity(logIntent);
        }
    }

    private boolean wasPackageUpdated() {
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.lastUpdateTime > info.firstInstallTime;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            return false;
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        Log.e("debug", "MenuActivity onStart in: " + (System.currentTimeMillis() - time));
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) HiwearAnnouncementManager.present(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        //自动检查更新：回到主菜单才触发（UpdateManager 内部读开关、6h 节流、失败重试），
        //不在播放/看图页弹更新框，避免打断正在做的事；常驻进程回前台也能重新检查
        UpdateManager.autoCheck(this);
        HiwearAnnouncementManager.autoCheck(this);
        Log.e("debug", "MenuActivity onResume in: " + (System.currentTimeMillis() - time));
        refreshBadges();
        unreadHandler.removeCallbacks(pollUnread);
        unreadHandler.post(pollUnread);
    }

    @Override
    protected void onPause() {
        unreadHandler.removeCallbacks(pollUnread);
        HiwearAnnouncementManager.pause(this);
        super.onPause();
    }

    /** 把最新的动态/消息未读数刷到菜单（新版徽章与旧版按钮共用）。 */
    private void updateLegacyNoticeBadge() {
        announcementButton.setText(HiwearAnnouncementManager.hasUnreadMinorNotice() ? "公告 · 未读" : "公告");
    }

    private void refreshBadges() {
        if (isFinishing() || isDestroyed()) return;

        int dynamicNum = SharedPreferencesUtil.getInt(SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, 0);
        int messageNum = MessageApi.getMenuUnreadCount();
        int announcementNum = HiwearAnnouncementManager.hasUnreadMinorNotice() ? 1 : 0;

        if (menuGridAdapter != null) {
            //新版菜单：更新数以徽章形式刷新
            menuGridAdapter.updateBadge("dynamic", dynamicNum);
            menuGridAdapter.updateBadge("message", messageNum);
            menuGridAdapter.updateBadge("announcement", announcementNum);
        }
        if (dynamicButton != null) {
            String btnText = Objects.requireNonNull(btnNames.get("dynamic")).first;
            if (dynamicNum > 0) btnText = btnText + " (" + dynamicNum + ")";
            dynamicButton.setText(btnText);
        }
        if (announcementButton != null) updateLegacyNoticeBadge();
        if (messageButton != null) updateLegacyMessageBadge(messageNum);
        if (wheelMenu != null) {
            wheelMenu.setBadge("dynamic", dynamicNum);
            wheelMenu.setBadge("message", messageNum);
            wheelMenu.setBadge("announcement", announcementNum);
        }
    }

    /**
     * A5：qookie 轮盘菜单的表冠滚动。轮盘铺满全屏、底层列表已隐藏，基类表冠滚动在这里没有目标，
     * 故轮盘显示时独占表冠事件：按用户设定模式「关 / 滚动按钮 / 翻页」处理，带节流防连跳。
     * 非表冠事件、非轮盘态仍交回基类，保持各页面原有表冠行为不变。
     */
    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent ev) {
        if (wheelMenu != null && !wheelClosing
                && com.RobinNotBad.BiliClient.util.RotaryScrollHelper.isRotaryScroll(ev)) {
            int mode = normalizeCrownMode(SharedPreferencesUtil.getInt(
                    SharedPreferencesUtil.QOOKIE_MENU_CROWN_MODE, CROWN_MODE_OFF));
            if (mode != CROWN_MODE_OFF) {
                int dir = crownAxisDir(com.RobinNotBad.BiliClient.util.RotaryScrollHelper.rotaryAxisValue(ev));
                if (dir != 0) {
                    long now = SystemClock.uptimeMillis();
                    long throttle = mode == CROWN_MODE_PAGE ? CROWN_PAGE_THROTTLE_MS : CROWN_BUTTON_THROTTLE_MS;
                    if (now - lastWheelCrownMs >= throttle) {
                        lastWheelCrownMs = now;
                        if (mode == CROWN_MODE_BUTTONS) {
                            wheelMenu.crownRoll(dir);
                        } else {
                            int total = wheelKeys == null ? 0 : wheelKeys.size();
                            int pages = QookieWheelPaging.pageCount(total);
                            if (pages > 1) {
                                wheelPage = dir > 0 ? QookieWheelPaging.nextPage(wheelPage, pages)
                                        : QookieWheelPaging.prevPage(wheelPage, pages);
                                bindWheelPage();
                                wheelMenu.animatePageTurn(dir);
                            }
                        }
                    }
                    return true; // 独占消费，避免事件落到隐藏的底层列表
                }
            }
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    private void setupWheelMenu(List<String> keys, View standard) {
        MenuActivity activity = this;
        View title = findViewById(R.id.top);
        RelativeLayout parent = (RelativeLayout) title.getParent();
        standardMenu = standard;
        wheelKeys = new ArrayList<>(keys);
        wheelMenu = new WheelMenuView(this);
        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        //qookie 菜单启用时替换掉原来的菜单：轮盘铺满整屏并隐藏标题栏（top），
        //不再是「标题栏 + 下方轮盘」的两段式布局。取消时再还原标题栏。
        parent.addView(wheelMenu, params);
        title.setVisibility(View.GONE);
        standardMenu.setVisibility(View.GONE);
        int style = SharedPreferencesUtil.getInt(SharedPreferencesUtil.QOOKIE_MENU_STYLE, 0);
        wheelMenu.setStyle(style == 1 ? WheelMenuView.STYLE_FAN : WheelMenuView.STYLE_WHEEL);
        //本轮：qookie 主菜单按钮下方常驻显示名称（默认关）
        wheelMenu.setShowLabels(SharedPreferencesUtil.getBoolean(
                SharedPreferencesUtil.QOOKIE_MENU_SHOW_LABELS, false));
        //A2：名称字号 / 名称轨道外扩（自定义值经 WheelMenuView 夹取安全区间）
        wheelMenu.setLabelSp(SharedPreferencesUtil.getFloat(
                SharedPreferencesUtil.QOOKIE_MENU_LABEL_SP, WheelMenuView.LABEL_SP_DEFAULT));
        wheelMenu.setLabelRadius(SharedPreferencesUtil.getFloat(
                SharedPreferencesUtil.QOOKIE_MENU_LABEL_RADIUS, WheelMenuView.LABEL_RADIUS_DEFAULT));
        //本轮：按钮所在轨道半径可调（默认 111，内部夹取 102~113）
        wheelMenu.setButtonRing(SharedPreferencesUtil.getFloat(
                SharedPreferencesUtil.QOOKIE_MENU_BUTTON_RING, WheelMenuView.BUTTON_RING_DEFAULT));
        //当前页面（from）对应按钮高亮：若该页不在第一页，自动翻到它所在页
        applyHighlightPage();
        wheelMenu.setListener(new WheelMenuView.Listener() {
            @Override public void onItemClick(String key) {
                if (wheelClosing) return;
                int pages = QookieWheelPaging.pageCount(wheelKeys.size());
                if ("__next".equals(key)) {
                    wheelPage = QookieWheelPaging.nextPage(wheelPage, pages);
                    bindWheelPage();
                    wheelMenu.animatePageTurn(1);
                } else if ("__prev".equals(key)) {
                    wheelPage = QookieWheelPaging.prevPage(wheelPage, pages);
                    bindWheelPage();
                    wheelMenu.animatePageTurn(-1);
                } else if (MORE_MENU_KEY.equals(key) || "exit".equals(key)) {
                    //弹窗类操作不关闭轮盘（对话框盖在轮盘之上）
                    killAndJump(key);
                } else {
                    // 先让按压反馈/收起动画播完，再执行跳转，避免点击瞬间页面生硬闪走
                    dismissWheelThen(() -> killAndJump(key));
                }
            }

            @Override public void onItemLongClick(String key) {
                if (wheelClosing) return;
                handleMenuLongClick(key);
            }

            @Override public void onSwipeBack() {
                if (wheelClosing) return;
                activity.onBackPressed();
            }

            @Override public void onCancel() {
                //测34：中间 X 是「关闭菜单」而非退出应用——只结束菜单页回到来源页，不走 onBackPressed 的双击退出流程。
                dismissWheelThen(() -> {
                    if (!activity.isFinishing()) activity.finish();
                });
            }
        });
        bindWheelPage();
        // View 默认围绕布局中心缩放。布局前保持可见，避免尚未测量时留下透明轮盘。
        int duration = DesignTokens.duration(280);
        if (duration == 0) return;
        wheelMenu.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                 int oldL, int oldT, int oldR, int oldB) {
                v.removeOnLayoutChangeListener(this);
                if (wheelClosing || isFinishing() || isDestroyed() || r <= l || b <= t) return;
                v.setAlpha(0f);
                v.setScaleX(.5f);
                v.setScaleY(.5f);
                v.animate().withLayer().alpha(1f).scaleX(1f).scaleY(1f)
                        .setListener(new android.animation.AnimatorListenerAdapter() {
                            @Override public void onAnimationEnd(android.animation.Animator animation) {
                                // cancel() 也会触发 end；正常中断后恢复可见，快速跳转由退场接管。
                                v.animate().setListener(null);
                                if (wheelClosing) return;
                                v.setAlpha(1f);
                                v.setScaleX(1f);
                                v.setScaleY(1f);
                            }
                        })
                        .setDuration(duration)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                        .start();
            }
        });
    }

    /**
     * 轮盘收起：向屏幕中心缩小 + 淡出（scale 1→0.5、pivot 居中），播完再执行跳转或关闭。
     * 不再有右滑退出；关闭与跳转统一走这个中心收缩动画。
     * 仅在 qookie 轮盘模式下生效；普通菜单直接执行原动作。
     */
    private void dismissWheelThen(Runnable action) {
        if (wheelMenu == null) {
            action.run();
            return;
        }
        if (wheelClosing) return;
        wheelClosing = true;
        wheelMenu.animate().cancel();
        if (DesignTokens.duration(180) == 0 || !wheelMenu.isLaidOut()) {
            action.run();
            return;
        }
        wheelMenu.animate().withLayer()
                .alpha(0f)
                .scaleX(0.5f)
                .scaleY(0.5f)
                .setStartDelay(DesignTokens.duration(70))
                .setDuration(DesignTokens.duration(180))
                .setInterpolator(new android.view.animation.AccelerateInterpolator(1.5f))
                .withEndAction(() -> {
                    if (!isFinishing() && !isDestroyed()) action.run();
                })
                .start();
    }

    /**
     * 把当前页面（打开菜单时携带的 from）对应按钮高亮，并在必要时翻到它所在的分页。
     * 无 from / from 不在菜单列表里时不高亮，停在第一页。
     */
    private void applyHighlightPage() {
        if (wheelMenu == null || wheelKeys == null) return;
        if (from == null || !wheelKeys.contains(from)) {
            wheelMenu.setHighlightedKey(null);
            wheelPage = 0;
            return;
        }
        wheelMenu.setHighlightedKey(from);
        int pages = QookieWheelPaging.pageCount(wheelKeys.size());
        if (pages <= 1) {
            wheelPage = 0;
        } else {
            int idx = wheelKeys.indexOf(from);
            wheelPage = QookieWheelPaging.clampPage(idx / QookieWheelPaging.PER_PAGE, pages);
        }
    }

    /**
     * 把当前页的菜单键喂给环形菜单（含分页翻页键）。
     *
     * <p>槽位布局见 {@link QookieWheelPaging}：0 号正上是「上翻」、4 号正下是「下翻」，
     * 其余 6 格放内容。两个翻页键常驻（单页时整块翻页键都不放），页码由纯函数夹住，
     * 循环翻页保证每页双向可达。空槽位不画按钮，见 WheelMenuView 的空项跳过逻辑。
     */
    private void bindWheelPage() {
        if (wheelMenu == null || wheelKeys == null) return;
        int total = wheelKeys.size();
        int pages = QookieWheelPaging.pageCount(total);
        wheelPage = QookieWheelPaging.clampPage(wheelPage, pages);
        java.util.List<WheelMenuView.WheelItem> items = new ArrayList<>();
        if (pages == 1) {
            //单页：不占翻页槽，8 个位置全部给内容（也顺带保留 >6 项时的紧凑排布）
            for (String k : wheelKeys) items.add(wheelItem(k));
            wheelMenu.setItems(items);
            return;
        }
        int[] indices = QookieWheelPaging.contentIndices(wheelPage, total);
        for (int slot = 0; slot < QookieWheelPaging.SLOTS; slot++) {
            if (slot == QookieWheelPaging.PREV_SLOT) {
                items.add(new WheelMenuView.WheelItem("__prev", "上翻", menuIconRes("__prev")));
                continue;
            }
            if (slot == QookieWheelPaging.NEXT_SLOT) {
                items.add(new WheelMenuView.WheelItem("__next", "下翻", menuIconRes("__next")));
                continue;
            }
            String key = null;
            for (int i = 0; i < QookieWheelPaging.CONTENT_SLOTS.length; i++) {
                if (QookieWheelPaging.CONTENT_SLOTS[i] != slot) continue;
                if (i < indices.length) key = wheelKeys.get(indices[i]);
                break;
            }
            //空槽位：key 与图标都为空的占位，WheelMenuView 直接跳过不画，也不会命中
            items.add(key != null ? wheelItem(key) : new WheelMenuView.WheelItem("", "", 0));
        }
        wheelMenu.setItems(items);
    }

    /** 构造轮盘菜单项：动态/消息带上当前未读数，显示红点角标。 */
    private WheelMenuView.WheelItem wheelItem(String key) {
        int badge = 0;
        if ("dynamic".equals(key)) badge = SharedPreferencesUtil.getInt(SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, 0);
        else if ("message".equals(key)) badge = MessageApi.getMenuUnreadCount();
        else if ("announcement".equals(key)
                && HiwearAnnouncementManager.hasUnreadMinorNotice()) badge = 1;
        return new WheelMenuView.WheelItem(key, wheelLabel(key), menuIconRes(key), badge);
    }

    private String wheelLabel(String key) {
        if ("exit".equals(key)) return "退出";
        if ("login".equals(key)) return "登录";
        if (MORE_MENU_KEY.equals(key)) return getString(R.string.menu_sections_more);
        String full = Objects.requireNonNull(btnNames.get(key)).first;
        return qookieShortLabel(key, full);
    }

    /**
     * qookie 菜单专用简称：仅改 qookie 轮盘/网格菜单显示文字，不动 btnNames 全局 map
     * （排序设置页/Splash/传统按钮菜单仍用全名）。名称缩短后在按钮外缘显示不溢出/重叠。
     */
    public static String qookieShortLabel(String key, String full) {
        if ("ranking".equals(key)) return "总排";
        if ("short_video".equals(key)) return "短片";
        if ("precious".equals(key)) return "必刷";
        if ("follow_videos".equals(key)) return "追更";
        return full;
    }

    private void updateLegacyMessageBadge(int count) {
        String label = Objects.requireNonNull(btnNames.get("message")).first;
        if (count <= 0) {
            messageButton.setText(label);
            return;
        }
        int dotPosition = label.length() + 1;
        SpannableString withBadge = new SpannableString(label + " ● " + count);
        withBadge.setSpan(new ForegroundColorSpan(ThemeManager.getUnreadIndicator()), dotPosition,
                dotPosition + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        messageButton.setText(withBadge);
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
    /** 供 qookie 快捷面板复用：菜单键 → 图标（只引用 R 常量，static 安全）。 */
    public static int menuIconRes(String key) {
        switch (key) {
            case "recommend":
                return R.drawable.icon_home;
            case "bangumi":
                return R.drawable.icon_bangumi;
            case "music":
                return R.drawable.icon_menu_music;
            case "movie":
                return R.drawable.icon_menu_media_film;
            case "short_video":
                return R.drawable.icon_menu_media_short;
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
            case "follow_videos":
                return R.drawable.icon_menu_media_follow;
            case "myspace":
            case "login":
                return R.drawable.icon_person;
            case "message":
                return R.drawable.icon_reply;
            case "announcement":
                return R.drawable.icon_announcement;
            case "local":
                return R.drawable.icon_download;
            case "settings":
                return R.drawable.icon_setting;
            case "exit":
                return R.drawable.icon_logout;
            case "__next":
                return R.drawable.arrow_down;
            case "__prev":
                return R.drawable.arrow_up;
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
            //双击返回退出也必须清整栈：只 super.onBackPressed() 会 finish 菜单本身，
            //把下面压着的旧浏览页露出来（"退出后回到上一次菜单页"的根因之一）。
            doExit();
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
        //先还原静音起播留下的系统媒体音量：下面 finishAffinity 后紧接 killProcess，
        //播放页的 onDestroy 未必来得及跑，不在这里还原就会把整机媒体音量留在 0
        try {
            com.RobinNotBad.BiliClient.util.MediaVolumeRestorer.restoreIfPending(this);
        } catch (Throwable ignored) {
        }
        //先清恢复栈：主动退出来不及执行 onDestroy，不清的话下次冷启动会重建退出前的页面链
        ResumePageUtil.clear();
        //再清整个任务栈：此前只 finish 一个 InstanceActivity 再 killProcess，任务栈里
        //残留的旧浏览页会被系统保存，下次从最近任务/桌面图标回来就"回到上一次菜单前的页面"。
        //finishAffinity() 把本任务所有 Activity 一并结束，配合 killProcess 才是干净退出。
        try {
            finishAffinity();
        } catch (Throwable ignored) {
            //极端机型上 finishAffinity 可能抛，兜底还是走 killProcess
        }
        Process.killProcess(Process.myPid());
    }

    private void killAndJump(String name) {
        if (MORE_MENU_KEY.equals(name)) {
            boolean signedIn = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) != 0;
            ArrayList<String> choices = new ArrayList<>();
            for (String key : hiddenMenuKeys) {
                if (MenuVisibility.allowed(key, signedIn)) choices.add(key);
            }
            if (choices.isEmpty()) return;
            String[] labels = new String[choices.size()];
            for (int i = 0; i < labels.length; i++) labels[i] = wheelLabel(choices.get(i));
            new AdaptiveDialog.Builder(this)
                    .setTitle(R.string.menu_sections_more)
                    .setItems(labels, (dialog, which) -> {
                        String key = choices.get(which);
                        if (MenuVisibility.allowed(key, SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) != 0))
                            killAndJump(key);
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        if ("exit".equals(name)) {
            confirmExit();
            return;
        }
        if (btnNames.containsKey(name)) {
            if (!MenuVisibility.allowed(name, SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) != 0))
                return;
            Class<? extends InstanceActivity> target = Objects.requireNonNull(btnNames.get(name)).second;
            InstanceActivity top = BiliTerminal.getInstanceActivityOnTop();
            //只有「点的正是菜单打开时所在的那一页，且那一页真的还活着」才只关菜单回旧页。
            //页面若已 self-finish（如短视频页 exitToMenu），instance 会是已销毁对象或另一页：
            //此时必须按普通跳转处理，否则只 finish 菜单 → 任务栈为空 → 用户看到应用直接退出。
            boolean canReturnToExisting = Objects.equals(name, from)
                    && top != null && !top.isDestroyed() && target.isInstance(top);

            //刷新逻辑（1.4.5，偏好设置「进入页面自动刷新」，默认开）：
            //关掉时，回到浏览类页面要复用还在栈里的旧实例，不 finish 重建——这样列表数据、
            //滚动位置原样保留，之前看到的结果不会被重新请求刷掉。动态、消息页属于白名单：
            //它们本就需要实时更新，始终走下面的重建/刷新路径。
            boolean autoRefresh = com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.getBoolean(
                    com.RobinNotBad.BiliClient.util.SharedPreferencesUtil.AUTO_REFRESH_ON_ENTER, true);
            boolean isLivePage = "dynamic".equals(name) || "message".equals(name);
            if (!canReturnToExisting && !autoRefresh && !isLivePage
                    && top != null && !top.isDestroyed()) {
                //复用旧页：只关菜单，把 from 页重新带到前台。
                //由于菜单里点的是别的入口，这里无法只靠 instance（它只存一个）判断目标是否还活着；
                //用 REORDER_TO_FRONT 把目标 Activity 从栈里捞回前台（存在则复用、不存在则新建），
                //并且绝不 finish 当前旧页，避免它的数据被销毁。
                Intent reuse = new Intent();
                reuse.setClass(MenuActivity.this, target);
                reuse.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                reuse.putExtra("from", name);
                startActivity(reuse);
                finish();
                return;
            }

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

    private List<String> parseSortConf(String sortConf) {
        return MenuVisibility.sortedKeys(sortConf, btnNames.keySet());
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) finish();
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void finish() {
        super.finish();
        //qookie 轮盘：进场/退场都由轮盘自身的中心缩放动画负责，禁用系统窗口转场，
        //否则关闭菜单、跳转目标页时仍会叠加滑动切入/切出动画（用户反馈"还有"）。
        //标准菜单（wheelMenu==null）保持系统默认转场不变。
        if (wheelMenu != null) overridePendingTransition(0, 0);
    }
}

