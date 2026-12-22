package com.RobinNotBad.BiliClient.activity.video.info;

import static android.app.Activity.RESULT_OK;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.Animation;
import android.view.animation.AnimationUtils;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.ImageViewerActivity;
import com.RobinNotBad.BiliClient.activity.base.BaseFragment;
import com.RobinNotBad.BiliClient.activity.dynamic.send.SendDynamicActivity;
import com.RobinNotBad.BiliClient.activity.message.ShareToMsgDialog;
import com.RobinNotBad.BiliClient.activity.search.SearchActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingPlayerChooseActivity;
import com.RobinNotBad.BiliClient.activity.user.WatchLaterActivity;
import com.RobinNotBad.BiliClient.activity.video.MultiPageActivity;
import com.RobinNotBad.BiliClient.activity.video.QualityChooserActivity;
import com.RobinNotBad.BiliClient.activity.video.collection.CollectionInfoActivity;
import com.RobinNotBad.BiliClient.adapter.user.UpListAdapter;
import com.RobinNotBad.BiliClient.api.BangumiApi;
import com.RobinNotBad.BiliClient.api.DynamicApi;
import com.RobinNotBad.BiliClient.api.EmoteApi;
import com.RobinNotBad.BiliClient.api.HistoryApi;
import com.RobinNotBad.BiliClient.api.LikeCoinFavApi;
import com.RobinNotBad.BiliClient.event.VideoFavoriteEvent;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.api.VideoInfoApi;
import com.RobinNotBad.BiliClient.api.WatchLaterApi;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.ui.widget.RadiusBackgroundSpan;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.FileUtil;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.RoundGeometry;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.bumptech.glide.Glide;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

//真正的视频详情页
//2023-07-17

public class VideoInfoFragment extends BaseFragment {

