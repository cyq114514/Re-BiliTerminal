package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.util.TypedValue;
import android.widget.EditText;

import com.RobinNotBad.BiliClient.model.KuwoSong;

import java.util.ArrayList;
import java.util.List;

/** 收藏夹相关弹窗：新建/重命名输入名称、选收藏夹收藏歌曲、在收藏夹之间迁移歌曲。 */
public final class KuwoFavoriteDialogs {

    /** 输入名称后的回调 */
    public interface OnFolderNamed {
        void onNamed(String name);
    }

    private KuwoFavoriteDialogs() {
    }

    private static boolean dead(Activity activity) {
        return activity == null || activity.isFinishing() || activity.isDestroyed();
    }

    /** 输入新收藏夹名称并创建，成功后回调新下标；重名/写盘失败会提示并返回 -1。 */
    public static void promptCreateFolder(final Activity activity, final OnFolderNamed callback) {
        promptFolderName(activity, "新建收藏夹", "", name -> {
            if (dead(activity)) return;
            KuwoFavoriteStore.createFolderAsync(activity, name, index -> {
                if (dead(activity)) return;
                if (index < 0) {
                    MsgUtil.showMsg("已有同名收藏夹或保存失败");
                    return;
                }
                if (callback != null) callback.onNamed(name);
            });
        });
    }

