package com.RobinNotBad.BiliClient.activity.settings;

import android.annotation.SuppressLint;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.ui.theme.ReColorScheme;
import com.RobinNotBad.BiliClient.ui.theme.ThemeContrast;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.BiliCardView;
import com.RobinNotBad.BiliClient.ui.widget.ReChip;
import com.RobinNotBad.BiliClient.ui.widget.ReSegmentedButton;

/**
 * 界面预览：设计系统的**验收页面**（不是业务页面）。
 *
 * <p>这里摆的是线上真实使用的控件（卡片 / chip / segmented button / 语义色色块），
 * 换主题色或背景图后进入本页，就能一眼看出新体系是否协调。
 *
 * <p>页面内容不含任何写死色值：全部来自 {@link ThemeManager}。
 */
public class UIPreviewActivity extends BaseActivity {

    private LinearLayout swatchContainer;

    @SuppressLint("MissingInflatedId")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_setting_ui_preview);

        BiliCardView highlightCard = findViewById(R.id.preview_highlight_card);
        if (highlightCard != null) highlightCard.setHighlighted(true);

        ReChip all = findViewById(R.id.chip_demo_1);
        if (all != null) all.setChecked(true, false);

        ReSegmentedButton segment = findViewById(R.id.segment_demo);
        if (segment != null) {
            segment.setItems(new String[]{"综合", "最新", "最热"}, 0);
        }

        swatchContainer = findViewById(R.id.token_swatches);
        buildSwatches();
        showContrastHint();
    }

    /**
     * 语义色色块：每行 3 个「圆角色块 + 名称 + 对比度」。
     * 显示的是**当前生效**的颜色，不是设计稿常量——这样才能验证动态取色是否真的落到组件上。
     */
    private void buildSwatches() {
        if (swatchContainer == null) return;
        swatchContainer.removeAllViews();

        ReColorScheme scheme = ThemeManager.getScheme();
        String[] names = {
                "Primary", "Primary Container", "Secondary",
                "Surface Container", "Surface Container High", "Outline",
                "Outline Variant", "Error", "Success",
                "Warning", "On Surface", "On Surface Variant"
        };
        int[] colors = {
                scheme.primary, scheme.primaryContainer, scheme.secondary,
                scheme.surfaceContainer, scheme.surfaceContainerHigh, scheme.outline,
                scheme.outlineVariant, scheme.error, scheme.success,
                scheme.warning, scheme.onSurface, scheme.onSurfaceVariant
        };

        int perRow = 3;
        LinearLayout row = null;
        for (int i = 0; i < colors.length; i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i > 0) rowLp.topMargin = DesignTokens.dp(this, DesignTokens.SPACE_M_DP);
                row.setLayoutParams(rowLp);
                swatchContainer.addView(row);
            }
            row.addView(buildSwatch(names[i], colors[i]));
        }
    }

    private LinearLayout buildSwatch(String name, int color) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        cell.setLayoutParams(lp);

        android.view.View block = new android.view.View(this);
        int size = DesignTokens.dp(this, 26);
        LinearLayout.LayoutParams blockLp = new LinearLayout.LayoutParams(size, size);
        block.setLayoutParams(blockLp);
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setCornerRadius(DesignTokens.dp(this, DesignTokens.SPACE_M_DP));
        shape.setColor(color);
        // 半透明 token 在纯黑上看不出边界，补一圈发丝描边让 alpha 可见
        shape.setStroke(Math.max(1, DesignTokens.dp(this, DesignTokens.STROKE_HAIRLINE_DP)),
                ThemeManager.getOutlineVariant());
        block.setBackground(shape);
        cell.addView(block);

        TextView label = new TextView(this);
        label.setText(name);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        label.setGravity(Gravity.CENTER);
        label.setAlpha(0.7f);
        label.setMaxLines(2);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        labelLp.topMargin = DesignTokens.dp(this, DesignTokens.SPACE_XS_DP);
        label.setLayoutParams(labelLp);
        cell.addView(label);

        return cell;
    }

    /**
     * 可读性提示：把「玻璃卡片 + 当前壁纸」合成后算一次对比度。
     *
     * <p>刻意做成**只提示不自动改色**：玻璃透明度与圆角是设计语言，不因某张壁纸自动变化。
     */
    private void showContrastHint() {
        TextView hint = findViewById(R.id.contrast_hint);
        if (hint == null) return;
        try {
            ThemeContrast.Report report = ThemeContrast.evaluate();
            String source = ThemeManager.isDynamicFromWallpaper() ? "壁纸动态配色" : "手动/默认配色";
            hint.setText("可读性评估（" + source + "）：\n" + report.summary);
            hint.setAlpha(report.level == ThemeContrast.LEVEL_GOOD ? 0.7f : 1f);
            if (report.level != ThemeContrast.LEVEL_GOOD) {
                hint.setTextColor(ThemeManager.getWarning());
            }
        } catch (Throwable t) {
            hint.setText("可读性评估不可用：" + t.getClass().getSimpleName());
        }
    }
}
