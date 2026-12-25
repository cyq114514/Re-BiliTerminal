package com.RobinNotBad.BiliClient.activity.search;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager.widget.ViewPager;

import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.activity.settings.SearchSortActivity;
import com.RobinNotBad.BiliClient.adapter.SearchHistoryAdapter;
import com.RobinNotBad.BiliClient.adapter.SearchSuggestionsAdapter;
import com.RobinNotBad.BiliClient.adapter.viewpager.ViewPagerFragmentAdapter;
import com.RobinNotBad.BiliClient.api.SearchApi;
import com.RobinNotBad.BiliClient.helper.TutorialHelper;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.SearchHistoryStore;
import com.RobinNotBad.BiliClient.util.LinkUrlUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.ResumePageUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;


import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class SearchActivity extends InstanceActivity {
    /** 搜索头部独立控制列表偏移，不能再叠加全局上下内缩。 */
    @Override protected boolean applyScreenCenterInsets() { return false; }

    private String lastKeyword = "≠~`";
    private RecyclerView historyRecyclerview;
    private RecyclerView suggestionsRecyclerview;
    private TextView clearHistory;
    SearchHistoryAdapter searchHistoryAdapter;
    SearchSuggestionsAdapter searchSuggestionsAdapter;
    ViewPager viewPager;
    EditText keywordInput;
    private ConstraintLayout searchBar;
    private final ThemeManager.OnThemeChangedListener searchColors = this::applySearchColors;

    private void applySearchColors() {
        if (searchBar == null || !SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true)) return;
        android.graphics.drawable.GradientDrawable pill = new android.graphics.drawable.GradientDrawable();
        float density = getResources().getDisplayMetrics().density;
        int surface = androidx.core.graphics.ColorUtils.blendARGB(ThemeManager.getSurface(), ThemeManager.getSecondary(), 0.16f);
        pill.setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(surface, 0xc0));
        pill.setCornerRadius(1000 * density);
        pill.setStroke(Math.max(1, Math.round(density * 0.5f)), ThemeManager.getPrimaryBorder());
        searchBar.setBackground(pill);
    }
    /** 搜索框 + 类别页签的头部容器：收起/展开动画整体作用在它身上，页签才不会单独留在顶上 */
    private View searchHeader;
    /** 头部收起后会被量成 0 高，展开动画要用收起前的高度，这里缓存一份 */
    private int searchHeaderHeight = 0;
    private boolean searchBarVisible = true;
    /**
     * 当前 RecyclerView 滚动状态。只有 DRAGGING（手指拖动）参与头部方向累计：
     * fling（SETTLING）阶段也会持续回调 onScrolled(dy)，快速甩到边界时 dy 反号，
     * 会把刚收起的头部又弹回来——这是"快速滑动时顶部栏突然显现"的直接来源。
     */
    private int recyclerScrollState = RecyclerView.SCROLL_STATE_IDLE;
    /** 头部让位高度的布局监听只注册一次（buildSearchTabs 每次搜索都会重建内层胶囊） */
    private boolean headerPaddingBound = false;
    private boolean refreshing = false;
    private final SearchHeaderMotion headerMotion = new SearchHeaderMotion();
    /** 头部收起/展开动画进行中：头部 onLayoutChange 每帧都会把 syncHeaderPadding 调起来，不能跟动画抢 padding */
    private boolean headerAnimating = false;
    private ValueAnimator headerAnimator;
    /** 翻页收起的延迟请求是否在途：onPageScrolled 每帧都会来，一次翻页只投递一次 */
    private boolean pageCollapsePosted = false;
    /** 头部显隐动作代际：任何主动的收起/展开（含用户下拉唤头、搜索恢复头部）都会让在途的翻页收起失效，
     *  延迟一帧的收起不得抢用户在同一次翻页里做出的新意图 */
    private int headerIntentGeneration = 0;
    Handler handler;
    ArrayList<String> searchHistory;
    ArrayList<String> searchSuggestions;
    //热搜词：每次进页拉一次，输入框为空时展示（此时历史卡片让位隐藏）
    final ArrayList<String> hotSearchList = new ArrayList<>();
    private Runnable suggestionRunnable;
    private boolean suggestionsEnabled;
    //搜索建议请求代际：每次输入自增，响应到达时若代际已过期则丢弃（防慢响应覆盖新响应的乱序竞态）
    private int suggestionGeneration;
    private String defaultSearchContent;
    private boolean defaultSearchContentEnabled;
    //热搜开关：默认关闭。用户反馈「点搜索框热搜卡把搜索历史盖住、找不到自己的历史」，
    //所以默认把位置让给历史记录；想要热搜的去 设置→偏好设置→功能 打开。
    //关闭时连接口都不请求（省一次网络），空输入时永远显示历史卡。
    private boolean hotSearchEnabled;

    //搜索结果只存在于内存（Fragment 的列表 + Adapter），页面被系统回收重建时必然丢失；
    //关键词本身有两条持久化路径：EditText 的 freezesText（savedInstanceState）与搜索历史（SP）。
    //这里再单独记一个"最后一次真正执行过的搜索词"，供冷启动恢复链重建本页时重放搜索。
    private static final String PREF_LAST_KEYWORD = "search_last_keyword";
    private static final String STATE_KEYWORD = "state_search_keyword";
    private static final String STATE_PAGE = "state_search_page";
    /** 头部收起/展开的方向累计阈值：约半行卡片高度的滚动意图才翻转。48dp 是复测后的第二轮取值——
     * 24dp 时慢拖的犹豫回拉 1~2 秒就能累计出反向翻转，仍旧"闪"（2026-11-14 用户复测反馈） */
    private static final float HEADER_TOGGLE_ACCUM_DP = 48f;

    boolean tutorial_show;
    String classname;
    ViewPagerFragmentAdapter vpfAdapter;
    //类别页签（适配审计 P2-11）：结果分类胶囊条，随 ViewPager 翻页同步选中态
    View searchTabsScroll;
    final java.util.List<com.RobinNotBad.BiliClient.ui.widget.ReChip> tabChips = new ArrayList<>();
    //构建 fragmentList 时所用的排序配置串；onResume 发现配置变了（用户在「搜索类别排序」页
    //拖完回来）就整页重建，见 onResume 注释
    private String appliedCategoryOrder = "";
    //结果排序入口：仅当前分类支持排序（视频/专栏）时显示，文案带当前档位
    private ImageButton sortButton;

    String[] specialList = {"心理疾病", "自杀", "自尽", "自残", "抑郁", "双相", "安眠药"};

    @SuppressLint({"MissingInflatedId", "NotifyDataSetChanged", "InflateParams"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        classname = getClass().getSimpleName();
        tutorial_show = SharedPreferencesUtil.getBoolean("tutorial_pager_" + classname, true);

        asyncInflate(R.layout.activity_search, (layoutView, resId) -> {
            Log.e("debug", "进入搜索页");

            TutorialHelper.showTutorialList(this, R.array.tutorial_search, 4);

            handler = new Handler();

            suggestionsEnabled = SharedPreferencesUtil.getBoolean("search_suggestions_enable", true);
            defaultSearchContentEnabled = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.SEARCH_DEFAULT_CONTENT_ENABLE, false);
            
            if (defaultSearchContentEnabled) {
                CenterThreadPool.run(() -> {
                    try {
                        defaultSearchContent = SearchApi.getDefaultSearchContent();
                        if (defaultSearchContent != null && !defaultSearchContent.isEmpty()) {
                            runOnUiThread(() -> {
                                if (isDestroyed() || isFinishing()) return;
                                keywordInput.setHint(defaultSearchContent);
                            });
                        }
                    } catch (Exception e) {
                        Log.e("SearchActivity", "获取默认搜索内容失败", e);
                    }
                });
            }

            viewPager = findViewById(R.id.viewPager);

            View searchBtn = findViewById(R.id.search);
            keywordInput = findViewById(R.id.keywordInput);
            searchBar = findViewById(R.id.searchbar);
            ThemeManager.addListener(searchColors);
            applySearchColors();
            searchHeader = findViewById(R.id.search_header);
            View.OnLayoutChangeListener fitRoundRow = (v, l, t, r, b, ol, ot, or, ob) ->
                    fitRoundSearchRow();
            searchHeader.addOnLayoutChangeListener(fitRoundRow);
            searchBar.addOnLayoutChangeListener(fitRoundRow);
            sortButton = findViewById(R.id.sortButton);
            sortButton.setOnClickListener(view -> showSortDialog());
            historyRecyclerview = findViewById(R.id.history_recyclerview);
            suggestionsRecyclerview = findViewById(R.id.suggestions_recyclerview);
            clearHistory = findViewById(R.id.clear_history);
            clearHistory.setOnClickListener(v -> confirmClearSearchHistory());

            keywordInput.setOnFocusChangeListener((view, b) -> {
                if (b) {
                    // 获得焦点时，根据输入内容决定显示历史/热搜还是建议。
                    // 关键词非空时绝不能回退到"历史记录卡"：历史卡/建议卡在布局里与 ViewPager 同位叠放
                    // （activity_search.xml:21-52），背景 #cd000000 完全不透明，一旦显示就会把搜索结果
                    // 整个盖住——这正是"搜完点一下输入框、或切后台回来就看不到结果、只看到搜索记录"的根因。
                    String keyword = keywordInput.getText().toString();
                    if (keyword.isEmpty()) {
                        showKeywordPanel();
                    } else if (!searchSuggestions.isEmpty()) {
                        setHistoryPanelVisible(false);
                        suggestionsRecyclerview.setVisibility(View.VISIBLE);
                    } else {
                        // 关键词非空但没有建议：两张卡片都不许盖在结果上，等用户继续输入再出建议
                        setHistoryPanelVisible(false);
                        suggestionsRecyclerview.setVisibility(View.GONE);
                    }
                } else {
                    // 失去焦点时隐藏所有列表
                    setHistoryPanelVisible(false);
                    suggestionsRecyclerview.setVisibility(View.GONE);
                }
            });
            setHistoryPanelVisible(true);
            suggestionsRecyclerview.setVisibility(View.GONE);
            List<Fragment> fragmentList = new ArrayList<>();
            //顺序来自「搜索类别排序」设置（视频钉死首位，解析口径见 SearchSortActivity.loadOrderedKeys）
            java.util.List<String> tabKeys = new ArrayList<>();
            for (String key : SearchSortActivity.loadOrderedKeys()) {
                Fragment fragment = createSearchFragment(key);
                if (fragment != null) {
                    fragmentList.add(fragment);
                    tabKeys.add(key);
                }
            }
            appliedCategoryOrder = SearchSortActivity.getSortConf();
            vpfAdapter = new ViewPagerFragmentAdapter(getSupportFragmentManager(), fragmentList);
            viewPager.setOffscreenPageLimit(Math.max(1, fragmentList.size() - 1));
            viewPager.setAdapter(vpfAdapter);
            //fragment 实例化完成后才能读到排序能力，post 一次把按钮状态刷出来
            viewPager.post(this::updateSortButton);
            buildSearchTabs(tabKeys);

            viewPager.addOnPageChangeListener(new ViewPager.OnPageChangeListener() {
                @Override
                public void onPageScrolled(int position, float positionOffset, int positionOffsetPixels) {
                    if (position != 0) {
                        //翻页要让路：意图明确，强制收起，不经累计器。但不能在这里直接收：
                        //onPageScrolled 由 ViewPager.computeScroll() 在**绘制阶段**派发，此时 setPadding
                        //只置属性、layout 要等下一帧，而 setTranslationY 已写进本帧的 RenderNode——
                        //本帧内容仍按旧 padding 排版、又叠上新 translation，整页多下跳一个头部高度再弹回
                        //（2026-11-28 复现日志：translation 落地 14ms 后 padding 的 layout 才落地）。
                        //投到下一帧 ANIMATION 阶段（同帧 traversal 之前）执行，两者才能同帧生效。
                        requestHeaderCollapseForPageChange();
                        if (tutorial_show) {
                            tutorial_show = false;
                            findViewById(R.id.text_tutorial_pager).setVisibility(View.GONE);
                            SharedPreferencesUtil.putBoolean("tutorial_pager_" + classname, false);
                        }
                    }
                }

                @Override
                public void onPageSelected(int position) {
                    SearchFragment fragment = (SearchFragment) vpfAdapter.getFragment(position);
                    if (fragment != null) {
                        fragment.refresh();
                    }
                    updateSortButton();
                    selectTab(position);
                }

                @Override
                public void onPageScrollStateChanged(int state) {
                }
            });

            searchBtn.setOnClickListener(view -> {
                //输入法组词未上屏时 getText() 只有拼音，先清掉组合串再取，
                //否则会拿拼音当关键词搜出"完全无关"的结果
                keywordInput.clearComposingText();
                searchKeyword(keywordInput.getText().toString());
            });
            searchBtn.setOnLongClickListener(this::jumpToTargetId);
            //搜索执行后焦点会被结果列表抢占（requestFragmentFocus），部分ROM（一加13/ColorOS16实测）
            //上第一次点击输入框只恢复焦点、不拉起输入法，这里在点击时主动补一次
            keywordInput.setOnClickListener(v -> v.post(() -> {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT);
            }));
            keywordInput.setOnEditorActionListener((textView, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE || event != null
                        && KeyEvent.KEYCODE_ENTER == event.getKeyCode() && KeyEvent.ACTION_DOWN == event.getAction()) {
                    //同搜索按钮：IME 上屏动作可能发生在组词提交之前
                    keywordInput.clearComposingText();
                    searchKeyword(keywordInput.getText().toString());
                }
                return false;
            });

            searchHistory = SearchHistoryStore.load();
            searchHistoryAdapter = new SearchHistoryAdapter(this, searchHistory);
            searchHistoryAdapter.setOnClickListener(position -> {
                if (position < 0 || position >= searchHistory.size()) return;
                String historyKeyword = searchHistory.get(position);
                keywordInput.setText(historyKeyword);
                //setText 后光标位置由输入法决定，部分 ROM 会落回开头；
                //显式移到末尾，用户接着输入才不会插到关键词最前面
                keywordInput.setSelection(historyKeyword.length());
            });
            searchHistoryAdapter.setOnLongClickListener(position -> {
                if (position < 0 || position >= searchHistory.size()) return;
                MsgUtil.showMsg("删除成功");
                searchHistory.remove(position);
                searchHistoryAdapter.notifyItemRemoved(position);
                SearchHistoryStore.save(searchHistory);
            });
            historyRecyclerview.setLayoutManager(new CustomLinearManager(this));
            historyRecyclerview.setAdapter(searchHistoryAdapter);
            //空历史不上屏：旧版固定 setHistoryPanelVisible(true)，没有记录时也留一张全屏空卡片
            //和「清空」按钮（2026-11-28 手机 AVD 截图），看起来像页面坏了。
            setHistoryPanelVisible(searchHistory != null && !searchHistory.isEmpty());
            if (searchHistory.size() > 4) {
                historyRecyclerview.setFocusable(true);
                historyRecyclerview.setFocusableInTouchMode(true);
                historyRecyclerview.requestFocus();
            }

            // 初始化搜索建议
            searchSuggestions = new ArrayList<>();
            searchSuggestionsAdapter = new SearchSuggestionsAdapter(this, searchSuggestions);
            searchSuggestionsAdapter.setOnClickListener(position -> {
                //同历史列表：建议列表会被 clear + addAll 改成更短的一批，
                //旧 itemView 闭包里的下标可能已经越界（线上 Index:1, Size:1 两例）
                if (position < 0 || position >= searchSuggestions.size()) return;
                String suggestion = searchSuggestions.get(position);
                //先清掉输入法未上屏的组词缓冲，防止其迟后commit再次触发建议请求导致卡片回弹
                keywordInput.clearComposingText();
                keywordInput.setText(suggestion);
                keywordInput.setSelection(suggestion.length());
                searchKeyword(suggestion);
            });
            suggestionsRecyclerview.setLayoutManager(new CustomLinearManager(this));
            suggestionsRecyclerview.setAdapter(searchSuggestionsAdapter);

            //热搜词：进页拉一次；输入框为空时与历史记录一同展示，点击复用建议列表的搜索逻辑
            //（开关关闭就完全不请求，空输入时只显示搜索历史）
            hotSearchEnabled = SharedPreferencesUtil.getBoolean("search_hot_enable", false);
            if (hotSearchEnabled) CenterThreadPool.run(() -> {
                try {
                    ArrayList<String> hot = SearchApi.getHotSearch();
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing() || hot.isEmpty()) return;
                        hotSearchList.clear();
                        hotSearchList.addAll(hot);
                        if (keywordInput.getText().toString().isEmpty() && keywordInput.hasFocus()) {
                            showHotSearch();
                        }
                    });
                } catch (Exception e) {
                    Log.e("SearchActivity", "获取热搜失败", e);
                }
            });

            // 添加输入监听器获取搜索建议
            if (suggestionsEnabled) {
                keywordInput.addTextChangedListener(new TextWatcher() {
                    @Override
                    public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                    }

                    @Override
                    public void onTextChanged(CharSequence s, int start, int before, int count) {
                    }

                    @Override
                    public void afterTextChanged(Editable s) {
                        //搜索执行期间忽略一切文本变化（包括部分ROM输入法收起/确认时的延迟commit，
                        //如一加13/ColorOS16），否则建议卡片会在结果加载完成后回弹
                        if (refreshing) return;
                        String keyword = s.toString();

                        // 移除之前的请求
                        if (suggestionRunnable != null) {
                            handler.removeCallbacks(suggestionRunnable);
                        }

                        if (keyword.isEmpty()) {
                            // 输入为空时显示历史记录与热搜词
                            runOnUiThread(() -> {
                                if (keywordInput.hasFocus()) {
                                    showKeywordPanel();
                                }
                            });
                        } else {
                            suggestionGeneration++;
                            final int gen = suggestionGeneration;
                            suggestionRunnable = () -> CenterThreadPool.run(() -> {
                                try {
                                    ArrayList<String> suggestions = SearchApi.getSearchSuggestions(keyword);
                                    runOnUiThread(() -> {
                                        //不能用"输入框此刻是否持有焦点"作为显示条件：部分ROM输入法
                                        //在组词/候选期间会让输入框短暂失焦（一加13/ColorOS16实测），
                                        //旧实现会因此把结果整包丢弃，表现为搜索建议永远不出现。
                                        //代际校验负责丢弃过期响应（防慢响应覆盖新响应的乱序竞态）
                                        if (gen != suggestionGeneration || refreshing || isFinishing() || isDestroyed())
                                            return;
                                        //输入建议不带段标题（热搜标题只在热词模式下出现）
                                        searchSuggestionsAdapter.setSectionTitle(null);
                                        searchSuggestions.clear();
                                        searchSuggestions.addAll(suggestions);
                                        searchSuggestionsAdapter.notifyDataSetChanged();

                                        if (!suggestions.isEmpty()) {
                                            setHistoryPanelVisible(false);
                                            suggestionsRecyclerview.setVisibility(View.VISIBLE);
                                        } else {
                                            setHistoryPanelVisible(true);
                                            suggestionsRecyclerview.setVisibility(View.GONE);
                                        }
                                    });
                                } catch (Exception e) {
                                    Log.e("SearchActivity", "获取搜索建议失败", e);
                                }
                            });
                            handler.postDelayed(suggestionRunnable, 300);
                        }
                    }
                });
            }

            if (getIntent().getStringExtra("keyword") != null) {
                findViewById(R.id.top).setOnClickListener(view1 -> finish());
                //顶栏行为从"开菜单"改成 finish 时，箭头图标必须同步换成返回箭头——
                //布局默认 arrow_down（回菜单语义），图标与行为不符会误导（X-42）
                View pageName = findViewById(R.id.pageName);
                if (pageName instanceof TextView)
                    ((TextView) pageName).setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.arrow_back, 0, 0, 0);
                keywordInput.setText(getIntent().getStringExtra("keyword"));
                MsgUtil.showMsg("可点击标题栏返回详情页");
            }

            //结果列表不持久化：页面重建（系统回收后返回）或冷启动恢复链重建本页时，
            //关键词和历史记录还在、结果却一定是空的。这里重放一次上次的搜索，
            //避免用户看到"搜索记录在、结果没了，还要再进一次搜索页"。
            restoreLastSearch(savedInstanceState);
        });
    }

    /**
     * 恢复上次的搜索：进程内重建走 savedInstanceState，冷启动恢复链（ResumePageUtil）走 SP。
     * 只在"确实是恢复场景"时重放——普通新开搜索页不应该自动搜上一次的词。
     */
    private void restoreLastSearch(Bundle savedInstanceState) {
        String restoreKeyword = null;
        if (savedInstanceState != null) {
            restoreKeyword = savedInstanceState.getString(STATE_KEYWORD, "");
            int restorePage = savedInstanceState.getInt(STATE_PAGE, 0);
            if (restorePage > 0 && restorePage < vpfAdapter.getCount())
                viewPager.setCurrentItem(restorePage, false);
        } else if (getIntent() != null
                && getIntent().getBooleanExtra(ResumePageUtil.EXTRA_RESUME_RESTORE, false)) {
            restoreKeyword = SharedPreferencesUtil.getString(PREF_LAST_KEYWORD, "");
        }
        if (restoreKeyword == null || restoreKeyword.isEmpty()) return;
        final String keywordToRestore = restoreKeyword;
        keywordInput.setText(keywordToRestore);
        //等 ViewPager 把各 tab 的 Fragment 实例化完再重放，否则 update()/refresh() 会落到空引用上
        viewPager.post(() -> {
            if (isDestroyed() || isFinishing()) return;
            searchKeyword(keywordToRestore);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        //从「搜索类别排序」页回来发现顺序变了：原地重建各 tab（见 rebuildViewPager 注释）
        if (vpfAdapter != null && !SearchSortActivity.getSortConf().equals(appliedCategoryOrder)) {
            rebuildViewPager();
        }
    }

    /**
     * 按当前排序配置重建 ViewPager 的全部 tab。
     *
     * <p>为什么不只 notifyDataSetChanged / 为什么不走 recreate()：ViewPagerFragmentAdapter 继承
     * FragmentPagerAdapter，它按"位置 tag"（android:switcher:{viewId}:{position}）从 FragmentManager
     * 复用 fragment 实例——原地换序或 recreate() 都会把这些旧实例按旧位置挂回来，新顺序静默失效。
     * 所以必须先把旧 fragment 从 FragmentManager 里移除，再用全新实例建适配器。
     * 重建后的 fragment 是空的：输入框里有关键词就重放一次搜索。
     */
    private void rebuildViewPager() {
        androidx.fragment.app.FragmentTransaction transaction = getSupportFragmentManager().beginTransaction();
        for (Fragment fragment : getSupportFragmentManager().getFragments()) {
            transaction.remove(fragment);
        }
        transaction.commitNow();

        List<Fragment> fragmentList = new ArrayList<>();
        java.util.List<String> tabKeys = new ArrayList<>();
        for (String key : SearchSortActivity.loadOrderedKeys()) {
            Fragment fragment = createSearchFragment(key);
            if (fragment != null) {
                fragmentList.add(fragment);
                tabKeys.add(key);
            }
        }
        appliedCategoryOrder = SearchSortActivity.getSortConf();
        vpfAdapter = new ViewPagerFragmentAdapter(getSupportFragmentManager(), fragmentList);
        viewPager.setOffscreenPageLimit(Math.max(1, fragmentList.size() - 1));
        viewPager.setAdapter(vpfAdapter);
        viewPager.post(this::updateSortButton);
        buildSearchTabs(tabKeys);

        String keyword = keywordInput.getText().toString();
        if (!keyword.isEmpty()) searchKeyword(keyword);
    }

    /**类别键 → 搜索页 Fragment。键的合法性由 SearchSortActivity.loadOrderedKeys 保证，未知键返回 null（跳过）。 */
    private Fragment createSearchFragment(String key) {
        switch (key) {
            case "video":
                return SearchVideoFragment.newInstance();
            case "bangumi":
                return SearchBangumiFragment.newInstance();
            case "movie":
                return new SearchMovieFragment();
            case "article":
                return SearchArticleFragment.newInstance();
            case "user":
                return SearchUserFragment.newInstance();
            case "live":
                return SearchLiveFragment.newInstance();
            default:
                return null;
        }
    }

    /**
     * 按当前 tab 的排序能力刷新左侧排序按钮。
     *
     * <p>只按"分类是否支持排序"决定显隐（视频/专栏显示，番剧/电影/用户/直播隐藏），
     * 不再要求"已经搜出结果"——那个耦合正是 1.2.7 修过的"按钮不出现、要左右滑一次分类才冒出来"。
     * 关键词为空时点按钮只提示、不发请求，所以常显是安全的。
     *
     * <p>图标着色：默认档位（综合排序）用正文色；用户改过档位后改用主题强调色，
     * 一眼能看出"当前不是默认排序"。
     */
    /** 只给搜索输入与按钮所在的横条留圆角空间，不收窄分类或结果列表。 */
    private void fitRoundSearchRow() {
        if (searchBar.getHeight() <= 0 || searchHeader.getWidth() <= 0) return;
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) searchBar.getLayoutParams();
        int inset = 0;
        if (getScreenProfile().roundUi) {
            View decor = getWindow().getDecorView();
            int width = getScreenProfile().widthPx;
            int height = getScreenProfile().heightPx;
            int[] parentLocation = new int[2];
            int[] decorLocation = new int[2];
            View parent = (View) searchHeader.getParent();
            parent.getLocationInWindow(parentLocation);
            decor.getLocationInWindow(decorLocation);
            // The circle inset belongs to the expanded layout, not the header's animated Y.
            // Translation does not request layout again when the animation finishes.
            int rowTop = parentLocation[1] - decorLocation[1] - parent.getScrollY()
                    + searchHeader.getTop() - searchHeader.getScrollY() + searchBar.getTop();
            double radius = Math.min(width, height) / 2d;
            double farthestY = Math.max(Math.abs(rowTop - height / 2d),
                    Math.abs(rowTop + searchBar.getHeight() - height / 2d));
            double halfChord = Math.sqrt(Math.max(0d, radius * radius - farthestY * farthestY));
            int available = searchHeader.getWidth();
            int minimum = Math.round(108 * getResources().getDisplayMetrics().density);
            int needed = (int) Math.ceil(available / 2d - halfChord);
            inset = Math.max(0, Math.min(needed, Math.max(0, (available - minimum) / 2)));
        }
        if (params.leftMargin == inset && params.rightMargin == inset) return;
        params.leftMargin = inset;
        params.rightMargin = inset;
        params.setMarginStart(inset);
        params.setMarginEnd(inset);
        searchBar.setLayoutParams(params);
    }

    private void updateSortButton() {
        if (sortButton == null || vpfAdapter == null || viewPager == null) return;
        SearchFragment fragment = (SearchFragment) vpfAdapter.getFragment(viewPager.getCurrentItem());
        String[][] options = fragment != null ? fragment.sortOptions() : new String[0][];
        if (options.length == 0) {
            sortButton.setVisibility(View.GONE);
            return;
        }
        boolean customOrder = !"totalrank".equals(fragment.getSortOrder());
        int color = customOrder ? ThemeManager.getPrimary() : ContextCompat.getColor(this, R.color.textwhite);
        ImageViewCompat.setImageTintList(sortButton, ColorStateList.valueOf(color));
        sortButton.setVisibility(View.VISIBLE);
    }

    /**
     * 排序弹窗：标题 + 每档一行（强调色圆点 + 文案 + 当前档位对勾）+ 底部「关闭」按钮。
     *
     * <p>外壳仍用 {@link AdaptiveDialog}（宽度 92% 屏宽、高度 86% 封顶、超出内部滚动），
     * 只是把内容换成自定义布局；选中即切档，{@link SearchFragment#selectSort} 负责
     * 作废在途请求、清列表重拉第一页。
     */
    private void showSortDialog() {
        if (vpfAdapter == null || viewPager == null) return;
        SearchFragment fragment = (SearchFragment) vpfAdapter.getFragment(viewPager.getCurrentItem());
        if (fragment == null) return;
        if (fragment.keyword == null || fragment.keyword.isEmpty()) {
            //空关键词切档只会换来一次「加载失败」，这里直接挡掉
            MsgUtil.showMsg(getString(R.string.search_sort_need_keyword));
            return;
        }
        String[][] options = fragment.sortOptions();
        if (options.length == 0) return;

        View content = getLayoutInflater().inflate(R.layout.dialog_search_sort, null);
        LinearLayout container = content.findViewById(R.id.sort_options);
        int primary = ThemeManager.getPrimary();
        //弹窗不在 ThemeApplier 的作用范围（它只管 Activity 的 setContentView），
        //强调色必须在这里按用户主题色手动设，否则自定义主题下弹窗永远是粉色
        content.findViewById(R.id.sort_title_bar).setBackgroundColor(primary);

        final android.app.Dialog[] holder = new android.app.Dialog[1];
        for (String[] option : options) {
            View row = getLayoutInflater().inflate(R.layout.item_search_sort_option, container, false);
            ((TextView) row.findViewById(R.id.option_text)).setText(option[0]);

            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(primary);
            row.findViewById(R.id.option_dot).setBackground(dot);

            boolean checked = option[1].equals(fragment.getSortOrder());
            ImageView check = row.findViewById(R.id.option_check);
            if (checked) {
                ImageViewCompat.setImageTintList(check, ColorStateList.valueOf(primary));
                check.setVisibility(View.VISIBLE);
            } else {
                check.setVisibility(View.GONE);
            }

            row.setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                fragment.selectSort(option[1]);
                updateSortButton();
            });
            container.addView(row);
        }

        holder[0] = new AdaptiveDialog.Builder(this)
                .setView(content)
                .show();
    }

    /**
     * 当前 tab 是否已经有结果。用于"同一个词再搜一次"的去重判断：
     * 只有结果确实还在时才允许跳过搜索，否则（结果被清空/页面刚重建）点了搜索会毫无反应。
     */
    private boolean currentResultsPresent() {
        if (vpfAdapter == null || viewPager == null) return false;
        SearchFragment fragment = (SearchFragment) vpfAdapter.getFragment(viewPager.getCurrentItem());
        if (fragment == null || fragment.recyclerView == null) return false;
        return fragment.recyclerView.getAdapter() != null
                && fragment.recyclerView.getAdapter().getItemCount() > 0;
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (keywordInput != null) outState.putString(STATE_KEYWORD, keywordInput.getText().toString());
        if (viewPager != null) outState.putInt(STATE_PAGE, viewPager.getCurrentItem());
    }

    /**输入框为空时把热搜词装进建议列表，卡片首行带"热搜"标题；此时历史卡片让位隐藏
     * （两张卡在布局里同位叠放，不能同时可见）。*/
    @SuppressLint("NotifyDataSetChanged")
    private void showHotSearch() {
        searchSuggestionsAdapter.setSectionTitle("热搜");
        searchSuggestions.clear();
        searchSuggestions.addAll(hotSearchList);
        searchSuggestionsAdapter.notifyDataSetChanged();
        if (!hotSearchList.isEmpty()) {
            setHistoryPanelVisible(false);
            suggestionsRecyclerview.setVisibility(View.VISIBLE);
        }
    }

    /**
     * 类别页签（适配审计 20261107 P2-11，方案已拍板）：结果分类胶囊条。
     * 与番剧页签同形：选中=主题强调色胶囊、未选=暗底，代码级重建保证跟随主题。
     * 搜索执行后显示、回历史/建议面板时隐藏。
     */
    private void buildSearchTabs(java.util.List<String> keys) {
        LinearLayout container = findViewById(R.id.search_tabs);
        if (container == null) return;
        searchTabsScroll = findViewById(R.id.search_tabs_scroll);
        container.removeAllViews();
        //给内容区腾出「整个头部」的高度：搜索框与类别页签都悬浮在 ViewPager 上（viewPager 顶部锚的是顶栏，
        //见 activity_search.xml），不垫的话第一行结果卡会被压住。此前只垫了页签高度，
        //搜索栏那 40 余 dp 也算漏了，于是分类条正好压在结果卡头上（2026-11-27 用户反馈）。
        //高度不能写死：字体放大后 13sp 文字会撑高胶囊，改为按 search_header 实测高度垫，保留紧凑的分隔。
        //监听挂在 search_header 上（原来挂页签）：页签显隐、旋屏、字体变化都会改变头部高度，只盯页签会漏
        if (!headerPaddingBound && searchHeader != null) {
            headerPaddingBound = true;
            //post 出去再垫：回调发生在 layout 过程中，直接 setPadding 会触发
            //"requestLayout() improperly called during layout"，部分 ROM 上这一帧不生效
            View header = searchHeader;
            header.addOnLayoutChangeListener((v, left, top, right, bottom,
                                              oldLeft, oldTop, oldRight, oldBottom) ->
                    header.post(this::syncHeaderPadding));
        }
        tabChips.clear();
        int padH = ToolsUtil.dp2px(10f);
        for (int i = 0; i < keys.size(); i++) {
            String key = keys.get(i);
            String label = SearchSortActivity.CATEGORY_NAMES.get(key);
            if (label == null) label = key;
            //ReChip：底色/文字色随 ThemeManager，选中切换带 160ms 过渡；
            //原先手拼 drawable 的未选中色是 0x15000000（8% 黑），与卡片 token 不一致
            com.RobinNotBad.BiliClient.ui.widget.ReChip chip =
                    new com.RobinNotBad.BiliClient.ui.widget.ReChip(this);
            chip.setText(label);
            chip.setTextSize(13);
            chip.setPadding(padH, 0, padH, 0);
            //选中态由 selectTab() 统一设置：点一下自动切换会和 ViewPager 的当前页打架
            chip.setToggleOnClick(false);
            int idx = i;
            chip.setOnClickListener(v -> viewPager.setCurrentItem(idx, true));
            //高度用 minHeight + wrap_content：固定 30dp 在字体放大时会把 13sp 文字裁掉
            chip.setMinHeight(ToolsUtil.dp2px(30f));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, ToolsUtil.dp2px(6f), 0);
            chip.setLayoutParams(lp);
            container.addView(chip);
            tabChips.add(chip);
        }
        selectTab(viewPager.getCurrentItem());
    }

    /**
     * 结果列表顶部要给「悬浮头部」让出的高度（搜索框 + 类别页签 + 1dp 分隔）。
     *
     * <p>viewPager 的顶边锚在顶栏上沿，整个 search_header 是浮在它上面的，所以列表必须整体下移
     * 一个头部高度。此前只垫了页签高度，搜索栏那一段没算，分类条就压在结果卡头上
     * （2026-11-27 用户反馈：分类与搜索框都压在卡片上方）。
     *
     * <p>高度不写死：字体放大、页签显隐、旋屏都会变；实测取不到时（首帧前 / 头部刚 GONE）
     * 回落到收起前缓存的高度 {@link #searchHeaderHeight}。
     */
    private int headerPadHeight() {
        View header = searchHeader != null ? searchHeader : searchBar;
        if (header == null) return 0;
        int h = header.getHeight();
        if (h <= 0) h = searchHeaderHeight;
        if (h <= 0) return 0;
        return h + ToolsUtil.dp2px(1f);
    }

    private void syncHeaderPadding() {
        if (viewPager == null) return;
        //收起/展开动画每帧都在改 viewPager padding，头部的 onLayoutChange 又会每帧把这里调起来，
        //动画期间必须让位，动画收尾的监听里会补调一次
        if (headerAnimating) return;
        int top = searchBarVisible ? headerPadHeight() : 0;
        if (viewPager.getPaddingTop() != top) viewPager.setPadding(0, top, 0, 0);
    }

    private void selectTab(int position) {
        for (int i = 0; i < tabChips.size(); i++) {
            //ReChip 自己管底色/文字色与选中过渡，这里只负责"谁是当前页"
            tabChips.get(i).setChecked(i == position);
        }
    }

    /**
     * 输入框为空时的浮层选择：有热搜词就用热搜卡，否则用历史记录卡。
     * 两张卡与结果区同位叠放，任何时刻都只能有一张可见（且只有关键词为空时才允许出现），
     * 否则不透明底板会把下面的搜索结果盖掉。
     */
    private void showKeywordPanel() {
        //回到历史/建议面板时隐藏类别页签（适配审计 P2-11），同时按新头部高度重算让位
        //（历史/建议卡自己锚在 search_header 下沿，不受这个 padding 影响）
        if (searchTabsScroll != null) {
            searchTabsScroll.setVisibility(View.GONE);
            syncHeaderPadding();
        }
        //热搜开关关闭时一律显示历史卡：两张卡同位叠放互斥，给历史让位就等于关掉热搜面板
        if (hotSearchEnabled && !hotSearchList.isEmpty()) {
            showHotSearch();
        } else {
            setHistoryPanelVisible(true);
            suggestionsRecyclerview.setVisibility(View.GONE);
        }
    }

    /**
     * 历史卡与「清空」按钮必须同显同隐。
     *
     * <p>两者都是叠在结果区上的浮层，只藏列表不藏按钮会出现"搜索结果上面浮着一个清空"。
     */
    private void setHistoryPanelVisible(boolean visible) {
        if (historyRecyclerview != null) {
            historyRecyclerview.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
        if (clearHistory != null) {
            clearHistory.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    /** 一键清空搜索记录：二次确认后同时清内存、Adapter 与落盘。 */
    private void confirmClearSearchHistory() {
        if (searchHistory == null) return;
        if (searchHistory.isEmpty()) {
            MsgUtil.showMsg("还没有搜索记录");
            return;
        }
        new AdaptiveDialog.Builder(this)
                .setTitle("清空搜索记录")
                .setMessage("确定清空全部 " + searchHistory.size() + " 条搜索记录吗？")
                .setPositiveButton("清空", (dialog, which) -> {
                    int count = searchHistory.size();
                    searchHistory.clear();
                    searchHistoryAdapter.notifyItemRangeRemoved(0, count);
                    SearchHistoryStore.save(searchHistory);
                    setHistoryPanelVisible(false);
                    MsgUtil.showMsg("已清空");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    public boolean jumpToTargetId(View view) {
        String text = keywordInput.getText().toString();
        LinkUrlUtil.handleId(this, text);
        return true;
    }

    @SuppressLint("NotifyDataSetChanged")
    public void searchKeyword(String str) {
        if (str.contains("Robin") || str.contains("robin")) {
            if (str.contains("撅")) {
                MsgUtil.showText("特殊彩蛋", getString(R.string.egg_special));
                return;
            }
            if (str.contains("纳西妲")) {
                MsgUtil.showText("特殊彩蛋", getString(R.string.egg_robin_nahida));
                return;
            }
        }
        //2026-11-15 投稿彩蛋×2：CLANNAD/利兹与青鸟（署名投稿）。Clannad 不区分大小写，
        //统一转小写后判断；命中即展示并阻断搜索（与撅/纳西妲同口径，避免拿彩蛋词去搜出垃圾结果）
        if (str.contains("你滴勋宗")) {
            if (str.toLowerCase().contains("clannad")) {
                MsgUtil.showText("特殊彩蛋", getString(R.string.egg_nidixunzong_clannad));
                return;
            }
            if (str.contains("利兹与青鸟")) {
                MsgUtil.showText("特殊彩蛋", getString(R.string.egg_nidixunzong_lizqingniao));
                return;
            }
        }
        for (String s : specialList) {
            if (str.contains(s)) {
                MsgUtil.showText("特殊彩蛋", getString(R.string.egg_warmwords_warmworld));
                break;
            }
        }

        //搜索执行后页签与搜索框一起亮出来。上一次搜索若已经把头部收起（滑到列表下方再点历史词
        //就会这样），这里必须复原，否则结果出来了页签还跟着头部一起藏着
        if (searchTabsScroll != null) searchTabsScroll.setVisibility(View.VISIBLE);
        if (searchHeader != null) restoreHeader();
        if (!refreshing) {
            InputMethodManager manager = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            View curFocus;
            if ((curFocus = getCurrentFocus()) != null) {
                manager.hideSoftInputFromWindow(curFocus.getWindowToken(), InputMethodManager.HIDE_NOT_ALWAYS);
            }

            //点击联想词/历史词会经 setText 触发一次新的建议请求；搜索执行时作废它并收起建议面板，
            //否则该请求返回后会把建议卡片重新盖到搜索结果上
            suggestionGeneration++;
            if (suggestionRunnable != null) handler.removeCallbacks(suggestionRunnable);
            //搜索执行后建议卡片即使因焦点回归被重新拉起，也不该显示旧热词/旧建议（露出的是历史卡片）
            searchSuggestionsAdapter.setSectionTitle(null);
            searchSuggestions.clear();
            searchSuggestionsAdapter.notifyDataSetChanged();
            runOnUiThread(() -> suggestionsRecyclerview.setVisibility(View.GONE));

            if (str.isEmpty()) {
                if (defaultSearchContentEnabled && defaultSearchContent != null && !defaultSearchContent.isEmpty()) {
                    str = defaultSearchContent;
                } else {
                    runOnUiThread(() -> MsgUtil.showMsg("还没输入内容喵~"));
                    return;
                }
            }
            
            if (Objects.equals(lastKeyword, str) && currentResultsPresent()) {
                runOnUiThread(() -> {
                    keywordInput.clearFocus();
                    setHistoryPanelVisible(false);
                });
            } else {
                refreshing = true;
                lastKeyword = str;
                //记住最后一次真正执行的搜索词：页面被系统回收重建、或冷启动恢复链重建本页时按它重放搜索
                SharedPreferencesUtil.putString(PREF_LAST_KEYWORD, str);

                // 搜索记录
                runOnUiThread(() -> {
                    setHistoryPanelVisible(false);
                    keywordInput.clearFocus();
                });

                int oldCount = searchHistory.size();
                int previous = SearchHistoryStore.record(searchHistory, str);
                if (previous != 0) {
                    if (previous < 0) {
                        searchHistoryAdapter.notifyItemInserted(0);
                        if (oldCount == SearchHistoryStore.LIMIT)
                            searchHistoryAdapter.notifyItemRemoved(SearchHistoryStore.LIMIT);
                    } else {
                        searchHistoryAdapter.notifyItemMoved(previous, 0);
                    }
                    historyRecyclerview.scrollToPosition(0);
                    SearchHistoryStore.save(searchHistory);
                }

                try {
                    //必须覆盖全部 tab：以前写死 i < 4，1.2.0 新增番剧 tab 后共 5 个，
                    //直播 tab 永远拿不到关键词，在那个 tab 下搜索必然没结果
                    for (int i = 0; i < vpfAdapter.getCount(); i++) {
                        SearchFragment fragment = (SearchFragment) vpfAdapter.getFragment(i);
                        if (fragment != null)
                            fragment.update(str);
                    }
                    SearchFragment fragmentCurr = (SearchFragment) vpfAdapter.getFragment(viewPager.getCurrentItem());
                    if (fragmentCurr != null) {
                        fragmentCurr.refresh();
                        requestFragmentFocus();
                    }
                    //关键词已下发到各 fragment，排序入口这时才具备显示条件；post 一次否则按钮
                    //要等用户左右滑一次 tab（触发 onPageSelected）才冒出来
                    viewPager.post(this::updateSortButton);
                } catch (Exception e) {
                    report(e);
                }
                refreshing = false;

                if (tutorial_show) {
                    runOnUiThread(() -> {
                        TextView textView = findViewById(R.id.text_tutorial_pager);
                        textView.setVisibility(View.VISIBLE);
                        textView.setText(getString(R.string.tutorial_pager, vpfAdapter.getCount()));
                    });
                }
            }
        }
    }

    // Only the selected results page can change its shared header. RecyclerView also
    // dispatches zero-delta layout callbacks, including after a tab change.
    boolean isSelectedResultsPage(SearchFragment source) {
        return source != null && vpfAdapter != null && viewPager != null
                && vpfAdapter.getFragment(viewPager.getCurrentItem()) == source;
    }

    void onResultsScrolled(SearchFragment source, RecyclerView list, int dy) {
        if (!isSelectedResultsPage(source) || dy == 0) return;
        onScrolled(dy, false, dy < 0 && !list.canScrollVertically(-1));
    }

    /**
     * 头部收起/展开的触发入口。force=不经累计器直接执行：-114（列表顶往下拖，意图明确要头部回来）
     * 与 256（翻页，意图明确要头部让路）。且不走旧版的 200ms 节流——那会把列表顶的强制展开吃掉。
     *
     * <p>触摸路径必须走累计器：2026-11-14 用户报告慢速拖动不松手时头部反复收起又弹出。根因有二——
     * ①按单帧 dy 符号翻转，慢拖每帧只有 1~3px，人手微停顿/回抖就让 dy 反号，一次长拖里反复翻转；
     * ②收起/展开各硬切一次 viewPager 顶 padding，每次翻转内容猛跳 42dp，又诱发补偿性回拉成
     * 正反馈。阈值累计（此处）与同步动画（animateHeader）一起治。
     */
    public void onScrolled(int dy, boolean force) {
        onScrolled(dy, force, false);
    }

    private void onScrolled(int dy, boolean force, boolean reachedTop) {
        View header = searchHeader != null ? searchHeader : searchBar;
        if (header == null) return;

        int rawHeight = header.getHeight();
        if (rawHeight > 0) searchHeaderHeight = rawHeight;
        //收起后头部 GONE 会被量成 0 高，展开时要用收起前的高度，否则动画起点塌成 0、变成硬跳

        if (force) {
            if (dy > 0 && searchBarVisible) animateHeader(false);
            else if (dy < 0 && !searchBarVisible) animateHeader(true);
            requestFragmentFocus();
            return;
        }

        boolean show = headerMotion.next(searchBarVisible, dy,
                recyclerScrollState == RecyclerView.SCROLL_STATE_DRAGGING, reachedTop,
                ToolsUtil.dp2px(HEADER_TOGGLE_ACCUM_DP));
        if (show != searchBarVisible) animateHeader(show);

        requestFragmentFocus();
    }

    /**
     * SearchFragment 转发的滚动状态边界：DRAGGING=新手势开始、IDLE=手势结束（含表冠 SETTLING 停转——
     * 旋转输入只走 SETTLING 不进 DRAGGING，也必须在停转时解锁，否则手表上翻转机会用一次就锁死）。
     * 手势结束后累计器一并清零，下次手势从零起步。
     */
    public void onRecyclerViewScrollState(int newState) {
        recyclerScrollState = newState;
        if (newState == RecyclerView.SCROLL_STATE_DRAGGING || newState == RecyclerView.SCROLL_STATE_IDLE) {
            headerMotion.newGesture();
        }
    }

    /**
     * 翻页收起头部，投到下一帧的 ANIMATION 阶段执行。
     *
     * <p><b>为什么不直接收</b>：{@code onPageScrolled} 是从 {@code ViewPager.computeScroll()} 派发的，
     * 属于**绘制阶段**。这时 {@code setPadding} 只改属性并请求下一帧 layout，而 {@code setTranslationY}
     * 是立即写进本帧 RenderNode 的渲染属性：本帧内容按旧 padding 排版、又叠上新 translation，
     * 合成出来整页向下多跳一个头部高度，下一帧 layout 落地才回到原位
     * （2026-11-28 用户复现「切到已有结果的番剧页，卡片向下跳一下马上回来」）。
     * {@code postOnAnimation} 在 Choreographer 的 ANIMATION 阶段执行，排在**同帧** traversal 之前，
     * padding 的 layout 与 translation 因此同帧生效。
     *
     * <p>延迟会引入一次「在途收起」窗口：期间用户下拉唤头或搜索恢复头部时，
     * {@link #headerIntentGeneration} 已变，本次翻页收起直接作废，不抢用户意图。
     */
    private void requestHeaderCollapseForPageChange() {
        if (viewPager == null || !searchBarVisible || pageCollapsePosted) return;
        pageCollapsePosted = true;
        final int intentAtPost = headerIntentGeneration;
        viewPager.postOnAnimation(() -> {
            pageCollapsePosted = false;
            if (viewPager == null || isDestroyed() || isFinishing()) return;
            if (intentAtPost != headerIntentGeneration) return; //期间有主动显隐动作，听那边的
            if (searchBarVisible) onScrolled(256, true);
        });
    }

    /** 头部当前是否展开（给 SearchFragment 的下拉判定用） */
    public boolean isSearchBarVisible() {
        return searchBarVisible;
    }

    /**
     * A2：列表已在顶部、头部已收起时，只有用户真的向下拖过一段距离才展开。
     * 替代原来"手指一按下就强制展开"（那次改动让每次触摸屏幕顶部都会弹头）。
     */
    public void showHeaderOnPull() {
        if (!searchBarVisible && !headerAnimating) animateHeader(true);
    }

    /**
     * 收起/展开头部本体：一个 ValueAnimator 同步驱动 header translationY 与 viewPager 的
     * 视觉让位，内容随头部平滑退让/让位。旧实现 padding 在动画中途一次性硬切（GONE 后清零 /
     * VISIBLE 后垫回），每次翻转列表内容猛跳一截；GONE 还是 postDelayed 埋的雷，可能跟随后的展开打架。
     *
     * <p><b>动画期间不再逐帧改 padding</b>（2026-11-22）：每次 {@code setPadding} 都会让 ViewPager
     * 和所有可见子页重新 measure/layout，手表实测动画窗口的 UI 线程耗时是普通帧的 9 倍
     * （3.29ms vs 0.36ms/帧），低端机上直接演变成连掉 10+ 帧。现在改成：
     * 进入动画时一次性把 padding 设到目标值，再用 viewPager 的 translationY 把视觉位置拉回原位，
     * 动画期间只动 translationY（纯渲染属性，不触发布局），结束时归零。
     *
     * <p>方向反转时从当前位置续走：旧动画先摘牌再 cancel，收尾监听用 a != headerAnimator
     * 挡掉被顶掉的旧收尾（cancel 会同步触发 onAnimationEnd，不能让它把半路的显隐落定）。
     */
    private void animateHeader(boolean show) {
        View header = searchHeader != null ? searchHeader : searchBar;
        if (header == null || viewPager == null) return;

        //主动显隐：作废可能还在途的翻页收起（见 requestHeaderCollapseForPageChange）
        headerIntentGeneration++;
        searchBarVisible = show;
        headerMotion.resetDistance();
        cancelHeaderAnimation();

        int rawHeight = header.getHeight();
        if (rawHeight > 0) searchHeaderHeight = rawHeight;
        float height = (rawHeight > 0 ? rawHeight : searchHeaderHeight) + ToolsUtil.dp2px(2f);
        final float fromY = header.getTranslationY();
        final float toY = show ? 0 : -height;
        int duration = DesignTokens.duration(250);
        if (duration == 0) {
            header.setTranslationY(toY);
            header.setVisibility(show ? View.VISIBLE : View.GONE);
            viewPager.setTranslationY(0);
            syncHeaderPadding();
            if (show) header.post(this::syncHeaderPadding); //展开后重新量取真实头部高度
            return;
        }

        //展开先占回布局位（translation 不占位），内容让位由 padding 与 translationY 配合完成；
        //收起动画结束才 GONE
        if (show) header.setVisibility(View.VISIBLE);

        //视觉偏移 = paddingTop + translationY。先把 padding 一次性设到目标值（唯一一次 layout），
        //再用 translationY 把内容拉回当前视觉位置，动画期间只动 translationY
        //padding 与头部现在同高：收起时内容与头部同幅度上移，比原来（内容 40dp、头部 84dp）更同步
        final int targetPad = show ? headerPadHeight() : 0;
        final float contentOffset = viewPager.getPaddingTop() + viewPager.getTranslationY();
        if (viewPager.getPaddingTop() != targetPad) viewPager.setPadding(0, targetPad, 0, 0);
        viewPager.setTranslationY(contentOffset - targetPad);
        final float fromTrans = viewPager.getTranslationY();

        headerAnimating = true;
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(duration);
        animator.addUpdateListener(animation -> {
            float t = (float) animation.getAnimatedValue();
            header.setTranslationY(fromY + (toY - fromY) * t);
            viewPager.setTranslationY(fromTrans * (1f - t));
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (animation != headerAnimator) return; //被方向反转顶掉的旧动画，收尾交给新动画
                headerAnimating = false;
                headerAnimator = null;
                viewPager.setTranslationY(0); //padding 在动画开始时就已落定，这里只归零视觉补偿
                if (!show) header.setVisibility(View.GONE); //头部连同页签一起走，结果列表顶上没人再需要让位
                syncHeaderPadding(); //落定补一次：防止头部高度在动画期间变化（页签显隐/字体放大/旋转）
            }
        });
        headerAnimator = animator;
        animator.start();
    }

    /** 撤销在跑的头部动画（若在跑）：先摘牌再 cancel，并清掉动画中标记，让 syncHeaderPadding 恢复介入 */
    private void cancelHeaderAnimation() {
        if (headerAnimator != null) {
            ValueAnimator stale = headerAnimator;
            headerAnimator = null;
            stale.cancel();
        }
        headerAnimating = false;
    }

    /** 搜索执行后把头部复原到完全展开：先撤销在跑的收起动画再落定终态，否则动画收尾会把它重新 GONE 掉 */
    private void restoreHeader() {
        View header = searchHeader != null ? searchHeader : searchBar;
        if (header == null) return;
        //搜索恢复头部是主动显隐：作废在途的翻页收起
        headerIntentGeneration++;
        cancelHeaderAnimation();
        searchBarVisible = true;
        headerMotion.resetDistance();
        header.setVisibility(View.VISIBLE);
        header.setTranslationY(0);
        //动画期间 viewPager 靠 translationY 做视觉补偿，落定终态必须归零，
        //否则中途搜索会在列表上留一截错位
        if (viewPager != null) viewPager.setTranslationY(0);
        //页签刚置回 VISIBLE 还没走完布局，post 一次等量完头部高度再垫 padding
        header.post(this::syncHeaderPadding);
    }

    private void requestFragmentFocus(){
        //输入框持有焦点（用户正在输入或刚点击输入框）时不得把焦点抢给结果列表：
        //键盘弹出引发的布局变化会让列表产生滚动回调走到这里，抢占焦点会立刻把刚拉起的键盘顶掉
        //（一加13/ColorOS16实测：点击输入框后键盘短暂弹出随即被收回）
        if (keywordInput.hasFocus()) return;
        SearchFragment fragmentCurr = (SearchFragment) vpfAdapter.getFragment(viewPager.getCurrentItem());
        if (fragmentCurr != null) {
            fragmentCurr.refresh();
            if (fragmentCurr.getView() != null) {
                View recyclerView = fragmentCurr.getView().findViewById(R.id.recyclerView);
                recyclerView.setFocusable(true);
                recyclerView.setFocusableInTouchMode(true);
                recyclerView.requestFocus();
            }
        }
    }

    @Override
    protected void onDestroy() {
        ThemeManager.removeListener(searchColors);
        super.onDestroy();
        //清掉搜索建议/延迟显隐的 Handler 任务：页面销毁后任务残留会触碰已销毁 View
        if (handler != null) handler.removeCallbacksAndMessages(null);
    }
}
