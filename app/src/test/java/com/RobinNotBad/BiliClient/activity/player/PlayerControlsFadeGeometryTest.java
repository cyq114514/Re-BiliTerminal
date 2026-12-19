package com.RobinNotBad.BiliClient.activity.player;

import android.view.View;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.util.ReflectionHelpers.callInstanceMethod;
import static org.robolectric.util.ReflectionHelpers.getField;
import static org.robolectric.util.ReflectionHelpers.setField;

/** Exercise the real auto-hide/tap-hide callback, without network or native playback. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class PlayerControlsFadeGeometryTest {
    @Test public void hidingParentsMustNotCollapseSpeedRowInEitherStockLayout() {
        for (int layout : new int[]{R.layout.activity_player, R.layout.activity_player_legacy}) {
            PlayerActivity player = Robolectric.buildActivity(PlayerActivity.class).get();
            player.setContentView(layout);
            View speed = player.findViewById(R.id.text_speed);
            View debug = player.findViewById(R.id.btn_debug);
            speed.setVisibility(View.VISIBLE);
            debug.setVisibility(View.VISIBLE);
            setField(player, "legacy_control_layout", layout == R.layout.activity_player_legacy);
            setField(player, "isPrepared", true);
            setField(player, "text_speed", speed);
            setField(player, "btn_debug", debug);
            setField(player, "left_control", player.findViewById(R.id.left_control));
            setField(player, "right_control", player.findViewById(R.id.right_control));
            setField(player, "layout_top", player.findViewById(R.id.top));
            setField(player, "bottom_control", player.findViewById(R.id.bottom_control));
            int beforePx = 0;
            if (layout == R.layout.activity_player) {
                // A window where changing from three rows to two used to select 32dp -> 28dp.
                View top = player.findViewById(R.id.top);
                View anchor = player.findViewById(R.id.bottom_text_bar);
                View bottom = player.findViewById(R.id.bottom_control);
                setField(player, "bottom_text_bar", anchor);
                setField(player, "button_seek_back", player.findViewById(R.id.button_seek_back));
                setField(player, "button_seek_forward", player.findViewById(R.id.button_seek_forward));
                top.layout(0, 0, 416, ToolsUtil.dp2px(32));
                int a = top.getBottom() + ToolsUtil.dp2px(91);
                int b = a + ToolsUtil.dp2px(18);
                anchor.layout(0, a, 416, b);
                bottom.layout(0, b, 416, b + ToolsUtil.dp2px(48));
                callInstanceMethod(player, "clampSeekColumnHeight");
                beforePx = player.findViewById(R.id.rotate_btn).getLayoutParams().width;
                assertEquals(ToolsUtil.dp2px(32), beforePx);
            }
            Runnable hide = getField(player, "hidecon");
            hide.run();
            assertFalse((Boolean) getField(player, "controlsShown"));
            if (layout == R.layout.activity_player) {
                // The parent is still visible until the 150ms end action. Recalculate now.
                assertEquals(View.VISIBLE, player.findViewById(R.id.left_control).getVisibility());
                callInstanceMethod(player, "clampSeekColumnHeight");
                assertEquals(beforePx, player.findViewById(R.id.rotate_btn).getLayoutParams().width);
            }
            assertEquals("Keep the slot during parent fade", View.VISIBLE, speed.getVisibility());
            assertEquals("Independent debug button still hides", View.GONE, debug.getVisibility());
            speed.setVisibility(View.GONE); // unavailable in this media mode
            hide.run();
            assertEquals(View.GONE, speed.getVisibility());
        }
    }
}
