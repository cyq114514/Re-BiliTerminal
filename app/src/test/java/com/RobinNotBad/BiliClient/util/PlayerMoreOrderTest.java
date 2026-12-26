package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.*;
import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class PlayerMoreOrderTest {
    private static final List<String> APPROVED_AUDIO_DEFAULTS = Arrays.asList(
            "lyric_page", "queue", "favorite", "quality", "speed", "effect",
            "gain", "sleep_timer", "lock_screen", "cache_audio", "stop_exit", "close");
    private static final List<String> AUDIO_CATALOG = Arrays.asList(
            "lyric_page", "queue", "favorite", "quality", "speed", "effect", "gain",
            "sleep_timer", "ab_loop", "lock_screen", "cache_audio", "export_mp3",
            "stop_exit", "close");

    private static List<String> idsOf(List<RoundMorePage.Item> items) {
        List<String> out = new ArrayList<>();
        for (RoundMorePage.Item item : items) out.add(item.id);
        return out;
    }

    private static List<RoundMorePage.Item> itemsFor(List<String> ids) {
        List<RoundMorePage.Item> out = new ArrayList<>();
        Runnable noop = () -> { };
        for (String id : ids) {
            out.add(new RoundMorePage.Item(id, 0,
                    PlayerMoreOrder.Target.AUDIO.label(id), noop));
        }
        return out;
    }

    @Test public void canonicalIdsKeepDefaultsAndNewActions() {
        PlayerMoreOrder.Target a = PlayerMoreOrder.Target.AUDIO;
        PlayerMoreOrder.Target m = PlayerMoreOrder.Target.MUSIC;
        assertEquals(APPROVED_AUDIO_DEFAULTS, a.defaultIds());
        assertEquals(AUDIO_CATALOG, a.catalogIds());
        assertEquals(a.catalogIds(), PlayerMoreOrder.ids(a, "missing"));
        assertEquals(Arrays.asList("play_mode", "lyric_page", "volume", "gain", "close"),
                PlayerMoreOrder.ids(m, "play_mode,old,play_mode"));
        assertEquals(Arrays.asList("queue", "lyric_page", "favorite", "quality", "speed", "effect",
                        "gain", "sleep_timer", "ab_loop", "lock_screen", "cache_audio", "export_mp3",
                        "stop_exit", "close"),
                PlayerMoreOrder.ids(a, "queue,lyric_page,queue"));
        assertEquals("A-B 复读", a.label("ab_loop"));
        assertEquals("导出 MP3", a.label("export_mp3"));
        assertNotEquals(a.key, m.key);
    }

    @Test public void defaultMenuIsApprovedSequenceWhileSortPoolRetainsOriginalActions() {
        List<RoundMorePage.Item> allItems = itemsFor(AUDIO_CATALOG);
        List<RoundMorePage.Item> defaults = PlayerMoreOrder.forPlayer("", allItems,
                PlayerMoreOrder.Target.AUDIO.defaultIds());
        assertEquals(APPROVED_AUDIO_DEFAULTS, idsOf(defaults));

        List<String> sortPool = PlayerMoreOrder.ids(PlayerMoreOrder.Target.AUDIO, "");
        assertEquals(AUDIO_CATALOG.size(), sortPool.size());
        assertTrue(sortPool.contains("ab_loop"));
        assertTrue(sortPool.contains("export_mp3"));
        assertTrue(sortPool.contains("cache_audio"));
    }

    @Test public void legacySavedOrderKeepsAbAndExportAndInsertsNewBeforeExitBlock() {
        List<RoundMorePage.Item> allItems = itemsFor(AUDIO_CATALOG);
        String legacy = "queue,lyric_page,ab_loop,export_mp3,speed,stop_exit,close";
        List<RoundMorePage.Item> result = PlayerMoreOrder.forPlayer(legacy, allItems,
                PlayerMoreOrder.Target.AUDIO.defaultIds());
        assertEquals(AUDIO_CATALOG.size(), result.size());
        List<String> ids = idsOf(result);
        assertEquals("queue", ids.get(0));
        assertEquals("lyric_page", ids.get(1));
        assertTrue(ids.indexOf("ab_loop") < ids.indexOf("export_mp3"));
        assertEquals("stop_exit", ids.get(ids.size() - 2));
        assertEquals("close", ids.get(ids.size() - 1));

        // 已存过作者中间版 12 项排序（不含 ab_loop/export_mp3）的用户也仍能通过排序页找回它们。
        String intermediate = "lyric_page,queue,favorite,close";
        List<String> migrated = idsOf(PlayerMoreOrder.forPlayer(intermediate, allItems,
                PlayerMoreOrder.Target.AUDIO.defaultIds()));
        assertEquals(allItems.size(), migrated.size());
        assertTrue(migrated.contains("ab_loop"));
        assertTrue(migrated.contains("export_mp3"));
        assertTrue(migrated.indexOf("close") > migrated.indexOf("cache_audio"));
        assertTrue(migrated.indexOf("close") > migrated.indexOf("export_mp3"));

        // MUSIC 默认行为保持不变
        List<RoundMorePage.Item> musicItems = new ArrayList<>();
        Runnable noop = () -> { };
        for (String id : PlayerMoreOrder.Target.MUSIC.defaultIds()) {
            musicItems.add(new RoundMorePage.Item(id, 0, id, noop));
        }
        assertEquals(musicItems, PlayerMoreOrder.forPlayer("", musicItems,
                PlayerMoreOrder.Target.MUSIC.defaultIds()));
    }

    @Test public void actualItemActionsRetainedEvenForDuplicateIdsAndUnknownItems() {
        Runnable action = () -> { };
        RoundMorePage.Item one = new RoundMorePage.Item("a", 0, "A", action);
        RoundMorePage.Item two = new RoundMorePage.Item("b", 0, "B", action);
        RoundMorePage.Item extra = new RoundMorePage.Item(0, "Extra", action);
        RoundMorePage.Item repeated = new RoundMorePage.Item("a", 0, "A2", action);
        List<RoundMorePage.Item> input = Arrays.asList(one, extra, two, repeated);
        assertSame(input, PlayerMoreOrder.order("", input));
        List<RoundMorePage.Item> ordered = PlayerMoreOrder.order("b,removed,b,a", input);
        assertEquals(Arrays.asList(two, one, extra, repeated), ordered);
        assertSame(action, ordered.get(0).action);
        assertEquals(1, PlayerMoreOrder.indexOfId(ordered, "a", 0));
        assertEquals(3, PlayerMoreOrder.indexOfId(ordered, "unknown", 3));
    }
}
