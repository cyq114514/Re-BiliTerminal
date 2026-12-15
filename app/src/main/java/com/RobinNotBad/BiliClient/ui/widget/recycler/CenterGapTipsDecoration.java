package com.RobinNotBad.BiliClient.ui.widget.recycler;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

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

    public CenterGapTipsDecoration(Activity host, String topTip, String bottomTip, float density) {
        this.host = host;
        this.topTip = topTip == null ? "" : topTip;
        this.bottomTip = bottomTip == null ? "" : bottomTip;
        //测35：回声洞文案有多段/署名，留白区只画首行摘要；弹窗仍显示全文。
        this.topLine = com.RobinNotBad.BiliClient.util.EchoTipsPicker.tipLine(this.topTip);
        this.bottomLine = com.RobinNotBad.BiliClient.util.EchoTipsPicker.tipLine(this.bottomTip);
        this.density = density > 0f ? density : 1f;
        textPaint.setColor(Color.argb(150, 235, 224, 226));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(14f * this.density);
    }

    private int dp(float value) {
        return Math.round(value * density);
    }

    /**
     * 页面是否显示 tips。搜索页 / 设置页 / 私信页不显示（用户点名「搜索等页面」）。
     * 用例名取 Activity 的 simpleName，避免依赖具体包路径。
     */
    public static boolean showTipsOn(String activitySimpleName) {
        if (activitySimpleName == null) return true;
        if (activitySimpleName.contains("Search")) return false;
        if (activitySimpleName.startsWith("Setting")) return false;
        //测33：私信页从「不显示」改为显示 tips（仅搜索/设置页不显示）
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

    /** 点击是否命中顶部/底部 tips 矩形。空矩形（宽<=0）视为不可命中。 */
    public static int hitTest(float x, float y, Rect top, Rect bottom) {
        if (top != null && top.width() > 0 && top.contains((int) x, (int) y)) return TOP;
        if (bottom != null && bottom.width() > 0 && bottom.contains((int) x, (int) y)) return BOTTOM;
        return NONE;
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
            return;
        }
        int padTop = parent.getPaddingTop();
        int padBottom = parent.getPaddingBottom();
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baselineOffset = (fm.ascent + fm.descent) / 2f;
        int cx = parent.getWidth() / 2;

        //顶部：仅当第一个子项确实是数据首项（滚动到顶时才画），画在其上方的留白区中央。
        View first = parent.getChildAt(0);
        if (padTop > 0 && parent.getChildAdapterPosition(first) == 0) {
            int top = first.getTop() - padTop;
            int bottom = first.getTop();
            if (bottom > top) {
                String line = fitToWidth(topLine, textPaint.measureText(topLine), parent.getWidth() - dp(16));
                c.drawText(line, cx, (top + bottom) / 2f - baselineOffset, textPaint);
                topRect.set(0, top, parent.getWidth(), bottom);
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
                String line = fitToWidth(bottomLine, textPaint.measureText(bottomLine), parent.getWidth() - dp(16));
                c.drawText(line, cx, (top + bottom) / 2f - baselineOffset, textPaint);
                bottomRect.set(0, top, parent.getWidth(), bottom);
            } else {
                bottomRect.setEmpty();
            }
        } else {
            bottomRect.setEmpty();
        }
    }

    /** 把点击监听挂到列表：命中 tips 则弹窗并显示全文，同时消费事件避免误触卡片。 */
    public void attach(RecyclerView list) {
        list.addOnItemTouchListener(new RecyclerView.OnItemTouchListener() {
            @Override
            public boolean onInterceptTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent e) {
                if (e.getActionMasked() != MotionEvent.ACTION_UP) return false;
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
        });
    }
}
