package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.model.KuwoSong;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** 酷我本地收藏夹存储单测：JSON 往返、收藏夹增删改、歌曲去重与损坏文件容错。 */
@RunWith(RobolectricTestRunner.class)
public class KuwoFavoriteStoreTest {

    private Context context;

    @Before
    public void setUp() {
        context = ApplicationProvider.getApplicationContext();
        File store = new File(context.getFilesDir(), "kuwo_favorites.json");
        if (store.exists()) assertTrue(store.delete());
    }

    private static KuwoSong song(long id, String name, String artist) {
        KuwoSong song = new KuwoSong();
        song.id = id;
        song.name = name;
        song.artist = artist;
        song.album = "专辑";
        song.albumId = "1293";
        song.durationSec = 269;
        song.coverUrl = "https://img4.kuwo.cn/star/albumcover/300/a.jpg";
        KuwoSong.Quality quality = new KuwoSong.Quality();
        quality.bitrate = 320;
        quality.format = "mp3";
        quality.sizeBytes = 123456;
        quality.label = "320K MP3";
        song.qualities.add(quality);
        return song;
    }

    @Test
    public void createsRenamesAndDeletesFoldersWithInitialDefault() {
        //首次使用无需手动创建：默认就带一个「默认收藏夹」
        List<KuwoFavoriteStore.Folder> initial = KuwoFavoriteStore.load(context);
        assertEquals(1, initial.size());
        assertEquals(KuwoFavoriteStore.DEFAULT_FOLDER_NAME, initial.get(0).name);
        assertTrue(initial.get(0).songs.isEmpty());

        int first = KuwoFavoriteStore.createFolder(context, "  我的收藏  ");
        assertEquals(1, first);
        //同名（含首尾空格）拒绝
        assertEquals(-1, KuwoFavoriteStore.createFolder(context, "我的收藏"));
        int second = KuwoFavoriteStore.createFolder(context, "跑步歌单");
        assertEquals(2, second);
        assertEquals(3, KuwoFavoriteStore.load(context).size());
        assertEquals("我的收藏", KuwoFavoriteStore.load(context).get(1).name);

        assertFalse(KuwoFavoriteStore.renameFolder(context, 0, "跑步歌单"));
        assertTrue(KuwoFavoriteStore.renameFolder(context, 0, "通勤"));
        assertEquals("通勤", KuwoFavoriteStore.load(context).get(0).name);

        assertTrue(KuwoFavoriteStore.deleteFolder(context, 1));
        List<KuwoFavoriteStore.Folder> left = KuwoFavoriteStore.load(context);
        assertEquals(2, left.size());
        assertEquals("通勤", left.get(0).name);
        assertEquals("跑步歌单", left.get(1).name);
        assertFalse(KuwoFavoriteStore.deleteFolder(context, 5));
        //只剩一个时不允许删空
        assertTrue(KuwoFavoriteStore.deleteFolder(context, 1));
        assertFalse(KuwoFavoriteStore.deleteFolder(context, 0));
        assertEquals(1, KuwoFavoriteStore.load(context).size());
    }

    @Test
    public void addsDeduplicatesAndRemovesSongsWithinFolder() {
        int folder = KuwoFavoriteStore.createFolder(context, "我的收藏");
        assertEquals(1, folder);
        KuwoSong song = song(228908L, "晴天", "周杰伦");
        assertEquals(KuwoFavoriteStore.ADDED, KuwoFavoriteStore.addSong(context, folder, song));
        assertEquals(KuwoFavoriteStore.DUPLICATE, KuwoFavoriteStore.addSong(context, folder, song));
        assertEquals(KuwoFavoriteStore.FAILED, KuwoFavoriteStore.addSong(context, 9, song));
        assertEquals(KuwoFavoriteStore.FAILED, KuwoFavoriteStore.addSong(context, folder, song(0, "无效", "")));

        List<KuwoFavoriteStore.Folder> folders = KuwoFavoriteStore.load(context);
        assertEquals(1, folders.get(folder).songs.size());
        assertTrue(folders.get(0).songs.isEmpty()); // 默认收藏夹不受影响
        KuwoSong saved = folders.get(folder).songs.get(0);
        assertEquals(228908L, saved.id);
        assertEquals("晴天", saved.name);
        assertEquals("周杰伦", saved.artist);
        assertEquals(269, saved.durationSec);
        assertEquals("https://img4.kuwo.cn/star/albumcover/300/a.jpg", saved.coverUrl);
        assertEquals(1, saved.qualities.size());
        assertEquals(320, saved.qualities.get(0).bitrate);
        assertEquals("mp3", saved.qualities.get(0).format);
        assertEquals("320K MP3", saved.qualities.get(0).label);
        assertEquals(123456L, saved.qualities.get(0).sizeBytes);

        assertTrue(KuwoFavoriteStore.removeSong(context, folder, 228908L));
        assertFalse(KuwoFavoriteStore.removeSong(context, folder, 228908L));
        assertTrue(KuwoFavoriteStore.load(context).get(folder).songs.isEmpty());
    }

