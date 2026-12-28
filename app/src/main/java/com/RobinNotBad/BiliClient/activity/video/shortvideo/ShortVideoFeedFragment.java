package com.RobinNotBad.BiliClient.activity.video.shortvideo;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.graphics.SurfaceTexture;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.PagerSnapHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.service.DashPlaybackProxy;
import com.RobinNotBad.BiliClient.activity.ListChooseActivity;
import com.RobinNotBad.BiliClient.activity.video.local.LocalFeedItems;
import com.RobinNotBad.BiliClient.activity.video.local.LocalCacheDataSource;
import com.RobinNotBad.BiliClient.activity.video.local.OfflineFeedActivity;
import com.RobinNotBad.BiliClient.activity.message.ShareToMsgDialog;
import com.RobinNotBad.BiliClient.api.LikeCoinFavApi;
import com.RobinNotBad.BiliClient.event.VideoFavoriteEvent;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.api.ReplyApi;
import com.RobinNotBad.BiliClient.api.ShortVideoFeedApi;
import com.RobinNotBad.BiliClient.api.RecommendApi;
import com.RobinNotBad.BiliClient.util.NetworkPlaybackQuality;
import com.RobinNotBad.BiliClient.util.PlaybackQualityPolicy;
import com.RobinNotBad.BiliClient.api.WatchLaterApi;
import com.RobinNotBad.BiliClient.model.ShortVideoItem;
import com.RobinNotBad.BiliClient.util.IjkBackend;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.VolumeGainPanel;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import tv.danmaku.ijk.media.player.IMediaPlayer;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/**
 * 竖屏短视频信息流（外壳横向 pager 的第 0 页）。
 *
 * <p>与参考实现（Re：哔哩终端）的差异：那边是"每页一个播放器 + 预加载 3 条"，这里在手表/点读笔上
 * 扛不住 3 个硬解实例，改成<b>整个信息流共用一个 IjkMediaPlayer</b>：
 * 播放画面是一层盖在 RecyclerView 之下的 TextureView，每页默认被自己的封面盖住，
 * 只有当前页在首帧渲染完成后才隐藏封面。翻页时换数据源即可，不需要重建解码器。
 *
 * <p>为什么用 TextureView 而不是 SurfaceView：SurfaceView 的画面在独立的 surface 层上，
 * 和窗口内容、窗口背景之间的层级关系很容易踩坑（第一版就因为 Fragment 根布局的不透明底
 * 把画面整块盖住而"全黑"）；TextureView 就是一个普通 View，画在窗口里，层级关系一目了然。
 * 代价是多一次 GPU 拷贝，短视频这种尺寸可以接受。
 *
 * <p>手势（与 Husk 的需求对齐，和普通播放页不一样）：
 * <ul>
 *   <li>单击：暂停/继续</li>
 *   <li>双击：显示/隐藏操作栏</li>
 *   <li>长按：按住 3 倍速，松手还原</li>
 *   <li>上下滑：换视频（RecyclerView + PagerSnapHelper）</li>
 *   <li>左右滑：交给外壳 ViewPager（本页的 RecyclerView 不支持横向滚动，事件自然被外壳接管）</li>
 * </ul>
 */
public class ShortVideoFeedFragment extends Fragment implements ShortVideoPagerAdapter.Callback {

    /** 操作栏自动隐藏间隔 */
    private static final long AUTO_HIDE_MS = 3500;
    /** 长按倍速（与播放页一致：按住 2 倍速，松手还原） */
    private static final float BOOST_SPEED = 2f;
    /** 剩余几条时预取下一批 */
    private static final int LOAD_MORE_THRESHOLD = 3;
    /** 提前预取播放地址的条数（结果只缓存在当前视图会话） */
    private static final int PREFETCH_AHEAD = 2;
    /** 起播超时：冷连接（DNS+TLS+moov+解码器）慢一点也要给足，v1 的 8 秒对弱网太紧 */
    private static final long PREPARE_TIMEOUT_MS = 15000;
    /** prepare 完成到首帧的超时：解码器就绪了却一直不出画，多半是硬解/渲染问题 */
    private static final long FIRST_FRAME_TIMEOUT_MS = 10000;
    /** 失败后换线路 / 换解码器的间隔，给 native 一点收尾时间 */
    private static final long RETRY_DELAY_MS = 400;
    private static final String TAG = "short-video";

    private RecyclerView recyclerView;
    private ShortVideoPagerAdapter adapter;
    private PagerSnapHelper snapHelper;
    private TextureView textureView;
    /** TextureView 的 Surface（IjkMediaPlayer.setSurface 用），surface 销毁时必须显式释放 */
    private Surface videoSurface;
    /** 当前 Surface 对应的 SurfaceTexture：用来判断"只是尺寸变了"还是真的换了一块 */
    private SurfaceTexture attachedTexture;
    private View loadingLayout, errorLayout, btnBack;
    private TextView errorText, textStatus, textPlayHint;

    private final List<ShortVideoItem> items = new ArrayList<>();
    private ShortVideoStreamRequests streamRequests;
    private ShortVideoFeedApi.StoryFeedPager pager;
    private ShortVideoRecommendFeed recommendFeed;
    /** 等这一条播完后续批；滑走、退出、重播时作废，不允许旧页请求擅自跳条。 */
    private ShortVideoItem recommendAdvance;
    private ShortVideoItem recommendRetry;

    private IjkMediaPlayer player;
    private int currentIndex = -1;
    private boolean prepared = false;
    private boolean surfaceReady = false;
    private boolean userPaused = false;
    private boolean loadingFeed = false;
    private boolean feedEnded = false;
    private boolean relatedLoading = false;
    private boolean destroyed = false;
    private boolean shellActive = true;
    /** 缓存刷视频：条目来自本地缓存文件，不请求推荐流/取流接口，也没有点赞评论等远程操作 */
    private boolean localFeed = false;
    private boolean localForeground;
    private boolean localActiveAttempt;
    private boolean localRestartPending;
    private final LocalPlaybackPosition localPosition = new LocalPlaybackPosition();
    private LocalCacheDataSource activeLocalSource;
    private PendingLocalOpen pendingLocalOpen;

    /** Worker/main ownership transfer, including a callback removed on pause/destroy. */
    private static final class PendingLocalOpen {
        private LocalCacheDataSource source;
        private boolean cancelled;
        synchronized boolean publish(LocalCacheDataSource value) {
            if (cancelled) return false;
            source = value;
            return true;
        }
        synchronized LocalCacheDataSource take() {
            if (cancelled) return null;
            LocalCacheDataSource value = source;
            source = null;
            return value;
        }
        synchronized LocalCacheDataSource cancel() {
            cancelled = true;
            LocalCacheDataSource value = source;
            source = null;
            return value;
        }
    }

    private int localScanGeneration;
    /** 换源代次：换视频/换页后，上一代迟到回调（onPrepared/onCompletion/onError）一律丢弃 */
    private int playToken = 0;
    /** TextureView 就绪前的重试次数（封顶，避免死循环 post） */
    private int surfaceRetry = 0;
    /** 顶部提示的代次：新的提示一出现，旧的"4 秒后自动收起"就作废 */
    private int hintToken = 0;
    // One plan per resolved media identity, not per IJK instance.
    // One choice per fragment so active/prepared streams and retries cannot mix policies.
    private final boolean enhancedShorts = IjkBackend.shortVideoForkPolicy();
    private final boolean preferRelay = enhancedShorts || IjkBackend.proxySingleFile();
    private ShortMediaAttempts attempts = new ShortMediaAttempts(preferRelay, false);
    private okhttp3.Interceptor shortFixture;

    private DashPlaybackProxy shortProxy(String url, java.util.List<String> candidates) throws java.io.IOException {
        return enhancedShorts ? DashPlaybackProxy.checkedShortMedia(url, candidates,
                BuildConfig.DEBUG ? shortFixture : null) : DashPlaybackProxy.shortMedia(url, candidates);
    }
    /** 首帧是否已经真的画出来了（MEDIA_INFO_VIDEO_RENDERING_START） */
    private boolean firstFrameShown = false;
    private ShortVideoFeedApi.StreamResult activeStream;
    private int activeRequestQuality;
    private boolean mayResolveAgainBeforeFirstFrame;
    /** 实验性预缓冲（实验室开关 short_video_prebuffer）：下一条的第二播放器实例，
     * 不挂 Surface 只 prepare；翻页命中则直接换实例，任何异常回落常规起播路径 */
    private IjkMediaPlayer preloadPlayer;
    private DashPlaybackProxy activeProxy, preloadProxy;
    private int preloadPosition = -1;
    private ShortVideoStreamRequests.Key preloadKey;
    private boolean preloadPrepared = false;
    /** 预缓冲代次：释放/换绑后，迟到的回调与后台任务一律作废 */
    private int preloadToken = 0;

    private GestureDetector gestureDetector;
    /**
     * 短视频专用 native release FIFO（语义同 PlayerActivity.PLAYER_OPS）：
     * 旧 IjkMediaPlayer 的 release 可能在低端机上秒级阻塞，之前丢给 CenterThreadPool(Dispatchers.IO)
     * 既不保证顺序、也不等它完成就新建实例，快速滑页时会同时存活多个 IJK 实例
     * （各自 native 线程/解码器/EGL 缓冲叠加）。单线程 FIFO 保证旧实例释放完成之后
     * 才创建下一个实例，同时 release 仍不占主线程。
     */
    private static final ThreadPoolExecutor SHORT_PLAYER_OPS =
            new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                    new LinkedBlockingQueue<>(), r -> {
                Thread t = new Thread(r, "short-player-ops");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean controlsVisible = true;
    private float speedBeforeBoost = 1f;
    private IjkMediaPlayer speedBoostPlayer;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EventBus.getDefault().register(this);
    }

    @Override
    public void onDestroy() {
        EventBus.getDefault().unregister(this);
        super.onDestroy();
    }

    @Subscribe
    public void onVideoFavorite(VideoFavoriteEvent event) {
        if (localFeed) return;
        long mid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        for (int i = 0; i < items.size(); i++) {
            ShortVideoItem item = items.get(i);
            if (!event.matches(mid, item.aid)) continue;
            // 即使已滑到下一条，也更新原视频。跨收藏夹增删只计算整体收藏状态变化。
            if (!event.pending) {
                item.favoriteCount = Math.max(0L, item.favoriteCount + event.countDelta);
                item.favState = event.favoured ? 1 : 0;
            }
            ShortVideoPagerAdapter.Holder holder = holderAt(i);
            if (holder == null) continue;
            holder.faved = event.favoured;
            ToolsUtil.setVectorIcon(holder.iconFav, event.favoured ? R.drawable.icon_fav_1 : R.drawable.icon_fav_0);
            holder.textFav.setText(item.favoriteCount > 0
                    ? ShortVideoItem.formatCount(item.favoriteCount) : "收藏");
            if (i == currentIndex && event.countDelta != 0) {
                showActionHint(event.favoured ? "已收藏" : "已取消收藏");
            }
        }
    }

