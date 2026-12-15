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
                    && child.getContentDescription() != null
                    && !"收起快捷面板".equals(child.getContentDescription())) {
                visibleIcons++;
            }
        }
        assertTrue("呼出后应立即有可见的动作图标，无需滑动", visibleIcons > 0);
    }

    @Test
    public void dismissButtonAlwaysVisibleAndClickable() {
        //测38：右侧收起按钮固定可见、可点击，点击触发 onDismiss。
        QookieQuickPanelView view = new QookieQuickPanelView(ApplicationProvider.getApplicationContext());
        view.setActions(Arrays.asList(new QookieQuickPanelView.Action("menu", "菜单", R.drawable.icon_menu)));
        view.layout(0, 0, 400, 800);
        view.show();
        final boolean[] dismissed = {false};
        view.setOnActionClickListener(new QookieQuickPanelView.OnActionClickListener() {
            @Override public void onAction(String actionId) { }
            @Override public void onDismiss() { dismissed[0] = true; }
        });
        android.widget.ImageButton dismissBtn = null;
        for (int i = 0; i < view.getChildCount(); i++) {
            View child = view.getChildAt(i);
            if (child instanceof android.widget.ImageButton
                    && "收起快捷面板".equals(child.getContentDescription())) {
                dismissBtn = (android.widget.ImageButton) child;
            }
        }
        assertTrue("应存在收起按钮", dismissBtn != null);
        assertEquals("收起按钮应可见", View.VISIBLE, dismissBtn.getVisibility());
        assertTrue("收起按钮应可点击", dismissBtn.isClickable());
        dismissBtn.performClick();
        assertTrue("点击收起按钮应回调 onDismiss", dismissed[0]);
    }

    @Test
    public void dismissHidesAndNotifies() {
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
        assertEquals(View.GONE, view.getVisibility());
        assertTrue("dismiss 应回调 onDismiss", dismissed[0]);
    }
}
