package com.RobinNotBad.BiliClient.activity.message;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class PrivateMsgLoadingLayoutTest {
    @Test
    public void firstLoadShowsOnlyTheIllustrationWithAnAccessibleLabel() {
        Context context = new ContextThemeWrapper(ApplicationProvider.getApplicationContext(),
                R.style.Theme_BiliClient);
        View screen = LayoutInflater.from(context).inflate(R.layout.activity_private_msg, null);
        View loading = screen.findViewById(R.id.msg_loading);
        assertTrue(loading instanceof ImageView);
        assertEquals(View.VISIBLE, loading.getVisibility());
        assertEquals(context.getString(R.string.loading_hint), loading.getContentDescription());
    }
}
