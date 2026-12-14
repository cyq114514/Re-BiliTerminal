package com.RobinNotBad.BiliClient.ui;
import static org.junit.Assert.*;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.view.View;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.UiDevice;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.ImageViewerActivity;
import com.RobinNotBad.BiliClient.activity.video.shortvideo.ShortVideoPlayerActivity;
import java.util.ArrayList;
import java.util.Arrays;
import org.junit.Test;
import org.junit.runner.RunWith;
@RunWith(AndroidJUnit4.class)
public class Watch4FeedbackDeviceTest {
    @Test public void swipeThenTapTitle() throws Exception {
        Context ctx=InstrumentationRegistry.getInstrumentation().getTargetContext();
        UiDevice device=UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        String pkg=ctx.getPackageName();
        try (ActivityScenario<ShortVideoPlayerActivity> ignored=ActivityScenario.launch(
                new Intent(ctx, ShortVideoPlayerActivity.class).putExtra("from","short_video"))) {
            device.waitForIdle();
            String start=device.executeShellCommand("dumpsys activity activities");
            assertTrue(start.matches("(?s).*mResumedActivity:[^\\n]*ShortVideoPlayerActivity.*"));
            ignored.onActivity(activity -> {
                long t=android.os.SystemClock.uptimeMillis();
                android.view.MotionEvent down=android.view.MotionEvent.obtain(t,t,0,85,135,0);
                android.view.MotionEvent up=android.view.MotionEvent.obtain(t,t+110,1,296,135,0);
                try { activity.dispatchTouchEvent(down); assertTrue(activity.dispatchTouchEvent(up)); }
                finally { down.recycle(); up.recycle(); }
            });
            Thread.sleep(1400);
            String swiped=device.executeShellCommand("dumpsys activity activities");
            String resumed=java.util.Arrays.stream(swiped.split("\n")).filter(x->x.contains("mResumedActivity")).findFirst().orElse("");
            System.out.println("AT_MENU="+resumed);
            assertTrue(resumed, resumed.contains("MenuActivity"));
            assertFalse(swiped.matches("(?s).*Hist #[0-9]+:[^\\n]*ShortVideoPlayerActivity.*"));
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                android.app.Activity menu=androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).stream()
                        .filter(x -> x.getClass().getSimpleName().equals("MenuActivity")).findFirst().orElse(null);
                assertNotNull(menu);
                View top=menu.findViewById(R.id.top);
                assertTrue("top must handle tap", top.performClick());
            });
            Thread.sleep(1200);
            String finished=device.executeShellCommand("dumpsys activity activities");
            System.out.println("AFTER_TITLE="+java.util.Arrays.stream(finished.split("\\n")).filter(x->x.contains("mResumedActivity")).findFirst().orElse(""));
            System.out.println("PID_AFTER_TITLE="+device.executeShellCommand("pidof "+pkg).trim());
            assertTrue(finished, finished.matches("(?s).*mResumedActivity:[^\\n]*MenuActivity.*"));
            device.pressBack();
        }
    }
    @Test public void imageCounterPosition() {
        Context ctx=InstrumentationRegistry.getInstrumentation().getTargetContext();
        Intent intent=new Intent(ctx,ImageViewerActivity.class).putStringArrayListExtra("imageList",
                new ArrayList<>(Arrays.asList("file:///does-not-exist-1.png","file:///does-not-exist-2.png")));
        try (ActivityScenario<ImageViewerActivity> screen=ActivityScenario.launch(intent)) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            screen.onActivity(a->{
                TextView count=a.findViewById(R.id.text_page);
                View root=a.getWindow().getDecorView();
                Rect bounds=new Rect();
                assertTrue(count.getGlobalVisibleRect(bounds));
                double radius=Math.min(root.getWidth(),root.getHeight())/2.0;
                assertEquals(a.getString(R.string.image_page_fmt, 1, 2), count.getText().toString());
                View download=a.findViewById(R.id.btn_download);
                if (com.RobinNotBad.BiliClient.util.ScreenProfile.isRoundLayoutEnabled(a)) {
                    Rect button=new Rect();
                    assertTrue(download.getGlobalVisibleRect(button));
                    assertSame(download.getParent(),count.getParent());
                    assertInsideCircle(button,root,radius);
                    assertInsideCircle(bounds,root,radius);
                } else {
                    assertSame(download.getParent(),count.getParent());
                    assertSame(count.getParent(),a.findViewById(R.id.viewPager).getParent());
                }
            });
        }
    }
    private static void assertInsideCircle(Rect rect, View root, double radius) {
        double x=Math.max(Math.abs(rect.left-root.getWidth()/2.0),Math.abs(rect.right-root.getWidth()/2.0));
        double y=Math.max(Math.abs(rect.top-root.getHeight()/2.0),Math.abs(rect.bottom-root.getHeight()/2.0));
        assertTrue("control clipped by circle: "+rect, Math.hypot(x,y)<=radius);
    }

    @Test public void jumpFieldProvidesColonWithoutSystemKeyboard() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
            com.RobinNotBad.BiliClient.activity.player.JumpTimeInputView input =
                    new com.RobinNotBad.BiliClient.activity.player.JumpTimeInputView(
                            new android.view.ContextThemeWrapper(context, R.style.Theme_BiliClient), "mm:ss");
            android.widget.EditText editor=(android.widget.EditText) input.getChildAt(0);
            editor.setText("130");
            editor.setSelection(1);
            assertTrue(input.getChildAt(1).performClick());
            assertEquals("1:30",input.enteredTime());
            assertEquals(2,editor.getSelectionStart());
            assertEquals(Long.valueOf(90), com.RobinNotBad.BiliClient.util.PlayerSeekPolicies.parseJumpSeconds(input.enteredTime()));
            editor.setText("1：30");
            assertEquals("1：30",input.enteredTime());
        });
    }

}
