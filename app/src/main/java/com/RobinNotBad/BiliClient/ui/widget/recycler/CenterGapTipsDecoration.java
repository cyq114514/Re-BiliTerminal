package com.RobinNotBad.BiliClient.ui.widget.recycler;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.animation.ValueAnimator;
import android.view.animation.LinearInterpolator;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

/**
 * 屏幕内缩留白区的 tips（测32）：从「画在列表背景上、固定不动」改为
 * {@link RecyclerView.ItemDecoration} —— 文字画在首项之上 / 末项之下的 padding 区，
 * 位置取自子项实时坐标，因此随内容滚动、且不会与卡片重叠。
 *
 * <p>文案取自回声洞（测35）：留白区只画首行摘要、点击弹窗显示全文；部分页面（搜索 / 设置）
 * 由 {@link #showTipsOn(String)} 判定后不挂载，见 ScreenCenterScroll。
 *
 * <p>纯逻辑 {@link #hitTest(float, float, Rect, Rect)} 与 {@link #showTipsOn(String)}
 * 供 JVM 单测钉死，避免界面行为靠真机肉眼验证。
 */
public class CenterGapTipsDecoration extends RecyclerView.ItemDecoration {

    public static final int NONE = -1, TOP = 0, BOTTOM = 1;

    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String topTip, bottomTip;          //全文（点击弹窗用）
    private final String topLine, bottomLine;        //单行摘要（留白区绘制用）
    private final float density;
    private final Activity host;
    //最近一次绘制的命中矩形（ RecyclerView 坐标系），onDraw 每次重算
    private final Rect topRect = new Rect();
    private final Rect bottomRect = new Rect();
    //测36：跑马灯（与标题同一实验室开关 marquee_enable）。超长文案左右滚动，短文案静态居中。
    private final boolean marqueeEnabled;
    private float marqueePhase = 0f;
    private ValueAnimator marqueeAnimator;
    private java.lang.ref.WeakReference<RecyclerView> marqueeRef;
    //上游复核：提示滚出留白区后不再空转刷新；轻触弹窗、拖动不算点击。
    private float visibleTextWidth;
    private long animatorDurationMs;
    private float downX = Float.MIN_VALUE, downY = Float.MIN_VALUE;
    //保存 attach 时注册的监听器引用，供 detach 时成对移除，避免开关切换反复叠加监听器（闭环）。
    private RecyclerView.OnItemTouchListener touchListener;
    private View.OnAttachStateChangeListener attachStateListener;

    public CenterGapTipsDecoration(Activity host, String topTip, String bottomTip, float density) {
        this.host = host;
        this.topTip = topTip == null ? "" : topTip;
        this.bottomTip = bottomTip == null ? "" : bottomTip;
        //测35：回声洞文案有多段/署名，留白区只画首行摘要；弹窗仍显示全文。
        this.topLine = com.RobinNotBad.BiliClient.util.EchoTipsPicker.tipLine(this.topTip);
        this.bottomLine = com.RobinNotBad.BiliClient.util.EchoTipsPicker.tipLine(this.bottomTip);
        this.density = density > 0f ? density : 1f;
        this.marqueeEnabled = SharedPreferencesUtil.getBoolean("marquee_enable", true);
        textPaint.setColor(Color.argb(150, 235, 224, 226));
        //统一用 LEFT 对齐：短文案算居中起点、长文案按 marqueeX 滚动起点，都从文字左缘落笔。
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(14f * this.density);
    }

    private int dp(float value) {
        return Math.round(value * density);
    }

    /**
     * 页面是否显示 tips：搜索页 / 设置页 / 发私信页不显示，消息页等其余页面显示。
     * 用例名取 Activity 的 simpleName，避免依赖具体包路径。
     */
    public static boolean showTipsOn(String activitySimpleName) {
        if (activitySimpleName == null) return true;
        if (activitySimpleName.contains("Search")) return false;
        if (activitySimpleName.startsWith("Setting")) return false;
        //测36：发私信页不显示 tips（消息页 MessageActivity 仍显示）
        if (activitySimpleName.contains("PrivateMsg")) return false;
        return true;
    }

    /**
     * 按可用像素宽度截断文本并加省略号（纯逻辑，供单测）。
     * 宽 &lt;=0 或文本为空返回原样；文本已能放下则原样返回。
     */
    public static String fitToWidth(String text, float textWidth, float maxWidth) {
        if (text == null || text.isEmpty() || maxWidth <= 0 || textWidth <= maxWidth) return text;
        String ellipsis = "…";
        int cutoff = Math.max(0, (int) (text.length() * maxWidth / textWidth) - 1);
        return text.substring(0, Math.min(cutoff, text.length())) + ellipsis;
    }