    private final Runnable hideControlsRunnable = () -> setControlsVisible(false);
    private final Runnable progressRunnable = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            handler.postDelayed(this, 500);
        }
    };

    public ShortVideoFeedFragment() {
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_short_video_feed, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        //onDestroyView 之后视图可能被重新创建：状态必须复位，否则 destroyed 会一直是 true
        destroyed = false;
        localFeed = getActivity() instanceof OfflineFeedActivity;
        localForeground = false;
        localActiveAttempt = false;
        localRestartPending = false;
        localPosition.newClip();
        localScanGeneration++;
        streamRequests = localFeed ? null : new ShortVideoStreamRequests(CenterThreadPool::run, handler::post,
                key -> ShortVideoFeedApi.fetchVideoUrl(key.aid, key.cid, key.quality));
        currentIndex = -1;
        items.clear();
        feedEnded = false;
        recommendAdvance = null;
        recommendRetry = null;
        boolean useHomeFeed = !localFeed
                && SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.SHORT_VIDEO_HOME_FEED, false);
        pager = localFeed || useHomeFeed ? null : new ShortVideoFeedApi.StoryFeedPager();
        recommendFeed = localFeed ? null : (useHomeFeed
                ? new ShortVideoRecommendFeed(new RecommendApi.FeedPager()::fetch) : null);
        loadingFeed = false;
        relatedLoading = false;
        prepared = false;
        surfaceReady = false;
        recyclerView = view.findViewById(R.id.recyclerView);
        textureView = view.findViewById(R.id.videoTexture);
        textStatus = view.findViewById(R.id.textStatus);
        textPlayHint = view.findViewById(R.id.textPlayHint);
        if (textPlayHint != null) {
            //加载态/失败提示是可点的：失败时点一下就把当前这条重试一次
            textPlayHint.setOnClickListener(v -> {
                if (recommendRetry != null && recommendRetry == currentItem()) {
                    recommendRetry = null;
                    onVideoCompleted();
                    return;
                }
                if (currentIndex >= 0) {
                    if (localFeed) {
                        if (localActiveAttempt && userPaused) togglePlay();
                        else if (!localActiveAttempt) playCurrentLocal(currentIndex);
                    } else {
                        playToken++;
                        prepared = false;
                        playCurrent(currentIndex);
                    }
                }
            });
        }
        setStatus("进入短视频页");   //开关关闭时这里会自动隐藏
        loadingLayout = view.findViewById(R.id.loadingLayout);
        errorLayout = view.findViewById(R.id.errorLayout);
        errorText = view.findViewById(R.id.errorText);
        btnBack = view.findViewById(R.id.btnBack);

        //圆屏适配（适配审计 20261107 P1-3）：短视频页此前没有任何圆屏分支，返回键贴在
        //左上角 2dp 处——圆表上正好落进可视区外的死角。内缩 6% 屏宽、4% 屏高
        if (com.RobinNotBad.BiliClient.util.ScreenProfile.isRoundLayoutEnabled(getContext())) {
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            android.widget.FrameLayout.LayoutParams backParams =
                    (android.widget.FrameLayout.LayoutParams) btnBack.getLayoutParams();
            backParams.setMargins((int) (dm.widthPixels * 0.06), (int) (dm.heightPixels * 0.04), 0, 0);
            btnBack.setLayoutParams(backParams);
        }

        btnBack.setOnClickListener(v -> {
            if (getActivity() instanceof ShortVideoPlayerActivity) {
                ((ShortVideoPlayerActivity) getActivity()).handleBack();
            } else if (getActivity() instanceof OfflineFeedActivity) {
                ((OfflineFeedActivity) getActivity()).exitFeed();
            }
        });
        view.findViewById(R.id.retryButton).setOnClickListener(v -> loadFeed(true));

        LinearLayoutManager manager = new LinearLayoutManager(getContext(), RecyclerView.VERTICAL, false);
        recyclerView.setLayoutManager(manager);
        snapHelper = new PagerSnapHelper();
        snapHelper.attachToRecyclerView(recyclerView);
        //表冠翻页（适配审计 P2-8）：信息流换 Rotary 容器后在此聚焦，表冠可一屏一屏翻短视频
        recyclerView.requestFocus();
        adapter = new ShortVideoPagerAdapter(items, this);
        recyclerView.setAdapter(adapter);
        recyclerView.setItemAnimator(null);
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (newState != RecyclerView.SCROLL_STATE_IDLE) return;
                View snap = snapHelper.findSnapView(rv.getLayoutManager());
                if (snap == null) return;
                int position = rv.getChildAdapterPosition(snap);
                if (position != RecyclerView.NO_POSITION) onSnapTo(position);
            }
        });

        setupSurface();
        setupGestures(view);
        if (!localFeed) ensurePlayer();
        loadFeed(true);
    }

    // ---------------------------------------------------------------- 播放窗

    /**
     * TextureView 的 Surface 生命周期。
     *
     * <p>TextureView 走普通 View 的绘制流程，所以"页面被回收/切后台"时 surface 可能被销毁；
     * 销毁时必须把 Surface 从播放器上摘下来并 release（内存泄漏 + native 崩溃点），
     * 重建后再挂回去，否则回来就是黑屏。
     */
    private void setupSurface() {
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surfaceTexture) {
                surfaceReady = false;
                if (player != null) {
                    try {
                        player.setSurface(null);
                    } catch (Throwable ignored) {
                    }
                }
                if (videoSurface != null) {
                    videoSurface.release();
                    videoSurface = null;
                }
                attachedTexture = null;
                //返回 true：由我们负责释放，TextureView 不再自行处理
                return true;
            }

            @Override
            public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surfaceTexture, int width, int height) {
                attachSurface(surfaceTexture);
            }

            @Override
            public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surfaceTexture, int width, int height) {
                attachSurface(surfaceTexture);
            }

            @Override
            public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surfaceTexture) {
            }
        });
        //Fragment 的 view 可能比 surface 先就绪，attach 时再兜一次
        if (textureView.isAvailable() && textureView.getSurfaceTexture() != null) {
            attachSurface(textureView.getSurfaceTexture());
        }
    }

    private void attachSurface(SurfaceTexture surfaceTexture) {
        if (surfaceTexture == null) return;
        surfaceReady = true;
        if (videoSurface != null && attachedTexture == surfaceTexture) {
            //同一块 SurfaceTexture 只是尺寸变了（首次布局、旋屏）：Surface 不用重建。
            //重建会把旧 Surface release 掉，而 native 侧可能还持有它——既会闪一下也可能崩
            setStatus("TextureView 尺寸变化 " + textureView.getWidth() + "x" + textureView.getHeight());
            //容器尺寸变了要按新尺寸重算画面大小（只改 View 尺寸，不动 Surface）
            applyVideoAspect(player);
            return;
        }
        if (videoSurface != null) videoSurface.release();
        attachedTexture = surfaceTexture;
        videoSurface = new Surface(surfaceTexture);
        surfaceReady = true;
        setStatus("TextureView 已就绪 " + textureView.getWidth() + "x" + textureView.getHeight());
        if (player != null) {
            try {
                player.setSurface(videoSurface);
            } catch (Throwable e) {
                setStatus("挂载 Surface 失败：" + e.getMessage());
            }
        }
        //surface 重建后（切后台回来）当前这条要重新起一次，否则画面停在黑屏
        if (prepared && currentIndex >= 0 && !userPaused && shellActive && player != null) {
            try {
                player.start();
            } catch (Throwable ignored) {
            }
        }
        applyVideoAspect(player);
    }

    /**
     * 按视频自身宽高比把 TextureView 放进容器（contain，留黑边）。
     *
     * <p>此前 TextureView 恒为 match_parent，ijk 会按整块 Surface 铺满渲染，
     * 任何非容器比例的稿件（尤其是横屏稿件在竖屏信息流里）都会被人为拉伸。
     * 容器是 {@link FeedGestureLayout}（FrameLayout），所以用 FrameLayout.LayoutParams + 居中。
     */
    private void applyVideoAspect(tv.danmaku.ijk.media.player.IMediaPlayer mp) {
        if (mp == null || textureView == null) return;
        int videoWidth, videoHeight;
        try {
            videoWidth = mp.getVideoWidth();
            videoHeight = mp.getVideoHeight();
        } catch (Throwable t) {
            return;
        }
        if (videoWidth <= 0 || videoHeight <= 0) return;

        //以父容器的完整尺寸为基准：TextureView 本身可能已经被缩过一次，
        //拿它自己的 width/height 重算会越缩越小
        View parent = (View) textureView.getParent();
        if (parent == null) return;
        int boxWidth = parent.getWidth();
        int boxHeight = parent.getHeight();
        if (boxWidth <= 0 || boxHeight <= 0) return;

        float videoRatio = videoWidth / (float) videoHeight;
        float boxRatio = boxWidth / (float) boxHeight;
        int targetWidth, targetHeight;
        if (videoRatio > boxRatio) {
            targetWidth = boxWidth;
            targetHeight = Math.round(boxWidth / videoRatio);
        } else {
            targetHeight = boxHeight;
            targetWidth = Math.round(boxHeight * videoRatio);
        }
        if (targetWidth <= 0 || targetHeight <= 0) return;

        ViewGroup.LayoutParams params = textureView.getLayoutParams();
        if (!(params instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) params;
        if (lp.width == targetWidth && lp.height == targetHeight) return;
        lp.width = targetWidth;
        lp.height = targetHeight;
        lp.gravity = Gravity.CENTER;
        textureView.setLayoutParams(lp);
        Logu.d(TAG, "画面适配 " + videoWidth + "x" + videoHeight + " -> "
                + targetWidth + "x" + targetHeight + "，容器 " + boxWidth + "x" + boxHeight);
    }

    /**
     * 每次起播前都要重新下发一遍 ijk 的选项。
     *
     * <p>关键点：{@code IjkMediaPlayer.setOption} 是**下发到 native 播放器实例**上的，
     * 而 {@code reset()} 会把 native 实例整个重建——选项随之失效。播放页的做法是每次
     * {@code MPPrepare} 之前都重新调一次 {@code setDisplay()}（里面顺带下发全部选项），
     * 第一版短视频只在创建时下发了一次，{@code reset()} 之后就没选项了：
     * 其中就包括把 ijk 自带的 User-Agent 换成 B 站能接受的那个
     * （播放页注释原话："ijkplayer 自带一个 useragent，要把默认的改掉才能用"）。
     * 表现就是 prepare 迟迟不回调、画面永远不出来。
     */
    private void applyPlayerOptions(IjkMediaPlayer mp, boolean forceSoftDecode) {
        if (mp == null) return;
        //硬件解码跟随「播放器 → 硬件解码」设置；本条起不来时会自动降级成软解再试一次（见 onAttemptFailed）
        final int useMediaCodec = forceSoftDecode ? 0
                : (SharedPreferencesUtil.getBoolean("player_codec", true) ? 1 : 0);
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec", useMediaCodec);
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-auto-rotate", 1);
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-handle-resolution-change", 1);
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "opensles", 0);
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "framedrop", 4);
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "start-on-prepared", 0);
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "soundtouch", 1);
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "analyzeduration", 100);
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "fflags", "flush_packets");
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "reconnect", 1);
        //连接/读取超时（单位微秒）。ffmpeg 默认不超时：CDN 卡住时 prepareAsync 既不回调也不报错，
        //只能干等看门狗——这也是之前"卡在准备中、拿不到任何错误码"的根因。
        //设了超时才能把"卡死"变成明确的错误，交给重试链处理
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "timeout", PREPARE_TIMEOUT_MS * 1000);
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "rw_timeout", PREPARE_TIMEOUT_MS * 1000);
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "dns_cache_clear", 1);
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_loop_filter", 48);
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "packet-buffering", 1);
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "max-buffer-size", 8 * 1024 * 1024);
        mp.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "user_agent", NetWorkUtil.USER_AGENT_WEB);
        Logu.d(TAG, "播放器选项 mediacodec=" + useMediaCodec);
    }

    private void ensurePlayer() {
        if (player != null) return;
        try {
            IjkBackend.loadLibraries();
            player = IjkBackend.createPlayer();
            applyPlayerOptions(player, attempts.soft());
        } catch (Throwable t) {
            //64 位进程 + 安装包里只有 32 位预编译 so 时 dlopen 会抛 UnsatisfiedLinkError
            //（线上 MEIZU 21 Pro / Android 16）。短视频页没有外部播放器退路：
            //提示后保持 player 为空，起播入口会直接返回，不让异常把进程打死
            Logu.e(TAG, "内置播放器初始化失败：" + t);
            if (localFeed) dropPlayer();
            showPlayHint("此设备无法使用内置播放器");
        }
    }

    /**
     * 扔掉当前播放器实例（不做 reset）。
     *
     * <p>prepare 卡死时 native 读线程可能还挂在 connect 上，{@code reset()} 会在 UI 线程等它，
     * 而且复用同一个实例会把"卡死"状态带进下一次——直接换新实例最干净。
     * {@code release()} 可能阻塞，扔到后台线程做，绝不卡 UI。
     */
    private void dropPlayer() {
        cancelPendingLocalOpen();
        final LocalCacheDataSource retiredSource = activeLocalSource;
        activeLocalSource = null;
        if (activeProxy != null) {
            activeProxy.close();
            activeProxy = null;
        }
        final IjkMediaPlayer old = player;
        player = null;
        if (old == null) {
            closeLocalSourceAsync(retiredSource);
            return;
        }
        try {
            old.setSurface(null);
        } catch (Throwable ignored) {
        }
        SHORT_PLAYER_OPS.execute(() -> {
            try {
                old.release();
            } catch (Throwable ignored) {
            } finally {
                closeLocalSource(retiredSource);
            }
        });
    }

    private static void closeLocalSource(LocalCacheDataSource source) {
        if (source != null) try { source.close(); } catch (java.io.IOException ignored) { }
    }

    private static void closeLocalSourceAsync(LocalCacheDataSource source) {
        if (source != null) SHORT_PLAYER_OPS.execute(() -> closeLocalSource(source));
    }

    private void cancelPendingLocalOpen() {
        PendingLocalOpen pending = pendingLocalOpen;
        pendingLocalOpen = null;
        if (pending != null) closeLocalSourceAsync(pending.cancel());
    }

    /**
     * 每次 prepare 之前重新绑定一遍监听器。
     *
     * <p>闭包里锁住<b>实例</b>和<b>代次</b>：换条、换线路、换实例之后，旧实例迟到的
     * onPrepared / onError / onCompletion 一律丢弃。共享一个 IjkMediaPlayer 时这是必需的，
     * 否则上一条的迟到回调会把刚起播的新条目判成失败。
     */
    private void bindPlayerListeners(final IjkMediaPlayer mp, final int token) {
        mp.setOnPreparedListener(x -> {
            if (x != mp || token != playToken || destroyed) return;
            handlePlayerPrepared(x, token);
        });
        if (localFeed) mp.setOnSeekCompleteListener(x -> {
            if (x != mp || player != mp || token != playToken || destroyed) return;
            localPosition.seekReported(playerPositionSafe(x));
            updateProgress();
        });
        mp.setOnCompletionListener(x -> {
            if (x != mp || token != playToken || destroyed) return;
            onVideoCompleted();
        });
        mp.setOnErrorListener((x, what, extra) -> {
            if (x == mp && token == playToken && !destroyed) {
                onAttemptFailed(token, "播放器报错 what=" + what + " extra=" + extra);
            }
            return true;
        });
        mp.setOnInfoListener((x, what, extra) -> {
            if (x != mp || token != playToken) return false;
            if (what == IjkMediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                //首帧时容器已完成布局，补一次比例适配（onPrepared 时容器可能还是 0 尺寸）
                applyVideoAspect(x);
                revealCurrentPage();
            } else if (what == IjkMediaPlayer.MEDIA_INFO_BUFFERING_START) {
                ShortVideoPagerAdapter.Holder holder = holderAt(currentIndex);
                if (holder != null && (!localFeed || !userPaused)) holder.setBuffering(true);
            } else if (what == IjkMediaPlayer.MEDIA_INFO_BUFFERING_END) {
                ShortVideoPagerAdapter.Holder holder = holderAt(currentIndex);
                if (holder != null) holder.setBuffering(false);
            }
            return false;
        });
    }

    /**
     * 首帧真的画出来了再撤封面。
     *
     * <p>第一版是"起播 1.2 秒后无条件撤封面"，播放失败时用户只会看到一块没有任何信息的纯黑页；
     * 现在只在 {@code MEDIA_INFO_VIDEO_RENDERING_START}（真出画）时调用，失败由看门狗接管。
     */
    private void revealCurrentPage() {
        //注意：不能因为拿不到 holder 就提前 return——首帧回调可能早于列表布局完成，
        //那样封面就再也不会被撤掉（表现为"视频在播，但一直停在一张封面上"）。
        //状态与提示必须先按"已出画"处理，holder 相关的 UI 才做空判断。
        cancelWatchdog();
        firstFrameShown = true;
        mayResolveAgainBeforeFirstFrame = false;
        hidePlayHint();
        setStatus("首帧已出 aid=" + (currentItem() == null ? 0 : currentItem().aid));
        ShortVideoPagerAdapter.Holder holder = holderAt(currentIndex);
        if (holder != null) {
            holder.showCover(false);
            holder.setBuffering(false);
            if (localFeed) holder.setPlaying(!userPaused);
        }
    }

    // A bound/attached holder may arrive after the same clip's native first frame.
    // Never reveal a different item or a retired attempt's surface.
    @Override public void onHolderReady(ShortVideoPagerAdapter.Holder holder, ShortVideoItem item, int position) {
        if (!localFeed || destroyed || position != currentIndex || item != currentItem()) return;
        syncLocalHolder(holder);
    }

    private void syncLocalHolder(ShortVideoPagerAdapter.Holder holder) {
        if (holder == null) return;
        holder.showCover(!(localForeground && player != null && firstFrameShown));
        holder.setPlaying(localActiveAttempt && !userPaused);
        holder.setBuffering(localActiveAttempt && (!prepared || (!firstFrameShown && !userPaused)));
        if (prepared && player != null) holder.updateProgress(
                localPosition.displayPosition(playerPositionSafe(player)), (int) Math.max(0, getDurationSafe()));
    }

    private static int playerPositionSafe(IMediaPlayer source) {
        if (source == null) return -1;
        try {
            long position=source.getCurrentPosition();
            return position<0 ? -1 : (int) Math.min(Integer.MAX_VALUE, position);
        }
        catch (Throwable ignored) { return -1; }
    }

    private long getDurationSafe() {
        try {
            return player == null ? 0 : player.getDuration();
        } catch (Throwable t) {
            return 0;
        }
    }

    // ---------------------------------------------------------------- 取流

    private void loadFeed(boolean first) {
        if (destroyed || loadingFeed) return;
        if (localFeed) {
            loadLocalFeed(first);
            return;
        }
        loadingFeed = true;
        if (first) {
            loadingLayout.setVisibility(View.VISIBLE);
            errorLayout.setVisibility(View.GONE);
        }
        final boolean firstBatch = first;
        final ShortVideoStreamRequests session = streamRequests;
        final ShortVideoRecommendFeed home = recommendFeed;
        final ShortVideoFeedApi.StoryFeedPager story = pager;
        CenterThreadPool.run(() -> {
            List<ShortVideoItem> result;
            try {
                result = home == null ? story.fetchPage() : home.fetchPage();
            } catch (Exception failure) {
                Logu.d(TAG, "推荐续页未完成：" + failure.getClass().getSimpleName());
                result = java.util.Collections.emptyList();
            }
            final List<ShortVideoItem> batch = result;
            handler.post(() -> {
                if (destroyed || streamRequests != session) return;
                loadingFeed = false;
                if (batch.isEmpty()) {
                    if (firstBatch && items.isEmpty()) {
                        loadingLayout.setVisibility(View.GONE);
                        errorLayout.setVisibility(View.VISIBLE);
                        errorText.setText("获取视频列表失败");
                    } else if (home == null) {
                        feedEnded = true;
                        MsgUtil.showMsg("没有更多短视频了");
                    } else if (recommendAdvance == currentItem() && recommendAdvance != null) {
                        recommendRetry = recommendAdvance;
                        showPlayHint("暂未取到下一批，点此重试");
                    }
                    recommendAdvance = null;
                    return;
                }
                int start = items.size();
                if (firstBatch) {
                    //重试/刷新：旧列表可能是半截失败数据，先清掉再加，避免出现重复页
                    if (streamRequests != null) streamRequests.clearWindow();
                    releasePrebuffer();
                    items.clear();
                    start = 0;
                }
                items.addAll(batch);
                if (firstBatch) {
                    adapter.notifyDataSetChanged();
                    loadingLayout.setVisibility(View.GONE);
                    errorLayout.setVisibility(View.GONE);
                    recyclerView.scrollToPosition(0);
                    //scrollToPosition 不触发滚动状态回调，这里显式起播第一页
                    currentIndex = -1;
                    onSnapTo(0);
                } else {
                    adapter.notifyItemRangeInserted(start, batch.size());
                    if (recommendAdvance != null && recommendAdvance == currentItem() && shellActive) {
                        hidePlayHint();
                        scrollTo(currentIndex + 1);
                    }
                }
                recommendAdvance = null;
            });
        });
    }

    /**
     * 缓存信息流：后台扫描缓存目录并展开成条目，空缓存给出可重试的提示。
     * 与远程推荐流不同，这里只读本地文件，完全不发网络请求。
     */
    private void loadLocalFeed(boolean first) {
        if (destroyed || loadingFeed) return;
        loadingFeed = true;
        if (first) {
            loadingLayout.setVisibility(View.VISIBLE);
            errorLayout.setVisibility(View.GONE);
        }
        final int generation = ++localScanGeneration;
        CenterThreadPool.run(() -> {
            ArrayList<ShortVideoItem> result;
            try {
                result = LocalFeedItems.load();
            } catch (RuntimeException failure) {
                Logu.d(TAG, "缓存扫描未完成：" + failure.getClass().getSimpleName());
                result = new ArrayList<>();
            }
            final ArrayList<ShortVideoItem> batch = result;
            handler.post(() -> {
                if (destroyed || generation != localScanGeneration) return;
                loadingFeed = false;
                loadingLayout.setVisibility(View.GONE);
                if (batch.isEmpty()) {
                    items.clear();
                    if (adapter != null) adapter.notifyDataSetChanged();
                    errorLayout.setVisibility(View.VISIBLE);
                    errorText.setText("还没有缓存视频，先去缓存一些再回来刷吧");
                    return;
                }
                errorLayout.setVisibility(View.GONE);
                items.clear();
                items.addAll(batch);
                adapter.notifyDataSetChanged();
                recyclerView.scrollToPosition(0);
                currentIndex = -1;
                onSnapTo(0);
            });
        });
    }

    private void maybeLoadMore() {
        if (loadingFeed || feedEnded) return;
        if (items.size() - currentIndex <= LOAD_MORE_THRESHOLD) loadFeed(false);
    }

    private void loadRelated(long anchorAid) {
        if (relatedLoading || destroyed) return;
        relatedLoading = true;
        final ShortVideoStreamRequests session = streamRequests;
        MsgUtil.showMsg("正在为你推荐相关视频…");
        CenterThreadPool.run(() -> {
            final List<ShortVideoItem> batch = pager.fetchRelated(anchorAid);
            handler.post(() -> {
                if (destroyed || streamRequests != session) return;
                relatedLoading = false;
                if (batch.isEmpty()) {
                    feedEnded = true;
                    MsgUtil.showMsg("没有更多短视频了");
                    return;
                }
                int start = items.size();
                items.addAll(batch);
                adapter.notifyItemRangeInserted(start, batch.size());
                scrollTo(start);
            });
        });
    }

    // ---------------------------------------------------------------- 播放切换

    private void onSnapTo(int position) {
        if (position < 0 || position >= items.size()) return;
        if (position == currentIndex) return;

        ShortVideoPagerAdapter.Holder previous = holderAt(currentIndex);
        if (previous != null) {
            previous.showCover(true);
            previous.setPlaying(false);
            previous.setBuffering(false);
        }
        endSpeedBoost();
        currentIndex = position;
        recommendAdvance = null;
        recommendRetry = null;
        userPaused = false;
        hidePlayHint();
        //每换一条：操作栏先亮一下，3.5 秒后自动收起（双击仍可随时叫出来）
        setControlsVisible(true);
        if (localFeed) {
            playCurrentLocal(position);
            return;
        }
        int preferred = NetworkPlaybackQuality.preferredQuality(getContext());
        int quality = PlaybackQualityPolicy.effective(preferred);
        prefetchUpcoming(position, quality);
        playCurrent(position, quality);
        armPrebuffer(position + 1, quality);
        maybeLoadMore();
        if (getActivity() instanceof ShortVideoPlayerActivity) {
            ((ShortVideoPlayerActivity) getActivity()).onFeedAnchorChanged();
        }
    }

    private void playCurrent(int position) {
        int preferred = NetworkPlaybackQuality.preferredQuality(getContext());
        playCurrent(position, PlaybackQualityPolicy.effective(preferred));
    }

    /** 缓存条目直接读本地文件：不走取流请求，也不启用网络单文件代理/预缓冲。 */
    private void playCurrentLocal(int position) {
        localPosition.newClip();
        userPaused = false;
        beginLocalPlayback(position);
    }

    private void beginLocalPlayback(int position) {
        if (position < 0 || position >= items.size() || destroyed) return;
        localActiveAttempt = true;
        if (!localForeground) {
            localRestartPending = true;
            return;
        }
        localRestartPending = false;
        cancelPendingLocalOpen();
        handler.removeCallbacks(progressRunnable);
        if (userPaused) setControlsVisible(true);
        surfaceRetry = 0; // Do not inherit another clip's exhausted Surface wait budget.
        ++playToken;
        cancelWatchdog();
        prepared = false;
        // Do not let the previous clip keep producing audio during a surface/worker wait.
        if (player != null) {
            try { if (player.isPlaying()) player.pause(); } catch (Throwable ignored) { }
            dropPlayer();
        }
        ShortVideoItem item = items.get(position);
        activeStream = null;
        mayResolveAgainBeforeFirstFrame = false;
        attempts = ShortMediaAttempts.local(SharedPreferencesUtil.getBoolean("player_codec", true));
        firstFrameShown = false;
        showPlayHint("正在加载…");
        syncLocalHolder(holderAt(position));
        setStatus("本地缓存起播");
        startPlayback(item, position);
    }

    private ShortVideoStreamRequests.Key streamKey(ShortVideoItem item, int quality) {
        return new ShortVideoStreamRequests.Key(item.aid, Math.max(0, item.cid), quality);
    }

    private void playCurrent(int position, int quality) {
        if (localFeed) {
            playCurrentLocal(position);
            return;
        }
        mayResolveAgainBeforeFirstFrame = true;
        activeRequestQuality = quality;
        resolveCurrent(position, quality, null, null);
    }

    private void resolveCurrent(int position, int quality, List<String> exhausted, String failure) {
        final ShortVideoStreamRequests session = streamRequests;
        if (session == null || position < 0 || position >= items.size()) return;
        activeStream = null;
        ShortVideoItem item = items.get(position);
        ShortVideoStreamRequests.Key key = streamKey(item, quality);
        attempts = new ShortMediaAttempts(preferRelay,
                SharedPreferencesUtil.getBoolean("player_codec", true));
        firstFrameShown = false;
        showPlayHint(exhausted == null ? "正在加载…" : "正在重新获取播放地址…");
        ShortVideoPagerAdapter.Holder holder = holderAt(position);
        if (holder != null) holder.setBuffering(true);
        setStatus("取流中 aid=" + item.aid + " cid=" + item.cid);
        final int target = ++playToken;
        session.requestCurrent(key, result -> {
            if (destroyed || session != streamRequests || target != playToken || currentIndex != position
                    || currentItem() != item) return;
            if (!result.isSuccess()) {
                ShortVideoPagerAdapter.Holder h = holderAt(position);
                if (h != null) h.setBuffering(false);
                setStatus("取流失败：" + result.error);
                showPlayHint("取流失败：" + result.error + "，点击重试");
                MsgUtil.showMsg("获取播放地址失败");
                return;
            }
            activeStream = result;
            result.applyTo(item);
            if (exhausted != null) {
                // A new playurl response can repeat the same expired CDN URLs. Never
                // spin on those automatically; explicit retry still obtains fresh URLs.
                if (item.videoUrlList.isEmpty()) item.videoUrlList.add(item.videoUrl);
                item.videoUrlList.removeAll(exhausted);
                if (item.videoUrlList.isEmpty()) {
                    showTerminalPlaybackFailure(failure);
                    return;
                }
            }
            if (exhausted != null || !trySwapPrebuffer(position, key)) startPlayback(item, position);
        });
    }

    // ---------------------------------------------------------------- 预取与预缓冲

    private void prefetchUpcoming(int fromPosition, int quality) {
        ShortVideoStreamRequests session = streamRequests;
        if (session == null) return;
        List<ShortVideoStreamRequests.Key> upcoming = new ArrayList<>(PREFETCH_AHEAD);
        for (int i = fromPosition + 1; i <= fromPosition + PREFETCH_AHEAD && i < items.size(); i++) {
            ShortVideoItem item = items.get(i);
            if (item != null) upcoming.add(streamKey(item, quality));
        }
        session.setUpcoming(upcoming);
    }

    private boolean prebufferEnabled() {
        return SharedPreferencesUtil.getBoolean("short_video_prebuffer", false);
    }

    /**
     * 实验性预缓冲：为 position 起第二播放器实例，不挂 Surface 只 prepareAsync
     * （start-on-prepared 已关，prepare 完不会出声）。手表扛不住多个硬解实例
     * （见类注释），所以放在实验室开关后面、默认关闭；任何一步失败都静默回落
     * 「纯预取地址」模式，不影响正常播放。
     */
    private void armPrebuffer(int position, int quality) {
        releasePrebuffer();
        final ShortVideoStreamRequests session = streamRequests;
        if (session == null || position < 0 || position >= items.size() || !prebufferEnabled() || destroyed) return;
        final ShortVideoItem item = items.get(position);
        if (item == null) return;
        final ShortVideoStreamRequests.Key key = streamKey(item, quality);
        final int token = ++preloadToken;
        session.requestPrebuffer(key, result -> {
            if (destroyed || session != streamRequests || token != preloadToken || preloadPlayer != null
                    || position >= items.size() || items.get(position) != item || !result.isSuccess()) return;
            final String raw = result.firstUrl();
            if (TextUtils.isEmpty(raw)) return;
            final String url = ShortVideoFeedApi.upgradeMediaUrl(raw);
            try {
                IjkMediaPlayer mp = IjkBackend.createPlayer();
                // 提前登记，setDataSource/prepareAsync 失败时也由 releasePrebuffer 回收。
                preloadPlayer = mp;
                preloadPosition = position;
                preloadKey = key;
                preloadPrepared = false;
                applyPlayerOptions(mp, false);
                if (preferRelay) {
                    //与正式起播一致：预缓冲也带完整候选，命中后首个 CDN 失败时代理内部可换线路。
                    preloadProxy = shortProxy(enhancedShorts ? raw : url, result.candidateUrls());
                    mp.setDataSource(preloadProxy.url());
                } else {
                    mp.setDataSource(url, PlayerApi.anonymousMediaHeaders());
                }
                mp.setOnPreparedListener(x -> {
                    if (x == preloadPlayer && token == preloadToken && !destroyed) {
                        preloadPrepared = true;
                        Logu.d(TAG, "预缓冲就绪 pos=" + preloadPosition);
                    }
                });
                mp.setOnErrorListener((x, what, extra) -> {
                    if (x == preloadPlayer && token == preloadToken) {
                        Logu.d(TAG, "预缓冲失败 what=" + what);
                        releasePrebuffer();
                    }
                    return true;
                });
                mp.prepareAsync();
                Logu.d(TAG, "预缓冲启动 pos=" + position);
            } catch (Throwable e) {
                Logu.d(TAG, "预缓冲启动失败：" + e);
                releasePrebuffer();
            }
        });
    }

    /** 丢弃预缓冲实例（同 dropPlayer：release 可能阻塞，扔后台做）。代次先作废，迟到回调全灭。 */
    private void releasePrebuffer() {
        if (streamRequests != null) streamRequests.clearPrebuffer();
        preloadPosition = -1;
        preloadKey = null;
        preloadPrepared = false;
        preloadToken++;
        if (preloadProxy != null) {
            preloadProxy.close();
            preloadProxy = null;
        }
        final IjkMediaPlayer old = preloadPlayer;
        preloadPlayer = null;
        if (old == null) return;
        try {
            old.setSurface(null);
        } catch (Throwable ignored) {
        }
        SHORT_PLAYER_OPS.execute(() -> {
            try {
                old.release();
            } catch (Throwable ignored) {
            }
        });
    }

    /**
     * 预缓冲命中：下一条已经在第二实例上 prepare 完成，直接把实例换过来，
     * 省掉一次完整的 reset+prepare（弱网下这是数秒级的差距）。状态必须完全
     * 对得上才走这条路；换实例出任何异常都清场回落常规 startPlayback。
     */
    private boolean trySwapPrebuffer(int position, ShortVideoStreamRequests.Key key) {
        if (preloadPlayer == null || !preloadPrepared || preloadPosition != position || !key.equals(preloadKey))
            return false;
        final IjkMediaPlayer mp = preloadPlayer;
        final int token = ++playToken;
        try {
            preloadToken++;   // outstanding 的后台取流/迟到回调全部作废
            preloadPlayer = null;
            preloadPosition = -1;
            preloadKey = null;
            preloadPrepared = false;
            dropPlayer();     //旧实例后台 release，不做 reset（避免被卡死的 native 读线程拖住）
            player = mp;
            activeProxy = preloadProxy;
            preloadProxy = null;
            prepared = false;
            firstFrameShown = false;
            userPaused = false;
            cancelWatchdog();
            player.setSurface(videoSurface);
            bindPlayerListeners(player, token);
            Logu.d(TAG, "预缓冲命中 pos=" + position);
        } catch (Throwable e) {
            Logu.d(TAG, "预缓冲换实例失败，回落常规起播：" + e);
            dropPlayer();
            return false;
        }
        ShortVideoPagerAdapter.Holder holder = holderAt(position);
        if (holder != null) {
            holder.setBuffering(true);
            holder.setPlaying(true);
        }
        showPlayHint("解码中…");
        setStatus("预缓冲命中 aid=" + items.get(position).aid);
        //补齐 onPrepared 的全部副作用（比例适配/增益/起播/首帧看门狗）
        handlePlayerPrepared(player, token);
        return true;
    }

    /**
     * onPrepared 的全部副作用，独立成方法：常规起播与预缓冲换实例（trySwapPrebuffer，
     * 那条路 prepare 早已完成、监听器不会再次回调）共用同一份逻辑。
     */
    private void handlePlayerPrepared(IMediaPlayer x, int token) {
        prepared = true;
        setStatus("已准备 dur=" + getDurationSafe() + "ms");
        showPlayHint("解码中…");
        //按视频自身宽高比把画面放进容器（contain，留黑边），
        //此前 TextureView 恒为 match_parent，任何非容器比例的稿件都会被拉伸
        applyVideoAspect(x);
        //无极调音：与播放页共用 player_volume_gain（0~100 → 0~1 软件增益）。
        //ijk 的 setVolume 是实例级采样乘算，短视频换条会 dropPlayer 重建实例，
        //所以每次 prepared 都要重套，否则增益永远只对上一次设置的实例生效
        try {
            float gain = Math.max(0f, Math.min(1f,
                    SharedPreferencesUtil.getFloat("player_volume_gain", 100f) / 100f));
            if (gain < 0.999f) x.setVolume(gain, gain);
        } catch (Throwable ignored) {
        }
        if (localFeed && localPosition.resumeMs() > 0) {
            try {
                int position = localPosition.resumeMs();
                localPosition.seekRequested(position);
                x.seekTo(position);
            } catch (Throwable failure) {
                onAttemptFailed(token, "恢复本地播放进度失败");
                return;
            }
        }
        if (!userPaused && shellActive && (!localFeed || localForeground)) {
            try {
                x.start();
            } catch (Throwable ignored) {
            }
        }
        ShortVideoPagerAdapter.Holder holder = holderAt(currentIndex);
        if (localFeed) {
            syncLocalHolder(holder);
            if (userPaused) {
                // A restored paused clip might not render until resumed.
                cancelWatchdog();
                if (!firstFrameShown) showPlayHint("已暂停，点击继续播放");
            } else if (!firstFrameShown) {
                armWatchdog(token, FIRST_FRAME_TIMEOUT_MS);
            }
        } else {
            if (holder != null) holder.setBuffering(false);
            //prepare 完成只代表解码器就绪，画面还没出来：换一段更短的看门狗盯首帧
            armWatchdog(token, FIRST_FRAME_TIMEOUT_MS);
        }
        handler.removeCallbacks(progressRunnable);
        handler.post(progressRunnable);
    }

    /** 外套页（长按音量键弹出无极调音）实时回调入口 */
    public void applyVolumeGainFromPanel(float gain) {
        applyVolumeGain(gain);
    }

    /** 每条视频的操作栏长按音量键 → 无极调音面板的实时回调 */
    @Override
    public void onVolumeGain(float gain) {
        applyVolumeGain(gain);
    }

    /** 把指定的软件增益套到当前短视频实例（音量面板拖动时实时调用） */
    private void applyVolumeGain(float gain) {
        if (player == null) return;
        try {
            player.setVolume(VolumeGainPanel.clamp(gain), VolumeGainPanel.clamp(gain));
        } catch (Throwable ignored) {
        }
    }

    /**
     * 按候选顺序取地址。
     *
     * <p>playurl 下发的首地址经常是 PCDN（{@code *.edge.mountaintoys.cn:4483} 这类），
     * 移动网络下不一定连得上；{@link com.RobinNotBad.BiliClient.api.PlayerApi#buildMediaCandidates}
     * 已经把列表排成「官方 CDN 优先、PCDN 兜底」，这里按下标逐个试。
     */
    private String resolveCandidate(ShortVideoItem item) {
        int candidateIndex = attempts.candidate();
        ArrayList<String> list = item.videoUrlList;
        if (list != null && !list.isEmpty()) {
            if (candidateIndex < 0 || candidateIndex >= list.size()) return null;
            return list.get(candidateIndex);
        }
        return candidateIndex == 0 ? item.videoUrl : null;
    }

    private void startPlayback(ShortVideoItem item, int position) {
        if (localFeed && !localForeground) return;
        if (!surfaceReady) {
            //surface 还没建好（进页面第一帧）：等 surfaceCreated 再挂。重试要封顶，
            //否则页面被系统悄悄销毁时这里会一直 post 自己
            ShortVideoPagerAdapter.Holder holder = holderAt(position);
            if (holder != null) holder.setBuffering(true);
            if (surfaceRetry++ > 25) {
                surfaceRetry = 0;
                if (localFeed) showTerminalPlaybackFailure("播放器初始化超时");
                else showPlayHint("播放器初始化超时，点击重试");
                return;
            }
            final int surfaceToken = playToken;
            textureView.postDelayed(() -> {
                if (!destroyed && surfaceToken == playToken && currentIndex == position && currentItem() == item)
                    startPlayback(item, position);
            }, 200);
            return;
        }
        surfaceRetry = 0;

        final boolean local = localFeed;
        final String playUrl = local ? item.localPath : resolveCandidate(item);
        if (TextUtils.isEmpty(playUrl)) {
            setStatus(local ? "本地文件不存在" : "没有可用的播放地址 aid=" + item.aid);
            if (local) showTerminalPlaybackFailure("缓存文件不存在");
            else showPlayHint("没有可用的播放地址，点击重试");
            return;
        }
        final int token = ++playToken;
        prepared = false;
        firstFrameShown = false;
        if (!local) userPaused = false;
        cancelWatchdog();
        //这里绝不能 reset()：本方法由 onScrollStateChanged 回调，跑在主线程，而 reset 内部
        //SDL_WaitThread 等 native 读线程退出的等待没有超时——上一条还在 prepare/连 CDN 时
        //滑到下一条，主线程就被拖住，系统判 10 秒无输入响应直接 ANR（线上 SM-R920 一条）。
        //沿用 dropPlayer 的既有做法：旧实例丢给后台 release（但改为单线程 FIFO）；
        //新实例（含首次创建）排在同一个 FIFO 之后回主线程创建，旧 release 完成前不再并存第二个实例。
        dropPlayer();
        final PendingLocalOpen pending = local ? new PendingLocalOpen() : null;
        if (local) {
            localPosition.retire(-1); // Preserve unresolved seek target across decoder retry.
            pendingLocalOpen = pending;
        }
        SHORT_PLAYER_OPS.execute(() -> {
            if (local) {
                LocalCacheDataSource opened = null;
                try {
                    opened = LocalCacheDataSource.open(
                            com.RobinNotBad.BiliClient.util.FileUtil.getVideoDownloadPath(), playUrl);
                } catch (java.io.IOException | RuntimeException unavailable) {
                    // Generic failure only, never the private path in an exception.
                }
                if (!pending.publish(opened)) {
                    closeLocalSource(opened);
                    return;
                }
            }
            if (!handler.post(() -> {
                if (destroyed || token != playToken || currentIndex != position || currentItem() != item
                        || (local && (!localForeground || pending != pendingLocalOpen))) {
                    if (local) {
                        if (pendingLocalOpen == pending) pendingLocalOpen = null;
                        closeLocalSourceAsync(pending.cancel());
                    }
                    return;
                }
                LocalCacheDataSource opened = null;
                if (local) {
                    pendingLocalOpen = null;
                    opened = pending.take();
                    if (opened == null) {
                        showTerminalPlaybackFailure("缓存文件已删除、仍在下载或不可读");
                        return;
                    }
                }
                if (!surfaceReady) {
                    closeLocalSourceAsync(opened);
                    startPlayback(item, position);
                    return;
                }
                createAndStartPlayback(item, position, playUrl, token, opened);
            }) && local) {
                closeLocalSource(pending.cancel());
            }
        });
    }

    /** 在旧实例 release 完成（SHORT_PLAYER_OPS FIFO 之后）于主线程创建新实例并 prepare。 */
    private void createAndStartPlayback(ShortVideoItem item, int position, String playUrl, int token,
                                        LocalCacheDataSource opened) {
        ensurePlayer();
        if (player == null) {
            closeLocalSourceAsync(opened);
            if (localFeed) showTerminalPlaybackFailure("此设备无法使用内置播放器");
            return;
        }
        // Transferred source always closes after native release, including setDataSource failure.
        activeLocalSource = opened;
        try {
            player.setSurface(videoSurface);
            bindPlayerListeners(player, token);
            if (localFeed) {
                // Native receives no private path or file protocol. Cache containers remain
                // auto-probed, including third-party MPEG-TS stored as video.mp4.
                player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "protocol_whitelist", "ijkmediadatasource");
                player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "format_whitelist",
                        "mov,mpegts,flv,matroska,webm,avi");
                player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "enable_drefs", 0);
                player.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "use_absolute_path", 0);
                player.setDataSource(opened);
            } else {
                String mediaUrl = ShortVideoFeedApi.upgradeMediaUrl(playUrl);
                if (attempts.proxy()) {
                    // The relay owns the entire candidate set. Native gets only its loopback capability.
                    activeProxy = shortProxy(enhancedShorts ? playUrl : mediaUrl, item.videoUrlList);
                    player.setDataSource(activeProxy.url());
                } else {
                    // Native redirects are opaque to Java: never hand it an account cookie.
                    player.setDataSource(mediaUrl, PlayerApi.anonymousMediaHeaders());
                }
            }
            player.setScreenOnWhilePlaying(true);
            player.prepareAsync();
        } catch (Throwable e) {
            onAttemptFailed(token, "起播失败：" + e.getClass().getSimpleName());
            return;
        }
        showPlayHint("准备中…");
        setStatus("准备中 aid=" + item.aid + " 候选#" + (attempts.candidate() + 1)
                + (attempts.soft() ? " 强制软解" : ""));
        Logu.d(TAG, "prepare aid=" + item.aid + " cand=" + attempts.candidate()
                + " soft=" + attempts.soft());
        ShortVideoPagerAdapter.Holder holder = holderAt(position);
        if (localFeed) syncLocalHolder(holder);
        else if (holder != null) {
            holder.setBuffering(true);
            holder.setPlaying(true);
        }
        armWatchdog(token, PREPARE_TIMEOUT_MS);
    }

    /**
     * 这一次起播失败了。按「换线路 → 换软解 → 首帧前重新取流一次」处理，<b>绝不自动跳下一条</b>。
     *
     * <p>v1 是"一失败就自动跳下一条"，而同一条在 prepare 卡死时 native 实例还挂在 connect 上，
     * 下一条 reset() 复用它就会跟着卡住，于是连着几条一起判死——用户看到的是"满屏报错"。
     * 现在同一条自己把能试的都试完，再不行就停在封面上，由用户决定重试还是上滑跳过。
     */
    private void onAttemptFailed(final int token, String reason) {
        if (destroyed || token != playToken) return;
        cancelWatchdog();
        prepared = false;
        ShortVideoPagerAdapter.Holder holder = holderAt(currentIndex);
        if (holder != null) holder.setBuffering(false);
        setStatus("失败：" + reason);
        Logu.e(TAG, "播放失败 aid=" + (currentItem() == null ? 0 : currentItem().aid) + "：" + reason);

        final ShortVideoItem item = currentItem();
        if (item == null) return;
        final int position = currentIndex;

        //不管是换线路还是换解码器，都换一个新实例：prepare 卡死的实例可能还挂在 connect 上，
        //reset() 复用它会在 UI 线程等它（见 dropPlayer 注释）
        dropPlayer();

        if (attempts.advance(firstFrameShown, localFeed ? 1 : item.videoUrlList == null ? 1 : item.videoUrlList.size())) {
            final int retryToken = ++playToken;
            showPlayHint(attempts.soft() ? "改用软解重试…" : "正在重试播放线路…");
            handler.postDelayed(() -> {
                if (destroyed || retryToken != playToken || currentIndex != position || currentItem() != item) return;
                startPlayback(item, position);
            }, RETRY_DELAY_MS);
            return;
        }
        // A prefetched URL can have expired before the first media byte arrives.
        // Re-resolve once only, for the same video/part and requested quality. Do
        // not auto-restart a video that had already produced a frame.
        if (!localFeed && mayResolveAgainBeforeFirstFrame && activeStream != null && streamRequests != null) {
            mayResolveAgainBeforeFirstFrame = false;
            streamRequests.forget(activeStream);
            List<String> exhausted = new ArrayList<>(item.videoUrlList);
            if (exhausted.isEmpty()) exhausted.add(item.videoUrl);
            resolveCurrent(position, activeRequestQuality, exhausted, reason);
            return;
        }
        showTerminalPlaybackFailure(reason);
    }

    private void showTerminalPlaybackFailure(String reason) {
        if (localFeed) {
            localActiveAttempt = false;
            localRestartPending = false;
            handler.removeCallbacks(progressRunnable);
            cancelPendingLocalOpen();
            if (player != null) dropPlayer();
        }
        if (streamRequests != null) streamRequests.forget(activeStream);
        activeStream = null;
        ShortVideoPagerAdapter.Holder holder = holderAt(currentIndex);
        if (holder != null) {
            holder.setBuffering(false);
            if (localFeed) {
                holder.showCover(true);
                holder.setPlaying(false);
            }
        }
        playToken++;   //已经换掉实例了，把它的迟到回调一并作废
        showPlayHint(reason + "，点击重试或上滑跳过");
        MsgUtil.showMsg("这条视频播不了，点提示可以重试");
    }

    /** 单个看门狗：换阶段时重新赋值，removeCallbacks 才能准确撤掉上一个 */
    private Runnable watchdog;

    private void cancelWatchdog() {
        if (watchdog != null) {
            handler.removeCallbacks(watchdog);
            watchdog = null;
        }
    }

    /**
     * 布一个看门狗。
     *
     * <p>两段计时：prepare 阶段用 {@link #PREPARE_TIMEOUT_MS}，prepare 完成到首帧用
     * {@link #FIRST_FRAME_TIMEOUT_MS}——原来只有一个 8 秒的粗暴计时，冷连接稍微慢一点就被判死，
     * 而且它不认代次，换条之后旧看门狗醒来会把新条目一起判死。
     */
    private void armWatchdog(final int token, long delayMs) {
        cancelWatchdog();
        watchdog = () -> {
            watchdog = null;
            if (destroyed || token != playToken) return;
            if (localFeed) {
                if (!localForeground || (prepared && userPaused)) return;
            } else if (!shellActive || userPaused) {
                //用户翻到右侧页或手动暂停：画面本来就不该出，这不算失败。等回来再看
                armWatchdog(token, FIRST_FRAME_TIMEOUT_MS);
                return;
            }
            if (!prepared) {
                onAttemptFailed(token, "起播超时（prepared=false，surface=" + surfaceReady + "）");
            } else if (!firstFrameShown) {
                onAttemptFailed(token, "解码了但一直没出画（prepared=true）");
            }
        };
        handler.postDelayed(watchdog, delayMs);
    }

    /**
     * 播放状态/失败提示。
     *
     * <p>与调试状态行分开：这一行是给普通用户看的加载态——「正在加载…」→「解码中…」→（出画后消失）；
     * 失败时显示原因并且可以点一下重试。之前失败就是一块没有任何信息的封面，
     * 既没法判断卡在哪一步，用户也不知道能不能重试。
     */
    private void showPlayHint(String text) {
        if (textPlayHint == null) return;
        hintToken++;
        textPlayHint.setText(text);
        textPlayHint.setVisibility(View.VISIBLE);
    }

    /**
     * 操作结果也走这一行：点赞/收藏/评论到底成没成，用户抬头就能看见。
     *
     * <p>为什么不用 Toast 就完事：Snackbar/Toast 位置不固定、容易错过，而这个页面之前
     * 已经证明"屏幕上那行字"是唯一能被用户准确复述的诊断信息（截图里就是它）。
     * 4 秒后自动收起，播放状态变化时会顶掉它（{@link #hintToken} 保证旧的收起不会误清新的提示）。
     */
    private void showActionHint(String text) {
        showPlayHint(text);
        final int token = hintToken;
        handler.postDelayed(() -> {
            if (token == hintToken) hidePlayHint();
        }, 4000);
    }

    private void hidePlayHint() {
        if (textPlayHint == null) return;
        hintToken++;
        textPlayHint.setVisibility(View.GONE);
    }

    /**
     * 页面内状态行：**只写日志，不再上屏**。
     *
     * <p>原先在「允许Logu.d」打开时会把「首帧已出 aid=…」这类调试文字画在视频画面上，
     * 正式包里一旦用户（或我们调试时）开了那个开关，短视频页就会一直挂着一行诊断文字，
     * 观感像是 bug。诊断信息保留在 logcat 与 app-log.txt 里，排障不受影响。
     */
    private void setStatus(String text) {
        if (textStatus != null) textStatus.setVisibility(View.GONE);
        Logu.d("短视频", text);
    }

    private void onVideoCompleted() {
        if (localFeed) {
            if (!localForeground || userPaused) return;
            int next = currentIndex + 1;
            if (next < items.size()) {
                scrollTo(next);
            } else if (items.size() == 1) {
                //只有一条时 scrollTo 不会触发换页回调，直接从头重播
                playCurrentLocal(0);
            } else if (!items.isEmpty()) {
                //刷完一轮直接跳回第一条（不用长距离平滑滚动），保持「可刷」不断档
                int completedToken = playToken;
                int completedIndex = currentIndex;
                recyclerView.scrollToPosition(0);
                recyclerView.post(() -> {
                    if (!destroyed && localForeground && playToken == completedToken
                            && currentIndex == completedIndex) onSnapTo(0);
                });
            }
            return;
        }
        int next = currentIndex + 1;
        if (next < items.size()) {
            scrollTo(next);
            return;
        }
        ShortVideoItem item = currentItem();
        if (recommendFeed != null && item != null) {
            if (!shellActive) return;
            recommendAdvance = item;
            showPlayHint("正在加载下一批推荐…");
            loadFeed(false);
            return;
        }
        if (item == null || feedEnded) {
            MsgUtil.showMsg("没有更多短视频了");
            return;
        }
        loadRelated(item.aid);
    }

    /** 切到某一页：smoothScroll 会走翻页动画并触发 IDLE 回调，由 onSnapTo 接管换源 */
    private void scrollTo(int position) {
        if (position < 0 || position >= items.size()) return;
        recyclerView.smoothScrollToPosition(position);
    }

    // ---------------------------------------------------------------- 控制栏

    private void setControlsVisible(boolean visible) {
        controlsVisible = visible;
        if (adapter != null) adapter.setControlsVisibleState(visible);
        applyControlsToCurrent();
        handler.removeCallbacks(hideControlsRunnable);
        if (visible && (!localFeed || !userPaused)) handler.postDelayed(hideControlsRunnable, AUTO_HIDE_MS);
    }

    /**
     * 把显隐状态落到当前这一页上。
     *
     * <p>v1 用 {@code animate().alpha(0)}：看不见但**仍然可以点**，用户会误触到"赞"，
     * 而且点了以后图标在看不见的地方变，看起来就是"点赞没反应"。现在改成 INVISIBLE +
     * 关闭子 View 的 enabled，收起时彻底不可交互。
     */
    private void applyControlsToCurrent() {
        ShortVideoPagerAdapter.Holder holder = holderAt(currentIndex);
        if (holder != null) holder.setControlsVisible(controlsVisible);
        if (btnBack != null) {
            btnBack.setVisibility(controlsVisible ? View.VISIBLE : View.INVISIBLE);
            btnBack.setEnabled(controlsVisible);
        }
    }

    @Override
    public void onControlsTouched() {
        handler.removeCallbacks(hideControlsRunnable);
        if (!localFeed || !userPaused) handler.postDelayed(hideControlsRunnable, AUTO_HIDE_MS);
    }

    /** 底栏播放/暂停键：与双击画面走同一入口 */
    @Override
    public void onTogglePlay() {
        togglePlay();
    }

    private void togglePlay() {
        if (localFeed) {
            if (!localForeground || !localActiveAttempt) return;
            userPaused = !userPaused;
            if (player != null && prepared) {
                try {
                    if (userPaused) player.pause();
                    else player.start();
                } catch (Throwable failure) {
                    onAttemptFailed(playToken, "本地播放状态切换失败");
                    return;
                }
                if (userPaused) {
                    cancelWatchdog();
                    if (!firstFrameShown) showPlayHint("已暂停，点击继续播放");
                } else if (!firstFrameShown) {
                    showPlayHint("解码中…");
                    armWatchdog(playToken, FIRST_FRAME_TIMEOUT_MS);
                } else hidePlayHint();
            }
            syncLocalHolder(holderAt(currentIndex));
            setControlsVisible(true);
            return;
        }
        if (player == null || !prepared) return;
        if (recommendAdvance != null || recommendRetry != null) {
            recommendAdvance = null;
            recommendRetry = null;
            hidePlayHint();
        }
        if (player.isPlaying()) {
            player.pause();
            userPaused = true;
            ShortVideoPagerAdapter.Holder holder = holderAt(currentIndex);
            if (holder != null) holder.setPlaying(false);
        } else {
            userPaused = false;
            player.start();
            ShortVideoPagerAdapter.Holder holder = holderAt(currentIndex);
            if (holder != null) holder.setPlaying(true);
        }
        setControlsVisible(true);
    }

    // ---------------------------------------------------------------- 手势

    private void setupGestures(View root) {
        gestureDetector = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
                //点在操作栏/底栏/返回键/提示条上不算"点画面"，交给它们自己的点击事件
                if (isOnControls(e)) return false;
                //单击只负责操作栏显隐：收起时叫出来，显示时收回去
                setControlsVisible(!controlsVisible);
                return true;
            }

            @Override
            public boolean onDoubleTap(@NonNull MotionEvent e) {
                if (!controlsVisible) {
                    //控件收着的时候没有别的入口，双击先把它叫出来
                    setControlsVisible(true);
                    return true;
                }
                if (isOnControls(e)) return false;
                togglePlay();
                return true;
            }

            @Override
            public void onLongPress(@NonNull MotionEvent e) {
                if (controlsVisible && isOnControls(e)) return;
                if (root instanceof FeedGestureLayout && startSpeedBoost()) {
                    ((FeedGestureLayout) root).lockPagingForPress(e);
                }
            }
        });
        //必须挂在 dispatchTouchEvent 这一级（见 FeedGestureLayout 注释）：根布局的
        //OnTouchListener 收不到事件——下面的 RecyclerView 会对 ACTION_DOWN 无条件返回 true
        //把触摸消费掉；即使收到了，返回 false 也接不到 UP，手势检测器永远确认不了一次点击
        if (root instanceof FeedGestureLayout) {
            FeedGestureLayout gestureRoot = (FeedGestureLayout) root;
            gestureRoot.setGestureDetector(gestureDetector);
            gestureRoot.setOnTouchEnd(this::endSpeedBoost);
        }
    }

    /** 这一下点在实际可见的控件上吗？ */
    private boolean isOnControls(MotionEvent e) {
        int x = (int) e.getRawX();
        int y = (int) e.getRawY();
        Rect rect = new Rect();
        ShortVideoPagerAdapter.Holder holder = holderAt(currentIndex);
        if (holder != null) {
            if (hitsShownControl(holder.actionColumn, rect, x, y)) return true;
            if (hitsShownControl(holder.bottomInfo, rect, x, y)) return true;
        }
        //返回键和加载/失败提示条也是可点的，别被当成"点画面"顺手暂停
        return hitsShownControl(btnBack, rect, x, y) || hitsShownControl(textPlayHint, rect, x, y);
    }

    private static boolean hitsShownControl(View control, Rect rect, int x, int y) {
        // API 19/21 的 getGlobalVisibleRect 只计算布局与祖先裁切，INVISIBLE
        // 控件仍可能有非空矩形。在小屏底栏覆盖画面中心时不可误吞揭栏手势。
        return control != null && control.isShown()
                && control.getGlobalVisibleRect(rect) && rect.contains(x, y);
    }

    private boolean startSpeedBoost() {
        final IjkMediaPlayer current = player;
        if (current == null || !prepared || speedBoostPlayer != null) return false;
        if (!SharedPreferencesUtil.getBoolean("player_longclick", true)) return false;
        try {
            if (!current.isPlaying()) return false;
            float rate = current.getSpeed(1f);
            speedBeforeBoost = rate > 0f && !Float.isInfinite(rate) ? rate : 1f;
            current.setSpeed(BOOST_SPEED);
            speedBoostPlayer = current;
        } catch (Throwable ignored) {
            return false;
        }
        MsgUtil.showMsg("2.0x 倍速播放中");
        return true;
    }

    private void endSpeedBoost() {
        final IjkMediaPlayer old = speedBoostPlayer;
        speedBoostPlayer = null;
        if (old == null || old != player) return;
        try {
            old.setSpeed(speedBeforeBoost);
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------- 进度

    private void updateProgress() {
        if (destroyed || player == null || !prepared || currentIndex < 0) return;
        ShortVideoPagerAdapter.Holder holder = holderAt(currentIndex);
        if (holder == null) return;
        try {
            if (localFeed) {
                int actual = playerPositionSafe(player);
                localPosition.observe(actual);
                holder.updateProgress(localPosition.displayPosition(actual), (int) player.getDuration());
            } else holder.updateProgress((int) player.getCurrentPosition(), (int) player.getDuration());
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------- 操作栏回调

    @Override
    public void onLike(ShortVideoItem item, int position) {
        if (localFeed) return;
        ShortVideoPagerAdapter.Holder holder = holderAt(position);
        if (holder == null) {
            showActionHint("点赞没生效：当前页状态已失效，重新滑一下再试");
            return;
        }
        if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) {
            showActionHint("还没有登录，先登录再点赞");
            MsgUtil.showMsg("还没有登录，先登录再点赞");
            return;
        }
        final boolean target = !holder.liked;
        showActionHint(target ? "正在点赞…" : "正在取消点赞…");
        CenterThreadPool.run(() -> {
            try {
                //接口是靠返回码表达失败的（-101 未登录 / -111 csrf 失效 / -403 风控 / 65006 重复点赞）。
                //v1 丢弃返回值，本地照样翻图标，用户以为点上了，其实服务端根本没记下来
                int code = LikeCoinFavApi.like(item.aid, target ? 1 : 0);
                if (code != 0) {
                    String reason = likeFailReason(code);
                    Logu.e("short-video", "点赞失败 aid=" + item.aid + " code=" + code);
                    handler.post(() -> {
                        showActionHint(reason);
                        MsgUtil.showMsg(reason);
                    });
                    return;
                }
                item.likeCount += target ? 1 : -1;
                if (item.likeCount < 0) item.likeCount = 0;
                item.likeState = target ? 1 : 0;
                final long finalCount = item.likeCount;
                handler.post(() -> {
                    holder.liked = target;
                    ToolsUtil.setVectorIcon(holder.iconLike, target ? R.drawable.icon_like_1 : R.drawable.icon_like_0);
                    holder.textLike.setText(finalCount > 0 ? ShortVideoItem.formatCount(finalCount) : "点赞");
                    showActionHint(target ? "已点赞" : "已取消点赞");
                });
            } catch (Exception e) {
                Logu.e("short-video", "点赞异常 aid=" + item.aid + "：" + e);
                handler.post(() -> {
                    String reason = (target ? "点赞失败：" : "取消点赞失败：")
                            + e.getClass().getSimpleName();
                    showActionHint(reason);
                    MsgUtil.showMsg(reason);
                });
            }
        });
    }

    /** 点赞接口返回码 → 用户看得懂的话 */
    private static String likeFailReason(int code) {
        switch (code) {
            case -101:
                return "还没有登录，先登录再点赞";
            case -111:
                return "登录状态已失效，请重新登录";
            case -403:
                return "操作过于频繁，被风控拦下了，稍后再试";
            case 65004:
                return "取消点赞失败，稍后再试";
            case 65006:
                return "已经点过赞了喵~";
            default:
                return "点赞失败，错误码：" + code;
        }
    }

    @Override
    public void onFav(ShortVideoItem item, int position) {
        if (localFeed) return;
        if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) {
            //AddFavoriteActivity 自己也会判这句然后 finish，先在这里明说，别让用户以为"点了没反应"
            showActionHint("还没有登录，先登录再收藏");
            MsgUtil.showMsg("还没有登录，先登录再收藏");
            return;
        }
        Intent intent = new Intent(getContext(), com.RobinNotBad.BiliClient.activity.video.info.AddFavoriteActivity.class);
        intent.putExtra("aid", item.aid);
        try {
            startActivity(intent);
            showActionHint("已打开收藏夹，选一个收藏夹即可");
        } catch (Throwable e) {
            Logu.e("short-video", "打开收藏夹失败 aid=" + item.aid + "：" + e);
            showActionHint("打开收藏夹失败：" + e.getClass().getSimpleName());
        }
    }

    @Override
    public void onComment(ShortVideoItem item, int position) {
        if (localFeed) return;
        if (getActivity() instanceof ShortVideoPlayerActivity) {
            //必须把当前这条的 aid 一起带过去：右侧三页是按锚点创建的，
            //锚点没设好时 ShortVideoShellAdapter 返回的是空壳 Fragment，翻过去只有一张白页
            ((ShortVideoPlayerActivity) getActivity())
                    .openPageFor(ShortVideoPlayerActivity.PAGE_REPLY, item.aid, item.bvid);
            showActionHint("正在打开评论…");
        } else {
            showActionHint("打开评论失败：页面已失效");
        }
    }

    @Override
    public void onMore(ShortVideoItem item, int position) {
        if (localFeed) return;
        Intent intent = new Intent(getContext(), ListChooseActivity.class);
        intent.putExtra("title", "更多操作");
        ArrayList<String> options = new ArrayList<>(Arrays.asList(
                "稍后再看", "投币 1 枚", "音量", "分享", "发送到消息", "查看视频详情", "不感兴趣"));
        intent.putExtra("items", options);
        startActivityForResult(intent, REQ_MORE);
    }

    private static final int REQ_MORE = 0x51;

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (localFeed || requestCode != REQ_MORE || data == null) return;
        String choice = data.getStringExtra("item");
        ShortVideoItem item = currentItem();
        if (choice == null || item == null) return;
        switch (choice) {
            case "稍后再看":
                CenterThreadPool.run(() -> {
                    try {
                        int code = WatchLaterApi.add(item.aid);
                        handler.post(() -> MsgUtil.showMsg(code == 0
                                ? "已加入稍后再看" : "加入稍后再看失败，错误码：" + code));
                    } catch (Exception e) {
                        handler.post(() -> MsgUtil.showMsg("加入稍后再看失败"));
                    }
                });
                break;
            case "投币 1 枚":
                CenterThreadPool.run(() -> {
                    try {
                        //同点赞：coin 也是用返回码表达失败，v1 一律报"投币成功"
                        int code = LikeCoinFavApi.coin(item.aid, 1);
                        handler.post(() -> MsgUtil.showMsg(coinResultText(code)));
                    } catch (Exception e) {
                        handler.post(() -> MsgUtil.showMsg("投币失败"));
                    }
                });
                break;
            case "音量":
                //用户反馈 2026-11-07：短视频没有调音量的入口。走同一套软件增益
                //（player_volume_gain），调完立刻套到当前实例，下一条重建实例时也会沿用
                VolumeGainPanel.show(requireActivity(), gain -> applyVolumeGain(gain));
                break;
            case "分享": {
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("text/plain");
                share.putExtra(Intent.EXTRA_TEXT,
                        item.title + "  https://www.bilibili.com/video/" + (TextUtils.isEmpty(item.bvid) ? ("av" + item.aid) : item.bvid));
                startActivity(Intent.createChooser(share, "分享视频"));
                break;
            }
            case "发送到消息": {
                ShareToMsgDialog.newInstance(item.aid, item.bvid, item.title, item.cover,
                                item.authorName, item.authorMid)
                        .show(getChildFragmentManager(), "share_to_msg");
                break;
            }
            case "查看视频详情":
                if (getActivity() instanceof ShortVideoPlayerActivity) {
                    ((ShortVideoPlayerActivity) getActivity())
                            .openPageFor(ShortVideoPlayerActivity.PAGE_DETAIL, item.aid, item.bvid);
                }
                break;
            case "不感兴趣":
                removeCurrent();
                break;
            default:
                break;
        }
    }

    /** 投币接口返回码 → 用户看得懂的话 */
    private static String coinResultText(int code) {
        switch (code) {
            case 0:
                return "投币成功";
            case 34002:
                return "不能给自己投币哦";
            case 34005:
                return "这一条能投的币已经到上限了";
            case -101:
                return "还没有登录";
            case -111:
                return "登录状态已失效，请重新登录";
            case -403:
                return "投币被风控拦下了，稍后再试";
            default:
                return "投币失败，错误码：" + code;
        }
    }

    /** 「不感兴趣」：本地直接移掉当前这条，再落到它后面那条（不再参与本次会话） */
    private void removeCurrent() {
        if (currentIndex < 0 || currentIndex >= items.size()) return;
        int target = Math.min(currentIndex, items.size() - 2);
        if (streamRequests != null) streamRequests.clearWindow();
        releasePrebuffer();
        items.remove(currentIndex);
        recommendAdvance = null;
        recommendRetry = null;
        adapter.notifyItemRemoved(currentIndex);
        playToken++;
        prepared = false;
        currentIndex = -1;
        if (items.isEmpty()) {
            loadFeed(true);
            return;
        }
        if (target < 0) target = 0;
        final int finalTarget = target;
        recyclerView.post(() -> {
            recyclerView.scrollToPosition(finalTarget);
            onSnapTo(finalTarget);
        });
    }

    @Override
    public void onSeekStart() {
    }

    @Override
    public void onSeek(ShortVideoItem item, int position, int progressMs) {
        if (player == null || !prepared || position != currentIndex) return;
        try {
            if (localFeed) localPosition.seekRequested(progressMs);
            player.seekTo(progressMs);
        } catch (Throwable failure) {
            if (localFeed) onAttemptFailed(playToken, "本地进度跳转失败");
        }
    }

    @Override
    public void onSeekStop() {
    }

    // ---------------------------------------------------------------- 生命周期

    /** 外壳翻到右侧页 / 翻回来时调用：离开第 0 页就暂停，回来再续播 */
    public void setShellPageActive(boolean active) {
        shellActive = active;
        if (!active) {
            endSpeedBoost();
            if (recommendAdvance != null || recommendRetry != null) hidePlayHint();
            recommendAdvance = null;
            recommendRetry = null;
        }
        if (player == null) return;
        if (!active) {
            try {
                if (player.isPlaying()) player.pause();
            } catch (Throwable ignored) {
            }
        } else {
            if (prepared && !userPaused) {
                try {
                    player.start();
                } catch (Throwable ignored) {
                }
            }
            //翻回第 0 页要重挂进度刷新：onPause 已把这条链摘掉，不重挂则进度条与时间冻结（X-17）
            startProgressTicker();
        }
    }

    /** 进度刷新链重启：onPause 会 removeCallbacks，回前台/翻回第 0 页必须重挂（X-17） */
    private void startProgressTicker() {
        if (handler == null || destroyed) return;
        handler.removeCallbacks(progressRunnable);
        handler.post(progressRunnable);
    }

    public ShortVideoItem currentItem() {
        return currentIndex >= 0 && currentIndex < items.size() ? items.get(currentIndex) : null;
    }

    private ShortVideoPagerAdapter.Holder holderAt(int position) {
        if (recyclerView == null || position < 0) return null;
        RecyclerView.ViewHolder holder = recyclerView.findViewHolderForAdapterPosition(position);
        return holder instanceof ShortVideoPagerAdapter.Holder ? (ShortVideoPagerAdapter.Holder) holder : null;
    }

    @Override
    public void onDestroyView() {
        endSpeedBoost();
        destroyed = true;
        localForeground = false;
        localScanGeneration++;
        playToken++;
        if (streamRequests != null) streamRequests.close();
        streamRequests = null;
        activeStream = null;
        cancelWatchdog();
        handler.removeCallbacksAndMessages(null);
        //先摘 Surface 再异步 release：release 可能被卡住的 native 读线程拖住，不能占着 UI 线程；
        //摘掉 Surface 之后 native 也不会再去碰这块已经被我们释放的 Surface
        dropPlayer();
        releasePrebuffer();
        if (videoSurface != null) {
            videoSurface.release();
            videoSurface = null;
        }
        if (localFeed) {
            if (adapter != null) adapter.disposeLocalCovers();
            if (recyclerView != null) recyclerView.setAdapter(null);
            adapter = null;
        }
        recyclerView = null;
        textureView = null;
        super.onDestroyView();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (localFeed) {
            localForeground = true;
            if (localRestartPending) beginLocalPlayback(currentIndex);
            return;
        }
        if (prepared && !userPaused && shellActive) {
            try {
                if (player != null && !player.isPlaying()) player.start();
            } catch (Throwable ignored) {
            }
        }
        //onPause 摘掉的进度刷新链在这里重挂：否则后台回来进度条与时间文本冻结直到下一条 prepare（X-17）
        startProgressTicker();
    }

    @Override
    public void onPause() {
        super.onPause();
        endSpeedBoost();
        if (recommendAdvance != null || recommendRetry != null) hidePlayHint();
        recommendAdvance = null;
        recommendRetry = null;
        handler.removeCallbacks(hideControlsRunnable);
        //进度刷新是每 500ms 自续期的 Runnable：不停掉的话退到后台仍在跑（读播放器位置 + 刷 UI）
        handler.removeCallbacks(progressRunnable);
        if (localFeed) {
            localForeground = false;
            // Back may leave transient holders outside RecyclerView's normal recycle path.
            // Non-finishing background/pause retains the live page for real restoration.
            if (getActivity() != null && getActivity().isFinishing() && adapter != null)
                adapter.disposeLocalCovers();
            localRestartPending = localActiveAttempt && currentIndex >= 0;
            ++playToken;
            cancelWatchdog();
            // Pending seek target wins over the new player's temporary zero clock.
            localPosition.retire(prepared ? playerPositionSafe(player) : -1);
            if (player != null && prepared) {
                try { if (player.isPlaying()) player.pause(); } catch (Throwable ignored) { }
            }
            prepared = false;
            firstFrameShown = false;
            dropPlayer();
            return;
        }
        if (player != null) {
            try {
                if (player.isPlaying()) player.pause();
            } catch (Throwable ignored) {
            }
        }
    }
}
