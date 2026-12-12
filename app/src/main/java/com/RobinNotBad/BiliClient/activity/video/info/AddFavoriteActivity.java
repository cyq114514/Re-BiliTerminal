package com.RobinNotBad.BiliClient.activity.video.info;

import android.content.Intent;
import android.os.Bundle;

import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.adapter.favorite.FolderChooseAdapter;
import com.RobinNotBad.BiliClient.api.FavoriteApi;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.ArrayList;

//添加收藏
//2023-08-28

public class AddFavoriteActivity extends RefreshListActivity {
    FolderChooseAdapter adapter;
    ArrayList<String> folderList = new ArrayList<>();
    ArrayList<Boolean> stateList = new ArrayList<>();
    //media_id 列表（v3 增删收藏夹只认它，不再是老 fid）
    ArrayList<Long> mediaIdList = new ArrayList<>();
    long aid;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setPageName("添加收藏");

        Intent intent = getIntent();
        aid = intent.getLongExtra("aid", 0);

        long mid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
        if (mid == 0) {
            MsgUtil.showMsg("还没有登录喵~");
            finish();
            return;
        }

        CenterThreadPool.run(() -> {
            try {
                FavoriteApi.getFavoriteState(aid, folderList, mediaIdList, stateList);

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (mid != SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0)) {
                        finish();
                        return;
                    }
                    adapter = new FolderChooseAdapter(this, folderList, mediaIdList, stateList, aid);
                    setAdapter(adapter);
                    setRefreshing(false);
                });
            } catch (Exception e) {
                loadFail(e);
            }
        });
    }

    @Override
    public void finish() {
        if (adapter != null) adapter.showChangeNotice();
        super.finish();
    }
}
