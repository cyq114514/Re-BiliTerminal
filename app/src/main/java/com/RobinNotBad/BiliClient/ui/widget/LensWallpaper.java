package com.RobinNotBad.BiliClient.ui.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import androidx.appcompat.widget.AppCompatImageView;

import com.RobinNotBad.BiliClient.R;
import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;

/**
 * 菜单和设置页的壁纸透镜。只在壁纸层重绘局部，复用 ImageView 的原图、适应模式和
 * 暗度，不截图、不复制位图，也不改动前景控件、触摸区域和无障碍节点。
 */
public final class LensWallpaper extends AppCompatImageView implements ViewTreeObserver.OnPreDrawListener {
    private final ArrayList<Panel> panels = new ArrayList<>();
    private final Rect visible = new Rect();
    private final Path mask = new Path();
    private final int[] origin = new int[2];
    private final int[] location = new int[2];
    private boolean enabled, changed;
    private int count;

    public LensWallpaper(Context context) {
        super(context);
    }

    public void setLensesEnabled(boolean value) {
        if (enabled == value) return;
        enabled = value;
        if (isAttachedToWindow()) {
            if (enabled) getViewTreeObserver().addOnPreDrawListener(this);
            else getViewTreeObserver().removeOnPreDrawListener(this);
        }
        count = 0;
        panels.clear();
        invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (enabled) getViewTreeObserver().addOnPreDrawListener(this);
    }

    @Override protected void onDetachedFromWindow() {
        if (enabled) getViewTreeObserver().removeOnPreDrawListener(this);
        super.onDetachedFromWindow();
    }

    @Override public boolean onPreDraw() {
        int previous = count;
        count = 0;
        changed = false;
        if (enabled && getDrawable() != null && getGlobalVisibleRect(visible)) {
            getLocationInWindow(origin);
            View content = getRootView().findViewById(android.R.id.content);
            if (content != null) collect(content, false);
        }
        if (changed || previous != count) invalidate();
        return true;
    }

    private void collect(View view, boolean pressed) {
        if (view.getVisibility() != VISIBLE || view.getAlpha() <= 0) return;
        pressed |= view.isPressed();
        if (view instanceof MaterialCardView || view.getId() == R.id.menu_icon) {
            if (!view.getGlobalVisibleRect(visible)) return;
            if (count == panels.size()) panels.add(new Panel());
            Panel panel = panels.get(count++);
            if (!pressed && view instanceof ViewGroup) pressed = childPressed((ViewGroup) view);
            view.getLocationInWindow(location);
            int left = location[0] - origin[0], top = location[1] - origin[1];
            int right = left + Math.round(view.getWidth() * view.getScaleX());
            int bottom = top + Math.round(view.getHeight() * view.getScaleY());
            float radius = view instanceof MaterialCardView
                    ? ((MaterialCardView) view).getRadius() : (right - left) / 2f;
            visible.offset(-origin[0], -origin[1]);
            if (!panel.clip.equals(visible) || panel.bounds.left != left || panel.bounds.top != top
                    || panel.bounds.right != right || panel.bounds.bottom != bottom
                    || panel.radius != radius || panel.pressed != pressed) {
                panel.bounds.set(left, top, right, bottom);
                panel.clip.set(visible);
                panel.radius = radius;
                panel.pressed = pressed;
                changed = true;
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), pressed);
        }
    }

    private static boolean childPressed(ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != VISIBLE) continue;
            if (child.isPressed() || (child instanceof ViewGroup && childPressed((ViewGroup) child))) return true;
        }
        return false;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        for (int i = 0; i < count; i++) {
            Panel panel = panels.get(i);
            RectF box = panel.bounds;
            int save = canvas.save();
            canvas.clipRect(panel.clip);
            mask.rewind();
            mask.addRoundRect(box, panel.radius, panel.radius, Path.Direction.CW);
            canvas.clipPath(mask);
            float zoom = panel.pressed ? 1.14f : 1.07f;
            canvas.scale(zoom, zoom, box.centerX(), box.centerY());
            super.onDraw(canvas);
            canvas.restoreToCount(save);
        }
    }

    private static final class Panel {
        final Rect clip = new Rect();
        final RectF bounds = new RectF();
        float radius;
        boolean pressed;
    }
}
