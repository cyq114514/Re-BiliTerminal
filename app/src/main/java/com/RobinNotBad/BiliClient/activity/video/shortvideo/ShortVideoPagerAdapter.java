package com.RobinNotBad.BiliClient.activity.video.shortvideo;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.video.local.LocalFeedCover;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import android.graphics.Bitmap;
import com.bumptech.glide.Glide;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.RobinNotBad.BiliClient.ui.theme.ThemeApplier;
import com.RobinNotBad.BiliClient.model.ShortVideoItem;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;

import java.util.List;

/**
 * 竖屏短视频的一屏一条：
 * 每条只负责「封面 / 文案 / 右侧操作栏 / 底部进度」，播放器由 {@link ShortVideoFeedFragment} 统一持有。
 *
 * <p>封面默认是盖住的（不透明），当前那页在首帧渲染后才把封面隐藏、露出播放器画面；
 * 这样翻页过程中不会出现"新页面先露出上一条视频最后一帧"的穿帮。
 */
public class ShortVideoPagerAdapter extends RecyclerView.Adapter<ShortVideoPagerAdapter.Holder> {

    /** 交互全部回给 Fragment：它才知道播放器状态与分页进度 */
    public interface Callback {
        void onLike(ShortVideoItem item, int position);

        void onFav(ShortVideoItem item, int position);

        void onComment(ShortVideoItem item, int position);

        void onMore(ShortVideoItem item, int position);

        /** 音量面板拖动时实时回调（0~1 软件增益） */
        void onVolumeGain(float gain);

        /** 用户开始拖进度条：暂停自动进度刷新，避免和手指抢 */
        void onSeekStart();

        void onSeek(ShortVideoItem item, int position, int progressMs);

        void onSeekStop();

        /** 点了操作栏/底栏：重置自动隐藏计时 */
        void onControlsTouched();

        /** 底栏播放/暂停键：与双击画面走同一套播放状态切换 */
        void onTogglePlay();

        /** Reapply the current local player's state after a holder is rebound or attached. */
        default void onHolderReady(Holder holder, ShortVideoItem item, int position) { }
    }

    private final List<ShortVideoItem> items;
    private final Callback callback;
    // UI-thread only: weak owner set tracks attached/cached/transient holders without keeping
    // an otherwise unreachable recycled view alive if RecyclerView omits a recycle callback.
    private final java.util.Set<Holder> boundLocalCovers =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private boolean localCoversDisposed;

    /**
     * 操作栏显隐由 Fragment 决定，adapter 只负责"在（可能被复用的）holder 上落地"。
     *
     * <p>不这么做的话：holder 回收复用时会带着上一条的显隐状态，翻几条之后就会出现
     * "有的页控件在、有的页控件不在"，而 {@code applyControlsToCurrent()} 只作用在当前的
     * holder 上，补不回来。
     */
    private boolean controlsVisible = true;

    public ShortVideoPagerAdapter(List<ShortVideoItem> items, Callback callback) {
        this.items = items;
        this.callback = callback;
    }

