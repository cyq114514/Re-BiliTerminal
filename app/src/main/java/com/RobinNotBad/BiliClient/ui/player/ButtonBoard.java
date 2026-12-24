package com.RobinNotBad.BiliClient.ui.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.appcompat.content.res.AppCompatResources;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.player.QookieHudView;
import com.RobinNotBad.BiliClient.ui.theme.DesignTokens;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

/** Non-playing preview. The board consumes gestures, never a real playback button. */
public final class ButtonBoard extends View {
    public interface Listener {
        void select(int index);
        void drop(int index, int other, float x, float y);
    }

    private static final int[] DIAL_ICONS = {R.drawable.ic_arrow_back_centered, R.drawable.icon_plus_qookie,
            R.drawable.icon_more_square, R.drawable.icon_sound_add, R.drawable.player_icon_play,
            R.drawable.icon_sound_cut, R.drawable.icon_plus_qookie, R.drawable.icon_lock};
    private final PlayerLayout defaultGeometry = new PlayerLayout();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable[] icons = new Drawable[PlayerLayout.IDS.length];
    private final float[] cx = new float[icons.length], cy = new float[icons.length];
    private final Listener listener;
    private final float density;
    private final int slop;
    private PlayerLayout layout;
    private int[] order;
    private int shape;
    private int selected = -1, held = -1, target = -1;
    private boolean dragging;
    private float left, top, travelX, travelY, diameter, downX, downY, dragX, dragY;
    /** 与播放页 HUD 共用的按钮轨道半径（图纸单位，可调设置）。 */
    private float orbitUnits = QookieHudView.DORBIT;

    public ButtonBoard(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        density = getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        setContentDescription("布局预览，拖动按钮换位，轻点选择");
    }

    public void bind(PlayerLayout layout, int[] order, int selected, int shape) {
        this.shape = shape;
        this.layout = layout;
        this.order = order;
        this.selected = selected;
        orbitUnits = QookieHudView.clampOrbitUnits(SharedPreferencesUtil.getFloat(
                SharedPreferencesUtil.PLAYER_QOOKIE_ORBIT_RADIUS, QookieHudView.DORBIT));
        int[] resources = order == null ? PlayerLayout.ICONS : DIAL_ICONS;
        for (int i = 0; i < resources.length; i++) {
            icons[i] = AppCompatResources.getDrawable(getContext(), resources[i]).mutate();
        }
        invalidate();
    }

    private int count() { return order == null ? icons.length : order.length; }

