package com.RobinNotBad.BiliClient.activity.source;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.InstanceActivity;
import com.RobinNotBad.BiliClient.adapter.source.SourceEpisodeAdapter;
import com.RobinNotBad.BiliClient.service.DownloadService;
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
import com.RobinNotBad.BiliClient.source.play.AutoEpisode;
import com.RobinNotBad.BiliClient.source.play.AutoEpisodeMerger;
import com.RobinNotBad.BiliClient.source.play.SourceAutoPlayback;
import com.RobinNotBad.BiliClient.source.play.ThirdPartyPlayback;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 跨源自动选源：探测多个匹配源 → 按集号合并剧集 → 点一集自动跨源跨线路解析。
 *
 * <p>这是 Animeko 式「不选源也不选线」的入口。探测并发跑（SourceManager.pool），
 * 每返回一个源就合并并刷新列表；播放/缓存时由 {@link SourceAutoPlayback} 按健康度
 * 逐源逐线路尝试，播放页报错后回来继续换下一个。
 */
public class SourceAutoActivity extends InstanceActivity {

    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_ORIGINAL = "original";
    public static final String EXTRA_COVER = "cover";
    public static final String EXTRA_SUBJECTS = "subjects";

    /** 一次最多探测多少个源：源再多也只是同一批条目，探测全量会让首屏等太久 */
    private static final int MAX_PROBE_SOURCES = 12;

    private TextView titleView;
    private TextView statusText;
    private TextView btnRetry;
    private RecyclerView recycler;

    private SourceEpisodeAdapter adapter;
    private final AutoEpisodeMerger merger = new AutoEpisodeMerger();
    private final List<AutoEpisode> episodes = new ArrayList<>();
    private final List<SourceEpisode> displayList = new ArrayList<>();
    private final List<SourceSubject> candidates = new ArrayList<>();

    private String title = "";
    private String original = "";
    private String cover = "";
    private String scope = "";

    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicInteger probeDone = new AtomicInteger();
    private final AtomicInteger probeSuccess = new AtomicInteger();
    private int probeTotal = 0;
    private volatile boolean probing = false;

