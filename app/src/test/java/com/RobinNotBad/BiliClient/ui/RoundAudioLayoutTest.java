package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.view.LayoutInflater;
import android.view.View;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

/** 圆屏音频播放页几何/结构回归：音量浮层必须水平居中，两页分页不再有第三颗假点。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "w384dp-h384dp-xxhdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public class RoundAudioLayoutTest {

    @Test
    public void volumeOverlayIsCenteredAndPagesStayTwo() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        activity.setTheme(R.style.Theme_BiliClient);
        View root = LayoutInflater.from(activity).inflate(R.layout.activity_audio_player_round, null, false);
        activity.setContentView(root);

        View overlay = root.findViewById(R.id.volumeOverlay);
        overlay.setVisibility(View.VISIBLE);
        int size = View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY);
        root.measure(size, size);
        root.layout(0, 0, 1080, 1080);

        assertEquals("音量浮层必须在屏幕水平正中",
                540f, overlay.getLeft() + overlay.getWidth() / 2f, 1.5f);
        assertTrue("音量浮层不能被圆屏顶部圆弧挤出屏幕", overlay.getTop() >= 0);

        //歌词页保留过渡旧层，避免滚动歌词时整块文字硬切
        assertNotNull(root.findViewById(R.id.lyricLineOld));
        //底部分页只保留播放/歌词两个入口，不再有中间那颗不对应页面的假点
        assertEquals(2, ((android.view.ViewGroup) root.findViewById(R.id.tabRow)).getChildCount());
        //更多页保持干净：不画假的三点页码，也不加任何多余文字提示（只剩标题与列表两个容器）
        assertEquals(2, ((android.view.ViewGroup) root.findViewById(R.id.pageMore)).getChildCount());
    }
}
