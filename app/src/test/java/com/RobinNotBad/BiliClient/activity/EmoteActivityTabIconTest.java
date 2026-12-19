package com.RobinNotBad.BiliClient.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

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
}
