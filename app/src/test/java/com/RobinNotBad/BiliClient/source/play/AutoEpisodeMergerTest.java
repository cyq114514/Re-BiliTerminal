package com.RobinNotBad.BiliClient.source.play;

import static org.junit.Assert.assertEquals;

import com.RobinNotBad.BiliClient.source.model.SourceChannel;
import com.RobinNotBad.BiliClient.source.model.SourceEpisode;
import com.RobinNotBad.BiliClient.source.model.SourceInfo;
import com.RobinNotBad.BiliClient.source.model.SourceSubject;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Arrays;
import java.util.List;

/**
 * 跨源剧集合并契约：同一集号合并、不同集号分开、特别篇按集号原文/集名兜底、重复目标去重。
 */
@RunWith(RobolectricTestRunner.class)
public class AutoEpisodeMergerTest {

    @Test
    public void sameSortAcrossSourcesMergesIntoOneEpisodeWithTargets() {
        AutoEpisodeMerger merger = new AutoEpisodeMerger();
        merge(merger, "源A", "a", 1, "第01话", 2, "第02话");
        merge(merger, "源B", "b", 1, "01", 2, "02");

        List<AutoEpisode> episodes = merger.snapshot();
        assertEquals(2, episodes.size());
        assertEquals(2, episodes.get(0).targets.size());
        assertEquals(2, episodes.get(1).targets.size());
        //A、B 两个源都在第 2 话的目标里
        assertEquals("a", episodes.get(1).targets.get(0).info.id);
        assertEquals("b", episodes.get(1).targets.get(1).info.id);
    }

    @Test
    public void differentSortsStaySeparate() {
        AutoEpisodeMerger merger = new AutoEpisodeMerger();
        merge(merger, "源A", "a", 1, "第01话");
        merge(merger, "源B", "b", 2, "第02话");

        assertEquals(2, merger.snapshot().size());
    }

    @Test
    public void specialsFallBackToSortRaw() {
        AutoEpisodeMerger merger = new AutoEpisodeMerger();
        SourceChannel a = channel("a");
        a.episodes.add(episode(0, "", "SP1", "特别篇 1"));
        SourceChannel b = channel("b");
        b.episodes.add(episode(0, "", "sp1", "特别篇 1"));
        merger.merge(info("源A", "a"), subject("源A", "a|1"), Arrays.asList(a));
        merger.merge(info("源B", "b"), subject("源B", "b|1"), Arrays.asList(b));

        List<AutoEpisode> episodes = merger.snapshot();
        assertEquals(1, episodes.size());
        assertEquals(2, episodes.get(0).targets.size());
    }

    @Test
    public void specialsFallBackToName() {
        AutoEpisodeMerger merger = new AutoEpisodeMerger();
        SourceChannel a = channel("a");
        a.episodes.add(episode(0, "OVA", "", ""));
        SourceChannel b = channel("b");
        b.episodes.add(episode(0, "ova", "", ""));
        merger.merge(info("源A", "a"), subject("源A", "a|1"), Arrays.asList(a));
        merger.merge(info("源B", "b"), subject("源B", "b|1"), Arrays.asList(b));

        assertEquals(1, merger.snapshot().size());
    }

    @Test
    public void duplicateChannelEpisodeIsIgnored() {
        AutoEpisodeMerger merger = new AutoEpisodeMerger();
        SourceInfo info = info("源A", "a");
        SourceSubject subject = subject("源A", "a|1");
        SourceChannel channel = channel("a");
        channel.episodes.add(episode(1, "第01话", "", "第01话"));
        merger.merge(info, subject, Arrays.asList(channel));
        merger.merge(info, subject, Arrays.asList(channel));

        assertEquals(1, merger.snapshot().size());
        assertEquals(1, merger.snapshot().get(0).targets.size());
    }

