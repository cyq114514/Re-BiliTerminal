package com.RobinNotBad.BiliClient.util;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;

import com.RobinNotBad.BiliClient.model.KuwoSong;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 酷我音乐本地收藏夹存储：应用私有目录下的 JSON 文件（不联网、不涉及账号）。
 *
 * <p>结构：{@code [{ "name": "默认", "songs": [KuwoSong...] }]}。
 * 数据量很小，但文件读写必须放在后台线程：UI 调用 {@code *Async} 版本，回调在主线程。
 * 写入先完整落临时文件并 sync，再同目录原子替换；重命名失败时保留旧文件，不出现先删后写丢数据。
 */
public final class KuwoFavoriteStore {

    /** 新收藏了一首 */
    public static final int ADDED = 1;
    /** 歌曲已在该收藏夹中（按酷我 rid 去重） */
    public static final int DUPLICATE = 0;
    /** 收藏夹不存在 / 写文件失败 */
    public static final int FAILED = -1;
    /** 从其它收藏夹迁移到了目标收藏夹 */
    public static final int MOVED = 2;

    /** 首次使用自动创建的默认收藏夹名称 */
    public static final String DEFAULT_FOLDER_NAME = "默认收藏夹";

    private static final String FILE_NAME = "kuwo_favorites.json";
    private static final int MAX_NAME_LENGTH = 30;

    /** 一个收藏夹 */
    public static class Folder {
        public String name = "";
        public final List<KuwoSong> songs = new ArrayList<>();
    }

    private KuwoFavoriteStore() {
    }

    private static File storeFile(Context context) {
        return new File(context.getFilesDir(), FILE_NAME);
    }

    /**
     * 读取全部收藏夹（文件缺失/损坏时自动补一个默认收藏夹，不抛异常）。
     * 首次进入收藏页至少有一个「默认收藏夹」，不依赖用户先手动创建。
     */
    public static synchronized List<Folder> load(Context context) {
        if (context == null) return new ArrayList<>();
        List<Folder> folders = loadFromFile(storeFile(context));
        if (folders.isEmpty()) {
            Folder folder = new Folder();
            folder.name = DEFAULT_FOLDER_NAME;
            folders.add(folder);
            save(context, folders);
        }
        return folders;
    }

    /** 新建收藏夹；重名或写盘失败返回 -1，成功返回新收藏夹下标。 */
    public static synchronized int createFolder(Context context, String rawName) {
        if (context == null) return -1;
        String name = cleanName(rawName);
        if (name.isEmpty()) return -1;
        List<Folder> folders = load(context);
        if (indexOfName(folders, name, -1) >= 0) return -1;
        Folder folder = new Folder();
        folder.name = name;
        folders.add(folder);
        if (!save(context, folders)) return -1;
        return folders.size() - 1;
    }

    /** 重命名收藏夹；不存在、重名或写盘失败返回 false。 */
    public static synchronized boolean renameFolder(Context context, int index, String rawName) {
        if (context == null) return false;
        String name = cleanName(rawName);
        if (name.isEmpty()) return false;
        List<Folder> folders = load(context);
        if (index < 0 || index >= folders.size()) return false;
        if (indexOfName(folders, name, index) >= 0) return false;
        folders.get(index).name = name;
        return save(context, folders);
    }

    /** 删除收藏夹；不存在、仅剩最后一个或写盘失败返回 false。 */
    public static synchronized boolean deleteFolder(Context context, int index) {
        List<Folder> folders = load(context);
        if (index < 0 || index >= folders.size()) return false;
        if (folders.size() <= 1) return false;
        folders.remove(index);
        return save(context, folders);
    }

    /** 收藏歌曲到指定收藏夹：{@link #ADDED}/{@link #DUPLICATE}/{@link #FAILED}。 */
    public static synchronized int addSong(Context context, int folderIndex, KuwoSong song) {
        if (context == null || song == null || song.id <= 0) return FAILED;
        List<Folder> folders = load(context);
        if (folderIndex < 0 || folderIndex >= folders.size()) return FAILED;
        Folder folder = folders.get(folderIndex);
        for (KuwoSong existing : folder.songs) {
            if (existing != null && existing.id == song.id) return DUPLICATE;
        }
        folder.songs.add(song);
        return save(context, folders) ? ADDED : FAILED;
    }