    private void geometry() {
        float w = getWidth(), h = getHeight();
        if (order != null) {
            float side = Math.min(w, h);
            diameter = side * 48 / 350;
            boolean moreLeft = SharedPreferencesUtil.getInt(SharedPreferencesUtil.PLAYER_QOOKIE_MORE_SIDE, 0) == 1;
            boolean zeroOccupied = false;
            for (int i = 0; i < order.length; i++) {
                if (order[i] != 7 && QookieHudView.slotAngle(i) == 0f) zeroOccupied = true;
            }
            for (int i = 0; i < order.length; i++) {
                float logical = QookieHudView.slotAngle(i);
                double angle = Math.toRadians(order[i] == 7
                        ? QookieHudView.lockDisplayAngle(logical, moreLeft, zeroOccupied) : logical);
                float orbit = QookieHudView.orbitRadius(orbitUnits, side);
                cx[i] = w / 2 + (float) Math.cos(angle) * orbit;
                cy[i] = h / 2 + (float) Math.sin(angle) * orbit;
            }
        } else {
            // On watches use every available pixel. The small screen already constrains touch targets.
            boolean compact = Math.min(w, h) < 160 * density;
            float ww = compact ? w : Math.min(w, h * (shape == 0 ? .8f : shape == 1 ? 1.8f : 1));
            float hh = compact ? h : Math.min(h, w * (shape == 0 ? 1.65f : shape == 1 ? .65f : 1));
            float pad = Math.min(8 * density, Math.min(w, h) / 30);
            // A size-only edit keeps the native button slots. The preview likewise keeps its grid.
            PlayerLayout geometry = layout.needsCustomLayer() ? layout : defaultGeometry;
            diameter = geometry.diameter((int) (ww - 2 * pad), (int) (hh - 2 * pad), density);
            left = (w - ww + diameter) / 2 + pad;
            top = (h - hh + diameter) / 2 + pad;
            travelX = Math.max(1, w - 2 * left);
            travelY = Math.max(1, h - 2 * top);
            for (int i = 0; i < count(); i++) {
                cx[i] = left + layout.x[i] * travelX;
                cy[i] = top + layout.y[i] * travelY;
            }
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        geometry();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1, density));
        paint.setColor(ThemeManager.getOutlineVariant());
        if (order != null) {
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f,
                    QookieHudView.orbitRadius(orbitUnits, Math.min(getWidth(), getHeight())), paint);
        } else if (dragging) {
            for (int x = 0; x < 5; x++) canvas.drawLine(left + x * travelX / 4, top, left + x * travelX / 4, top + travelY, paint);
            for (int y = 0; y < 4; y++) canvas.drawLine(left, top + y * travelY / 3, left + travelX, top + y * travelY / 3, paint);
        }
        for (int i = 0; i < count(); i++) {
            if (!dragging || i != held) drawButton(canvas, i, cx[i], cy[i], i == selected || i == target);
        }
        if (dragging) drawButton(canvas, held, dragX, dragY, true);
    }

    private void drawButton(Canvas c, int index, float x, float y, boolean highlight) {
        int id = order == null ? index : order[index];
        boolean hidden = order == null && layout.hidden[id];
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(highlight ? ThemeManager.getPrimary() : ThemeManager.getSurfaceContainerHigh());
        if (!highlight && order == null) paint.setAlpha(layout.opacity * 255 / 100);
        int limit = order == null ? layout.sizeLimit(id, layout.needsCustomLayer()) : 0;
        float visibleDiameter = limit == 0 ? diameter : Math.min(diameter, limit * density);
        c.drawCircle(x, y, visibleDiameter * .48f, paint);
        int half = Math.round(visibleDiameter * .27f);
        Drawable icon = icons[id];
        icon.setBounds(Math.round(x) - half, Math.round(y) - half, Math.round(x) + half, Math.round(y) + half);
        icon.setColorFilter(highlight ? ThemeManager.getOnPrimary() : ThemeManager.getOnSurface(),
                android.graphics.PorterDuff.Mode.SRC_IN);
        icon.setAlpha(hidden ? 90 : order == null && !highlight ? layout.opacity * 255 / 100 : 255);
        icon.draw(c);
        if (hidden) {
            paint.setColor(ThemeManager.getError());
            paint.setStrokeWidth(DesignTokens.dp(getContext(), 2));
            c.drawLine(x - half, y + half, x + half, y - half, paint);
        }
    }

    private int nearest(float x, float y, float max) {
        int found = -1;
        for (int i = 0; i < count(); i++) {
            float distance = (float) Math.hypot(x - cx[i], y - cy[i]);
            if (distance < max) { max = distance; found = i; }
        }
        return found;
    }

    private float snap(float value, float start, float extent, int divisions) {
        float bounded = Math.max(start, Math.min(start + extent, value));
        float grid = start + Math.round((bounded - start) * divisions / extent) * extent / divisions;
        return Math.abs(grid - bounded) < Math.min(diameter * .3f, extent / divisions * .32f) ? grid : bounded;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            geometry();
            downX = event.getX(); downY = event.getY();
            held = nearest(downX, downY, diameter * .7f);
            if (held < 0) return false;
            getParent().requestDisallowInterceptTouchEvent(true);
            listener.select(held);
            return true;
        }
        if (held < 0) return false;
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
            finishDrag();
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
            float dx = event.getX() - downX, dy = event.getY() - downY;
            dragging |= Math.hypot(dx, dy) > slop;
            if (dragging) {
                float x = cx[held] + dx, y = cy[held] + dy;
                if (order == null) {
                    dragX = snap(x, left, travelX, 4);
                    dragY = snap(y, top, travelY, 3);
                    target = nearest(dragX, dragY, diameter * .72f);
                    if (target < 0) {
                        for (int i = 0; i < count(); i++) {
                            if (i != held && Math.abs(cx[i] - dragX) < diameter - .5f
                                    && Math.abs(cy[i] - dragY) < diameter - .5f) {
                                target = i;
                                break;
                            }
                        }
                    }
                } else {
                    target = nearest(x, y, Float.MAX_VALUE);
                    dragX = cx[target]; dragY = cy[target];
                }
            }
            if (action == MotionEvent.ACTION_UP) {
                if (dragging && target != held) {
                    listener.drop(held, target, (dragX - left) / Math.max(1, travelX),
                            (dragY - top) / Math.max(1, travelY));
                } else if (!dragging) performClick();
                finishDrag();
            }
            invalidate();
        }
        return true;
    }

    private void finishDrag() {
        held = target = -1;
        dragging = false;
        getParent().requestDisallowInterceptTouchEvent(false);
        invalidate();
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }
}