    /**
     * 跑马灯位移（纯逻辑，供单测）：返回文字绘制起点的 x 偏移（相对视图左边缘）。
     * 文字放得下（含等于）时返回 0，调用方按居中对齐绘制即可；放不下时随 phase∈[0,1)
     * 从「右缘刚进视图」滚到「左缘完全移出视图」，形成无缝循环滚动。
     *
     * @param phase     动画相位 0..1
     * @param textWidth 文字总宽（px）
     * @param viewWidth 可用视图宽（px）
     */
    public static float marqueeX(float phase, float textWidth, float viewWidth) {
        if (viewWidth <= 0 || textWidth <= viewWidth) return 0f;
        float p = phase - (float) Math.floor(phase);
        //起点：文字左缘在视图右缘（刚好要出现）；终点：文字右缘在视图左缘（完全移出）
        float span = textWidth + viewWidth;
        return viewWidth - span * p;
    }

    /** 文案绘制起点 x（相对视图左缘）：短文案居中、超长文案按开关决定跑马灯或静态。 */
    public static float tipStartX(float phase, float textWidth, float viewWidth, boolean marqueeEnabled) {
        if (viewWidth <= 0) return 0f;
        if (textWidth <= viewWidth) return (viewWidth - textWidth) / 2f;
        return marqueeEnabled ? marqueeX(phase, textWidth, viewWidth) : 0f;
    }

    /** 点击是否命中顶部/底部 tips 矩形。空矩形（宽<=0）视为不可命中。 */
    public static int hitTest(float x, float y, Rect top, Rect bottom) {
        if (top != null && top.width() > 0 && top.contains((int) x, (int) y)) return TOP;
        if (bottom != null && bottom.width() > 0 && bottom.contains((int) x, (int) y)) return BOTTOM;
        return NONE;
    }

    /** 轻触判定（纯逻辑）：位移超过系统近似 slop 视为拖动，不弹提示。 */
    static boolean isTap(float dx, float dy, float slopPx) {
        return Math.abs(dx) <= slopPx && Math.abs(dy) <= slopPx;
    }

    /** 跑马灯是否允许运行：提示可见且宿主至少 STARTED（纯逻辑，供单测）。 */
    static boolean marqueeAllowed(boolean tipVisible, boolean foreground) {
        return tipVisible && foreground;
    }

    /** 从 Context 里找承载它的 Activity（可能是 ContextThemeWrapper 包装多层）。 */
    private static Activity findActivity(Context ctx) {
        while (ctx instanceof ContextWrapper) {
            if (ctx instanceof Activity) return (Activity) ctx;
            ctx = ((ContextWrapper) ctx).getBaseContext();
        }
        return null;
    }

    public static Activity activityOf(Context ctx) { return findActivity(ctx); }

    @Override
    public void onDraw(@NonNull Canvas c, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
        int count = state.getItemCount();
        int childCount = parent.getChildCount();
        if (count <= 0 || childCount == 0) {
            topRect.setEmpty();
            bottomRect.setEmpty();
            visibleTextWidth = 0f;
            stopAnim();
            return;
        }
        int padTop = parent.getPaddingTop();
        int padBottom = parent.getPaddingBottom();
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baselineOffset = (fm.ascent + fm.descent) / 2f;

        //顶部：仅当第一个子项确实是数据首项（滚动到顶时才画），画在其上方的留白区中央。
        View first = parent.getChildAt(0);
        if (padTop > 0 && parent.getChildAdapterPosition(first) == 0) {
            int top = first.getTop() - padTop;
            int bottom = first.getTop();
            if (bottom > top) {
                drawTipLine(c, topLine, top, bottom, baselineOffset, parent.getWidth());
                setVisibleTipRect(topRect, topLine, top, bottom, parent.getWidth(), parent.getHeight());
            } else {
                topRect.setEmpty();
            }
        } else {
            topRect.setEmpty();
        }

        //底部：仅当最后一个子项确实是数据末项，画在其下方的留白区中央。
        View last = parent.getChildAt(childCount - 1);
        if (padBottom > 0 && parent.getChildAdapterPosition(last) == count - 1) {
            int top = last.getBottom();
            int bottom = top + padBottom;
            if (bottom > top) {
                drawTipLine(c, bottomLine, top, bottom, baselineOffset, parent.getWidth());
                setVisibleTipRect(bottomRect, bottomLine, top, bottom, parent.getWidth(), parent.getHeight());
            } else {
                bottomRect.setEmpty();
            }
        } else {
            bottomRect.setEmpty();
        }
        //上游复核：提示不在屏幕上就停掉动画，避免持续 invalidate 整张列表耗电/掉帧。
        visibleTextWidth = Math.max(topRect.isEmpty() ? 0f : textPaint.measureText(topLine),
                bottomRect.isEmpty() ? 0f : textPaint.measureText(bottomLine));
        ensureMarquee();
    }