    /**
     * 把歌曲收藏/迁移到目标收藏夹：目标里没有就加入，同时从其它收藏夹移除（歌曲只保留在一个收藏夹）。
     *
     * @return {@link #ADDED} 新收藏；{@link #MOVED} 从其它收藏夹迁移过来；
     *         {@link #DUPLICATE} 已在目标收藏夹且别处没有；{@link #FAILED} 失败
     */
    public static synchronized int moveSong(Context context, KuwoSong song, int targetIndex) {
        if (context == null || song == null || song.id <= 0) return FAILED;
        List<Folder> folders = load(context);
        if (targetIndex < 0 || targetIndex >= folders.size()) return FAILED;
        boolean inTarget = false;
        boolean removedFromOther = false;
        for (int i = 0; i < folders.size(); i++) {
            Folder folder = folders.get(i);
            boolean contains = containsSong(folder, song.id);
            if (i == targetIndex) {
                inTarget = contains;
            } else if (contains) {
                removeSongFromFolder(folder, song.id);
                removedFromOther = true;
            }
        }
        if (inTarget && !removedFromOther) return DUPLICATE;
        if (!inTarget) folders.get(targetIndex).songs.add(song);
        if (!save(context, folders)) return FAILED;
        return removedFromOther ? MOVED : ADDED;
    }

    /** 歌曲所在的第一个收藏夹下标；不在任何收藏夹返回 -1。 */
    public static synchronized int indexOfSongFolder(Context context, long songId) {
        if (context == null || songId <= 0) return -1;
        List<Folder> folders = load(context);
        for (int i = 0; i < folders.size(); i++) {
            if (containsSong(folders.get(i), songId)) return i;
        }
        return -1;
    }

    /** 歌曲所在收藏夹名称；未收藏返回空串。 */
    public static synchronized String folderNameOfSong(Context context, long songId) {
        if (context == null || songId <= 0) return "";
        List<Folder> folders = load(context);
        for (Folder folder : folders) {
            if (containsSong(folder, songId)) return folder.name == null ? "" : folder.name;
        }
        return "";
    }

    /** 从所有收藏夹移除该歌曲（取消收藏）；至少移出一处返回 true。 */
    public static synchronized boolean removeSongFromAll(Context context, long songId) {
        if (context == null || songId <= 0) return false;
        List<Folder> folders = load(context);
        boolean removed = false;
        for (Folder folder : folders) {
            if (removeSongFromFolder(folder, songId)) removed = true;
        }
        if (!removed) return false;
        return save(context, folders);
    }

    private static boolean containsSong(Folder folder, long songId) {
        if (folder == null || folder.songs == null) return false;
        for (KuwoSong song : folder.songs) {
            if (song != null && song.id == songId) return true;
        }
        return false;
    }

    private static boolean removeSongFromFolder(Folder folder, long songId) {
        if (folder == null || folder.songs == null) return false;
        for (int i = 0; i < folder.songs.size(); i++) {
            KuwoSong song = folder.songs.get(i);
            if (song != null && song.id == songId) {
                folder.songs.remove(i);
                return true;
            }
        }
        return false;
    }

    /** 从收藏夹移除歌曲；不存在或写盘失败返回 false。 */
    public static synchronized boolean removeSong(Context context, int folderIndex, long songId) {
        List<Folder> folders = load(context);
        if (folderIndex < 0 || folderIndex >= folders.size()) return false;
        List<KuwoSong> songs = folders.get(folderIndex).songs;
        for (int i = 0; i < songs.size(); i++) {
            KuwoSong song = songs.get(i);
            if (song != null && song.id == songId) {
                songs.remove(i);
                return save(context, folders);
            }
        }
        return false;
    }

    // ==================== 后台异步接口（UI 线程只调这些，不在主线程读写文件） ====================

