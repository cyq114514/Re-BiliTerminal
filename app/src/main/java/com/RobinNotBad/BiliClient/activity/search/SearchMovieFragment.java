package com.RobinNotBad.BiliClient.activity.search;

import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.video.MovieSearchPolicy;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardAdapter;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardHolder;
import com.RobinNotBad.BiliClient.api.SearchApi;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.ui.widget.ReChip;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.google.gson.JsonElement;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

/** B 站电影结果；不混入 media_ft 返回的其他 PGC 类别。 */
public final class SearchMovieFragment extends SearchFragment {
    private final ArrayList<VideoCard> cards = new ArrayList<>();
    private VideoCardAdapter adapter;
    private int nextPage = 1;
    private boolean loading;
    private boolean showMore;

    @Override
    public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        cards.clear();
        loading = false;
        showMore = false;
        adapter = new MovieAdapter();
        setAdapter(adapter);
        setOnRefreshListener(() -> {
            loadGeneration++;
            nextPage = 1;
            loading = false;
            bottom = false;
            showMore = false;
            cards.clear();
            adapter.setHighlightKeyword(keyword);
            adapter.notifyDataSetChanged();
            loadMore();
        });
    }

    private void loadMore() {
        if (loading || bottom || keyword == null || keyword.trim().isEmpty()) return;
        int generation = loadGeneration;
        int firstPage = nextPage;
        String query = keyword;
        loading = true;
        showEmptyView(false);
        setRefreshing(true);
        CenterThreadPool.run(() -> {
            ArrayList<VideoCard> batch = new ArrayList<>();
            int followingPage = firstPage;
            boolean end = false;
            boolean failed = false;
            try {
                // 不把混排里没有电影的一页当作最后一页；一次最多查三页。
                for (int attempt = 0; attempt < 3 && batch.isEmpty(); attempt++) {
                    if (generation != loadGeneration) return;
                    JsonElement raw = SearchApi.searchType(query, followingPage, "media_ft");
                    if (raw == null || !raw.isJsonArray()) {
                        failed = true;
                        break;
                    }
                    JSONArray rows = new JSONArray(raw.toString());
                    if (rows.length() == 0) {
                        end = true;
                        break;
                    }
                    SearchApi.getBangumiFromSearchResult(onlyMovies(rows), batch);
                    followingPage++;
                }
            } catch (Exception ignored) {
                failed = true;
            }
            int resumePage = followingPage;
            boolean finished = end;
            boolean retry = failed;
            CenterThreadPool.runOnUiThread(() -> {
                if (generation != loadGeneration || getView() == null) return;
                loading = false;
                nextPage = resumePage;
                bottom = finished;
                cards.addAll(batch);
                // 短列表也能翻页，网络失败时保留已有电影和原分页。
                showMore = !bottom && !cards.isEmpty();
                adapter.notifyDataSetChanged();
                setRefreshing(false);
                if (cards.isEmpty()) {
                    if (finished) showEmptyView(getString(R.string.movie_directory_empty));
                    else {
                        showEmptyView(retry ? getString(R.string.movie_search_retry)
                                : getString(R.string.movie_directory_continue_hint));
                        emptyView.setOnClickListener(v -> loadMore());
                    }
                }
            });
        });
    }

    static JSONArray onlyMovies(JSONArray rows) {
        JSONArray movies = new JSONArray();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || row.isNull("title") || row.optString("title", "").isEmpty()) continue;
            Integer type = row.has("season_type") ? row.optInt("season_type", -1) : null;
            if (MovieSearchPolicy.isMovie(type, row.optString("season_type_name", ""))) movies.put(row);
        }
        return movies;
    }

    private final class MovieAdapter extends VideoCardAdapter {
        private static final int MORE = 2;

        MovieAdapter() {
            super(SearchMovieFragment.this.requireContext(), SearchMovieFragment.this.cards);
        }

        @Override
        public int getItemCount() {
            return super.getItemCount() + (showMore ? 1 : 0);
        }

        @Override
        public int getItemViewType(int position) {
            return position == cards.size() ? MORE : super.getItemViewType(position);
        }

        @NonNull
        @Override
        public VideoCardHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType != MORE) return super.onCreateViewHolder(parent, viewType);
            FrameLayout row = new FrameLayout(parent.getContext());
            row.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            row.setPadding(0, ToolsUtil.dp2px(4f), 0, ToolsUtil.dp2px(14f));
            ReChip chip = new ReChip(parent.getContext());
            chip.setText(R.string.movie_directory_more);
            chip.setMinHeight(ToolsUtil.dp2px(32f));
            chip.setToggleOnClick(false);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER_HORIZONTAL);
            row.addView(chip, params);
            chip.setOnClickListener(v -> loadMore());
            return new VideoCardHolder(row);
        }

        @Override
        public void onBindViewHolder(@NonNull VideoCardHolder holder, int position) {
            if (position < cards.size()) super.onBindViewHolder(holder, position);
        }
    }
}
