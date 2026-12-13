package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.text.TextPaint;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;

/**
 * 私信 · 发送页的「同心圆弧弓形发送键」（-UI- 仓库图纸 gen_dm_keyboard()）。
 *
 * <p>严格按图纸 path 逐点还原（图纸设计域 440×440，大圆圆心 220,220 / R=175）：
 * <pre>
 *   M 127.9 343.7 L 312.1 343.7       弦：半宽 92.1，y=343.7（相对圆心 123.7）
 *   Q 326.1 343.7 310.2 355.8         右端二次曲线：控制点外扩到 106.1，弧端 90.2/135.8
 *   A 163 163 0 0 1 129.8 355.8       同心圆弧：半径 163（=R-12），沿底到左端
 *   Q 113.9 343.7 127.9 343.7 Z       左端二次曲线回到弦
 * </pre>
 * 即弦半宽 92.1、控制点半宽 106.1（View 横向基准）、弧半径 163、弓高 163-123.7=39.3。
 *
 * <p>两种状态（README §6 私信）：收起态显示「发私信 / 新消息」；展开态显示图纸的向右箭头，
 * 点击执行发送。底色跟随主题强调色。
 */
public class BowSendButton extends View {

    // —— 图纸设计域常量（相对大圆圆心，与 gen_dm_keyboard 的坐标逐点一致）——
    /** 二次曲线控制点半宽（=326.1-220），也是 View 横向最大范围基准 */
    public static final float CTRL_HALF = 106.1f;
    /** 直线弦半宽（=312.1-220=220-127.9） */
    public static final float CHORD_HALF = 92.1f;
    /** 弦相对圆心的 y（=343.7-220） */
    public static final float CHORD_Y = 123.7f;
    /** 弧端相对圆心的 x/y（=310.2-220, 355.8-220），模长≈163 */
    public static final float ARC_END_X = 90.2f;
    public static final float ARC_END_Y = 135.8f;
    /** 同心圆弧半径（=R-12） */
    public static final float R_ARC = 163f;
    /** 弓高（弧底 163 − 弦 123.7） */
    public static final float BOW_HEIGHT = R_ARC - CHORD_Y; // ≈39.3
    /** 设计域横向跨度（控制点 ±106.1） */
    public static final float SPAN = CTRL_HALF * 2f;        // 212.2
    /** 弓高 / 跨度，供测量与测试断言尺寸比例 */
    public static final float ASPECT = BOW_HEIGHT / SPAN;   // ≈0.1852
    /** 箭头 y（363.4）相对弦 y（343.7）的下移量 */
    public static final float ARROW_DY = 19.7f;

    private boolean expanded = false;
    private String label = "发私信";

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path bowl = new Path();

    public BowSendButton(Context context) {
        super(context);
        init();
    }

    public BowSendButton(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public BowSendButton(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        int primary = ThemeManager.getPrimary();
        int border = ThemeManager.getPrimaryBorder();
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(primary);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setColor(border);
        strokePaint.setStrokeWidth(2f * getResources().getDisplayMetrics().density);
        arrowPaint.setStyle(Paint.Style.STROKE);
        arrowPaint.setColor(ThemeManager.getOnPrimaryText());
        arrowPaint.setStrokeWidth(2.2f * getResources().getDisplayMetrics().density);
        arrowPaint.setStrokeCap(Paint.Cap.ROUND);
        arrowPaint.setStrokeJoin(Paint.Join.ROUND);
        textPaint.setColor(ThemeManager.getOnPrimaryText());
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setExpanded(boolean expanded) {
        if (this.expanded == expanded) return;
        this.expanded = expanded;
        invalidate();
    }

    public boolean isExpanded() {
        return expanded;
    }

    /** 收起态文案（发私信 / 新消息）。 */
    public void setLabel(String label) {
        if (label == null) label = "";
        if (this.label.equals(label)) return;
        this.label = label;
        invalidate();
    }

    public String getLabel() {
        return label;
    }

    /** 高度严格按图纸弓形比例 = 宽 × ASPECT + 描边余量。 */
    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int pad = Math.round(8f * getResources().getDisplayMetrics().density);
        int h = Math.round(w * ASPECT) + pad;
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuildBowl(w, h);
    }

    /** 依图纸 path 逐点重建弓形：弦 → 右端二次曲线 → 同心圆弧 → 左端二次曲线。 */
    private void rebuildBowl(int w, int h) {
        bowl.reset();
        if (w <= 0 || h <= 0) return;
        float sc = (w / 2f) / CTRL_HALF;   // 设计域 → 像素的等比缩放
        float cx = w / 2f;
        float strokePad = 3f * getResources().getDisplayMetrics().density;
        float yChord = strokePad;                 // 弦 y（顶部，留描边余量）
        float oy = yChord - CHORD_Y * sc;         // 同心圆圆心 y

        // 弦两端
        float lx = cx - CHORD_HALF * sc, rx = cx + CHORD_HALF * sc;
        // 二次曲线控制点（外扩到 ±106.1）
        float crx = cx + CTRL_HALF * sc, clx = cx - CTRL_HALF * sc;
        // 弧端（±90.2, 135.8）
        float aRx = cx + ARC_END_X * sc, aRy = oy + ARC_END_Y * sc;
        float aLx = cx - ARC_END_X * sc;

        bowl.moveTo(lx, yChord);
        bowl.lineTo(rx, yChord);
        bowl.quadTo(crx, yChord, aRx, aRy);
        // 同心圆弧：从右端角沿底部扫到左端角（角度递增）
        double aStart = Math.atan2(ARC_END_Y, ARC_END_X);   // ≈56.4°
        double aEnd = Math.atan2(ARC_END_Y, -ARC_END_X);    // ≈123.6°
        int steps = 36;
        for (int i = 1; i <= steps; i++) {
            double a = aStart + (aEnd - aStart) * i / (double) steps;
            bowl.lineTo(cx + (float) (R_ARC * Math.cos(a)) * sc,
                    oy + (float) (R_ARC * Math.sin(a)) * sc);
        }
        bowl.quadTo(clx, yChord, lx, yChord);
        bowl.close();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (w() <= 0) return;
        canvas.drawPath(bowl, fillPaint);
        canvas.drawPath(bowl, strokePaint);

        float sc = (w() / 2f) / CTRL_HALF;
        float cx = w() / 2f;
        float bowH = BOW_HEIGHT * sc;
        float strokePad = 3f * getResources().getDisplayMetrics().density;
        float yChord = strokePad;
        // 图纸箭头 y=363.4，相对弦 y=343.7 下移 19.7
        float ay = yChord + ARROW_DY * sc;

        if (expanded) {
            // 图纸展开态箭头：M 194 363.4 L 242 363.4，箭头尖 (242) 上下翼退 10、±6
            float x0 = cx - 26f * sc, x1 = cx + 22f * sc;
            float hx = 10f * sc, hy = 6f * sc;
            canvas.drawLine(x0, ay, x1, ay, arrowPaint);
            canvas.drawLine(x1 - hx, ay - hy, x1, ay, arrowPaint);
            canvas.drawLine(x1 - hx, ay + hy, x1, ay, arrowPaint);
        } else {
            textPaint.setTextSize(Math.max(13f * getResources().getDisplayMetrics().density, bowH * 0.46f));
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float baseline = ay - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(label, cx, baseline, textPaint);
        }
    }

    private int w() { return getWidth(); }
    private int h() { return getHeight(); }
}
