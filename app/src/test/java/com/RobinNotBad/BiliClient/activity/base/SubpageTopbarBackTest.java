package com.RobinNotBad.BiliClient.activity.base;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class SubpageTopbarBackTest {
    @Test
    public void settingsImportExportTitleReturnsWithoutInvokingActions() {
        assertTitleReturns(R.layout.activity_setting_backup, R.string.pagename_setting_backup,
                R.id.export_btn);
    }

    @Test
    public void castingTitleReturnsWithoutInvokingStop() {
        assertTitleReturns(R.layout.activity_cast_remote, R.string.pagename_cast_remote,
                R.id.cast_remote_stop);
    }

    @Test public void noteUsesTheSameBackTarget() {
        assertTitleReturns(R.layout.activity_note, R.string.public_notes_title, R.id.noteContainer);
    }

    private static void assertTitleReturns(int resource, int title, int action) {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        RelativeLayout root = (RelativeLayout) LayoutInflater.from(context).inflate(resource, null);
        View top = root.findViewById(R.id.top);
        TextView pageName = root.findViewById(R.id.pageName);
        assertNotNull(top);
        assertNotNull(pageName);
        assertSame(top, pageName.getParent());
        assertNotNull(top.findViewById(R.id.timeText));
        View viewport = root.getChildAt(1);
        assertTrue(viewport instanceof ScrollView);
        assertNotNull(viewport.findViewById(action));
        assertEquals(R.id.top, ((RelativeLayout.LayoutParams) viewport.getLayoutParams())
                .getRule(RelativeLayout.BELOW));

        BackProbe activity = Robolectric.buildActivity(BackProbe.class).get();
        activity.fixture = root;
        activity.setPageName(context.getString(title));
        assertEquals(context.getString(title), pageName.getText().toString());
        activity.setTopbarExit();
        assertTrue(top.performClick());
        assertEquals(1, activity.finished);
    }

    public static class BackProbe extends BaseActivity {
        View fixture;
        int finished;

        @Override
        public <T extends View> T findViewById(int id) {
            return fixture == null ? super.findViewById(id) : fixture.findViewById(id);
        }

        @Override
        public void finish() {
            finished++;
        }
    }
}
