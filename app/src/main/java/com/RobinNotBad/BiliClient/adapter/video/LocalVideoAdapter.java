package com.RobinNotBad.BiliClient.adapter.video;

import android.annotation.SuppressLint;
import com.RobinNotBad.BiliClient.activity.video.local.LocalCachePlayback;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Build;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.activity.video.local.LocalPageChooseActivity;
import com.RobinNotBad.BiliClient.listener.OnItemLongClickListener;
import com.RobinNotBad.BiliClient.model.LocalVideo;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.PressFeedback;
import com.bumptech.glide.Glide;

import java.util.ArrayList;
import java.util.Locale;

//本地视频Adapter
//2023-10-04

public class LocalVideoAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    final Context context;
    final ArrayList<LocalVideo> localVideoList;
    final boolean audioOnlyMode;
    OnItemLongClickListener longClickListener;
    OnAudioItemClickListener audioClickListener;
    OnAudioEntryClickListener audioEntryClickListener;
    OnVideoEntryClickListener videoEntryClickListener;
    OnFeedEntryClickListener feedEntryClickListener;
    private Runnable searchClickListener;
    private String searchQuery = "";
    private boolean hasUnfilteredVideos;
    private boolean loading;
    private boolean storagePermissionMissing;
    private Runnable requestStoragePermission;
    private Runnable openStorageSettings;
    private int queueFailureCount;

    public void setQueueFailureCount(int count) {
        if (queueFailureCount == count) return;
        queueFailureCount = count;
        notifyItemChanged(0);
    }

    public void setOnSearchClickListener(Runnable listener) {
        searchClickListener = listener;
    }

    public void setStoragePermissionActions(Runnable requestPermission, Runnable openSettings) {
        requestStoragePermission = requestPermission;
        openStorageSettings = openSettings;
    }

    public void setListState(String query, boolean hasVideos, boolean loading, boolean permissionMissing) {
        this.searchQuery = query;
        this.hasUnfilteredVideos = hasVideos;
        this.loading = loading;
        this.storagePermissionMissing = permissionMissing;
        notifyDataSetChanged();
    }

    /**
     * 列表头的「听缓存（音频）」入口：把缓存里的音频按列表顺序灌进听歌队列。
     *
     * <p>2026-11-21 反馈：缓存完一批音频后，用户得先绕到收藏夹页面才能进听歌模式；
     * 这里把入口直接放到缓存页，不必再进收藏夹。
     */
    public interface OnAudioEntryClickListener {
        void onAudioEntryClick();
    }

    /** 列表头「听视频」入口：把缓存视频按列表顺序灌进本地音频队列 */
    public interface OnVideoEntryClickListener {
        void onVideoEntryClick();
    }

    /** 列表头「刷视频」入口：把缓存视频做成竖屏一屏一条的信息流 */
    public interface OnFeedEntryClickListener {
        void onFeedEntryClick();
    }

    /**
     * 纯音频条目被点击：交给宿主的听歌队列，从这一条往下连播。
     *
     * <p>为什么单独开一个回调：内置播放器是单曲的，点缓存条目进去播完就停，
     * 用户以为"缓存不能自动接下一首"（1.3.5 反馈）。音频没有画面，走队列页更合适。
     */
    public interface OnAudioItemClickListener {
        void onAudioItemClick(int position);
    }

    public LocalVideoAdapter(Context context, ArrayList<LocalVideo> localVideoList) {
        this(context, localVideoList, false);
    }

    public LocalVideoAdapter(Context context, ArrayList<LocalVideo> localVideoList, boolean audioOnlyMode) {
        this.context = context;
        this.localVideoList = localVideoList;
        this.audioOnlyMode = audioOnlyMode;
    }

    public void setOnLongClickListener(OnItemLongClickListener listener) {
        this.longClickListener = listener;
    }

    public void setOnAudioItemClickListener(OnAudioItemClickListener listener) {
        this.audioClickListener = listener;
    }

    public void setOnAudioEntryClickListener(OnAudioEntryClickListener listener) {
        this.audioEntryClickListener = listener;
    }

    public void setOnVideoEntryClickListener(OnVideoEntryClickListener listener) {
        this.videoEntryClickListener = listener;
    }

    public void setOnFeedEntryClickListener(OnFeedEntryClickListener listener) {
        this.feedEntryClickListener = listener;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == 0) {
            View view = LayoutInflater.from(this.context).inflate(R.layout.cell_video_local, parent, false);
            PressFeedback.install(view);
            return new LocalVideoHolder(view);
        } else {
            View view = LayoutInflater.from(this.context).inflate(R.layout.cell_local_header, parent, false);
            PressFeedback.install(view);
            return new LocalHeaderHolder(view);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (position != 0) {
            int realPosition = position - 1;
            if (realPosition < 0 || realPosition >= localVideoList.size())
                return;
            LocalVideo localVideo = localVideoList.get(realPosition);
            if (localVideo == null)
                return;

            ((LocalVideoHolder) holder).showLocalVideo(localVideo, context, audioOnlyMode);

            holder.itemView.setOnClickListener(view -> {
                int boundPosition = holder.getAdapterPosition();
                if (boundPosition <= 0 || boundPosition > localVideoList.size()
                        || localVideoList.get(boundPosition - 1) != localVideo) return;
                //纯音频缓存条目：交给宿主的听歌队列，从这条开始连播（1.3.5 反馈 R1）
                if (localVideo.videoFileList != null && localVideo.videoFileList.size() == 1
                        && localVideo.videoFileList.get(0).endsWith("audio.m4a")
                        && audioClickListener != null) {
                    audioClickListener.onAudioItemClick(realPosition);
                    return;
                }
                if (localVideo.videoFileList != null && localVideo.videoFileList.size() == 1) {
                    PlayerData playerData = new PlayerData(PlayerData.TYPE_LOCAL);
                    String mediaPath = localVideo.videoFileList.get(0);
                    playerData.videoUrl = mediaPath;
                    if (localVideo.danmakuFileList != null && !localVideo.danmakuFileList.isEmpty()) {
                        playerData.danmakuUrl = localVideo.danmakuFileList.get(0);
                    }
                    playerData.title = localVideo.title;

                    LocalCachePlayback.open(context, playerData);
                } else if (localVideo.videoFileList != null && localVideo.videoFileList.size() > 1) {
                    Intent intent = new Intent();
                    intent.setClass(context, LocalPageChooseActivity.class);
                    intent.putExtra("pageList", localVideo.pageList);
                    intent.putExtra("videoFileList", localVideo.videoFileList);
                    intent.putExtra("danmakuFileList", localVideo.danmakuFileList);
                    intent.putExtra("title", localVideo.title);
                    context.startActivity(intent);
                }
            });

            holder.itemView.setOnLongClickListener(view -> {
                if (longClickListener != null) {
                    int boundPosition = holder.getAdapterPosition();
                    if (boundPosition <= 0 || boundPosition > localVideoList.size()
                            || localVideoList.get(boundPosition - 1) != localVideo) return false;
                    longClickListener.onItemLongClick(boundPosition - 1);
                    return true;
                } else
                    return false;
            });
        } else
            ((LocalHeaderHolder) holder).show(context, audioEntryClickListener, videoEntryClickListener,
                    feedEntryClickListener, audioOnlyMode, localVideoList == null || localVideoList.isEmpty(),
                    searchClickListener == null ? localVideoList != null && !localVideoList.isEmpty()
                            : hasUnfilteredVideos, searchClickListener, searchQuery, loading, queueFailureCount,
                    storagePermissionMissing, requestStoragePermission, openStorageSettings);
    }

    @Override
    public int getItemCount() {
        return localVideoList != null ? localVideoList.size() + 1 : 1;
    }

    public static class LocalHeaderHolder extends RecyclerView.ViewHolder {

        final View audioEntry;
        final View videoEntry;
        final View feedEntry;
        final View downloadCard;
        final TextView downloadText;
        final TextView audioTitle;
        final TextView audioSub;
        final TextView videoTitle;
        final TextView videoSub;
        final TextView feedTitle;
        final TextView feedSub;
        final TextView localEmpty;
        final View storagePermission;
        final View requestPermission;
        final View openSettings;
        final View cacheSearch;
        final View audioSearch;
        final ImageView audioIcon;
        final ImageView videoIcon;
        final ImageView feedIcon;

        public LocalHeaderHolder(@NonNull View itemView) {
            super(itemView);
            //下载列表：保持原来的位置与行为（第一个 header 行）；听歌模式页不需要它
            downloadCard = itemView.findViewById(R.id.downloadListCard);
            downloadText = itemView.findViewById(R.id.downloadListText);
            downloadText.setOnClickListener(v ->
                    v.getContext().startActivity(new Intent(v.getContext(), DownloadListActivity.class)));
            cacheSearch = itemView.findViewById(R.id.local_cache_search);
            audioSearch = itemView.findViewById(R.id.local_audio_search);
            audioEntry = itemView.findViewById(R.id.local_audio_entry);
            audioTitle = audioEntry.findViewById(R.id.audioEntryTitle);
            audioSub = audioEntry.findViewById(R.id.audioEntrySub);
            audioIcon = audioEntry.findViewById(R.id.audioEntryIcon);
            //两张入口卡内层 id 相同，必须从各自的 include 根往下找，不能用 itemView 全局找
            videoEntry = itemView.findViewById(R.id.local_video_entry);
            videoTitle = videoEntry.findViewById(R.id.audioEntryTitle);
            videoSub = videoEntry.findViewById(R.id.audioEntrySub);
            videoIcon = videoEntry.findViewById(R.id.audioEntryIcon);
            feedEntry = itemView.findViewById(R.id.local_feed_entry);
            feedTitle = feedEntry.findViewById(R.id.audioEntryTitle);
            feedSub = feedEntry.findViewById(R.id.audioEntrySub);
            feedIcon = feedEntry.findViewById(R.id.audioEntryIcon);
            localEmpty = itemView.findViewById(R.id.local_empty);
            storagePermission = itemView.findViewById(R.id.cache_storage_permission);
            requestPermission = itemView.findViewById(R.id.cache_storage_permission_request);
            openSettings = itemView.findViewById(R.id.cache_storage_permission_settings);
        }

        public void show(Context context, OnAudioEntryClickListener listener,
                         OnVideoEntryClickListener videoListener,
                         OnFeedEntryClickListener feedListener,
                         boolean audioOnlyMode, boolean empty, boolean hasVideos,
                         Runnable searchListener, String searchQuery, boolean loading, int queueFailureCount,
                         boolean permissionMissing, Runnable requestStorage, Runnable openStorageSettings) {
            storagePermission.setVisibility(permissionMissing ? View.VISIBLE : View.GONE);
            requestPermission.setOnClickListener(permissionMissing && requestStorage != null
                    ? v -> requestStorage.run() : null);
            openSettings.setOnClickListener(permissionMissing && openStorageSettings != null
                    ? v -> openStorageSettings.run() : null);
            audioEntry.setVisibility(permissionMissing ? View.GONE : View.VISIBLE);
            if (downloadCard != null)
                downloadCard.setVisibility(audioOnlyMode ? View.GONE : View.VISIBLE);
            downloadText.setText(queueFailureCount == 0 ? context.getString(R.string.cache_download_queue)
                    : context.getString(R.string.cache_download_queue_with_failures, queueFailureCount));
            bindSearch(cacheSearch, !permissionMissing && !audioOnlyMode, searchListener, searchQuery);
            bindSearch(audioSearch, !permissionMissing && audioOnlyMode, searchListener, searchQuery);
            if (localEmpty != null) {
                if (searchQuery.isEmpty()) {
                    localEmpty.setText(audioOnlyMode ? "还没有缓存音频~" : "还没有视频缓存~");
                } else {
                    localEmpty.setText(R.string.local_list_search_no_results);
                }
                localEmpty.setVisibility(empty && !loading && !permissionMissing ? View.VISIBLE : View.GONE);
            }
            if (audioOnlyMode) {
                audioTitle.setText("播放全部");
                audioSub.setText("从第一首开始连续播放");
            } else {
                audioTitle.setText("听歌模式");
                audioSub.setText("缓存音频单独列表，点进去连播");
            }
            //听视频入口与听歌模式同款卡片，放在它下方；只在主页面且有视频缓存时显示
            boolean showVideo = !permissionMissing && !audioOnlyMode && hasVideos;
            if (videoEntry != null) {
                videoEntry.setVisibility(showVideo ? View.VISIBLE : View.GONE);
                if (showVideo) {
                    videoTitle.setText("听视频");
                    videoSub.setText("缓存视频直接连播，只出声不看画面");
                }
                videoEntry.setOnClickListener(showVideo && videoListener != null
                        ? v -> videoListener.onVideoEntryClick() : null);
            }
            //刷视频入口：与听视频同样的展示条件（主页且有视频缓存）
            if (feedEntry != null) {
                feedEntry.setVisibility(showVideo ? View.VISIBLE : View.GONE);
                if (showVideo) {
                    feedTitle.setText("刷视频");
                    feedSub.setText("缓存视频组成信息流，一屏一条上滑换片");
                }
                feedEntry.setOnClickListener(showVideo && feedListener != null
                        ? v -> feedListener.onFeedEntryClick() : null);
            }
            //小屏/手表与收藏页同一口径：隐藏副标题、收小图标，避免入口卡占掉太多高度
            styleEntry(audioSub, audioIcon, context);
            if (showVideo) {
                styleEntry(videoSub, videoIcon, context);
                if (feedEntry != null) styleEntry(feedSub, feedIcon, context);
            }
            audioEntry.setOnClickListener(v -> {
                if (listener != null) listener.onAudioEntryClick();
            });
        }

        private void bindSearch(View button, boolean shown, Runnable listener, String query) {
            if (button == null) return;
            button.setVisibility(shown && listener != null ? View.VISIBLE : View.GONE);
            Context context = button.getContext();
            button.setContentDescription(query.isEmpty()
                    ? context.getString(R.string.local_list_search)
                    : context.getString(R.string.local_list_search_active, query));
            button.setSelected(!query.isEmpty());
            button.setAlpha(query.isEmpty() ? 0.8f : 1f);
            button.setOnClickListener(listener == null ? null : v -> listener.run());
        }

        /** 入口卡片的小屏收口：副标题隐藏、图标缩到 24dp、图标跟随主题色 */
        private void styleEntry(TextView sub, ImageView icon, Context context) {
            float density = context.getResources().getDisplayMetrics().density;
            int screenHeightDp = (int) (context.getResources().getDisplayMetrics().heightPixels / density);
            int screenWidthDp = context.getResources().getConfiguration().screenWidthDp;
            if (screenHeightDp < 420 || screenWidthDp < 360) {
                sub.setVisibility(View.GONE);
                ViewGroup.LayoutParams lp = icon.getLayoutParams();
                int side = (int) (24 * density + 0.5f);
                lp.width = side;
                lp.height = side;
                icon.setLayoutParams(lp);
            } else {
                sub.setVisibility(View.VISIBLE);
            }
            //图标跟随主题色（API 21+ 才能直接 tint；低版本保持矢量原色）
            if (Build.VERSION.SDK_INT >= 21) {
                icon.setImageTintList(ColorStateList.valueOf(ThemeManager.getPrimary()));
            }
        }
    }

    public static class LocalVideoHolder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView extra;
        final TextView audioBadge;
        final ImageView cover;

        public LocalVideoHolder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.text_title);
            extra = itemView.findViewById(R.id.text_extra);
            audioBadge = itemView.findViewById(R.id.audio_badge);
            cover = itemView.findViewById(R.id.img_cover);
        }

        @SuppressLint("SetTextI18n")
        public void showLocalVideo(LocalVideo videoCard, Context context, boolean audioOnlyMode) {
            title.setText(videoCard.title);
            String size = String.format(Locale.CHINA, "%.2f", videoCard.size / 1000000f) + "MB";
            extra.setText(size);
            if (audioBadge != null)
                audioBadge.setVisibility(videoCard.audioOnly || audioOnlyMode
                        ? View.VISIBLE : View.GONE);

            try {
                //本地封面非 http 路径，GlideUtil.url 内部原样返回，requestCover 可安全复用
                GlideUtil.requestCover(cover, videoCard.cover, R.mipmap.placeholder);
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public int getItemViewType(int position) {
        return position == 0 ? 1 : 0;
    }
}
