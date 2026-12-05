package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertNotNull;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 音频页 + 锁屏覆盖层布局冒烟：R6 的覆盖层、时钟、电量、入口必须能在真实主题下 inflate。
 *
 * <p>这类自定义 TextClock / Material 卡片混合布局的崩溃都发生在 inflate 阶段，
 * 编译能过不代表装得上；这里用主题包装器在 JVM 上装一次。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class AudioLockLayoutInflationTest {

    @Test
    public void audioPlayerLayoutInflatesWithLockOverlay() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        View root = LayoutInflater.from(context).inflate(R.layout.activity_audio_player, null);

        assertNotNull(root.findViewById(R.id.coverCard));
        assertNotNull(root.findViewById(R.id.btnLockScreen));
        assertNotNull(root.findViewById(R.id.lockOverlay));
        assertNotNull(root.findViewById(R.id.lockClock));
        assertNotNull(root.findViewById(R.id.lockBattery));
        assertNotNull(root.findViewById(R.id.lockTitle));
        assertNotNull(root.findViewById(R.id.btnPrev));
        assertNotNull(root.findViewById(R.id.btnNext));
    }
}