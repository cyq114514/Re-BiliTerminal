package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * A4（菜单顺序调整预览）与 A5（表冠滚动菜单模式）回归。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class QookieMenuOrderPreviewTest {

    @Test
    public void sortLayoutHasWheelPreview() {
        //A4：排序页布局必须含轮盘预览控件，否则拖动时无从预览
        android.view.View v = android.view.LayoutInflater.from(
                org.robolectric.RuntimeEnvironment.getApplication())
                .inflate(R.layout.activity_sort_preview, null)
                .findViewById(R.id.menu_preview);
        org.junit.Assert.assertTrue("menu_preview 应为 WheelMenuView",
                v instanceof com.RobinNotBad.BiliClient.ui.widget.WheelMenuView);
    }

    @Test
    public void shortScreenKeepsRoomForListWithOrWithoutPreview() {
        android.view.View root = android.view.LayoutInflater.from(
                org.robolectric.RuntimeEnvironment.getApplication())
                .inflate(R.layout.activity_sort_preview, null);
        android.view.View preview = root.findViewById(R.id.menu_preview);
        android.view.View list = root.findViewById(R.id.recyclerView);
        int size = android.view.View.MeasureSpec.makeMeasureSpec(240,
                android.view.View.MeasureSpec.EXACTLY);

        assertEquals(android.view.View.GONE, preview.getVisibility());
        root.measure(size, size);
        int fullHeight = list.getMeasuredHeight();
        org.junit.Assert.assertTrue("普通菜单应保留原列表高度", fullHeight >= 120);

        preview.setVisibility(android.view.View.VISIBLE);
        root.measure(size, size);
        int listHeight = list.getMeasuredHeight();
        org.junit.Assert.assertTrue("轮盘应可见", preview.getMeasuredHeight() >= 45);
        org.junit.Assert.assertTrue("轮盘下方必须仍有可滚动列表", listHeight > fullHeight / 2);
        assertEquals(fullHeight, listHeight + preview.getMeasuredHeight());
    }

    @Test
    public void previewItemsMapKeysToIconsAndShortLabels() {
        //预览把 key 映射为图标与短名（与轮盘第一页一致）
        org.junit.Assert.assertTrue(MenuActivity.menuIconRes("recommend") > 0);
        org.junit.Assert.assertTrue(MenuActivity.menuIconRes("dynamic") > 0);
        assertEquals("总排", MenuActivity.qookieShortLabel("ranking", "全站排行榜"));
        assertEquals("必刷", MenuActivity.qookieShortLabel("precious", "入站必刷"));
    }

    @Test
    public void crownModeNormalizeFallsBackToOff() {
        assertEquals(MenuActivity.CROWN_MODE_OFF,
                MenuActivity.normalizeCrownMode(MenuActivity.CROWN_MODE_OFF));
        assertEquals(MenuActivity.CROWN_MODE_BUTTONS,
                MenuActivity.normalizeCrownMode(MenuActivity.CROWN_MODE_BUTTONS));
        assertEquals(MenuActivity.CROWN_MODE_PAGE,
                MenuActivity.normalizeCrownMode(MenuActivity.CROWN_MODE_PAGE));
        assertEquals("非法值应回落为关", MenuActivity.CROWN_MODE_OFF,
                MenuActivity.normalizeCrownMode(99));
        assertEquals("负值应回落为关", MenuActivity.CROWN_MODE_OFF,
                MenuActivity.normalizeCrownMode(-1));
    }

    @Test
    public void crownAxisDirMapsSign() {
        assertEquals("axis<0 向下为 +1（下翻/下一按钮）", 1, MenuActivity.crownAxisDir(-0.5f));
        assertEquals("axis>0 向上为 -1（上翻/上一按钮）", -1, MenuActivity.crownAxisDir(0.5f));
        assertEquals("axis=0 不动", 0, MenuActivity.crownAxisDir(0f));
    }
}
