package com.RobinNotBad.BiliClient.activity.video;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.DownloadActivity;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.api.HistoryApi;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.api.VideoInfoApi;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.NetworkPlaybackQuality;
import com.RobinNotBad.BiliClient.util.FixedPlaybackQuality;
import com.RobinNotBad.BiliClient.util.PlayerSentinel;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;

import org.json.JSONException;

import java.io.IOException;

public class JumpToPlayerActivity extends BaseActivity {
    String title;
    TextView textView;

    PlayerData playerData;

    int download;
    private long[] watchLaterQueue;
    private Runnable watchLaterLookupTimeout;

    final ActivityResultLauncher<Intent> launcher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), new ActivityResultCallback<>() {
        @Override
        public void onActivityResult(ActivityResult o) {
            int code = o.getResultCode();
            Intent result = o.getData();
            Logu.d("进度回调", "onActivityResult");
            if (playerData != null) {
                long nextAid = WatchLaterQueue.nextAfterPlayerResult(watchLaterQueue, playerData.aid,
                        code == RESULT_OK,
                        result != null && result.getBooleanExtra(WatchLaterQueue.EXTRA_ADVANCE, false),
                        "terminalPlayer".equals(SharedPreferencesUtil.getString("player", "null")));
                if (nextAid > 0) {
                    // 旧播放器已负责退出上报；复用这个跳转页，避免每一条都在任务栈追加一层。
                    prepareWatchLaterItem(nextAid);
                    return;
                }
            }
            if (playerData == null) {
                finish();
                return;
            }

            //外部播放器(小电视/凉腕)不会回传 RESULT_OK，这里用进入播放前拿到的进度兜底，
            //否则番剧走外部播放器时进度会完全丢失（普通视频由详情页上报掩盖了这个问题）
            //兜底值 == 进入时的续播位置 == 服务端已有的值，写回最多是"原地踏步"不会回拨；
            //但连进入时的位置都是 0（外部播放器且本集没看过）时就完全没有上报的意义了（审计 P3-5）
            int progress = (code == RESULT_OK && result != null)
                    ? result.getIntExtra("progress", playerData.progress)
                    : playerData.progress;
            boolean returnedByPlayer = code == RESULT_OK && result != null && result.hasExtra("progress");
            //播放器内可能切换过分P：最终观看的 cid 以播放器回传为准，不能沿用进入时的旧 cid，
            //否则会拿新P的进度去覆盖旧P的记录，把正确的续播位置冲掉
            long finalCid = (code == RESULT_OK && result != null && result.hasExtra("cid"))
                    ? result.getLongExtra("cid", playerData.cid)
                    : playerData.cid;
            Logu.d("进度回调", String.valueOf(progress));

            if (!returnedByPlayer && progress <= 0) {
                Logu.d("进度回调", "播放器未回传进度且进入时无续播位置，跳过兜底上报");
                finish();
                return;
            }

            //内置播放器回传了 progress，就说明它退出时已经自己上报过（force=true 的退出上报）。
            //这里再报一次是纯粹的重复请求——真机诊断日志里表现为同一秒出现两条参数完全相同、
            //只有 bvid 不同的上报。更严重的是：看完时播放器上报的是 -1（已看完），
            //补报会把播放位置再写回去，把"看完"标记冲掉。
            //只有外部播放器不回传 RESULT_OK／播放器未上报的情况才需要这个兜底。
            if (returnedByPlayer) {
                Logu.d("进度回调", "内置播放器已自行上报，跳过兜底补报");
                finish();
                return;
            }

            CenterThreadPool.run(() -> {
                //登录态一律按实时 Cookie 判定：本地快照 mid 在切号/刷新Cookie 后会错位，
                //过去这里用 playerData.mid != 0 做门槛，错位时会把整条退出上报静默跳过
                //aid 缺失但 epid 存在时仍应上报：番剧走带 epid/sid 的心跳接口，aid 只是附带字段，
                //用 aid != 0 做硬门槛会把这类剧集的退出补报整条静默跳过（连日志都没有）
                boolean hasIdentity = playerData.aid != 0 || playerData.epid != 0;
                if (!playerData.isLive() && !playerData.isLocal() && NetWorkUtil.isLoggedIn() && hasIdentity) try {
                    //番剧必须走带 epid/sid 的心跳接口，否则观看记录不会按番剧维度落库——进度等于没上报
                    if (playerData.isBangumi() && playerData.epid != 0)
                        HistoryApi.reportHistoryPgc(playerData.bvid, playerData.aid, finalCid, playerData.epid,
                                playerData.seasonId, playerData.seasonType, progress / 1000);
                    else
                        HistoryApi.reportHistory(playerData.aid, finalCid, progress / 1000);
                } catch (Exception e) {
                    MsgUtil.err("进度上报：", e);
                }
                finish();
            });
        }
    });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        //"连播放界面都没见到就闪退"正好发生在这一层：本页负责取流，崩在这里用户看不到任何播放界面
        PlayerSentinel.beginOrContinue("进入跳转页");
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_player_jump);
        PlayerSentinel.stage("跳转页布局完成");

        textView = findViewById(R.id.text_title);
        //错误原因长按复制（适配审计 P2-7）：不可滚动的整屏文案至少要能取出来，与全站 copy_enable 口径一致
        StringUtil.setCopy(textView);

        Intent intent = getIntent();
        Log.e("debug-哔哩终端-跳转页", "已接收数据");

        playerData = (PlayerData) intent.getParcelableExtra("data");

        //被外部拉起/进程重建等场景下 extra 可能缺失，直接退出而不是 NPE
        if (playerData == null) {
            MsgUtil.showMsgLong("启动参数缺失，请从应用内重新进入");
            PlayerSentinel.finish();   //正常退出路径，别让下次启动误报一次"异常"
            finish();
            return;
        }

        title = playerData.title;

        download = intent.getIntExtra("download", 0);

        if (download == 0 && (playerData.isVideo() || playerData.isBangumi())) {
            com.RobinNotBad.BiliClient.classic.ClassicBridge.launch(this, textView, playerData);
            return;
        }
        if (download == 0) watchLaterQueue = intent.getLongArrayExtra(WatchLaterQueue.EXTRA_ITEMS);

        if (playerData.qn == -1) {
            playerData.requestedQn = NetworkPlaybackQuality.preferredQuality(this);
            playerData.qn = com.RobinNotBad.BiliClient.util.PlaybackQualityPolicy.effective(playerData.requestedQn);
        } else if (playerData.requestedQn <= 0) {
            playerData.requestedQn = playerData.qn;
        }

        requestVideo();
    }

    private int requestId;
    private final Runnable addressTimeout = () -> {
        if (isFinishing() || isDestroyed()) return;
        ++requestId;
        addressFailed("获取播放地址超时", "timeout");
    };

    private void addressFailed(String reason, String category) {
        PlayerSentinel.finish();
        Logu.w("ijk-load", "取流失败 " + category);
        textView.setText(reason + "\n点击重试，返回退出");
        textView.setOnClickListener(view -> {
            PlayerSentinel.beginOrContinue("重新取流");
            requestVideo();
        });
    }

    // 超时的网络任务可能稍后写回结果，每次请求独立持有播放参数。
    static PlayerData copyForRequest(PlayerData original) {
        android.os.Parcel parcel = android.os.Parcel.obtain();
        try {
            original.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return PlayerData.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
    }

    private void requestVideo() {
        requestVideo(0);
    }

    private void requestVideo(int skippedFixed) {
        PlayerSentinel.stage("解析播放地址");
        final boolean internal = download == 0 && "terminalPlayer".equals(
                SharedPreferencesUtil.getString("player", "null"));
        int token = ++requestId;
        PlayerData request = internal ? copyForRequest(playerData) : playerData;
        final int fixed = internal && request.isVideo() && skippedFixed == 0
                ? FixedPlaybackQuality.savedQuality() : 0;
        if (internal) {
            if (skippedFixed > 0) {
                request.qn = FixedPlaybackQuality.compatibleQuality(skippedFixed,
                        NetworkPlaybackQuality.defaultQuality(this));
                request.requestedQn = request.qn;
                request.actualQn = 0;
            }
            if (token > 1) request.timeStamp = 0;
            textView.setOnClickListener(null);
            textView.setText(R.string.text_getting_video);
            textView.postDelayed(addressTimeout, 25_000);
        }
        long start = android.os.SystemClock.elapsedRealtime();
        CenterThreadPool.run(() -> {
            try {
                if (fixed > 0) PlayerApi.getOnlineVideoExact(request, fixed, false);
                else if (internal) PlayerApi.getOnlineVideo(request);
                else if (request.isBangumi()) PlayerApi.getBangumi(request);
                else PlayerApi.getVideo(request, download != 0);
            } catch (IOException | JSONException | RuntimeException e) {
                runOnUiThread(() -> {
                    if (token != requestId || isFinishing() || isDestroyed()) return;
                    textView.removeCallbacks(addressTimeout);
                    if (e instanceof PlayerApi.PlaybackQualityUnavailable) {
                        PlayerSentinel.finish();
                        textView.setText(e.getMessage() + "\n点击仅本次用兼容画质，返回退出");
                        textView.setOnClickListener(view -> {
                            PlayerSentinel.beginOrContinue("仅本次用兼容画质");
                            requestVideo(fixed);
                        });
                        return;
                    }
                    String reason = e instanceof IOException ? "网络错误，请检查网络连接"
                            : "视频获取失败，请检查播放权限或稍后再试";
                    if (internal) addressFailed(reason, e.getClass().getSimpleName());
                    else {
                        PlayerSentinel.finish();
                        setClickExit(reason);
                    }
                });
                return;
            }
            runOnUiThread(() -> {
                if (token != requestId || isFinishing() || isDestroyed()) return;
                textView.removeCallbacks(addressTimeout);
                playerData = request;
                Logu.i("ijk-load", "地址就绪 ms=" + (android.os.SystemClock.elapsedRealtime() - start));
                PlayerSentinel.stage("地址已就绪");
                Logu.d("history", String.valueOf(playerData.progress));
                try {
                    jump(fixed);
                } catch (ActivityNotFoundException e) {
                    PlayerSentinel.finish();
                    setClickExit("跳转失败！\n请安装对应的播放器或更新到最新版本");
                }
            });
        });
    }

    @Override protected void onDestroy() {
        if (textView != null) {
            textView.removeCallbacks(addressTimeout);
            if (watchLaterLookupTimeout != null) textView.removeCallbacks(watchLaterLookupTimeout);
        }
        super.onDestroy();
    }

    private void prepareWatchLaterItem(long nextAid) {
        int token = ++requestId;
        textView.setText(R.string.watch_later_loading_next);
        textView.setOnClickListener(null);
        textView.removeCallbacks(addressTimeout);
        Runnable lookupTimeout = () -> {
            if (isFinishing() || isDestroyed() || token != requestId) return;
            requestId++;
            showWatchLaterRetry(nextAid);
        };
        watchLaterLookupTimeout = lookupTimeout;
        textView.postDelayed(lookupTimeout, 25_000);
        CenterThreadPool.run(() -> {
            PlayerData next = null;
            try {
                VideoInfo info = VideoInfoApi.getVideoInfo(nextAid);
                if (info != null && info.aid == nextAid && info.cids != null && !info.cids.isEmpty()) {
                    next = info.toPlayerData(0);
                    next.bvid = info.bvid;
                }
            } catch (Exception ignored) {
                // 失败停在明确的下一条，不跳过用户选定的队列顺序，也不改服务器列表。
            }
            final PlayerData prepared = next;
            runOnUiThread(() -> {
                textView.removeCallbacks(lookupTimeout);
                if (watchLaterLookupTimeout == lookupTimeout) watchLaterLookupTimeout = null;
                if (token != requestId || isDestroyed() || isFinishing()) return;
                if (prepared == null) {
                    showWatchLaterRetry(nextAid);
                    return;
                }
                playerData = prepared;
                title = prepared.title;
                getIntent().putExtra("data", prepared);
                PlayerSentinel.begin("稍后再看连播下一条");
                requestVideo();
            });
        });
    }

    private void showWatchLaterRetry(long nextAid) {
        PlayerSentinel.finish();
        textView.setText(R.string.watch_later_next_failed);
        textView.setOnClickListener(view -> prepareWatchLaterItem(nextAid));
    }

    private void jump(int fixed) {
        if (isDestroyed()) return;
        if (download == 0) {
            Intent intent = PlayerApi.jumpToPlayer(playerData);
            if (fixed > 0) intent.putExtra(FixedPlaybackQuality.EXTRA, fixed);
            if ("terminalPlayer".equals(SharedPreferencesUtil.getString("player", "null"))
                    && playerData.isVideo() && WatchLaterQueue.contains(watchLaterQueue, playerData.aid)) {
                intent.putExtra(WatchLaterQueue.EXTRA_ACTIVE, true);
                intent.putExtra(WatchLaterQueue.EXTRA_HAS_NEXT,
                        WatchLaterQueue.next(watchLaterQueue, playerData.aid) > 0);
            }
            //只有内置播放器归哨兵管：外部播放器跑在别的进程，它崩了不该算到我们头上。
            //内置则继续挂标记，播放页正常销毁时才会清除
            if ("terminalPlayer".equals(SharedPreferencesUtil.getString("player", "null")))
                PlayerSentinel.stage("启动内置播放页");
            else
                PlayerSentinel.finish();
            launcher.launch(intent);
            setClickExit("等待退出播放后上报进度\n（点击跳过）");
        } else {
            PlayerSentinel.finish();   //下载分支不进入播放，标记要清掉
            Intent intent = new Intent();
            intent.setClass(this, DownloadActivity.class);
            intent.putExtra("type", download);
            intent.putExtra("aid", playerData.aid);
            intent.putExtra("cid", playerData.cid);
            intent.putExtra("link", playerData.videoUrl);
            intent.putExtra("danmaku", playerData.danmakuUrl);
            intent.putExtra("title", title);
            intent.putExtra("cover", getIntent().getStringExtra("cover"));
            if (download == 2)
                intent.putExtra("parent_title", getIntent().getStringExtra("parent_title"));
            startActivity(intent);
            finish();
        }
    }

    @Override
    public void onBackPressed() {
        PlayerSentinel.finish();   //用户主动退出跳转页，不是异常
        finish();
    }

    private void setClickExit(String reason) {
        runOnUiThread(() -> {
            textView.setText(reason);
            textView.setOnClickListener((view) -> finish());
        });
    }
}