package com.RobinNotBad.BiliClient.activity.settings;

import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.player.QookieHudView;
import com.RobinNotBad.BiliClient.ui.player.ButtonBoard;
import com.RobinNotBad.BiliClient.ui.player.PlayerLayout;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;

public class PlayerLayoutEditorActivity extends BaseActivity implements ButtonBoard.Listener,
        ThemeManager.OnThemeChangedListener {
    protected static final int DIAL = 6;
    private static final String[] LABELS = {"新版竖屏", "新版横屏", "新版圆屏",
            "旧版竖屏", "旧版横屏", "旧版圆屏", "Qookie"};
    private final ArrayList<String> history = new ArrayList<>();
    private PlayerLayout layout;
    private int[] order;
    private int profile, selected;
    private String original;
    private boolean reset, partialOrder;
    private ButtonBoard board;
    private TextView title, hint, undo;

    protected int initialProfile() {
        int style = SharedPreferencesUtil.getInt(SharedPreferencesUtil.PLAYER_UI_STYLE,
                SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.PLAYER_UI_LEGACY_CONTROL, false) ? 1 : 0);
        if (style == 2) return DIAL;
        return (style == 1 ? 3 : 0) + (ScreenProfile.isRoundLayoutEnabled(this) ? 2 :
                getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE ? 1 : 0);
    }

    private String key() {
        return PlayerLayout.profile(profile >= 3, profile % 3 == 2, profile % 3 == 1);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        load(state == null ? initialProfile() : state.getInt("profile"));
        if (state != null) {
            restore(state.getString("draft"));
            selected = state.getInt("selected");
            history.addAll(state.getStringArrayList("history"));
        }
        ThemeManager.addListener(this);
        buildEditor();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putInt("profile", profile);
        out.putString("draft", snapshot());
        out.putInt("selected", selected);
        out.putStringArrayList("history", new ArrayList<>(history));
        super.onSaveInstanceState(out);
    }

    @Override public void onThemeChanged() { buildEditor(); }

    @Override protected void onDestroy() {
        ThemeManager.removeListener(this);
        super.onDestroy();
    }

    private GradientDrawable card(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(DesignTokens.dp(this, DesignTokens.RADIUS_CARD_DP));
        return drawable;
    }

    private TextView action(LinearLayout row, String label, float weight, boolean primary, Runnable run) {
        TextView text = new TextView(this);
        text.setText(label);
        text.setGravity(Gravity.CENTER);
        text.setSingleLine();
        text.setTextSize(DesignTokens.FONT_LABEL_SP);
        text.setBackground(card(primary ? ThemeManager.getPrimary() : ThemeManager.getSurfaceContainerHigh()));
        text.setTextColor(primary ? ThemeManager.getOnPrimary() : ThemeManager.getOnSurface());
        text.setOnClickListener(v -> run.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, weight);
        lp.setMargins(2, 0, 2, 0);
        row.addView(text, lp);
        return text;
    }

    private void buildEditor() {
        boolean compact = getResources().getConfiguration().screenHeightDp < 300;
        int gap = DesignTokens.dp(this, compact ? 2 : 8);
        int bar = DesignTokens.dp(this, compact ? 24 : 44);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(gap, gap, gap, gap);
        root.setBackgroundColor(ThemeManager.getSurface());
        LinearLayout header = new LinearLayout(this);
        root.addView(header, -1, bar);
        action(header, "返回", 1, false, () -> confirmDiscard(this::finish));
        title = action(header, "", 2, false, this::chooseProfile);
        action(header, "保存", 1, true, this::save);
        board = new ButtonBoard(this, this);
        board.setBackground(card(ThemeManager.getSurfaceContainer()));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1);
        lp.setMargins(0, gap, 0, gap);
        root.addView(board, lp);
        hint = new TextView(this);
        hint.setGravity(Gravity.CENTER);
        hint.setTextSize(DesignTokens.FONT_LABEL_SP);
        hint.setTextColor(ThemeManager.getOnSurfaceVariant());
        hint.setSingleLine();
        hint.setEllipsize(TextUtils.TruncateAt.END);
        if (!compact) root.addView(hint, -1, DesignTokens.dp(this, 34));
        LinearLayout footer = new LinearLayout(this);
        root.addView(footer, -1, bar);
        undo = action(footer, "撤销", 1, false, () -> {
            if (!history.isEmpty()) restore(history.remove(history.size() - 1));
            refresh();
        });
        action(footer, "调整", 1, false, this::adjust);
        action(footer, "重置", 1, false, () -> change(() -> {
            if (profile == DIAL) parseOrder("");
            else layout = new PlayerLayout();
            selected = -1;
            reset = true;
        }));
        setContentView(root);
        refresh();
    }

    private void load(int index) {
        profile = index;
        history.clear();
        selected = -1;
        order = null;
        layout = null;
        if (profile == DIAL) {
            String raw = SharedPreferencesUtil.getString(SharedPreferencesUtil.PLAYER_QOOKIE_BUTTON_ORDER, "");
            parseOrder(raw);
            partialOrder = !raw.isEmpty() && raw.split(",").length < order.length;
            reset = raw.isEmpty();
        } else {
            layout = PlayerLayout.read(key());
            reset = layout == null;
            if (reset) layout = new PlayerLayout();
        }
        original = snapshot();
    }

    private void parseOrder(String raw) {
        ArrayList<String> ids = new ArrayList<>();
        for (String id : raw.split(",")) {
            id = id.trim();
            if (Arrays.asList(QookieHudView.BUTTON_IDS).contains(id) && !ids.contains(id)) ids.add(id);
        }
        for (String id : QookieHudView.BUTTON_IDS) if (!ids.contains(id)) ids.add(id);
        order = new int[ids.size()];
        for (int i = 0; i < order.length; i++) order[i] = Arrays.asList(QookieHudView.BUTTON_IDS).indexOf(ids.get(i));
    }

    private String snapshot() {
        if (reset) return "";
        if (order != null) {
            String[] ids = new String[order.length];
            for (int i = 0; i < order.length; i++) ids[i] = QookieHudView.BUTTON_IDS[order[i]];
            return TextUtils.join(",", ids);
        }
        try {
            return layout.encode().toString();
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private void restore(String draft) {
        reset = draft.isEmpty();
        selected = -1;
        if (profile == DIAL) parseOrder(draft);
        else try {
            layout = reset ? new PlayerLayout() : PlayerLayout.decode(new JSONObject(draft));
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private void change(Runnable edit) {
        String previous = snapshot();
        reset = false;
        edit.run();
        if (layout != null && !layout.valid()) {
            restore(previous);
            MsgUtil.showMsg("位置过近，请留出间距");
        } else if (!previous.equals(snapshot())) {
            if (history.size() == 30) history.remove(0);
            history.add(previous);
        }
        refresh();
    }

    private void refresh() {
        title.setText(LABELS[profile] + " ▾");
        undo.setEnabled(!history.isEmpty());
        undo.setAlpha(history.isEmpty() ? .45f : 1);
        hint.setText(selected >= 0 ? name() + " · 拖动换位或点击调整" :
                reset && !original.isEmpty() ? "保存后恢复原布局" :
                order == null ? "拖到空白处移动，拖到按钮上交换" : "沿圆周拖动换位，保存时补齐八个槽位");
        board.bind(layout, order, selected, profile % 3);
    }

    private String name() {
        return order == null ? PlayerLayout.NAMES[selected] : QookieHudView.BUTTON_NAMES[order[selected]];
    }

    @Override public void select(int index) {
        selected = index;
        refresh();
    }

    @Override public void drop(int index, int other, float x, float y) {
        change(() -> {
            if (order != null) {
                int temp = order[index];
                order[index] = order[other];
                order[other] = temp;
                selected = other;
            } else if (other >= 0) layout.swap(index, other);
            else {
                layout.x[index] = Math.max(0, Math.min(1, x));
                layout.y[index] = Math.max(0, Math.min(1, y));
            }
        });
    }

    private void chooseProfile() {
        new AdaptiveDialog.Builder(this).setTitle("选择编辑的布局").setItems(LABELS, (d, i) -> {
            if (profile != i) confirmDiscard(() -> { load(i); refresh(); });
        }).show();
    }

    private void adjust() {
        if (order != null) {
            if (selected >= 0) {
                chooseSwap();
                return;
            }
            new AdaptiveDialog.Builder(this).setTitle("圆盘换位")
                    .setMessage("拖到另一个槽位即可交换。保存新顺序会补齐八个槽位，显隐开关和随心功能仍由圆盘设置控制。")
                    .setPositiveButton("知道了", null).show();
            return;
        }
        ArrayList<String> items = new ArrayList<>();
        boolean side = selected >= 0 && selected < PlayerLayout.SIDE_BUTTON_COUNT;
        int individualSize = side ? layout.sideSize[selected] : 0;
        items.add(side ? "此按钮尺寸上限 · " + (individualSize == 0 ? "跟随布局" : individualSize + " dp")
                : (layout.needsCustomLayer() ? "统一尺寸上限 · " : "侧边按钮尺寸上限 · ")
                + (layout.size == PlayerLayout.DEFAULT_SIZE && !layout.needsCustomLayer()
                ? "默认" : layout.size + " dp"));
        items.add("不透明度 · " + layout.opacity + "%");
        items.add("左右镜像");
        if (selected >= 0) items.add("与其他按钮换位");
        if (selected >= 0 && PlayerLayout.canHide(selected)) items.add(layout.hidden[selected] ? "显示按钮" : "隐藏按钮");
        new AdaptiveDialog.Builder(this).setTitle(selected < 0 ? "点选按钮可调整显隐" : name())
                .setItems(items.toArray(new String[0]), (d, i) -> {
                    if (i == 0) {
                        d.dismiss();
                        if (side) chooseSideSize(selected);
                        else chooseValue(true, new int[]{24, 32, 38, 44, 48, 56});
                    }
                    else if (i == 1) chooseValue(false, new int[]{30, 50, 70, 85, 100});
                    else if (i == 2) change(() -> {
                        for (int j = 0; j < layout.x.length; j++) layout.x[j] = 1 - layout.x[j];
                    });
                    else if (i == 3) chooseSwap();
                    else change(() -> layout.hidden[selected] = !layout.hidden[selected]);
                }).show();
    }

    private void chooseSwap() {
        String[] names = order == null ? PlayerLayout.NAMES : new String[order.length];
        if (order != null) {
            for (int i = 0; i < order.length; i++) names[i] = QookieHudView.BUTTON_NAMES[order[i]];
        }
        new AdaptiveDialog.Builder(this).setTitle(name() + " · 交换位置").setItems(names, (d, i) -> {
            if (i != selected) drop(selected, i, 0, 0);
        }).show();
    }

    private void chooseSideSize(int index) {
        int[] sizes = {0, 16, 20, 24, 28, 32, 38, 44, 48, 56};
        String[] labels = new String[sizes.length];
        labels[0] = "跟随布局";
        for (int i = 1; i < sizes.length; i++) labels[i] = sizes[i] + " dp";
        new AdaptiveDialog.Builder(this).setTitle(name() + " · 尺寸上限")
                .setItems(labels, (d, i) -> {
                    change(() -> layout.sideSize[index] = sizes[i]);
                    d.dismiss();
                }).show();
    }

    private void chooseValue(boolean size, int[] values) {
        String[] labels = new String[values.length];
        for (int i = 0; i < values.length; i++) labels[i] = values[i] + (size ? " dp" : "%");
        new AdaptiveDialog.Builder(this).setTitle(size ? "最大按钮尺寸" : "按钮不透明度")
                .setItems(labels, (d, i) -> {
                    change(() -> {
                        if (size) layout.size = values[i];
                        else layout.opacity = values[i];
                    });
                    if (size) d.dismiss();
                }).show();
    }

    private void save() {
        if (order != null && partialOrder && !original.equals(snapshot())) {
            new AdaptiveDialog.Builder(this).setTitle("补齐圆盘槽位？")
                    .setMessage("原顺序省略了部分按钮。保存会补齐八个槽位，保留各按钮的独立显隐开关。")
                    .setPositiveButton("保存", (d, i) -> { partialOrder = false; save(); })
                    .setNegativeButton("取消", null).show();
            return;
        }
        if (!original.equals(snapshot())) {
            try {
                if (order != null) SharedPreferencesUtil.putString(SharedPreferencesUtil.PLAYER_QOOKIE_BUTTON_ORDER, snapshot());
                else PlayerLayout.save(key(), reset ? null : layout);
            } catch (JSONException invalid) {
                MsgUtil.showMsg("布局无效，请重置");
                return;
            }
            MsgUtil.showMsg("已保存，重新进入播放页生效");
        }
        finish();
    }

    private void confirmDiscard(Runnable proceed) {
        if (original.equals(snapshot())) proceed.run();
        else new AdaptiveDialog.Builder(this).setTitle("放弃未保存的调整？")
                .setPositiveButton("放弃", (d, i) -> proceed.run()).setNegativeButton("继续编辑", null).show();
    }

    @Override public void onBackPressed() {
        if (!SharedPreferencesUtil.getBoolean("back_disable", false)) confirmDiscard(this::finish);
    }
}
