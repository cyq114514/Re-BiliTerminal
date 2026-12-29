package com.RobinNotBad.BiliClient.activity.dynamic;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.base.RefreshMainActivity;
import com.RobinNotBad.BiliClient.adapter.dynamic.DynamicAdapter;
import com.RobinNotBad.BiliClient.adapter.dynamic.DynamicHolder;
import com.RobinNotBad.BiliClient.api.DynamicApi;
import com.RobinNotBad.BiliClient.api.EmoteApi;
import com.RobinNotBad.BiliClient.helper.TutorialHelper;
import com.RobinNotBad.BiliClient.model.Dynamic;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONObject;

//动态页面
//2023-09-17

public class DynamicActivity extends RefreshMainActivity {

    private ArrayList<Dynamic> dynamicList;
    private DynamicAdapter dynamicAdapter;
    private List<DynamicApi.UpInfo> recentUpList;
    private long offset = 0;
    //代际守卫：刷新时自增，在途的加载更多请求凭代际整体作废（含 offset 回写），
    //否则切类型/刷新期间旧请求会把旧页游标写回 offset、旧内容塞进新列表
    private int loadGeneration = 0;
    private boolean firstRefresh = true;
    private String type = "all";
    //minSdk<30 不能用 Map.of，改静态块构建
    private static final Map<String, String> typeNameMap = new HashMap<>() {{
        put("全部", "all");
        put("视频投稿", "video");
        put("追番", "pgc");
        put("专栏", "article");
    }};

    /**话题页（TopicDynamicActivity）复用本页框架时开启：隐藏发动态入口与UP列表*/
    public boolean isTopicMode() {
        return false;
    }

    /**列表前的占位头部数量（发动态入口+UP列表），Adapter与插入/删除偏移都依赖它*/
    public int headerCount() {
        return isTopicMode() ? 0 : (showRecentUp() ? 2 : 1);
    }

