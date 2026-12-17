package com.RobinNotBad.BiliClient.cast;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 投屏设备选择弹窗：搜索 → 列出同一局域网内的电视 → 选中回调。
 *
 * <p>复用 {@link AdaptiveDialog} 的窗口（主题、宽度、按钮栏都跟全站一致），
 * 内容区自己维护"搜索中 / 无设备 / 已发现列表"三种状态。
 */
public final class CastDeviceDialog {

    public interface OnDeviceSelected {
        void onSelected(DlnaDevice device);
    }

    private final Activity activity;
    private final OnDeviceSelected callback;
    private final Dialog dialog;
    private final LinearLayout deviceList;
    private final TextView status;
    private final ProgressBar progress;
    private final Set<String> seenLocations = new LinkedHashSet<>();
    private final List<DlnaDevice> devices = new ArrayList<>();

    private int searchRound;
    private int uiGeneration;

    public CastDeviceDialog(Activity activity, OnDeviceSelected callback) {
        this.activity = activity;
        this.callback = callback;

        View content = LayoutInflater.from(activity).inflate(R.layout.dialog_cast_device, null);
        deviceList = content.findViewById(R.id.cast_device_list);
        status = content.findViewById(R.id.cast_search_status);
        progress = content.findViewById(R.id.cast_search_progress);
        TextView research = content.findViewById(R.id.cast_search_again);
        research.setOnClickListener(view -> restartSearch());

        dialog = new AdaptiveDialog.Builder(activity)
                .setTitle("投屏到电视")
                .setView(content)
                .setNegativeButton("关闭", null)
                .setOnDismissListener(d -> stopSearch())
                .show();

        startSearch();
    }

    private void startSearch() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (!dialog.isShowing()) return;
        final int callbackGeneration = ++uiGeneration;
        seenLocations.clear();
        devices.clear();
        deviceList.removeAllViews();
        status.setText("正在搜索局域网设备…");
        progress.setVisibility(View.VISIBLE);
        searchRound = SsdpDiscovery.search(activity, new SsdpDiscovery.Callback() {
            @Override
            public void onProgress(String message) {
                activity.runOnUiThread(() -> {
                    if (isCurrent(callbackGeneration)) status.setText(message);
                });
            }

            @Override
            public void onDevice(DlnaDevice device) {
                activity.runOnUiThread(() -> {
                    if (!isCurrent(callbackGeneration) || !seenLocations.add(device.location)) return;
                    devices.add(device);
                    addDeviceRow(device);
                });
            }

            @Override
            public void onFinished() {
                activity.runOnUiThread(() -> {
                    if (!isCurrent(callbackGeneration)) return;
                    progress.setVisibility(View.GONE);
                    if (devices.isEmpty()) {
                        status.setText("没有找到电视。请确认电视已开机、与手机连同一个 Wi-Fi，"
                                + "并在电视上打开「屏幕镜像 / 投屏」类应用");
                    } else {
                        status.setText("找到 " + devices.size() + " 台设备，点击即可投屏");
                    }
                });
            }
        });
        if (searchRound == 0) {
            progress.setVisibility(View.GONE);
            status.setText("已有投屏搜索正在进行，请稍后重试");
        }
    }

    private boolean isCurrent(int callbackGeneration) {
        return callbackGeneration == uiGeneration && dialog.isShowing()
                && !activity.isFinishing() && !activity.isDestroyed();
    }

    private void stopSearch() {
        uiGeneration++;
        SsdpDiscovery.cancel(searchRound);
        searchRound = 0;
    }

    private void restartSearch() {
        stopSearch();
        startSearch();
    }

    private void addDeviceRow(DlnaDevice device) {
        if (!dialog.isShowing()) return;
        progress.setVisibility(View.GONE);
        status.setText("找到 " + devices.size() + " 台设备，点击即可投屏");

        TextView row = new TextView(activity);
        row.setText(device.displayName());
        row.setTextSize(15f);
        row.setTextColor(activity.getResources().getColor(R.color.textwhite));
        row.setTypeface(Typeface.DEFAULT);
        row.setPadding(0, (int) (12 * activity.getResources().getDisplayMetrics().density),
                0, (int) (12 * activity.getResources().getDisplayMetrics().density));
        android.util.TypedValue selectable = new android.util.TypedValue();
        if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)
                && selectable.resourceId != 0) {
            row.setBackgroundResource(selectable.resourceId);
        }
        row.setOnClickListener(view -> {
            dialog.dismiss();
            callback.onSelected(device);
        });
        deviceList.addView(row);
    }
}
