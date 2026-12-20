package com.RobinNotBad.BiliClient.activity.source;

import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.adapter.source.SourceEpisodeAdapter;
import com.RobinNotBad.BiliClient.source.SourceChannelHealth;
import com.RobinNotBad.BiliClient.source.SourceManager;
import com.RobinNotBad.BiliClient.source.SourcePreferenceStore;
import com.RobinNotBad.BiliClient.source.SourceStore;
import com.RobinNotBad.BiliClient.source.ThirdPartySource;
import com.RobinNotBad.BiliClient.source.model.SourceChannel;
import com.RobinNotBad.BiliClient.source.model.SourceEpisode;
import com.RobinNotBad.BiliClient.source.model.SourceException;
import com.RobinNotBad.BiliClient.source.model.SourceInfo;
import com.RobinNotBad.BiliClient.source.model.SourceMedia;
import com.RobinNotBad.BiliClient.source.model.SourceSubject;
import com.RobinNotBad.BiliClient.source.play.ThirdPartyPlayback;
import com.RobinNotBad.BiliClient.service.DownloadService;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 源作品详情：线路 + 剧集 + 起播。
 *
 * <p>解析就发生在本页：点某一集后底部状态栏显示「正在解析线路 X」，成功直接进播放器，
 * 失败弹「没有线路能播」并给出最后几条原因。不新开等待页——等待页会闪一下、
 * 与播放器的载入态重复，而且返回栈里多一层。
 */
public class SourceDetailActivity extends InstanceActivity {

    public static final String EXTRA_SOURCE_ID = "sourceId";
    public static final String EXTRA_SUBJECT = "subject";

    private SourceInfo info;
    private SourceSubject subject;
    private String scope = "";

    private TextView titleView;
    private TextView sourceView;
    private TextView statusText;
    private LinearLayout channelRow;
    private RecyclerView recycler;

