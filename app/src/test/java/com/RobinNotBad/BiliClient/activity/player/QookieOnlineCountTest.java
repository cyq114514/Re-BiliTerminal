package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.assertEquals;

import android.view.View;
import android.widget.TextView;
import androidx.test.core.app.ApplicationProvider;
import java.lang.reflect.Field;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class QookieOnlineCountTest {
    @Test public void hiddenOnlineCountStaysHiddenAsCountChangesAndWhileLocked() throws Exception {
        QookieHudView hud = new QookieHudView(ApplicationProvider.getApplicationContext());
        Field field = QookieHudView.class.getDeclaredField("textOnline");
        field.setAccessible(true);
        TextView count = (TextView) field.get(hud);

        hud.setOnline("100");
        assertEquals(View.GONE, count.getVisibility());
        hud.setOnlineShown(true);
        assertEquals(View.VISIBLE, count.getVisibility());

        hud.setLocked(true);
        hud.setOnline("101");
        assertEquals(View.GONE, count.getVisibility());

        hud.setLocked(false);
        assertEquals(View.VISIBLE, count.getVisibility());
        hud.setOnlineShown(false);
        hud.setOnline("102");
        assertEquals(View.GONE, count.getVisibility());
    }
}
