package com.RobinNotBad.BiliClient.activity.search;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.util.Log;
import android.view.View;

import androidx.annotation.NonNull;

import com.RobinNotBad.BiliClient.adapter.user.UserListAdapter;
import com.RobinNotBad.BiliClient.api.SearchApi;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

public class SearchUserFragment extends SearchFragment {

    private List<UserInfo> userInfoList = new ArrayList<>();
    private UserListAdapter userInfoAdapter;

    public SearchUserFragment() {
    }

    public static SearchUserFragment newInstance() {
        return new SearchUserFragment();
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }


    @SuppressLint("SetTextI18n")
    @Override
    public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        userInfoList = new ArrayList<>();
        userInfoAdapter = new UserListAdapter(requireContext(), userInfoList);
        setAdapter(userInfoAdapter);

        setOnRefreshListener(this::refreshInternal);
        setOnLoadMoreListener(this::continueLoading);
    }

    private void continueLoading(int page) {
        final int myGeneration = loadGeneration;
        CenterThreadPool.run(() -> {
            Log.e("debug", "加载下一页");
            try {
                com.google.gson.JsonElement result = SearchApi.searchType(keyword, page, "bili_user");
                //代际守卫：过期请求整体丢弃（同 SearchVideoFragment）
                if (myGeneration != loadGeneration) return;
                if (result != null) {
                    if (page == 1) showEmptyView(false);
                    if (result.isJsonArray()) {
                        List<UserInfo> list = new ArrayList<>();
                        SearchApi.getUsersFromSearchResult(new org.json.JSONArray(result.getAsJsonArray().toString()), list);
                        if (list.size() == 0) {
                            setBottom(true);
                            //空结果是正常状态，不要复用网络失败文案
                            if (page == 1) showEmptyView("没有找到相关用户~");
                        }
                        CenterThreadPool.runOnUiThread(() -> {
                        if (myGeneration != loadGeneration) return;
                        int lastSize = userInfoList.size();
                        userInfoList.addAll(list);
                        userInfoAdapter.notifyItemRangeInserted(lastSize, userInfoList.size() - lastSize);
                        });
                    } else {
                    //null 响应=接口异常/无结果体：页1给出可重试文案，翻页失败由底部状态条给出重试
                    if (page == 1) {
                        setBottom(true);
                        showRetryView("搜索失败，点我重试");
                    } else {
                        markLoadFailed(page);
                    }
                }
                } else {
                    //null 响应=接口异常/无结果体：页1给出可重试文案，翻页失败由底部状态条给出重试
                    if (page == 1) {
                        setBottom(true);
                        showRetryView("搜索失败，点我重试");
                    } else {
                        markLoadFailed(page);
                    }
                }
                setRefreshing(false);
            } catch (Exception e) {
                if (myGeneration == loadGeneration) loadFail(e);
                if (myGeneration == loadGeneration && page == 1) showRetryView("搜索失败，点我重试");
            }
        });
    }

    public void refreshInternal() {
        CenterThreadPool.runOnUiThread(() -> {
            loadGeneration++;   //清空前先作废在途的旧页请求
            page = 1;
            if (this.userInfoAdapter == null)
                this.userInfoAdapter = new UserListAdapter(this.requireContext(), this.userInfoList);
            int size_old = this.userInfoList.size();
            this.userInfoList.clear();
            if (size_old != 0) this.userInfoAdapter.notifyItemRangeRemoved(0, size_old);
            CenterThreadPool.run(() -> continueLoading(page));
        });
    }


}
