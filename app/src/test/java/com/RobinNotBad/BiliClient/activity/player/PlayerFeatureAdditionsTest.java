package com.RobinNotBad.BiliClient.activity.player;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 本批新增功能回归（测25）：
 * 1) 字幕字号 / 竖直偏移由设置项驱动；
 * 2) 互动视频选项 2×2 网格、限制下半屏；
 * 3) 底部隐藏/显示选项按钮；
 * 4) qookie 图标浅主题色保留色相（不靠 RGB 混白）。
 *
 * <p>这些行为多在 PlayerActivity 的布局/绘制里，Robolectric 下实例化整个播放器较重，
 * 采用读取工程源码做静态断言的方式钉住关键实现，防止后续改动回退。
 */
public class PlayerFeatureAdditionsTest {

    private static String playerSrc() throws Exception {
        String rel = "app/src/main/java/com/RobinNotBad/BiliClient/activity/player/PlayerActivity.java";
        File f = new File(rel);
        File dir = new File(".").getAbsoluteFile();
        while (!f.exists() && dir.getParentFile() != null) {
            dir = dir.getParentFile();
            f = new File(dir, rel);
        }
        assertTrue("应能定位 PlayerActivity.java", f.exists());
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    /** 字幕字号/竖直偏移设置键存在且被播放器读取 */
    @Test
    public void subtitleStyleDrivenBySettings() throws Exception {
        String player = playerSrc();
        assertTrue("应读取字幕字号设置", player.contains("player_subtitle_text_size"));
        assertTrue("应读取字幕竖直偏移设置", player.contains("player_subtitle_offset_y"));
        assertTrue("应有统一字幕样式应用方法", player.contains("applySubtitleStyle"));
    }

    /** 互动选项使用 GridLayout、2 列、并夹取到半屏高 */
    @Test
    public void interactionChoicesUseTwoColumnGridInLowerHalf() throws Exception {
        String player = playerSrc();
        assertTrue("互动选项字段应为 GridLayout", player.contains("GridLayout interactionChoiceLayout"));
        assertTrue("互动选项必须设 2 列", player.contains("setColumnCount(2)"));
        //高度上限基于屏高的一半
        assertTrue("互动选项高度上限应限制在下半屏",
                player.contains("getDisplayMetrics().heightPixels / 2"));
    }

    /** 底部隐藏/显示选项按钮存在且有两态文案 */
    @Test
    public void interactionHasToggleButton() throws Exception {
        String player = playerSrc();
        assertTrue("应有底部显隐按钮字段", player.contains("interactionToggleBtn"));
        assertTrue("应有隐藏文案", player.contains("隐藏选项"));
        assertTrue("应有显示文案", player.contains("显示选项"));
    }

    /** 浅主题色在 HSV 空间提亮，保留色相，不再用纯 RGB 混白 */
    @Test
    public void lightPrimaryKeepsHue() throws Exception {
        String rel = "app/src/main/java/com/RobinNotBad/BiliClient/activity/player/QookieHudView.java";
        File f = new File(rel);
        File dir = new File(".").getAbsoluteFile();
        while (!f.exists() && dir.getParentFile() != null) {
            dir = dir.getParentFile();
            f = new File(dir, rel);
        }
        assertTrue(f.exists());
        String hud = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        int from = hud.indexOf("private static int lightPrimary");
        int to = hud.indexOf("\n    }", from);
        String body = hud.substring(from, to);
        assertTrue("浅主题色应在 HSV 空间提亮以保留色相", body.contains("Color.colorToHSV"));
        assertTrue("应保留饱和度的柔化处理（避免纯 RGB 混白发灰）",
                body.contains("hsv[1]") && body.contains("HSVToColor"));
    }
}
