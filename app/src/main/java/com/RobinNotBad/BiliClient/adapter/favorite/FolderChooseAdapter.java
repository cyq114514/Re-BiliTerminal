package com.RobinNotBad.BiliClient.adapter.favorite;

import android.app.Activity;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.api.FavoriteApi;
import com.RobinNotBad.BiliClient.event.VideoFavoriteEvent;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.theme.UiAlpha;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.google.android.material.card.MaterialCardView;

import org.greenrobot.eventbus.EventBus;
import org.json.JSONException;

import java.io.IOException;
import java.util.ArrayList;

//选择收藏夹
//2023-08-28

public class FolderChooseAdapter extends RecyclerView.Adapter<FolderChooseAdapter.FolderHolder> {

    final Context context;
    final ArrayList<String> folderList;
    final ArrayList<Boolean> chooseState;
    /** 收藏夹 media_id 列表（v3 的 add/del 只认 media_id，传老 fid 会被服务端拒绝） */
    final ArrayList<Long> mediaIdList;
    final long aid;
    private final long mid;
    private final boolean initiallyFavoured;
    private int pendingPosition = RecyclerView.NO_POSITION;
    private boolean before;
    private boolean changed;

    public FolderChooseAdapter(Context context, ArrayList<String> folderList, ArrayList<Long> mediaIdList,
                               ArrayList<Boolean> chooseState, long aid) {
        this.context = context;
        this.folderList = folderList;
        this.mediaIdList = mediaIdList;
        this.chooseState = chooseState;
        this.aid = aid;
        this.mid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        initiallyFavoured = chooseState.contains(true);
    }

    @NonNull
    @Override
    public FolderHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(this.context).inflate(R.layout.cell_choose, parent, false);
        return new FolderHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull FolderHolder holder, int position) {
        if (position < 0 || position >= folderList.size())
            return;
        if (position >= chooseState.size() || position >= mediaIdList.size())
            return;

        MaterialCardView cardView = (MaterialCardView) holder.itemView;

        holder.folder_name.setText(folderList.get(position));
        setCardView(cardView, chooseState.get(position));

        holder.itemView.setOnClickListener(view -> {
            int adapterPosition = holder.getAdapterPosition();
            if (adapterPosition == RecyclerView.NO_POSITION) return;
            if (adapterPosition >= chooseState.size() || adapterPosition >= mediaIdList.size()) return;

            if (!beginChange(adapterPosition)) return;
            boolean selected = chooseState.get(adapterPosition);
            long mediaId = mediaIdList.get(adapterPosition);
            setCardView(cardView, selected);

            CenterThreadPool.run(() -> {
                String error = null;
                try {
                    if (!sameAccount()) {
                        CenterThreadPool.runOnUiThread(() -> completeChange("登录账号已切换"));
                        return;
                    }
                    int result = !selected
                            ? FavoriteApi.deleteFavorite(aid, mediaId)
                            : FavoriteApi.addFavorite(aid, mediaId);
                    if (result != 0) {
                        error = (!selected ? "删除失败！错误码：" : "添加失败！错误码：") + result;
                    }
                } catch (IOException | JSONException | RuntimeException e) {
                    Logu.e("收藏夹操作失败: " + e);
                    error = "操作失败，请检查网络";
                }
                String failure = error;
                CenterThreadPool.runOnUiThread(() -> completeChange(failure));
            });
        });
    }

    private boolean sameAccount() {
        return mid > 0 && mid == SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
    }

    boolean beginChange(int position) {
        if (pendingPosition != RecyclerView.NO_POSITION || !sameAccount()) return false;
        pendingPosition = position;
        before = chooseState.contains(true);
        chooseState.set(position, !chooseState.get(position));
        publish(true);
        return true;
    }

    private void publish(boolean pending) {
        EventBus.getDefault().post(new VideoFavoriteEvent(mid, aid, before, chooseState.contains(true), pending));
    }

    // 用户可能已返回详情页。先同步结果，再判断是否仍能操作收藏夹页面。
    void completeChange(String failure) {
        int position = pendingPosition;
        if (position == RecyclerView.NO_POSITION) return;
        pendingPosition = RecyclerView.NO_POSITION;
        Activity activity = (Activity) context;
        if (!sameAccount()) {
            if (!activity.isFinishing() && !activity.isDestroyed()) activity.finish();
            return;
        }
        if (failure != null) {
            chooseState.set(position, !chooseState.get(position));
            MsgUtil.showMsg(failure);
        } else {
            changed = true;
        }
        publish(false);
        if (activity.isFinishing() || activity.isDestroyed()) {
            if (failure == null) showChangeNotice();
            return;
        }
        notifyItemChanged(position);
        if (failure == null && chooseState.get(position) && SharedPreferencesUtil.getBoolean("fav_single", false)) {
            activity.finish();
        }
    }

    @Override
    public int getItemCount() {
        return folderList != null ? folderList.size() : 0;
    }

    public static class FolderHolder extends RecyclerView.ViewHolder {
        final TextView folder_name;

        public FolderHolder(@NonNull View itemView) {
            super(itemView);
            folder_name = itemView.findViewById(R.id.text);
        }
    }

    private void setCardView(MaterialCardView cardView, boolean bool) {
        if (bool) {
            //已收藏描边走主题强调色（原 R.color.pink 旧粉族 #FBFB8787，自定义主题下不跟随）
            cardView.setStrokeColor(ThemeManager.getPrimary());
            cardView.setStrokeWidth(ToolsUtil.dp2px(1));
        } else {
            cardView.setStrokeColor(context.getResources().getColor(R.color.gray));
            cardView.setStrokeWidth(ToolsUtil.dp2px(0.1f));
        }
        //选中态会改描边色/宽度；UiAlpha 把首次见到的描边缓存在 tag 里，
        //不刷新的话，下一次 onStart/子项 attach 的 apply 可能把强调色描边还原成旧灰色
        UiAlpha.refreshCard(cardView);
    }

    public void showChangeNotice() {
        if (pendingPosition != RecyclerView.NO_POSITION || !changed || !sameAccount() || !SharedPreferencesUtil.getBoolean("fav_notice", true)) return;
        boolean favoured = chooseState.contains(true);
        MsgUtil.showMsg(favoured == initiallyFavoured ? "更改成功" : favoured ? "添加成功" : "删除成功");
        changed = false;
    }
}
