package com.RobinNotBad.BiliClient.ui.widget;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;

import androidx.core.content.ContextCompat;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;

/**
 * 原创的小小团子家族：六个可独立触摸/获焦的 Canvas 子 View，不使用图片、音频或网络。
 * 固定数量的画笔、路径和子控件；仅入场、点击、长按时驱动同一个有限动画，静止时没有帧回调。
 */
public final class ClannadFamilyView extends ViewGroup {

    private static final int ENTRANCE_MS = 660;
    private static final int DANGO_MS = 320;
    private static final int STAGGER_MS = 68;
    private static final int TAP_MS = 420;
    private static final int WISH_MS = 1000;
    private static final int ENTRANCE = 1, TAP = 2, WISH = 3;
    private static final int[] PALETTE = {
            R.color.codename_002_sakura, R.color.codename_002_leaf, R.color.codename_002_yellow,
            R.color.codename_002_sky, R.color.codename_002_cream, R.color.codename_002_lavender
    };

    private final Dango[] dango = new Dango[PALETTE.length];
    private final boolean night;
    private final int accent;
    private final Paint dust = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path petal = new Path();
    private final LinearInterpolator linear = new LinearInterpolator();

    private boolean pageActive, entrancePlayed, transientMarked;
    private int effect, chosen;
    private float progress;
    private ValueAnimator motion;

    public ClannadFamilyView(Context context, boolean night) {
        super(context);
        this.night = night;
        accent = ContextCompat.getColor(context, night ? R.color.codename_002_night_orb : R.color.codename_002_sakura);
        setId(R.id.codename_dango_family);
        setWillNotDraw(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setClipChildren(true);

        // 单一原创建模花瓣；每帧只转换已有路径的位置、比例、角度。
        petal.moveTo(0f, -1f);
        petal.cubicTo(-0.82f, -0.83f, -0.55f, 0.5f, 0f, 1f);
        petal.cubicTo(0.76f, 0.52f, 0.9f, -0.65f, 0f, -1f);
        petal.close();

        int ink = ContextCompat.getColor(context, R.color.codename_002_ink);
        int blush = ContextCompat.getColor(context, R.color.codename_002_blush);
        for (int i = 0; i < dango.length; i++) {
            final int index = i;
            Dango child = new Dango(context, ContextCompat.getColor(context, PALETTE[i]), ink, blush);
            child.setContentDescription(context.getString(R.string.codename_002_dango_accessibility, i + 1));
            child.setFocusable(true);
            child.setSoundEffectsEnabled(false);
            child.setHapticFeedbackEnabled(false);
            child.setOnClickListener(v -> begin(TAP, index, TAP_MS));
            child.setOnLongClickListener(v -> {
                begin(WISH, index, WISH_MS);
                return true;
            });
            dango[i] = child;
            addView(child, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = resolveSize(DesignTokens.dp(getContext(), 256), widthSpec);
        // 1/2/3 行；更紧凑的高宽比让小圆屏可以将六只完整滚进视口。
        int height = resolveSize(Math.round(width * .75f), heightSpec);
        setMeasuredDimension(width, height);
        int cw = MeasureSpec.makeMeasureSpec(Math.max(0, width / 3), MeasureSpec.EXACTLY);
        int ch = MeasureSpec.makeMeasureSpec(Math.max(0, height / 3), MeasureSpec.EXACTLY);
        for (Dango child : dango) child.measure(cw, ch);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int width = right - left, height = bottom - top;
        int cw = width / 3, ch = height / 3;
        int index = 0;
        for (int row = 0; row < 3; row++) {
            int count = row + 1;
            int x = (width - count * cw) / 2;
            int y = (height - 3 * ch) / 2 + row * ch;
            for (int col = 0; col < count; col++) {
                Dango child = dango[index++];
                int l = x + col * cw;
                child.layout(l, y, l + cw, y + ch);
            }
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight(), size = Math.min(w, h);
        if (size <= 0) return;
        // 少量静态点缀。夜间小光玉是纯色半透明圆，不使用模糊、额外图层或持续发光。
        mark(canvas, w * .15f, h * .20f, size * .022f, -25f, 135);
        mark(canvas, w * .83f, h * .10f, size * .027f, 38f, 150);
        mark(canvas, w * .91f, h * .46f, size * .016f, -18f, 110);
        if (effect != WISH || motion == null) return;

        Dango source = dango[chosen];
        float cx = (source.getLeft() + source.getRight()) * .5f;
        float cy = (source.getTop() + source.getBottom()) * .5f;
        for (int i = 0; i < 8; i++) {
            float angle = (float) (i * Math.PI / 4.0);
            float radius = size * (.07f + progress * .28f);
            float x = cx + (float) Math.cos(angle) * radius;
            float y = cy + (float) Math.sin(angle) * radius - progress * size * .08f;
            int alpha = Math.round(190 * (1f - progress));
            mark(canvas, x, y, size * (.017f + (i % 2) * .009f),
                    i * 43f + progress * 70f, alpha);
        }
    }

    private void mark(Canvas canvas, float x, float y, float radius, float angle, int alpha) {
        dust.setColor(accent);
        if (night) {
            dust.setAlpha(alpha / 4);
            canvas.drawCircle(x, y, radius * 1.7f, dust);
            dust.setAlpha(alpha);
            canvas.drawCircle(x, y, radius * .8f, dust);
        } else {
            dust.setAlpha(alpha);
            canvas.save();
            canvas.translate(x, y);
            canvas.rotate(angle);
            canvas.scale(radius, radius);
            canvas.drawPath(petal, dust);
            canvas.restore();
        }
    }

    /** Activity 暂停/退出时立即恢复静态终态，不将动画留给后台。 */
    public void setPageActive(boolean active) {
        pageActive = active;
        if (active) maybeEntrance();
        else stopMotion();
    }

    private boolean canPlayDangoMotion() {
        return pageActive && isAttachedToWindow() && isShown()
                && getWindowVisibility() == VISIBLE && hasWindowFocus();
    }

    private void maybeEntrance() {
        if (!entrancePlayed && canPlayDangoMotion()) {
            entrancePlayed = true;
            begin(ENTRANCE, 0, ENTRANCE_MS);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        maybeEntrance();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) maybeEntrance();
        else stopMotion();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) maybeEntrance();
        else stopMotion();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        // View 的父类构造过程中可能触发，不访问尚未构造的子视图。
        if (dango == null || dango[0] == null) return;
        if (visibility == VISIBLE && isShown()) maybeEntrance();
        else stopMotion();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopMotion();
        super.onDetachedFromWindow();
    }

    private void begin(int kind, int index, int nominalDuration) {
        stopMotion();
        int duration = DesignTokens.duration(nominalDuration);
        if (!canPlayDangoMotion() || duration <= 0) return;

        chosen = index;
        effect = kind;
        progress = 0f;
        ValueAnimator next = ValueAnimator.ofFloat(0f, 1f);
        motion = next;
        markTransient(true);
        next.setDuration(Math.min(duration, 1800));
        next.setInterpolator(linear);
        next.addUpdateListener(a -> {
            if (motion != a) return;
            // 仅驱动当前有限动画；失焦、暂停和脱离窗口均会取消它。
            progress = a.getAnimatedFraction();
            applyPose();
            if (effect == WISH) invalidate();
        });
        next.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator value) {
                if (motion == value) {
                    motion = null;
                    resetPose();
                }
            }
        });
        next.start();
    }

