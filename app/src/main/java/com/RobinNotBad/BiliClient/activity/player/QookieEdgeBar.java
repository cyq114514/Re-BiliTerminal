package com.RobinNotBad.BiliClient.activity.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.core.content.ContextCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;

/**
 * qookie 样式：控制栏收起时沿【圆形屏幕下边缘】显示的极细弧形进度条。
 *
 * <p>本批改动：由原来的「屏幕底部直线」改为「沿圆屏边缘的圆弧」——
 * 以视图中心为圆心、短边一半为半径，只在下半圆取一段弧（默认 55°~125°），
 * 贴着圆屏边缘画。仍未有播放器的完整进度条干扰，只给一点点边。
 *
 * <p>叠加高能弹幕密度波形：按角度分桶，密度越高弧段越亮/越粗。不拦截触摸。
 */
public class QookieEdgeBar extends View implements ThemeManager.OnThemeChangedListener {

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int progress, max = 1;

    // 高能数据（与展开态进度条同源）：按 10s 分桶的弹幕密度
    private float[] renderData;
    private int stepSec = 10;

    // 弧参数（度，屏幕坐标：0°在右、90°在下）
    // 进度需从左往右走：起点在左下(125°)、负向(逆时针)扫到右下(55°)。
    // 之前用 55°+70° 顺时针，视觉上进度是从右往左（用户反馈方向反了）。
    private static final float ARC_START = 125f;   // 进度 0：左下
    private static final float ARC_SWEEP = -70f;   // 逆时针扫到右下 55°
    private final RectF oval = new RectF();

    public QookieEdgeBar(Context context) { super(context); init(); }
    public QookieEdgeBar(Context context, AttributeSet attrs) { super(context, attrs); init(); }
    public QookieEdgeBar(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr); init();
    }

    private void init() {
        bgPaint.setStyle(Paint.Style.STROKE);
        bgPaint.setColor(ContextCompat.getColor(getContext(), R.color.text_transparent));
        fgPaint.setStyle(Paint.Style.STROKE);
        wavePaint.setStyle(Paint.Style.STROKE);
        wavePaint.setStrokeCap(Paint.Cap.BUTT);
        onThemeChanged();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ThemeManager.addListener(this);
        onThemeChanged();
    }

    @Override
    protected void onDetachedFromWindow() {
        ThemeManager.removeListener(this);
        super.onDetachedFromWindow();
    }

    @Override
    public void onThemeChanged() {
        int primary = ThemeManager.getPrimary();
        fgPaint.setColor(primary);
        wavePaint.setColor(primary);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        // 圆屏几何：圆心在视图中心，半径=短边一半，再往内缩一点让弧贴在屏幕边缘
        float cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) / 2f;
        float inset = Math.max(2f, r * 0.02f); // 贴边但留一点点，避免被裁掉
        r -= inset;
        float stroke = Math.max(2f, r * 0.014f); // 极细："有一点点边就够"
        bgPaint.setStrokeWidth(stroke);
        fgPaint.setStrokeWidth(stroke);
        wavePaint.setStrokeWidth(stroke * 1.15f);
        oval.set(cx - r, cy - r, cx + r, cy + r);

        float ratio = max > 0 ? Math.min(1f, Math.max(0f, progress / (float) max)) : 0f;
        float sweep = ARC_SWEEP;

        // 1) 底弧：半透明白整段
        canvas.drawArc(oval, ARC_START, sweep, false, bgPaint);
        // 2) 已播放段弧：主题色
        if (ratio > 0) canvas.drawArc(oval, ARC_START, sweep * ratio, false, fgPaint);

        // 3) 高能波形：按桶把弧切成小段，密度越高越亮，叠在进度弧上
        if (renderData != null && renderData.length > 0 && max > 0) {
            float peak = 0f;
            for (float v : renderData) if (v > peak) peak = v;
            if (peak > 0f) {
                int n = renderData.length;
                float segDeg = sweep / n; // 负值：与进度同向（左下→右下）
                for (int i = 0; i < n; i++) {
                    long tMs = (long) i * stepSec * 1000L;
                    if (tMs > max) break;
                    float norm = (float) Math.pow(renderData[i] / peak, 0.7f);
                    float a0 = ARC_START + i * segDeg;
                    wavePaint.setAlpha((int) (0x50 + 0xA0 * norm));
                    //扫角同为负值，波形随进度从左往右画
                    canvas.drawArc(oval, a0, -Math.max(0.6f, Math.abs(segDeg) * 0.7f), false, wavePaint);
                }
                wavePaint.setAlpha(0xFF);
            }
        }
    }

    /** max/progress 单位 ms，与中心进度条同源。 */
    public void setProgressValue(int progressMs, int maxMs) {
        this.progress = progressMs;
        this.max = Math.max(maxMs, 1);
        invalidate();
    }

    /** 设置高能波形数据（桶数组已归一化前的原始密度），供收起态也显示高能条。 */
    public void setHighEnergyData(float[] data, int stepSec) {
        this.renderData = data;
        this.stepSec = Math.max(1, stepSec);
        invalidate();
    }

    public void clearHighEnergyData() {
        this.renderData = null;
        invalidate();
    }
}
