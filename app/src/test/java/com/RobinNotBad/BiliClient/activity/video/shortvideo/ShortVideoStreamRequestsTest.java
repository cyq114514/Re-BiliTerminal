package com.RobinNotBad.BiliClient.activity.video.shortvideo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.RobinNotBad.BiliClient.activity.video.shortvideo.ShortVideoStreamRequests.Key;
import com.RobinNotBad.BiliClient.api.ShortVideoFeedApi.StreamResult;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.ShortVideoItem;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

public class ShortVideoStreamRequestsTest {
    @Test public void displayedQualityUsesOnlyTheReturnedStreamQuality() {
        PlayerData data = new PlayerData();
        data.qn = 32;
        data.qnValueList = new int[]{80, 32, 16};
        data.actualQn = 16;
        ShortVideoItem item = new ShortVideoItem();
        StreamResult.success(91, data).applyTo(item);
        assertEquals(16, item.currentQuality);

        data.actualQn = 0;
        StreamResult.success(91, data).applyTo(item);
        assertEquals(0, item.currentQuality);
    }

    @Test
    public void currentAndPrebufferJoinInFlightPrefetchAndShareCache() {
        Fixture f = new Fixture();
        Key current = key(1, 11, 16);
        Key next = key(2, 22, 16);
        f.session.setUpcoming(Collections.singletonList(next));
        f.session.requestCurrent(current, f.record("first"));
        f.session.requestPrebuffer(next, f.record("warm"));
        assertEquals(2, f.worker.size());

        f.session.requestCurrent(key(2, 22, 16), f.record("visible"));
        // 两个任务尚未完成时，当前页按同一 aid/cid/质量加入下一条的已有请求。
        assertEquals(2, f.worker.size());
        f.worker.removeLast().run();
        f.main.removeFirst().run();
        f.session.requestCurrent(next, f.record("cache"));
        f.drain();

        assertEquals(Arrays.asList("visible", "warm", "cache"), f.completions);
        assertEquals(2, f.calls.size());
        assertEquals(1, Collections.frequency(f.calls, next));
    }

    @Test
    public void rapidScrollDropsObsoleteQueuedWindowsAndKeepsCurrentFirst() {
        Fixture f = new Fixture();
        Key first = key(1, 11, 16);
        Key oldPrefetch = key(2, 22, 16);
        Key oldQueued = key(3, 33, 16);
        Key latest = key(4, 44, 16);
        Key latestFuture = key(5, 55, 16);
        f.session.setUpcoming(Collections.singletonList(oldPrefetch));
        f.session.requestCurrent(first, f.record("old visible"));
        f.session.setUpcoming(Collections.singletonList(oldQueued));
        f.session.requestCurrent(oldQueued, f.record("obsolete queued"));
        f.session.setUpcoming(Collections.singletonList(latestFuture));
        f.session.requestCurrent(latest, f.record("still visible"));

        assertEquals(2, f.worker.size());
        f.worker.removeFirst().run();
        f.main.removeFirst().run();
        assertEquals(2, f.worker.size());
        f.drain();

        assertEquals(Arrays.asList(first, oldPrefetch, latest, latestFuture), f.calls);
        assertEquals(Collections.singletonList("still visible"), f.completions);
    }

    @Test
    public void keyIncludesBothPartAndRequestedQuality() {
        Fixture f = new Fixture();
        Key first = key(7, 11, 16);
        Key diffPart = key(7, 12, 16);
        Key diffQuality = key(7, 11, 32);
        f.session.requestCurrent(first, f.record("first"));
        f.drain();
        f.session.requestCurrent(diffPart, f.record("different part"));
        f.drain();
        f.session.requestCurrent(diffQuality, f.record("different quality"));
        f.drain();
        assertEquals(Arrays.asList(first, diffPart, diffQuality), f.calls);
    }

    @Test
    public void resolvedCidAliasAndClonesDoNotMutateCachedResult() {
        Fixture f = new Fixture();
        Key withoutCid = key(1, 0, 16);
        Key resolved = key(1, 91, 16);
        ShortVideoItem a = new ShortVideoItem();
        ShortVideoItem b = new ShortVideoItem();
        f.session.requestCurrent(withoutCid, result -> result.applyTo(a));
        f.drain();
        assertEquals(91, a.cid);
        a.videoUrlList.clear();
        a.qnValueList[0] = -1;

        f.session.requestCurrent(resolved, result -> result.applyTo(b));
        assertEquals(1, f.calls.size());
        assertEquals(Collections.singletonList("https://example.invalid/media"), b.videoUrlList);
        assertEquals(16, b.qnValueList[0]);
    }

