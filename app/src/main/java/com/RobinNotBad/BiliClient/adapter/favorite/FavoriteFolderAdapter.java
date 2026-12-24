package com.RobinNotBad.BiliClient.adapter.favorite;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.user.favorite.FavoriteAggregateActivity;
import com.RobinNotBad.BiliClient.activity.user.favorite.FavoriteVideoListActivity;
import com.RobinNotBad.BiliClient.activity.user.favorite.FavouriteOpusListActivity;
import com.RobinNotBad.BiliClient.model.FavoriteFolder;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;
import com.RobinNotBad.BiliClient.util.PressFeedback;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;
import com.bumptech.glide.request.RequestOptions;

import java.util.ArrayList;

//收藏夹Adapter

public class FavoriteFolderAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    final Context context;
    final ArrayList<FavoriteFolder> folderList;
    final long mid;
    /** 只读：看他人公开收藏夹时，不显示创建入口、图文收藏夹和长按编辑 */
    private final boolean readOnly;
    private final Runnable openSubscriptions;
    private boolean foldersLoaded;
    private OnLongClickListener onLongClickListener;
    private OnCreateClickListener onCreateClickListener;

    private static final int TYPE_CREATE = 0;
    private static final int TYPE_FOLDER = 1;
    private static final int TYPE_OPUS = 2;
    private static final int TYPE_AGGREGATE = 3;
    private static final int TYPE_SUBSCRIPTIONS = 4;
    private final long aggregateAccountGeneration = NetWorkUtil.getAccountGeneration();

    public interface OnLongClickListener {
        void onLongClick(int position);
    }

    public interface OnCreateClickListener {
        void onCreateClick();
    }

    public void setOnLongClickListener(OnLongClickListener listener) {
        this.onLongClickListener = listener;
    }

    public void setOnCreateClickListener(OnCreateClickListener listener) {
        this.onCreateClickListener = listener;
    }

    public FavoriteFolderAdapter(Context context, ArrayList<FavoriteFolder> folderList, long mid) {
        this(context, folderList, mid, false);
    }

    public FavoriteFolderAdapter(Context context, ArrayList<FavoriteFolder> folderList, long mid, boolean readOnly) {
        this(context, folderList, mid, readOnly, null);
    }

    public FavoriteFolderAdapter(Context context, ArrayList<FavoriteFolder> folderList, long mid,
                                 boolean readOnly, Runnable openSubscriptions) {
        this(context, folderList, mid, readOnly, openSubscriptions, true);
    }

    public FavoriteFolderAdapter(Context context, ArrayList<FavoriteFolder> folderList, long mid,
                                 boolean readOnly, Runnable openSubscriptions, boolean foldersLoaded) {
        this.context = context;
        this.folderList = folderList;
        this.mid = mid;
        this.readOnly = readOnly;
        this.openSubscriptions = openSubscriptions;
        this.foldersLoaded = foldersLoaded;
    }

    /** Called on the UI thread together with the first successful folder data and notify. */
    public void markFoldersLoaded() {
        foldersLoaded = true;
    }

    private int folderSize() {
        return foldersLoaded && folderList != null ? folderList.size() : 0;
    }

    /** 创建收藏夹入口只在自己的收藏页显示 */
    private boolean showCreateEntry() {
        return foldersLoaded && !readOnly;
    }

    /** 图文收藏夹接口只返回自己的图文收藏，不能用于他人主页 */
    private boolean showOpusEntry() {
        return foldersLoaded && !readOnly;
    }

    private boolean showAggregateEntry() {
        return foldersLoaded && !readOnly && mid > 0;
    }

    /** The activity supplies this action only for its valid, captured own-account session. */
    private boolean showSubscriptionsEntry() {
        return !readOnly && mid > 0 && openSubscriptions != null;
    }

    private int folderStart() {
        return (showSubscriptionsEntry() ? 1 : 0) + (showCreateEntry() ? 1 : 0)
                + (showAggregateEntry() ? 1 : 0);
    }

    private int opusPosition() {
        return folderStart() + folderSize();
    }

    @Override
    public int getItemViewType(int position) {
        int actionStart = showSubscriptionsEntry() ? 1 : 0;
        if (showSubscriptionsEntry() && position == 0) {
            return TYPE_SUBSCRIPTIONS;
        } else if (showCreateEntry() && position == actionStart) {
            return TYPE_CREATE;
        } else if (showAggregateEntry() && position == actionStart + 1) {
            return TYPE_AGGREGATE;
        } else if (showOpusEntry() && position == opusPosition()) {
            return TYPE_OPUS;
        } else {
            return TYPE_FOLDER;
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == TYPE_CREATE || viewType == TYPE_AGGREGATE || viewType == TYPE_SUBSCRIPTIONS) {
            View view = LayoutInflater.from(this.context).inflate(R.layout.cell_create_folder_button, parent, false);
            PressFeedback.install(view);
            return new CreateButtonHolder(view);
        } else {
            View view = LayoutInflater.from(this.context).inflate(R.layout.cell_favorite_folder_list, parent, false);
            PressFeedback.install(view);
            return new FavoriteHolder(view);
        }
    }

    @SuppressLint("SetTextI18n")
    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (folderList == null)
            return;
        if (holder instanceof CreateButtonHolder) {
            CreateButtonHolder createHolder = (CreateButtonHolder) holder;
            if (getItemViewType(position) == TYPE_SUBSCRIPTIONS) {
                createHolder.text.setText(R.string.subscription_title);
                createHolder.itemView.setOnClickListener(v -> openSubscriptions.run());
                return;
            }
            if (getItemViewType(position) == TYPE_AGGREGATE) {
                createHolder.text.setText(R.string.favorite_aggregate_title);
                createHolder.itemView.setOnClickListener(v ->
                        context.startActivity(new Intent(context, FavoriteAggregateActivity.class)
                                .putExtra(FavoriteAggregateActivity.EXTRA_MID, mid)
                                .putExtra(FavoriteAggregateActivity.EXTRA_GENERATION, aggregateAccountGeneration)));
                return;
            }
            createHolder.itemView.setOnClickListener(v -> {
                if (onCreateClickListener != null) {
                    onCreateClickListener.onCreateClick();
                }
            });
        } else if (holder instanceof FavoriteHolder) {
            FavoriteHolder favoriteHolder = (FavoriteHolder) holder;
            if (showOpusEntry() && position == opusPosition()) {
                favoriteHolder.name.setText("图文收藏夹");
                favoriteHolder.count.setText("");
                Glide.with(BiliTerminal.context).asDrawable()
                        .load(StringUtil.getDrawable(context, R.drawable.article_fav_cover))
                        .transition(GlideUtil.getTransitionOptions())
                        .apply(RequestOptions.bitmapTransform(new RoundedCorners(ToolsUtil.dp2px(5))))
                        .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                        .into(favoriteHolder.cover);
                favoriteHolder.itemView.setOnClickListener(v -> {
                    Intent intent = new Intent(context, FavouriteOpusListActivity.class);
                    context.startActivity(intent);
                });
                favoriteHolder.itemView.setOnLongClickListener(null);
            } else {
                int folderIndex = position - folderStart();
                if (folderIndex < 0 || folderIndex >= folderSize()) return;
                FavoriteFolder folder = folderList.get(folderIndex);
                if (folder == null)
                    return;

                favoriteHolder.name.setText(StringUtil.htmlToString(folder.name));
                //v3 接口不再返回收藏夹容量上限（maxCount=0）：只显示数量；
                //老缓存数据里可能还有上限值，那就沿用老样式，不把 /0 显示出来
                favoriteHolder.count.setText(folder.maxCount > 0
                        ? folder.videoCount + "/" + folder.maxCount
                        : String.valueOf(folder.videoCount));
                GlideUtil.requestCover(favoriteHolder.cover, folder.cover, R.mipmap.placeholder);
                favoriteHolder.itemView.setOnClickListener(view -> {
                    Intent intent = new Intent();
                    intent.setClass(context, FavoriteVideoListActivity.class);
                    //v3 的内容接口只认 media_id；fid 一并带上，供老数据/兜底换算使用
                    intent.putExtra("mediaId", folder.mediaId);
                    intent.putExtra("fid", folder.id);
                    intent.putExtra("mid", mid);
                    intent.putExtra("name", folder.name);
                    //他人的公开夹只能是只读：详情页不出现管理/批量取消/长按删除
                    intent.putExtra("readOnly", readOnly);
                    context.startActivity(intent);
                });
                favoriteHolder.itemView.setOnLongClickListener(readOnly ? null : view -> {
                    if (onLongClickListener != null && !folder.isDefault) {
                        onLongClickListener.onLongClick(folderIndex);
                    } else if (folder.isDefault) {
                        com.RobinNotBad.BiliClient.util.MsgUtil.showMsg("默认收藏夹不能编辑");
                    }
                    return true;
                });
            }
        }
    }

    @Override
    public int getItemCount() {
        return folderStart() + folderSize() + (showOpusEntry() ? 1 : 0);
    }

    public static class FavoriteHolder extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView count;
        final ImageView cover;

        public FavoriteHolder(@NonNull View itemView) {
            super(itemView);
            name = itemView.findViewById(R.id.text_title);
            count = itemView.findViewById(R.id.text_itemcount);
            cover = itemView.findViewById(R.id.img_cover);
        }
    }

    public static class CreateButtonHolder extends RecyclerView.ViewHolder {
        final TextView text;

        public CreateButtonHolder(@NonNull View itemView) {
            super(itemView);
            text = itemView.findViewById(R.id.text);
        }
    }
}
