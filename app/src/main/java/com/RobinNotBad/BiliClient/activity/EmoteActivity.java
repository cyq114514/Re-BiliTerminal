package com.RobinNotBad.BiliClient.activity;

import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.TooltipCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentPagerAdapter;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager.widget.ViewPager;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.api.EmoteApi;
import com.RobinNotBad.BiliClient.model.Emote;
import com.RobinNotBad.BiliClient.model.EmotePackage;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomGridManager;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.bumptech.glide.Glide;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;
import com.google.android.material.tabs.TabLayout;

import java.util.List;
import java.util.Set;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public class EmoteActivity extends BaseActivity {

    //提升为字段：rotaryScrollScope 需要锁定当前表情页的 RecyclerView
    private ViewPager viewPager;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_emote);

        View loading = findViewById(R.id.loading);
        TabLayout tabLayout = findViewById(R.id.tl_tab);
        viewPager = findViewById(R.id.viewPager);
        //新版美学下纯黑条会压掉氛围层：改透明跟随页面底色（批次6/一致性）
        tabLayout.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        RecyclerView.OnScrollListener onScrollListener = new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);
            }
        };

        // 旧系统的 Bundle 懒解包不能与 AndroidX 在主线程复制启动参数并发执行。
        String business = getIntent().getStringExtra("from");
        final String from = business == null ? EmoteApi.BUSINESS_REPLY : business;
        CenterThreadPool.run(() -> {
            try {
                //私信等场景传的 business（如 im）社区资料未完全定型：
                //拉不到（异常或空面板）就回落 reply 面板，宁可表情少一点也不能白屏
                List<EmotePackage> loaded;
                try {
                    loaded = EmoteApi.getEmotes(from);
                } catch (Throwable t) {
                    if (EmoteApi.BUSINESS_REPLY.equals(from)) throw t;
                    loaded = null;
                }
                if ((loaded == null || loaded.isEmpty()) && !EmoteApi.BUSINESS_REPLY.equals(from)) {
                    loaded = EmoteApi.getEmotes(EmoteApi.BUSINESS_REPLY);
                }
                final List<EmotePackage> source = loaded != null ? loaded : java.util.Collections.emptyList();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    loading.setVisibility(View.GONE);
                    //测28：把「最近使用」作为第一个包插进去——按使用次数排序，取前若干表情。
                    //用 new ArrayList 复制，绝不在接口返回的列表上 add（可能是不可变列表）。
                    List<EmotePackage> packages = new java.util.ArrayList<>(source);
                    EmotePackage recent = buildRecentPackage(source);
                    if (recent != null && !recent.emotes.isEmpty()) packages.add(0, recent);
                    //接口成功但面板为空（data/packages 缺失）时，旧代码会把 null 交给 PagerAdapter，
                    //ViewPager.setAdapter 立刻调 getCount() → NPE（线上 3 条，OWW251 / FRM_Watch）。
                    //这种场景没有可展示的内容，提示后留在原页即可，不必再建空 Pager
                    if (packages.isEmpty()) {
                        MsgUtil.showMsg("没有可用的表情包，请稍后再试");
                        return;
                    }
                    viewPager.setAdapter(new PagerAdapter(getSupportFragmentManager(), packages, origin -> {
                        origin.setOnListScroll(onScrollListener);
                        return origin;
                    }));
                    tabLayout.setupWithViewPager(viewPager);
                    tabLayout.setInlineLabel(true);
                    tabLayout.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
                        @Override
                        public void onTabSelected(TabLayout.Tab tab) {
                            updateTabLabel(tab, true);
                        }

                        @Override
                        public void onTabUnselected(TabLayout.Tab tab) {
                            updateTabLabel(tab, false);
                        }

                        @Override
                        public void onTabReselected(TabLayout.Tab tab) {
                            updateTabLabel(tab, true);
                        }
                    });
                    tabLayout.setTabIconTint(null);
                    for (int i = 0; i < tabLayout.getTabCount(); i++) {
                        bindPackageTab(tabLayout, i, packages.get(i));
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> MsgUtil.err(e));
            }
        });
    }

    private void bindPackageTab(TabLayout tabLayout, int position, EmotePackage pack) {
        TabLayout.Tab tab = tabLayout.getTabAt(position);
        if (tab == null) return;
        tab.setText(pack.text);
        updateTabLabel(tab, tab.isSelected());
        String iconUrl = packageIconUrl(pack);
        if (iconUrl.isEmpty()) return;

        // Use an Activity-scoped request sized to the tab, not a blocking original-size download.
        int iconSize = Math.max(1, Math.round(24 * getResources().getDisplayMetrics().density));
        Glide.with(this).asDrawable().load(iconUrl).into(new CustomTarget<Drawable>(iconSize, iconSize) {
            @Override
            public void onResourceReady(@NonNull Drawable icon, @Nullable Transition<? super Drawable> transition) {
                if (tabLayout.getTabAt(position) == tab && !isFinishing() && !isDestroyed()) {
                    applyPackageIcon(tab, icon);
                }
            }

            @Override
            public void onLoadFailed(@Nullable Drawable errorDrawable) {
                Log.w("EmoteActivity", "Could not load icon for emote package " + pack.id);
                onLoadCleared(null);
            }

            @Override
            public void onLoadCleared(@Nullable Drawable placeholder) {
                // Glide can release the drawable at this point; do not let the tab retain it.
                if (tabLayout.getTabAt(position) == tab) applyPackageIcon(tab, null);
            }
        });
    }

    static String packageIconUrl(EmotePackage pack) {
        // 「最近」是本地文字标签，刻意没有图标，不能把空 URL 交给 Glide。
        return pack.id == RECENT_PACKAGE_ID || pack.url == null ? "" : pack.url.trim();
    }

    static void applyPackageIcon(TabLayout.Tab tab, @Nullable Drawable icon) {
        tab.setIcon(icon);
        updateTabLabel(tab, tab.isSelected());
    }

    static void updateTabLabel(TabLayout.Tab tab, boolean selected) {
        // 有图标时延续原来的标签行为；没有图标时保留文字，让分类仍可辨认、点击。
        tab.setTabLabelVisibility(selected || tab.getIcon() == null
                ? TabLayout.TAB_LABEL_VISIBILITY_LABELED
                : TabLayout.TAB_LABEL_VISIBILITY_UNLABELED);
    }

    /** 构造「最近使用」表情包：按使用次数取前若干，从各包里按 name 找到真实 Emote 对象。 */
    private static final int RECENT_PACKAGE_ID = -1;

    private static EmotePackage buildRecentPackage(List<EmotePackage> source) {
        List<String> recent = com.RobinNotBad.BiliClient.util.EmoteUsageStore.recentNames(24);
        if (recent.isEmpty()) return null;
        EmotePackage pkg = new EmotePackage();
        pkg.id = RECENT_PACKAGE_ID;
        pkg.text = "最近";
        pkg.type = 1; //按图片网格渲染
        pkg.url = "";
        for (String name : recent) {
            Emote found = findEmote(source, name);
            if (found != null) pkg.emotes.add(found);
        }
        return pkg;
    }

    private static Emote findEmote(List<EmotePackage> source, String name) {
        if (source == null) return null;
        for (EmotePackage p : source) {
            if (p == null || p.emotes == null) continue;
            for (Emote e : p.emotes) if (e != null && name.equals(e.name)) return e;
        }
        return null;
    }

    static class PagerAdapter extends FragmentPagerAdapter {

        final List<EmotePackage> emotes;
        final FragmentHandler handler;
        //表冠滚动：记录已实例化的页，供 rotaryScrollScope 锁定当前表情网格。
        //FragmentPagerAdapter 会复用同 tag 实例，instantiateItem 返回的就是实际附加的那个 fragment。
        private final Map<Integer, Fragment> instantiatedFragments = new HashMap<>();

        public PagerAdapter(@NonNull FragmentManager fm, List<EmotePackage> emotes, FragmentHandler handler) {
            super(fm, BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT);
            this.emotes = emotes;
            this.handler = handler;
        }

        @NonNull
        @Override
        public Fragment getItem(int position) {
            return handler.handleCreateFragment(EmoteFragment.newInstance(emotes.get(position)));
        }

        @NonNull
        @Override
        public Object instantiateItem(@NonNull ViewGroup container, int position) {
            Fragment fragment = (Fragment) super.instantiateItem(container, position);
            instantiatedFragments.put(position, fragment);
            return fragment;
        }

        @Override
        public void destroyItem(@NonNull ViewGroup container, int position, @NonNull Object object) {
            instantiatedFragments.remove(position);
            super.destroyItem(container, position, object);
        }

        /** 当前已实例化的页；首次布局未完成时为 null，调用方需回退到 loading。 */
        @Nullable
        Fragment getFragment(int position) {
            return instantiatedFragments.get(position);
        }

        @Override
        public int getCount() {
            //兜底：调用方已拦住空面板，这里仍按空安全处理，避免再次把 null 抛给 ViewPager
            return emotes == null ? 0 : emotes.size();
        }

        interface FragmentHandler {
            Fragment handleCreateFragment(EmoteFragment origin);
        }
    }

    /**
     * 表冠滚动范围锁定到当前表情页：EmoteActivity 是 ViewPager + 多 fragment，
     * 若不锁定，基类的 findScrollTarget 会深度优先滚到预加载的离屏页（不是用户正在看的网格）。
     * 返回当前 fragment 的 view（含其 RecyclerView），未就绪时回退 loading，绝不滚离屏页。
     */
    @Nullable
    @Override
    protected View rotaryScrollScope() {
        if (viewPager == null || !(viewPager.getAdapter() instanceof PagerAdapter)) return null;
        PagerAdapter adapter = (PagerAdapter) viewPager.getAdapter();
        Fragment active = adapter.getFragment(viewPager.getCurrentItem());
        View activeView = active == null ? null : active.getView();
        return activeView != null ? activeView : findViewById(R.id.loading);
    }

    public static class EmoteFragment extends Fragment {
        private EmotePackage emotePackage;
        private RecyclerView recyclerView;
        private boolean hasListener;
        private RecyclerView.OnScrollListener onListScroll;

        public static EmoteFragment newInstance(EmotePackage emotePackage) {
            EmoteFragment emoteFragment = new EmoteFragment();
            Bundle bundle = new Bundle();
            bundle.putParcelable("emotePackage", emotePackage);
            emoteFragment.setArguments(bundle);
            return emoteFragment;
        }

        private EmoteAdapter emoteAdapter;

        @Override
        public void onCreate(@Nullable Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            Bundle bundle = getArguments();
            if (bundle != null) {
                this.emotePackage = bundle.getParcelable("emotePackage");
            }
        }

        @Nullable
        @Override
        public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
            return inflater.inflate(R.layout.fragment_simple_list, container, false);
        }

        @Override
        public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);

            this.recyclerView = view.findViewById(R.id.recyclerView);
            //表情网格列数按屏宽自适应（适配审计 20261107 P3）：此前 4 列两处各写一份。
            //目标格宽 ~60dp、钳 3..6 列；列间距装饰器同步用同一值
            int span = Math.max(3, Math.min(6,
                    getContext().getResources().getConfiguration().screenWidthDp / 60));
            CustomGridManager layoutManager = new CustomGridManager(getContext(), span, RecyclerView.VERTICAL, false);
            emoteAdapter = new EmoteAdapter(emotePackage, getContext());
            layoutManager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
                @Override
                public int getSpanSize(int position) {
                    return emoteAdapter.getSpanSize(position);
                }
            });
            recyclerView.setLayoutManager(layoutManager);
            if (onListScroll != null) {
                hasListener = true;
                recyclerView.addOnScrollListener(onListScroll);
            }

            emoteAdapter.setOnClickEmote((emote) -> {
                requireActivity().setResult(RESULT_OK, new Intent().putExtra("text", emote.name));
                requireActivity().finish();
            });
            recyclerView.addItemDecoration(new GridSpacingItemDecoration(span, getResources().getDimensionPixelSize(R.dimen.grid_spacing), true));
            recyclerView.setAdapter(emoteAdapter);
        }

        @Override
        public void onResume() {
            super.onResume();
            if (emoteAdapter != null) emoteAdapter.refreshStars();
        }

        public void setOnListScroll(RecyclerView.OnScrollListener onScrollListener) {
            if (this.onListScroll == null) this.onListScroll = onScrollListener;
        }

        @Override
        public void onDestroyView() {
            super.onDestroyView();
            if (this.onListScroll != null && hasListener)
                recyclerView.removeOnScrollListener(onListScroll);
        }
    }

    static class GridSpacingItemDecoration extends RecyclerView.ItemDecoration {
        private final int spanCount;
        private final int spacing;
        private final boolean includeEdge;

        public GridSpacingItemDecoration(int spanCount, int spacing, boolean includeEdge) {
            this.spanCount = spanCount;
            this.spacing = spacing;
            this.includeEdge = includeEdge;
        }

        @Override
        public void getItemOffsets(@NonNull Rect outRect, @NonNull View view, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
            int position = parent.getChildAdapterPosition(view); // item position
            int column = position % spanCount; // item column

            if (includeEdge) {
                outRect.left = spacing - column * spacing / spanCount; // spacing - column * ((1f / spanCount) * spacing)
                outRect.right = (column + 1) * spacing / spanCount; // (column + 1) * ((1f / spanCount) * spacing)

                if (position < spanCount) { // top edge
                    outRect.top = spacing;
                }
                outRect.bottom = spacing; // item bottom
            } else {
                outRect.left = column * spacing / spanCount; // column * ((1f / spanCount) * spacing)
                outRect.right = spacing - (column + 1) * spacing / spanCount; // spacing - (column + 1) * ((1f /    spanCount) * spacing)
                if (position >= spanCount) {
                    outRect.top = spacing; // item top
                }
            }
        }
    }

    static class EmoteAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        private final EmotePackage emotePackage;
        private final List<Emote> orderedEmotes = new ArrayList<>();
        private Set<String> starNames;
        private final Context context;
        private OnClickEmoteListener listener;

        public EmoteAdapter(EmotePackage emotePackage, Context context) {
            this.emotePackage = emotePackage;
            this.context = context;
            refreshStars();
        }

        void refreshStars() {
            Set<String> stars = com.RobinNotBad.BiliClient.util.EmoteUsageStore.starredNames();
            if (stars.equals(starNames)) return;
            starNames = stars;
            orderedEmotes.clear();
            if (emotePackage.emotes != null) orderedEmotes.addAll(emotePackage.emotes);
            if (emotePackage.id != RECENT_PACKAGE_ID) {
                Collections.sort(orderedEmotes, (first, second) ->
                        Boolean.compare(starNames.contains(second.name), starNames.contains(first.name)));
            }
            notifyDataSetChanged();
        }

        int getSpanSize(int position) {
            return emotePackage.type == 4 ? 2 : orderedEmotes.get(position).size;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View cell = LayoutInflater.from(context).inflate(R.layout.cell_emote, parent, false);
            return new Holder(cell);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            Emote emote = orderedEmotes.get(position);
            final Holder h = (Holder) holder;
            //图标宿主：每档 bind 先清空，按类型塞入图片或文字（复用 viewholder 必须清残留）
            h.iconHost.removeAllViews();
            View icon;
            if (emotePackage.type == 4) {
                TextView tv = new TextView(context);
                tv.setSingleLine();
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setGravity(android.view.Gravity.CENTER);
                tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f);
                tv.setTextColor(ThemeManager.getOnSurface());
                tv.setText(emote.name);
                icon = tv;
            } else {
                ImageView iv = new ImageView(context);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                //页面退出后仍可能被延迟 bind：先判活，避免 Glide.with(Activity) 抛 IAE
                if (ToolsUtil.isHostAlive(context)) {
                    Glide.with(context).asDrawable()
                            .transition(GlideUtil.getTransitionOptions())
                            .load(GlideUtil.url(emote.url))
                            .into(iv);
                }
                icon = iv;
            }
            android.widget.FrameLayout.LayoutParams ip = new android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT);
            h.iconHost.addView(icon, ip);
            icon.setOnClickListener((view) -> {
                com.RobinNotBad.BiliClient.util.EmoteUsageStore.recordUse(emote.name);
                refreshStars();
                if (listener != null) listener.onClickEmote(emote);
            });
            //星标：高频自动或用户手动加星。星标始终显示（未加星时半透明暗淡），
            //否则用户看不到给低频表情加星的入口——点一下即可加星/取消。
            boolean starred = starNames.contains(emote.name);
            h.star.setVisibility(View.VISIBLE);
            setStarColor(h.star, starred);
            h.star.setOnClickListener(v -> {
                com.RobinNotBad.BiliClient.util.EmoteUsageStore.toggleStar(emote.name);
                refreshStars();
            });
            TooltipCompat.setTooltipText(h.itemView,
                    (starred ? "★ " : "") + (emote.alias != null ? emote.alias : emote.name));
        }

        @Override
        public int getItemCount() {
            return orderedEmotes.size();
        }

        @Override
        public int getItemViewType(int position) {
            return 1; //统一用同一个 cell，内部按 type 塞图片/文字
        }

        public void setOnClickEmote(OnClickEmoteListener listener) {
            this.listener = listener;
        }

        interface OnClickEmoteListener {
            void onClickEmote(Emote emote);
        }

        private static void setStarColor(TextView star, boolean starred) {
            star.setTextColor(starred ? ThemeManager.getPrimary() : ThemeManager.getOnSurfaceVariant());
        }

        static class Holder extends RecyclerView.ViewHolder {
            private final android.widget.FrameLayout iconHost;
            private final TextView star;

            public Holder(@NonNull View itemView) {
                super(itemView);
                this.iconHost = itemView.findViewById(R.id.emote_icon_host);
                this.star = itemView.findViewById(R.id.emote_star);
            }
        }
    }

}