package com.RobinNotBad.BiliClient.ui.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.view.View;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.QookieQuickActions;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.List;

/** qookie 快捷面板实际 inflate + 动作装载冒烟测试（测37）。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class QookieQuickPanelInflationTest {

    @Test
    public void panelBuildsButtonsFromActions() {
        QookieQuickPanelView view = new QookieQuickPanelView(ApplicationProvider.getApplicationContext());
        view.layout(0, 0, 400, 800);
        List<QookieQuickPanelView.Action> actions = Arrays.asList(
                new QookieQuickPanelView.Action("menu", "打开菜单", R.drawable.icon_menu),
                new QookieQuickPanelView.Action("back", "返回", R.drawable.arrow_back),
                new QookieQuickPanelView.Action("page:recommend", "推荐", R.drawable.icon_home));
        view.setActions(actions);
        view.show();
        assertTrue(view.isShowing());
        assertEquals(View.VISIBLE, view.getVisibility());
        //至少中间槽位应可见并绑上动作
        int visible = 0;
        for (int i = 0; i < view.getChildCount(); i++) {
            View child = view.getChildAt(i);
            if (child instanceof android.widget.ImageButton && child.getVisibility() == View.VISIBLE)
                visible++;
        }
        assertTrue("应有可见按钮", visible > 0);
    }

    @Test
    public void showLoadsIconsImmediatelyWithoutScroll() {
        //测38回归：面板呼出后图标应立即加载，不能等到滑动才出现。
        QookieQuickPanelView view = new QookieQuickPanelView(ApplicationProvider.getApplicationContext());
        view.setActions(Arrays.asList(
                new QookieQuickPanelView.Action("menu", "打开菜单", R.drawable.icon_menu),
                new QookieQuickPanelView.Action("back", "返回", R.drawable.arrow_back),
                new QookieQuickPanelView.Action("refresh", "刷新", R.drawable.icon_refresh)));
        //模拟刚 addView 还没测量：宽高为 0 时 setActions 里的 layoutSlots 提前返回。
        view.show();
        //执行 show() 里 post 的布局任务（真机为下一帧测量后回调）
        org.robolectric.shadows.ShadowLooper.runUiThreadTasks();
        view.layout(0, 0, 400, 800);
        //layout 之后 onSizeChanged 会再摆一次；这里断言存在可见图标按钮。
        int visibleIcons = 0;
        for (int i = 0; i < view.getChildCount(); i++) {
            View child = view.getChildAt(i);
            if (child instanceof android.widget.ImageButton && child.getVisibility() == View.VISIBLE
                    && child.getContentDescription() != null) {
                visibleIcons++;
            }
        }
        assertTrue("呼出后应立即有可见的动作图标，无需滑动", visibleIcons > 0);
    }

    @Test
    public void labelsCanBeToggledOffAndOn() {
        //测39：名称显示在按钮右侧，可通过开关隐藏/显示；且撤销了旧的右侧收起按钮。
        QookieQuickPanelView view = new QookieQuickPanelView(ApplicationProvider.getApplicationContext());
        view.setActions(Arrays.asList(
                new QookieQuickPanelView.Action("menu", "打开菜单", R.drawable.icon_menu),
                new QookieQuickPanelView.Action("back", "返回", R.drawable.arrow_back)));
        view.layout(0, 0, 400, 800);
        view.show();
        assertTrue("名称默认开启", view.isLabelsEnabled());
        assertEquals("应有一个名称文字", 2, countVisibleLabels(view));

        view.setLabelsEnabled(false);
        assertFalse("关闭后应隐藏名称", view.isLabelsEnabled());
        assertEquals("关闭后无可见名称", 0, countVisibleLabels(view));

        view.setLabelsEnabled(true);
        assertEquals("重新开启后名称恢复", 2, countVisibleLabels(view));

        //测39：不应再有"收起快捷面板"按钮
        for (int i = 0; i < view.getChildCount(); i++) {
            View child = view.getChildAt(i);
            assertTrue("不应存在旧的收起按钮",
                    !"收起快捷面板".equals(child.getContentDescription()));
        }
    }

    private static int countVisibleLabels(QookieQuickPanelView view) {
        int n = 0;
        for (int i = 0; i < view.getChildCount(); i++) {
            View child = view.getChildAt(i);
            if (child instanceof android.widget.TextView && child.getVisibility() == View.VISIBLE
                    && ((android.widget.TextView) child).getText().length() > 0) {
                n++;
            }
        }
        return n;
    }

    @Test
    public void horizontalOffsetAndLabelSizeAreApplied() {
        //本轮：整体水平偏移可左/右移，右侧名称字号实时生效。
        QookieQuickPanelView view = new QookieQuickPanelView(ApplicationProvider.getApplicationContext());
        view.setActions(Arrays.asList(
                new QookieQuickPanelView.Action("menu", "打开菜单", R.drawable.icon_menu),
                new QookieQuickPanelView.Action("back", "返回", R.drawable.arrow_back)));
        view.layout(0, 0, 400, 800);
        view.show();

        android.widget.ImageButton btn = firstVisibleButton(view);
        assertTrue("应有可见按钮", btn != null);
        int before = ((android.widget.FrameLayout.LayoutParams) btn.getLayoutParams()).leftMargin;
        view.setHorizontalOffsetDp(20f);
        int right = ((android.widget.FrameLayout.LayoutParams) btn.getLayoutParams()).leftMargin;
        assertTrue("正值应右移", right > before);
        view.setHorizontalOffsetDp(-20f);
        int left = ((android.widget.FrameLayout.LayoutParams) btn.getLayoutParams()).leftMargin;
        assertTrue("负值应左移", left < before);

        android.widget.TextView label = firstVisibleLabel(view);
        assertTrue("应有可见名称", label != null);
        float beforeSize = label.getTextSize();
        view.setLabelTextSizeSp(16f);
        assertTrue("字号应变大", label.getTextSize() > beforeSize);
        assertEquals(16f, view.getLabelTextSizeSp(), 0.001f);
    }

    private static android.widget.ImageButton firstVisibleButton(QookieQuickPanelView view) {
        for (int i = 0; i < view.getChildCount(); i++) {
            View child = view.getChildAt(i);
            if (child instanceof android.widget.ImageButton && child.getVisibility() == View.VISIBLE)
                return (android.widget.ImageButton) child;
        }
        return null;
    }

    private static android.widget.TextView firstVisibleLabel(QookieQuickPanelView view) {
        for (int i = 0; i < view.getChildCount(); i++) {
            View child = view.getChildAt(i);
            if (child instanceof android.widget.TextView && child.getVisibility() == View.VISIBLE
                    && ((android.widget.TextView) child).getText().length() > 0)
                return (android.widget.TextView) child;
        }
        return null;
    }

    @Test
    @org.robolectric.annotation.LooperMode(org.robolectric.annotation.LooperMode.Mode.LEGACY)
    public void showAppliesPopAnimationStartState() throws Exception {
        //测39补充：呼出时先置于右侧偏移/透明状态，再动画到完全显示。
        QookieQuickPanelView view = new QookieQuickPanelView(ApplicationProvider.getApplicationContext());
        view.setActions(Arrays.asList(
                new QookieQuickPanelView.Action("menu", "打开菜单", R.drawable.icon_menu),
                new QookieQuickPanelView.Action("back", "返回", R.drawable.arrow_back)));
        view.layout(0, 0, 400, 800);
        view.show();
        assertTrue(view.isShowing());
        assertTrue("弹出起点应透明", view.getAlpha() < 1f);
        assertTrue("弹出起点应从右侧滑入", view.getTranslationX() > 0f);
        //直接把动画推到终点（Robolectric 不自动推进 ValueAnimator 帧）
        java.lang.reflect.Field animF = QookieQuickPanelView.class.getDeclaredField("popAnimator");
        animF.setAccessible(true);
        android.animation.ValueAnimator anim = (android.animation.ValueAnimator) animF.get(view);
        if (anim != null) anim.end();
        assertEquals("动画结束后完全不透明", 1f, view.getAlpha(), 0.001f);
        assertEquals("动画结束后回到原位", 0f, view.getTranslationX(), 0.001f);
    }

    @Test
    @org.robolectric.annotation.LooperMode(org.robolectric.annotation.LooperMode.Mode.LEGACY)
    public void dismissNotifiesImmediatelyAndHidesAfterAnimation() throws Exception {
        QookieQuickPanelView view = new QookieQuickPanelView(ApplicationProvider.getApplicationContext());
        view.layout(0, 0, 400, 800);
        view.setActions(Arrays.asList(new QookieQuickPanelView.Action("menu", "菜单", R.drawable.icon_menu)));
        view.show();
        final boolean[] dismissed = {false};
        view.setOnActionClickListener(new QookieQuickPanelView.OnActionClickListener() {
            @Override public void onAction(String actionId) { }
            @Override public void onDismiss() { dismissed[0] = true; }
        });
        view.dismiss();
        assertFalse(view.isShowing());
        assertTrue("dismiss 应回调 onDismiss", dismissed[0]);
        //测39补充：收起改为动画，动画期间仍在最上层，结束后才 GONE。
        assertEquals("收起动画期间仍可见", View.VISIBLE, view.getVisibility());
        java.lang.reflect.Field animF = QookieQuickPanelView.class.getDeclaredField("popAnimator");
        animF.setAccessible(true);
        android.animation.ValueAnimator anim = (android.animation.ValueAnimator) animF.get(view);
        if (anim != null) anim.end();
        assertEquals("收起动画结束后隐藏", View.GONE, view.getVisibility());
    }
}
