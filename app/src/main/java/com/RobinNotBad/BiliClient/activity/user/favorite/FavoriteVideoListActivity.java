package com.RobinNotBad.BiliClient.activity.user.favorite;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.text.InputType;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.RefreshListActivity;
import com.RobinNotBad.BiliClient.activity.player.AudioPlayerActivity;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardAdapter;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardWithHeaderAdapter;
import com.RobinNotBad.BiliClient.api.AudioQueueApi;
import com.RobinNotBad.BiliClient.api.FavoriteApi;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.service.AudioPlayerService;
import com.RobinNotBad.BiliClient.service.DownloadService;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.ReChip;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.AudioProgressStore;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.RoundGeometry;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

//收藏夹内
//2023-08-08
//2024-05-01
//2026-10-31 新增收藏时间/播放量/投稿时间排序（服务端 order 参数）与多选批量取消收藏

public class FavoriteVideoListActivity extends RefreshListActivity {

    private static final String STATE_KEYWORD = "favorite_search_keyword";
    private static final String STATE_ORDER = "favorite_search_order";
    private String keyword = "";
    private ReChip searchAction, moreAction;
    private TextView searchEmptyTip;
    private int requestGeneration;
    private long lastDeleteAid = -1;
    private long mid;
    private long fid;
    /** v3 内容接口（x/v3/fav/resource/list）只认 media_id，fid 仅作兜底换算 */
    private long mediaId;
    private String folderName = "";
    /** 他人公开收藏夹：只读，不出现管理/批量取消/长按删除 */
    private boolean readOnly;
    private ArrayList<VideoCard> videoList;
    private VideoCardAdapter videoCardAdapter;

    private long longClickTimestamp;

    private String order = FavoriteApi.ORDER_FAV_TIME;
    private com.RobinNotBad.BiliClient.ui.widget.ReChip sortByFavTime, sortByView, sortByPubtime, manageEntries;
    private boolean managing = false;
    private boolean loading = false;

    /** 排序栏容器：作为列表头部 item 的一部分，随列表一起滚走 */
    private View sortBar;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent intent = getIntent();
        mid = intent.getLongExtra("mid", 0);
        fid = intent.getLongExtra("fid", 0);
        mediaId = intent.getLongExtra("mediaId", 0);
        //老入口（或第三方拉起）只带 fid 时按 B 站规则换算：media_id = fid*100 + mid 后两位
        if (mediaId <= 0) mediaId = FavoriteApi.mediaIdOf(mid, fid);
        folderName = intent.getStringExtra("name");
        if (folderName == null) folderName = "";
        readOnly = intent.getBooleanExtra("readOnly", false);
        if (savedInstanceState != null) {
            keyword = savedInstanceState.getString(STATE_KEYWORD, "");
            order = savedInstanceState.getString(STATE_ORDER, FavoriteApi.ORDER_FAV_TIME);
        }

        if (screenProfile.roundUi) {
            // Compose round geometry and the optional center inset in one owner. Two
            // OnLayoutChange listeners writing different padding can shift the header's anchor.
            com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll.applyWithRoundEdge(
                    recyclerView, getResources().getDimensionPixelSize(R.dimen.activity_padding_horizontal));
        }
        setPageName(folderName);
        fitRoundListTitle();

        videoList = new ArrayList<>();
        videoCardAdapter = new VideoCardAdapter(this, videoList);
        //只读模式不挂长按删除；双击删除的提示也一并消失
        if (!readOnly) bindLongClickDelete();
        setOnLoadMoreListener(this::continueLoading);

