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
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.theme.UiAlpha;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.google.android.material.card.MaterialCardView;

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
    boolean adding;
    public boolean added;
    public boolean changed;

    public FolderChooseAdapter(Context context, ArrayList<String> folderList, ArrayList<Long> mediaIdList,
                               ArrayList<Boolean> chooseState, long aid) {
        this.context = context;
        this.folderList = folderList;
        this.mediaIdList = mediaIdList;
        this.chooseState = chooseState;
        this.aid = aid;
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
            if (adapterPosition == RecyclerView.NO_POSITION || adding) return;
            if (adapterPosition >= chooseState.size() || adapterPosition >= mediaIdList.size()) return;

            adding = true;
            //请求进行中保持强调色：此前 add 分支会把描边改灰，手表网络慢时会被误认为
            //“没点上”，用户再点一次就会走到取消收藏分支，成功后反而变灰。
            setCardView(cardView, true);

            final boolean wasSelected = chooseState.get(adapterPosition);
            final long mediaId = mediaIdList.get(adapterPosition);

            CenterThreadPool.run(() -> {
                try {
                    int result = wasSelected
                            ? FavoriteApi.deleteFavorite(aid, mediaId)
                            : FavoriteApi.addFavorite(aid, mediaId);

                    if (result == 0) {
                        runOnUi(() -> {
                            chooseState.set(adapterPosition, !wasSelected);
                            changed = true;
                            if (!wasSelected) added = true;
                            //只改点击时捕获的 cardView 不够：手表小屏上请求期间这一行可能已被
                            //重绑/回收，回来时刷的是旧 View，可见行仍是灰色。按 position 通知
                            //adapter 重绑，才能让当前可见行拿到强调色描边。
                            notifyItemChanged(adapterPosition);
                            if (!wasSelected && SharedPreferencesUtil.getBoolean("fav_single", false))
                                ((Activity) context).finish();
                        });
                    } else {
                        runOnUi(() -> {
                            MsgUtil.showMsg((wasSelected ? "删除失败！错误码：" : "添加失败！错误码：") + result);
                            //请求失败：state 没变，重绑回点击前的真实状态
                            notifyItemChanged(adapterPosition);
                        });
                    }
                } catch (IOException | JSONException e) {
                    Logu.e("收藏夹操作失败: " + e);
                    runOnUi(() -> {
                        MsgUtil.showMsg("操作失败，请检查网络");
                        notifyItemChanged(adapterPosition);
                    });
                } finally {
                    //异常/提前 return 都不能把 adding 留在 true，否则整页后续点击全部失效
                    runOnUi(() -> adding = false);
                }
            });
        });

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

    /** 请求回来时页面可能已销毁；只在 Activity 还活着时切主线程。 */
    private void runOnUi(Runnable action) {
        if (!(context instanceof Activity)) return;
        Activity activity = (Activity) context;
        if (activity.isFinishing() || activity.isDestroyed()) return;
        activity.runOnUiThread(action);
    }

    public boolean isAllDeleted() {
        for (boolean b : chooseState) {
            if (b)
                return false;
        }
        return true;
    }
}