    static void setVisibleTipRect(Rect rect, String line, int top, int bottom, int width, int height) {
        rect.setEmpty();
        if (line != null && !line.isEmpty() && width > 0 && height > 0
                && Math.max(top, 0) < Math.min(bottom, height)) {
            rect.set(0, Math.max(top, 0), width, Math.min(bottom, height));
        }
    }

    /** 绘制单行 tips：短文案静态居中，超长文案按 marquee_enable 跑马灯滚动（关闭则截断）。 */
    private void drawTipLine(Canvas c, String line, int top, int bottom,
                             float baselineOffset, int viewWidth) {
        if (line == null || line.isEmpty()) return;
        float avail = viewWidth - dp(16);
        float textWidth = textPaint.measureText(line);
        String toDraw = line;
        if (textWidth > avail && !marqueeEnabled) {
            toDraw = fitToWidth(line, textWidth, avail);
            textWidth = textPaint.measureText(toDraw);
        }
        float startX = tipStartX(marqueePhase, textWidth, avail, marqueeEnabled);
        float baseY = (top + bottom) / 2f - baselineOffset;
        c.save();
        //裁剪到留白区，滚动文字不越界压到卡片
        c.clipRect(0, top, viewWidth, bottom);
        c.drawText(toDraw, startX, baseY, textPaint);
        c.restore();
    }

    /** 把点击监听挂到列表：命中 tips 则弹窗并显示全文，同时消费事件避免误触卡片。 */
    public void attach(RecyclerView list) {
        touchListener = new RecyclerView.OnItemTouchListener() {
            @Override
            public boolean onInterceptTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent e) {
                int action = e.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    downX = e.getX();
                    downY = e.getY();
                    return false;
                }
                if (action == MotionEvent.ACTION_CANCEL) {
                    downX = downY = Float.MIN_VALUE;
                    return false;
                }
                if (action != MotionEvent.ACTION_UP) return false;
                float sx = downX, sy = downY;
                downX = downY = Float.MIN_VALUE;
                if (sx == Float.MIN_VALUE) return false;
                //上游复核：轻触才弹窗；从提示区起手拖动列表不应被误判为点击。
                float slop = android.view.ViewConfiguration.get(rv.getContext()).getScaledTouchSlop();
                if (!isTap(e.getX() - sx, e.getY() - sy, slop)) return false;
                int hit = hitTest(e.getX(), e.getY(), topRect, bottomRect);
                if (hit == NONE || host == null || host.isFinishing()) return false;
                String msg = hit == TOP ? topTip : bottomTip;
                try {
                    new com.RobinNotBad.BiliClient.util.AdaptiveDialog.Builder(host)
                            .setTitle(hit == TOP ? "顶部提示" : "底部提示")
                            .setMessage(msg)
                            .setPositiveButton("知道了", null)
                            .show();
                } catch (Throwable ignored) {
                    return false;
                }
                return true;
            }