    @Test
    public void speculativeFailureStopsUntilVisibleRequestRetriesAndIsNotCached() {
        Fixture f = new Fixture();
        Key failing = key(2, 22, 16);
        f.failsOnce = failing;
        f.session.setUpcoming(Collections.singletonList(failing));
        f.session.requestCurrent(key(1, 11, 16), f.record("first"));
        f.drain();
        assertEquals(1, Collections.frequency(f.calls, failing));

        f.session.requestCurrent(failing, result -> {
            assertTrue(result.isSuccess());
            f.completions.add("recovered");
        });
        f.drain();
        assertEquals(2, Collections.frequency(f.calls, failing));
        assertEquals(Arrays.asList("first", "recovered"), f.completions);
    }

    @Test
    public void successCacheIsBoundedAndEvictsLeastRecentlyUsedKey() {
        Fixture f = new Fixture();
        for (int i = 1; i <= 15; i++) {
            f.session.requestCurrent(key(i, i, 16), f.record("fill"));
            f.drain();
        }
        f.session.requestCurrent(key(15, 15, 16), f.record("recent cached"));
        assertEquals(15, f.calls.size());
        Key oldest = key(1, 1, 16);
        f.session.requestCurrent(oldest, f.record("evicted"));
        f.drain();
        assertEquals(16, f.calls.size());
        assertEquals(2, Collections.frequency(f.calls, oldest));
    }

    @Test
    public void closedSessionDropsCompletedAndNotYetStartedTasks() {
        Fixture f = new Fixture();
        f.session.setUpcoming(Collections.singletonList(key(2, 22, 16)));
        f.session.requestCurrent(key(1, 11, 16), f.record("stale"));
        f.worker.removeFirst().run();
        f.session.close();
        f.drain();
        assertEquals(1, f.calls.size());
        assertTrue(f.completions.isEmpty());
    }

    @Test public void exhaustedAliasesAreEvictedWithoutEvictingReplacementOrOtherParts() {
        Fixture f = new Fixture();
        Key key = key(1, 0, 16), resolved = key(1, 91, 16), other = key(1, 92, 16);
        StreamResult[] expired = new StreamResult[1];
        f.session.requestCurrent(key, value -> expired[0] = value);
        f.drain();
        f.session.requestCurrent(other, f.record("other")); f.drain();
        f.session.forget(expired[0]);
        f.session.requestCurrent(resolved, f.record("refetched resolved")); f.drain();
        f.session.forget(expired[0]); // late failure must not remove the replacement
        f.session.requestCurrent(resolved, f.record("still cached")); f.drain();
        f.session.requestCurrent(other, f.record("unaffected")); f.drain();
        f.session.requestCurrent(key, f.record("original unresolved alias evicted")); f.drain();
        assertEquals(Arrays.asList(key, other, resolved, key), f.calls);
    }

    private static Key key(long aid, long cid, int quality) {
        return new Key(aid, cid, quality);
    }

    private static final class Fixture {
        final Deque<Runnable> worker = new ArrayDeque<>();
        final Deque<Runnable> main = new ArrayDeque<>();
        final List<Key> calls = new ArrayList<>();
        final List<String> completions = new ArrayList<>();
        Key failsOnce;
        final ShortVideoStreamRequests session =
                new ShortVideoStreamRequests(worker::add, main::add, key -> {
                    calls.add(key);
                    if (key.equals(failsOnce)) {
                        failsOnce = null;
                        return StreamResult.failure("测试网络抖动");
                    }
                    PlayerData data = new PlayerData();
                    data.videoUrl = "https://example.invalid/media";
                    data.videoUrls = new ArrayList<>(Collections.singletonList(data.videoUrl));
                    data.qnValueList = new int[]{key.quality};
                    return StreamResult.success(key.cid > 0 ? key.cid : 91, data);
                });

        ShortVideoStreamRequests.Completion record(String label) {
            return result -> completions.add(label);
        }

        void drain() {
            int limit = 40;
            while ((!worker.isEmpty() || !main.isEmpty()) && limit-- > 0) {
                while (!main.isEmpty()) main.removeFirst().run();
                if (!worker.isEmpty()) worker.removeFirst().run();
            }
            assertTrue("调度器不能重复排队", limit > 0);
        }
    }
}
