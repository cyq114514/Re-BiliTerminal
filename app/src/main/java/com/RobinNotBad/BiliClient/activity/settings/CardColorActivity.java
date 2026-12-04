package com.RobinNotBad.BiliClient.activity.settings;

import android.annotation.SuppressLint;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.ui.widget.ColorPickerView;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.Locale;

/**
 * 卡片底色调色器（2026-12-05 需求）。
 *
 * <p>与「主题配色」分开：那里调的是全站强调色种子（按钮、选中态、链接色），
 * 这里只调卡片的底色 RGB 与透明度，不动强调色。
 *
 * <p>存储形状：{@link SharedPreferencesUtil#UI_CARD_COLOR} 保存完整 ARGB，0 表示「跟随默认」。
 * 默认卡片底是 {@code #4D262626}（30% 透明），所以透明度单独给一个 0-100 的输入。
 *
 * <p>生效口径与主题色一致：本页即时刷新提示，其他页面重新进入后生效。
 */
public class CardColorActivity extends BaseActivity {

    /** 默认卡片底的 RGB（@color/card_bg_new = #4D262626） */
    private static final int DEFAULT_RGB = 0x262626;
    private static final int DEFAULT_ALPHA_PERCENT = 30;

    /** 预设底色：都是暗色系，与暗底半透明卡片的视觉语言一致 */
    private static final int[] PRESET_COLORS = {
            0x262626, 0x1C1C1C, 0x2B2B33, 0x33202A, 0x1E2A2E,
            0x2A2620, 0x2E2A3A, 0x202E26, 0x3A2A2A, 0x222630
    };
    private static final String[] PRESET_NAMES = {
            "默认灰", "纯黑", "石墨", "暗玫", "暗青", "暗棕", "暗紫", "暗绿", "暗红", "暗蓝"
    };

    private ColorPickerView colorPicker;
    private EditText hexInput;
    private EditText alphaInput;
    private TextView stateText;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        asyncInflate(R.layout.activity_card_color, (layoutView, resId) -> {
            colorPicker = findViewById(R.id.color_picker);
            hexInput = findViewById(R.id.hex_input);
            alphaInput = findViewById(R.id.alpha_input);
            stateText = findViewById(R.id.card_color_state);

            int saved = SharedPreferencesUtil.getInt(SharedPreferencesUtil.UI_CARD_COLOR, 0);
            int rgb = saved == 0 ? DEFAULT_RGB : (saved & 0xFFFFFF);
            int alphaPercent = saved == 0
                    ? DEFAULT_ALPHA_PERCENT
                    : Math.round(Color.alpha(saved) * 100f / 255f);
            colorPicker.setColor(0xFF000000 | rgb);
            hexInput.setText(String.format(Locale.US, "#%06X", rgb));
            alphaInput.setText(String.valueOf(alphaPercent));
            updateState();

            buildPresets();
            findViewById(R.id.btn_apply_card_color).setOnClickListener(v -> applyCardColor());
            findViewById(R.id.btn_reset_card_color).setOnClickListener(v -> {
                SharedPreferencesUtil.putInt(SharedPreferencesUtil.UI_CARD_COLOR, 0);
                colorPicker.setColor(0xFF000000 | DEFAULT_RGB);
                hexInput.setText(String.format(Locale.US, "#%06X", DEFAULT_RGB));
                alphaInput.setText(String.valueOf(DEFAULT_ALPHA_PERCENT));
                updateState();
                MsgUtil.showMsg("已恢复默认卡片颜色\n返回其他页面后生效");
            });
        });
    }

    /** 预设色块用代码生成：10 个 View 写进 XML 会重复十几遍同样的属性 */
    private void buildPresets() {
        LinearLayout container = findViewById(R.id.preset_container);
        if (container == null) return;
        float density = getResources().getDisplayMetrics().density;
        int size = Math.round(28 * density);
        LinearLayout row = null;
        for (int i = 0; i < PRESET_COLORS.length; i++) {
            if (i % 5 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
                container.addView(row);
            }
            final int rgb = PRESET_COLORS[i];
            View swatch = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.setMarginEnd(Math.round(8 * density));
            lp.topMargin = Math.round(6 * density);
            swatch.setLayoutParams(lp);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(8 * density);
            bg.setColor(0xFF000000 | rgb);
            bg.setStroke(Math.round(density), 0x33FFFFFF);
            swatch.setBackground(bg);
            swatch.setContentDescription(PRESET_NAMES[i]);
            swatch.setOnClickListener(v -> {
                colorPicker.setColor(0xFF000000 | rgb);
                hexInput.setText(String.format(Locale.US, "#%06X", rgb));
                updateState();
            });
            if (row != null) row.addView(swatch);
        }
    }

    private void applyCardColor() {
        int rgb = colorPicker.getColor() & 0xFFFFFF;
        //输入框里是 6 位 HEX 时以输入为准（用户可能直接粘贴色值）
        String hex = hexInput.getText().toString().trim().replace("#", "");
        if (hex.matches("^[0-9a-fA-F]{6}$")) {
            try {
                rgb = (int) Long.parseLong(hex, 16) & 0xFFFFFF;
            } catch (NumberFormatException ignored) {
            }
        }
        int percent = DEFAULT_ALPHA_PERCENT;
        try {
            percent = Integer.parseInt(alphaInput.getText().toString().trim());
        } catch (Throwable ignored) {
        }
        percent = Math.max(0, Math.min(100, percent));
        int alpha = Math.round(percent * 255f / 100f);
        SharedPreferencesUtil.putInt(SharedPreferencesUtil.UI_CARD_COLOR,
                (alpha << 24) | (rgb & 0xFFFFFF));
        updateState();
        MsgUtil.showMsg("已设置卡片颜色 " + String.format(Locale.US, "#%06X", rgb)
                + "（" + percent + "% 不透明）\n返回其他页面后生效");
    }

    private void updateState() {
        if (stateText == null) return;
        int saved = SharedPreferencesUtil.getInt(SharedPreferencesUtil.UI_CARD_COLOR, 0);
        if (saved == 0) {
            stateText.setText("当前：跟随默认 #4D262626（30% 不透明）");
        } else {
            int percent = Math.round(Color.alpha(saved) * 100f / 255f);
            stateText.setText(String.format(Locale.US,
                    "当前：自定义 #%06X（%d%% 不透明）", saved & 0xFFFFFF, percent));
        }
    }
}
