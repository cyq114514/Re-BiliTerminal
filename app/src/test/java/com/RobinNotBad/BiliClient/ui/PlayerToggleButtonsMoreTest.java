package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.LinearLayout;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * 「弹幕与旋转键收进更多」设置项的结构性契约测试。
 *
 * <p>该设置项的实现是：PlayerActivity.relocateToggleButtonsToMore() 把右侧常驻的
 * {@code danmaku_btn} / {@code rotate_btn} 两个 View 从主列 removeView 后 addView 到
 * {@code right_second_container} 开头，<b>不改 id</b>。因此所有点击/显隐/圆屏缩放逻辑
 * （均按 id findViewById）在迁移后仍然生效。本测试用 Robolectric inflate 两套播放器布局，
 * 固化这个契约的三个前提：
 *
 * <ol>
 *   <li>两套布局都有 LinearLayout 类型的 {@code right_second_container}（迁移目标存在）；</li>
 *   <li>两键初始不在更多容器内（默认关 = 常驻右侧的旧行为）；</li>
 *   <li>按实现同样的 remove/add 迁移后，findViewById 仍能取回同一对象、且弹幕/旋转排在更多行最前。</li>
 * </ol>
 *
 * <p>只验证视图结构与 id/类型，不验证绘制，走默认 LEGACY 图形模式以跨架构稳定运行。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class PlayerToggleButtonsMoreTest {

    private static Context noSwipe() {
        return new ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_NoSwipe);
    }

    private static View inflate(int layoutRes) {
        return LayoutInflater.from(noSwipe()).inflate(layoutRes, null);
    }

    private static boolean isDescendantOf(View child, ViewGroup ancestor) {
        View v = child;
        while (v != null) {
            if (v == ancestor) return true;
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        return false;
    }

    private void assertLayoutSupportsRelocation(int layoutRes) {
        View root = inflate(layoutRes);
        assertNotNull(root);

        LinearLayout more = root.findViewById(R.id.right_second_container);
        assertNotNull("更多展开行容器必须存在（迁移目标）", more);
        ImageButton danmaku = root.findViewById(R.id.danmaku_btn);
        ImageButton rotate = root.findViewById(R.id.rotate_btn);
        assertNotNull("弹幕开关按钮必须存在", danmaku);
        assertNotNull("旋转按钮必须存在", rotate);

        //默认关：两键不在更多容器内（常驻右侧主列的旧行为）
        assertFalse("默认状态弹幕键不应在更多容器内", isDescendantOf(danmaku, more));
        assertFalse("默认状态旋转键不应在更多容器内", isDescendantOf(rotate, more));

        //模拟 relocateToggleButtonsToMore()：从原父容器摘下，按 rotate→danmaku 顺序插到最前
        detach(danmaku);
        detach(rotate);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(30, 30);
        lp.setMargins(2, 0, 2, 0);
        rotate.setLayoutParams(lp);
        danmaku.setLayoutParams(lp);
        more.addView(rotate, 0);
        more.addView(danmaku, 0);

        //迁移后：按原 id 仍能取回同一对象——这是点击/显隐/圆屏缩放逻辑零改动的前提
        assertSame("迁移后 findViewById(danmaku_btn) 必须是同一个对象", danmaku, root.findViewById(R.id.danmaku_btn));
        assertSame("迁移后 findViewById(rotate_btn) 必须是同一个对象", rotate, root.findViewById(R.id.rotate_btn));
        assertTrue("弹幕键应已收进更多容器", isDescendantOf(danmaku, more));
        assertTrue("旋转键应已收进更多容器", isDescendantOf(rotate, more));
        assertEquals("弹幕键应排在更多行最前", 0, more.indexOfChild(danmaku));
        assertEquals("旋转键应紧跟弹幕键", 1, more.indexOfChild(rotate));
    }

    private static void detach(View v) {
        if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
    }

    @Test
    public void currentLayoutSupportsRelocation() {
        assertLayoutSupportsRelocation(R.layout.activity_player);
    }

    @Test
    public void legacyLayoutSupportsRelocation() {
        assertLayoutSupportsRelocation(R.layout.activity_player_legacy);
    }
}
