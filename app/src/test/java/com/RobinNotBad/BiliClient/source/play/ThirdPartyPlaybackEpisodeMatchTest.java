package com.RobinNotBad.BiliClient.source.play;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import com.RobinNotBad.BiliClient.source.model.SourceChannel;
import com.RobinNotBad.BiliClient.source.model.SourceEpisode;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 自动选线跨线路匹配剧集的契约。
 *
 * <p>不同站点/线路的集数、顺序、特别篇插入位置都可能不同：自动 failover 不能拿用户
 * 在 A 线路点的下标去 B 线路取同一位置，否则会播错集。匹配顺序是
 * 同线路 index → sort（数值集号）→ sortRaw → name → 单集兜底；多集线路匹配不到必须失败。
 */
@RunWith(RobolectricTestRunner.class)
public class ThirdPartyPlaybackEpisodeMatchTest {

    @Test
    public void sameChannelUsesClickedIndex() {
        SourceChannel channel = channel("c1", episode(1, "第01话"), episode(2, "第02话"), episode(3, "第03话"));
        SourceEpisode target = channel.episodes.get(1);

        assertSame(target, ThirdPartyPlayback.matchEpisode(channel, target));
    }

    @Test
    public void otherChannelMatchesBySortNotIndex() {
        //A 线路点了第 2 话（index=1）；B 线路前面插了特别篇，第 2 话在 index=2
        SourceChannel other = channel("c2",
                episode(0.5, "特别篇"),
                episode(1, "第01话"),
                episode(2, "第02话"));
        SourceEpisode target = channel("c1", episode(1, "第01话"), episode(2, "第02话"))
                .episodes.get(1);

        SourceEpisode matched = ThirdPartyPlayback.matchEpisode(other, target);
        assertEquals("第02话", matched.name);
        assertEquals(2.0, matched.sort, 0);
    }

    @Test
    public void matchesBySortRawWhenSortMissing() {
        SourceEpisode special = episode(0, "SP1");
        special.sortRaw = "SP1";
        SourceChannel other = channel("c2", episode(1, "第01话"), special);
        SourceEpisode target = episode(0, "SP1");
        target.sortRaw = "SP1";
        target.channelId = "c1";

        assertEquals("SP1", ThirdPartyPlayback.matchEpisode(other, target).name);
    }

    @Test
    public void matchesByNameAsLastResort() {
        SourceChannel other = channel("c2", episode(0, "第01话"), episode(0, "OVA 特别篇"));
        SourceEpisode target = episode(0, "OVA 特别篇");
        target.channelId = "c1";

        assertEquals("OVA 特别篇", ThirdPartyPlayback.matchEpisode(other, target).name);
    }

    @Test
    public void multiEpisodeChannelWithoutMatchFailsInsteadOfFirstEpisode() {
        SourceChannel other = channel("c2", episode(1, "第01话"), episode(2, "第02话"));
        SourceEpisode target = episode(9, "第09话");
        target.channelId = "c1";

        assertNull("多集线路找不到第 9 话时必须判失败，不能静默播第 1 话",
                ThirdPartyPlayback.matchEpisode(other, target));
    }

    @Test
    public void singleEpisodeChannelFallsBackForMovie() {
        SourceChannel movie = channel("c2", episode(99, "HD中字"));
        SourceEpisode target = episode(1, "剧场版");
        target.channelId = "c1";

        assertSame(movie.episodes.get(0), ThirdPartyPlayback.matchEpisode(movie, target));
    }

    @Test
    public void nullTargetFallsBackToFirstEpisode() {
        SourceChannel channel = channel("c1", episode(1, "第01话"), episode(2, "第02话"));
        assertSame(channel.episodes.get(0), ThirdPartyPlayback.matchEpisode(channel, null));
    }

    // ---------------------------------------------------------------- 工具

    private static SourceChannel channel(String id, SourceEpisode... episodes) {
        SourceChannel channel = new SourceChannel(id, id, 0, "source");
        for (SourceEpisode episode : episodes) {
            episode.channelId = id;
            episode.index = channel.episodes.size();
            channel.episodes.add(episode);
        }
        return channel;
    }

    private static SourceEpisode episode(double sort, String name) {
        SourceEpisode episode = new SourceEpisode();
        episode.sort = sort;
        episode.name = name;
        return episode;
    }
}