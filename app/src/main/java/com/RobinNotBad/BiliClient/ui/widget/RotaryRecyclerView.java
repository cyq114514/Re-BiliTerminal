package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.EditText;

import androidx.core.view.ViewConfigurationCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

public class RotaryRecyclerView extends RecyclerView {
    private float scrollMultiple = 0f;
    private boolean rotaryEnabled = false;
    //XML 的 android:maxHeight（适配审计 20261107 P1-2）：RecyclerView 不解析该属性，
    //选P浮层写 240dp 限高结果运行时完全失效、浮层高度不可控。构造时从 attrs 手动读出并在 onMeasure 收口
    private int maxHeight = Integer.MAX_VALUE;

    //滚动位置指示器：长列表滑动时右侧出现 2dp 短条，1 秒后淡出（Wear M3 建议的 scroll indicator）
    private final Paint indicatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF indicatorRect = new RectF();
    private long indicatorTouchedAt = 0L;
    private int indicatorWidthPx;
    private int indicatorMinHeightPx;
    private int indicatorMarginPx;

    public RotaryRecyclerView(Context context) {
        super(context);
        initIndicator();
    }

    public RotaryRecyclerView(Context context, AttributeSet attrs) {
        super(context, attrs);
        initMaxHeight(attrs);
        initIndicator();
    }

    public RotaryRecyclerView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initMaxHeight(attrs);
        initIndicator();
    }

    private void initIndicator() {
        float density = getResources().getDisplayMetrics().density;
        indicatorWidthPx = Math.max(1, Math.round(2f * density));
        indicatorMinHeightPx = Math.round(24f * density);
        indicatorMarginPx = Math.round(3f * density);
        indicatorPaint.setColor(0x66EBE0E2);
        indicatorPaint.setStyle(Paint.Style.FILL);
    }

    private void initMaxHeight(AttributeSet attrs) {
        if (attrs == null) return;
        //缺省给 -1：该属性缺省时 getDimensionPixelSize 会拿到 0，直接采用会把列表压成 0 高
        TypedArray a = getContext().obtainStyledAttributes(attrs, new int[]{android.R.attr.maxHeight});
        int xmlMax = a.getDimensionPixelSize(0, -1);
        a.recycle();
        if (xmlMax > 0) maxHeight = xmlMax;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        if (maxHeight != Integer.MAX_VALUE) {
            int hMode = MeasureSpec.getMode(heightSpec);
            int hSize = MeasureSpec.getSize(heightSpec);
            if (hMode == MeasureSpec.UNSPECIFIED) {
                //ScrollView 等容器给的 UNSPECIFIED（size 常为 0），仍要按上限收口
                heightSpec = MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST);
            } else if (hSize > maxHeight) {
                heightSpec = MeasureSpec.makeMeasureSpec(maxHeight,
                        hMode == MeasureSpec.EXACTLY ? MeasureSpec.EXACTLY : MeasureSpec.AT_MOST);
            }
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override
    public void onScrolled(int dx, int dy) {
        super.onScrolled(dx, dy);
        indicatorTouchedAt = SystemClock.uptimeMillis();
        invalidate();
    }

    @Override
    public void onScrollStateChanged(int state) {
        super.onScrollStateChanged(state);
        if (state == SCROLL_STATE_DRAGGING || state == SCROLL_STATE_SETTLING) {
            indicatorTouchedAt = SystemClock.uptimeMillis();
            invalidate();
        }
    }

    @Override
    public void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int range = computeVerticalScrollRange();
        int extent = computeVerticalScrollExtent();
        if (range <= extent || extent <= 0) return;

        long idle = SystemClock.uptimeMillis() - indicatorTouchedAt;
        int alpha;
        if (idle < 900) {
            alpha = 0x66;
        } else if (idle < 1400) {
            alpha = Math.round(0x66 * (1f - (idle - 900) / 500f));
        } else {
            return;
        }
        if (alpha <= 0) return;

        int height = getHeight() - getPaddingTop() - getPaddingBottom();
        if (height <= 0) return;
        float thumbHeight = Math.max(indicatorMinHeightPx,
                height * (float) extent / Math.max(1, range));
        int offset = computeVerticalScrollOffset();
        float travel = height - thumbHeight;
        float top = getPaddingTop() + travel * offset / Math.max(1, range - extent);
        float right = getWidth() - getPaddingRight() - indicatorMarginPx;
        float left = right - indicatorWidthPx;
        indicatorRect.set(left, top, right, top + thumbHeight);
        indicatorPaint.setAlpha(alpha);
        float radius = indicatorWidthPx / 2f;
        canvas.drawRoundRect(indicatorRect, radius, radius, indicatorPaint);
        //淡出期间继续小步重绘；停住后最后几帧自然收敛到 0
        if (idle < 1400) postInvalidateDelayed(50);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        initRotaryScroll();
    }

    private void initRotaryScroll() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            rotaryEnabled = SharedPreferencesUtil.getBoolean("ui_rotatory_enable", false);
            scrollMultiple = SharedPreferencesUtil.getFloat("ui_rotatory_recycler", 0);
            if (scrollMultiple <= 0) scrollMultiple = com.RobinNotBad.BiliClient.util.RotaryScrollHelper.DEFAULT_MULTIPLIER;

            if (rotaryEnabled) {
                setOnGenericMotionListener((v, ev) -> {
                    if (ev.getAction() == MotionEvent.ACTION_SCROLL &&
                        ev.getSource() == InputDevice.SOURCE_ROTARY_ENCODER) {
                        float delta = -ev.getAxisValue(MotionEvent.AXIS_SCROLL) *
                            ViewConfigurationCompat.getScaledVerticalScrollFactor(
                                ViewConfiguration.get(getContext()), getContext()) * 2;
                        scrollBy(0, Math.round(delta * scrollMultiple));
                        ensureRotaryFocus();
                        return true;
                    }
                    return false;
                });
            }
        }
    }

    /**
     * 表冠事件路由到持有焦点的视图，所以滚动时焦点要落在本容器上。但正在输入（EditText 持焦）
     * 时不能抢——会把输入法顶掉、丢字（适配审计 P2-9）。其余情况维持原 requestFocus 行为：
     * 触屏模式下按钮通常不持焦点，这里实际是首次聚焦本容器，不构成对按钮的打扰。
     */
    private void ensureRotaryFocus() {
        View focused = getRootView().findFocus();
        if (focused == this || focused instanceof EditText) return;
        requestFocus();
    }
}

