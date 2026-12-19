package com.RobinNotBad.BiliClient.util.view;

import android.content.Context;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.ScreenProfile;

/**
 * 列表底部状态条（布局里的 {@code @id/loadMoreTip}）的统一控制器。
 *
 * <p>本类只做机械翻译：可显示/隐藏、文案、点击重试与「没有更多了」的自动收起；
 * 真正的状态判定在纯函数 {@link LoadMoreTipPolicy}。
 *
 * <p>四个列表基类（{@code RefreshListActivity / RefreshMainActivity / RefreshListFragment /
 * SearchFragment}）共用同一份实现；它们没有继承关系，用组合避免各自漂移。
 *
 * <p>圆屏：底部条的文字宽度按 {@link RoundGeometry#verticalInsetForWidth} 求安全内缩，
 * 避免文字落在圆弧切角里；方屏保持普通 6dp 内边距。列表本身的靠边缩放渐隐（WearEdgeCards）
 * 不受影响，因为它作用在 RecyclerView 卡片上。
 *
 * <p>所有方法要求主线程调用。
 */
public final class LoadMoreTipController {

    private final TextView tip;
    private final Runnable onRetry;
    private LoadMoreTipPolicy.State state = LoadMoreTipPolicy.State.HIDDEN;

    private final Runnable hideTask = new Runnable() {
        @Override
        public void run() {
            if (tip == null) return;
            tip.setText("");
            tip.setVisibility(View.GONE);
            state = LoadMoreTipPolicy.State.HIDDEN;
        }
    };

    public LoadMoreTipController(TextView tip, Runnable onRetry) {
        this.tip = tip;
        this.onRetry = onRetry;
    }

    /** 按状态重画。任何一次重画都先撤掉上一次的自动收起定时器。 */
    public void render(LoadMoreTipPolicy.State newState) {
        if (tip == null) return;
        if (newState == null) newState = LoadMoreTipPolicy.State.HIDDEN;
        if (newState == state) return; // 幂等：同一状态重复绘制不重启定时器
        tip.removeCallbacks(hideTask);
        state = newState;

        if (!LoadMoreTipPolicy.isVisible(newState)) {
            tip.setText("");
            tip.setVisibility(View.GONE);
            tip.setOnClickListener(null);
            tip.setClickable(false);
            tip.setContentDescription(null);
            return;
        }

        Context context = tip.getContext();
        if (newState == LoadMoreTipPolicy.State.LOADING) {
            tip.setText(R.string.load_more_loading);
            tip.setTextColor(ContextCompat.getColor(context, R.color.text_gray));
            tip.setOnClickListener(null);
            tip.setClickable(false);
            tip.setContentDescription(null);
        } else if (newState == LoadMoreTipPolicy.State.ERROR) {
            tip.setText(R.string.load_more_failed_retry);
            tip.setTextColor(ThemeManager.getPrimary());
            tip.setOnClickListener(v -> {
                if (onRetry != null) onRetry.run();
            });
            tip.setClickable(true);
            tip.setContentDescription(context.getString(R.string.load_more_retry_action));
        } else {
            // END
            tip.setText(R.string.load_more_no_more);
            tip.setTextColor(ContextCompat.getColor(context, R.color.text_gray));
            tip.setOnClickListener(null);
            tip.setClickable(false);
            tip.setContentDescription(null);
        }
        applyLayout(context);
        tip.setVisibility(View.VISIBLE);
        if (LoadMoreTipPolicy.autoHides(newState)) {
            tip.postDelayed(hideTask, LoadMoreTipPolicy.END_VISIBLE_MS);
        }
    }

    /** 当前渲染状态（测试/诊断用）。 */
    public LoadMoreTipPolicy.State getState() {
        return state;
    }

    /**
     * 排版内边距与圆屏安全区的矩形约束。
     *
     * <p>圆屏几何门禁按控件的可见矩形四角判「出圆」，只把文字居中放在全宽 TextView 里、
     * 靠 padding 抬高仍会四角出圆（UI 冒烟 favorite-video 曾因此失败）。所以在圆屏上
     * 把控件本身收成一个居中矩形：宽度取屏幕短边 75%（足够 9 字 12sp 文案），再按
     * 内接圆反解底部 margin，使矩形四角留有 2dp 容差全部落在圆内。
     * 方屏保持原 16dp/6dp 内边距、无额外 margin。
     */
    private void applyLayout(Context context) {
        int left = dp(context, 16f);
        int right = dp(context, 16f);
        int top = dp(context, 6f);
        int bottom = dp(context, 6f);
        int marginH = 0;
        int marginBottom = 0;
        try {
            if (ScreenProfile.isRoundUi(context) || ScreenProfile.isRoundScreen(context)) {
                left = dp(context, 4f);
                right = dp(context, 4f);
                int[] size = ScreenProfile.physicalScreenSizePx(context);
                int sw = size[0];
                int sh = size[1];
                int diameter = Math.min(sw, sh);
                int parentW = 0;
                if (tip.getParent() instanceof View) {
                    parentW = ((View) tip.getParent()).getWidth();
                }
                if (parentW <= 0) parentW = sw;
                int targetW = Math.min(parentW, (int) (diameter * 0.75f));
                marginH = Math.max(0, (parentW - targetW) / 2);
                double radius = diameter / 2.0;
                double tolerance = 2.0 * context.getResources().getDisplayMetrics().density;
                double allowed = Math.max(0, radius - tolerance);
                double half = targetW / 2.0;
                double vertical = Math.sqrt(Math.max(0, allowed * allowed - half * half));
                marginBottom = (int) Math.ceil(Math.max(0, radius - vertical));
            }
        } catch (Throwable ignored) {
            //几何计算失败退回默认 padding/无 margin，不影响列表功能
        }
        tip.setPadding(left, top, right, bottom);
        ViewGroup.LayoutParams lp = tip.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) lp;
            if (margins.leftMargin != marginH || margins.rightMargin != marginH
                    || margins.bottomMargin != marginBottom) {
                margins.leftMargin = marginH;
                margins.rightMargin = marginH;
                margins.bottomMargin = marginBottom;
                tip.setLayoutParams(margins);
            }
        }
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /** 页面销毁时撤掉还没到点的自动收起与点击引用。 */
    public void release() {
        if (tip == null) return;
        tip.removeCallbacks(hideTask);
        tip.setOnClickListener(null);
        tip.setClickable(false);
    }
}