package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.settings.PlayerLayoutEditorActivity;
import com.RobinNotBad.BiliClient.ui.widget.PrivateNicknameView;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@RunWith(AndroidJUnit4.class)
public class PrivateNicknameDeviceTest {
    @Test public void longNicknameMovesWithoutEllipsisAndRebindResets() throws Exception {
        try (ActivityScenario<PlayerLayoutEditorActivity> scenario =
                     ActivityScenario.launch(PlayerLayoutEditorActivity.class)) {
            PrivateNicknameView[] clip = new PrivateNicknameView[1];
            TextView[] text = new TextView[1];
            String nickname = "特别长的私信昵称长名字不用省略号ABCDEFGHIJKLMNOPQRSTUVWXYZ123456789";
            CountDownLatch motion = new CountDownLatch(1);
            String[] diagnostic = {"no pre-draw"};
            scenario.onActivity(activity -> {
                FrameLayout container = new FrameLayout(activity);
                View row = LayoutInflater.from(activity).inflate(R.layout.cell_private_msg_session, container, false);
                clip[0] = row.findViewById(R.id.privateNickname);
                text[0] = (TextView) clip[0].getChildAt(0);
                clip[0].bind(nickname, true);
                container.addView(row);
                activity.setContentView(container);
                // ActivityScenario.onActivity waits for an idle main queue. With three continuous
                // animation loops the first idle sample can be 43s later, after translation resets.
                long start = SystemClock.uptimeMillis();
                clip[0].getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                    @Override public boolean onPreDraw() {
                        long ms = SystemClock.uptimeMillis() - start;
                        float dx = text[0].getTranslationX();
                        boolean moved = ms <= 6000 && clip[0].isShown() && text[0].isAttachedToWindow() && dx < -1f;
                        if (moved || ms >= 6000 || diagnostic[0].equals("no pre-draw")) {
                            diagnostic[0] = "nickname ms=" + ms + " focus=" + activity.hasWindowFocus()
                                    + " shown=" + clip[0].isShown() + " viewport=" + clip[0].getWidth()
                                    + " textWidth=" + text[0].getWidth() + " dx=" + dx;
                            android.util.Log.i("WearProbe", diagnostic[0]);
                        }
                        if (moved || ms >= 6000) {
                            clip[0].getViewTreeObserver().removeOnPreDrawListener(this);
                            if (moved) motion.countDown();
                        }
                        return true;
                    }
                });
            });

            boolean moved = motion.await(6000, TimeUnit.MILLISECONDS);
            java.util.concurrent.FutureTask<Void> verify = new java.util.concurrent.FutureTask<>(() -> {
                assertTrue("nickname never moved: " + diagnostic[0], moved);
                assertEquals(nickname, text[0].getText().toString());
                assertNull(text[0].getEllipsize());
                assertEquals(0, text[0].getLayout().getEllipsisCount(0));
                assertTrue(text[0].getWidth() > clip[0].getWidth());

                clip[0].bind("短名42", true);
                assertEquals(0f, text[0].getTranslationX(), 0f);
                return null;
            });
            InstrumentationRegistry.getInstrumentation().runOnMainSync(verify);
            verify.get();
        }
    }
}