    /** 输入收藏夹名称（重命名由调用方传入的回调执行）。 */
    public static void promptFolderName(final Activity activity, String title, String initial,
                                       final OnFolderNamed callback) {
        if (activity == null || activity.isFinishing()) return;
        final EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        input.setHint("收藏夹名称");
        input.setText(initial == null ? "" : initial);
        input.setSelection(input.getText().length());
        int pad = Math.max(8, Math.round(12 * activity.getResources().getDisplayMetrics().density));
        input.setPadding(pad, pad, pad, pad);
        new AdaptiveDialog.Builder(activity)
                .setTitle(title)
                .setView(input)
                .setPositiveButton("确定", (dialog, which) -> {
                    String name = input.getText() == null ? "" : input.getText().toString().trim();
                    if (name.isEmpty()) {
                        MsgUtil.showMsg("名称不能为空");
                        return;
                    }
                    if (callback != null) callback.onNamed(name);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * 长按歌曲「收藏到收藏夹」：选择已有收藏夹（已在其中的打 ✓）或新建一个并收藏。
     * 若歌曲已在别的收藏夹，选中新收藏夹会直接迁移过去（原收藏夹中移除）。
     */
    public static void pickFolderAndAdd(final Activity activity, final KuwoSong song) {
        pickFolderForSong(activity, song, null);
    }

    /** 选收藏夹收藏/迁移歌曲；变化后回调 {@code onChanged}（如刷新播放器「更多」里的收藏状态）。 */
    public static void pickFolderForSong(final Activity activity, final KuwoSong song,
                                         final Runnable onChanged) {
        if (dead(activity) || song == null || song.id <= 0) return;
        // 收藏文件读取放到后台线程，读完后在主线程弹选择框
        KuwoFavoriteStore.loadAsync(activity, folders -> {
            if (dead(activity)) return;
            final String[] labels = new String[folders.size() + 1];
            for (int i = 0; i < folders.size(); i++) {
                KuwoFavoriteStore.Folder folder = folders.get(i);
                boolean contains = containsSong(folder, song.id);
                labels[i] = (contains ? "✓ " : "") + folder.name + "（" + folder.songs.size() + " 首"
                        + (contains ? " · 已收藏" : "") + "）";
            }
            labels[folders.size()] = "＋ 新建收藏夹…";
            new AdaptiveDialog.Builder(activity)
                    .setTitle("收藏到收藏夹")
                    .setItems(labels, (dialog, which) -> {
                        dialog.dismiss();
                        if (which == folders.size()) {
                            promptCreateFolder(activity, name -> {
                                if (dead(activity)) return;
                                // 新建成功后重新读一次列表拿最新下标（弹窗期间可能在别处增删过）
                                KuwoFavoriteStore.loadAsync(activity, latest -> {
                                    if (dead(activity)) return;
                                    for (int i = 0; i < latest.size(); i++) {
                                        if (name.equals(latest.get(i).name)) {
                                            KuwoFavoriteStore.moveSongAsync(activity, song, i, result -> {
                                                if (dead(activity)) return;
                                                showResult(name, result);
                                                if (onChanged != null) onChanged.run();
                                            });
                                            return;
                                        }
                                    }
                                    MsgUtil.showMsg("收藏失败");
                                });
                            });
                        } else if (which >= 0 && which < folders.size()) {
                            String folderName = folders.get(which).name;
                            KuwoFavoriteStore.moveSongAsync(activity, song, which, result -> {
                                if (dead(activity)) return;
                                showResult(folderName, result);
                                if (onChanged != null) onChanged.run();
                            });
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
    }

    /** 收藏夹内长按歌曲「移动到其他收藏夹」：列出其它收藏夹，选中即从当前收藏夹迁移过去。 */
    public static void pickFolderToMove(final Activity activity, final KuwoSong song,
                                        final int fromIndex, final Runnable onChanged) {
        if (dead(activity) || song == null || song.id <= 0) return;
        KuwoFavoriteStore.loadAsync(activity, folders -> {
            if (dead(activity)) return;
            final List<Integer> targets = new ArrayList<>();
            final List<String> names = new ArrayList<>();
            final List<String> labels = new ArrayList<>();
            for (int i = 0; i < folders.size(); i++) {
                if (i == fromIndex) continue;
                KuwoFavoriteStore.Folder folder = folders.get(i);
                targets.add(i);
                names.add(folder.name);
                labels.add(folder.name + "（" + folder.songs.size() + " 首"
                        + (containsSong(folder, song.id) ? " · 已收藏" : "") + "）");
            }
            targets.add(-1);
            names.add("");
            labels.add("＋ 新建收藏夹…");
            new AdaptiveDialog.Builder(activity)
                    .setTitle("移动到其他收藏夹")
                    .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                        dialog.dismiss();
                        if (which < 0 || which >= targets.size()) return;
                        int target = targets.get(which);
                        if (target < 0) {
                            promptCreateFolder(activity, name -> {
                                if (dead(activity)) return;
                                KuwoFavoriteStore.loadAsync(activity, latest -> {
                                    if (dead(activity)) return;
                                    for (int i = 0; i < latest.size(); i++) {
                                        if (name.equals(latest.get(i).name)) {
                                            KuwoFavoriteStore.moveSongAsync(activity, song, i, result -> {
                                                if (dead(activity)) return;
                                                showResult(name, result);
                                                if (onChanged != null) onChanged.run();
                                            });
                                            return;
                                        }
                                    }
                                    MsgUtil.showMsg("移动失败");
                                });
                            });
                        } else {
                            String folderName = names.get(which);
                            KuwoFavoriteStore.moveSongAsync(activity, song, target, result -> {
                                if (dead(activity)) return;
                                showResult(folderName, result);
                                if (onChanged != null) onChanged.run();
                            });
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        });
    }

    private static boolean containsSong(KuwoFavoriteStore.Folder folder, long songId) {
        if (folder == null || folder.songs == null) return false;
        for (KuwoSong item : folder.songs) {
            if (item != null && item.id == songId) return true;
        }
        return false;
    }

    private static void showResult(String folderName, int result) {
        if (result == KuwoFavoriteStore.ADDED) {
            MsgUtil.showMsg("已收藏到「" + folderName + "」");
        } else if (result == KuwoFavoriteStore.MOVED) {
            MsgUtil.showMsg("已移到「" + folderName + "」");
        } else if (result == KuwoFavoriteStore.DUPLICATE) {
            MsgUtil.showMsg("已在「" + folderName + "」中");
        } else {
            MsgUtil.showMsg("收藏失败");
        }
    }
}
