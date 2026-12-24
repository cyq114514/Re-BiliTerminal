package com.RobinNotBad.BiliClient.ui.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.google.android.material.switchmaterial.SwitchMaterial;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

/**
 * 开关着色回归：同一控件被重复 {@link ThemeApplier#applySwitch} 时，滑块颜色与 alpha 必须不变。
 *
 * <p>背景（2026-12-05 界面设置页反馈）：页内二次着色会走 {@code replaceCheckedColor}，
 * 旧实现只查 {@code {state_checked}}，命中了列表里的 {@code {-state_enabled}} 项，把禁用色的
 * 0x80 alpha 带到选中态；同一页里被着色两次的开关滑块变半透明、只着色一次的仍是实色，
 * 表现为"透明度不统一"。这里锁住两点：树遍历覆盖后所有开关都是实色，且重复着色结果幂等。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SwitchTintIdempotenceTest {

    /** 启用（关态）与启用+选中：必须带 state_enabled，否则会误命中禁用项 */
    private static final int[] OFF = {android.R.attr.state_enabled};
    private static final int[] CHECKED = {
            android.R.attr.state_enabled, android.R.attr.state_checked};

    @After
    public void tearDown() {
        ThemeManager.resetToDefault();
    }

    @Test
    public void switchTintStaysOpaqueAndIdempotent() {
        ThemeManager.setSeed(0xFF3E8E86);
        assertFalse("测试需要非默认主题才会走着色分支", ThemeManager.isDefault());

        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        View root = LayoutInflater.from(context).inflate(R.layout.activity_setting_ui, null);

        // 对应 BaseActivity.setContentView -> ThemeApplier.apply(content)：覆盖页内全部开关
        ThemeApplier.apply(root);
        final List<SwitchMaterial> switches = collect(root);
        assertTrue("界面设置页应有开关", switches.size() >= 4);

        final int primary = ThemeManager.getPrimary();
        for (SwitchMaterial sw : switches) {
            ColorStateList thumb = sw.getThumbTintList();
            assertNotNull("树遍历后开关应已被着色", thumb);
            assertEquals("关态滑块必须实色", 0xFF, Color.alpha(thumb.getColorForState(OFF, 0)));
            assertEquals("选中态滑块 alpha 必须保留为不透明",
                    0xFF, Color.alpha(thumb.getColorForState(CHECKED, 0)));
            assertEquals("选中态滑块应使用主题色", primary, thumb.getColorForState(CHECKED, 0));
        }

        // 记录首次着色的结果，重复应用后必须逐项一致
        final int[] offBefore = new int[switches.size()];
        final int[] checkedBefore = new int[switches.size()];
        for (int i = 0; i < switches.size(); i++) {
            ColorStateList thumb = switches.get(i).getThumbTintList();
            offBefore[i] = thumb.getColorForState(OFF, 0);
            checkedBefore[i] = thumb.getColorForState(CHECKED, 0);
        }

        // 模拟页面自己又补一次 tint / 同一视图被重复应用
        ThemeApplier.apply(root);
        for (SwitchMaterial sw : switches) {
            ThemeApplier.applySwitch(sw, ThemeManager.getPrimary());
        }

        for (int i = 0; i < switches.size(); i++) {
            ColorStateList thumb = switches.get(i).getThumbTintList();
            assertEquals("重复着色后关态颜色不应改变", offBefore[i], thumb.getColorForState(OFF, 0));
            assertEquals("重复着色后关态不应变透明", 0xFF, Color.alpha(thumb.getColorForState(OFF, 0)));
            assertEquals("重复着色后选中态不应掉 alpha", 0xFF, Color.alpha(thumb.getColorForState(CHECKED, 0)));
            assertEquals("重复着色后选中态颜色不应改变", checkedBefore[i], thumb.getColorForState(CHECKED, 0));
        }
    }

    @Test public void settingSwitchKeepsStateWhenSeedChanges() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        View row = LayoutInflater.from(context).inflate(R.layout.cell_setting_switch, null);
        SwitchMaterial control = row.findViewById(R.id.setting_switch);
        control.setChecked(true);
        ThemeManager.setSeed(0xff2760df);
        ThemeApplier.apply(row);
        int before = control.getTrackTintList().getColorForState(CHECKED, 0);
        ThemeManager.setSeed(0xffcf5826);
        ThemeApplier.apply(row);
        assertTrue(control.isChecked());
        assertTrue(before != control.getTrackTintList().getColorForState(CHECKED, 0));
        assertEquals(ThemeManager.getPrimary(), control.getThumbTintList().getColorForState(CHECKED, 0));
        assertTrue(Color.alpha(control.getThumbTintList().getColorForState(
                new int[]{android.R.attr.state_checked}, 0)) < 255);
    }

    private static List<SwitchMaterial> collect(View view) {
        List<SwitchMaterial> out = new ArrayList<>();
        if (view instanceof SwitchMaterial) out.add((SwitchMaterial) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                out.addAll(collect(group.getChildAt(i)));
            }
        }
        return out;
    }
}
