package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.PlayerLayoutEditorActivity;
import com.RobinNotBad.BiliClient.ui.widget.PrivateNicknameView;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class PrivateNicknameDeviceTest {
    @Test public void longNicknameMovesWithoutEllipsisAndRebindResets() {
        try (ActivityScenario<PlayerLayoutEditorActivity> scenario =
                     ActivityScenario.launch(PlayerLayoutEditorActivity.class)) {
            PrivateNicknameView[] clip = new PrivateNicknameView[1];
            TextView[] text = new TextView[1];
            String nickname = "特别长的私信昵称长名字不用省略号ABCDEFGHIJKLMNOPQRSTUVWXYZ123456789";
            scenario.onActivity(activity -> {
                FrameLayout container = new FrameLayout(activity);
                View row = LayoutInflater.from(activity).inflate(R.layout.cell_private_msg_session, container, false);
                clip[0] = row.findViewById(R.id.privateNickname);
                text[0] = (TextView) clip[0].getChildAt(0);
                clip[0].bind(nickname, true);
                container.addView(row);
                activity.setContentView(container);
            });

            // The explicit pause before moving is part of the UI behavior.
            boolean[] moved = {false};
            long start = SystemClock.uptimeMillis();
            long deadline = start + 6000;
            while (!moved[0] && SystemClock.uptimeMillis() < deadline) {
                scenario.onActivity(activity -> {
                    moved[0] = text[0].getTranslationX() < -1f;
                    android.util.Log.i("WearProbe", "nickname ms=" + (SystemClock.uptimeMillis() - start)
                            + " focus=" + activity.hasWindowFocus() + " attached=" + clip[0].isAttachedToWindow()
                            + " shown=" + clip[0].isShown() + " dx=" + text[0].getTranslationX());
                });
                if (!moved[0]) SystemClock.sleep(120);
            }
            String[] diagnostic = new String[1];
            scenario.onActivity(activity -> diagnostic[0] = " viewport=" + clip[0].getWidth()
                    + " textWidth=" + text[0].getWidth() + " measured=" + text[0].getMeasuredWidth()
                    + " shown=" + clip[0].isShown() + " window=" + clip[0].getWindowVisibility()
                    + " animations=" + (android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled())
                    + " translation=" + text[0].getTranslationX());
            assertTrue("nickname never moved" + diagnostic[0], moved[0]);
            scenario.onActivity(activity -> {
                assertEquals(nickname, text[0].getText().toString());
                assertNull(text[0].getEllipsize());
                assertEquals(0, text[0].getLayout().getEllipsisCount(0));
                assertTrue(text[0].getWidth() > clip[0].getWidth());

                clip[0].bind("短名42", true);
                assertEquals(0f, text[0].getTranslationX(), 0f);
            });
        }
    }
}
