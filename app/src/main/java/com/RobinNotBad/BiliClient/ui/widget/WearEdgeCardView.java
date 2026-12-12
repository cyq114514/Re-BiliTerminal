package com.RobinNotBad.BiliClient.ui.widget;

import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.os.Build;
import android.util.AttributeSet;

import androidx.annotation.RequiresApi;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.google.android.material.card.MaterialCardView;

/** 可滚动卡片的边缘变换与原按压反馈组合；未启用时保持原卡片样式。 */
public class WearEdgeCardView extends MaterialCardView {
    private Object originalAnimator;
    private boolean edgeActive;
    private float baseAlpha;
    private float edgeAlpha = 1f;
    private float edgeScale = 1f;
    private float pressedScale = 1f;
    private float pressTarget = 1f;
    private ValueAnimator pressAnimator;

    public WearEdgeCardView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void setEdgeTransform(float scale, float alpha) {
        if (Build.VERSION.SDK_INT < 26) return;
        if (!edgeActive) {
            baseAlpha = getAlpha();
            originalAnimator = Platform.takeAnimator(this);
            edgeActive = true;
            pressTarget = pressedScale = isPressed() ? 0.97f : 1f;
        }
        if (edgeScale != scale || getScaleX() != scale * pressedScale) {
            edgeScale = scale;
            applyComposedScale();
        }
        if (edgeAlpha != alpha) {
            edgeAlpha = alpha;
            super.setAlpha(baseAlpha * edgeAlpha);
        }
    }

    void clearEdgeTransform() {
        if (!edgeActive) return;
        edgeActive = false;
        if (pressAnimator != null) {
            pressAnimator.cancel();
            pressAnimator = null;
        }
        edgeScale = edgeAlpha = pressedScale = pressTarget = 1f;
        applyComposedScale();
        super.setAlpha(baseAlpha);
        if (Build.VERSION.SDK_INT >= 26) Platform.restoreAnimator(this, originalAnimator);
        originalAnimator = null;
    }

    @Override
    public void setAlpha(float alpha) {
        if (edgeActive) {
            baseAlpha = alpha;
            super.setAlpha(alpha * edgeAlpha);
        } else {
            super.setAlpha(alpha);
        }
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        if (!edgeActive) return;
        float target = isPressed() && isEnabled() ? 0.97f : 1f;
        if (pressTarget == target) return;
        pressTarget = target;
        if (pressAnimator != null) pressAnimator.cancel();
        int duration = DesignTokens.duration(DesignTokens.DURATION_STATE_MS);
        if (duration == 0) {
            pressedScale = target;
            applyComposedScale();
            return;
        }
        pressAnimator = ValueAnimator.ofFloat(pressedScale, target);
        pressAnimator.setDuration(duration);
        pressAnimator.setInterpolator(DesignTokens.standard());
        pressAnimator.addUpdateListener(anim -> {
            pressedScale = (float) anim.getAnimatedValue();
            applyComposedScale();
        });
        pressAnimator.start();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (getParent() instanceof RecyclerView) WearEdgeCards.install((RecyclerView) getParent());
    }

    @Override
    protected void onDetachedFromWindow() {
        clearEdgeTransform();
        super.onDetachedFromWindow();
    }

    private void applyComposedScale() {
        float scale = edgeScale * pressedScale;
        super.setScaleX(scale);
        super.setScaleY(scale);
    }

    @RequiresApi(26)
    private static final class Platform {
        static Object takeAnimator(WearEdgeCardView view) {
            StateListAnimator before = view.getStateListAnimator();
            view.setStateListAnimator(null);
            return before;
        }

        static void restoreAnimator(WearEdgeCardView view, Object animator) {
            view.setStateListAnimator((StateListAnimator) animator);
        }
    }
}
