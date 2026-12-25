package com.RobinNotBad.BiliClient.activity.music;

import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.adapter.MusicSearchAdapter;
import com.RobinNotBad.BiliClient.api.KuwoApi;
import com.RobinNotBad.BiliClient.ui.widget.RotaryRecyclerView;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MusicSearchHistory;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 音乐搜索页（音乐首页第一行「搜索」进入）：
 * 未输入时显示「搜索历史（点击直接搜、长按删单条、可清空）+ 酷我热搜」，输入时显示搜索建议；
 * 提交关键词后进入 {@link KuwoListActivity} 的搜索结果页（单曲/歌手/专辑/歌单）。
 *
 * <p>搜索历史独立于视频搜索历史持久化保存（最多 30 条）。网络请求全部走 {@link CenterThreadPool}，
 * 回调回主线程前检查页面存活与请求代次，避免快速输入时旧建议覆盖新结果。
 */
public class MusicSearchActivity extends BaseActivity {

    /** 输入停顿多久后才请求搜索建议 */
    private static final long SUGGEST_DELAY_MS = 300L;
    /** 输入停止多久后自动发起搜索（无需再手动点按钮/放大镜） */
    private static final long AUTO_SEARCH_DELAY_MS = 900L;

    private EditText keywordInput;
    private RotaryRecyclerView recyclerView;
    private TextView sectionTitle;
    private TextView emptyTip;

    private final List<String> hotKeywords = new ArrayList<>();
    private List<String> history = new ArrayList<>();
    private final List<MusicSearchAdapter.Row> rows = new ArrayList<>();
    private MusicSearchAdapter adapter;

