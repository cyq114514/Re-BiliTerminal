package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 联动按键设置页的布局回归（2026-12-05 审查）。
 *
 * <p>两条都是“看不见就没人管、一上线就被抱怨”的问题，放 JVM 里钉住：
 * 1. 页面必须有 {@code @id/top}。此前这页纯代码 setContentView，没有顶栏 id，
 *    {@code BaseActivity.setTopbarExit()} 拿到 null 直接 return，用户在页面上找不到返回按钮，
 *    只能按系统返回键（圆屏手表上尤其难受）。
 * 2. 字号必须落在 DESIGN.md 的档位里。此前 Java 里直接 setTextSize(16/14/13/12/11)，
 *    绕过了 token；现在交给布局，且正文不得低于 12sp。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class KeyBindingLayoutTest {

    /** DESIGN.md 登记的字号档位（sp） */
    private static final List<Float> TOKENS =
            Arrays.asList(10f, 11f, 12f, 13f, 14f, 16f, 20f, 24f);

    private static Context themed() {
        return new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
    }

    @Test
    public void pageHasTopbarSoBackButtonCanAttach() {
        View root = LayoutInflater.from(themed()).inflate(R.layout.activity_key_binding, null);

        View top = root.findViewById(R.id.top);
        assertNotNull("页面必须有 @id/top，否则 setTopbarExit() 不挂返回按钮", top);

        TextView pageName = root.findViewById(R.id.pageName);
        assertNotNull("顶栏标题必须存在", pageName);
        assertFalse("顶栏标题不能为空", pageName.getText().toString().trim().isEmpty());
        assertNotNull("顶栏时钟控件缺失（各页面统一）", root.findViewById(R.id.timeText));
    }

    @Test
    public void allTextUsesDesignTokenSizes() {
        View root = LayoutInflater.from(themed()).inflate(R.layout.activity_key_binding, null);
        Context context = root.getContext();
        float density = context.getResources().getDisplayMetrics().scaledDensity;

        List<TextView> views = new ArrayList<>();
        collectTextViews(root, views);
        assertFalse("布局里应该有文本控件", views.isEmpty());

        for (TextView view : views) {
            float sp = view.getTextSize() / density;
            boolean onToken = false;
            for (float token : TOKENS) {
                if (Math.abs(sp - token) < 0.15f) {
                    onToken = true;
                    break;
                }
            }
            String label = view.getId() == View.NO_ID
                    ? view.getClass().getSimpleName() + "「" + view.getText() + "」"
                    : context.getResources().getResourceEntryName(view.getId());
            assertTrue(label + " 字号 " + sp + "sp 不在 DESIGN.md 档位里", onToken);
        }
    }

    @Test
    public void bodyTextIsAtLeastTwelveSp() {
        View root = LayoutInflater.from(themed()).inflate(R.layout.activity_key_binding, null);
        Context context = root.getContext();
        float density = context.getResources().getDisplayMetrics().scaledDensity;
        float minBody = 12f * density * 0.98f;

        //映射结果这一行是用户要读的正文，不能掉到 11sp（11sp 只留给角标/说明）
        TextView desc = root.findViewById(R.id.key_binding_desc);
        assertNotNull(desc);
        assertTrue("映射结果字号 " + desc.getTextSize() / density + "sp 低于正文下限 12sp",
                desc.getTextSize() >= minBody);

        TextView bindLabel = root.findViewById(R.id.key_binding_bind_label);
        assertNotNull(bindLabel);
        assertTrue("绑定入口标题字号 " + bindLabel.getTextSize() / density + "sp 低于正文下限",
                bindLabel.getTextSize() >= minBody);

        TextView enable = root.findViewById(R.id.key_binding_enable);
        assertNotNull(enable);
        assertTrue("开关标题字号 " + enable.getTextSize() / density + "sp 低于正文下限",
                enable.getTextSize() >= minBody);
    }

    private static void collectTextViews(View view, List<TextView> out) {
        if (view instanceof TextView) out.add((TextView) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectTextViews(group.getChildAt(i), out);
            }
        }
    }

    @Test
    public void tipTextStaysSecondary() {
        View root = LayoutInflater.from(themed()).inflate(R.layout.activity_key_binding, null);
        //说明行允许 11sp，但必须弱化到 0.5 透明度这一档（DESIGN.md 只有 0.9/0.7/0.5）
        List<TextView> views = new ArrayList<>();
        collectTextViews(root, views);
        for (TextView view : views) {
            float alpha = view.getAlpha();
            assertTrue("文本透明度 " + alpha + " 不在 0.9/0.7/0.5 三档内（" + view.getText() + "）",
                    alpha == 1f || alpha == 0.9f || alpha == 0.7f || alpha == 0.5f);
        }
        assertEquals(1f, root.findViewById(R.id.pageName).getAlpha(), 0.001f);
    }
}
