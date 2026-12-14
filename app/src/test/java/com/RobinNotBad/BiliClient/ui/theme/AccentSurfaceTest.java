package com.RobinNotBad.BiliClient.ui.theme;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class AccentSurfaceTest {
    @Test
    public void badgeAndCapsulesStayReadableOnLightAndDarkBackdrops() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            activity.setTheme(R.style.Theme_BiliClient);
            LinearLayout host = new LinearLayout(activity);
            activity.setContentView(host);
            View audio = activity.getLayoutInflater().inflate(R.layout.view_audio_capsule, host, false);
            View cast = activity.getLayoutInflater().inflate(R.layout.view_cast_capsule, host, false);
            TextView badge = new TextView(activity);
            badge.setBackgroundResource(R.drawable.background_badge);
            AccentSurface.bindBadge(badge);
            AccentSurface.bindCapsule(audio, R.id.capsuleText, R.id.capsuleIcon);
            AccentSurface.bindCapsule(cast, R.id.castCapsuleText, R.id.castCapsuleIcon);
            host.addView(audio);
            host.addView(cast);
            host.addView(badge);
            for (int seed : new int[]{0xFFFE679A, 0xFFFFFF80, 0xFF3E8E86, 0xFF65C8FF}) {
                ThemeManager.setSeed(seed);
                check(badge, badge);
                check(audio, audio.findViewById(R.id.capsuleText));
                check(cast, cast.findViewById(R.id.castCapsuleText));
            }
        } finally {
            ThemeManager.resetToDefault();
        }
    }

    private static void check(View surface, TextView label) {
        int fill = ((GradientDrawable) surface.getBackground()).getColor().getDefaultColor();
        assertEquals(ThemeManager.getPrimary(), ColorUtils.setAlphaComponent(fill, 255));
        for (int backdrop : new int[]{Color.BLACK, Color.WHITE}) {
            int background = ColorUtils.compositeColors(fill, backdrop);
            assertTrue(ReColorScheme.contrastRatio(label.getCurrentTextColor(), background) >= 4.5);
        }
    }
}
