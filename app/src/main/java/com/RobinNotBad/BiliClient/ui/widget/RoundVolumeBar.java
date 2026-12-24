package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.RoundPlayerUi;

/**
 * 圆屏音量浮层进度条：圆角轨道 + 主题强调色填充 + 终点圆形滑块。
 *
 * <p>原来用 {@code ProgressBar} + {@code android:thumb}，但 ProgressBar 不绘制 thumb，
 * 实机看进度条只有一截白条、没有滑块；这里自绘一条，滑块圆心严格按百分比定位，
 * 0% / 100% 也不会被圆屏胶囊裁掉。
 */
public class RoundVolumeBar extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF track = new RectF();
    private int percent = 0;

    public RoundVolumeBar(Context context) {
        super(context);
    }

    public RoundVolumeBar(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public RoundVolumeBar(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setPercent(int percent) {
        int value = Math.max(0, Math.min(100, percent));
        if (value == this.percent) return;
        this.percent = value;
        invalidate();
    }

    public int getPercent() {
        return percent;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float density = getResources().getDisplayMetrics().density;
        float knobRadius = 4.5f * density;
        float trackHeight = 3.5f * density;
        float cy = h / 2f;
        float radius = trackHeight / 2f;
        float cx = RoundPlayerUi.volumeKnobX(w, percent, knobRadius);

        int accent = ThemeManager.getPrimary();
        track.set(0f, cy - radius, w, cy + radius);
        paint.setColor(0xFF5E5E63);
        canvas.drawRoundRect(track, radius, radius, paint);

        if (cx > radius) {
            track.set(0f, cy - radius, cx, cy + radius);
            paint.setColor(accent);
            canvas.drawRoundRect(track, radius, radius, paint);
        }

        paint.setColor(accent);
        canvas.drawCircle(cx, cy, knobRadius, paint);
    }
}