    private VideoInfo videoInfo;
    // 其实我不会用，也是抄的上面的😡
    final ActivityResultLauncher<Intent> writeDynamicLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), new ActivityResultCallback<>() {
        @Override
        public void onActivityResult(ActivityResult result) {
            int code = result.getResultCode();
            Intent data = result.getData();
            if (code == RESULT_OK && data != null) {
                String text = data.getStringExtra("text");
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
                        //转发自动引用 //@UP主: 标题
                        String authorName = data.getStringExtra("forwardAuthorName");
                        long authorMid = data.getLongExtra("forwardAuthorMid", 0);
                        String authorContent = data.getStringExtra("forwardContentText");
                        Set<String> emoteTexts = EmoteApi.getEmoteTexts(EmoteApi.BUSINESS_DYNAMIC);
                        dynId = DynamicApi.relayVideo(text, (atUids.isEmpty() ? null : atUids), videoInfo.aid,
                                authorName, authorMid, authorContent, emoteTexts);

                        if (dynId != -1) MsgUtil.showMsg("转发成功~");
                        else MsgUtil.showMsg("转发失败");

                    } catch (Exception e) {
                        MsgUtil.err(e);
                    }
                });
            }
        }
    });
    //在后台线程的历史上报任务中赋值、主线程点击播放/下载时读取，volatile 保证可见性
    private volatile PlayerData playerData;
    private long aid;
    private String bvid;
    private TextView description;
    private TextView tagsText;
    private ImageView like, coin, fav;
    private VideoFavoriteEvent pendingFavState;
    private volatile Boolean watchLaterState = null; // null=还没查过；true=已在稍后再看
    private boolean watchLaterBusy = false;
    private int coinAdd = 0;
    private boolean desc_expand = false, tags_expand = false;
    private Animation shakeAnimation;
    private Runnable tripleActionRunnable;
    private boolean isTripleInProgress = false;
    /** 下一次点播放要静音起播（详情页「静音播放」按钮，1.4.5） */
    private boolean muteNextPlay = false;

    public VideoInfoFragment() {
    }


    public static VideoInfoFragment newInstance(long aid, String bvid) {
        Bundle args = new Bundle();
        args.putLong("aid", aid);
        args.putString("bvid", bvid);
        VideoInfoFragment fragment = new VideoInfoFragment();
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EventBus.getDefault().register(this);
        Bundle bundle = getArguments();
        if (bundle == null) {
            MsgUtil.showMsg("视频详情页：数据为空");
            return;
        }
        aid = bundle.getLong("aid");
        bvid = bundle.getString("bvid");
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_video_info, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View rootview, Bundle savedInstanceState) {
        super.onViewCreated(rootview, savedInstanceState);
        //屏幕正中内缩（分区兜底，用户反馈「视频详情页上下内缩未生效」+ 审查反馈 videoDetailPage）：
        //宿主 activity_simple_viewpager 的 setContentView 阶段还没有本 Fragment 的简介滚动容器，
        //BaseActivity.applyFromRoot 覆盖不到，必须由本页显式申请。
        //「两个都选」：滚动区只加底部内缩（末行滚到底不被圆角切掉 = 内缩生效）；英雄区
        //（封面/时长/标题）不加顶部 padding，改由下方 fitDetailHero 的圆屏几何收口负责——
        //顶部 padding 会把整列下推、在圆屏上把标题顶出内接圆（审查失败根因）。开关关闭时内部自动还原。
        android.view.ViewGroup introScroll = rootview.findViewById(R.id.scrollView);
        if (introScroll != null) ScreenCenterScroll.applyScrollViewBottomOnly(introScroll);

        // Only the full detail screen owns this safe area; the embedded short-video panel is unchanged.
        if (getActivity() instanceof VideoInfoActivity) {
            //视图重建（旋转/重建）时清空上一轮的收敛状态，让封面顶部位置重新采样一次。
            appliedHeroWidth = -1;
            heroTopStablePx = -1;
            LinearLayout column = rootview.findViewById(R.id.video_detail_column);
            View coverFrame = rootview.findViewById(R.id.video_detail_cover_frame);
            TextView title = rootview.findViewById(R.id.text_title);
            if (column != null && coverFrame != null && title != null) {
                column.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) ->
                        fitDetailHero(column, coverFrame, title));
            }
        }

        TerminalContext.getInstance().getVideoInfoByAidOrBvId(aid, bvid).observe(getViewLifecycleOwner(), (videoInfoResult) -> videoInfoResult.onSuccess((videoInfo) -> {
            if (getLifecycle().getCurrentState() == Lifecycle.State.DESTROYED) return;
            this.videoInfo = videoInfo;

            if (videoInfo == null) {
                Activity activity = getActivity();
                if (activity == null) return;
                //只有在详情页自己当宿主时才能关页面：短视频外壳里关掉会把整个短视频页一起带走
                if (activity instanceof VideoInfoActivity) activity.finish();
                return;
            }

            initView(rootview);
        }).onFailure((error) -> {
            //VideoInfoActivity 宿主自己 observe 了失败分支（错误图+自动关闭），这里不重复提示；
            //短视频外壳里内嵌的本页没有宿主兜底，静默空白只会让人以为死机
            if (getActivity() instanceof VideoInfoActivity) return;
            MsgUtil.err(error);
        }));
    }

    private void fitDetailHero(LinearLayout column, View coverFrame, TextView title) {
        if (!isAdded()) return;
        int available = column.getWidth() - column.getPaddingLeft() - column.getPaddingRight();
        if (available <= 0) return;
        ScreenProfile.Profile profile = ScreenProfile.current(requireContext());
        // Keep the 1.6:1 cover and its bottom-corner duration in a wide central band of the circle.
        int safeWidth = RoundGeometry.contentWidthForBand(profile.widthPx, profile.heightPx, 0.70f);
        int width;
        int gravity;
        if (profile.roundUi && safeWidth > 0) {
            int width = Math.min(available, safeWidth);
            View scroll = column.getParent() instanceof View ? (View) column.getParent() : null;
            if (scroll != null && ScreenCenterScroll.shouldInset(requireContext())) {
                // Anchor the picture at scroll position zero, not wherever the last layout
                // happened to put it while scrolling. The image has its own top margin.
                int[] loc = new int[2];
                coverFrame.getLocationInWindow(loc);
                int coverTop = loc[1] + scroll.getScrollY() + coverFrame.findViewById(R.id.img_cover).getTop();
                int tol = Math.round(2 * getResources().getDisplayMetrics().density);
                int margin = ((LinearLayout.LayoutParams) title.getLayoutParams()).topMargin;
                android.graphics.Paint.FontMetricsInt fm = title.getPaint().getFontMetricsInt();
                int firstLine = (title.getIncludeFontPadding() ? fm.bottom - fm.top : fm.descent - fm.ascent)
                        + title.getCompoundPaddingTop() + title.getCompoundPaddingBottom();
                int one = RoundGeometry.heroWidthForInset(profile.widthPx, profile.heightPx,
                        coverTop, 1.6f, margin + firstLine, tol);
                // On a highly zoomed watch a mathematically fitting sliver is unusable.
                // Let the content scroll rather than reducing it below four characters.
                int readable = Math.min(width, (int) Math.ceil(4 * title.getTextSize()));
                if (one >= readable && one > 0) {
                    width = Math.min(width, one);
                    // A long title is scrollable. Reserve a second line when useful, but NEVER
                    // size the cover from the title's measured height at our previous width.
                    // Otherwise narrowing wraps more lines until there is no fitting width,
                    // the fallback widens the column, and the whole layout cycles forever.
                    CharSequence text = title.getText();
                    int textSpace = width - title.getCompoundPaddingLeft() - title.getCompoundPaddingRight();
                    if (android.text.TextUtils.indexOf(text, '\n') >= 0
                            || android.text.Layout.getDesiredWidth(text, title.getPaint()) > textSpace) {
                        int two = RoundGeometry.heroWidthForInset(profile.widthPx, profile.heightPx,
                                coverTop, 1.6f, margin + firstLine + title.getLineHeight(), tol);
                        // If two lines cannot practically fit, preserve a readable column;
                        // don't squeeze the title to a few pixels on a high-zoom watch.
                        if (two >= readable && two > 0) width = Math.min(width, two);
                    }
                }
            }
            //数值下限保护：几何兜底异常时也不能把英雄区压成一条竖线。
            int minWidth = Math.round(120 * getResources().getDisplayMetrics().density);
            if (width < minWidth) width = Math.min(minWidth, available);
            gravity = Gravity.CENTER_HORIZONTAL;
        } else {
            width = ViewGroup.LayoutParams.MATCH_PARENT;
            gravity = -1;
        }
        //防抖：宽度未显著变化（<2px）时跳过，避免布局回调互相触发导致抽搐。
        if (appliedHeroWidth >= 0 && Math.abs(width - appliedHeroWidth) < 2
                && gravity == Gravity.CENTER_HORIZONTAL) return;
        appliedHeroWidth = width;
        setDetailHeroWidth(coverFrame, width, gravity);
        setDetailHeroWidth(title, width, gravity);
    }

    private static void setDetailHeroWidth(View view, int width, int gravity) {
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) view.getLayoutParams();
        if (params.width == width && params.gravity == gravity) return;
        params.width = width;
        params.gravity = gravity;
        view.setLayoutParams(params);
    }

    // 收藏页覆盖详情页时 Fragment 处于停止态，仍需接收预览和最终结果。
    @Subscribe
    public void onVideoFavorite(VideoFavoriteEvent event) {
        long videoAid = videoInfo == null ? aid : videoInfo.aid;
        if (!event.matches(SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0), videoAid)) return;
        if (!event.pending && videoInfo != null && videoInfo.stats != null) {
            videoInfo.stats.favoured = event.favoured;
        }
        if (fav == null || getView() == null || !isAdded()) {
            pendingFavState = event;
            return;
        }
        ToolsUtil.setVectorIcon(fav, event.favoured ? R.drawable.icon_fav_1 : R.drawable.icon_fav_0);
    }

    @SuppressLint("SetTextI18n")
    private void initView(View rootview) {
        if (SharedPreferencesUtil.getBoolean("ui_landscape", false)) {
            WindowManager windowManager = (WindowManager) rootview.getContext().getSystemService(Context.WINDOW_SERVICE);
            Display display = windowManager.getDefaultDisplay();
            DisplayMetrics metrics = new DisplayMetrics();
            if (Build.VERSION.SDK_INT >= 17) display.getRealMetrics(metrics);
            else display.getMetrics(metrics);
            int paddings = metrics.widthPixels / 6;
            rootview.setPadding(paddings, 0, paddings, 0);
        }

        ImageView cover = rootview.findViewById(R.id.img_cover);
        TextView title = rootview.findViewById(R.id.text_title);
        description = rootview.findViewById(R.id.description);
        tagsText = rootview.findViewById(R.id.tags);
        MaterialCardView exclusiveTip = rootview.findViewById(R.id.exclusiveTip);
        RecyclerView up_recyclerView = rootview.findViewById(R.id.up_recyclerView);
        TextView exclusiveTipLabel = rootview.findViewById(R.id.exclusiveTipLabel);
        TextView viewCount = rootview.findViewById(R.id.viewCount);
        TextView timeText = rootview.findViewById(R.id.timeText);
        TextView durationText = rootview.findViewById(R.id.durationText);
        MaterialButton play = rootview.findViewById(R.id.play);
        MaterialButton addWatchlater = rootview.findViewById(R.id.addWatchlater);
        MaterialButton download = rootview.findViewById(R.id.download);
        MaterialButton relay = rootview.findViewById(R.id.relay);
        TextView bvidText = rootview.findViewById(R.id.bvidText);
        TextView danmakuCount = rootview.findViewById(R.id.danmakuCount);
        like = rootview.findViewById(R.id.btn_like);
        coin = rootview.findViewById(R.id.btn_coin);
        fav = rootview.findViewById(R.id.btn_fav);
        //XML 的 android:src 在 21~23 会走 framework VectorDrawable，不认 evenOdd，
        //首屏就会把圆底图标画成实心圆盘；这里用 compat 先加载一次兜住初始态
        ToolsUtil.setVectorIcon(like, R.drawable.icon_like_0);
        ToolsUtil.setVectorIcon(coin, R.drawable.icon_coin_0);
        ToolsUtil.setVectorIcon(fav, R.drawable.icon_fav_0);
        TextView likeLabel = rootview.findViewById(R.id.like_label);
        TextView coinLabel = rootview.findViewById(R.id.coin_label);
        TextView favLabel = rootview.findViewById(R.id.fav_label);
        MaterialCardView collectionCard = rootview.findViewById(R.id.collection);

        rootview.setVisibility(View.GONE);


        if (videoInfo.epid != -1) { //不是空的的话就应该跳转到番剧页面了
            Context context = rootview.getContext();
            if (context == null) return;
            CenterThreadPool.run(() -> {
                //跳转与 finish 都涉及 Activity 栈操作，必须回主线程：
                //后台线程 startActivity/finish 会造成 CalledFromWrongThreadException 或页面栈错乱
                try {
                    final long mdid = BangumiApi.getMdidFromEpid(videoInfo.epid);
                    Activity activity = getActivity();
                    if (activity == null || activity.isFinishing()) return;
                    activity.runOnUiThread(() -> {
                        TerminalContext.getInstance().enterVideoDetailPage(activity, mdid, null, "media");
                        //同上：外壳里只跳转，不关掉宿主页面
                        if (activity instanceof VideoInfoActivity) activity.finish();
                    });
                } catch (Exception e) {
                    MsgUtil.err(e);
                }
            });
            return;
        }

        //显示封面（新版美学：16:10 CenterCrop + 10dp 圆角；旧版 fitCenter，requestCover 内按开关切换）
        GlideUtil.requestCover(cover, videoInfo.cover, R.mipmap.placeholder);

        if (SharedPreferencesUtil.getBoolean("tags_enable", true)) {
            CenterThreadPool.run(() -> {
                try {
                    SpannableStringBuilder tags_spannable
                            = getDescSpan(VideoInfoApi.getTags(videoInfo.aid));

                    runOnUiThread(() -> {
                        tagsText.setMovementMethod(LinkMovementMethod.getInstance());
                        tagsText.setText(tags_spannable.toString());
                        tagsText.setOnClickListener(view1 -> {
                            tags_expand = !tags_expand;
                            if (tags_expand) {
                                tagsText.setMaxLines(233);
                                tagsText.setText(tags_spannable);
                            } else {
                                tagsText.setMaxLines(1);
                                tagsText.setText(tags_spannable.toString());
                            }
                        });
                    });
                } catch (Exception e) {
                    MsgUtil.err(e);
                }
            });
        } else tagsText.setVisibility(View.GONE);

        //点赞投币收藏
        if (videoInfo.stats.coined != 0)
            ToolsUtil.setVectorIcon(coin, R.drawable.icon_coin_1);
        if (videoInfo.stats.liked)
            ToolsUtil.setVectorIcon(like, R.drawable.icon_like_1);
        if (videoInfo.stats.favoured)
            ToolsUtil.setVectorIcon(fav, R.drawable.icon_fav_1);

        if (pendingFavState != null) {
            VideoFavoriteEvent event = pendingFavState;
            pendingFavState = null;
            onVideoFavorite(event);
        }

        //历史上报
        CenterThreadPool.run(() -> {
            try {
                playerData = videoInfo.toPlayerData(0);
                PlayerApi.getVideo(playerData, false);
                //progress=0 意味着上次看的是别的分P（进度只跟 last_play_cid 配对），
                //此时不能再按 cidHistory 上报 0，会把服务端那P的续播进度覆盖掉
                //playerData 可能为 null（取流失败）：只跳过上报，绝不能 return——
                //提前 return 会连 onFinishLoad 一起跳过，详情页永久停留在 GONE 占位（A-01）
                if (playerData != null && playerData.progress > 0)
                    HistoryApi.reportHistory(videoInfo.aid, playerData.cidHistory, playerData.progress / 1000);
            } catch (Exception e) {
                MsgUtil.err(e);
            }
            //crossFade 操作 View，必须回主线程（onFinishLoad 内部只查 getActivity，不做线程切换）
            Activity activity = getActivity();
            if (activity == null || activity.isDestroyed()) return;
            activity.runOnUiThread(this::onFinishLoad);
        });

        //封面
        cover.requestFocus();
        cover.setOnClickListener(view1 -> {
            if (SharedPreferencesUtil.getBoolean("cover_play_enable", true)) playClick();
            else showCover();
        });
        cover.setOnLongClickListener(v -> {
            showCover();
            return true;
        });

        //标题
        title.setText(getTitleSpan());
        StringUtil.setCopy(title, videoInfo.title);

        //争议信息
        if (!videoInfo.argueMsg.isEmpty()) {
            exclusiveTipLabel.setText(videoInfo.argueMsg);
            exclusiveTip.setVisibility(View.VISIBLE);
        }

        //UP主列表
        UpListAdapter adapter = new UpListAdapter(requireContext(), videoInfo.staff);
        up_recyclerView.setHasFixedSize(true);
        up_recyclerView.setLayoutManager(new CustomLinearManager(getContext()));
        up_recyclerView.setAdapter(adapter);

        viewCount.setText(StringUtil.toWan(videoInfo.stats.view));
        likeLabel.setText(StringUtil.toWan(videoInfo.stats.like));
        coinLabel.setText(StringUtil.toWan(videoInfo.stats.coin));
        favLabel.setText(StringUtil.toWan(videoInfo.stats.favorite));

        danmakuCount.setText(String.valueOf(videoInfo.stats.danmaku));
        bvidText.setText(videoInfo.bvid);
        timeText.setText(videoInfo.timeDesc);
        durationText.setText(videoInfo.duration);

        description.setText(videoInfo.description);
        description.setOnClickListener(view1 -> {
            if (desc_expand) description.setMaxLines(3);
            else description.setMaxLines(512);
            desc_expand = !desc_expand;
        });
        StringUtil.setLink(description);
        StringUtil.setAtLink(videoInfo.descAts, description);
        StringUtil.setCopy(description);

        bvidText.setOnLongClickListener(v -> {
            Context context = getContext();
            if (context == null) {
                return true;
            }
            StringUtil.copyText(context, videoInfo.bvid);
            MsgUtil.showMsg("BV号已复制");
            return true;
        });

        //播放
        play.setOnClickListener(view1 -> playClick());
        play.setOnLongClickListener(view1 -> {
            Context context = getContext();
            if (context != null)
                startActivity(new Intent(context, SettingPlayerChooseActivity.class));
            return true;
        });

        //静音播放（1.4.5）：这次起播把音量置 0，播放器里仍可随时拉回。
        //入口样式由「静音播放入口」设置切换：0=与播放并排（默认）、1=移到播放按钮下方、2=关闭入口。
        //两个位置的按钮共用同一段点击逻辑，切换样式只改显隐，不复制行为。
        View.OnClickListener mutePlayClick = view1 -> {
            muteNextPlay = true;
            playClick();
        };
        MaterialButton mutePlay = rootview.findViewById(R.id.mute_play);
        MaterialButton mutePlayBelow = rootview.findViewById(R.id.mute_play_below);
        mutePlay.setOnClickListener(mutePlayClick);
        mutePlayBelow.setOnClickListener(mutePlayClick);
        int muteEntryStyle = SharedPreferencesUtil.getInt(SharedPreferencesUtil.REFIX_MUTE_ENTRY_STYLE, 0);
        //默认样式：并排按钮显示、下方按钮隐藏；自定义：反之；关闭：两者都隐藏
        mutePlay.setVisibility(muteEntryStyle == 0 ? View.VISIBLE : View.GONE);
        mutePlayBelow.setVisibility(muteEntryStyle == 1 ? View.VISIBLE : View.GONE);

        //点赞
        rootview.findViewById(R.id.layout_like).setOnClickListener(view1 -> CenterThreadPool.run(() -> {
            if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) {
                MsgUtil.showMsg("还没有登录喵~");
                return;
            }
            try {
                int result = LikeCoinFavApi.like(videoInfo.aid, (videoInfo.stats.liked ? 2 : 1));
                if (result == 0) {
                    videoInfo.stats.liked = !videoInfo.stats.liked;
                    runOnUiThread(() -> {
                        MsgUtil.showMsg(videoInfo.stats.liked ? "点赞成功" : "取消成功");

                        if (videoInfo.stats.liked)
                            likeLabel.setText(StringUtil.toWan(++videoInfo.stats.like));
                        else likeLabel.setText(StringUtil.toWan(--videoInfo.stats.like));
                        ToolsUtil.setVectorIcon(like, videoInfo.stats.liked ? R.drawable.icon_like_1 : R.drawable.icon_like_0);
                    });
                } else if (isAdded()) {
                    String msg = "操作失败：" + result;
                    switch (result) {
                        case -403:
                            msg = "当前请求触发B站风控";
                            break;
                        case 65006:
                            msg = "已经点赞过了喵~";
                            videoInfo.stats.liked = true;
                            runOnUiThread(() -> ToolsUtil.setVectorIcon(like, R.drawable.icon_like_1));
                            break;
                    }
                    String finalMsg = msg;
                    MsgUtil.showMsg(finalMsg);
                }
            } catch (Exception e) {
                MsgUtil.err(e);
            }
        }));

        //投币
        rootview.findViewById(R.id.layout_coin).setOnClickListener(view1 -> CenterThreadPool.run(() -> {
            if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) {
                MsgUtil.showMsg("还没有登录喵~");
                return;
            }
            if (videoInfo.stats.coined < videoInfo.stats.coin_limit) {
                try {
                    int result = LikeCoinFavApi.coin(videoInfo.aid, 1);
                    if (result == 0) {
                        if (++coinAdd <= 2) videoInfo.stats.coined++;
                        runOnUiThread(() -> {
                            MsgUtil.showMsg("投币成功");
                            coinLabel.setText(StringUtil.toWan(++videoInfo.stats.coin));
                            ToolsUtil.setVectorIcon(coin, R.drawable.icon_coin_1);
                        });
                    } else if (isAdded()) {
                        String msg = "投币失败：" + result;
                        if (result == -403) {
                            msg = "当前请求触发B站风控";
                        } else if (result == 34002) {
                            msg = "不能给自己投币哦";
                        }
                        String finalMsg = msg;
                        MsgUtil.showMsg(finalMsg);
                    }
                } catch (Exception e) {
                    MsgUtil.err(e);
                }
            } else {
                MsgUtil.showMsg("投币数量到达上限");
            }
        }));

        //收藏
        rootview.findViewById(R.id.layout_fav).setOnClickListener(view1 -> {
            Intent intent = new Intent();
            intent.setClass(requireContext(), AddFavoriteActivity.class);
            intent.putExtra("aid", videoInfo.aid);
            intent.putExtra("bvid", videoInfo.bvid);
            startActivity(intent);
        });

        //稍后再看：详情页直接做成可取消的切换。首次点击不知道当前是否已在列表里，
        //先拉一次列表查 aid；之后用本地状态，避免每次点击都拉全量列表。
        //字号不在这里改：曾按「窄屏 <400dp 收到 11sp」处理过长文案「取消稍后再看」，
        //结果 393dp 的普通手机也命中 11sp，同页缓存/播放/转发都是主题 14sp，视觉上明显不统一
        //（2026-11-29 反馈）。统一走 ButtonStyle 的 14sp；文案最长 6 字，半宽按钮容得下。
        watchLaterBusy = false;
        if (watchLaterState != null) {
            addWatchlater.setText(watchLaterState ? "取消稍后再看" : "稍后再看");
        }
        addWatchlater.setOnClickListener(view1 -> {
            if (watchLaterBusy) return;
            watchLaterBusy = true;
            addWatchlater.setEnabled(false);
            addWatchlater.setText("处理中…");
            CenterThreadPool.run(() -> {
                try {
                    boolean inList;
                    if (watchLaterState != null) {
                        inList = watchLaterState;
                    } else {
                        inList = false;
                        ArrayList<VideoCard> list = WatchLaterApi.getWatchLaterList(WatchLaterApi.VIEWED_ALL);
                        for (VideoCard card : list) {
                            if (card != null && card.aid == videoInfo.aid) {
                                inList = true;
                                break;
                            }
                        }
                    }
                    final boolean wasInList = inList;
                    int result = wasInList ? WatchLaterApi.delete(videoInfo.aid)
                            : WatchLaterApi.add(videoInfo.aid);
                    final boolean nowIn = !inList;
                    runOnUiThread(() -> {
                        if (!isAdded()) return;
                        watchLaterBusy = false;
                        addWatchlater.setEnabled(true);
                        if (result == 0) {
                            watchLaterState = nowIn;
                            addWatchlater.setText(nowIn ? "取消稍后再看" : "稍后再看");
                            MsgUtil.showMsg(nowIn ? "已添加稍后再看" : "已取消稍后再看");
                        } else {
                            addWatchlater.setText(watchLaterState != null && watchLaterState
                                    ? "取消稍后再看" : "稍后再看");
                            MsgUtil.showMsg((wasInList ? "取消失败，错误码：" : "添加失败，错误码：") + result);
                        }
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        if (!isAdded()) return;
                        watchLaterBusy = false;
                        addWatchlater.setEnabled(true);
                        addWatchlater.setText(watchLaterState != null && watchLaterState
                                ? "取消稍后再看" : "稍后再看");
                        MsgUtil.err(e);
                    });
                }
            });
        });
        addWatchlater.setOnLongClickListener(view1 -> {
            Intent intent = new Intent();
            intent.setClass(requireContext(), WatchLaterActivity.class);
            startActivity(intent);
            return true;
        });

        //下载
        download.setOnClickListener(view1 -> downloadClick());
        download.setOnLongClickListener(v -> {
            CenterThreadPool.run(() -> {
                File downPath = FileUtil.getVideoDownloadPath(videoInfo.title, null);
                FileUtil.deleteFolder(downPath);
                MsgUtil.showMsg("已清除此视频的缓存文件夹");
            });
            return true;
        });

        //转发：点击后二选一（转发动态 / 发送到消息），长按仍是复制链接
        relay.setOnClickListener((view1) -> showForwardChooser());
        relay.setOnLongClickListener(v -> {
            StringUtil.copyText(requireContext(), "https://www.bilibili.com/" + videoInfo.bvid);
            MsgUtil.showMsg("视频完整链接已复制");
            return true;
        });

        //未登录隐藏按钮
        if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) {
            addWatchlater.setVisibility(View.GONE);
            relay.setVisibility(View.GONE);
        }

        //AI 视频摘要：需登录；多 P 用第一个 cid（接口是视频级摘要）
        MaterialButton videoSummary = rootview.findViewById(R.id.video_summary);
        videoSummary.setOnClickListener(v -> {
            if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) {
                MsgUtil.showMsg("需要登录才能获取视频摘要");
                return;
            }
            MsgUtil.showMsg("正在获取摘要…");
            CenterThreadPool.run(() -> {
                try {
                    long cid = (videoInfo.cids != null && !videoInfo.cids.isEmpty()) ? videoInfo.cids.get(0) : 0;
                    long upMid = (videoInfo.staff != null && !videoInfo.staff.isEmpty()) ? videoInfo.staff.get(0).mid : 0;
                    String conclusion = VideoInfoApi.getVideoConclusion(videoInfo.aid, videoInfo.bvid, cid, upMid);
                    if (!isAdded()) return;
                    if (conclusion != null) {
                        requireActivity().runOnUiThread(() ->
                                new AdaptiveDialog.Builder(requireContext())
                                        .setTitle("视频摘要 - " + videoInfo.title)
                                        .setMessage(conclusion)
                                        .setNegativeButton("关闭", null)
                                        .show());
                    } else {
                        MsgUtil.showMsg("暂无视频摘要");
                    }
                } catch (Exception e) {
                    MsgUtil.err(e);
                }
            });
        });

        //「显示视频摘要/笔记入口」关闭时整对隐藏：这两个按钮是常驻的，无笔记的稿件也一样占地方
        if (!SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.VIDEO_SUMMARY_NOTE_ENABLE, true)) {
            rootview.findViewById(R.id.video_summary).setVisibility(View.GONE);
            rootview.findViewById(R.id.note).setVisibility(View.GONE);
        }

        //公开笔记免登录；既有「我的笔记」保留为登录后的独立入口。
        MaterialButton note = rootview.findViewById(R.id.note);
        note.setOnClickListener(v -> {
            final long noteAid = videoInfo.aid;
            Intent publicNotes = com.RobinNotBad.BiliClient.activity.video.PublicVideoNotesActivity
                    .open(requireContext(), videoInfo);
            if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) {
                startActivity(publicNotes);
                return;
            }
            new AdaptiveDialog.Builder(requireContext())
                    .setTitle(R.string.note_chooser_title)
                    .setItems(new String[]{getString(R.string.public_notes_title), getString(R.string.public_notes_mine)},
                            (dialog, item) -> {
                                if (!isAdded()) return;
                                if (item == 0) startActivity(publicNotes);
                                else if (item == 1 && SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) > 0) {
                                    startActivity(new Intent(requireContext(),
                                            com.RobinNotBad.BiliClient.activity.video.NoteActivity.class).putExtra("aid", noteAid));
                                }
                            }).show();
        });

        //合集按钮
        if (videoInfo.collection != null) {
            TextView collectionTitle = rootview.findViewById(R.id.collectionText);
            collectionTitle.setText(String.format("合集 · %s", videoInfo.collection.title));
            collectionCard.setOnClickListener((view1) ->
                    startActivity(new Intent(requireContext(), CollectionInfoActivity.class)
                            .putExtra("fromVideo", videoInfo.aid)));
        } else {
            collectionCard.setVisibility(View.GONE);
        }

        // 一键三连
        rootview.findViewById(R.id.layout_like).setOnLongClickListener(v -> {
            if (SharedPreferencesUtil.getBoolean("like_one_triple", true) &&
                    SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) != 0) {

                if (shakeAnimation == null) {
                    shakeAnimation = AnimationUtils.loadAnimation(requireContext(), R.anim.shake);
                    shakeAnimation.setRepeatCount(Animation.INFINITE);
                }

                like.startAnimation(shakeAnimation);
                coin.startAnimation(shakeAnimation);
                fav.startAnimation(shakeAnimation);

                isTripleInProgress = true;
                tripleActionRunnable = () -> {
                    like.clearAnimation();
                    coin.clearAnimation();
                    fav.clearAnimation();

                    CenterThreadPool.run(() -> {
                        try {
                            int code = LikeCoinFavApi.triple(aid);
                            if (code == 0) {
                                //后台线程不能直接改 View（CalledFromWrongThreadException），统一回主线程
                                runOnUiThread(() -> {
                                    ToolsUtil.setVectorIcon(coin, R.drawable.icon_coin_1);
                                    ToolsUtil.setVectorIcon(like, R.drawable.icon_like_1);
                                    ToolsUtil.setVectorIcon(fav, R.drawable.icon_fav_1);
                                });
                                MsgUtil.showMsg("三连成功");
                            } else MsgUtil.showMsg("三连失败，错误码：" + code);
                        } catch (Exception e) {
                            MsgUtil.err("三连失败", e);
                        }
                    });
                };
                like.postDelayed(tripleActionRunnable, 2000);

                return true;
            }
            return false;
        });

        rootview.findViewById(R.id.layout_like).setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_UP ||
                    event.getAction() == MotionEvent.ACTION_CANCEL) {
                cancelTripleAction();
            }
            return false;
        });

    }

    /**
     * 点击「转发」后的二选一菜单。
     * 原来点击直接进动态转发页，现在先让用户选：转发动态 / 发送到消息。
     */
    private void showForwardChooser() {
        if (!isAdded() || videoInfo == null) return;
        //复用检查更新同款自适应弹窗：深色卡片、圆角、字号放大/圆屏下按钮不会被裁
        new AdaptiveDialog.Builder(requireContext())
                .setTitle("转发")
                .setSingleChoiceItems(new String[]{"转发动态", "发送到消息", "分享得经验（每日一次）"}, -1,
                        (dialog, which) -> {
                            dialog.dismiss();
                            if (which == 0) relayToDynamic();
                            else if (which == 1) showShareToMsg();
                            else shareForExp();
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * 手机端每日分享任务：上报 share/add 换 5 点经验（是否到账由官方风控判定）。
     * 同一稿件当天只上报一次（本地去重，服务端也不重复计）；经验到账情况可在
     * 「经验记录」页核对（ExpLogApi）。
     */
    private void shareForExp() {
        if (!isAdded() || videoInfo == null) return;
        if (!NetWorkUtil.isLoggedIn()) {
            MsgUtil.showMsg("请先登录");
            return;
        }
        String today = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                .format(new java.util.Date());
        String day = SharedPreferencesUtil.getString("share_exp_day", "");
        String aids = day.equals(today) ? SharedPreferencesUtil.getString("share_exp_aids", "") : "";
        String key = String.valueOf(videoInfo.aid);
        for (String item : aids.split(",")) {
            if (item.equals(key)) {
                MsgUtil.showMsg("这个视频今天已经分享过了，明天再来");
                return;
            }
        }
        CenterThreadPool.run(() -> {
            try {
                int code = LikeCoinFavApi.share(videoInfo.aid);
                if (code == 0) {
                    //列表只做当天去重，超长就不再追加（去重是尽力而为，上限远大于日常使用量）
                    String merged = aids.isEmpty() ? key
                            : (aids.length() < 4000 ? aids + "," + key : aids);
                    SharedPreferencesUtil.putString("share_exp_day", today);
                    SharedPreferencesUtil.putString("share_exp_aids", merged);
                    MsgUtil.showMsg("分享上报成功，经验是否到账以官方判定为准");
                } else if (code == -403) {
                    MsgUtil.showMsg("分享被风控拦下了，稍后再试");
                } else if (code == -101 || code == -111) {
                    MsgUtil.showMsg("登录状态已失效，请重新登录");
                } else {
                    MsgUtil.showMsg("分享上报失败，错误码：" + code);
                }
            } catch (Exception e) {
                MsgUtil.showMsg("分享上报失败");
            }
        });
    }

    /** 转发到动态（原「转发」按钮的逻辑，原样保留） */
    private void relayToDynamic() {
        if (!isAdded() || videoInfo == null) return;
        Intent intent = new Intent();
        intent.setClass(requireContext(), SendDynamicActivity.class);
        //转发自动引用所需信息，SendDynamicActivity完成时会原样回传
        if (!videoInfo.staff.isEmpty()) {
            intent.putExtra("forwardAuthorName", videoInfo.staff.get(0).name);
            intent.putExtra("forwardAuthorMid", videoInfo.staff.get(0).mid);
        }
        intent.putExtra("forwardContentText", videoInfo.title);
        //标记转发内容，SendDynamicActivity据此显示视频预览卡并隐藏带图/发布选项入口
        TerminalContext.getInstance().setForwardContent(videoInfo);
        writeDynamicLauncher.launch(intent);
    }

    /** 打开「分享至消息」底部面板：不离开当前页面，发送后也留在这里 */
    private void showShareToMsg() {
        if (!isAdded() || videoInfo == null) return;
        String authorName = videoInfo.staff.isEmpty() ? "" : videoInfo.staff.get(0).name;
        long authorMid = videoInfo.staff.isEmpty() ? 0 : videoInfo.staff.get(0).mid;
        ShareToMsgDialog.newInstance(videoInfo.aid, videoInfo.bvid, videoInfo.title,
                        videoInfo.cover, authorName, authorMid)
                .show(getChildFragmentManager(), "share_to_msg");
    }

    private void cancelTripleAction() {
        if (isTripleInProgress) {
            isTripleInProgress = false;
            if (tripleActionRunnable != null) {
                like.removeCallbacks(tripleActionRunnable);
            }
            like.clearAnimation();
            coin.clearAnimation();
            fav.clearAnimation();
        }
    }


    private SpannableString getTitleSpan() {
        String string = null;

        //优先级要对
        if (videoInfo.upowerExclusive) string = "充电专属";
        else if (videoInfo.isSteinGate) string = "互动视频";
        else if (videoInfo.is360) string = "全景视频";
        else if (videoInfo.isCooperation) string = "联合投稿";

        if (string == null) return new SpannableString(videoInfo.title);

        SpannableString titleStr = new SpannableString(" " + string + " " + videoInfo.title);
        RadiusBackgroundSpan badgeBG = new RadiusBackgroundSpan(0, (int) getResources().getDimension(R.dimen.card_round), Color.WHITE, Color.rgb(207, 75, 95));
        titleStr.setSpan(badgeBG, 0, string.length() + 2, Spanned.SPAN_INCLUSIVE_EXCLUSIVE);
        return titleStr;
    }

    private SpannableStringBuilder getDescSpan(String tags) {
        SpannableStringBuilder tag_str = new SpannableStringBuilder("标签：");
        for (String str : tags.split("/")) {
            int old_len = tag_str.length();
            tag_str.append(str).append("/");
            tag_str.setSpan(new ClickableSpan() {
                @Override
                public void onClick(View arg0) {
                    Intent intent = new Intent(requireContext(), SearchActivity.class);
                    intent.putExtra("keyword", str);
                    requireContext().startActivity(intent);
                }

                @Override
                public void updateDrawState(TextPaint ds) {
                    super.updateDrawState(ds);
                    ds.setUnderlineText(false);
                    ds.setColor(Color.parseColor("#03a9f4"));
                }
            }, old_len, tag_str.length() - 1, Spanned.SPAN_INCLUSIVE_EXCLUSIVE);
        }
        return tag_str;
    }

    private void playClick() {
        if (SharedPreferencesUtil.getBoolean("first_play", true)) {
            SharedPreferencesUtil.putBoolean("first_play", false);

            if (SharedPreferencesUtil.getBoolean("cover_play_enable", true))
                MsgUtil.showDialog("播放视频", getString(R.string.tutorial_cover_play_enabled));
            else
                MsgUtil.showDialog("播放视频", getString(R.string.tutorial_cover_play_disabled));

            return;
        }

        //playerData 由后台线程的历史上报任务赋值，任务未完成时点播放会 NPE
        if (playerData == null) {
            MsgUtil.showMsg("视频信息还在加载中");
            return;
        }

        Glide.get(getAppContext()).clearMemory();
        //在播放前清除内存缓存，因为手表内存太小了，播放完回来经常把Activity全释放掉
        //...经过测试，还是会释放，但会好很多

        //静音起播（1.4.5）：点了「静音播放」，或设置里开了「默认静音」。
        //必须无条件赋值：playerData 是本页复用的字段（:351 只建一次），若只在条件为真时置 true，
        //「静音播放 → 返回 → 再点普通播放」会沿用上一次留下的 true，第二次莫名其妙被静音。
        //标记随 PlayerData 传递而不是 SP，分P页取消/返回时随那个对象一起丢弃。
        playerData.applyMuteRequest(muteNextPlay,
                SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.REFIX_DEFAULT_MUTE, false));
        muteNextPlay = false;

        if (videoInfo.pagenames.size() == 1) PlayerApi.startGettingUrl(playerData);
        else
            startActivity(new Intent(requireContext(), MultiPageActivity.class).putExtra("data", playerData));

        playerData.timeStamp = 0;
    }

    private void downloadClick() {
        if (!FileUtil.checkStoragePermission()) {
            FileUtil.requestStoragePermission(requireActivity());
        } else {
            File downPath = FileUtil.getVideoDownloadPath(videoInfo.title, null);

            if (downPath.exists() && videoInfo.pagenames.size() == 1) {
                File file_sign = new File(downPath, ".DOWNLOADING");
                MsgUtil.showMsg(file_sign.exists() ? "已在下载队列\n如有异常，长按可清空文件" : "已下载完成");
            } else {
                if (videoInfo.pagenames.size() > 1) {
                    //playerData 由后台线程的历史上报任务赋值，未完成时为 null
                    if (playerData == null) {
                        MsgUtil.showMsg("视频信息还在加载中");
                        return;
                    }
                    Intent intent = new Intent();
                    intent.setClass(requireContext(), MultiPageActivity.class)
                            .putExtra("download", 1)
                            .putExtra("data", playerData);
                    startActivity(intent);
                } else {
                    startActivity(new Intent(requireContext(), QualityChooserActivity.class)
                            .putExtra("page", 0)
                            .putExtra("aid", videoInfo.aid)
                            .putExtra("bvid", videoInfo.bvid)
                    );
                }
            }
        }
    }

    private void showCover() {
        try {
            Intent intent = new Intent();
            intent.setClass(requireContext(), ImageViewerActivity.class);
            ArrayList<String> imageList = new ArrayList<>();
            imageList.add(videoInfo.cover);
            intent.putExtra("imageList", imageList);
            requireContext().startActivity(intent);
        } catch (Exception ignored) {
        }
    }


    public void onFinishLoad() {
        try {
            Activity activity = getActivity();
            if (activity instanceof VideoInfoActivity) {
                ((VideoInfoActivity) activity).crossFade(getView());
            } else {
                //宿主不是详情页（短视频外壳里嵌的就是这种）：没有 loading 遮罩可淡入，
                //而 initView() 一进来就先 setVisibility(GONE) 等这里恢复——
                //不接管的话整页永远空白（表现为"滑过去是一个空页面"）
                View view = getView();
                if (view != null) {
                    view.setVisibility(View.VISIBLE);
                    view.setAlpha(1f);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @Override
    public void onDestroy() {
        Logu.d("onDestroy");
        cancelTripleAction();
        EventBus.getDefault().unregister(this);
        super.onDestroy();

    }
}