    /** 异步操作回调：始终在主线程触发。 */
    public interface Callback<T> {
        void onResult(T value);
    }

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static Context appContext(Context context) {
        if (context == null) return null;
        Context app = context.getApplicationContext();
        return app == null ? context : app;
    }

    private static <T> void deliver(Callback<T> callback, T value) {
        if (callback == null) return;
        MAIN_HANDLER.post(() -> callback.onResult(value));
    }

    public static void loadAsync(final Context context, final Callback<List<Folder>> callback) {
        final Context app = appContext(context);
        CenterThreadPool.run(() -> {
            List<Folder> result;
            try {
                result = load(app);
            } catch (Throwable t) {
                result = new ArrayList<>();
            }
            deliver(callback, result);
        });
    }

    public static void createFolderAsync(final Context context, final String rawName,
                                         final Callback<Integer> callback) {
        final Context app = appContext(context);
        CenterThreadPool.run(() -> {
            int result;
            try {
                result = createFolder(app, rawName);
            } catch (Throwable t) {
                result = -1;
            }
            deliver(callback, result);
        });
    }

    public static void renameFolderAsync(final Context context, final int index, final String rawName,
                                         final Callback<Boolean> callback) {
        final Context app = appContext(context);
        CenterThreadPool.run(() -> {
            boolean result;
            try {
                result = renameFolder(app, index, rawName);
            } catch (Throwable t) {
                result = false;
            }
            deliver(callback, result);
        });
    }

    public static void deleteFolderAsync(final Context context, final int index,
                                         final Callback<Boolean> callback) {
        final Context app = appContext(context);
        CenterThreadPool.run(() -> {
            boolean result;
            try {
                result = deleteFolder(app, index);
            } catch (Throwable t) {
                result = false;
            }
            deliver(callback, result);
        });
    }

    public static void moveSongAsync(final Context context, final KuwoSong song, final int targetIndex,
                                     final Callback<Integer> callback) {
        final Context app = appContext(context);
        CenterThreadPool.run(() -> {
            int result;
            try {
                result = moveSong(app, song, targetIndex);
            } catch (Throwable t) {
                result = FAILED;
            }
            deliver(callback, result);
        });
    }

    public static void removeSongAsync(final Context context, final int folderIndex, final long songId,
                                       final Callback<Boolean> callback) {
        final Context app = appContext(context);
        CenterThreadPool.run(() -> {
            boolean result;
            try {
                result = removeSong(app, folderIndex, songId);
            } catch (Throwable t) {
                result = false;
            }
            deliver(callback, result);
        });
    }

    public static void folderNameOfSongAsync(final Context context, final long songId,
                                             final Callback<String> callback) {
        final Context app = appContext(context);
        CenterThreadPool.run(() -> {
            String result;
            try {
                result = folderNameOfSong(app, songId);
            } catch (Throwable t) {
                result = "";
            }
            deliver(callback, result);
        });
    }

    // ==================== 文件读写（包内可见，单测直接测） ====================