    /** 供 Fragment 在显隐切换时同步；新绑定/复用的 holder 会按这个值套用 */
    public void setControlsVisibleState(boolean visible) {
        this.controlsVisible = visible;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.cell_short_video_page, parent, false);
        //播放进度条 tint 跟随主题色
        ThemeApplier.apply(view);
        applyRoundInset(view, parent);
        return new Holder(view);
    }

    /**
     * 圆屏适配（适配审计 20261107 P1-3）：短视频页此前没有任何圆屏分支——
     * 右侧操作栏贴右缘 4dp、底部信息贴底 6dp，圆表上操作按钮/进度条/时间戳落在可视圆之外。
     * 按播放页同款比例内缩：操作栏右移 8% 屏宽；底部信息左右 8% 屏宽、底部 6% 屏高（下巴）。
     * 只在圆屏开关开启时生效，竖屏手机行为不变。
     */
    private void applyRoundInset(View page, ViewGroup parent) {
        if (!com.RobinNotBad.BiliClient.util.ScreenProfile.isRoundLayoutEnabled(parent.getContext())) return;
        int scrW = parent.getResources().getDisplayMetrics().widthPixels;
        int scrH = parent.getResources().getDisplayMetrics().heightPixels;
        int side = (int) (scrW * 0.08);
        int bottom = (int) (scrH * 0.06);
        View actionColumn = page.findViewById(R.id.actionColumn);
        if (actionColumn != null) {
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) actionColumn.getLayoutParams();
            lp.rightMargin = side;
            actionColumn.setLayoutParams(lp);
        }
        View bottomInfo = page.findViewById(R.id.bottomInfo);
        if (bottomInfo != null) {
            bottomInfo.setPadding(side, bottomInfo.getPaddingTop(), side, bottom);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        ShortVideoItem item = items.get(position);
        holder.bind(item);
        callback.onHolderReady(holder, item, position);
    }

    @Override
    public void onViewAttachedToWindow(@NonNull Holder holder) {
        super.onViewAttachedToWindow(holder);
        int position = holder.getAdapterPosition();
        ShortVideoItem item = getItem(position);
        if (item != null) callback.onHolderReady(holder, item, position);
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        boundLocalCovers.remove(holder);
        if (holder.localItem) holder.disposeLocalCover();
        super.onViewRecycled(holder);
    }

    /** Explicit real view/lifecycle teardown; RecyclerView does not promise a recycle callback for every transient holder. */
    public void disposeLocalCovers() {
        localCoversDisposed = true;
        for (Holder holder : new java.util.ArrayList<>(boundLocalCovers)) holder.disposeLocalCover();
        boundLocalCovers.clear();
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public ShortVideoItem getItem(int position) {
        return position >= 0 && position < items.size() ? items.get(position) : null;
    }

    public class Holder extends RecyclerView.ViewHolder {

        public final View pageRoot, actionColumn, bottomInfo;
        public final ImageView coverImage, playIcon;
        public final ImageButton btnPlayPause;
        public final ProgressBar buffering;
        public final ImageView iconLike, iconFav;
        public final TextView textLike, textFav, textComment, textAuthor, textTitle, textMeta, textTime;
        public final SeekBar seekBar;

        public boolean liked = false;
        public boolean faved = false;
        /** 用户正在拖进度条：此时不让播放器的进度回写抢走滑块 */
        boolean seeking = false;
        /** 本地缓存条目：隐藏点赞/收藏/评论/更多等需要联网的操作栏 */
        boolean localItem = false;
        private long coverGeneration;
        private long coverCompletedGeneration = -1;
        private boolean coverLoading;
        private String pendingLocalCover;
        private int pendingCoverEdge;
        private Bitmap ownedLocalCover;

        public Holder(@NonNull View itemView) {
            super(itemView);
            pageRoot = itemView.findViewById(R.id.pageRoot);
            coverImage = itemView.findViewById(R.id.coverImage);
            playIcon = itemView.findViewById(R.id.playIcon);
            btnPlayPause = itemView.findViewById(R.id.btnPlayPause);
            buffering = itemView.findViewById(R.id.buffering);
            actionColumn = itemView.findViewById(R.id.actionColumn);
            bottomInfo = itemView.findViewById(R.id.bottomInfo);
            iconLike = itemView.findViewById(R.id.iconLike);
            iconFav = itemView.findViewById(R.id.iconFav);
            textLike = itemView.findViewById(R.id.textLike);
            textFav = itemView.findViewById(R.id.textFav);
            textComment = itemView.findViewById(R.id.textComment);
            textAuthor = itemView.findViewById(R.id.textAuthor);
            textTitle = itemView.findViewById(R.id.textTitle);
            textMeta = itemView.findViewById(R.id.textMeta);
            textTime = itemView.findViewById(R.id.textTime);
            seekBar = itemView.findViewById(R.id.seekBar);

            itemView.findViewById(R.id.actionLike).setOnClickListener(v -> {
                callback.onControlsTouched();
                int pos = getAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                callback.onLike(items.get(pos), pos);
            });
            itemView.findViewById(R.id.actionFav).setOnClickListener(v -> {
                callback.onControlsTouched();
                int pos = getAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                callback.onFav(items.get(pos), pos);
            });
            itemView.findViewById(R.id.actionComment).setOnClickListener(v -> {
                callback.onControlsTouched();
                int pos = getAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                callback.onComment(items.get(pos), pos);
            });
            itemView.findViewById(R.id.actionMore).setOnClickListener(v -> {
                callback.onControlsTouched();
                int pos = getAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                callback.onMore(items.get(pos), pos);
            });

            //单独的音量键（用户反馈 2026-11-07）：单击减/加一档系统音量，长按弹无极调音面板
            View volDown = itemView.findViewById(R.id.volDown);
            View volUp = itemView.findViewById(R.id.volUp);
            if (volDown != null) {
                volDown.setOnClickListener(v -> stepVolume(-1));
                volDown.setOnLongClickListener(v -> {
                    showVolumePanel();
                    return true;
                });
            }
            if (volUp != null) {
                volUp.setOnClickListener(v -> stepVolume(1));
                volUp.setOnLongClickListener(v -> {
                    showVolumePanel();
                    return true;
                });
            }

            //底栏播放/暂停：与双击画面共用 Fragment 的 togglePlay，图标由 setPlaying 统一回写
            if (btnPlayPause != null) {
                btnPlayPause.setOnClickListener(v -> {
                    callback.onControlsTouched();
                    callback.onTogglePlay();
                });
            }

            seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    if (!fromUser) return;
                    int pos = getAdapterPosition();
                    if (pos == RecyclerView.NO_POSITION) return;
                    callback.onSeek(items.get(pos), pos, progress * 1000);
                }

                @Override
                public void onStartTrackingTouch(SeekBar bar) {
                    seeking = true;
                    callback.onSeekStart();
                    callback.onControlsTouched();
                }

                @Override
                public void onStopTrackingTouch(SeekBar bar) {
                    seeking = false;
                    callback.onSeekStop();
                    callback.onControlsTouched();
                }
            });
        }

        /** 单击音量键：调一档系统音量并提示百分比 */
        private void stepVolume(int dir) {
            callback.onControlsTouched();
            int percent = com.RobinNotBad.BiliClient.util.VolumeKeyHelper
                    .stepSystemVolume(itemView.getContext(), dir);
            if (percent >= 0)
                com.RobinNotBad.BiliClient.util.MsgUtil.showMsg("音量：" + percent + "%");
        }

        /** 长按音量键：无极调音面板（拖动时实时套到 Fragment 持有的播放器上） */
        private void showVolumePanel() {
            callback.onControlsTouched();
            android.content.Context ctx = itemView.getContext();
            android.app.Activity act = ctx instanceof android.app.Activity
                    ? (android.app.Activity) ctx : null;
            if (act == null) return;
            com.RobinNotBad.BiliClient.util.VolumeGainPanel.show(act, callback::onVolumeGain);
        }

        public void bind(ShortVideoItem item) {
            //回收复用的 holder 会带着上一条的点赞/收藏态，按条目自己的会话状态重新套
            liked = item.likeState == 1;
            faved = item.favState == 1;
            seeking = false;
            textAuthor.setText(item.authorName);
            textTitle.setText(item.title);
            StringBuilder meta = new StringBuilder();
            if (!android.text.TextUtils.isEmpty(item.viewCount)) meta.append(item.viewCount).append("播放");
            if (!android.text.TextUtils.isEmpty(item.danmakuCount)) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(item.danmakuCount).append("弹幕");
            }
            localItem = !android.text.TextUtils.isEmpty(item.localPath);
            textMeta.setText(localItem ? "本地缓存" : meta.toString());
            //三个按钮统一口径：有数字就显示数字（8.7万 / 1234），没有才退回文字标签
            textLike.setText(item.likeCount > 0 ? ShortVideoItem.formatCount(item.likeCount) : "点赞");
            textFav.setText(item.favoriteCount > 0 ? ShortVideoItem.formatCount(item.favoriteCount) : "收藏");
            textComment.setText(item.replyCount > 0 ? ShortVideoItem.formatCount(item.replyCount) : "评论");
            ToolsUtil.setVectorIcon(iconLike, liked ? R.drawable.icon_like_1 : R.drawable.icon_like_0);
            ToolsUtil.setVectorIcon(iconFav, faved ? R.drawable.icon_fav_1 : R.drawable.icon_fav_0);
            seekBar.setMax(0);
            seekBar.setProgress(0);
            textTime.setText("00:00 / 00:00");
            //复用 holder 时同时重置居中 play 图标与底栏播放/暂停键（默认按"正在播放"套）
            setPlaying(true);
            buffering.setVisibility(View.GONE);
            showCover(true);
            //复用的 holder 会带着上一条的显隐状态，绑定时要按当前状态重新套一遍
            setControlsVisible(controlsVisible);

            clearOwnedCover();
            if (localItem) {
                if (localCoversDisposed) {
                    disposeLocalCover();
                    return;
                }
                boundLocalCovers.add(this);
                // Local cache artwork never reaches a String-model failure log. The online
                // feed continues to use the same Glide request and options as before.
                if (ToolsUtil.isHostAlive(coverImage.getContext())) Glide.with(coverImage).clear(coverImage);
                coverImage.setImageResource(R.mipmap.placeholder);
                if (android.text.TextUtils.isEmpty(item.cover)) coverCompletedGeneration = coverGeneration;
                else {
                    pendingLocalCover = item.cover;
                    android.util.DisplayMetrics metrics = coverImage.getResources().getDisplayMetrics();
                    pendingCoverEdge = Math.max(metrics.widthPixels, metrics.heightPixels);
                    startLocalCover();
                }
            } else {
                boundLocalCovers.remove(this);
                GlideUtil.request(coverImage, item.cover, 0, R.mipmap.placeholder);
            }
        }

        private void clearOwnedCover() {
            coverGeneration++;
            pendingLocalCover = null;
            if (ownedLocalCover != null) {
                coverImage.setImageDrawable(null);
                // A bitmap already submitted to RenderThread must not be recycled prematurely.
                ownedLocalCover = null;
            }
        }

        private void disposeLocalCover() {
            clearOwnedCover();
            // Even an unloaded/placeholder holder may be attached, scrap, or transient.
            coverImage.setImageDrawable(null);
        }

        /** One worker per holder at most; fast rebinds replace only the pending request. */
        private void startLocalCover() {
            if (localCoversDisposed || coverLoading || pendingLocalCover == null) return;
            final String path = pendingLocalCover;
            final int edge = pendingCoverEdge;
            final long generation = coverGeneration;
            pendingLocalCover = null;
            coverLoading = true;
            CenterThreadPool.run(() -> {
                Bitmap decoded = LocalFeedCover.decode(path, edge);
                CenterThreadPool.runOnUiThread(() -> {
                    coverLoading = false;
                    boolean alive = ToolsUtil.isHostAlive(coverImage.getContext());
                    if (alive && localItem && !localCoversDisposed && coverGeneration == generation) {
                        coverCompletedGeneration = generation;
                        if (decoded != null) {
                            ownedLocalCover = decoded;
                            coverImage.setImageBitmap(decoded);
                        }
                    } else if (decoded != null) decoded.recycle();
                    if (alive && localItem && !localCoversDisposed) startLocalCover();
                    else pendingLocalCover = null;
                });
            });
        }

        /**
         * 当前页首帧渲染完成前必须盖住封面，否则会先看到上一条视频的画面。
         *
         * <p>页面根布局的黑色底也要一起去掉：播放画面是盖在 RecyclerView <b>下面</b>的一层
         * SurfaceView，这一页不透明的话，就算封面隐藏了也看不到画面。
         */
        public void showCover(boolean show) {
            coverImage.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
            pageRoot.setBackgroundColor(show ? 0xFF000000 : 0x00000000);
        }

        /**
         * 操作栏/底栏显隐。
         *
         * <p>用 {@code INVISIBLE} 而不是 {@code alpha=0}：透明度为 0 的 View 依然能接收点击，
         * 用户看不见却会误触到"赞"，而且点了以后图标在看不见的地方变，看起来就是"点了没反应"。
         * INVISIBLE 的 View 本来就不参与触摸派发，不需要再逐个 setEnabled ——
         * 之前那版一旦漏掉一次恢复，按钮就会 permanent 处于不可点状态，很难查。
         */
        public void setControlsVisible(boolean visible) {
            actionColumn.setVisibility(localItem ? View.GONE
                    : (visible ? View.VISIBLE : View.INVISIBLE));
            bottomInfo.setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
        }

        public void setPlaying(boolean playing) {
            playIcon.setVisibility(playing ? View.GONE : View.VISIBLE);
            if (btnPlayPause != null) {
                btnPlayPause.setImageResource(playing
                        ? R.drawable.icon_pause_16 : R.drawable.icon_play_16);
                btnPlayPause.setContentDescription(playing ? "暂停" : "继续播放");
            }
        }

        public void setBuffering(boolean bufferingVisible) {
            buffering.setVisibility(bufferingVisible ? View.VISIBLE : View.GONE);
        }

        public void updateProgress(int progressMs, int durationMs) {
            if (seeking) return;
            int total = Math.max(0, durationMs) / 1000;
            if (seekBar.getMax() != total) seekBar.setMax(total);
            int current = Math.max(0, progressMs) / 1000;
            if (current > total) current = total;
            seekBar.setProgress(current);
            //StringUtil.toTime 收的是秒
            textTime.setText(StringUtil.toTime(current) + " / " + StringUtil.toTime(total));
        }
    }
}