        setupSortBar();
        setOnRefreshListener(this::reloadFromFirst);
        setupListHeader();
        reloadFromFirst();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putString(STATE_KEYWORD, keyword);
        outState.putString(STATE_ORDER, order);
        super.onSaveInstanceState(outState);
    }

    private void addSearchActions(LinearLayout header) {
        View actions = getLayoutInflater().inflate(R.layout.view_favorite_search_actions, header, false);
        header.addView(actions);
        searchAction = actions.findViewById(R.id.favoriteSearchButton);
        moreAction = actions.findViewById(R.id.favoriteSearchMore);
        searchEmptyTip = actions.findViewById(R.id.favoriteSearchEmptyTip);
        searchAction.setToggleOnClick(false);
        searchAction.setMinHeight(dp(36));
        searchAction.setOnClickListener(view -> showSearch());
        moreAction.setToggleOnClick(false);
        moreAction.setMinHeight(dp(36));
        moreAction.setOnClickListener(view -> {
            if (!loading && !bottom) requestPage(++page);
        });
        if (screenProfile.roundUi) {
            searchAction.addOnLayoutChangeListener((button, l, t, r, b, ol, ot, or, ob) -> {
                int[] position = new int[2];
                button.getLocationInWindow(position);
                int centerY = screenProfile.heightPx / 2;
                int distance = Math.max(Math.abs(centerY - position[1]),
                        Math.abs(centerY - (position[1] + button.getHeight())));
                int chord = RoundGeometry.maxHeightForWidth(screenProfile.heightPx,
                        screenProfile.widthPx, 2 * distance);
                if (chord <= dp(48)) return;
                int width = chord - dp(4);
                if (searchAction.getMaxWidth() != width) searchAction.setMaxWidth(width);
            });
        }
        updateSearchLabel();
    }

    @Override
    public void showEmptyView(String message) {
        // 基类空态会隐藏 RecyclerView，收藏夹仍需能打开搜索、清除关键词或翻空页。
        runOnUiThread(() -> {
            searchEmptyTip.setText(message);
            searchEmptyTip.setVisibility(View.VISIBLE);
        });
    }

    @Override
    public void hideEmptyView() {
        super.hideEmptyView();
        runOnUiThread(() -> {
            if (searchEmptyTip != null) searchEmptyTip.setVisibility(View.GONE);
        });
    }

    private void updateSearchLabel() {
        searchAction.setText(keyword.isEmpty() ? getString(R.string.favorite_search_entry)
                : getString(R.string.favorite_search_active, keyword));
        searchAction.setChecked(!keyword.isEmpty());
    }

    private void showSearch() {
        if (managing) {
            MsgUtil.showMsg(getString(R.string.favorite_search_finish_manage));
            return;
        }
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setHint(R.string.favorite_search_hint);
        input.setText(keyword);
        input.setSelection(input.length());
        AdaptiveDialog.Builder builder = new AdaptiveDialog.Builder(this)
                .setTitle(R.string.favorite_search_entry)
                .setView(input)
                .setPositiveButton(R.string.favorite_search_action,
                        (d, w) -> applySearch(input.getText().toString().trim()))
                .setNegativeButton(android.R.string.cancel, null);
        if (!keyword.isEmpty()) builder.setNeutralButton(R.string.favorite_search_clear,
                (d, w) -> applySearch(""));
        Dialog dialog = builder.create();
        input.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            applySearch(input.getText().toString().trim());
            dialog.dismiss();
            return true;
        });
        input.requestFocus();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        dialog.show();
    }

    private void applySearch(String value) {
        if (managing || keyword.equals(value)) return;
        keyword = value;
        updateSearchLabel();
        reloadFromFirst();
        recyclerView.scrollToPosition(0);
    }

    /** 首帧沿用基类预留的时钟高度，布局后再按实际位置限宽。仅用 topMargin 会漏掉上方时钟。 */
    private void fitRoundListTitle() {
        if (!screenProfile.roundUi) return;
        TextView title = findViewById(R.id.pageName);
        title.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            int[] position = new int[2];
            view.getLocationInWindow(position);
            limitRoundTitleWidth(title, position[1], position[1] + view.getHeight());
        });
    }

    private void limitRoundTitleWidth(TextView title, int top, int bottom) {
        int center = screenProfile.heightPx / 2;
        int distance = Math.max(Math.abs(center - top), Math.abs(center - bottom));
        int width = RoundGeometry.maxHeightForWidth(screenProfile.heightPx,
                screenProfile.widthPx, 2 * distance);
        if (width > 0 && title.getMaxWidth() != width) title.setMaxWidth(width);
    }

    /** 收藏夹搜索、整夹操作和排序同属 RecyclerView 的第一个 item。 */
    private void setupListHeader() {
        //搜索不使用通用的固定筛选栏，和「听全部 / 下载全部」、排序一起滚动。
        //
        //历史：先插在 listContainer 里（不跟手）→ 改成浮层 + translationY（能跟手，但 2026-11-21
        //反馈滚动后入口卡和 sortBar 被顶到标题栏位置，压住标题；clipChildren 实测裁不住）。
        //现在交给 RecyclerView：item 滚动天然跟手，超出列表上沿的内容由 RecyclerView 自己裁剪，
        //结构上不可能再画到固定的标题栏上。
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        addSearchActions(header);
        ViewGroup sortParent = (ViewGroup) sortBar.getParent();
        if (sortParent != null) sortParent.removeView(sortBar);

        //与视频卡片同款半透明卡片：直接 inflate 卡片布局（card_bg_new #4D262626 + 描边 + 零投影 + 同款外边距），
        //不再用自绘背景，保证与列表里的视频卡片视觉完全一致
        header.addView(buildAudioEntryCard(header, R.drawable.icon_audio_only_on, "听全部（纯音频）", "按当前列表顺序连续播放",
                view -> {
                    if (keyword.isEmpty()) startAudioQueue();
                    else MsgUtil.showMsg(getString(R.string.favorite_search_clear_for_all));
                }));
        header.addView(buildAudioEntryCard(header, R.drawable.icon_download, "下载全部", "整夹缓存，可选视频或音频",
                view -> {
                    if (keyword.isEmpty()) chooseDownloadAll();
                    else MsgUtil.showMsg(getString(R.string.favorite_search_clear_for_all));
                }));
        header.addView(sortBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        //包一层 VideoCardWithHeaderAdapter：委托方的 notify 会自动 +1 偏移，
        //收藏夹自己的多选/长按/分页位置语义不变（仍按列表内位置传回）
        setAdapter(new VideoCardWithHeaderAdapter(header, videoCardAdapter));
    }

    /** 「听全部」「下载全部」共用的入口卡片：图标跟随主题色，文案由调用方给 */
    private View buildAudioEntryCard(ViewGroup parent, int iconRes, String title, String subtitle, View.OnClickListener listener) {
        View card = getLayoutInflater().inflate(R.layout.view_audio_entry_card, parent, false);
        TextView titleView = card.findViewById(R.id.audioEntryTitle);
        TextView subView = card.findViewById(R.id.audioEntrySub);
        android.widget.ImageView icon = card.findViewById(R.id.audioEntryIcon);
        icon.setContentDescription(null);
        icon.setImageResource(iconRes);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (titleView != null) titleView.setText(title);
        if (subView != null) subView.setText(subtitle);
        //小屏/界面放大后两张入口卡会吃掉大半屏（用户反馈 2026-11-08：手表上占 3/4）。
        //可用高度不足时隐藏副标题、图标再收一档，只留一行标题，两张卡合计高度约减半
        float density = getResources().getDisplayMetrics().density;
        int screenHeightDp = (int) (getResources().getDisplayMetrics().heightPixels / density);
        int screenWidthDp = getResources().getConfiguration().screenWidthDp;
        //宽度也要看：此前只按高度判断，窄屏（或大字号把可用宽度挤小）时卡片标题仍会被截。
        if (screenHeightDp < 420 || screenWidthDp < 360) {
            if (subView != null) subView.setVisibility(View.GONE);
            //手表宽度下两条入口卡标题会截成"听全部（纯…"：小屏去掉括号里的说明，
            //只留动作名，配一行卡片本身已经足够表达
            if (titleView != null) {
                titleView.setText(title.replace("（纯音频）", "").replace("（音频）", ""));
            }
            if (icon != null) {
                ViewGroup.LayoutParams lp = icon.getLayoutParams();
                int side = (int) (24 * density + 0.5f);
                lp.width = side;
                lp.height = side;
                icon.setLayoutParams(lp);
            }
        }
        if (icon != null && android.os.Build.VERSION.SDK_INT >= 21) {
            icon.setImageTintList(android.content.res.ColorStateList.valueOf(ThemeManager.getPrimary()));
        }
        card.setOnClickListener(listener);
        return card;
    }

    /** 视频整夹缓存单次上限：一次把几百条视频塞进队列会瞬间吃掉几十 GB */
    private static final int VIDEO_BATCH_LIMIT = 50;

    /** 「下载全部」第一步：选缓存类型与清晰度 */
    private void chooseDownloadAll() {
        int loaded = 0;
        for (VideoCard card : videoList) {
            if (card != null && card.aid > 0 && !card.invalid
                    && (card.cid > 0 || ("audio".equals(card.type) && card.cid == 0))) loaded++;
        }
        if (loaded == 0) {
            MsgUtil.showMsg("当前列表没有可下载的稿件");
            return;
        }
        //视频走 durl 单文件（download_type=video），1080P 高码率/4K 需要 DASH，不在一键缓存范围内
        final String[] types = {"video", "video", "video", "video", "audio_only"};
        final int[] qns = {80, 64, 32, 16, 16};
        final String[] labels = {"视频 1080P（最清晰）", "视频 720P（推荐）",
                "视频 480P（省空间）", "视频 360P（最省空间）", "仅音频（最省空间）"};
        new AdaptiveDialog.Builder(this)
                .setTitle("下载全部")
                .setMessage("将把整个收藏夹加入下载队列：已加载 " + loaded
                        + " 条，剩余在后台自动拉取。已缓存过的条目会自动跳过。")
                .setItems(labels, (dialog, which) -> {
                    dialog.dismiss();
                    confirmDownloadAll(types[which], qns[which]);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 第二步：按类型给出体积/范围提示，确认后整夹入队 */
    private void confirmDownloadAll(String downloadType, int qn) {
        boolean video = !"audio_only".equals(downloadType);
        String message;
        if (video) {
            message = "将缓存整个收藏夹的视频，本次最多 " + VIDEO_BATCH_LIMIT + " 条。\n\n"
                    + "按每条约 150MB 估算，最多约 " + (VIDEO_BATCH_LIMIT * 150 / 1024) + "GB，请留意剩余空间。\n"
                    + "多P视频只缓存第一P；已缓存的条目会自动跳过，重复点击可继续往后加。\n"
                    + "清晰度受账号权限限制，实际取流可能降档。下载在后台进行，"
                    + "可在「我的 → 下载」查看进度，可随时取消。";
        } else {
            message = "将把整个收藏夹的音频加入下载队列：已加载的与剩余页都会处理。\n\n"
                    + "按每首约 6MB 估算，100 首约 600MB，请留意剩余空间。\n"
                    + "已缓存的条目会自动跳过；下载在后台进行，可在「我的 → 下载」查看进度，可随时取消。";
        }
        new AdaptiveDialog.Builder(this)
                .setTitle(video ? "下载全部（视频）" : "下载全部（音频）")
                .setMessage(message)
                .setPositiveButton("开始下载", (dialog, which) ->
                        downloadAll(downloadType, qn, video ? VIDEO_BATCH_LIMIT : 0))
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * 逐页把整夹加入下载队列。
     *
     * <p>每页同步插库（{@link DownloadService#startDownloadBatchSync}）后由服务启动 worker，
     * 不用逐条 {@code startDownload}——那样 worker 可能在插完前就因队列空退出。
     * 库里已有与本地已缓存的条目会被跳过；视频按 {@code maxAdd} 截断，用完后再点一次
     * 「下载全部」会从断点继续（前面的条目全部命中去重）。
     *
     * @param maxAdd 本次最多新增多少条，&lt;=0 不限（音频保持整夹口径）
     */
    private void downloadAll(String downloadType, int qn, int maxAdd) {
        final List<VideoCard> initial = new ArrayList<>(videoList);
        final long media = mediaId > 0 ? mediaId : FavoriteApi.mediaIdOf(mid, fid);
        final String orderValue = order;
        MsgUtil.showMsg("正在加入下载队列…");
        CenterThreadPool.run(() -> {
            int added = DownloadService.startDownloadBatchSync(initial, qn, downloadType, maxAdd);
            int page = Math.max(1,
                    (int) Math.ceil(initial.size() / (double) FavoriteApi.FOLDER_PAGE_SIZE));
            for (int guard = 0; guard < 100; guard++) {
                if (maxAdd > 0 && added >= maxAdd) break;
                AudioQueueApi.Page result;
                try {
                    result = AudioQueueApi.loadPage(media, page, orderValue);
                } catch (Exception e) {
                    break;
                }
                if (!result.items.isEmpty()) {
                    int remain = maxAdd > 0 ? maxAdd - added : 0;
                    added += DownloadService.startDownloadBatchSync(result.items, qn, downloadType, remain);
                }
                if (!result.hasMore) break;
                page++;
            }
            final int total = added;
            MsgUtil.showMsg(total > 0 ? "已加入 " + total + " 条下载" : "没有新增条目（可能都已缓存）");
        });
    }

    /** 音频播放：用当前已加载的列表立即起播，后续页由服务在播放中懒加载 */
    private void startAudioQueue() {
        List<VideoCard> items = new ArrayList<>();
        for (VideoCard card : videoList) {
            if (card != null && card.aid > 0 && !card.invalid) items.add(card);
        }
        if (items.isEmpty()) {
            MsgUtil.showMsg("当前列表没有可播放的稿件");
            return;
        }
        //同一收藏夹才续播：换了夹子就从头开始，避免"在 A 夹点听全部却播起 B 夹的歌"。
        //记录里的 cid 必须还在当前已加载列表里才定位，否则静默从头，不会 seek 到别的歌上。
        int startIndex = 0;
        int startPosition = 0;
        int firstAudioIndex = -1;
        for (int i = 0; i < items.size(); i++) {
            if ("audio".equals(items.get(i).type)) {
                firstAudioIndex = i;
                break;
            }
        }
        AudioProgressStore.Progress saved = AudioProgressStore.load();
        if (saved != null && saved.mediaId == mediaId && saved.cid > 0) {
            int matched = -1;
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).cid == saved.cid) {
                    matched = i;
                    break;
                }
            }
            if (matched >= 0) {
                //混排收藏夹：列表前面新纳入的音频条目优先于旧的视频续播位置，
                //否则点「听全部（纯音频）」会直接跳到后面的视频，音乐要手动上一首才播
                if (firstAudioIndex >= 0 && firstAudioIndex < matched) {
                    startIndex = firstAudioIndex;
                    startPosition = 0;
                } else {
                    startIndex = matched;
                    startPosition = saved.positionMs;
                }
            }
        }
        AudioPlayerService.startQueue(this, items, mediaId, order, folderName, startIndex, startPosition);
        if (startPosition > 0) {
            MsgUtil.showMsg("从上次 " + AudioProgressStore.formatTime(startPosition) + " 继续");
        }
        startActivity(new Intent(this, AudioPlayerActivity.class));
    }

    /** 取消收藏时按卡片类型选资源类型：音频必须传 12，视频传 2 */
    private int resourceTypeOf(long id) {
        for (VideoCard card : videoList) {
            if (card != null && card.aid == id) {
                return "audio".equals(card.type)
                        ? FavoriteApi.RESOURCE_TYPE_AUDIO : FavoriteApi.RESOURCE_TYPE_VIDEO;
            }
        }
        return FavoriteApi.RESOURCE_TYPE_VIDEO;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void setupSortBar() {
        sortBar = findViewById(R.id.sortBar);
        sortBar.setVisibility(View.VISIBLE);
        sortByFavTime = findViewById(R.id.sortByFavTime);
        sortByView = findViewById(R.id.sortByView);
        sortByPubtime = findViewById(R.id.sortByPubtime);
        manageEntries = findViewById(R.id.manageEntries);

        //胶囊化：与番剧页签、搜索筛选同一套控件（ReChip），颜色/状态由 ThemeManager 统一
        styleChip(sortByFavTime);
        styleChip(sortByView);
        styleChip(sortByPubtime);
        styleChip(manageEntries);

        sortByFavTime.setOnClickListener(view -> switchOrder(FavoriteApi.ORDER_FAV_TIME));
        sortByView.setOnClickListener(view -> switchOrder(FavoriteApi.ORDER_VIEW));
        sortByPubtime.setOnClickListener(view -> switchOrder(FavoriteApi.ORDER_PUBTIME));
        updateSortColors();

        manageEntries.setVisibility(readOnly ? View.GONE : View.VISIBLE);
        if (!readOnly) manageEntries.setOnClickListener(view -> toggleManage());
    }

    /**
     * 胶囊化：只保留既有尺寸（30dp 高 / 左右 12dp），颜色与选中态交给 {@code ReChip}。
     *
     * <p>此前这里手拼 {@code GradientDrawable}（未选中 0x1F000000），与
     * DESIGN.md「未选中 = 玻璃卡片底 + 发丝描边」不一致，且与番剧页签是两套实现。
     */
    private void styleChip(com.RobinNotBad.BiliClient.ui.widget.ReChip chip) {
        if (chip == null) return;
        //选中态由 updateSortColors 统一控制，点击不自动切换
        chip.setToggleOnClick(false);
        chip.setMinHeight(dp(30));
        chip.setPadding(dp(12), 0, dp(12), 0);
        chip.setSingleLine(true);
    }

    /** 按选中态刷新 chip（底色/文字色/过渡都由 ReChip 按主题色处理） */
    private void applyChipState(com.RobinNotBad.BiliClient.ui.widget.ReChip chip, boolean selected) {
        if (chip == null) return;
        chip.setChecked(selected);
    }

    private void switchOrder(String target) {
        if (managing || order.equals(target)) {
            updateSortColors();
            return;
        }
        order = target;
        updateSortColors();
        reloadFromFirst();
    }

    private void updateSortColors() {
        if (sortByFavTime == null) return;
        applyChipState(sortByFavTime, order.equals(FavoriteApi.ORDER_FAV_TIME));
        applyChipState(sortByView, order.equals(FavoriteApi.ORDER_VIEW));
        applyChipState(sortByPubtime, order.equals(FavoriteApi.ORDER_PUBTIME));
        //「管理」不是排序项，但同样用胶囊呈现：进入管理模式时高亮，让退出入口显眼
        applyChipState(manageEntries, managing);
    }

    /** 进入/退出多选管理。退出时若有选中项，先确认再批量取消收藏 */
    private void toggleManage() {
        if (readOnly) return;
        if (!managing) {
            if (loading) return;
            managing = true;
            videoCardAdapter.setSelectionMode(true);
            manageEntries.setText("取消管理");
            updateSortColors();
            MsgUtil.showMsg("点选要取消收藏的稿件，选完点「取消管理」执行");
            return;
        }
        int count = videoCardAdapter.getSelectedCount();
        if (count == 0) {
            exitManage();
            return;
        }
        new AdaptiveDialog.Builder(this)
                .setTitle("取消收藏")
                .setMessage("将取消收藏选中的 " + count + " 个稿件，此操作不可撤销。")
                .setPositiveButton("确认", (dialog, which) -> deleteSelected(videoCardAdapter.getSelectedAids()))
                .setNegativeButton("取消", null)
                .show();
    }

    private void exitManage() {
        managing = false;
        videoCardAdapter.setSelectionMode(false);
        manageEntries.setText("管理");
        updateSortColors();
    }

    /** 逐条调取消收藏接口：batch-deal 的 resources 支持多条，但为沿用与单条删除完全一致的
     *  既有链路（错误码语义、media_id 换算），这里按条循环，数量通常不大 */
    private void deleteSelected(Set<Long> aids) {
        CenterThreadPool.run(() -> {
            int ok = 0, fail = 0, lastCode = 0;
            for (long aid : aids) {
                try {
                    int result = FavoriteApi.deleteFavorite(aid, resourceTypeOf(aid), mediaId);
                    if (result == 0) ok++;
                    else {
                        fail++;
                        lastCode = result;
                    }
                } catch (Exception e) {
                    fail++;
                }
            }
            final int okCount = ok, failCount = fail, errCode = lastCode;
            runOnUiThread(() -> {
                MsgUtil.showMsg("取消收藏完成：成功 " + okCount + " 个"
                        + (failCount > 0 ? "，失败 " + failCount + " 个（错误码 " + errCode + "）" : ""));
                exitManage();
                reloadFromFirst();
            });
        });
    }

    /** 搜索与排序都从新查询的第一页拉取，未完成的旧响应不再提交到列表。 */
    @SuppressLint("NotifyDataSetChanged")
    private void reloadFromFirst() {
        if (managing) {
            setRefreshing(false);
            return;
        }
        page = 1;
        setBottom(false);
        lastDeleteAid = -1;
        moreAction.setVisibility(View.GONE);
        videoList.clear();
        videoCardAdapter.notifyDataSetChanged();
        hideEmptyView();
        requestPage(1);
    }

    private void requestPage(int pageNumber) {
        loading = true;
        moreAction.setEnabled(false);
        final int generation = ++requestGeneration;
        final String requestOrder = order;
        final String requestKeyword = keyword;
        setRefreshing(true);
        CenterThreadPool.run(() -> {
            final ArrayList<VideoCard> rows = new ArrayList<>();
            try {
                int result = FavoriteApi.getFolderVideos(mediaId, pageNumber, requestOrder,
                        requestKeyword, rows);
                runOnUiThread(() -> deliverPage(generation, pageNumber, result, rows, null));
            } catch (Exception e) {
                runOnUiThread(() -> deliverPage(generation, pageNumber, -1, rows, e));
            }
        });
    }

    private void deliverPage(int generation, int pageNumber, int result,
                             ArrayList<VideoCard> rows, Exception failure) {
        if (isDestroyed() || isFinishing() || generation != requestGeneration) return;
        loading = false;
        moreAction.setEnabled(true);
        setRefreshing(false);
        if (result == -1) {
            // 失败：恢复页码到请求页并让底部状态条显示可点击重试；不清空已有列表
            markLoadFailed(pageNumber);
            if (videoList.isEmpty()) showEmptyView(getString(R.string.favorite_search_load_failed));
            if (failure != null) report(failure);
            else MsgUtil.showMsg(getString(R.string.favorite_search_load_failed));
            return;
        }
        int start = videoList.size();
        videoList.addAll(rows);
        if (!rows.isEmpty()) videoCardAdapter.notifyItemRangeInserted(start, rows.size());
        setBottom(result == 1);
        // 非视频条目被剔除后，空页不一定代表接口到底；空列表也无法靠滚动翻页。
        moreAction.setVisibility(videoList.isEmpty() && !bottom ? View.VISIBLE : View.GONE);
        if (videoList.isEmpty()) {
            showEmptyView(keyword.isEmpty() ? "啥都木有~" : getString(R.string.favorite_search_no_results));
        } else {
            hideEmptyView();
        }
    }

    private void continueLoading(int pageNumber) {
        if (!loading && !bottom) requestPage(pageNumber);
    }

    /** 长按两次删除单条（历史行为，保留） */
    private void bindLongClickDelete() {
        videoCardAdapter.setOnLongClickListener(position -> {
            if (loading || position < 0 || position >= videoList.size()) return;
            final long aid = videoList.get(position).aid;
            long timestamp = System.currentTimeMillis();
            if (lastDeleteAid == aid && timestamp - longClickTimestamp < 4000) {
                lastDeleteAid = -1;
                CenterThreadPool.run(() -> {
                    try {
                        int delResult = FavoriteApi.deleteFavorite(aid, resourceTypeOf(aid), mediaId);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            if (delResult != 0) {
                                MsgUtil.showMsg("删除失败，错误码：" + delResult);
                                return;
                            }
                            MsgUtil.showMsg("删除成功");
                            // 搜索/排序可能已切换，不能用请求前的 adapter position 删新列表的其他稿件。
                            for (int i = 0; i < videoList.size(); i++) {
                                if (videoList.get(i).aid == aid) {
                                    videoList.remove(i);
                                    videoCardAdapter.notifyItemRemoved(i);
                                    break;
                                }
                            }
                            if (videoList.isEmpty()) reloadFromFirst();
                        });
                    } catch (Exception e) {
                        report(e);
                    }
                });
            } else {
                lastDeleteAid = aid;
                longClickTimestamp = timestamp;
                MsgUtil.showMsg("再次长按删除");
            }
        });
    }
}