    private boolean resolving = false;
    private AutoEpisode currentEpisode;
    /** 自动换源重试的续播位置（毫秒）：播放失败回传的 progress */
    private int resumeMs = 0;
    /** 本轮已经试过且失败的线路：播放失败回传后重试时跳过，避免同一个坏源反复等超时 */
    private final Set<String> exhaustedChannels = new HashSet<>();
    private boolean pendingAutoRetry = false;
    private boolean pageResumed = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_source_auto);
        setTopbarExit();
        setPageName("自动选源");

        titleView = findViewById(R.id.text_title);
        statusText = findViewById(R.id.statusText);
        btnRetry = findViewById(R.id.btnRetry);
        recycler = findViewById(R.id.recycler);

        title = safe(getIntent().getStringExtra(EXTRA_TITLE));
        original = safe(getIntent().getStringExtra(EXTRA_ORIGINAL));
        cover = safe(getIntent().getStringExtra(EXTRA_COVER));
        candidates.addAll(readCandidates());
        //候选条目没有经过手动选源页，这里补上弹幕匹配用的规范标题
        String canonical = title.isEmpty() ? original : title;
        for (SourceSubject subject : candidates) {
            if (subject != null && (subject.danmakuTitle == null || subject.danmakuTitle.isEmpty()))
                subject.danmakuTitle = canonical;
        }
        titleView.setText(title.isEmpty() ? original : title);

        adapter = new SourceEpisodeAdapter();
        adapter.setOnItemClickListener((episode, position) -> {
            if (position < 0 || position >= episodes.size()) return;
            play(episodes.get(position), true);
        });
        adapter.setOnItemLongClickListener((episode, position) -> {
            if (position < 0 || position >= episodes.size()) return;
            showCacheMenu(episodes.get(position));
        });
        recycler.setLayoutManager(new CustomLinearManager(this));
        recycler.setAdapter(adapter);

        btnRetry.setOnClickListener(view -> {
            if (probing) {
                MsgUtil.showMsg("正在探测，请稍候");
                return;
            }
            if (resolving) {
                MsgUtil.showMsg("正在解析，请稍候");
                return;
            }
            startProbe();
        });

        startProbe();
    }

    @Override
    protected void onResume() {
        super.onResume();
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

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != ThirdPartyPlayback.REQUEST_PLAY || resultCode != RESULT_OK || data == null) return;
        if (!data.getBooleanExtra("third_playback_failed", false)) return;
        String failed = data.getStringExtra("third_failed_channel_key");
        if (failed != null && !failed.isEmpty()) exhaustedChannels.add(failed);
        resumeMs = Math.max(0, data.getIntExtra("progress", 0));
        pendingAutoRetry = true;
        if (!isFinishing() && !isDestroyed() && pageResumed) maybeAutoRetry();
    }

    @Override
    protected void onDestroy() {
        cancelled.set(true);
        ThirdPartyPlayback.cancel(this);
        super.onDestroy();
    }

    // ---------------------------------------------------------------- 探测

    @SuppressWarnings("unchecked")
    private List<SourceSubject> readCandidates() {
        try {
            Object raw = getIntent().getSerializableExtra(EXTRA_SUBJECTS);
            if (raw instanceof List) return new ArrayList<>((List<SourceSubject>) raw);
        } catch (Throwable ignored) {
        }
        return new ArrayList<>();
    }

    private void startProbe() {
        if (probing) return;
        if (cancelled.get()) return;
        probing = true;
        probeDone.set(0);
        probeSuccess.set(0);
        merger.clear();
        episodes.clear();
        displayList.clear();
        adapter.update(displayList);

        Map<String, SourceInfo> infoById = new HashMap<>();
        for (SourceInfo info : SourceStore.load()) infoById.put(info.id, info);

        //同一源只探一个最相关条目：多个候选（同名不同季/重复结果）全探会把不同季的集合并到一起
        Map<String, SourceSubject> best = new LinkedHashMap<>();
        for (SourceSubject subject : candidates) {
            if (subject == null) continue;
            SourceInfo info = infoById.get(subject.sourceId);
            if (info == null || !info.enabled) continue;
            if (SourceManager.get().isTemporarilyBlocked(info.id)) continue;
            SourceSubject old = best.get(subject.sourceId);
            if (old == null || subject.score > old.score) best.put(subject.sourceId, subject);
        }

        final List<Candidate> probeList = new ArrayList<>();
        for (Map.Entry<String, SourceSubject> entry : best.entrySet()) {
            SourceInfo info = infoById.get(entry.getKey());
            if (info != null) probeList.add(new Candidate(info, entry.getValue()));
        }
        Collections.sort(probeList, (left, right) -> {
            int byHealth = Integer.compare(SourceManager.get().penalty(left.info.id),
                    SourceManager.get().penalty(right.info.id));
            return byHealth != 0 ? byHealth : Integer.compare(left.info.tier, right.info.tier);
        });
        if (probeList.size() > MAX_PROBE_SOURCES)
            probeList.subList(MAX_PROBE_SOURCES, probeList.size()).clear();

        if (probeList.isEmpty()) {
            probing = false;
            btnRetry.setVisibility(View.VISIBLE);
            statusText.setText("没有可探测的源");
            return;
        }
        //记忆作用域：取第一个候选的源+作品；自动模式不依赖线路记忆，只用来落集号
        Candidate first = probeList.get(0);
        scope = SourcePreferenceStore.scopeOf(first.info, first.subject);
        probeTotal = probeList.size();
        statusText.setText("正在探测 0/" + probeTotal + " 个源…");
        btnRetry.setVisibility(View.GONE);
        for (Candidate candidate : probeList) {
            //不复用 SourceManager.pool：那个池只有 6 条，探测 12 个源会把用户点播时的
            //解析任务堵在队尾，表现为「点了集半天不起播」。探测是页面级并发，走 IO 池。
            CenterThreadPool.run(() -> probeOne(candidate));
        }
    }

    private void probeOne(Candidate candidate) {
        if (cancelled.get()) return;
        List<SourceChannel> channels = null;
        String error = null;
        int added = 0;
        boolean ok = false;
        try {
            channels = SourceManager.get().cachedChannels(
                    candidate.info.id, candidate.subject.key());
            if (channels == null) {
                ThirdPartySource source = SourceManager.get().newSource(candidate.info);
                if (source == null) {
                    error = SourceManager.get().unsupportedReason(candidate.info);
                } else {
                    source.setCancelSignal(cancelled::get);
                    try {
                        channels = source.channels(candidate.subject);
                        SourceManager.get().noteSuccess(candidate.info.id);
                        SourceManager.get().putChannels(candidate.info.id, candidate.subject.key(), channels);
                    } catch (SourceException e) {
                        error = e.userMessage();
                        SourceManager.get().noteFailure(candidate.info.id, error);
                    } catch (Throwable t) {
                        error = t.getClass().getSimpleName();
                        SourceManager.get().noteFailure(candidate.info.id, error);
                    }
                }
            }
            if (cancelled.get()) return;
            ok = channels != null && !channels.isEmpty();
            if (ok) added = merger.merge(candidate.info, candidate.subject, channels);
        } catch (Throwable t) {
            error = t.getClass().getSimpleName();
            ok = false;
        } finally {
            if (!cancelled.get()) {
                if (ok) probeSuccess.incrementAndGet();
                if (error != null)
                    Logu.w("auto-source", "stage=channels result=failed");
                final int addedFinal = added;
                final int done = probeDone.incrementAndGet();
                CenterThreadPool.runOnUiThread(() -> onProbeResult(addedFinal, done));
            }
        }
    }

    private void onProbeResult(int added, int done) {
        if (isFinishing() || isDestroyed()) return;
        episodes.clear();
        episodes.addAll(merger.snapshot());
        displayList.clear();
        for (AutoEpisode episode : episodes) displayList.add(episode.display);
        adapter.update(displayList);

        //解析/播放中不抢状态栏文案；探测结果只更新列表
        if (resolving) return;
        if (done >= probeTotal) {
            probing = false;
            btnRetry.setVisibility(View.VISIBLE);
            statusText.setText("探测完成：" + probeSuccess.get() + "/" + probeTotal
                    + " 个源可用 · 共 " + episodes.size() + " 集");
            if (episodes.isEmpty()) {
                MsgUtil.showMsgLong("没有源能给出剧集");
            }
        } else {
            statusText.setText("正在探测 " + done + "/" + probeTotal + " 个源 · 已合并 "
                    + episodes.size() + " 集" + (added > 0 ? "" : "（本批无新增）"));
        }
    }

    // ---------------------------------------------------------------- 播放/缓存

    private void play(AutoEpisode episode, boolean resetExhausted) {
        if (episode == null || episode.targets.isEmpty()) {
            MsgUtil.showMsg("这一集没有可用的源");
            return;
        }
        resolving = true;
        currentEpisode = episode;
        if (resetExhausted) {
            exhaustedChannels.clear();
            resumeMs = 0;
        }
        statusText.setText("正在自动选源…");
        SourceAutoPlayback.start(this, episode, scope, exhaustedChannels, resumeMs,
                new SourceAutoPlayback.Callback() {
            @Override
            public void onStatus(String text) {
                if (!isFinishing()) statusText.setText(text);
            }

            @Override
            public void onStarted() {
                resolving = false;
                if (!isFinishing()) statusText.setText("已交给播放器");
            }

            @Override
            public void onFailed(String reason) {
                resolving = false;
                if (isFinishing() || isDestroyed()) return;
                statusText.setText("本次播放未能开始");
                new AdaptiveDialog.Builder(SourceAutoActivity.this)
                        .setTitle("自动选源失败")
                        .setMessage(reason)
                        .setNegativeButton("知道了", null)
                        .show();
            }
        });
    }

    private void maybeAutoRetry() {
        if (!pendingAutoRetry) return;
        pendingAutoRetry = false;
        if (currentEpisode == null || isFinishing() || isDestroyed()) return;
        resolving = false;
        statusText.setText("播放失败，自动换源…");
        play(currentEpisode, false);
    }

    private void showCacheMenu(AutoEpisode episode) {
        if (episode == null) return;
        new AdaptiveDialog.Builder(this)
                .setTitle(episode.display.display())
                .setMessage("跨源自动选源缓存到本地；HLS 会分片下载后拼接，耗时较长")
                .setPositiveButton("缓存本集", (dialog, which) -> cache(episode))
                .setNegativeButton("取消", null)
                .show();
    }

    private void cache(AutoEpisode episode) {
        if (resolving) {
            MsgUtil.showMsg("正在解析，请稍候");
            return;
        }
        resolving = true;
        currentEpisode = episode;
        exhaustedChannels.clear();
        statusText.setText("正在自动选源缓存…");
        SourceAutoPlayback.resolve(this, episode, scope, exhaustedChannels,
                new SourceAutoPlayback.ResolveCallback() {
                    @Override
                    public void onStatus(String text) {
                        if (!isFinishing()) statusText.setText(text);
                    }

                    @Override
                    public void onResolved(com.RobinNotBad.BiliClient.source.model.SourceInfo info,
                                           SourceSubject subject, SourceChannel channel,
                                           SourceEpisode target, SourceMedia media) {
                        resolving = false;
                        if (isFinishing() || isDestroyed()) return;
                        String url = media == null || media.mediaUrl == null ? "" : media.mediaUrl.trim();
                        if (url.isEmpty()) {
                            MsgUtil.showMsg("这条线路没有可用地址");
                            return;
                        }
                        boolean hls = url.toLowerCase(java.util.Locale.ROOT).contains(".m3u8");
                        String cacheTitle = title.isEmpty() ? subject.title : title;
                        String cacheCover = cover.isEmpty() ? subject.coverUrl : cover;
                        DownloadService.startDownloadThird(cacheTitle, target.display(), cacheCover,
                                url, media.headersForIntent(), hls);
                        statusText.setText("已加入缓存队列：" + info.displayName() + " / " + channel.name);
                    }

                    @Override
                    public void onFailed(String reason) {
                        resolving = false;
                        if (isFinishing() || isDestroyed()) return;
                        statusText.setText("没有可用的源和线路");
                        MsgUtil.showMsgLong("缓存解析失败：" + reason);
                    }
                });
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }

    private static final class Candidate {
        final SourceInfo info;
        final SourceSubject subject;

        Candidate(SourceInfo info, SourceSubject subject) {
            this.info = info;
            this.subject = subject;
        }
    }
}