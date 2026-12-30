package com.RobinNotBad.BiliClient.api;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;
import androidx.exifinterface.media.ExifInterface;

import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.NetWorkUtil;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.InputStream;

import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * B站图床上传（web端 upload_bfs 接口，动态图片与评论图片共用）
 * 动态业务 biz=new_dyn，评论业务 biz=new_reply，私信业务 biz=im
 */
public class ImageApi {

    public static final String BIZ_DYNAMIC = "new_dyn";
    public static final String BIZ_REPLY = "new_reply";
    public static final String BIZ_IM = "im";

    /**单张本地图片读取后的产物，用于上传*/
    public static class PreparedImage {
        public final byte[] data;
        public final String fileName;
        public final String mimeType;

        public PreparedImage(byte[] data, String fileName, String mimeType) {
            this.data = data;
            this.fileName = fileName;
            this.mimeType = mimeType;
        }
    }

    /**上传成功后的图片信息，转成动态/评论发布接口需要的JSON*/
    public static class UploadedImage {
        public String url;
        public int width;
        public int height;
        public double sizeKB;

        /**发布动态时 dyn_req.pics 数组元素的格式*/
        public JSONObject toDynamicPicJson() throws JSONException {
            return new JSONObject()
                    .put("img_src", url)
                    .put("img_width", width)
                    .put("img_height", height)
                    .put("img_size", sizeKB);
        }

        /**发布图片评论时 pictures 数组元素的格式（web 端用 img_src，不是 img_url）*/
        public JSONObject toReplyPicJson() throws JSONException {
            return new JSONObject()
                    .put("img_src", url)
                    .put("img_width", width)
                    .put("img_height", height)
                    .put("img_size", sizeKB);
        }
    }

    /**
     * 读取本地图片并整理成可上传的格式：
     * gif 原样透传（保住动图），png 不大时原样透传（保住透明通道），
     * 其余解码后按最长边2048缩放、按EXIF方向转正，重压缩为jpg。
     */
    public static PreparedImage prepareImage(Context context, Uri uri) throws IOException {
        return prepare(context, uri, false);
    }

    /** 头像接口固定 JPEG，保持最长边 1080 的既有采样策略。 */
    public static PreparedImage prepareAvatar(Context context, Uri uri) throws IOException {
        return prepare(context, uri, true);
    }

    private static final int MAX_SOURCE = 25 * 1024 * 1024;

