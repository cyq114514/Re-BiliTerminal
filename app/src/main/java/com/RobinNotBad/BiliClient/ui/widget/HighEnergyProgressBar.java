package com.RobinNotBad.BiliClient.ui.widget;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;

public class HighEnergyProgressBar extends androidx.appcompat.widget.AppCompatSeekBar
        implements ThemeManager.OnThemeChangedListener {
    private float[] highEnergyData;
    //归一化+pow 后的绘制曲线缓存（见 rebuildRenderData）
    private float[] renderData;
    private Paint linePaint;
    private Paint fillPaint;
    //无高能进度条/数据未加载时的兜底横线（底段 + 已播放段），保证始终"有线条"，
    //而不是只剩 14dp 的圆形 thumb 在走。线跟随主题色。
    private Paint plainTrackPaint;
    private Paint plainFillPaint;
    private Paint bufferedPaint;
    private float gap;
    private int stepSec = 10;
    private boolean showHighEnergy = true;

    //进度条每 250ms 重绘一次，Path 提升为字段用 rewind() 复用，避免每帧分配
    private final Path linePath = new Path();
    private final Path fillPath = new Path();

    public HighEnergyProgressBar(Context context) {
        super(context);
        init(null);
    }

    public HighEnergyProgressBar(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(attrs);
    }

    public HighEnergyProgressBar(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(attrs);
    }

    private void init(AttributeSet attrs) {
        linePaint = new Paint();
        linePaint.setAntiAlias(true);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(2f * getContext().getResources().getDisplayMetrics().density); // 2dp线宽
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);

        fillPaint = new Paint();
        fillPaint.setAntiAlias(true);
        fillPaint.setStyle(Paint.Style.FILL);

        float density = getContext().getResources().getDisplayMetrics().density;
        plainTrackPaint = new Paint();
        plainTrackPaint.setAntiAlias(true);
        plainTrackPaint.setColor(ContextCompat.getColor(getContext(), R.color.text_transparent));
        plainTrackPaint.setStyle(Paint.Style.STROKE);
        plainTrackPaint.setStrokeWidth(2f * density);
        plainTrackPaint.setStrokeCap(Paint.Cap.ROUND);
        plainFillPaint = new Paint();
        plainFillPaint.setAntiAlias(true);
        plainFillPaint.setStyle(Paint.Style.STROKE);
        plainFillPaint.setStrokeWidth(2f * density);
        plainFillPaint.setStrokeCap(Paint.Cap.ROUND);
        // Preserve explicit legacy selectors and custom handles.
        if (attrs == null || attrs.getAttributeResourceValue(
                "http://schemas.android.com/apk/res/android", "thumb", 0) == R.drawable.player_progress_thumb) {
            setThumb(new CircleDrawable(Math.round(14f * density),
                    ContextCompat.getColor(getContext(), R.color.textwhite)));
            setThumbOffset(Math.round(7f * density));
        }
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
        linePaint.setColor(ColorUtils.setAlphaComponent(primary, 0xA8));
        fillPaint.setColor(ColorUtils.setAlphaComponent(primary, 0x33));
        plainFillPaint.setColor(primary);
        if (bufferedPaint != null) {
            bufferedPaint.setColor(ColorUtils.setAlphaComponent(ThemeManager.getSecondary(), 0xad));
        }
        invalidate();
    }

    /**
     * 设置高能数据
     *
     * @param data    高能数据数组，每个值表示该时间段的弹幕密度
     * @param stepSec 采样间隔（秒）
     */
    public void setHighEnergyData(float[] data, int stepSec) {
        this.highEnergyData = data;
        this.stepSec = stepSec;
        rebuildRenderData();
        invalidate();
    }

    //归一化 + pow 曲线只在数据变化时算一次：此前每次 onDraw（随播放进度 ~250ms 一次）都逐点重算
    private void rebuildRenderData() {
        if (highEnergyData == null || highEnergyData.length == 0) {
            renderData = null;
            return;
        }
        float maxValue = 0;
        for (float value : highEnergyData) {
            if (value > maxValue) {
                maxValue = value;
            }
        }
        if (maxValue <= 0) {
            renderData = null;
            return;
        }
        float[] out = new float[highEnergyData.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = (float) Math.pow(highEnergyData[i] / maxValue, 0.7);
        }
        renderData = out;
    }

    /**
     * 设置是否显示高能进度条
     */
    public void setShowHighEnergy(boolean show) {
        this.showHighEnergy = show;
        invalidate();
    }

    /**
     * 清除高能数据
     */
    public void clearHighEnergyData() {
        this.highEnergyData = null;
        this.renderData = null;
        invalidate();
    }

    /** 新版播放器专用，保留 SeekBar 的原生坐标、触摸、无障碍及高能曲线。 */
    public void useSegmentedTrack() {
        float dp = getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable handle = new android.graphics.drawable.GradientDrawable();
        handle.setColor(ThemeManager.getOnSurface());
        handle.setCornerRadius(2f * dp);
        int width = Math.max(2, Math.round(4f * dp));
        handle.setSize(width, Math.round(14f * dp));
        setThumb(handle);
        setThumbOffset(width / 2);
        plainTrackPaint.setStrokeWidth(3f * dp);
        plainTrackPaint.setColor(ColorUtils.setAlphaComponent(ThemeManager.getOnSurface(), 64));
        plainFillPaint.setStrokeWidth(4f * dp);
        bufferedPaint = new Paint(plainTrackPaint);
        gap = width / 2f + 4f * dp;
        onThemeChanged();
    }

    private void drawSegments(Canvas canvas) {
        int width = getWidth() - getPaddingLeft() - getPaddingRight();
        if (width <= 0 || getMax() <= 0) return;
        float y = (getHeight() + getPaddingTop() - getPaddingBottom()) * 0.5f;
        float x = getThumb().getBounds().exactCenterX() - getThumbOffset();
        int save = canvas.save();
        canvas.translate(getPaddingLeft(), 0);
        // 以系统实际放置的抓手为准，避免布局方向改变时画到另一侧。
        if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) {
            canvas.translate(width, 0);
            canvas.scale(-1, 1);
            x = width - x;
        }
        if (x > gap) canvas.drawLine(0, y, x - gap, y, plainFillPaint);
        float start = x + gap;
        if (start < width) {
            canvas.drawLine(start, y, width, y, plainTrackPaint);
            float buffered = width * (getSecondaryProgress() / (float) getMax());
            if (buffered > start) canvas.drawLine(start, y, buffered, y, bufferedPaint);
        }
        canvas.restoreToCount(save);
    }

    @Override
    protected synchronized void onDraw(Canvas canvas) {
        //原来的顺序是"波形先画、super 后画"，AppCompatSeekBar 的 track/progress/thumb
        //会整片盖在上面——手表上 20dp 高的控件里那条 2dp 折线基本看不见。
        //填充垫在轨道下，折线压在轨道上，最后把原生滑块放到最上层。
        boolean hasWave = showHighEnergy && renderData != null && buildPaths();

        //没有高能数据（未加载/加载失败/已关闭）时，必须仍有一条进度横线，
        //不能只剩 14dp 的白色圆形 thumb 在那走。底段画在 super 之下（不盖 thumb），
        //已播放段画在 super 之上（盖住系统 progress 的淡色），thumb 始终最清晰。
        if (!hasWave && bufferedPaint == null) {
            drawPlainTrack(canvas, true);
        }

        if (hasWave) {
            canvas.drawPath(fillPath, fillPaint);
        }

        if (bufferedPaint == null) super.onDraw(canvas);
        else drawSegments(canvas);

        if (hasWave) {
            canvas.drawPath(linePath, linePaint);
        } else if (bufferedPaint == null) {
            drawPlainTrack(canvas, false);
        }
        android.graphics.drawable.Drawable thumb = getThumb();
        if (thumb != null) {
            int save = canvas.save();
            // 与 AbsSeekBar 的原生 thumb 坐标一致，兼容拖动和 RTL。
            canvas.translate(getPaddingLeft() - getThumbOffset(), getPaddingTop());
            thumb.draw(canvas);
            canvas.restoreToCount(save);
        }
    }

    /**
     * 无高能数据时补画的进度横线。
     *
     * @param background true=画整条半透明底段（在 super 之前，不盖 thumb）；
     *                   false=画主题色已播放段（在 super 之后，盖住系统淡色 progress）。
     */
    private void drawPlainTrack(Canvas canvas, boolean background) {
        int width = getWidth() - getPaddingLeft() - getPaddingRight();
        int height = getHeight() - getPaddingTop() - getPaddingBottom();
        int max = getMax();
        if (width <= 0 || height <= 0 || max <= 0) return;

        float startX = getPaddingLeft();
        //进度条视觉中线：与系统 seekbar 的 thumb 中心对齐
        float centerY = getPaddingTop() + height / 2f;

        if (background) {
            //整条半透明底段，画在 super 之前，不盖住 thumb
            canvas.drawLine(startX, centerY, startX + width, centerY, plainTrackPaint);
        } else {
            //主题色已播放段，画在 super 之后，盖住系统淡色 progress
            float ratio = Math.min(1f, Math.max(0f, getProgress() / (float) max));
            if (ratio > 0f) {
                canvas.drawLine(startX, centerY, startX + width * ratio, centerY, plainFillPaint);
            }
        }
    }

    /**
     * 按当前进度条宽度/时长把密度数组折成两条 Path（填充 + 折线）。
     *
     * @return 是否画得出来（数据无效、尺寸为 0、时长为 0 都返回 false）
     */
    private boolean buildPaths() {
        int width = getWidth() - getPaddingLeft() - getPaddingRight();
        int height = getHeight() - getPaddingTop() - getPaddingBottom();
        int max = getMax();

        if (max <= 0 || width <= 0 || height <= 0 || renderData == null) {
            return false;
        }

        float startX = getPaddingLeft();
        float baselineY = getPaddingTop() + height;
        float maxWaveHeight = height * 0.8f;

        linePath.rewind();
        fillPath.rewind();
        boolean pathStarted = false;

        for (int i = 0; i < highEnergyData.length; i++) {
            int time = i * stepSec * 1000;
            if (time > max)
                break;

            float x = startX + (float) time / max * width;
            float y = baselineY - maxWaveHeight * renderData[i];

            if (!pathStarted) {
                linePath.moveTo(x, y);
                fillPath.moveTo(x, baselineY);
                fillPath.lineTo(x, y);
                pathStarted = true;
            } else {
                linePath.lineTo(x, y);
                fillPath.lineTo(x, y);
            }
        }

        if (!pathStarted) return false;

        int lastIndex = Math.min(highEnergyData.length - 1, (int) (max / (stepSec * 1000f)));
        float lastX = startX + (float) Math.min(lastIndex * stepSec * 1000, max) / max * width;
        fillPath.lineTo(lastX, baselineY);
        fillPath.close();
        return true;
    }
}