    @Test
    public void snapshotSortedByNumericSort() {
        AutoEpisodeMerger merger = new AutoEpisodeMerger();
        SourceChannel channel = channel("a");
        channel.episodes.add(episode(10, "第10话", "", "第10话"));
        channel.episodes.add(episode(2, "第02话", "", "第02话"));
        channel.episodes.add(episode(1, "第01话", "", "第01话"));
        merger.merge(info("源A", "a"), subject("源A", "a|1"), Arrays.asList(channel));

        List<AutoEpisode> episodes = merger.snapshot();
        assertEquals(1.0, episodes.get(0).display.sort, 0);
        assertEquals(2.0, episodes.get(1).display.sort, 0);
        assertEquals(10.0, episodes.get(2).display.sort, 0);
    }

    @Test
    public void numericSortWinsOverDifferentNames() {
        AutoEpisodeMerger merger = new AutoEpisodeMerger();
        SourceChannel a = channel("a");
        a.episodes.add(episode(2, "第02话", "", "第二话"));
        SourceChannel b = channel("b");
        b.episodes.add(episode(2, "02", "", "EP02"));
        merger.merge(info("源A", "a"), subject("源A", "a|1"), Arrays.asList(a));
        merger.merge(info("源B", "b"), subject("源B", "b|1"), Arrays.asList(b));

        assertEquals(1, merger.snapshot().size());
    }

    @Test
    public void distinctMoviesWithNoSortStaySeparateByUrl() {
        AutoEpisodeMerger merger = new AutoEpisodeMerger();
        SourceChannel a = channel("a");
        SourceEpisode movieA = episode(0, "", "", "");
        movieA.pageUrl = "https://a/play/1";
        a.episodes.add(movieA);
        SourceChannel b = channel("b");
        SourceEpisode movieB = episode(0, "", "", "");
        movieB.pageUrl = "https://b/play/1";
        b.episodes.add(movieB);
        merger.merge(info("源A", "a"), subject("源A", "a|1"), Arrays.asList(a));
        merger.merge(info("源B", "b"), subject("源B", "b|1"), Arrays.asList(b));

        assertEquals(2, merger.snapshot().size());
    }

    @Test
    public void displayNameFallsBackToSortNotChannelIndex() {
        SourceEpisode fifth = episode(5, "", "", "");
        fifth.index = 0; // 站点列表里它是第一条，但集号是 5
        SourceChannel channel = channel("a");
        channel.episodes.add(fifth);
        AutoEpisode merged = new AutoEpisode(fifth);
        assertEquals("第5集", merged.display.name);
    }

    // ---------------------------------------------------------------- 工具

    private static void merge(AutoEpisodeMerger merger, String sourceName, String sourceId,
                              Object... sortAndNames) {
        SourceChannel channel = channel(sourceId);
        for (int i = 0; i < sortAndNames.length; i += 2) {
            double sort = ((Number) sortAndNames[i]).doubleValue();
            String name = (String) sortAndNames[i + 1];
            channel.episodes.add(episode(sort, name, "", name));
        }
        merger.merge(info(sourceName, sourceId), subject(sourceName, sourceId + "|1"),
                Arrays.asList(channel));
    }

    private static SourceChannel channel(String id) {
        SourceChannel channel = new SourceChannel(id, id, 0, "source");
        return channel;
    }

    private static SourceEpisode episode(double sort, String name, String sortRaw, String displayName) {
        SourceEpisode episode = new SourceEpisode();
        episode.sort = sort;
        episode.name = name;
        episode.sortRaw = sortRaw;
        episode.pageUrl = "https://" + (name.isEmpty() ? "x" : name) + "/" + sort;
        return episode;
    }

    private static SourceInfo info(String name, String id) {
        SourceInfo info = new SourceInfo();
        info.id = id;
        info.name = name;
        info.enabled = true;
        return info;
    }

    private static SourceSubject subject(String sourceName, String key) {
        SourceSubject subject = new SourceSubject();
        subject.sourceId = key;
        subject.sourceName = sourceName;
        subject.title = sourceName;
        subject.detailUrl = "https://" + key + "/detail";
        return subject;
    }
}