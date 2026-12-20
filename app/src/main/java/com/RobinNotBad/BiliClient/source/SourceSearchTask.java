package com.RobinNotBad.BiliClient.source;

import com.RobinNotBad.BiliClient.source.model.SourceException;
import com.RobinNotBad.BiliClient.source.model.SourceInfo;
import com.RobinNotBad.BiliClient.source.model.SourceSubject;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 跨多个源做一次关键词搜索。
 *
 * <p>行为约定（UI 直接依赖这些语义）：
 * <ul>
 *   <li>每个源的结果是<b>独立回调</b>的：快源先出，慢源后补，一个源失败不影响已出的结果；</li>
 *   <li>回调一律在主线程；页面退出时 {@link #cancel()}，之后不再回调任何东西；</li>
 *   <li>并发上限由 {@link SourceManager#pool()} 保证，这里只负责提交与聚合。</li>
 * </ul>
 */
public final class SourceSearchTask {

    public interface Listener {
        /**
         * @param subjects 成功时的结果（可能为空列表）；失败时为 null
         * @param error    失败原因；成功时为 null
         * @param done     已完成的源数量（含失败）
         */
        void onSourceResult(SourceInfo info, List<SourceSubject> subjects, SourceException error,
                            long costMs, int done, int total);

        void onFinished(int success, int failed, boolean cancelled);
    }

    private final long catalogGeneration = SourceManager.get().catalogGeneration();
    private final SubjectSearchPlan plan;
    private final List<SourceInfo> sources;
    private final Listener listener;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final AtomicBoolean started = new AtomicBoolean();
    // Accessed only by UI callbacks, so completion cannot overtake the last provider result.
    private int done, success, failed;

    public SourceSearchTask(String keyword, List<SourceInfo> sources, Listener listener) {
        this(SubjectSearchPlan.keyword(keyword), sources, listener);
    }

    public SourceSearchTask(SubjectSearchPlan plan, List<SourceInfo> sources, Listener listener) {
        this.plan = plan;
        this.sources = sources == null ? Collections.<SourceInfo>emptyList() : new java.util.ArrayList<>(sources);
        this.listener = listener;
    }

    public boolean isCancelled() { return cancelled.get() || SourceManager.get().catalogGeneration() != catalogGeneration; }
    public void cancel() { cancelled.set(true); }

    public void start() {
        if (!started.compareAndSet(false,true) || isCancelled()) return;
        if (plan.isEmpty() || sources.isEmpty()) {
            CenterThreadPool.runOnUiThread(() -> {
                if (!isCancelled() && listener != null) listener.onFinished(0,0,false);
            });
            return;
        }
        for (final SourceInfo info : sources) SourceManager.get().pool().execute(() -> runOne(info));
    }

    private void runOne(final SourceInfo info) {
        if (isCancelled()) return;
        final long start = android.os.SystemClock.elapsedRealtime();
        SourceException error = null;
        List<SourceSubject> subjects = null;
        final SourceManager manager = SourceManager.get();
        try {
            SubjectSearchPlan.Result result = plan.run(new SubjectSearchPlan.Provider() {
                private ThirdPartySource source;
                public boolean cancelled() { return isCancelled(); }
                public List<SourceSubject> cached(String key) { return manager.cachedSearch(info.id,key); }
                public List<SourceSubject> fetch(String key) throws SourceException {
                    if (source == null) {
                        source = manager.newSource(info);
                        if (source == null) throw SourceException.unsupported(info.displayName(), manager.unsupportedReason(info));
                        source.setCancelSignal(SourceSearchTask.this::isCancelled);
                    }
                    List<SourceSubject> rows = source.search(key);
                    if (!isCancelled()) manager.putSearchIfCurrent(catalogGeneration,info.id,key,rows);
                    return rows;
                }
            });
            if (isCancelled() || result.outcome == SubjectSearchPlan.Outcome.CANCELLED) return;
            subjects = result.subjects;
            if (result.fetched) manager.noteSuccess(info.id);
        } catch (SourceException e) {
            if (isCancelled()) return;
            error = e;
            if (e.kind != SourceException.Kind.UNSUPPORTED) manager.noteFailure(info.id, e.kind.name());
        } catch (RuntimeException e) {
            if (isCancelled()) return;
            error = new SourceException(SourceException.Phase.SEARCH, SourceException.Kind.PARSE,
                    info.displayName(), "源返回了无法读取的数据", e);
            manager.noteFailure(info.id, error.kind.name());
        }
        final long cost = android.os.SystemClock.elapsedRealtime()-start;
        final List<SourceSubject> rows = subjects;
        final SourceException failure = error;
        CenterThreadPool.runOnUiThread(() -> {
            if (isCancelled() || listener == null) return;
            if (failure == null) success++; else failed++;
            listener.onSourceResult(info, rows, failure, cost, ++done, sources.size());
            if (done == sources.size() && !isCancelled()) listener.onFinished(success, failed, false);
        });
    }
}
