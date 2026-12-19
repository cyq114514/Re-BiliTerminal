package com.RobinNotBad.BiliClient.util;

import android.content.ActivityNotFoundException;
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
            launcher.launch(BuiltinImagePickerActivity.intent(owner, maxImages));
        } catch (IllegalStateException ignored) {
            // The page's result launcher has already been destroyed.
        } catch (ActivityNotFoundException | SecurityException ignored) {
            MsgUtil.showMsg(owner.getString(R.string.builtin_picker_launch_error));
        }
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
