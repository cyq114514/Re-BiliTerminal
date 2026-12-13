package com.RobinNotBad.BiliClient.activity.settings;

import android.app.Application;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.UpdateLogPreview;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class AboutUpdatePreviewTest {
    @Test public void aboutLayoutCanRenderCollapsedAndExpandedWithoutChangingOtherEntries() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        View page = LayoutInflater.from(context).inflate(R.layout.activity_setting_about, null);
        TextView body = page.findViewById(R.id.updatelog_view);
        TextView toggle = page.findViewById(R.id.updatelog_toggle);
        UpdateLogPreview preview = new UpdateLogPreview(new String[]{"第一项", "第二项", "第三项", "末尾测试"});

        assertNotNull(page.findViewById(R.id.update_log_entry));
        assertNotNull(page.findViewById(R.id.check_update_entry));
        AboutActivity.renderUpdateLog(body, toggle, preview, false);
        assertFalse(body.getText().toString().contains("末尾测试"));
        assertEquals(context.getString(R.string.about_update_preview_expand, 4), toggle.getText().toString());

        AboutActivity.renderUpdateLog(body, toggle, preview, true);
        assertTrue(body.getText().toString().contains("末尾测试"));
        assertEquals(context.getString(R.string.about_update_preview_collapse), toggle.getText().toString());
    }
}
