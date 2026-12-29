package com.RobinNotBad.BiliClient.util.view;

import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.view.OneShotPreDrawListener;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.recyclerview.widget.RecyclerView;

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

    private EndViewport viewport;

    /** 评论与动态会预取末页。游标到底不代表用户已经看完了新插入的行。 */
    public void followEnd(RecyclerView list, LifecycleOwner owner) {
        if (viewport != null) viewport.release();
        viewport = new EndViewport(list, owner.getLifecycle());
    }

    public void render(LoadMoreTipPolicy.State newState) {
        if (viewport != null) {
            viewport.setTerminal(newState == LoadMoreTipPolicy.State.END);
            if (newState == LoadMoreTipPolicy.State.END) return;
        }
        draw(newState);
    }

    private void draw(LoadMoreTipPolicy.State newState) {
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

    private final class EndViewport extends RecyclerView.OnScrollListener implements LifecycleEventObserver,
            View.OnAttachStateChangeListener, View.OnLayoutChangeListener {
        private final RecyclerView list;
        private final Lifecycle lifecycle;
        private final Rect bounds = new Rect();
        private OneShotPreDrawListener pending;
        private boolean terminal;
        // 单次到达只展示一次。定时器隐藏后，重复 render 和布局不能重新弹起。
        private boolean consumed;
        private int shownCount, shownHeight, firstPosition, firstTop;

        EndViewport(RecyclerView list, Lifecycle lifecycle) {
            this.list = list;
            this.lifecycle = lifecycle;
            list.addOnScrollListener(this);
            list.addOnAttachStateChangeListener(this);
            list.addOnLayoutChangeListener(this);
            lifecycle.addObserver(this);
        }

        void setTerminal(boolean end) {
            if (terminal == end) return;
            terminal = end;
            consumed = false;
            cancelPending();
            if (end) {
                draw(LoadMoreTipPolicy.State.HIDDEN);
                // 尚未设置适配器的静态列表没有可滚动内容。
                if (list.getAdapter() == null && lifecycle.getCurrentState().isAtLeast(Lifecycle.State.RESUMED)
                        && list.isShown()) showOnce();
                else schedule();
            }
        }

        @Override public void onStateChanged(LifecycleOwner owner, Lifecycle.Event event) {
            if (event == Lifecycle.Event.ON_RESUME) schedule();
            if (event == Lifecycle.Event.ON_PAUSE) hide();
        }

        @Override public void onViewAttachedToWindow(View v) { schedule(); }
        @Override public void onViewDetachedFromWindow(View v) { hide(); }
        @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                              int oldL, int oldT, int oldR, int oldB) {
            schedule();
        }

        private void hide() {
            cancelPending();
            if (state == LoadMoreTipPolicy.State.END) draw(LoadMoreTipPolicy.State.HIDDEN);
        }

        @Override public void onScrolled(RecyclerView view, int dx, int dy) {
            if (!terminal) return;
            if (dy < 0) {
                // 隐藏底栏会把空间还给列表，不能把紧接着的重排误当作重新到底。
                consumed = true;
                hide();
            } else {
                if (dy > 0 && state != LoadMoreTipPolicy.State.END) consumed = false;
                schedule();
            }
        }

        @Override public void onScrollStateChanged(RecyclerView view, int next) {
            if (next == RecyclerView.SCROLL_STATE_IDLE) schedule();
        }

        private void schedule() {
            if (!terminal || pending != null || !lifecycle.getCurrentState().isAtLeast(Lifecycle.State.RESUMED)
                    || list.getScrollState() != RecyclerView.SCROLL_STATE_IDLE) return;
            pending = OneShotPreDrawListener.add(list, () -> {
                pending = null;
                if (!terminal || !list.isShown() || list.hasPendingAdapterUpdates()
                        || list.getScrollState() != RecyclerView.SCROLL_STATE_IDLE) return;
                RecyclerView.LayoutManager layout = list.getLayoutManager();
                if (layout == null || list.getAdapter() == null) return;
                int count = layout.getItemCount();
                // 话题页没有固定表头。服务端确认的空末页沿用原提示；EMPTY/ERROR 不会走到此处。
                if (count == 0) {
                    if (!consumed) showOnce();
                    return;
                }
                View last = layout.findViewByPosition(count - 1);
                // 仅在已显示时补回提示条自己占用的高度，避免布局收缩被当作离开底部。
                int edge = list.getHeight() - list.getPaddingBottom();
                if (state == LoadMoreTipPolicy.State.END) {
                    edge += tip.getHeight();
                    if (tip.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) tip.getLayoutParams();
                        edge += lp.topMargin + lp.bottomMargin;
                    }
                    // 矮末行可能因提示条本身缩小列表而完全被回收。仅保留同一锚点的原计时。
                    View first = layout.getChildAt(0);
                    if (last == null && first != null && count == shownCount
                            && list.getHeight() < shownHeight && edge + list.getPaddingBottom() >= shownHeight
                            && layout.getPosition(first) == firstPosition && first.getTop() == firstTop) return;
                }
                // 图片/长评论高度不一，不能只检查最后一项是否已经绑定或露头。
                if (last != null) layout.getDecoratedBoundsWithMargins(last, bounds);
                if (last == null || bounds.bottom > edge) {
                    // 几何变化可以收起提示，但只有实际向末尾滚动才能重新触发。
                    hide();
                } else if (!consumed) {
                    showOnce();
                }
            });
            list.invalidate();
        }

        private void showOnce() {
            consumed = true;
            RecyclerView.LayoutManager layout = list.getLayoutManager();
            View first = layout == null ? null : layout.getChildAt(0);
            shownCount = first == null ? 0 : layout.getItemCount();
            shownHeight = list.getHeight();
            firstPosition = first == null ? RecyclerView.NO_POSITION : layout.getPosition(first);
            firstTop = first == null ? 0 : first.getTop();
            draw(LoadMoreTipPolicy.State.END);
        }

        private void cancelPending() {
            if (pending != null) pending.removeListener();
            pending = null;
        }

        void release() {
            cancelPending();
            list.removeOnScrollListener(this);
            list.removeOnAttachStateChangeListener(this);
            list.removeOnLayoutChangeListener(this);
            lifecycle.removeObserver(this);
            if (state == LoadMoreTipPolicy.State.END) draw(LoadMoreTipPolicy.State.HIDDEN);
        }
    }

    /** 页面销毁时撤掉还没到点的自动收起与点击引用。 */
    public void release() {
        if (viewport != null) {
            viewport.release();
            viewport = null;
        }
        if (tip == null) return;
        tip.removeCallbacks(hideTask);
        tip.setOnClickListener(null);
        tip.setClickable(false);
    }
}