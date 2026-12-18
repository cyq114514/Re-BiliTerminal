package com.RobinNotBad.BiliClient.util.view;

import android.content.Context;
import android.graphics.Paint;
import android.view.View;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.RoundGeometry;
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
        applySafePadding(context);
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
     * 圆屏：按实际文字宽度反解底部安全内缩，让单行文字完全落在圆心安全区内；
     * 方屏只保留既有的上下 6dp / 左右 16dp。
     */
    private void applySafePadding(Context context) {
        int left = dp(context, 16f);
        int right = dp(context, 16f);
        int top = dp(context, 6f);
        int bottom = dp(context, 6f);
        try {
            if (ScreenProfile.isRoundUi(context) || ScreenProfile.isRoundScreen(context)) {
                //圆屏水平安全区：12sp 的「加载失败，点击重试」9 个字约 216px，左右 16dp 会把文字挤到省略号
                left = dp(context, 8f);
                right = dp(context, 8f);
                int[] size = ScreenProfile.physicalScreenSizePx(context);
                int sw = size[0];
                int sh = size[1];
                Paint paint = tip.getPaint();
                int textWidth = paint != null ? (int) Math.ceil(paint.measureText(tip.getText().toString())) : 0;
                int contentWidth = Math.min(sw, textWidth + dp(context, 24f));
                int inset = RoundGeometry.verticalInsetForWidth(sw, sh, contentWidth);
                bottom = Math.max(bottom, Math.min(inset, dp(context, 48f)));
            }
        } catch (Throwable ignored) {
            //安全内缩失败退回默认 padding，不影响列表功能
        }
        tip.setPadding(left, top, right, bottom);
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