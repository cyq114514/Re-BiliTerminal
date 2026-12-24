package com.RobinNotBad.BiliClient.activity.video.local;

import com.RobinNotBad.BiliClient.model.LocalVideo;
import com.RobinNotBad.BiliClient.model.ShortVideoItem;
import com.RobinNotBad.BiliClient.util.FileUtil;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * 把已缓存的本地视频组装成「缓存刷视频」信息流条目。
 *
 * <p>一条缓存作品展开成它包含的每个视频分集（纯音频 {@code audio.m4a} 不进视频流）；
 * 每页优先使用分集目录自带的封面，没有就回落到作品封面。每次进入按随机顺序排列，
 * 让「刷」不太像按文件夹顺序点名；同一批缓存仍保证每集恰好出现一次。
 */
public final class LocalFeedItems {
    private LocalFeedItems() {
    }

    /** 读取当前缓存目录并组装信息流条目（随机顺序）。 */
    public static ArrayList<ShortVideoItem> load() {
        ArrayList<LocalVideo> videos = new ArrayList<>();
        File root = FileUtil.getVideoDownloadPath();
        LocalCacheScanner.scan(videos, root);
        ArrayList<ShortVideoItem> items = build(videos, null);
        for (java.util.Iterator<ShortVideoItem> it = items.iterator(); it.hasNext();) {
            ShortVideoItem item = it.next();
            if (!isReadableVideo(root, item.localPath)) {
                it.remove();
            } else {
                File cover = new File(item.cover == null ? "" : item.cover);
                // Missing or outside-root artwork must be a placeholder, not a path handed
                // to an image load that can log a failed private filename.
                if (!inside(root, cover) || !cover.isFile() || !cover.canRead()) item.cover = "";
            }
        }
        Collections.shuffle(items);
        return items;
    }

    /** 确定性入口：单元测试与调用方需要可复现顺序时传入随机源，null 表示不洗牌。 */
    public static ArrayList<ShortVideoItem> build(List<LocalVideo> videos, Random random) {
        ArrayList<ShortVideoItem> items = new ArrayList<>();
        if (videos == null) return items;
        for (LocalVideo video : videos) {
            if (video == null || video.audioOnly || video.videoFileList == null) continue;
            for (int i = 0; i < video.videoFileList.size(); i++) {
                String path = video.videoFileList.get(i);
                if (path == null || path.endsWith("audio.m4a")) continue;
                File media = new File(path);
                if (!isPlayableFile(media)) continue;
                ShortVideoItem item = new ShortVideoItem();
                item.localPath = media.getAbsolutePath();
                item.aid = 0;
                item.cid = 0;
                String page = video.pageList != null && i < video.pageList.size()
                        ? video.pageList.get(i) : "";
                boolean single = page == null || page.isEmpty();
                item.title = single ? String.valueOf(video.title)
                        : video.title + " · " + page;
                item.authorName = "本地缓存";
                item.desc = String.valueOf(video.title);
                File siblingCover = new File(media.getParentFile(), "cover.png");
                if (siblingCover.isFile()) item.cover = siblingCover.getAbsolutePath();
                else if (video.cover != null) item.cover = video.cover;
                items.add(item);
            }
        }
        if (random != null && items.size() > 1) Collections.shuffle(items, random);
        return items;
    }
    /** Recheck the current configured root at each open; cache deletion/download races are normal. */
    public static boolean isReadableVideo(File root, String path) {
        try {
            checkedReadableVideo(root, path);
            return true;
        } catch (IOException | SecurityException unavailable) {
            return false;
        }
    }

    /** Return the checked canonical file, not the caller's path. Never include a private path in an error. */
    static File checkedReadableVideo(File root, String path) throws IOException {
        if (root == null || path == null || path.isEmpty()) throw new IOException("Cache media unavailable");
        try {
            File requested = new File(path);
            File base = root.getCanonicalFile();
            File media = requested.getCanonicalFile();
            String prefix = base.getPath() + (base.getPath().endsWith(File.separator) ? "" : File.separator);
            if (!"video.mp4".equals(requested.getName()) || !media.getPath().startsWith(prefix)
                    || !isPlayableFile(requested) || !isPlayableFile(media)) {
                throw new IOException("Cache media unavailable");
            }
            return media;
        } catch (IOException | SecurityException unavailable) {
            throw new IOException("Cache media unavailable");
        }
    }

    private static boolean isPlayableFile(File media) {
        File parent = media.getParentFile();
        return parent != null && "video.mp4".equals(media.getName())
                && media.isFile() && media.canRead() && media.length() > 0
                && !new File(parent, ".DOWNLOADING").exists();
    }

    private static boolean inside(File root, File file) {
        try {
            String base = root.getCanonicalPath();
            String prefix = base.endsWith(File.separator) ? base : base + File.separator;
            return file.getCanonicalPath().startsWith(prefix);
        } catch (IOException | SecurityException unavailable) {
            return false;
        }
    }
}