    private SourceEpisodeAdapter adapter;
    private final List<SourceChannel> channels = new ArrayList<>();
    private int selectedChannel = 0;
    /** true = 自动选线（默认）：不向引擎指定首选线路，按健康度依次试完所有可用线路 */
    private boolean autoChannel = true;
    /** 用户最后点的剧集：播放页报错自动换线时用它重试同一集 */
    private SourceEpisode lastPlayedEpisode;
    /** 播放页回传「这条线路失败」后置位，等 onResume 刷新线路再自动重试 */
    private boolean pendingAutoRetry = false;
    /** 自动换线重试的续播位置（毫秒）：播放失败回传的 progress */
    private int autoRetryProgressMs = 0;
    /** 页面当前是否可见：用于判断活动结果回调时是否已经回到 onResume 之后 */
    private boolean pageResumed = false;
    private boolean resolving = false;
    /** 本次被自动屏蔽的线路数（用于状态栏提示与「恢复」入口） */
    private int blockedChannels = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_source_detail);
        setTopbarExit();
        setPageName(getString(R.string.source_detail_title));

        titleView = findViewById(R.id.text_title);
        sourceView = findViewById(R.id.text_source);
        statusText = findViewById(R.id.statusText);
        channelRow = findViewById(R.id.channelRow);
        recycler = findViewById(R.id.recycler);

        String sourceId = getIntent().getStringExtra(EXTRA_SOURCE_ID);
        subject = (SourceSubject) getIntent().getSerializableExtra(EXTRA_SUBJECT);
        if (sourceId == null || subject == null) {
            MsgUtil.showMsgLong("作品参数缺失");
            finish();
            return;
        }
        for (SourceInfo candidate : SourceStore.load()) {
            if (candidate.id.equals(sourceId)) {
                info = candidate;
                break;
            }
        }
        if (info == null) {
            MsgUtil.showMsgLong("数据源已删除或未启用");
            finish();
            return;
        }
        scope = SourcePreferenceStore.scopeOf(info, subject);
        autoChannel = SourcePreferenceStore.isAutoChannel(scope);

        titleView.setText(subject.title);
        sourceView.setText(getString(R.string.source_detail_from, info.displayName()));

        adapter = new SourceEpisodeAdapter();
        adapter.setOnItemClickListener((episode, position) -> playEpisode(episode, 0));
        adapter.setOnItemLongClickListener((episode, position) -> showEpisodeMenu(episode));
        recycler.setLayoutManager(new CustomLinearManager(this));
        recycler.setAdapter(adapter);

        loadChannels();
    }

    @Override
    protected void onResume() {
        super.onResume();
        //从播放器返回：解锁点击，允许换线路再试；
        //播放失败可能刚屏蔽了一条线路，用缓存里的原始列表重新过滤一次（不发网络请求）
        resolving = false;
        if (info != null && subject != null) {
            List<SourceChannel> raw = SourceManager.get().cachedChannels(info.id, subject.key());
            if (raw != null && !raw.isEmpty()) {
                applyChannels(raw);
                selectedChannel = Math.min(selectedChannel, Math.max(0, channels.size() - 1));
                renderChannels();
                fillEpisodes();
                updateChannelStatus();
            }
        }
        //onActivityResult 先于 onResume 到达：这里再统一重试，保证线路列表已按新的屏蔽状态刷新
        pageResumed = true;
        maybeAutoRetry();
    }

    @Override
    protected void onStop() {
        ThirdPartyPlayback.cancel(this);
        resolving = false;
        super.onStop();
    }

    @Override
    protected void onPause() {
        pageResumed = false;
        super.onPause();
    }

    /**
     * 播放页报错后回传「这条线路失败」。这里只置位，真正重试放到 onResume：
     * 回传先于 onResume 到达，onResume 会先按新的屏蔽状态刷新线路列表。
     */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != ThirdPartyPlayback.REQUEST_PLAY || resultCode != RESULT_OK || data == null) return;
        if (!data.getBooleanExtra("third_playback_failed", false)) return;
        if (!autoChannel || lastPlayedEpisode == null) return;
        autoRetryProgressMs = Math.max(0, data.getIntExtra("progress", 0));
        pendingAutoRetry = true;
        //个别系统可能先回调 onResume 再回传结果：页面已经在前台时直接补一次
        if (!isFinishing() && !isDestroyed() && pageResumed) maybeAutoRetry();
    }

    private void maybeAutoRetry() {
        if (!pendingAutoRetry) return;
        pendingAutoRetry = false;
        if (!autoChannel || lastPlayedEpisode == null || channels.isEmpty()
                || isFinishing() || isDestroyed()) return;
        resolving = false;
        statusText.setText("线路播放失败，自动换线…");
        playEpisode(lastPlayedEpisode, autoRetryProgressMs);
    }

    private void loadChannels() {
        //5 分钟内进过同一作品：直接用上次的线路/剧集，省一次详情页请求
        List<SourceChannel> cached = SourceManager.get().cachedChannels(info.id, subject.key());
        if (cached != null && !cached.isEmpty()) {
            applyChannels(cached);
            selectInitialChannel();
            renderChannels();
            fillEpisodes();
            updateChannelStatus();
            return;
        }
        statusText.setText(R.string.source_detail_loading);
        final ThirdPartySource source = SourceManager.get().newSource(info);
        if (source == null) {
            statusText.setText(SourceManager.get().unsupportedReason(info));
            return;
        }
        SourceManager.get().pool().execute(() -> {
            List<SourceChannel> result = null;
            SourceException error = null;
            try {
                result = source.channels(subject);
                SourceManager.get().noteSuccess(info.id);
            } catch (SourceException e) {
                error = e;
                SourceManager.get().noteFailure(info.id, e.userMessage());
            } catch (Throwable t) {
                error = new SourceException(SourceException.Phase.CHANNEL,
                        SourceException.Kind.PARSE, info.displayName(),
                        "线路解析异常：" + t.getClass().getSimpleName(), t);
                SourceManager.get().noteFailure(info.id, error.userMessage());
            }
            final List<SourceChannel> loaded = result;
            final SourceException failure = error;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (loaded == null || loaded.isEmpty()) {
                    statusText.setText(failure == null
                            ? getString(R.string.source_detail_no_channel)
                            : failure.userMessage());
                    MsgUtil.showMsgLong("线路获取失败");
                    return;
                }
                //缓存里存原始线路（含被屏蔽的），这样「恢复」不用重新抓详情页
                SourceManager.get().putChannels(info.id, subject.key(), loaded);
                applyChannels(loaded);
                selectInitialChannel();
                renderChannels();
                fillEpisodes();
                updateChannelStatus();
            });
        });
    }

    /** 过滤已屏蔽线路，并把「上次成功解析过」的排到前面（下次起播第一条就命中） */
    private void applyChannels(List<SourceChannel> loaded) {
        final SourceChannelHealth health = SourceChannelHealth.get();
        List<SourceChannel> usable = new ArrayList<>();
        int blocked = 0;
        for (SourceChannel channel : loaded) {
            if (health.isBlocked(channel.id)) {
                blocked++;
                continue;
            }
            usable.add(channel);
        }
        Collections.sort(usable, (left, right) ->
                Long.compare(health.lastSuccess(right.id), health.lastSuccess(left.id)));
        channels.clear();
        channels.addAll(usable);
        blockedChannels = blocked;
    }

    private void updateChannelStatus() {
        if (channels.isEmpty() && blockedChannels > 0) {
            statusText.setText("所有线路均已被屏蔽，点「恢复」重试");
            return;
        }
        String text = getString(R.string.source_detail_channel_count,
                channels.size(), totalEpisodes());
        if (autoChannel && !channels.isEmpty()) text += " · 自动选线";
        if (blockedChannels > 0) text += " · 已屏蔽 " + blockedChannels + " 条不可用线路";
        statusText.setText(text);
    }

    /** 手动恢复：清掉屏蔽记录后从缓存重新渲染，不重新抓详情页 */
    private void restoreChannels() {
        SourceChannelHealth.get().clearAll();
        List<SourceChannel> raw = SourceManager.get().cachedChannels(info.id, subject.key());
        if (raw == null || raw.isEmpty()) {
            loadChannels();
            return;
        }
        applyChannels(raw);
        selectedChannel = Math.min(selectedChannel, Math.max(0, channels.size() - 1));
        renderChannels();
        fillEpisodes();
        updateChannelStatus();
        MsgUtil.showMsg("已恢复全部线路");
    }

    /** 初始展示线路：自动模式用健康度排序后的第一条（列表要有个基准），手动模式回填上次线路 */
    private void selectInitialChannel() {
        if (channels.isEmpty()) {
            selectedChannel = 0;
            return;
        }
        if (autoChannel) {
            //自动模式也要有一个列表基准：健康度排序后的第一条（跳过没有剧集的空线路）
            selectedChannel = 0;
            for (int i = 0; i < channels.size(); i++) {
                if (!channels.get(i).episodes.isEmpty()) {
                    selectedChannel = i;
                    break;
                }
            }
            return;
        }
        selectedChannel = rememberedChannelIndex();
        if (selectedChannel >= channels.size()) selectedChannel = 0;
    }

    private int rememberedChannelIndex() {
        String remembered = SourcePreferenceStore.getChannelId(scope);
        if (remembered == null || remembered.isEmpty()) return 0;
        for (int i = 0; i < channels.size(); i++) {
            if (channels.get(i).id.equals(remembered)) return i;
        }
        return 0;
    }

    private int totalEpisodes() {
        int count = 0;
        for (SourceChannel channel : channels) count += channel.episodes.size();
        return count;
    }

    private void renderChannels() {
        channelRow.removeAllViews();
        //自动选线放第一位：默认选中，用户不挑线路时由引擎按健康度试到一条能用的
        channelRow.addView(createChannelChip("自动", autoChannel, view -> {
            if (autoChannel) return;
            autoChannel = true;
            SourcePreferenceStore.setAutoChannel(scope, true);
            selectInitialChannel();
            renderChannels();
            fillEpisodes();
            updateChannelStatus();
        }));
        for (int i = 0; i < channels.size(); i++) {
            final int index = i;
            SourceChannel channel = channels.get(i);
            channelRow.addView(createChannelChip(channel.name, !autoChannel && i == selectedChannel, view -> {
                autoChannel = false;
                SourcePreferenceStore.setAutoChannel(scope, false);
                if (selectedChannel != index) selectedChannel = index;
                renderChannels();
                fillEpisodes();
                updateChannelStatus();
            }));
        }
        //被自动屏蔽过就给一个恢复入口：否则一次误判会让线路永久消失
        if (blockedChannels > 0) {
            channelRow.addView(createChannelChip("恢复 " + blockedChannels + " 条", false,
                    view -> restoreChannels()));
        }
    }

    /** 线路 chip 统一样式；自动/手动/恢复三类只在文案与回调上不同 */
    private TextView createChannelChip(String text, boolean selected, View.OnClickListener listener) {
        TextView chip = new TextView(this);
        chip.setText(text);
        chip.setTextSize(13);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(12), 0, dp(12), 0);
        chip.setBackground(chipBackground(selected));
        chip.setTextColor(selected ? ThemeManager.getOnPrimaryText() : ThemeManager.getOnSurfaceVariant());
        chip.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(30));
        params.setMargins(0, 0, dp(6), 0);
        chip.setLayoutParams(params);
        chip.setOnClickListener(listener);
        return chip;
    }

    private void fillEpisodes() {
        if (selectedChannel < 0 || selectedChannel >= channels.size()) return;
        final SourceChannel channel = channels.get(selectedChannel);
        adapter.update(channel.episodes);
        //长按缓存是新交互，列表填好就把提示挂出来（解析/起播过程中不抢文案）
        if (!resolving) statusText.setText(R.string.source_detail_hint_cache);
        int remembered = SourcePreferenceStore.getEpisodeIndex(scope);
        if (remembered >= 0 && remembered < channel.episodes.size()) {
            recycler.post(() -> recycler.scrollToPosition(remembered));
        } else {
            recycler.post(() -> recycler.scrollToPosition(0));
        }
    }

    @Override
    protected void onDestroy() {
        ThirdPartyPlayback.cancel(this);
        super.onDestroy();
    }

    private void playEpisode(SourceEpisode episode, int startProgressMs) {
        resolving = true;
        lastPlayedEpisode = episode;
        statusText.setText(getString(R.string.source_detail_resolving, episode.display()));
        ThirdPartyPlayback.start(this, info, subject, channels,
                autoChannel ? -1 : selectedChannel, episode, scope, autoChannel,
                startProgressMs, new ThirdPartyPlayback.Callback() {
                    @Override
                    public void onStatus(String text) {
                        if (isFinishing()) return;
                        statusText.setText(text);
                    }

                    @Override
                    public void onStarted() {
                        resolving = false;
                        if (isFinishing()) return;
                        statusText.setText("已交给播放器");
                    }

                    @Override
                    public void onFailed(String reason) {
                        resolving = false;
                        if (isFinishing()) return;
                        statusText.setText(R.string.source_detail_failed);
                        new AdaptiveDialog.Builder(SourceDetailActivity.this)
                                .setTitle(R.string.source_detail_failed_title)
                                .setMessage(reason)
                                .setNegativeButton("知道了", null)
                                .show();
                    }
                });
    }

    /**
     * 长按选集：缓存到本地。
     *
     * <p>支持两种：单文件直链（mp4 等）与 HLS（m3u8，分片下载后拼接；AES-128 由
     * {@code HlsDownloader} 本地解密）。SAMPLE-AES / 字节区间分片会明确报不支持。
     */
    private void showEpisodeMenu(SourceEpisode episode) {
        new AdaptiveDialog.Builder(this)
                .setTitle(episode.display())
                .setMessage("缓存到本地：先解析出这集的播放地址；HLS 会分片下载后拼接，耗时较长")
                .setPositiveButton("缓存本集", (dialog, which) -> cacheEpisode(episode))
                .setNegativeButton("取消", null)
                .show();
    }

    /** 只解析不播放：拿到直链 + 源站请求头后插下载队列，落盘由 DownloadService 的 third_mp4 分支负责 */
    private void cacheEpisode(SourceEpisode episode) {
        if (resolving) {
            MsgUtil.showMsg("正在解析，请稍候");
            return;
        }
        resolving = true;
        statusText.setText(getString(R.string.source_detail_resolving, episode.display()));
        ThirdPartyPlayback.resolve(this, info, subject, channels,
                autoChannel ? -1 : selectedChannel, episode, scope, autoChannel,
                new ThirdPartyPlayback.ResolveCallback() {
                    @Override
                    public void onStatus(String text) {
                        if (!isFinishing()) statusText.setText(text);
                    }

                    @Override
                    public void onResolved(SourceChannel channel, SourceEpisode target, SourceMedia media) {
                        resolving = false;
                        if (isFinishing() || isDestroyed()) return;
                        String url = media == null || media.mediaUrl == null ? "" : media.mediaUrl.trim();
                        if (url.isEmpty()) {
                            MsgUtil.showMsg("这条线路没有可用地址");
                            return;
                        }
                        //m3u8 走分片下载器（并发拉片 + AES-128 解密 + 顺序拼接）；直链仍走单文件
                        boolean hls = url.toLowerCase(Locale.ROOT).contains(".m3u8");
                        DownloadService.startDownloadThird(subject.title, target.display(),
                                subject.coverUrl, url, media.headersForIntent(), hls);
                        statusText.setText("已加入缓存队列");
                    }

                    @Override
                    public void onFailed(String reason) {
                        resolving = false;
                        if (isFinishing()) return;
                        statusText.setText(R.string.source_detail_failed);
                        MsgUtil.showMsg("解析失败：" + reason);
                    }
                });
    }

    private GradientDrawable chipBackground(boolean selected) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(dp(14));
        drawable.setColor(selected ? ThemeManager.getPrimary() : ThemeManager.getSurfaceContainer());
        if (!selected) drawable.setStroke(getResources().getDimensionPixelSize(R.dimen.card_stroke_new),
                ThemeManager.getOutlineVariant());
        return drawable;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