    // Cloud/document providers can report an unknown length. Snapshot one bounded stream
    // in private cache; image bounds, EXIF and pixels must come from the same selection.
    private static PreparedImage prepare(Context context, Uri uri, boolean avatar) throws IOException {
        File snapshot = File.createTempFile("upload-image-", ".tmp", context.getCacheDir());
        try {
            snapshot(context, uri, snapshot);
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(snapshot.getPath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("无法解码图片");
            long now = System.currentTimeMillis();
            if (!avatar) {
                // Use decoded content, not a provider's unverified filename or MIME.
                String mime = bounds.outMimeType;
                if (mime == null) {
                    byte[] header = new byte[(int) Math.min(12, snapshot.length())];
                    try (DataInputStream in = new DataInputStream(new FileInputStream(snapshot))) { in.readFully(header); }
                    mime = sniffMimeType(header);
                }
                boolean gif = "image/gif".equalsIgnoreCase(mime);
                if (gif && snapshot.length() > 20 * 1024 * 1024) throw new IOException("GIF过大（超过20MB）");
                boolean png = "image/png".equalsIgnoreCase(mime) && snapshot.length() <= 8 * 1024 * 1024;
                if (gif || png) {
                    // Raw passthrough only after validating format and exact local file length.
                    byte[] data = new byte[(int) snapshot.length()];
                    try (DataInputStream in = new DataInputStream(new FileInputStream(snapshot))) { in.readFully(data); }
                    return new PreparedImage(data, "img_" + now + (gif ? ".gif" : ".png"), gif ? "image/gif" : "image/png");
                }
            }
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = calcInSampleSize(bounds, avatar ? 1080 : 2048);
            Bitmap bitmap = BitmapFactory.decodeFile(snapshot.getPath(), opt);
            if (bitmap == null) throw new IOException("无法解码图片");
            bitmap = rotateByExif(snapshot, bitmap);
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)) throw new IOException("无法压缩图片");
                return new PreparedImage(out.toByteArray(), (avatar ? "avatar_" : "img_") + now + ".jpg", "image/jpeg");
            } finally {
                bitmap.recycle();
            }
        } finally {
            if (!snapshot.delete() && snapshot.exists()) Logu.w("无法清理临时图片");
        }
    }

    private static void snapshot(Context context, Uri uri, File dest) throws IOException {
        AssetFileDescriptor opened;
        try {
            opened = context.getContentResolver().openAssetFileDescriptor(uri, "r");
        } catch (FileNotFoundException notInspectable) {
            opened = null;
        }
        try (AssetFileDescriptor fd = opened) {
            if (fd != null && fd.getLength() > MAX_SOURCE) throw new IOException("图片过大（超过25MB），无法上传");
            try (InputStream in = fd == null ? context.getContentResolver().openInputStream(uri) : fd.createInputStream();
                 FileOutputStream out = new FileOutputStream(dest)) {
                if (in == null) throw new IOException("无法读取图片");
                byte[] buffer = new byte[8192];
                int total = 0;
                for (;;) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("已取消读取图片");
                    int count = in.read(buffer, 0, Math.min(buffer.length, MAX_SOURCE - total + 1));
                    if (count < 0) break;
                    if (count == 0) throw new IOException("无法读取图片");
                    total += count;
                    if (total > MAX_SOURCE) throw new IOException("图片过大（超过25MB），无法上传");
                    out.write(buffer, 0, count);
                }
                if (total == 0) throw new IOException("无法读取图片");
            }
        }
    }

    /**上传图片到B站图床，返回图片外链与尺寸信息（动态/评论：带 category=daily）*/
    public static UploadedImage uploadImage(byte[] imageData, String fileName, String mimeType, String biz) throws IOException, JSONException {
        return uploadImage(imageData, fileName, mimeType, biz, "daily");
    }

    /**category 传 null 时省略该字段（私信 biz=im 不带 category，与 PiliPlus 一致）*/
    public static UploadedImage uploadImage(byte[] imageData, String fileName, String mimeType, String biz, String category) throws IOException, JSONException {
        String csrf = NetWorkUtil.getLoginCsrf();
        String url = "https://api.bilibili.com/x/dynamic/feed/draw/upload_bfs";

        RequestBody fileBody = RequestBody.create(MediaType.parse(mimeType), imageData);
        MultipartBody.Builder multipartBuilder = new MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("file_up", fileName, fileBody)
                .addFormDataPart("biz", biz);
        if (category != null) multipartBuilder.addFormDataPart("category", category);
        multipartBuilder.addFormDataPart("csrf", csrf);
        MultipartBody multipartBody = multipartBuilder.build();

        Request.Builder requestBuilder = new Request.Builder().url(url).post(multipartBody);
        for (int i = 0; i < NetWorkUtil.webHeaders.size(); i += 2)
            requestBuilder.addHeader(NetWorkUtil.webHeaders.get(i), NetWorkUtil.webHeaders.get(i + 1));
        //okhttp会依据MultipartBody自动覆盖Content-Type，这里手动塞进去的通用头里没有该项，无需处理

        //try-with-resources：此前上传响应从不关闭
        UploadedImage image;
        try (Response resp = NetWorkUtil.getOkHttpInstance().newCall(requestBuilder.build()).execute()) {
            ResponseBody body = resp.body();
            if (body == null) throw new IOException("上传响应为空");
            String json = body.string();
            //只记录长度不打响应体：登录态下响应可能含用户内容
            Logu.v("upload_bfs respLen=" + json.length());

            JSONObject result = new JSONObject(json);
            int code = result.optInt("code", -1);
            if (code != 0) throw new IOException("图片上传失败：" + result.optString("message", String.valueOf(code)));
            JSONObject data = result.optJSONObject("data");
            if (data == null) throw new IOException("图片上传失败：data为空");

            image = new UploadedImage();
            image.url = data.optString("image_url", "");
            image.width = data.optInt("image_width", 0);
            image.height = data.optInt("image_height", 0);
            image.sizeKB = data.optDouble("img_size", Math.round(imageData.length / 1024.0 * 10) / 10.0);
        }

        if (image.url.startsWith("http://")) image.url = "https://" + image.url.substring(7);
        if (image.url.isEmpty()) throw new IOException("图片上传失败：未返回图片链接");
        return image;
    }

    private static String sniffMimeType(byte[] raw) {
        if (raw.length >= 6 && raw[0] == 'G' && raw[1] == 'I' && raw[2] == 'F') return "image/gif";
        if (raw.length >= 12 && raw[0] == 'R' && raw[1] == 'I' && raw[2] == 'F' && raw[3] == 'F'
                && raw[8] == 'W' && raw[9] == 'E' && raw[10] == 'B' && raw[11] == 'P') return "image/webp";
        if (raw.length >= 8 && raw[0] == (byte) 0x89 && raw[1] == 'P' && raw[2] == 'N' && raw[3] == 'G') return "image/png";
        if (raw.length >= 3 && raw[0] == (byte) 0xFF && raw[1] == (byte) 0xD8 && raw[2] == (byte) 0xFF) return "image/jpeg";
        if (raw.length >= 2 && raw[0] == 'B' && raw[1] == 'M') return "image/bmp";
        return "image/jpeg";
    }

    private static int calcInSampleSize(BitmapFactory.Options options, int maxSide) {
        int side = Math.max(options.outWidth, options.outHeight);
        int inSampleSize = 1;
        while (side / (inSampleSize * 2) >= maxSide) inSampleSize *= 2;
        return inSampleSize;
    }

    private static Bitmap rotateByExif(File snapshot, Bitmap bitmap) {
        try (InputStream in = new FileInputStream(snapshot)) {
            int orientation = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            int degrees = 0;
            switch (orientation) {
                case ExifInterface.ORIENTATION_ROTATE_90: degrees = 90; break;
                case ExifInterface.ORIENTATION_ROTATE_180: degrees = 180; break;
                case ExifInterface.ORIENTATION_ROTATE_270: degrees = 270; break;
            }
            if (degrees == 0) return bitmap;
            Matrix matrix = new Matrix();
            matrix.postRotate(degrees);
            Bitmap rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            if (rotated != bitmap) bitmap.recycle();
            return rotated;
        } catch (Exception e) {
            return bitmap;
        }
    }
}
