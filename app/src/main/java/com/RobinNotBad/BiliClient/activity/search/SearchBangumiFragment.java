package com.RobinNotBad.BiliClient.activity.search;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardAdapter;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardHolder;
import com.RobinNotBad.BiliClient.api.BgmApi;
import com.RobinNotBad.BiliClient.api.SearchApi;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.model.bgm.BgmSubject;
import com.RobinNotBad.BiliClient.source.SourceManager;
import com.RobinNotBad.BiliClient.ui.widget.ReChip;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 搜索结果-番剧页。
 *
 * <p><b>2026-11 增补</b>：B 站结果出完后，再用同一关键词搜一次 Bangumi，把 B 站没有的番剧
 * 以带封面的卡片补在末尾（`type = third_bgm`）。点这类卡片进「选择片源」页，
 * 由各第三方源提供资源——这样「B 站没有的番剧」既有规范标题也有封面，
 * 不用再看站点那种「第X季 1080P」的脏标题。
 *
 * <p>为什么是 Bangumi 而不是直接拿站点结果混排：站点搜索没有封面，标题也不可信，
 * 混进来只会让列表变脏（上一版就是这个毛病）。Bangumi 只做元数据，站点只做资源。
 *
 * <p><b>2026-11-28 增补</b>：补漏改为<b>用户可关</b>——开关是列表末尾的一行胶囊
 * （{@code item_bgm_switch.xml}，永远排在最后一个番剧卡片正下面，列表为空时是唯一一条），
 * 持久化在 {@code search_bgm_source}，默认开启（等于历史行为）。
 * 关闭后完全不请求 BgmApi，并把已补的 third_bgm 条目移出列表；
 * 同时把补漏失败从 D 级静默日志改为 W 级 + 界面提示（用户手动点击时才提示，自动补漏仍静默）。
 */
public class SearchBangumiFragment extends SearchFragment {

    /** 最多补多少条 Bangumi 条目，避免把 B 站结果顶出屏幕 */
    private static final int MERGE_RESULT_LIMIT = 10;

    private ArrayList<VideoCard> bangumiCardList = new ArrayList<>();
    private VideoCardAdapter bangumiCardAdapter;
    /** 列表适配器：把 bangumiCardAdapter 包一层，末尾固定追加「番剧库补漏」开关行 */
    private BangumiListAdapter listAdapter;
    /** 已为哪一代列表补过 Bangumi 结果：同一次搜索只补一次。
     *  volatile：主线程占位、后台线程在「无启用源/接口失败/没搜到」时回滚为 -1 允许重试 */
    private volatile int mergedGeneration = -1;
    private int mergedCount = 0;

    public SearchBangumiFragment() {
    }

    public static SearchBangumiFragment newInstance() {
        return new SearchBangumiFragment();
    }

    @SuppressLint("SetTextI18n")
    @Override
    public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        bangumiCardList = new ArrayList<>();
        bangumiCardAdapter = new VideoCardAdapter(requireContext(), bangumiCardList);
        bangumiCardAdapter.setHighlightKeyword(keyword);
        listAdapter = new BangumiListAdapter(bangumiCardAdapter);
        setAdapter(listAdapter);