    static List<Folder> loadFromFile(File file) {
        List<Folder> folders = new ArrayList<>();
        if (file == null || !file.exists()) return folders;
        try {
            String text = readUtf8(file);
            if (text.trim().isEmpty()) return folders;
            JSONArray array = new JSONArray(text);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                Folder folder = new Folder();
                folder.name = item.optString("name", "");
                JSONArray songs = item.optJSONArray("songs");
                if (songs != null) {
                    for (int j = 0; j < songs.length(); j++) {
                        JSONObject so = songs.optJSONObject(j);
                        KuwoSong song = songFromJson(so);
                        if (song != null) folder.songs.add(song);
                    }
                }
                folders.add(folder);
            }
        } catch (Throwable ignored) {
            //文件损坏按空收藏处理，不让打开收藏页崩溃
            return new ArrayList<>();
        }
        return folders;
    }

    /** 原子替换实现（单测可注入失败，验证旧文件不会被提前删除）。 */
    interface FileReplacer {
        boolean replace(File source, File target);
    }

    static boolean saveToFile(File file, List<Folder> folders) {
        return saveToFile(file, folders, File::renameTo);
    }

    static boolean saveToFile(File file, List<Folder> folders, FileReplacer replacer) {
        if (file == null || replacer == null) return false;
        File temp = null;
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) return false;
            JSONArray array = new JSONArray();
            if (folders != null) {
                for (Folder folder : folders) {
                    JSONObject item = new JSONObject();
                    item.put("name", folder.name == null ? "" : folder.name);
                    JSONArray songs = new JSONArray();
                    for (KuwoSong song : folder.songs) {
                        JSONObject so = songToJson(song);
                        if (so != null) songs.put(so);
                    }
                    item.put("songs", songs);
                    array.put(item);
                }
            }
            temp = new File(file.getAbsolutePath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(array.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            // 不先删除旧文件：同目录 rename 在 Android/Linux 上是原子替换；
            // 失败时旧收藏保持原样，只清理临时文件，避免丢整份收藏。
            if (!replacer.replace(temp, file)) {
                temp.delete();
                return false;
            }
            return true;
        } catch (Throwable ignored) {
            if (temp != null) temp.delete();
            return false;
        }
    }

    private static boolean save(Context context, List<Folder> folders) {
        return saveToFile(storeFile(context), folders);
    }

    // ==================== JSON ====================

    static JSONObject songToJson(KuwoSong song) {
        if (song == null) return null;
        try {
            JSONObject o = new JSONObject();
            o.put("id", song.id);
            o.put("name", song.name == null ? "" : song.name);
            o.put("artist", song.artist == null ? "" : song.artist);
            o.put("album", song.album == null ? "" : song.album);
            o.put("albumId", song.albumId == null ? "" : song.albumId);
            o.put("duration", song.durationSec);
            o.put("cover", song.coverUrl == null ? "" : song.coverUrl);
            JSONArray qualities = new JSONArray();
            for (KuwoSong.Quality quality : song.qualities) {
                if (quality == null) continue;
                JSONObject q = new JSONObject();
                q.put("bitrate", quality.bitrate);
                q.put("format", quality.format == null ? "" : quality.format);
                q.put("size", quality.sizeBytes);
                q.put("label", quality.label == null ? "" : quality.label);
                qualities.put(q);
            }
            o.put("qualities", qualities);
            return o;
        } catch (JSONException e) {
            return null;
        }
    }

    static KuwoSong songFromJson(JSONObject o) {
        if (o == null) return null;
        long id = o.optLong("id", 0);
        if (id <= 0) return null;
        KuwoSong song = new KuwoSong();
        song.id = id;
        song.name = o.optString("name", "");
        song.artist = o.optString("artist", "");
        song.album = o.optString("album", "");
        song.albumId = o.optString("albumId", "");
        song.durationSec = o.optInt("duration", 0);
        song.coverUrl = o.optString("cover", "");
        JSONArray qualities = o.optJSONArray("qualities");
        if (qualities != null) {
            for (int i = 0; i < qualities.length(); i++) {
                JSONObject q = qualities.optJSONObject(i);
                if (q == null) continue;
                KuwoSong.Quality quality = new KuwoSong.Quality();
                quality.bitrate = q.optInt("bitrate", 0);
                quality.format = q.optString("format", "");
                quality.sizeBytes = q.optLong("size", 0);
                quality.label = q.optString("label", "");
                song.qualities.add(quality);
            }
        }
        return song;
    }

    // ==================== 小工具 ====================

    private static String cleanName(String raw) {
        if (raw == null) return "";
        String name = raw.trim();
        if (name.length() > MAX_NAME_LENGTH) name = name.substring(0, MAX_NAME_LENGTH).trim();
        return name;
    }

    private static int indexOfName(List<Folder> folders, String name, int excludeIndex) {
        for (int i = 0; i < folders.size(); i++) {
            if (i == excludeIndex) continue;
            Folder folder = folders.get(i);
            if (folder != null && name.equals(folder.name)) return i;
        }
        return -1;
    }

    @NonNull
    private static String readUtf8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[4096];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
