package com.RobinNotBad.BiliClient.util;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.image.BuiltinImagePickerActivity;

import java.util.List;

/** All image callers use the private local picker; other file types keep their existing flow. */
public final class PickImageUtil {
    private static final ActivityResultContracts.GetMultipleContents PARSER =
            new ActivityResultContracts.GetMultipleContents();

    private PickImageUtil() {}

    public static ActivityResultLauncher<Intent> registerSingle(ComponentActivity owner,
                                                               ActivityResultCallback<Uri> callback) {
        return registerMultiple(owner, uris -> callback.onActivityResult(uris.isEmpty() ? null : uris.get(0)));
    }

    public static ActivityResultLauncher<Intent> registerMultiple(ComponentActivity owner,
                                                                 ActivityResultCallback<List<Uri>> callback) {
        return owner.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result ->
                callback.onActivityResult(PARSER.parseResult(result.getResultCode(), result.getData())));
    }

    public static void launchImage(ComponentActivity owner, ActivityResultLauncher<Intent> launcher,
                                   int maxImages) {
        if (owner.isFinishing() || owner.isDestroyed()) return;
        if (maxImages < 1) {
            MsgUtil.showMsg(owner.getString(R.string.builtin_picker_limit_reached));
            return;
        }
        try {
            //设置开关：默认使用内置图片选择器；关闭时回退系统自带图片选择器。
            //两者返回的数据都经 PARSER(GetMultipleContents) 解析，结果格式一致。
            launcher.launch(imagePickerIntent(owner, maxImages));
        } catch (IllegalStateException ignored) {
            // The page's result launcher has already been destroyed.
        } catch (ActivityNotFoundException | SecurityException ignored) {
            MsgUtil.showMsg(owner.getString(R.string.builtin_picker_launch_error));
        }
    }

    /**
     * 依据设置选择图片选择器：默认内置（本地 MediaStore 浏览，不上传原图）；
     * 关闭后用系统自带选择器（ACTION_GET_CONTENT，同样走多图结果解析）。
     */
    static Intent imagePickerIntent(Context owner, int maxImages) {
        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.USE_BUILTIN_IMAGE_PICKER, true)) {
            return BuiltinImagePickerActivity.intent(owner, maxImages);
        }
        Intent system = new Intent(Intent.ACTION_GET_CONTENT);
        system.setType("image/*");
        system.addCategory(Intent.CATEGORY_OPENABLE);
        system.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, maxImages > 1);
        //读权限由系统附在返回的 result intent 上（registerMultiple 已按此解析），
        //加在请求 intent 上的 FLAG_GRANT_READ_URI_PERMISSION 无效，故不设。
        return system;
    }

    /** Non-image callers keep their own fallback and result handling. */
    public static boolean launchSafe(ActivityResultLauncher<String> launcher, String mime) {
        if (launcher == null) return false;
        try {
            launcher.launch(mime);
            return true;
        } catch (RuntimeException error) {
            CrashTrace.log("选择器: 拉起失败 " + error.getClass().getSimpleName());
            return false;
        }
    }
}
