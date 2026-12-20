package com.RobinNotBad.BiliClient.activity.live;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.ImageViewerActivity;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingPlayerChooseActivity;
import com.RobinNotBad.BiliClient.adapter.user.UpListAdapter;
import com.RobinNotBad.BiliClient.adapter.video.MediaEpisodeAdapter;
import com.RobinNotBad.BiliClient.api.LiveApi;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.model.Bangumi;
import com.RobinNotBad.BiliClient.model.LivePlayInfo;
import com.RobinNotBad.BiliClient.model.LiveRoom;
import com.RobinNotBad.BiliClient.model.LiveRoutes;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.AnimationUtils;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.bumptech.glide.Glide;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public class LiveInfoActivity extends BaseActivity {
    //沉浸式页面：顶栏不挂「渐隐黑」页头遮罩（BaseActivity 全局开关的排除项）
    @Override
    protected boolean titlebarFadeEnabled() {
        return false;
    }

    private long room_id;
    private LiveRoom room;
    private boolean desc_expand = false, tags_expand = false;

    //页面内容完全由 intent 的 room_id 决定，冷启动可恢复
    @Override
    public boolean isRestorablePage() {
        return true;
    }

    private RecyclerView host_list;
    private int selectedHost = 0;
    private MediaEpisodeAdapter hostAdapter;
    private List<String> liveRoutes = new ArrayList<>();
    private int qualityRequest;

    @SuppressLint("SetTextI18n")
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        room_id = getIntent().getLongExtra("room_id", 0);
        if (room_id == 0) {
            finish();
            return;
        }

        asyncInflate(R.layout.activity_live_info, (layoutView, id) -> {
            ImageView loading = findViewById(R.id.loading);
            View scrollView = findViewById(R.id.scrollView);
            ImageView cover = findViewById(R.id.img_cover);
            TextView title = findViewById(R.id.text_title);
            RecyclerView up_recyclerView = findViewById(R.id.up_recyclerView);
            TextView viewsCount = findViewById(R.id.viewCount);
            MaterialButton play = findViewById(R.id.play);
            TextView durationText = findViewById(R.id.durationText);
            TextView idText = findViewById(R.id.idText);
            TextView tags = findViewById(R.id.tags);
            TextView description = findViewById(R.id.description);
            TextView areaText = findViewById(R.id.areaText);
            TextView attentionText = findViewById(R.id.attentionText);
            TextView liveStatusText = findViewById(R.id.liveStatusText);
            View guardRank = findViewById(R.id.live_guard_rank);
            host_list = findViewById(R.id.host_list);
            RecyclerView quality_list = findViewById(R.id.quality_list);

            AnimationUtils.crossFade(loading, scrollView);
            TerminalContext.getInstance().getLiveInfoByRoomId(room_id).observe(this, (liveInfoResult) -> liveInfoResult.onSuccess((liveInfo) -> {
                if (!ToolsUtil.isHostAlive(this)) return;   //页面已销毁：回调里再动 View 会把 Glide 的"destroyed activity"异常带出来
                room = liveInfo.getLiveRoom();
                UserInfo userInfo = liveInfo.getUserInfo();
                liveRoutes = LiveRoutes.from(liveInfo.getLivePlayInfo());

                GlideUtil.requestCover(cover, room.user_cover, R.mipmap.placeholder);

                cover.setOnClickListener((view) -> startActivity(new Intent(view.getContext(), ImageViewerActivity.class).putExtra("imageList", new ArrayList<>(java.util.Collections.singletonList(room.user_cover)))));

                title.setText(StringUtil.removeHtml(room.title));

                ArrayList<UserInfo> upList = new ArrayList<>();
                if (userInfo != null) {
                    UserInfo displayUserInfo = new UserInfo(userInfo.mid, userInfo.name, userInfo.avatar, "主播", 0, 0, 6, false, "", 0, "", 0);
//                            displayUserInfo.vip_nickname_color = userInfo.vip_nickname_color;
                    upList.add(displayUserInfo);
                }
                UpListAdapter upListAdapter = new UpListAdapter(this, upList);
                up_recyclerView.setHasFixedSize(true);
                up_recyclerView.setLayoutManager(new CustomLinearManager(this));
                up_recyclerView.setAdapter(upListAdapter);

                viewsCount.setText(StringUtil.toWan(room.online) + "人观看");
                durationText.setText("直播开始于" + room.liveTime);

                idText.setText("房间号: " + room_id + (room.short_id > 0 ? " (短号: " + room.short_id + ")" : ""));
                tags.setText("标签：" + room.tags);

                tags.setOnClickListener(view1 -> {
                    if (tags_expand) tags.setMaxLines(1);
                    else tags.setMaxLines(233);
                    tags_expand = !tags_expand;
                });
                
                areaText.setText("分区: " + (room.area_parent_name != null ? room.area_parent_name + " > " : "") + (room.area_name != null ? room.area_name : ""));
                attentionText.setText("关注数: " + StringUtil.toWan(room.attention));
                
                String statusStr;
                if (room.live_status == 0) {
                    statusStr = "未开播";
                } else if (room.live_status == 1) {
                    statusStr = "直播中";
                } else if (room.live_status == 2) {
                    statusStr = "轮播中";
                } else {
                    statusStr = "未知";
                }
                liveStatusText.setText("直播状态: " + statusStr);

                final long anchorId = room.uid > 0 ? room.uid : userInfo == null ? 0 : userInfo.mid;
                final long canonicalRoomId = room.roomid > 0 ? room.roomid : room_id;
                guardRank.setVisibility(anchorId > 0 && canonicalRoomId > 0 ? View.VISIBLE : View.GONE);
                guardRank.setOnClickListener(view -> startActivity(
                        LiveGuardRankActivity.newIntent(this, canonicalRoomId, anchorId)));
                
                StringUtil.setCopy(idText, tags, title);

                description.setText(StringUtil.removeHtml(StringUtil.htmlToString(room.description)));
                description.setOnClickListener(view1 -> {
                    if (desc_expand) description.setMaxLines(3);
                    else description.setMaxLines(512);
                    desc_expand = !desc_expand;
                });
                play.setOnClickListener(view -> {
                    ArrayList<String> ordered = LiveRoutes.selectedFirst(liveRoutes, selectedHost);
                    if (ordered.isEmpty()) return;
                    PlayerData playerData = new PlayerData(PlayerData.TYPE_LIVE);
                    playerData.videoUrl = ordered.get(0);
                    playerData.videoUrls = ordered;
                    playerData.title = "直播·" + room.title;
                    playerData.aid = room_id;
                    playerData.mid = SharedPreferencesUtil.getLong("mid", 0);
                    try {
                        startActivity(PlayerApi.jumpToPlayer(playerData));
                    } catch (ActivityNotFoundException e) {
                        MsgUtil.showMsg("没有找到播放器，请检查是否安装");
                    } catch (Exception e) {
                        MsgUtil.err(e);
                    }
                });
                play.setOnLongClickListener(view -> {
                    if (!SharedPreferencesUtil.getString("player", "null").equals("terminalPlayer"))
                        MsgUtil.showMsgLong("若无法播放请更换为内置播放器");
                    Intent intent = new Intent();
                    intent.setClass(this, SettingPlayerChooseActivity.class);
                    startActivity(intent);
                    return true;
                });
                if (liveRoutes.isEmpty()) {
                    MsgUtil.showMsg(room.live_status == 0 ? "直播已结束" : "暂无可用直播线路");
                    play.setVisibility(View.GONE);
                } else {
                    //清晰度选择
                    MediaEpisodeAdapter qualityAdapter = new MediaEpisodeAdapter();
                    ArrayList<Bangumi.Episode> qualityList = new ArrayList<>();
                    final int[] loadedQuality = {0};
                    qualityAdapter.setOnItemClickListener(index -> {
                        int request = ++qualityRequest;
                        int qn = (int) qualityList.get(index).id;
                        play.setEnabled(false);
                        CenterThreadPool.run(() -> {
                            List<String> fetched;
                            try {
                                LivePlayInfo info = LiveApi.getRoomPlayInfo(room_id, qn);
                                fetched = LiveRoutes.from(info);
                            } catch (Exception e) {
                                fetched = java.util.Collections.emptyList();
                            }
                            final List<String> routes = fetched;
                            runOnUiThread(() -> {
                                if (!ToolsUtil.isHostAlive(this) || request != qualityRequest) return;
                                if (routes.isEmpty()) {
                                    qualityAdapter.setSelectedItemIndex(loadedQuality[0]);
                                    MsgUtil.showMsg("无法获取该画质，已保留原线路");
                                } else {
                                    liveRoutes = routes;
                                    loadedQuality[0] = index;
                                    refresh_host_list();
                                }
                                play.setEnabled(true);
                            });
                        });
                    });
                    for (Map.Entry<String, Integer> entry : LiveApi.QualityMap.entrySet()) {
                        Bangumi.Episode episode = new Bangumi.Episode();
                        episode.id = entry.getValue();
                        episode.title = entry.getKey();
                        qualityList.add(episode);
                    }
                    qualityAdapter.setData(qualityList);
                    quality_list.setLayoutManager(new CustomLinearManager(this, LinearLayoutManager.HORIZONTAL, false));
                    quality_list.setAdapter(qualityAdapter);
                    qualityAdapter.setSelectedItemIndex(0);

                    //路线选择
                    hostAdapter = new MediaEpisodeAdapter();
                    hostAdapter.setOnItemClickListener(i -> selectedHost = i);
                    hostAdapter.setData(new ArrayList<>());
                    host_list.setLayoutManager(new CustomLinearManager(this, LinearLayoutManager.HORIZONTAL, false));
                    runOnUiThread(() -> host_list.setAdapter(hostAdapter));
                    refresh_host_list();

                    runOnUiThread(() -> {
                        scrollView.setFocusable(true);
                        scrollView.setFocusableInTouchMode(true);
                        scrollView.requestFocus();
                    });
                }
                if (!SharedPreferencesUtil.getString("player", "null").equals("terminalPlayer"))
                    MsgUtil.showMsgLong("直播可能只有内置播放器可以正常播放");

            }).onFailure((e) -> {
                //页面随即 finish，不再注册延迟报错——此前 1 分钟后的 MsgUtil.err 会从一个已死的页面弹出
                runOnUiThread(() -> MsgUtil.showMsg("直播不存在"));
                finish();
            }));
        });
    }

    private void refresh_host_list() {
        ArrayList<Bangumi.Episode> hostList = new ArrayList<>();
        for (int i = 0; i < liveRoutes.size(); i++) {
            Bangumi.Episode episode = new Bangumi.Episode();
            episode.id = i;
            episode.title = "路线" + (i + 1);
            hostList.add(episode);
        }
        hostAdapter.setData(hostList);
        selectedHost = LiveRoutes.defaultIndex(liveRoutes, NetWorkUtil::isBilibiliHost);
        hostAdapter.setSelectedItemIndex(selectedHost);
    }

    @Override
    protected void onDestroy() {
        TerminalContext.getInstance().leaveDetailPage();
        super.onDestroy();
    }
}