    private void applyPose() {
        if (effect == ENTRANCE) {
            for (int i = 0; i < dango.length; i++) {
                float p = Math.max(0f, Math.min(1f, (progress * ENTRANCE_MS - i * STAGGER_MS) / DANGO_MS));
                float wave = (float) Math.sin(p * Math.PI);
                dango[i].pose(1f - .08f * (1f - p) + .035f * wave,
                        1f - .1f * (1f - p) + .05f * wave, .05f * (1f - p) - .06f * wave);
            }
        } else if (effect == TAP) {
            float wave = (float) Math.sin(progress * Math.PI);
            float squash = wave * (float) Math.cos(progress * Math.PI * 2);
            dango[chosen].pose(1f + .10f * squash, 1f - .12f * squash, -.07f * wave);
        }
    }

    private void stopMotion() {
        ValueAnimator previous = motion;
        motion = null;
        if (previous != null) previous.cancel();
        resetPose();
    }

    private void resetPose() {
        effect = 0;
        progress = 1f;
        if (dango != null) for (Dango child : dango) {
            if (child != null) child.pose(1f, 1f, 0f);
        }
        markTransient(false);
        invalidate();
    }

    private void markTransient(boolean value) {
        if (transientMarked != value) {
            transientMarked = value;
            setHasTransientState(value);
        }
    }

    /** 画布上的每只团子都是独立的原生可操作 View；系统自然处理滚动抢占、键盘和无障碍长按。 */
    private static final class Dango extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private final int body, ink, blush;
        private float sx = 1f, sy = 1f, offset;

        Dango(Context context, int body, int ink, int blush) {
            super(context);
            this.body = body;
            this.ink = ink;
            this.blush = blush;
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        void pose(float x, float y, float dy) {
            if (sx != x || sy != y || offset != dy) {
                sx = x; sy = y; offset = dy;
                invalidate();
            }
        }

        @Override
        protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }

        private void ellipse(Canvas canvas, float l, float t, float r, float b) {
            oval.set(l, t, r, b);
            canvas.drawOval(oval, paint);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            float r = Math.min(w * .44f, h * .43f);
            if (r <= 0f) return;
            float cx = w * .5f, cy = h * .49f + offset * h;
            canvas.save();
            canvas.scale(sx, sy, cx, cy);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(ink);
            paint.setAlpha(21);
            ellipse(canvas, cx-r*.83f, cy+r*.78f, cx+r*.83f, cy+r*1.06f);
            paint.setColor(body);
            ellipse(canvas, cx-r*1.06f, cy-r, cx+r*1.06f, cy+r*.97f);
            // 两条竖线眼睛，脸颊只有一点柔和腮红。
            paint.setColor(ink);
            paint.setStrokeWidth(Math.max(1f, r * .06f));
            canvas.drawLine(cx-r*.23f, cy-r*.15f, cx-r*.23f, cy+r*.06f, paint);
            canvas.drawLine(cx+r*.23f, cy-r*.15f, cx+r*.23f, cy+r*.06f, paint);
            paint.setColor(blush);
            paint.setAlpha(165);
            ellipse(canvas, cx-r*.54f, cy+r*.14f, cx-r*.31f, cy+r*.27f);
            ellipse(canvas, cx+r*.31f, cy+r*.14f, cx+r*.54f, cy+r*.27f);

            if (isFocused() || isPressed()) {
                paint.setColor(ink);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1f, r * .048f));
                ellipse(canvas, cx-r*1.06f, cy-r, cx+r*1.06f, cy+r*.97f);
            }
            canvas.restore();
        }
    }
}
