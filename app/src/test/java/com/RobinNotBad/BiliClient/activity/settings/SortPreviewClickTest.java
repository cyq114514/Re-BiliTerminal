package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 两项落地契约：
 * 1) 菜单排序预览支持「点击轮盘槽位 → 选按钮改顺序」（applySlotChoice 交换 + 监听接线）；
 * 2) 播放器左上角返回图标改为居中版 drawable，避免圆形按钮里偏左。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class SortPreviewClickTest {

    @Test
    public void applySlotChoiceSwapsPositions() {
        List<String> data = new ArrayList<>(Arrays.asList("A", "B", "C", "D"));
        assertTrue(SortSettingActivity.applySlotChoice(data, 0, 2));
        assertEquals(Arrays.asList("C", "B", "A", "D"), data);
        //越界与同位置不改
        List<String> before = new ArrayList<>(data);
        assertFalse(SortSettingActivity.applySlotChoice(data, 0, 0));
        assertFalse(SortSettingActivity.applySlotChoice(data, -1, 1));
        assertFalse(SortSettingActivity.applySlotChoice(data, 1, 99));
        assertEquals(before, data);
    }

    @Test
    public void previewWiresSlotClickToChooser() {
        //排序页必须给预览挂 onSlotClick 回调，并弹单选框选择、交换后刷新保存。
        String src = readSource("activity/settings/SortSettingActivity.java");
        assertTrue("预览需接 onSlotClick 槽位回调", src.contains("onSlotClick(int index"));
        assertTrue("需弹单选选择框", src.contains("setSingleChoiceItems"));
        assertTrue("选择后应用交换", src.contains("applySlotChoice(data, index, which)"));
        assertTrue("交换后刷新预览", src.contains("refreshPreview();"));
        assertTrue("交换后保存", src.contains("save();"));
    }

    @Test
    public void wheelDispatchesSlotClickWithIndex() {
        //轮盘点击分发必须把命中下标回传给 onSlotClick（带位置的点击）。
        String src = readSource("ui/widget/WheelMenuView.java");
        assertTrue("Listener 需声明 onSlotClick", src.contains("default void onSlotClick(int index"));
        assertTrue("点击分发需调用 onSlotClick(hit, ...)", src.contains("onSlotClick(hit,"));
    }

    @Test
    public void playerBackIconUsesCenteredDrawable() {
        //播放器三处圆形按钮的返回图标必须用居中版，标题栏 drawableStart 仍用原 arrow_back。
        String hud = readSource("activity/player/QookieHudView.java");
        String board = readSource("ui/player/ButtonBoard.java");
        String layout = readSource("ui/player/PlayerLayout.java");
        assertTrue("HUD ACT_BACK 用居中图标", hud.contains("ACT_BACK: return R.drawable.ic_arrow_back_centered"));
        assertTrue("ButtonBoard 用居中图标", board.contains("ic_arrow_back_centered"));
        assertTrue("PlayerLayout 用居中图标", layout.contains("ic_arrow_back_centered"));

        //居中 drawable 的 path 端点 x 应围绕 viewport 中心 12 对称（左端≈6.16 右端≈17.83）。
        String xml = readRes("drawable/ic_arrow_back_centered.xml");
        assertTrue("新图标需存在且居中", xml.contains("6.16,12") && xml.contains("17.83,3.87"));
    }

    private static String readSource(String relPath) {
        String full = "src/main/java/com/RobinNotBad/BiliClient/" + relPath;
        return readAny(full);
    }

    private static String readRes(String relPath) {
        return readAny("src/main/res/" + relPath);
    }

    private static String readAny(String full) {
        File dir = new File(System.getProperty("user.dir", ".")).getAbsoluteFile();
        for (int up = 0; up < 6 && dir != null; up++) {
            File direct = new File(dir, full);
            File underApp = new File(dir, "app/" + full);
            File found = direct.isFile() ? direct : (underApp.isFile() ? underApp : null);
            if (found != null) {
                try {
                    return new String(Files.readAllBytes(found.toPath()), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    fail("读取源码失败：" + found + " -> " + e);
                }
            }
            dir = dir.getParentFile();
        }
        fail("找不到文件：" + full);
        return "";
    }
}
