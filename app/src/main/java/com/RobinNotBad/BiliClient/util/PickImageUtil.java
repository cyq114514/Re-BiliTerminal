package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Process;
import android.provider.MediaStore;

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
        ActivityResultLauncher<Intent> external = external(owner, single, callback, false);
        ActivityResultLauncher<Intent> platform = external(owner, single, callback, true);
        return new Request(owner, builtin, external, platform);
    }

    private static ActivityResultLauncher<Intent> external(BaseActivity owner, boolean single,
            ActivityResultCallback<List<Uri>> callback, boolean platform) {
        return owner.getActivityResultRegistry().register("rebili:image:" + (platform ? "platform" : "external"),
                owner, new ActivityResultContracts.StartActivityForResult(), result -> {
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
                            if (externallyReadable(owner, uri, platform)) accepted.add(uri);
                            if (accepted.size() == (single ? 1 : 9)) break;
                        }
                        if (accepted.isEmpty()) MsgUtil.showMsg("未取得可读取的图片，请重选或切回内置相册");
                    }
                    callback.onActivityResult(accepted);
                });
    }

    // The framework can omit a redundant grant on old ROMs where MediaStore is already
    // readable. Only trust this exception after launching an explicit preinstalled picker,
    // and only for an exact numeric image row in the system media provider. Never for files,
    // directories, another app's provider, a resolver/chooser, or an arbitrary result flag.
    static boolean externalImageRow(Uri uri) {
        if (uri == null || !MediaStore.AUTHORITY.equals(uri.getAuthority())) return false;
        List<String> parts = uri.getPathSegments();
        if (parts.size() != 4 || !"images".equals(parts.get(1)) || !"media".equals(parts.get(2))) return false;
        if (!("external".equals(parts.get(0)) || "external_primary".equals(parts.get(0))
                || parts.get(0).matches("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}"))) return false;
        try {
            long id = Long.parseLong(parts.get(3));
            return id > 0 && uri.equals(ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri(parts.get(0)), id));
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    private static boolean systemApp(ApplicationInfo info) {
        return info != null && (info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
    }

    // ResolverActivity is not a direct match: its eventual recipient may be user-installed.
    static ComponentName resolvedPlatformPicker(PackageManager pm, Intent intent) {
        ResolveInfo preferred = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
        ActivityInfo info = preferred == null ? null : preferred.activityInfo;
        if (info == null || !systemApp(info.applicationInfo)) return null;
        for (ResolveInfo direct : pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)) {
            ActivityInfo a = direct.activityInfo;
            if (a != null && info.packageName.equals(a.packageName) && info.name.equals(a.name)
                    && a.exported && systemApp(a.applicationInfo)) return new ComponentName(a.packageName, a.name);
        }
        return null;
    }

    static boolean externallyReadable(Context context, Uri uri, boolean platform) {
        if (uri == null || !"content".equals(uri.getScheme()) || uri.getAuthority() == null
                || uri.getAuthority().isEmpty() || uri.getAuthority().indexOf('@') >= 0) return false;
        try {
            ProviderInfo provider = context.getPackageManager().resolveContentProvider(uri.getAuthority(), 0);
            if (provider == null || provider.applicationInfo == null || provider.applicationInfo.uid == Process.myUid()) return false;
            if (context.checkUriPermission(uri, Process.myPid(), Process.myUid(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED) return true;
            return platform && systemApp(provider.applicationInfo) && externalImageRow(uri)
                    && context.checkPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE,
                            Process.myPid(), Process.myUid()) == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    public static final class Request {
        private final BaseActivity owner;
        private final ActivityResultLauncher<Intent> builtin, external, platform;
        private Request(BaseActivity owner, ActivityResultLauncher<Intent> builtin, ActivityResultLauncher<Intent> external,
                        ActivityResultLauncher<Intent> platform) {
            this.owner = owner;
            this.builtin = builtin;
            this.external = external;
            this.platform = platform;
        }

        public void launch(int remaining) {
            if (owner.isFinishing() || owner.isDestroyed()) return;
            if (remaining < 1) {
                MsgUtil.showMsg(owner.getString(R.string.builtin_picker_limit_reached));
                return;
            }
            try {
                if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.USE_SYSTEM_IMAGE_PICKER, false)) {
                    // GET_CONTENT supplies temporary readable content URIs, not paths or persistent access.
                    Intent intent = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("image/*");
                    if (remaining > 1) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    try {
                        ComponentName component = resolvedPlatformPicker(owner.getPackageManager(), intent);
                        if (component == null) {
                            // A system document picker is also available on many KitKat+ ROMs. Prefer
                            // it over an ambiguous resolver. Do not take a persistent document grant.
                            Intent document = new Intent(intent).setAction(Intent.ACTION_OPEN_DOCUMENT);
                            component = resolvedPlatformPicker(owner.getPackageManager(), document);
                            if (component != null) intent = document;
                        }
                        if (component != null) intent.setComponent(component);
                        if (owner.tryResultWithFallback(component == null ? external : platform, intent)) return;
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