        setOnRefreshListener(this::refreshInternal);
        setOnLoadMoreListener(this::continueLoading);
    }

    private void continueLoading(int page) {
        final int myGeneration = loadGeneration;
        CenterThreadPool.run(() -> {
            Log.e("debug", "加载下一页");
            try {
                com.google.gson.JsonElement result = SearchApi.searchType(keyword, page, "media_bangumi");
                //代际守卫：过期请求整体丢弃（同 SearchVideoFragment）
                if (myGeneration != loadGeneration) return;
                if (result != null) {
                    if (page == 1) showEmptyView(false);
                    if (result.isJsonArray()) {
                        ArrayList<VideoCard> list = new ArrayList<>();
                        SearchApi.getBangumiFromSearchResult(new JSONArray(result.getAsJsonArray().toString()), list);
                        if (list.size() == 0) {
                            setBottom(true);
                            if (page == 1) appendBangumiExtras(myGeneration);
                        } else CenterThreadPool.runOnUiThread(() -> {
                            if (myGeneration != loadGeneration) return;
                            //列表只在主线程变更，避免 RecyclerView bind 时读到被后台线程修改的数据
                            int lastSize = bangumiCardList.size();
                            bangumiCardList.addAll(list);
                            bangumiCardAdapter.notifyItemRangeInserted(lastSize, bangumiCardList.size() - lastSize);
                            //补漏必须排在 B 站卡片真正入列表之后，否则顺序颠倒、notify 下标错位
                            if (page == 1) appendBangumiExtras(myGeneration);
                        });
                    } else {
                    //null 响应=接口异常/无结果体：页1给出可重试文案，翻页失败由底部状态条给出重试
                    if (page == 1) {
                        setBottom(true);
                        showRetryView("搜索失败，点我重试");
                        //B 站接口挂了但番剧库还能用：仍然补一轮，能播就比空白强
                        appendBangumiExtras(myGeneration);
                    } else {
                        markLoadFailed(page);
                    }
                }
                } else {
                    //null 响应=接口异常/无结果体：页1给出可重试文案，翻页失败由底部状态条给出重试
                    if (page == 1) {
                        setBottom(true);
                        showRetryView("搜索失败，点我重试");
                        appendBangumiExtras(myGeneration);
                    } else {
                        markLoadFailed(page);
                    }
                }
                setRefreshing(false);
            } catch (Exception e) {
                report(e);
                if (myGeneration == loadGeneration) {
                    if (page == 1) {
                        setRefreshing(false);
                        showRetryView("搜索失败，点我重试");
                    } else {
                        markLoadFailed(page);
                    }
                }
            }
        });
    }

    /** 番剧库补漏开关（持久化，默认开）：关掉后完全不请求 BgmApi */
    public static boolean isBgmMergeEnabled() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.SEARCH_BGM_SOURCE, true);
    }

    /**
     * 开关切换后的即时生效（主线程调用）。
     *
     * <ul>
     *   <li>关：把已补的 third_bgm 条目从列表移除，并允许下次再补；</li>
     *   <li>开：当前关键词已有结果就立刻补一次，不用重新搜 B 站。</li>
     * </ul>
     */
    public void setBgmMergeEnabled(boolean enabled) {
        if (!isAdded()) return;
        if (!enabled) {
            removeBgmCards();
            return;
        }
        if (keyword == null || keyword.trim().isEmpty()) return;
        appendBangumiExtras(loadGeneration, true);
    }

    /** 关闭开关时清掉已补的 Bangumi 条目（散页追加过，条目已不连续，整体重绑最省事） */
    private void removeBgmCards() {
        if (bangumiCardList == null || bangumiCardAdapter == null) return;
        boolean removed = false;
        for (int i = bangumiCardList.size() - 1; i >= 0; i--) {
            VideoCard card = bangumiCardList.get(i);
            if (card != null && "third_bgm".equals(card.type)) {
                bangumiCardList.remove(i);
                removed = true;
            }
        }
        mergedCount = 0;
        mergedGeneration = -1;
        if (removed) bangumiCardAdapter.notifyDataSetChanged();
    }

    /**
     * 列表适配器包装：末尾固定一行「番剧库补漏」开关。
     *
     * <p>RecyclerView 1.1.0 没有 {@code ConcatAdapter}，又不想为此升依赖（会牵动整个 Material 链），
     * 这里手写透传：内层类型统一 +1 避开 footer 的 0；内层 notify 全部经
     * {@link RecyclerView.AdapterDataObserver} 转发，所以调用方仍然只操作 bangumiCardAdapter。
     */
    private class BangumiListAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private static final int TYPE_FOOTER = 0;
        private final VideoCardAdapter inner;

        BangumiListAdapter(VideoCardAdapter inner) {
            this.inner = inner;
            inner.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
                @Override
                public void onChanged() {
                    notifyDataSetChanged();
                }

                @Override
                public void onItemRangeInserted(int start, int count) {
                    notifyItemRangeInserted(start, count);
                }

                @Override
                public void onItemRangeRemoved(int start, int count) {
                    notifyItemRangeRemoved(start, count);
                }

                @Override
                public void onItemRangeChanged(int start, int count) {
                    notifyItemRangeChanged(start, count);
                }

                @Override
                public void onItemRangeMoved(int from, int to, int count) {
                    notifyItemMoved(from, to);
                }
            });
        }

        @Override
        public int getItemCount() {
            return inner.getItemCount() + 1;
        }

        @Override
        public int getItemViewType(int position) {
            if (position >= inner.getItemCount()) return TYPE_FOOTER;
            return inner.getItemViewType(position) + 1;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == TYPE_FOOTER) {
                View view = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_bgm_switch, parent, false);
                return new FooterHolder(view);
            }
            return inner.onCreateViewHolder(parent, viewType - 1);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (holder instanceof FooterHolder) {
                bindFooterSwitch((FooterHolder) holder);
                return;
            }
            inner.bindViewHolder((VideoCardHolder) holder, position);
        }

        /** 只重绑 footer 这一项（开关翻转 / 补漏结果变化后调用） */
        void refreshFooter() {
            notifyItemChanged(inner.getItemCount());
        }
    }

    private class FooterHolder extends RecyclerView.ViewHolder {
        final ReChip chip;

        FooterHolder(View itemView) {
            super(itemView);
            chip = itemView.findViewById(R.id.bgm_switch_chip);
        }
    }

    /** footer 开关行：选中态 = 开；点一下翻状态并立即生效 */
    private void bindFooterSwitch(FooterHolder holder) {
        boolean on = isBgmMergeEnabled();
        //状态只由 SP 决定，不让 ReChip 自己先翻——否则点击瞬间控件与 SP 会短暂脱钩
        holder.chip.setToggleOnClick(false);
        holder.chip.setChecked(on, false);
        holder.chip.setText(on ? R.string.search_bgm_switch_on : R.string.search_bgm_switch_off);
        holder.chip.setOnClickListener(v -> {
            boolean enable = !isBgmMergeEnabled();
            SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.SEARCH_BGM_SOURCE, enable);
            setBgmMergeEnabled(enable);
            if (listAdapter != null) listAdapter.refreshFooter();
            MsgUtil.showMsg(enable ? "已开启番剧库补漏（第三方源）" : "已关闭番剧库补漏");
        });
    }

    /**
     * 用关键词搜 Bangumi，把 B 站没有的番剧补在列表末尾。
     *
     * <p>只在第一页补一次；没导入任何第三方源时不补（补了也播不了，属于噪声）。
     */
    private void appendBangumiExtras(final int generation) {
        appendBangumiExtras(generation, false);
    }

    /**
     * @param userTriggered 是否由用户手动打开开关触发：只有这种情况才在界面上报错，
     *                      自动补漏失败保持静默（否则每个关键词都弹一次会很吵）
     */
    private void appendBangumiExtras(final int generation, final boolean userTriggered) {
        if (generation != loadGeneration || mergedGeneration == generation) return;
        if (!isBgmMergeEnabled()) return;
        final String kw = keyword;
        if (kw == null || kw.trim().isEmpty()) return;
        mergedGeneration = generation;
        mergedCount = 0;
        CenterThreadPool.run(() -> {
            //没有启用的第三方源：补了也播不了，跳过补漏。这是配置问题而不是网络失败，
            //用户最容易误判成「番剧库没查」，所以自动补漏时也明确说一句（一次搜索只说一次）
            if (SourceManager.get().enabled().isEmpty()) {
                mergedGeneration = -1;   //用户启用源后再点一次开关仍然能补上
                CenterThreadPool.runOnUiThread(() -> {
                    if (isAdded()) MsgUtil.showMsg("没有启用任何第三方番剧源，番剧库补漏已跳过（去「片源管理」启用）");
                });
                return;
            }
            List<BgmSubject> found = null;
            try {
                found = BgmApi.searchSubjects(kw, 0, true);
            } catch (Throwable t) {
                //W 级：V/D/I 在正式包被开关关掉，只有 W/E 一定进 logcat（同 BgmApi.request）
                Logu.w("third-merge", "番剧库搜索失败：" + t.getClass().getSimpleName());
                mergedGeneration = -1;
                if (userTriggered) CenterThreadPool.runOnUiThread(() -> {
                    if (!isAdded()) return;
                    //区分「网络抖动」与「本包根本没配反代」：后者在境内必然失败，
                    //提示里点明原因，用户才不会以为是开关没生效
                    MsgUtil.showMsg(BgmApi.isProxyConfigured()
                            ? "番剧库暂时不可用，稍后再试"
                            : "番剧库连不上：本安装包未配置接口反代，境内网络通常不可用");
                });
                return;
            }
            if (found == null || found.isEmpty()) {
                mergedGeneration = -1;   //本地没搜到：下次刷新/重开开关仍可再试
                return;
            }
            final List<BgmSubject> list = found;
            CenterThreadPool.runOnUiThread(() -> {
                if (!isAdded() || generation != loadGeneration) return;
                //请求在途时用户可能刚把开关关掉（removeBgmCards 已清空列表并把代际置 -1）：
                //这里必须再看一眼开关，否则迟到的响应会把条目重新插回去——表现出来就是
                //「关了又冒出来、再打开反而没反应」
                if (!isBgmMergeEnabled()) return;
                appendBgmCards(list);
            });
        });
    }

    private void appendBgmCards(List<BgmSubject> subjects) {
        if (bangumiCardAdapter == null) return;
        Set<String> existing = new HashSet<>();
        for (VideoCard card : bangumiCardList) existing.add(normalizeTitle(card.title));

        int start = bangumiCardList.size();
        int added = 0;
        for (BgmSubject subject : subjects) {
            if (mergedCount >= MERGE_RESULT_LIMIT) break;
            String title = subject.title();
            if (title == null || title.trim().isEmpty()) continue;
            //B 站已经有的条目不再补：同一条目出现两次会让用户以为是两条番
            if (existing.contains(normalizeTitle(title))) continue;
            if (existing.contains(normalizeTitle(subject.originalTitle()))) continue;

            VideoCard card = new VideoCard();
            card.type = "third_bgm";
            card.title = title.trim();
            card.sourceOriginal = subject.originalTitle();
            //必须走图片代理：设备网络直连 lain.bgm.tv 拉不到图（真机实测表现为「全变占位图」），
            //而 wsrv 代理是热门番组网格一直在用、确认可用的通道
            card.cover = BgmApi.imageFor(bestCover(subject), 360);
            card.upName = "Bangumi" + (subject.date == null || subject.date.length() < 4
                    ? "" : " · " + subject.date.substring(0, 4));
            card.view = subject.hasScore()
                    ? String.format(Locale.US, "%.1f 分", subject.score) : "";
            card.sourceSubjectId = String.valueOf(subject.id);
            bangumiCardList.add(card);
            existing.add(normalizeTitle(title));
            mergedCount++;
            added++;
        }
        if (added == 0) return;
        bangumiCardAdapter.notifyItemRangeInserted(start, added);
        //B 站 0 结果时列表被空态盖住了，补漏有结果就把列表放出来
        showEmptyView(false);
        Logu.d("third-merge", "番剧库补漏 " + added + " 条");
    }

    private static String bestCover(BgmSubject subject) {
        if (subject.coverLarge != null && !subject.coverLarge.isEmpty()) return subject.coverLarge;
        if (subject.coverCommon != null && !subject.coverCommon.isEmpty()) return subject.coverCommon;
        return subject.coverGrid == null ? "" : subject.coverGrid;
    }

    /** 标题归一化：去空白与标点、转小写，只用于「B 站是否已有」的粗判 */
    private static String normalizeTitle(String raw) {
        if (raw == null) return "";
        return raw.replaceAll("[\\s\\p{Punct}，。、！？：；…—“”‘’《》〈〉【】（）「」『』·～]", "")
                .toLowerCase(Locale.ROOT);
    }

    public void refreshInternal() {
        CenterThreadPool.runOnUiThread(() -> {
            loadGeneration++;   //清空前先作废在途的旧页请求
            page = 1;
            mergedCount = 0;
            mergedGeneration = -1;
            if (this.bangumiCardAdapter == null) {
                this.bangumiCardAdapter = new VideoCardAdapter(this.requireContext(), this.bangumiCardList);
                //包一层才有末尾的开关行；view 重建后内层 adapter 也是新的，包装必须同步重建
                this.listAdapter = new BangumiListAdapter(this.bangumiCardAdapter);
            }
            this.bangumiCardAdapter.setHighlightKeyword(keyword);
            int size_old = this.bangumiCardList.size();
            this.bangumiCardList.clear();
            if (size_old != 0) this.bangumiCardAdapter.notifyItemRangeRemoved(0, size_old);
            CenterThreadPool.run(() -> continueLoading(page));
        });
    }
}
