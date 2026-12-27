package com.RobinNotBad.BiliClient.activity.announcement;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshMainActivity;
import com.RobinNotBad.BiliClient.adapter.HiwearAnnouncementAdapter;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.HiwearAnnouncementManager;
import com.RobinNotBad.BiliClient.util.HiwearAuth;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 公告列表页：展示 HiWear 公告主题帖里白名单作者的公告历史（最新在前），
 * 未读的公告带「未读」标记，点击查看详情后标为已读。
 * 在列表上向左滑动进入「我的」页（HiWear 登录、账号资料、退出登录）。
 */
public class HiwearAnnouncementListActivity extends RefreshMainActivity {

    private final List<HiwearAnnouncement> announcements = new ArrayList<>();
    private HiwearAnnouncementAdapter adapter;
    private boolean loading;
    /** 自动检查/其他页面正在请求公告（单飞行忙）时，列表加载稍候自动重试，不直接报失败。 */
    private static final int MAX_BUSY_RETRIES = 6;
    private static final long BUSY_RETRY_DELAY_MS = 1000L;
    private final Handler loadHandler = new Handler(Looper.getMainLooper());
    private int busyRetries;

    /** 左滑进入「我的」页的手势状态：从按下到判定期间追踪，判定为滚动后放弃。 */
    private float swipeStartX, swipeStartY;
    private boolean swipeTracking, swipeHandled, swipeAllowed;
    private int swipeMinX, swipeMaxY, swipeCancelY;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 菜单跳转会关闭原页面。只有从子页进入才可直接 finish。
        if ("announcement".equals(getIntent().getStringExtra("from")) || isTaskRoot()) {
            setMenuClick();
        } else {
            setTopbarExit();
            TextView title = findViewById(R.id.pageName);
            title.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.arrow_back, 0, 0, 0);
        }
        setPageName("公告");

        swipeMinX = ToolsUtil.dp2px(72);
        swipeMaxY = ToolsUtil.dp2px(48);
        swipeCancelY = ToolsUtil.dp2px(24);

        adapter = new HiwearAnnouncementAdapter(this, announcements, this::openAnnouncement);
        setAdapter(adapter);
        setOnRefreshListener(this::loadAnnouncements);
        loadAnnouncements();
        maybePromptHiwearLogin();
    }

    /** 第一次进入公告页时弹窗询问是否登录 HiWear（只问一次，选「暂不」也不再重复打扰）。 */
    private void maybePromptHiwearLogin() {
        if (!HiwearAuth.shouldPromptLoginOnFirstVisit()) return;
        HiwearAuth.markLoginPromptShown();
        new AdaptiveDialog.Builder(this)
                .setTitle("登录 HiWear")
                .setMessage("登录 HiWear 后可以给公告点赞，还能下载需要账号权限的附件。是否现在登录？")
                .setPositiveButton("去登录", (dialog, which) ->
                        startActivity(new Intent(this, HiwearProfileActivity.class)))
                .setNegativeButton("暂不", null)
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 弹窗/详情页可能改了已读状态或点赞状态，回来时刷新列表标记
        if (adapter != null) {
            adapter.setReadKeys(HiwearAnnouncementManager.readKeys());
            updateTitle();
        }
    }

    /**
     * 左滑进入「我的」页：横向位移够大且纵向几乎没动才算左滑，
     * 纵向滚动中途立刻放弃追踪，避免列表滚动时误触发。
     */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            // 新手势开始：上一轮若因系统吞掉 UP/CANCEL 残留了 handled，这里必须复位
            swipeHandled = false;
            swipeStartX = ev.getX();
            swipeStartY = ev.getY();
            // qookie 快捷面板展开时本页不抢手势，让基类先处理面板外左滑/收起
            boolean fromRightEdge = ev.getX() >= getResources().getDisplayMetrics().widthPixels * 0.80f;
            swipeAllowed = !isQuickPanelShowing();
            if (swipeAllowed && fromRightEdge && SharedPreferencesUtil.getBoolean(
                    SharedPreferencesUtil.QOOKIE_QUICK_ENABLE, false)) {
                swipeAllowed = false;
            }
            swipeTracking = swipeAllowed;
        }
        if (swipeHandled) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) swipeHandled = false;
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE && swipeTracking && swipeAllowed) {
            float dx = swipeStartX - ev.getX(); // 向左滑为正
            float dy = Math.abs(ev.getY() - swipeStartY);
            if (dx > swipeMinX && dy < swipeMaxY && dx > dy * 1.5f) {
                swipeTracking = false;
                swipeHandled = true;
                // 已收到 DOWN 的列表/卡片需要一次 CANCEL 才会清掉按下态，不能直接吞后续事件
                MotionEvent cancel = MotionEvent.obtain(ev);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                openProfile();
                return true;
            }
            if (dy > swipeCancelY) swipeTracking = false;
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            swipeTracking = false;
        }
        return super.dispatchTouchEvent(ev);
    }

    /** 左滑打开「我的」页。 */
    private void openProfile() {
        startActivity(new Intent(this, HiwearProfileActivity.class));
    }

    private void loadAnnouncements() {
        if (loading) return;
        loading = true;
        setRefreshing(true);
        CenterThreadPool.run(() -> {
            try {
                // 只展示适用于当前安装版本的公告；不匹配的版本范围直接不显示。
                List<HiwearAnnouncement> list = com.RobinNotBad.BiliClient.util.HiwearAnnouncementScope
                        .filterInstalled(HiwearAnnouncementApi.fetchAnnouncements());
                HiwearAnnouncementManager.recordFetchSuccess();
                HiwearAnnouncementManager.syncMinorNotices(list);
                runOnUiThread(() -> {
                    loading = false;
                    busyRetries = 0;
                    if (isFinishing() || isDestroyed()) return;
                    announcements.clear();
                    announcements.addAll(list);
                    adapter.setReadKeys(HiwearAnnouncementManager.readKeys());
                    updateTitle();
                    setRefreshing(false);
                    if (announcements.isEmpty()) showEmptyView("暂无公告");
                    else hideEmptyView();
                });
            } catch (Exception e) {
                if (HiwearAnnouncementApi.isBusyError(e) && busyRetries < MAX_BUSY_RETRIES) {
                    // 自动检查（菜单/推荐页前台触发）正在拉公告：等它结束再加载，不算失败也不弹提示
                    busyRetries++;
                    loadHandler.postDelayed(() -> {
                        loading = false;
                        if (isFinishing() || isDestroyed()) return;
                        loadAnnouncements();
                    }, BUSY_RETRY_DELAY_MS);
                    return;
                }
                Logu.e("announcement", "公告列表加载失败：" + e);
                runOnUiThread(() -> {
                    loading = false;
                    busyRetries = 0;
                    if (isFinishing() || isDestroyed()) return;
                    setRefreshing(false);
                    if (announcements.isEmpty()) {
                        String hint = "公告加载失败，下拉重试";
                        if (!HiwearAnnouncementManager.autoCheckEnabled()) {
                            hint += "\n自动检查已暂停，可在 设置 > 通知与后台 重新开启";
                        }
                        showEmptyView(hint);
                    }
                    else MsgUtil.showMsg("公告加载失败，请稍后重试");
                });
            }
        });
    }

    private void openAnnouncement(HiwearAnnouncement announcement) {
        if (announcement == null) return;
        HiwearAnnouncementManager.markReadIfEligible(announcement);
        adapter.setReadKeys(HiwearAnnouncementManager.readKeys());
        updateTitle();
        // 详情页携带当前已过滤列表，用于左右翻阅上一条/下一条。
        int index = announcements.indexOf(announcement);
        MsgUtil.showText(announcement, new ArrayList<>(announcements), index);
    }

    private void updateTitle() {
        Set<String> readKeys = HiwearAnnouncementManager.readKeys();
        int unread = 0;
        for (HiwearAnnouncement item : announcements) {
            if (HiwearAnnouncementManager.isBadgeEligible(item)
                    && !readKeys.contains(item.readKey())) unread++;
        }
        setPageName(unread > 0 ? "公告（" + unread + " 条未读）" : "公告");
    }
}
