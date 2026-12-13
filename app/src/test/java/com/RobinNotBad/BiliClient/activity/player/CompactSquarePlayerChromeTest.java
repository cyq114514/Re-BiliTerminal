package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.*;

import android.app.Application;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w186dp-h215dp-port-xhdpi", application = Application.class)
public class CompactSquarePlayerChromeTest {
    @Test public void stockPortraitRightColumnAndProgressChipUseActualPlayerLayout() {
        View controls = LayoutInflater.from(new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_NoSwipe))
                .inflate(R.layout.activity_player, null, false);
        View right = controls.findViewById(R.id.right_control);
        TextView progress = controls.findViewById(R.id.text_progress);
        View bottomText = controls.findViewById(R.id.bottom_text_bar);

        CompactSquarePlayerChrome chrome = new CompactSquarePlayerChrome(right, progress);
        int originalWidth = progress.getLayoutParams().width;
        float originalAlpha = progress.getAlpha();
        chrome.setEnabled(true);
        assertEquals(R.id.bottom_text_bar, ((RelativeLayout.LayoutParams)
                right.getLayoutParams()).getRule(RelativeLayout.ABOVE));
        assertNotNull(progress.getBackground());
        assertEquals(1f, progress.getAlpha(), 0f);

        progress.setText("02:01/12:43");
        controls.measure(View.MeasureSpec.makeMeasureSpec(372, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(430, View.MeasureSpec.EXACTLY));
        controls.layout(0, 0, 372, 430);
        assertTrue(right.getHeight() > 0);
        assertTrue(right.getBottom() <= bottomText.getTop());
        assertTrue(progress.getWidth() > 0 && progress.getWidth() < bottomText.getWidth());

        chrome.setEnabled(false);
        assertEquals(R.id.bottom_control, ((RelativeLayout.LayoutParams)
                right.getLayoutParams()).getRule(RelativeLayout.ABOVE));
        assertEquals(originalAlpha, progress.getAlpha(), 0f);
        assertEquals(originalWidth, progress.getLayoutParams().width);
        assertNull(progress.getBackground());
    }
}
