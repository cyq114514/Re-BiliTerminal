package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 播放器「更多」菜单自定义排序的纯函数测试。 */
public class PlayerMoreOrderTest {

    private static RoundMorePage.Item item(String id, String label) {
        return new RoundMorePage.Item(id, 0, label, "", null);
    }

    private static List<String> idsOf(List<RoundMorePage.Item> items) {
        List<String> out = new ArrayList<>();
        for (RoundMorePage.Item item : items) out.add(item.id);
        return out;
    }

    @Test
    public void emptyOrderKeepsOriginalMenu() {
        List<RoundMorePage.Item> items = Arrays.asList(
                item("a", "A"), item("b", "B"), item("c", "C"));
        List<RoundMorePage.Item> ordered = PlayerMoreOrder.order("", items);
        assertSame(items, ordered);
        assertSame(items, PlayerMoreOrder.order(null, items));
        assertSame(items, PlayerMoreOrder.order("  ", items));
    }

    @Test
    public void savedOrderReordersItems() {
        List<RoundMorePage.Item> items = Arrays.asList(
                item("a", "A"), item("b", "B"), item("c", "C"));
        assertEquals(Arrays.asList("c", "a", "b"),
                idsOf(PlayerMoreOrder.order("c,a,b", items)));
    }

    @Test
    public void unknownAndDuplicateIdsAreIgnored() {
        List<RoundMorePage.Item> items = Arrays.asList(
                item("a", "A"), item("b", "B"), item("c", "C"));
        //失效 id 跳过、重复 id 只保留第一次出现
        assertEquals(Arrays.asList("b", "a", "c"),
                idsOf(PlayerMoreOrder.order("b,removed,b,a,c", items)));
        //顺序串里的 id 全部失效时退回默认顺序
        assertEquals(Arrays.asList("a", "b", "c"),
                idsOf(PlayerMoreOrder.order("x,y", items)));
    }

    @Test
    public void newItemsAppendedInDefaultOrder() {
        List<RoundMorePage.Item> items = Arrays.asList(
                item("old1", "旧1"), item("new", "新增"), item("old2", "旧2"));
        //旧版本只保存了 old2,old1：新版本新增的 new 不会被丢掉，补在末尾
        assertEquals(Arrays.asList("old2", "old1", "new"),
                idsOf(PlayerMoreOrder.order("old2,old1", items)));
    }

    @Test
    public void itemsWithoutIdStayAtEnd() {
        List<RoundMorePage.Item> items = Arrays.asList(
                item("a", "A"), item("", "临时入口"), item("b", "B"));
        //未参与排序的项不丢失，排在最后
        assertEquals(Arrays.asList("b", "a", ""),
                idsOf(PlayerMoreOrder.order("b,a", items)));
    }

    @Test
    public void indexOfIdFollowsReorderedList() {
        List<RoundMorePage.Item> items = Arrays.asList(
                item("a", "A"), item("play_mode", "播放模式"), item("b", "B"));
        assertEquals(1, PlayerMoreOrder.indexOfId(items, "play_mode", 0));
        List<RoundMorePage.Item> moved = PlayerMoreOrder.order("b,play_mode,a", items);
        assertEquals(1, PlayerMoreOrder.indexOfId(moved, "play_mode", 0));
        assertEquals(2, PlayerMoreOrder.indexOfId(moved, "a", 0));
        assertEquals(0, PlayerMoreOrder.indexOfId(moved, "missing", 0));
    }

    @Test
    public void everyTargetHasMatchingIdsAndNames() {
        assertEquals(PlayerMoreOrder.AUDIO_IDS.length, PlayerMoreOrder.AUDIO_NAMES.length);
        assertEquals(PlayerMoreOrder.MUSIC_IDS.length, PlayerMoreOrder.MUSIC_NAMES.length);
        //默认顺序与两个播放器「更多」里的展示顺序一致
        assertEquals(Arrays.asList("lyric_page", "queue", "speed", "effect", "gain",
                        "sleep_timer", "ab_loop", "lock_screen", "export_mp3", "stop_exit", "close"),
                Arrays.asList(PlayerMoreOrder.AUDIO_IDS));
        assertEquals(Arrays.asList("lyric_page", "play_mode", "volume", "gain", "close"),
                Arrays.asList(PlayerMoreOrder.MUSIC_IDS));
        //两个播放器的顺序分开存储
        assertEquals(SharedPreferencesUtil.PLAYER_AUDIO_MORE_ORDER,
                PlayerMoreOrder.keyFor(PlayerMoreOrder.TARGET_AUDIO));
        assertEquals(SharedPreferencesUtil.PLAYER_MUSIC_MORE_ORDER,
                PlayerMoreOrder.keyFor(PlayerMoreOrder.TARGET_MUSIC));
        assertEquals(SharedPreferencesUtil.PLAYER_AUDIO_MORE_ORDER,
                PlayerMoreOrder.keyFor("unknown"));
    }
}
