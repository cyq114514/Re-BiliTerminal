package com.RobinNotBad.BiliClient.activity.search;

import android.os.Bundle;
import android.util.Log;
import android.view.View;

import androidx.annotation.NonNull;

import com.RobinNotBad.BiliClient.adapter.video.VideoCardAdapter;
import com.RobinNotBad.BiliClient.api.SearchApi;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;

import org.json.JSONArray;

import java.util.ArrayList;

public class SearchVideoFragment extends SearchFragment {
    private ArrayList<VideoCard> videoCardList = new ArrayList<>();
    private VideoCardAdapter videoCardAdapter;
    private final SearchVideoIds videoIds = new SearchVideoIds();

    public SearchVideoFragment() {
    }

    public static SearchVideoFragment newInstance() {
        return new SearchVideoFragment();
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        videoIds.clear();
        videoCardList = new ArrayList<>();
        videoCardAdapter = new VideoCardAdapter(requireContext(), videoCardList);
        videoCardAdapter.setHighlightKeyword(keyword);
        setAdapter(videoCardAdapter);

        setOnRefreshListener(this::refreshInternal);
        setOnLoadMoreListener(this::continueLoading);
    }

    /**视频分类的排序档位。综合排序走聚合接口 all/v2，其余档位走分类接口 search/type（见 continueLoading）。 */
    @Override
    public String[][] sortOptions() {
        return new String[][]{
                {"综合排序", "totalrank"},
                {"最多播放", "click"},
                {"最新发布", "pubdate"},
                {"最多收藏", "stow"}
        };
    }

    private void continueLoading(int page) {
        final int myGeneration = loadGeneration;
        //请求前抓排序快照：排序/关键词中途变化都会自增 loadGeneration，
        //迟到响应凭代际整体作废，不会把旧排序的結果 addAll 进新列表
        final String orderAtRequest = sortOrder;
        CenterThreadPool.run(() -> {
            Log.e("debug", "加载下一页");
            try {
                ArrayList<VideoCard> list = new ArrayList<>();
                if (orderAtRequest.equals("totalrank")) {
                    //综合排序走聚合搜索 all/v2：它会把番剧结果混进第一页，且该接口不支持 order
                    JSONArray result = SearchApi.search(keyword, page);
                    if (myGeneration != loadGeneration) return;
                    if (result != null) {
                        if (page == 1) showEmptyView(false);
                        SearchApi.getVideosFromSearchResult(result, list, page == 1);
                        appendPage(myGeneration, list);
                    } else {
                    //null 响应=接口异常/无结果体：页1给出可重试文案，不再伪装成「啥都木有~」（X-10）
                    setBottom(true);
                    if (page == 1) showRetryView("搜索失败，点我重试");
                }
                } else {
                    com.google.gson.JsonElement result = SearchApi.searchType(keyword, page, "video", orderAtRequest);
                    if (myGeneration != loadGeneration) return;
                    if (result != null) {
                        if (page == 1) showEmptyView(false);
                        SearchApi.getVideosFromTypeResult(result, list);
                        appendPage(myGeneration, list);
                    } else {
                    //null 响应=接口异常/无结果体：页1给出可重试文案，不再伪装成「啥都木有~」（X-10）
                    setBottom(true);
                    if (page == 1) showRetryView("搜索失败，点我重试");
                }
                }
                setRefreshing(false);
            } catch (Exception e) {
                e.printStackTrace();
                if (myGeneration == loadGeneration) loadFail(e);
                if (myGeneration == loadGeneration && page == 1) showRetryView("搜索失败，点我重试");
            }
        });
    }

    /**页面追加与到底判断（从 continueLoading 抽出，两条接口分支共用）。 */
    private void appendPage(int myGeneration, ArrayList<VideoCard> list) {
        Log.d("debug-size", String.valueOf(list.size()));
        CenterThreadPool.runOnUiThread(() -> {
            if (myGeneration != loadGeneration || !isAdded() || getView() == null) return;
            int lastSize = videoCardList.size();
            for (VideoCard card : list) {
                if (videoIds.accept(card.type, card.bvid)) videoCardList.add(card);
            }
            int inserted = videoCardList.size() - lastSize;
            if (inserted == 0) setBottom(true);
            else videoCardAdapter.notifyItemRangeInserted(lastSize, inserted);
        });
    }

    public void refreshInternal() {
        CenterThreadPool.runOnUiThread(() -> {
            loadGeneration++;   //清空前先作废在途的旧页请求
            page = 1;
            if (this.videoCardAdapter == null)
                this.videoCardAdapter = new VideoCardAdapter(this.requireContext(), this.videoCardList);
            this.videoCardAdapter.setHighlightKeyword(keyword);
            int size_old = this.videoCardList.size();
            this.videoCardList.clear();
            videoIds.clear();
            if (size_old != 0) this.videoCardAdapter.notifyItemRangeRemoved(0, size_old);
            CenterThreadPool.run(() -> continueLoading(page));
        });
    }
}