    /**分页数据拉取钩子，话题页覆写为按话题名拉流*/
    protected long fetchPage(List<Dynamic> out, long offset, String type) throws Exception {
        return DynamicApi.getDynamicList(out, offset, 0, type);
    }
    public final ActivityResultLauncher<Intent> selectTypeLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), (result) -> {
        int code = result.getResultCode();
        Intent data = result.getData();
        if (code == RESULT_OK && data != null && data.getStringExtra("item") != null) {
            String type = typeNameMap.get(data.getStringExtra("item"));
            if (type != null) {
                if (isRefreshing) {
                    MsgUtil.showMsg("还在加载中OvO");
                } else {
                    this.type = type;
                    setRefreshing(true);
                    refreshDynamic(true);
                }
            }
        }
    });

    public ActivityResultLauncher<Intent> writeDynamicLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), (result) -> {
        int code = result.getResultCode();
        Intent data = result.getData();
        if (code == RESULT_OK && data != null) {
            String text = data.getStringExtra("text");
            String picsJson = data.getStringExtra("pics");
            String optionsJson = data.getStringExtra("options");
            CenterThreadPool.run(() -> {
                try {
                    long dynId;
                    Map<String, Long> atUids = new HashMap<>();
                    Pattern pattern = Pattern.compile("@(\\S+)\\s");
                    Matcher matcher = pattern.matcher(text);
                    while (matcher.find()) {
                        String matchedString = matcher.group(1);
                        long uid;
                        if ((uid = DynamicApi.mentionAtFindUser(matchedString)) != -1) {
                            atUids.put(matchedString, uid);
                        }
                    }
                    JSONArray pics = null;
                    if (picsJson != null && !picsJson.isEmpty()) {
                        pics = new JSONArray(picsJson);
                    }
                    JSONObject option = null;
                    if (optionsJson != null && !optionsJson.isEmpty()) {
                        option = new JSONObject(optionsJson);
                    }
                    Set<String> emoteTexts = EmoteApi.getEmoteTexts(EmoteApi.BUSINESS_DYNAMIC);
                    boolean hasPics = pics != null && pics.length() > 0;
                    if (hasPics) {
                        dynId = DynamicApi.publishImageContent(text, atUids, pics, option, emoteTexts);
                    } else if (atUids.isEmpty() && option == null) {
                        dynId = DynamicApi.publishTextContent(text);
                    } else {
                        dynId = DynamicApi.publishTextContent(text, atUids, option, emoteTexts);
                    }
                    if (!(dynId == -1)) {
                        runOnUiThread(() -> MsgUtil.showMsg("发送成功~"));
                        CenterThreadPool.run(() -> {
                            try {
                                Dynamic dynamic = DynamicApi.getDynamic(dynId);
                                runOnUiThread(() -> {
                                    dynamicList.add(0, dynamic);   //list 突变与 Adapter 通知必须在同一线程
                                    if (type.equals("all")) {
                                        dynamicAdapter.notifyItemInserted(0);
                                        dynamicAdapter.notifyItemRangeChanged(0, dynamicList.size());
                                    }
                                });
                            } catch (Exception e) {
                                //发送已成功并已提示用户；回查详情仅用于在列表即时插入新动态，
                                //B站 detail 接口对新发动态有同步延迟，此时回查常抛「数据解析错误」。
                                //这里若 MsgUtil.err(e) 会让用户误以为发送失败（用户反馈「发完动态提示解析失败」），
                                //故静默降级——列表下次刷新自然会带出这条动态，不打扰用户。
                                Log.d("DynamicActivity", "新发动态回查详情失败：" + e.getClass().getSimpleName());
                            }
                        });
                    } else {
                        runOnUiThread(() -> MsgUtil.showMsg("发送失败"));
                    }
                } catch (Exception e) {
                    runOnUiThread(() -> MsgUtil.err(e));
                }
            });
        }
    });

    /**
     * 该方法务必在Activity的onStart生命周期之前调用,否则系统底层会抛异常!!!
     *
     * @param activity
     * @return
     */
    public static ActivityResultLauncher<Intent> getRelayDynamicLauncher(BaseActivity activity) {
        return activity.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), (result) -> {
            int code = result.getResultCode();
            Intent data = result.getData();
            if (code == RESULT_OK && data != null) {
                String text = data.getStringExtra("text");
                if (TextUtils.isEmpty(text)) text = "转发动态";
                long dynamicId = data.getLongExtra("dynamicId", -1);
                //转发自动引用：SendDynamicActivity会原样回传启动时的extras
                String authorName = data.getStringExtra("forwardAuthorName");
                long authorMid = data.getLongExtra("forwardAuthorMid", 0);
                String authorContent = data.getStringExtra("forwardContentText");
                String finalText = text;
                CenterThreadPool.run(() -> {
                    try {
                        long dynId;
                        Map<String, Long> atUids = new HashMap<>();
                        Pattern pattern = Pattern.compile("@(\\S+)\\s");
                        Matcher matcher = pattern.matcher(finalText);
                        while (matcher.find()) {
                            String matchedString = matcher.group(1);
                            long uid;
                            if ((uid = DynamicApi.mentionAtFindUser(matchedString)) != -1) {
                                atUids.put(matchedString, uid);
                            }
                        }
                        Set<String> emoteTexts = EmoteApi.getEmoteTexts(EmoteApi.BUSINESS_DYNAMIC);
                        dynId = DynamicApi.relayDynamic(finalText, (atUids.isEmpty() ? null : atUids), dynamicId,
                                authorName, authorMid, authorContent, emoteTexts);
                        if (!(dynId == -1)) {
                            activity.runOnUiThread(() -> MsgUtil.showMsg("转发成功~"));
                        } else {
                            activity.runOnUiThread(() -> MsgUtil.showMsg("转发失败"));
                        }
                    } catch (Exception e) {
                        activity.runOnUiThread(() -> MsgUtil.err(e));
                    }
                });
            }
        });
    }

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        followListEnd();

        if (isTopicMode()) {
            setTopbarExit();
            android.widget.TextView title = findViewById(R.id.pageName);
            title.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.arrow_back, 0, 0, 0);
        } else {
            setMenuClick();
        }
        Log.e("debug", "进入动态页");

        //手动下拉刷新视为已读（用户反馈 2026-11-07）：刷新后清掉 UP 头像小红点
        setOnRefreshListener(() -> refreshDynamic(true));
        setOnLoadMoreListener(page -> addDynamic(type));

        if (isTopicMode()) {
            String topicName = getIntent().getStringExtra("name");
            setPageName(topicName == null ? "话题" : "#" + topicName + "#");
            refreshDynamic();
            return;
        }

        setPageName("动态");

        TutorialHelper.showTutorialList(this, R.array.tutorial_dynamic, 6);

        loadRecentUpList(false);
        refreshDynamic(false);
    }

    private void refreshDynamic() {
        refreshDynamic(false);
    }

    /**
     * @param manual 用户主动刷新（下拉/切类型）时为 true：视为已读，
     *               本次拉到的最近更新 UP 列表小红点全部清掉（用户反馈 2026-11-07）。
     *               首次进入的自动加载不算已读，保留服务端 has_update。
     */
    @SuppressLint("NotifyDataSetChanged")
    private void refreshDynamic(boolean manual) {
        Log.e("debug", "刷新");
        if (firstRefresh) {
            dynamicList = new ArrayList<>();
        } else {
            //与 addDynamic 的 offset 回写互斥：代际先自增再复位游标，旧请求的回写会被代际校验拦下
            synchronized (this) {
                loadGeneration++;
                offset = 0;
                page = 1;
                bottom = false;
            }
            dynamicList.clear();
            dynamicAdapter.notifyDataSetChanged();
        }

        loadRecentUpList(manual);
        addDynamic(type, true);
    }

    private void addDynamic(String type) {
        addDynamic(type, false);
    }

    @SuppressLint("NotifyDataSetChanged")
    private void addDynamic(String type, boolean refresh) {
        Log.e("debug", "加载下一页");
        final int myGeneration = loadGeneration;
        CenterThreadPool.run(() -> {
            try {
                List<Dynamic> list = new ArrayList<>();
                long newOffset = fetchPage(list, offset, type);
                //刷新/切类型已发生：旧页请求整体丢弃，也不回写游标
                if (myGeneration != loadGeneration) return;
                synchronized (DynamicActivity.this) {
                    //锁内复核：与 refreshDynamic 的 offset=0 复位互斥，防止过期游标后写覆盖
                    if (myGeneration != loadGeneration) return;
                    offset = newOffset;
                    bottom = (offset == -1);
                }
                runOnUiThread(() -> {
                    if (myGeneration != loadGeneration) return;
                    dynamicList.addAll(list);
                    if (firstRefresh) {
                        firstRefresh = false;
                        dynamicAdapter = new DynamicAdapter(this, dynamicList, recyclerView, recentUpList);
                        setAdapter(dynamicAdapter);
                    } else {
                        if (refresh) {
                            dynamicAdapter.notifyDataSetChanged();
                        } else {
                            dynamicAdapter.notifyItemRangeInserted(dynamicList.size() - list.size() + headerCount(), list.size());
                        }
                    }
                    // 先提交本代条目，再用真实末行判断是否展示到底提示。
                    setRefreshing(false);
                    if (refresh) {
                        SharedPreferencesUtil.putInt(SharedPreferencesUtil.DYNAMIC_UPDATE_NUM, 0);
                    }
                });

            } catch (Exception e) {
                if (myGeneration == loadGeneration) loadFail(e);
            }
        });
    }

    // ---------- UP 红点已读持久化（用户反馈 2026-11-14）----------
    //2026-11-07 的修复只清内存 has_update：切个页面再回动态页，重新拉接口时服务端仍报 true，
    //红点复活。这里把"已读"落到本地：mid -> 消除时刻。portal 接口没有每 UP 最新动态 id，
    //无法区分"消过红点"与"UP 真发了新内容"，v1 用 24h 过期兜底——消除后 24h 内不复活，
    //过期自动失效，不会永久吞掉新动态提示。取舍记录见 docs/需求-私信反馈整理2-20261114.md R1。
    private static final String KEY_UP_READ_MARKS = "dynamic_up_read_marks";
    private static final long UP_READ_TTL_MS = 24L * 60 * 60 * 1000;

    /** 记录（或刷新）一个 UP 的已读时刻；写入时顺手清掉过期项，串长度有上界 */
    private static void markUpRead(long mid) {
        if (mid <= 0) return;
        long now = System.currentTimeMillis();
        String prefix = mid + ":";
        StringBuilder sb = new StringBuilder();
        for (String entry : SharedPreferencesUtil.getString(KEY_UP_READ_MARKS, "").split(",")) {
            int sep = entry.indexOf(':');
            if (sep <= 0) continue;
            long readAt;
            try {
                readAt = Long.parseLong(entry.substring(sep + 1));
            } catch (NumberFormatException e) {
                continue;
            }
            //未过期且不是同一个 mid（带冒号前缀比对，"12" 不会命中 "123:"）才保留
            if (now - readAt < UP_READ_TTL_MS && !entry.startsWith(prefix)) {
                sb.append(entry).append(',');
            }
        }
        sb.append(mid).append(':').append(now);
        SharedPreferencesUtil.putString(KEY_UP_READ_MARKS, sb.toString());
    }

    /** 该 UP 的已读标记是否存在且未过期（后台线程调用，SharedPreferences 本身线程安全） */
    private static boolean isUpRead(long mid) {
        String prefix = mid + ":";
        for (String entry : SharedPreferencesUtil.getString(KEY_UP_READ_MARKS, "").split(",")) {
            if (!entry.startsWith(prefix)) continue;
            try {
                return System.currentTimeMillis() - Long.parseLong(entry.substring(prefix.length())) < UP_READ_TTL_MS;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return false;
    }

    private void loadRecentUpList(boolean markRead) {
        CenterThreadPool.run(() -> {
            try {
                List<DynamicApi.UpInfo> loaded = DynamicApi.getRecentUpList();
                //手动刷新=默认已读（用户反馈 2026-11-07）：清掉小红点标记。
                //服务端 has_update 语义不动，只影响本页展示
                if (markRead && loaded != null) {
                    for (DynamicApi.UpInfo up : loaded) {
                        up.has_update = false;
                        //已读落到本地：切页/杀进程回来不再复活（用户反馈 2026-11-14）
                        markUpRead(up.mid);
                    }
                } else if (loaded != null) {
                    //本地已读未过期的 UP 不再亮红点；标记 24h 自动失效，
                    //窗口外红点恢复（v1 取舍见 docs/需求-私信反馈整理2-20261114.md R1）
                    for (DynamicApi.UpInfo up : loaded) {
                        if (up.has_update && isUpRead(up.mid)) up.has_update = false;
                    }
                }
                recentUpList = loaded;
                runOnUiThread(() -> {
                    if (dynamicAdapter != null) {
                        dynamicAdapter.recentUpList = recentUpList;
                        boolean shouldShow = showRecentUp();
                        int currentItemCount = dynamicAdapter.getItemCount();
                        int newItemCount = (dynamicList != null ? dynamicList.size() + 1 : 1) + (shouldShow ? 1 : 0);
                        if (currentItemCount != newItemCount) {
                            if (shouldShow) {
                                dynamicAdapter.notifyItemInserted(1);
                            } else {
                                dynamicAdapter.notifyItemRemoved(1);
                            }
                        } else if (shouldShow) {
                            dynamicAdapter.notifyItemChanged(1);
                        }
                    }
                });
            } catch (Exception e) {
                recentUpList = null;
            }
        });
    }

    private boolean showRecentUp() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.RECENT_UP_DISPLAY_ENABLE, true)
                && recentUpList != null && !recentUpList.isEmpty();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        //动态操作菜单（置顶/可见范围/编辑）的选择结果
        DynamicHolder.onDynamicOpResult(requestCode, resultCode, data, this);
        if (requestCode == DynamicHolder.GO_TO_INFO_REQUEST && resultCode == RESULT_OK) {
            try {
                if (data != null && !isRefreshing) {
                    int adapterPosition = data.getIntExtra("position", 0);
                    int realPosition = adapterPosition - headerCount();
                    if (realPosition >= 0 && realPosition < dynamicList.size()) {
                        DynamicHolder.removeDynamicFromList(dynamicList, realPosition, dynamicAdapter, headerCount());
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }
}