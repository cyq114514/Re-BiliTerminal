package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.os.Process;

import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.image.BuiltinImagePickerActivity;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Shared image-only route. Built-in unless explicitly changed in preferences. */
public final class PickImageUtil {
    private static final ActivityResultContracts.GetMultipleContents PARSER =
            new ActivityResultContracts.GetMultipleContents();

    private PickImageUtil() {}

    public static Request registerSingle(BaseActivity owner, ActivityResultCallback<Uri> callback) {
        return register(owner, true, uris -> callback.onActivityResult(uris.isEmpty() ? null : uris.get(0)));
    }

    public static Request registerMultiple(BaseActivity owner, ActivityResultCallback<List<Uri>> callback) {
        return register(owner, false, callback);
    }

    private static Request register(BaseActivity owner, boolean single, ActivityResultCallback<List<Uri>> callback) {
        ActivityResultContracts.StartActivityForResult contract = new ActivityResultContracts.StartActivityForResult();
        ActivityResultLauncher<Intent> builtin = owner.registerForActivityResult(contract, result ->
                callback.onActivityResult(PARSER.parseResult(result.getResultCode(), result.getData())));
        // One image request per owner. This stable, separate key does not renumber existing
        // emoji/font/etc. launchers or allow a late KitKat cancel to consume the fallback result.
        ActivityResultLauncher<Intent> external = owner.getActivityResultRegistry().register("rebili:image:external",
                owner, contract, result -> {
                    List<Uri> accepted = new ArrayList<>();
                    if (result.getResultCode() == Activity.RESULT_OK) {
                        Intent data = result.getData();
                        LinkedHashSet<Uri> candidates = new LinkedHashSet<>();
                        if (data != null) {
                            if (data.getData() != null) candidates.add(data.getData());
                            ClipData clip = data.getClipData();
                            for (int i = 0; clip != null && i < Math.min(9, clip.getItemCount()); i++)
                                candidates.add(clip.getItemAt(i).getUri());
                        }
                        for (Uri uri : candidates) {
                            if (externallyReadable(owner, uri)) accepted.add(uri);
                            if (accepted.size() == (single ? 1 : 9)) break;
                        }
                        if (accepted.isEmpty()) MsgUtil.showMsg("未取得可读取的图片，请重选或切回内置相册");
                    }
                    callback.onActivityResult(accepted);
                });
        return new Request(owner, builtin, external);
    }

    // DocumentsUI and preinstalled galleries can forward their result from another app.
    // Do not substitute ambient storage access or result flags for an actual URI grant.
    static boolean externallyReadable(Context context, Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme()) || uri.getAuthority() == null
                || uri.getAuthority().isEmpty() || uri.getAuthority().indexOf('@') >= 0) return false;
        try {
            ProviderInfo provider = context.getPackageManager().resolveContentProvider(uri.getAuthority(), 0);
            if (provider == null || provider.applicationInfo == null || provider.applicationInfo.uid == Process.myUid()) return false;
            return context.checkUriPermission(uri, Process.myPid(), Process.myUid(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    public static final class Request {
        private final BaseActivity owner;
        private final ActivityResultLauncher<Intent> builtin, external;
        private Request(BaseActivity owner, ActivityResultLauncher<Intent> builtin, ActivityResultLauncher<Intent> external) {
            this.owner = owner;
            this.builtin = builtin;
            this.external = external;
        }

        public void launch(int remaining) {
            if (owner.isFinishing() || owner.isDestroyed()) return;
            if (remaining < 1) {
                MsgUtil.showMsg(owner.getString(R.string.builtin_picker_limit_reached));
                return;
            }
            try {
                if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.USE_SYSTEM_IMAGE_PICKER, false)) {
                    // Never persist a document grant, expose filesystem paths, or widen permissions.
                    Intent intent = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("image/*");
                    if (remaining > 1) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    try {
                        // API19+ SAF gives document grants even when media-library permission
                        // is already held. A trimmed ROM may have only a GET_CONTENT gallery.
                        Intent document = new Intent(intent).setAction(Intent.ACTION_OPEN_DOCUMENT);
                        if (document.resolveActivity(owner.getPackageManager()) != null) intent = document;
                        if (owner.tryResultWithFallback(external, intent)) return;
                    } catch (SecurityException restrictedResolver) {
                        // Some OEMs block resolving the external picker too. Use the private one.
                    }
                }
                builtin.launch(BuiltinImagePickerActivity.intent(owner, remaining));
            } catch (IllegalStateException ignored) {
                // The owner no longer has an active result launcher. Do not relaunch.
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                MsgUtil.showMsg(owner.getString(R.string.builtin_picker_launch_error));
            }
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
