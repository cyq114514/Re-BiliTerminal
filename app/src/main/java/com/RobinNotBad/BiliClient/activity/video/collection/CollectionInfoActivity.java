package com.RobinNotBad.BiliClient.activity.video.collection;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.ImageViewerActivity;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardHolder;
import com.RobinNotBad.BiliClient.model.Collection;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.service.DownloadService;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.bumptech.glide.Glide;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public class CollectionInfoActivity extends RefreshListActivity {
    private Collection collection = null;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        long from_aid = getIntent().getLongExtra("fromVideo", -1);
        int season_id = getIntent().getIntExtra("season_id", -1);
        long mid = getIntent().getLongExtra("mid", -1);
        setPageName("合集详情");

        TerminalContext.getInstance().getVideoInfoByAidOrBvId(from_aid, null).observe(this, result -> {
            //失败必须关圈+空态：此前只挂 onSuccess，失败时初始转圈永久不停（C-04）
            result.onFailure(e -> {
                setRefreshing(false);
                showEmptyView("合集信息获取失败\n请检查网络后返回重进");
            });
            result.onSuccess((videoInfo -> {
                if (!ToolsUtil.isHostAlive(this)) return;
                collection = videoInfo.collection;

                RecyclerView.Adapter<RecyclerView.ViewHolder> adapter;
                View.OnClickListener downloadClick = view -> confirmDownloadAll();
                if (collection.sections == null && collection.cards != null) {
                    adapter = new CardAdapter(this, collection, downloadClick);
                } else if (collection.sections != null) {
                    adapter = new SectionAdapter(this, collection, recyclerView, downloadClick);
                    List<Collection.Section> sections = collection.sections;
                    int pos = 1;
                    for (Collection.Section section : sections) {
                        pos++;
                        List<Collection.Episode> episodes = section.episodes;
                        for (Collection.Episode episode : episodes) {
                            pos++;
                            if (episode.aid == from_aid) {
                                Objects.requireNonNull(recyclerView.getLayoutManager()).scrollToPosition(--pos);
                            }
                        }
                    }
                } else {
                    finish();
                    return;
                }

                setAdapter(adapter);
                hideEmptyView();
                setRefreshing(false);
            }));
        });
    }

    /**
     * 合集批量下载：先弹确认（体积提示），再一次把全集加入音频下载队列。
     *
     * <p>合集列表由视频详情接口的 {@code ugc_season} 一次返回全部集数，不像收藏夹需要逐页续拉，
     * 所以这里不做分页循环，直接把已拿到的 episodes 映射成 {@link VideoCard} 入队。
     */
    private void confirmDownloadAll() {
        final List<VideoCard> items = buildDownloadItems();
        if (items.isEmpty()) {
            MsgUtil.showMsg("该合集没有可下载的稿件");
            return;
        }
        new AdaptiveDialog.Builder(this)
                .setTitle("合集批量下载（音频）")
                .setMessage("将把整个合集的音频加入下载队列：共 " + items.size() + " 集。\n\n"
                        + "按每集约 6MB 估算，" + (items.size() * 6) + "MB 左右，请留意剩余空间。"
                        + "下载在后台进行，可在「我的 → 下载」查看进度，可随时取消。")
                .setPositiveButton("下载", (dialog, which) -> {
                    MsgUtil.showMsg("已提交 " + items.size() + " 条音频下载（重复项自动跳过）");
                    DownloadService.startDownloadBatch(items, 16);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * 把合集内所有可选集映射成下载条目。
     *
     * <p>关键点：列表里渲染用的 VideoCard 是就地新建的、不带 cid，而
     * {@link DownloadService#startDownloadBatch} 要求 cid &gt; 0；这里必须从
     * {@link Collection.Episode#cid} 补回来。cid 由详情接口的 {@code episodes[].cid} 直接给出，
     * 不需要额外请求。
     *
     * <p>下载目录按标题命名（{@code FileUtil.getVideoDownloadPath(title, null)}），合集里出现同名集时
     * 会落到同一个目录互相覆盖，因此重复标题补一个序号后缀。
     */
    private List<VideoCard> buildDownloadItems() {
        List<VideoCard> items = new ArrayList<>();
        if (collection == null || collection.sections == null) return items;
        Set<String> usedTitles = new HashSet<>();
        int index = 0;
        for (Collection.Section section : collection.sections) {
            if (section == null || section.episodes == null) continue;
            for (Collection.Episode episode : section.episodes) {
                index++;
                if (episode == null || episode.aid <= 0 || episode.cid <= 0) continue;
                VideoInfo arc = episode.arc;
                String title = !TextUtils.isEmpty(episode.title) ? episode.title
                        : (arc != null && !TextUtils.isEmpty(arc.title) ? arc.title : "第 " + index + " 集");
                String dirTitle = usedTitles.contains(title) ? title + "（" + index + "）" : title;
                usedTitles.add(dirTitle);
                String upName = "";
                if (arc != null && arc.staff != null && !arc.staff.isEmpty() && arc.staff.get(0) != null) {
                    upName = arc.staff.get(0).name;
                }
                String viewText = (arc != null && arc.stats != null) ? StringUtil.toWan(arc.stats.view) : "";
                VideoCard card = new VideoCard(dirTitle, upName, viewText,
                        arc == null ? "" : arc.cover, episode.aid, episode.bvid);
                card.cid = episode.cid;
                items.add(card);
            }
        }
        return items;
    }

    static class CardAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        final Collection collection;
        final Context context;
        final List<VideoCard> data;
        final View.OnClickListener downloadClick;

        public CardAdapter(Context context, Collection collection, View.OnClickListener downloadClick) {
            this.context = context;
            this.data = collection.cards;
            this.collection = collection;
            this.downloadClick = downloadClick;
        }

        @Override
        public int getItemViewType(int position) {
            return position == 0 ? -1 : 0;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == -1) {
                View view = LayoutInflater.from(this.context).inflate(R.layout.cell_collection_info, parent, false);
                return new CollectionInfoHolder(view, downloadClick);
            } else {
                View view = LayoutInflater.from(this.context).inflate(R.layout.cell_video_list, parent, false);
                return new VideoCardHolder(view);
            }
        }

        @SuppressLint("SetTextI18n")
        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (holder instanceof VideoCardHolder) {
                position--;
                VideoCardHolder videoCardHolder = (VideoCardHolder) holder;
                VideoCard videoCard = data.get(position);
                videoCardHolder.itemView.setOnClickListener((view) -> TerminalContext.getInstance().enterVideoDetailPage(context, videoCard.aid, videoCard.bvid));
                videoCardHolder.showVideoCard(videoCard, context);
            } else if (holder instanceof CollectionInfoHolder) {
                CollectionInfoHolder collectionInfoHolder = (CollectionInfoHolder) holder;
                collectionInfoHolder.name.setText(collection.title);
                collectionInfoHolder.desc.setText(TextUtils.isEmpty(collection.intro) ? "这里没有简介哦" : collection.intro);
                collectionInfoHolder.playTimes.setText("共" + collection.view);
                GlideUtil.requestCover(collectionInfoHolder.cover, collection.cover, R.mipmap.placeholder);
                collectionInfoHolder.cover.setOnClickListener(view -> context.startActivity(new Intent(context, ImageViewerActivity.class).putExtra("imageList", new ArrayList<>(Collections.singletonList(collection.cover)))));
                StringUtil.setCopy(collectionInfoHolder.name, collectionInfoHolder.desc);
                StringUtil.setLink(collectionInfoHolder.desc);
            }
        }

        @Override
        public int getItemCount() {
            return data.size() + 1;
        }

        static class CollectionInfoHolder extends RecyclerView.ViewHolder {
            final TextView name;
            final TextView desc;
            final TextView playTimes;
            final ImageView cover;
            final View downloadEntry;

            public CollectionInfoHolder(@NonNull View itemView, View.OnClickListener downloadClick) {
                super(itemView);
                this.name = itemView.findViewById(R.id.name);
                this.desc = itemView.findViewById(R.id.desc);
                this.cover = itemView.findViewById(R.id.img_cover);
                this.playTimes = itemView.findViewById(R.id.playTimes);
                this.downloadEntry = itemView.findViewById(R.id.collectionDownloadEntry);
                if (downloadEntry != null) downloadEntry.setOnClickListener(downloadClick);
            }
        }
    }

    static class SectionAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        final Collection collection;
        final RecyclerView recyclerView;
        final Context context;
        final List<Collection.Section> data;
        final List<Integer> types = new ArrayList<>();
        final View.OnClickListener downloadClick;
        final int downloadCount;

        public SectionAdapter(Context context, Collection collection, RecyclerView recyclerView,
                              View.OnClickListener downloadClick) {
            this.context = context;
            this.data = collection.sections;
            this.collection = collection;
            this.recyclerView = recyclerView;
            this.downloadClick = downloadClick;
            //types 只依赖构造时的 data（只读），构建一次即可：
            //此前 getItemViewType/getSectionPos/getEpisodePos 每次调用都全量重建，集数多时每个 bind O(n) 三次
            rebuildTypes();
            //可下载集数只在构造时统计一次（aid/cid 齐全才入队），避免每集 bind 都遍历全集
            int count = 0;
            for (Collection.Section section : data) {
                if (section == null || section.episodes == null) continue;
                for (Collection.Episode episode : section.episodes) {
                    if (episode != null && episode.aid > 0 && episode.cid > 0) count++;
                }
            }
            this.downloadCount = count;
        }

        @Override
        public int getItemViewType(int position) {
            if (position == 0) return -1;
            return types.get(--position);
        }

        private void rebuildTypes() {
            synchronized (this) {
                types.clear();
                for (Collection.Section section : data) {
                    types.add(1);
                    for (int i = 0; i < section.episodes.size(); i++) {
                        types.add(0);
                    }
                }
            }
        }

        private int getSectionPos(int pos) {
            int sectionPos = -1;
            for (int i = 0; i <= pos; i++) {
                if (types.get(i) == 1) sectionPos++;
            }
            return sectionPos;
        }

        private int getEpisodePos(int pos) {
            int episodePos = -1;
            for (int i = pos; i >= 0; i--) {
                if (types.get(i) == 1) return episodePos;
                episodePos++;
            }
            return 1;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == -1) {
                View view = LayoutInflater.from(this.context).inflate(R.layout.cell_collection_info, parent, false);
                return new CollectionInfoHolder(view, downloadClick);
            } else if (viewType == 0) {
                View view = LayoutInflater.from(this.context).inflate(R.layout.cell_video_list, parent, false);
                return new VideoCardHolder(view);
            } else {
                return new SectionHolder(new TextView(context));
            }
        }

        @SuppressLint("SetTextI18n")
        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (holder instanceof SectionHolder) {
                position--;
                ((SectionHolder) holder).item.setText(data.get(getSectionPos(position)).title);
            } else if (holder instanceof VideoCardHolder) {
                position--;
                VideoCardHolder videoCardHolder = (VideoCardHolder) holder;
                VideoInfo videoInfo = data.get(getSectionPos(position)).episodes.get(getEpisodePos(position)).arc;
                VideoCard videoCard = new VideoCard(videoInfo.title, "", StringUtil.toWan(videoInfo.stats.view), videoInfo.cover, videoInfo.aid, videoInfo.bvid);
                videoCardHolder.itemView.setOnClickListener((view) -> TerminalContext.getInstance().enterVideoDetailPage(context, videoCard.aid, videoCard.bvid));
                videoCardHolder.showVideoCard(videoCard, context);
            } else if (holder instanceof CollectionInfoHolder) {
                CollectionInfoHolder collectionInfoHolder = (CollectionInfoHolder) holder;
                collectionInfoHolder.name.setText(collection.title);
                collectionInfoHolder.desc.setText(TextUtils.isEmpty(collection.intro) ? "这里没有简介哦" : collection.intro);
                collectionInfoHolder.playTimes.setText("共" + collection.view);
                GlideUtil.requestCover(collectionInfoHolder.cover, collection.cover, R.mipmap.placeholder);
                collectionInfoHolder.cover.setOnClickListener(view -> context.startActivity(new Intent(context, ImageViewerActivity.class).putExtra("imageList", new ArrayList<>(Collections.singletonList(collection.cover)))));
                if (collectionInfoHolder.downloadEntry != null) {
                    View sub = collectionInfoHolder.downloadEntry.findViewById(R.id.collectionDownloadSub);
                    if (sub instanceof TextView) {
                        ((TextView) sub).setText(downloadCount > 0
                                ? "共 " + downloadCount + " 集加入下载队列，可后台继续"
                                : "该合集暂无可下载的稿件");
                    }
                }
            }
        }

        @Override
        public int getItemCount() {
            int count = 0;
            for (Collection.Section section : data) {
                count++;
                count += section.episodes.size();
            }
            return ++count;
        }

        static class SectionHolder extends RecyclerView.ViewHolder {
            private final TextView item;

            public SectionHolder(@NonNull TextView itemView) {
                super(itemView);
                this.item = itemView;
                this.item.setLeft(5);
            }
        }

        static class CollectionInfoHolder extends RecyclerView.ViewHolder {
            final TextView name;
            final TextView desc;
            final TextView playTimes;
            final ImageView cover;
            final View downloadEntry;

            public CollectionInfoHolder(@NonNull View itemView, View.OnClickListener downloadClick) {
                super(itemView);
                this.name = itemView.findViewById(R.id.name);
                this.desc = itemView.findViewById(R.id.desc);
                this.cover = itemView.findViewById(R.id.img_cover);
                this.playTimes = itemView.findViewById(R.id.playTimes);
                this.downloadEntry = itemView.findViewById(R.id.collectionDownloadEntry);
                if (downloadEntry != null) downloadEntry.setOnClickListener(downloadClick);
            }
        }
    }
}