package com.RobinNotBad.BiliClient.activity.video.info;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.google.android.material.button.MaterialButton;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 视频详情页按钮字号一致性（2026-11-29 反馈「稍后再看的文字不统一」）。
 *
 * <p>当时的问题在 Java 侧：`VideoInfoFragment` 按 `screenWidthDp < 400` 把「稍后再看」压到
 * 11sp（否则 13sp），而同页「缓存/播放/转发/视频摘要/视频笔记」都走 {@code ButtonStyle} 的
 * 14sp；1080p / 2.75 density 的普通手机恰好 393dp，于是命中 11sp，实测字形高 23px vs 30px。
 *
 * <p>覆盖边界：本用例只钉**布局层**——六个按钮必须同字号且等于 14sp，防止有人再给某一个
 * 按钮单独写 `android:textSize`。Fragment 里 .setTextSize() 的回归由
 * {@code DESIGN.md}「不要用 screenWidthDp 阈值压按钮字号」这条规范 + code review 兜，
 * 因为实例化 Fragment 需要真实网络数据，不适合放进 JVM 测试。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class VideoInfoButtonTextSizeTest {

    @Test
    public void allActionButtonsShareOneTextSize() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        View root = LayoutInflater.from(context).inflate(R.layout.fragment_video_info, null);

        MaterialButton play = root.findViewById(R.id.play);
        MaterialButton watchLater = root.findViewById(R.id.addWatchlater);
        MaterialButton download = root.findViewById(R.id.download);
        MaterialButton relay = root.findViewById(R.id.relay);
        MaterialButton summary = root.findViewById(R.id.video_summary);
        MaterialButton note = root.findViewById(R.id.note);
        assertNotNull(play);
        assertNotNull(watchLater);
        assertNotNull(download);
        assertNotNull(relay);
        assertNotNull(summary);
        assertNotNull(note);

        float expected = watchLater.getTextSize();
        String detail = "play=" + play.getTextSize() + " watchLater=" + expected
                + " download=" + download.getTextSize() + " relay=" + relay.getTextSize()
                + " summary=" + summary.getTextSize() + " note=" + note.getTextSize();
        assertEquals(detail, expected, play.getTextSize(), 0.01f);
        assertEquals(detail, expected, download.getTextSize(), 0.01f);
        assertEquals(detail, expected, relay.getTextSize(), 0.01f);
        assertEquals(detail, expected, summary.getTextSize(), 0.01f);
        assertEquals(detail, expected, note.getTextSize(), 0.01f);

        // 主题 ButtonStyle 的实际档位就是 14sp（DESIGN.md 字号档位表登记值）
        float fourteenSp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14,
                context.getResources().getDisplayMetrics());
        assertEquals("按钮字号应为主题 14sp，实际 " + expected + "px", fourteenSp, expected, 0.5f);
        assertTrue("按钮字号不应退到 11sp（" + expected + "px）", expected > fourteenSp * 0.95f);
    }
}
