package com.RobinNotBad.BiliClient.activity.settings;

import android.Manifest;
import android.content.ClipData;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.classic.diag.ClassicDiag;
import com.RobinNotBad.BiliClient.classic.diag.ClassicExport;
import com.RobinNotBad.BiliClient.ui.theme.ThemeApplier;
import com.google.android.material.card.MaterialCardView;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Reglass settings cards and rotary scrolling. Saving never launches a chooser. */
public final class ClassicDiagnosticsActivity extends BaseActivity {
    private static final int REQUEST_LEGACY = 4752;
    private static final ExecutorService io = Executors.newSingleThreadExecutor(r ->
            new Thread(r, "classic-diagnostics-export"));
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::readHistory;
    private LinearLayout column;
    private TextView status, toggle, level, capacity, info, share, clear;
    private boolean running, busy, loading, pendingAll;
    private long clearConfirm;
    private ClassicExport.Saved latest;
    private int firstHistory;
    private String historyKey;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ClassicDiag.install(getApplicationContext());
        setContentView(R.layout.activity_simple_text);
        setPageName("播放器诊断");
        column = findViewById(R.id.linearLayout);
        allowRoundEdgeScroll((ViewGroup)column.getParent());
        status = findViewById(R.id.textView);
        status.setText("仅保存在本机，不会上传。导出含设备型号、播放参数及耗时，不含账号和视频链接。");
        status.setTag("classic-status");
        toggle = card("classic-enabled", () -> {
            ClassicDiag.setEnabled(!ClassicDiag.enabled());
            controls();
            readHistory();
        });
        level = card("classic-level", () -> {
            ClassicDiag.setLevel((ClassicDiag.level()+1) % 3);
            controls();
        });
        capacity = card("classic-capacity", () -> {
            int cap = ClassicDiag.limitMiB();
            ClassicDiag.setLimitMiB(cap >= 64 ? 8 : cap * 2);
            controls();
            readHistory();
        });
        card("classic-latest", () -> requestSave(false)).setText("导出最近一次 ZIP");
        card("classic-all", () -> requestSave(true)).setText("导出全部 ZIP");
        info = card("classic-result", null);
        info.setText("直接保存至下载目录；存储权限不足时保存到应用目录。");
        share = card("classic-share", this::share);
        share.setText("分享刚导出的 ZIP");
        parent(share).setVisibility(View.GONE);
        clear = card("classic-clear", this::clearHistory);
        clear.setText("清理历史记录");
        card("classic-note", null).setText("重新开启后从下次播放开始记录。达到容量上限后保留近期记录。清理不删除当前会话或已导出的 ZIP。");
        firstHistory = column.getChildCount();
        if (state != null) pendingAll = state.getBoolean("pendingAll", false);
        controls();
        String match = getIntent().getStringExtra(SettingSearchActivity.EXTRA_SCROLL_TITLE);
        if (state == null && match != null) {
            for (int i=0; i<column.getChildCount(); i++) {
                TextView label = column.getChildAt(i).findViewById(R.id.classic_diagnostic_text);
                if (label != null && label.getText().toString().startsWith(match)) {
                    label.post(() -> label.requestRectangleOnScreen(new android.graphics.Rect(
                            0, 0, label.getWidth(), label.getHeight()),true));
                    break;
                }
            }
        }
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle out) {
        out.putBoolean("pendingAll", pendingAll);
        super.onSaveInstanceState(out);
    }

    private static View parent(View label) { return (View) label.getParent(); }

    private TextView card(String tag, Runnable action) {
        MaterialCardView row = (MaterialCardView) LayoutInflater.from(this)
                .inflate(R.layout.item_classic_diagnostic, column, false);
        TextView label = row.findViewById(R.id.classic_diagnostic_text);
        row.setTag(tag);
        if (action == null) {
            row.setClickable(false);
            row.setFocusable(false);
            label.setAlpha(0.7f);
        } else row.setOnClickListener(v -> action.run());
        column.addView(row);
        ThemeApplier.apply(row);
        return label;
    }

    private void controls() {
        toggle.setText("全链路诊断：" + (ClassicDiag.enabled() ? "开启" : "关闭"));
        level.setText("详细程度：" + new String[]{"精简","详细","扩展"}[ClassicDiag.level()]);
        capacity.setText("容量上限：" + ClassicDiag.limitMiB() + " MiB");
    }

    @Override protected void onResume() {
        super.onResume();
        running = true;
        readHistory();
    }
    @Override protected void onPause() {
        running = false;
        ui.removeCallbacks(refresh);
        super.onPause();
    }

    private void readHistory() {
        if (!running || loading || column == null) return;
        ui.removeCallbacks(refresh);
        loading = true;
        io.execute(() -> {
            List<ClassicDiag.History> records;
            try { records = ClassicDiag.history(); }
            catch (IOException | RuntimeException e) { records = null; }
            final List<ClassicDiag.History> rows = records;
            ui.post(() -> {
                loading = false;
                if (isFinishing() || isDestroyed() || !running) return;
                StringBuilder key = new StringBuilder();
                if (rows != null) for (ClassicDiag.History row : rows) key.append(row.id).append(row.state).append(row.bytes);
                String signature = rows == null ? "error" : key.append(ClassicDiag.writeFailed()).toString();
                if (SystemClock.elapsedRealtime() >= clearConfirm) clear.setText("清理历史记录");
                ui.postDelayed(refresh, 4000);
                if (signature.equals(historyKey)) return;
                historyKey = signature;
                while (column.getChildCount() > firstHistory) column.removeViewAt(firstHistory);
                if (rows == null) card("classic-history-error", null).setText("暂时无法读取记录");
                else {
                    long total = 0;
                    String current = "";
                    SimpleDateFormat clock = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT);
                    for (ClassicDiag.History row : rows) {
                        String state = "已结束";
                        if ("open".equals(row.state)) {
                            state = "正在记录";
                            current = "\n当前 " + row.id.substring(row.id.length()-8) + " · " + size(row.bytes);
                        } else if ("crash".equals(row.state)) state = "崩溃";
                        else if ("interrupted".equals(row.state)) state = "意外中断";
                        else if ("unavailable".equals(row.state)) state = "读取异常";
                        total += row.bytes;
                        card("classic-history", null).setText(clock.format(new Date(row.startedMs)) +
                                "\n" + state + " · " + size(row.bytes) + "\n" + row.id);
                    }
                    status.setText("仅本机 · 不上传\n" + rows.size() + " 次播放 · " + size(total) + current +
                            (ClassicDiag.writeFailed() ? "\n写入失败，请检查存储空间" : "") +
                            "\n导出包含设备型号、播放参数和耗时。");
                }
            });
        });
    }

    private static String size(long n) {
        if (n >= 1024 * 1024) return String.format(Locale.ROOT,"%.1f MiB",n/1048576d);
        return String.format(Locale.ROOT,"%.1f KiB", n/1024d);
    }

    private void requestSave(boolean all) {
        if (busy) return;
        pendingAll = all;
        if (Build.VERSION.SDK_INT >= 23 && ClassicExport.needsPermission(this)) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},REQUEST_LEGACY);
        } else save(all);
    }

    @Override public void onRequestPermissionsResult(int code, @NonNull String[] permissions,
                                                       @NonNull int[] results) {
        super.onRequestPermissionsResult(code,permissions,results);
        if (code == REQUEST_LEGACY) save(pendingAll);
    }

    private void showResult(String text) {
        info.setText(text);
        info.post(() -> {
            if (!isDestroyed()) info.requestRectangleOnScreen(
                    new android.graphics.Rect(0,0,info.getWidth(),info.getHeight()),false);
        });
    }

    private void save(boolean all) {
        if (busy) return;
        busy = true;
        latest = null;
        parent(share).setVisibility(View.GONE);
        showResult("正在保存 ZIP…");
        io.execute(() -> {
            ClassicExport.Saved saved = null;
            try { saved = ClassicExport.save(getApplicationContext(),all); }
            catch (IOException | RuntimeException ignored) {}
            final ClassicExport.Saved result = saved;
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                latest = result;
                if (result == null) showResult("没有可导出的记录，或空间不足。请先播放一次再试。");
                else {
                    showResult((result.publicFile ? "已保存至\n" : "已保存至应用目录\n") + result.path);
                    parent(share).setVisibility(result.uri == null ? View.GONE : View.VISIBLE);
                }
            });
        });
    }

    /** The signed on-device test reopens exactly the URI produced by the same save click. */
    public ClassicExport.Saved lastSaved() { return latest; }

    private void share() {
        if (latest == null || latest.uri == null) return;
        try {
            Intent send = new Intent(Intent.ACTION_SEND).setType("application/zip");
            send.putExtra(Intent.EXTRA_STREAM,latest.uri);
            send.setClipData(ClipData.newRawUri("Player diagnostics",latest.uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send,"分享诊断 ZIP"));
        } catch (RuntimeException e) { showResult("没有可用的分享组件。已保存至\n" + latest.path); }
    }

    private void clearHistory() {
        if (busy) return;
        long now = SystemClock.elapsedRealtime();
        if (now >= clearConfirm) {
            clearConfirm = now + 8000;
            clear.setText("再点一次清理历史");
            return;
        }
        clearConfirm = 0;
        clear.setText("清理历史记录");
        busy = true;
        io.execute(() -> {
            boolean success;
            try { ClassicDiag.clearHistory(); success = true; }
            catch (IOException | RuntimeException e) { success = false; }
            final boolean cleared = success;
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                busy = false;
                showResult(cleared ? "已清理历史记录，已导出的文件仍然保留。" : "清理失败，请稍后重试。");
                readHistory();
            });
        });
    }
}