    private boolean showingSuggestions = false;
    private int suggestGeneration = 0;
    private boolean destroyed = false;
    private boolean resumed = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoSearchRunnable = new Runnable() {
        @Override
        public void run() {
            if (!resumed || destroyed || isFinishing() || isDestroyed()) return;
            String keyword = currentKeyword();
            if (keyword.isEmpty()) return;
            submitSearch(keyword);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_music_search);
        setTopbarExit();

        keywordInput = findViewById(R.id.keywordInput);
        recyclerView = findViewById(R.id.recyclerView);
        sectionTitle = findViewById(R.id.sectionTitle);
        emptyTip = findViewById(R.id.emptyTip);

        adapter = new MusicSearchAdapter(rows, new MusicSearchAdapter.OnActionListener() {
            @Override
            public void onKeywordClick(MusicSearchAdapter.Row row) {
                if (row == null || row.header) return;
                keywordInput.setText(row.text);
                keywordInput.setSelection(row.text.length());
                submitSearch(row.text);
            }

            @Override
            public boolean onKeywordLongClick(MusicSearchAdapter.Row row) {
                if (row == null || !row.history) return false;
                history = MusicSearchHistory.remove(MusicSearchActivity.this, row.text);
                showIdleList();
                return true;
            }

            @Override
            public void onHeaderActionClick(MusicSearchAdapter.Row row) {
                if (row != null && "clear_history".equals(row.actionId)) confirmClearHistory();
            }
        });
        recyclerView.setLayoutManager(new CustomLinearManager(this));
        recyclerView.setAdapter(adapter);

        keywordInput.setOnEditorActionListener((v, actionId, event) -> {
            // 部分手表输入法只发 ACTION_DOWN 的 ENTER 或不发 actionId，这里都接住立即搜索
            boolean enterDown = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE
                    || actionId == EditorInfo.IME_ACTION_GO || enterDown) {
                submitSearch(keywordInput.getText() == null ? "" : keywordInput.getText().toString());
                return true;
            }
            return false;
        });
        // 点搜索框右侧放大镜图标也可直接搜索（手表输入法没有搜索键时用得上）
        keywordInput.setOnTouchListener((v, event) -> {
            if (event.getAction() != MotionEvent.ACTION_UP) return false;
            Drawable end = keywordInput.getCompoundDrawables()[2];
            if (end == null) return false;
            int iconWidth = Math.max(end.getBounds().width(), dpToPx(28));
            float rawX = event.getRawX();
            float leftEdge = keywordInput.getRight() - keywordInput.getPaddingEnd() - iconWidth;
            float rightEdge = keywordInput.getRight() - keywordInput.getPaddingEnd() + dpToPx(8);
            if (rawX >= leftEdge && rawX <= rightEdge) {
                submitSearch(currentKeyword());
                return true;
            }
            return false;
        });
        keywordInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                onKeywordChanged();
            }
        });

        history = MusicSearchHistory.load(this);
        showIdleList();
        loadHotKeywords();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        // 从搜索结果页返回时刷新一次历史（刚搜过的词已在最前）；不在这里重排自动搜索，避免返回即又跳走
        history = MusicSearchHistory.load(this);
        if (!showingSuggestions && currentKeyword().isEmpty()) showIdleList();
    }

    @Override
    protected void onPause() {
        resumed = false;
        handler.removeCallbacks(autoSearchRunnable);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ==================== 热搜 / 历史 / 搜索建议 ====================

    private void loadHotKeywords() {
        CenterThreadPool.run(() -> {
            List<String> result;
            try {
                result = KuwoApi.fetchHotKeywords();
            } catch (Exception e) {
                result = Collections.emptyList();
            }
            final List<String> hot = result;
            runOnUiThread(() -> {
                if (destroyed || isFinishing() || isDestroyed()) return;
                hotKeywords.clear();
                hotKeywords.addAll(hot);
                if (!showingSuggestions && currentKeyword().isEmpty()) showIdleList();
            });
        });
    }

    private void onKeywordChanged() {
        handler.removeCallbacksAndMessages(null);
        final int generation = ++suggestGeneration;
        final String keyword = currentKeyword();
        if (keyword.isEmpty()) {
            showIdleList();
            return;
        }
        handler.postDelayed(() -> fetchSuggestions(keyword, generation), SUGGEST_DELAY_MS);
        // 停止输入约 0.9 秒后自动搜索；继续打字会不断重置计时，不会打断输入过程
        handler.postDelayed(autoSearchRunnable, AUTO_SEARCH_DELAY_MS);
    }

    /** 空输入：同一列表里先展示历史分组（如有），再展示酷我热搜分组。 */
    private void showIdleList() {
        showingSuggestions = false;
        sectionTitle.setVisibility(View.GONE);
        rows.clear();
        if (!history.isEmpty()) {
            rows.add(MusicSearchAdapter.Row.header("搜索历史", "清空", "clear_history"));
            for (String item : history) rows.add(MusicSearchAdapter.Row.history(item));
        }
        if (!hotKeywords.isEmpty()) {
            rows.add(MusicSearchAdapter.Row.header("酷我热搜", null, null));
            for (int i = 0; i < hotKeywords.size(); i++) {
                rows.add(MusicSearchAdapter.Row.hot(hotKeywords.get(i), i + 1));
            }
        }
        adapter.notifyDataSetChanged();
        if (rows.isEmpty()) {
            emptyTip.setText("暂无搜索历史与热搜，直接输入关键词搜索吧");
            emptyTip.setVisibility(View.VISIBLE);
        } else {
            emptyTip.setVisibility(View.GONE);
        }
    }

    private void fetchSuggestions(final String keyword, final int generation) {
        CenterThreadPool.run(() -> {
            List<String> result;
            try {
                result = KuwoApi.fetchSuggestions(keyword);
            } catch (Exception e) {
                result = Collections.emptyList();
            }
            final List<String> suggestions = result;
            runOnUiThread(() -> {
                if (destroyed || isFinishing() || isDestroyed()) return;
                if (generation != suggestGeneration) return;
                if (!keyword.equals(currentKeyword())) return;
                applySuggestions(suggestions);
            });
        });
    }

    private void applySuggestions(List<String> suggestions) {
        showingSuggestions = true;
        sectionTitle.setText("搜索建议");
        sectionTitle.setVisibility(View.VISIBLE);
        rows.clear();
        if (suggestions != null) {
            for (String item : suggestions) rows.add(MusicSearchAdapter.Row.suggest(item));
        }
        adapter.notifyDataSetChanged();
        if (rows.isEmpty()) {
            emptyTip.setText("没有找到相关建议，按回车直接搜索");
            emptyTip.setVisibility(View.VISIBLE);
        } else {
            emptyTip.setVisibility(View.GONE);
        }
    }

    private void confirmClearHistory() {
        if (history.isEmpty()) return;
        new AdaptiveDialog.Builder(this)
                .setTitle("清空搜索历史")
                .setMessage("确定清空全部音乐搜索历史？此操作不影响视频搜索历史。")
                .setPositiveButton("清空", (dialog, which) -> {
                    dialog.dismiss();
                    MusicSearchHistory.clear(this);
                    history = new ArrayList<>();
                    showIdleList();
                    MsgUtil.showMsg("已清空搜索历史");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private String currentKeyword() {
        if (keywordInput == null || keywordInput.getText() == null) return "";
        return keywordInput.getText().toString().trim();
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    // ==================== 搜索 ====================

    private void submitSearch(String raw) {
        final String keyword = raw == null ? "" : raw.trim();
        // 任何手动/自动触发都先取消待执行的自动搜索，杜绝重复跳转两次
        handler.removeCallbacks(autoSearchRunnable);
        if (keyword.isEmpty()) {
            MsgUtil.showMsg("请输入搜索关键词");
            return;
        }
        // 历史在跳转搜索结果页之前就落盘（apply 异步写盘 + 内存立即生效）
        history = MusicSearchHistory.record(this, keyword);
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(keywordInput.getWindowToken(), 0);
        } catch (Exception ignored) {
        }
        KuwoListActivity.startSearch(this, keyword);
    }
}
