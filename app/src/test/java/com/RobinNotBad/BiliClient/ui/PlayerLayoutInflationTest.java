package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Rect;
import android.view.LayoutInflater;
import android.view.View;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.player.PlayerLayout;
import com.RobinNotBad.BiliClient.ui.player.PlayerSideButtonSizing;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 播放页布局冒烟：用播放器真实的 Theme.NoSwipe 在 JVM 上 inflate 一次。
 *
 * <p>原因见 activity_player.xml 里 MaterialCardView 的注释：NoSwipe 不是 MaterialComponents
 * 后代，任何 Material 容器/按钮混进来都会在 inflate 阶段直接抛异常，播放页整页起不来。
 * 这个测试不能证明观感，但能在编译之外挡住“布局根本装不上”的回归。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class PlayerLayoutInflationTest {

    @Test
    public void sideButtonSizingDoesNotMoveProgressOrOtherControls() {
        Context context = new androidx.appcompat.view.ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_NoSwipe);
        for (int resource : new int[]{R.layout.activity_player, R.layout.activity_player_legacy}) {
            for (int[] size : new int[][]{{240, 180}, {360, 360}, {360, 640}, {640, 360}}) {
                View root = LayoutInflater.from(context).inflate(resource, null);
                View target = root.findViewById(R.id.button_seek_back);
                View other = root.findViewById(R.id.button_seek_forward);
                View progress = root.findViewById(R.id.videoprogress);
                View footer = root.findViewById(R.id.bottom_buttons);
                measureAndLayout(root, size);
                Rect progressBefore = bounds(progress), footerBefore = bounds(footer);
                Rect targetBefore = bounds(target), otherBefore = bounds(other);
                PlayerLayout config = new PlayerLayout();
                config.sideSize[0] = 16;
                PlayerSideButtonSizing sizing = new PlayerSideButtonSizing(root, config, false);
                measureAndLayout(root, size);
                assertTrue(target.getScaleX() < 1f);
                assertEquals(1f, other.getScaleX(), 0f);
                assertEquals(progressBefore, bounds(progress));
                assertEquals(footerBefore, bounds(footer));
                assertEquals(targetBefore, bounds(target));
                assertEquals(otherBefore, bounds(other));
                sizing.restore();
                assertEquals(1f, target.getScaleX(), 0f);
            }
        }
    }

    private static void measureAndLayout(View view, int[] size) {
        view.measure(View.MeasureSpec.makeMeasureSpec(size[0], View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(size[1], View.MeasureSpec.EXACTLY));
        view.layout(0, 0, size[0], size[1]);
    }

    private static Rect bounds(View view) {
        // Accumulate layout coordinates, intentionally ignoring the button's visual transform.
        int x = 0, y = 0;
        for (View current = view; current != null; ) {
            x += current.getLeft();
            y += current.getTop();
            current = current.getParent() instanceof View ? (View) current.getParent() : null;
        }
        return new Rect(x, y, x + view.getWidth(), y + view.getHeight());
    }

    @Test
    public void playerLayoutInflatesUnderNoSwipeTheme() {
        Context context = new androidx.appcompat.view.ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_NoSwipe);
        View root = LayoutInflater.from(context).inflate(R.layout.activity_player, null);

        assertNotNull(root.findViewById(R.id.root_layout));
        assertNotNull(root.findViewById(R.id.top));
        assertNotNull(root.findViewById(R.id.bottom_control));
        assertNotNull(root.findViewById(R.id.videoprogress));
        assertNotNull(root.findViewById(R.id.button_video));
        assertNotNull(root.findViewById(R.id.layout_speed));
        assertNotNull(root.findViewById(R.id.layout_volume));
        assertNotNull(root.findViewById(R.id.card_bg));
    }
}