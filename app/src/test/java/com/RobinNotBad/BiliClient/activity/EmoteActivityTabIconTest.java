package com.RobinNotBad.BiliClient.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Application;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.ContextThemeWrapper;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.EmotePackage;
import com.google.android.material.tabs.TabLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class EmoteActivityTabIconTest {
    @Test public void localRecentAndMissingIconUrlsDoNotStartImageRequests() {
        EmotePackage pack = new EmotePackage();
        pack.id = -1;
        pack.url = "https://example.com/unused.png";
        assertEquals("", EmoteActivity.packageIconUrl(pack));
        pack.id = 1;
        pack.url = null;
        assertEquals("", EmoteActivity.packageIconUrl(pack));
        pack.url = "  ";
        assertEquals("", EmoteActivity.packageIconUrl(pack));
        pack.url = " https://example.com/icon.png ";
        assertEquals("https://example.com/icon.png", EmoteActivity.packageIconUrl(pack));
    }

    @Test public void missingOrClearedIconKeepsTabLabelVisibleAndSelectable() {
        Context context = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(),
                R.style.Theme_BiliClient);
        TabLayout tabs = new TabLayout(context);
        TabLayout.Tab recent = tabs.newTab().setText("最近");
        TabLayout.Tab category = tabs.newTab().setText("表情包");
        tabs.addTab(recent);
        tabs.addTab(category);

        EmoteActivity.applyPackageIcon(recent, null);
        EmoteActivity.applyPackageIcon(category, null);
        assertEquals(TabLayout.TAB_LABEL_VISIBILITY_LABELED, category.getTabLabelVisibility());

        ColorDrawable icon = new ColorDrawable(Color.RED);
        EmoteActivity.applyPackageIcon(category, icon);
        assertSame(icon, category.getIcon());
        assertEquals(TabLayout.TAB_LABEL_VISIBILITY_UNLABELED, category.getTabLabelVisibility());

        category.select();
        EmoteActivity.updateTabLabel(category, true);
        EmoteActivity.updateTabLabel(recent, false);
        assertEquals(1, tabs.getSelectedTabPosition());
        assertEquals(TabLayout.TAB_LABEL_VISIBILITY_LABELED, recent.getTabLabelVisibility());
        assertEquals(TabLayout.TAB_LABEL_VISIBILITY_LABELED, category.getTabLabelVisibility());

        recent.select();
        EmoteActivity.applyPackageIcon(category, null);
        assertNull(category.getIcon());
        assertEquals("表情包", category.getText());
        assertEquals(TabLayout.TAB_LABEL_VISIBILITY_LABELED, category.getTabLabelVisibility());
    }

    private static String readSource() {
        String full = "src/main/java/com/RobinNotBad/BiliClient/activity/EmoteActivity.java";
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int up = 0; up < 6 && dir != null; up++) {
            File direct = new File(dir, full);
            File underApp = new File(dir, "app/" + full);
            File found = direct.isFile() ? direct : (underApp.isFile() ? underApp : null);
            if (found != null) {
                try {
                    return new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    fail("读取源码失败：" + found + " -> " + e);
                }
            }
            dir = dir.getParentFile();
        }
        fail("找不到 EmoteActivity.java 源码");
        return "";
    }

    @Test public void rotaryScrollIsScopedToCurrentEmotePage() {
        String src = readSource();
        //必须覆写 rotaryScrollScope，否则表冠会滚到 ViewPager 预加载的离屏页
        assertTrue("应覆写 rotaryScrollScope 锁定当前表情页",
                src.contains("protected View rotaryScrollScope()"));
        //scope 必须锁定当前项，而不是搜整棵视图树
        assertTrue("应按 getCurrentItem 锁定当前页",
                src.contains("viewPager.getCurrentItem()"));
        //PagerAdapter 必须跟踪已实例化 fragment，才能取到当前页的 view
        assertTrue("PagerAdapter 应跟踪已实例化的 fragment",
                src.contains("instantiatedFragments.put(position, fragment)"));
        assertTrue("PagerAdapter 应提供 getFragment 供 scope 取当前页",
                src.contains("Fragment getFragment(int position)"));
        //当前页未就绪时回退 loading，不能滚离屏页
        assertTrue("未就绪时应回退 loading 而非离屏页",
                src.contains("activeView != null ? activeView : findViewById(R.id.loading)"));
        //viewPager 必须提升为字段（原来是 onCreate 局部变量，scope 拿不到）
        assertTrue("viewPager 应为字段供 scope 访问",
                src.contains("private ViewPager viewPager;"));
    }
}