            @Override
            public void onTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent e) { }

            @Override
            public void onRequestDisallowInterceptTouchEvent(boolean disallowIntercept) { }
        };
        list.addOnItemTouchListener(touchListener);
        if (!marqueeEnabled) return;
        //attach 时列表宽度可能为 0，无法可靠判断是否有超长文案；注册 attach/detach 监听，
        //实际是否启动动画由首次 onDraw 按真实宽度决定（见 ensureMarquee）。
        final java.lang.ref.WeakReference<RecyclerView> ref = new java.lang.ref.WeakReference<>(list);
        attachStateListener = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { ensureMarquee(); }
            @Override public void onViewDetachedFromWindow(View v) { stopAnim(); }
        };
        list.addOnAttachStateChangeListener(attachStateListener);
        marqueeRef = ref;
        //不等首次 onDraw 才启动：部分页面装饰加得晚/首帧未触发绘制，
        //过去要划一下页面才开跑，静止时文案卡住。布局完成后主动启动一次。
        list.post(this::ensureMarquee);
    }

    /**
     * 撤下装饰：停掉无限跑马灯、成对移除 attach 注册的监听器、清空引用。
     * 关闭「列表上下内缩」时由 ScreenCenterScroll.detachTips 调用；不清理会让动画空转耗电，
     * 且再次开启时监听器叠加，点一次 tips 弹多个窗。
     */
    public void detach(RecyclerView list) {
        stopAnim();
        visibleTextWidth = 0f;
        downX = downY = Float.MIN_VALUE;
        if (touchListener != null) {
            try { list.removeOnItemTouchListener(touchListener); } catch (Throwable ignored) { }
            touchListener = null;
        }
        if (attachStateListener != null) {
            try { list.removeOnAttachStateChangeListener(attachStateListener); } catch (Throwable ignored) { }
            attachStateListener = null;
        }
        marqueeRef = null;
    }

    /** 是否需要在留白区跑马灯（纯逻辑，供单测）：视图有效且文案比可用宽度长。 */
    static boolean needsMarquee(float widestTextWidth, int viewWidth, int paddingPx) {
        return viewWidth > 0 && widestTextWidth > viewWidth - paddingPx;
    }

    /** 跑马灯恒定线速度(dp/秒)：所有文案无论长短都按此速度滚动，避免长文案越跑越慢。 */
    static final float MARQUEE_DP_PER_SEC = 60f;
    /** 动画时长下限(ms)：极短文案也保证一个完整可见的滚动周期，不瞬移。 */
    static final long MARQUEE_MIN_DURATION_MS = 3000L;

    /**
     * 跑马灯单圈时长（纯逻辑，供单测钉死"统一速度"）。
     *
     * <p>一个相位周期的实际位移是 {@code textWidth + viewWidth}（marqueeX 的 span），
     * 旧实现按 {@code textWidth × 45ms} 计时：文案越长，单位时间走的距离越小，观感越慢。
     * 现在改为按固定线速度换算时长 —— duration = 位移dp / 速度(dp/s) × 1000，
     * 这样任何长度的文案每帧位移都相同，速度真正统一。
     *
     * @param textWidth 文案像素宽（paint.measureText 结果）
     * @param viewWidth 视图像素宽
     * @param density   像素密度，用于把 px 折算成 dp
     */
    static long marqueeDurationMs(float textWidth, float viewWidth, float density) {
        float d = density > 0f ? density : 1f;
        float spanDp = (Math.max(0f, textWidth) + Math.max(0f, viewWidth)) / d;
        long duration = (long) (spanDp / MARQUEE_DP_PER_SEC * 1000L);
        return Math.max(MARQUEE_MIN_DURATION_MS, duration);
    }

    /** 宿主是否至少 STARTED：切到后台后不再刷新列表。 */
    private boolean hostForeground() {
        if (!(host instanceof LifecycleOwner)) return false;
        return ((LifecycleOwner) host).getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED);
    }

    /** 确认有超长文案且提示可见、页面在前台时才启动动画（短文案/离屏/后台不空转）。 */
    private void ensureMarquee() {
        if (!marqueeEnabled || marqueeRef == null) return;
        RecyclerView rv = marqueeRef.get();
        if (rv == null || !marqueeAllowed(visibleTextWidth > 0f, hostForeground())
                || !needsMarquee(visibleTextWidth, rv.getWidth(), dp(16))) {
            stopAnim();
            return;
        }
        long duration = marqueeDurationMs(visibleTextWidth, rv.getWidth() - dp(16), density);
        if (marqueeAnimator != null && animatorDurationMs == duration) return;
        stopAnim();
        animatorDurationMs = duration;
        marqueeAnimator = ValueAnimator.ofFloat(0f, 1f);
        marqueeAnimator.setDuration(duration);
        final java.lang.ref.WeakReference<RecyclerView> ref = marqueeRef;
        marqueeAnimator.setInterpolator(new LinearInterpolator());
        marqueeAnimator.setRepeatCount(ValueAnimator.INFINITE);
        marqueeAnimator.addUpdateListener(a -> {
            RecyclerView view = ref.get();
            if (view == null || !marqueeAllowed(visibleTextWidth > 0f, hostForeground())) {
                stopAnim();
                return;
            }
            marqueePhase = (float) a.getAnimatedValue();
            //直接 invalidate 整张列表：invalidateItemDecorations 在部分页面/
            //某些机型上不会触发重绘，表现成「不滚页面跑马灯就停住」。
            view.invalidate();
        });
        marqueeAnimator.start();
    }

    private void stopAnim() {
        if (marqueeAnimator != null) {
            marqueeAnimator.cancel();
            marqueeAnimator = null;
        }
    }
}
