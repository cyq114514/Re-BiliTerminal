package com.RobinNotBad.BiliClient.ui.theme;

import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;

/**
 * State Layer 的构造入口：把"填充 + 描边 + 圆角"的玻璃胶囊包成带交互状态的 Drawable。
 *
 * <p>只给**新组件**用（ReChip / ReSegmentedButton / 后续统一按钮）。
 * 既有卡片继续走 {@code press_scale} 按压缩放，不改它们，避免一次全站改交互。
 */
public final class StateLayer {

    private StateLayer() {
    }

    /**
     * 玻璃胶囊底：圆角矩形 + 半透明填充 + 发丝描边，并叠 MD3 状态层。
     *
     * @param fillColor   填充色（可含 alpha，玻璃卡片要的就是半透明）
     * @param strokeColor 描边色
     * @param strokePx    描边宽度（px，0.5dp 传 1 也可接受）
     * @param radiusPx    圆角（px）
     * @param layerColor  状态层颜色（不含 alpha）
     */
    public static StateLayerDrawable pill(int fillColor, int strokeColor, int strokePx,
                                          float radiusPx, int layerColor) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setColor(fillColor);
        shape.setCornerRadius(Math.max(0f, radiusPx));
        if (strokePx > 0) shape.setStroke(strokePx, strokeColor);

        StateLayerDrawable layer = new StateLayerDrawable(shape, radiusPx);
        layer.setLayerColor(layerColor);
        return layer;
    }

    /** 把任意已有 Drawable 包成状态层（圆角需调用方自己给出，因为 Drawable 读不到形状） */
    public static StateLayerDrawable wrap(Drawable content, float radiusPx, int layerColor) {
        StateLayerDrawable layer = new StateLayerDrawable(content, radiusPx);
        layer.setLayerColor(layerColor);
        return layer;
    }

    /**
     * 更新已包装状态层的填充色（选中态切换用）。
     *
     * <p>只改内容 Drawable 的颜色，不动 overlay —— 状态层颜色由调用方另行 {@code setLayerColor}。
     */
    public static void setFill(StateLayerDrawable layer, int fillColor) {
        if (layer == null) return;
        Drawable content = layer.getContent();
        if (content instanceof GradientDrawable) {
            ((GradientDrawable) content).setColor(fillColor);
            layer.invalidateSelf();
        }
    }

    /** 更新已包装状态层的描边 */
    public static void setStroke(StateLayerDrawable layer, int strokePx, int strokeColor) {
        if (layer == null) return;
        Drawable content = layer.getContent();
        if (content instanceof GradientDrawable) {
            ((GradientDrawable) content).setStroke(strokePx, strokeColor);
            layer.invalidateSelf();
        }
    }
}