    @Test
    public void movesSongBetweenFoldersAndKeepsSingleMembership() {
        int defaultFolder = 0;
        int running = KuwoFavoriteStore.createFolder(context, "跑步歌单");
        KuwoSong song = song(228908L, "晴天", "周杰伦");
        assertEquals(KuwoFavoriteStore.ADDED, KuwoFavoriteStore.moveSong(context, song, defaultFolder));
        assertEquals(KuwoFavoriteStore.DUPLICATE, KuwoFavoriteStore.moveSong(context, song, defaultFolder));
        assertEquals(defaultFolder, KuwoFavoriteStore.indexOfSongFolder(context, song.id));
        assertEquals(KuwoFavoriteStore.DEFAULT_FOLDER_NAME,
                KuwoFavoriteStore.folderNameOfSong(context, song.id));

        //迁移到另一个收藏夹：原收藏夹移除，只保留在新收藏夹
        assertEquals(KuwoFavoriteStore.MOVED, KuwoFavoriteStore.moveSong(context, song, running));
        List<KuwoFavoriteStore.Folder> folders = KuwoFavoriteStore.load(context);
        assertTrue(folders.get(defaultFolder).songs.isEmpty());
        assertEquals(1, folders.get(running).songs.size());
        assertEquals(running, KuwoFavoriteStore.indexOfSongFolder(context, song.id));
        assertEquals("跑步歌单", KuwoFavoriteStore.folderNameOfSong(context, song.id));
        assertEquals(KuwoFavoriteStore.DUPLICATE, KuwoFavoriteStore.moveSong(context, song, running));

        assertTrue(KuwoFavoriteStore.removeSongFromAll(context, song.id));
        assertEquals(-1, KuwoFavoriteStore.indexOfSongFolder(context, song.id));
        assertEquals("", KuwoFavoriteStore.folderNameOfSong(context, song.id));
        assertFalse(KuwoFavoriteStore.removeSongFromAll(context, song.id));
        assertEquals(KuwoFavoriteStore.FAILED, KuwoFavoriteStore.moveSong(context, song, 99));
    }

    @Test
    public void fileRoundTripAndCorruptFileFallsBackToEmpty() throws Exception {
        File file = new File(context.getCacheDir(), "favorite_roundtrip.json");
        if (file.exists()) assertTrue(file.delete());
        KuwoFavoriteStore.Folder folder = new KuwoFavoriteStore.Folder();
        folder.name = "收藏夹A";
        folder.songs.add(song(1, "甲", "歌手"));
        java.util.List<KuwoFavoriteStore.Folder> folders = new java.util.ArrayList<>();
        folders.add(folder);
        assertTrue(KuwoFavoriteStore.saveToFile(file, folders));
        List<KuwoFavoriteStore.Folder> loaded = KuwoFavoriteStore.loadFromFile(file);
        assertEquals(1, loaded.size());
        assertEquals("收藏夹A", loaded.get(0).name);
        assertEquals("甲", loaded.get(0).songs.get(0).name);

        File corrupt = new File(context.getCacheDir(), "favorite_corrupt.json");
        try (FileOutputStream out = new FileOutputStream(corrupt)) {
            out.write("{not json".getBytes(StandardCharsets.UTF_8));
        }
        assertNotNull(KuwoFavoriteStore.loadFromFile(corrupt));
        assertTrue(KuwoFavoriteStore.loadFromFile(corrupt).isEmpty());
        assertTrue(KuwoFavoriteStore.loadFromFile(new File(context.getCacheDir(), "absent.json")).isEmpty());
    }
}
