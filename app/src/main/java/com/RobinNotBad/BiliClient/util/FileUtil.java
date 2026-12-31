package com.RobinNotBad.BiliClient.util;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.util.Log;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.RobinNotBad.BiliClient.BiliTerminal;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Objects;

//用于清除缓存，因为glide实际上会往本地存不少缩略图，时间一长就会爆炸
//清除调用我放在了每次刷新推荐页

public class FileUtil {
    public static void clearCache(Context context) {
        File cacheDir = context.getCacheDir();
        if (cacheDir.exists() && Objects.requireNonNull(cacheDir.listFiles()).length != 0)
            deleteFolder(cacheDir);
        Log.e("debug", "清除了缓存");
    }

    public static void deleteFolder(File folder) {
        if (folder == null || !folder.exists()) return;

        if (folder.isFile()) {
            folder.delete();
            return;
        }

        File[] templist = folder.listFiles();
        if (templist != null) {
            for (File file : templist) {
                //无论是否为空都递归：空目录在递归末尾会被直接删除
                //（原先仅对非空目录递归，空子目录残留会导致父目录删除失败）
                deleteFolder(file);
            }
        }
        folder.delete();
    }

    public static String readString(File file) {
        if (file == null || !file.exists() || !file.canRead() || !file.isFile()) return null;
        try (FileInputStream inputStream = new FileInputStream(file);
             FileChannel channel = inputStream.getChannel()) {
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            ByteBuffer buffer = ByteBuffer.allocate(1 << 13);
            int i;
            while ((i = channel.read(buffer)) != -1) {
                buffer.flip();
                outputStream.write(buffer.array(), 0, i);
                buffer.clear();
            }
            //用字符串形式：toString(Charset)在API33以下不存在
            return outputStream.toString("UTF-8");
        } catch (Exception e) {
            Log.e("FileUtil", "readString failed: " + file);
            return null;
        }
    }

    public static boolean checkStoragePermission() {
        int sdk = Build.VERSION.SDK_INT;
        if (sdk < 17) return true;
        Context context = BiliTerminal.context;
        return ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    public static final int STORAGE_PERMISSION_REQUEST_CODE = 100;

    public static void requestStoragePermission(Activity activity) {
        ActivityCompat.requestPermissions(activity, new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE}, STORAGE_PERMISSION_REQUEST_CODE);
    }

    /** Lookup only; storage statistics must not create or delete .nomedia. */
    public static File configuredVideoPath(Context context) {
        return new File(SharedPreferencesUtil.getString("save_path_video",
                Environment.getExternalStorageDirectory() + "/Android/media/" + context.getPackageName() + "/"));
    }

    public static File getVideoDownloadPath() {
        File path = configuredVideoPath(BiliTerminal.context);
        prepareVideoDownloadPath(path, null);
        return path;
    }

    // DownloadActivity passes the once-captured path, after checking its private-cache boundary.
    public static void prepareVideoDownloadPath(File path, AudioCacheWriteBoundary boundary) {
        try {
            File nomedia = new File(path, ".nomedia");
            AudioCacheWriteBoundary.BoundFile bound = boundary == null ? null : boundary.bind(nomedia);
            if (boundary != null && bound == null) return;
            if (bound != null) nomedia = bound.target();
            //此前 else-if 顺序写反：设置开启且 .nomedia 已存在时会走进 else 分支把文件删掉，
            //默认开启的"不进相册"实际处于"建了又删"的震荡态，相册扫描可能捡到下载的视频
            boolean hidden = SharedPreferencesUtil.getBoolean("save_ban_gallery", true);
            if (bound != null && !bound.current()) return;
            if (hidden) {
                if (!nomedia.exists()) nomedia.createNewFile();
            } else if (nomedia.exists()) nomedia.delete();
        } catch (Exception ignored) {
        }
    }

    public static File getVideoDownloadPath(String title, String child) {
        File parentFolder = new File(getVideoDownloadPath(), stringToFile(title));
        if (child == null || child.isEmpty()) return parentFolder;
        return new File(parentFolder, stringToFile(child));
    }

    public static File getPicturePath() {
        return new File(SharedPreferencesUtil.getString("save_path_pictures", Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES) + "/哔哩终端/"));
    }

    public static File getDownloadPath() {
        return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
    }

    public static void requireTFCardPermission() {

    }

    public static String stringToFile(String str) {
        return str.substring(0, Math.min(85, str.length()))    //防止长度溢出
                .replace("|", "｜")
                .replace(":", "：")
                .replace("*", "﹡")
                .replace("?", "？")
                .replace("\"", "”")
                .replace("<", "＜")
                .replace(">", "＞")
                .replace("/", "／")
                .replace("\\", "＼")
                .replace("..", "．");    //服务器返回的标题进目录名，防路径穿越到下载根目录之外
    }

    public static String getFileNameFromLink(String link) {
        int length = link.length();
        for (int i = length - 1; i > 0; i--) {
            if (link.charAt(i) == '/') {
                return link.substring(i + 1);
            }
        }
        return "fail";
    }

    public static String getFileFirstName(String file) {
        for (int i = 0; i < file.length(); i++) {
            if (file.charAt(i) == '.') {
                return file.substring(0, i);
            }
        }
        return "fail";
    }
}
