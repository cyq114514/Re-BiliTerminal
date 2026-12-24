package com.RobinNotBad.BiliClient.activity.announcement;

import android.os.Bundle;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshMainActivity;
import com.RobinNotBad.BiliClient.adapter.HiwearAnnouncementAdapter;
import com.RobinNotBad.BiliClient.api.HiwearAnnouncementApi;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.HiwearAnnouncementManager;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 公告页：展示 HiWear 公告主题帖里白名单作者的公告历史（最新在前），
 * 未读的公告带「未读」标记，点击查看详情后标为已读。
 */
public class HiwearAnnouncementActivity extends RefreshMainActivity {

    private final List<HiwearAnnouncement> announcements = new ArrayList<>();
    private HiwearAnnouncementAdapter adapter;
    private boolean loading;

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

        adapter = new HiwearAnnouncementAdapter(this, announcements, this::openAnnouncement);
        setAdapter(adapter);
        setOnRefreshListener(this::loadAnnouncements);
        loadAnnouncements();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 弹窗或详情页可能改了已读状态，回来时刷新标记
        if (adapter != null) {
            adapter.setReadKeys(HiwearAnnouncementManager.readKeys());
            updateTitle();
        }
    }

    private void loadAnnouncements() {
        if (loading) return;
        loading = true;
        setRefreshing(true);
        CenterThreadPool.run(() -> {
            try {
                List<HiwearAnnouncement> list = HiwearAnnouncementApi.fetchAnnouncements();
                HiwearAnnouncementManager.recordFetchSuccess();
                runOnUiThread(() -> {
                    loading = false;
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
                Logu.e("announcement", "公告列表加载失败：" + e);
                runOnUiThread(() -> {
                    loading = false;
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
        HiwearAnnouncementManager.markRead(announcement);
        adapter.setReadKeys(HiwearAnnouncementManager.readKeys());
        updateTitle();
        MsgUtil.showText(announcement.displayTitle(), announcement.toDetailText(), announcement.attachments);
    }

    private void updateTitle() {
        Set<String> readKeys = HiwearAnnouncementManager.readKeys();
        int unread = 0;
        for (HiwearAnnouncement item : announcements) {
            if (item != null && !readKeys.contains(item.readKey())) unread++;
        }
        setPageName(unread > 0 ? "公告（" + unread + " 条未读）" : "公告");
    }
}
