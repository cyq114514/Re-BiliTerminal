package com.RobinNotBad.BiliClient.activity.message;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.widget.BowSendButton;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 私信 · 发送页图纸重绘回归（测2 / 1.5.0，严格按 -UI- 仓库 py 图纸 gen_dm_keyboard()）。
 *
 * <p>图纸几何：弓形发送键弦宽≈212.19、弓高≈39.26（比例≈0.185）；展开态输入区含
 * 「图片 / 表情 / 换行」三个圆角方钮同一行 + 输入框「点击输入文本」+ ➕。
 * README §6 状态机：默认收起（仅弓形「发私信」键，输入区 GONE），点击展开、滚动/点空白收起。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class PrivateMsgBlueprintLayoutTest {

    private static View inflate() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        return LayoutInflater.from(context).inflate(R.layout.activity_private_msg, null);
    }

    @Test
    public void blueprintButtonsExist() {
        View root = inflate();
        int[] required = {
                R.id.layout_input_box, R.id.layout_extra, R.id.layout_extra_new,
                R.id.pic_new_btn, R.id.emote_new_btn, R.id.newline_new_btn,
                R.id.layout_input, R.id.msg_input_et, R.id.more_btn,
                R.id.hint_marquee, R.id.send_btn
        };
        for (int id : required) {
            assertNotNull("缺少图纸元素 id=" + id, root.findViewById(id));
        }
    }

    @Test
    public void sendButtonIsBowShape() {
        View root = inflate();
        View send = root.findViewById(R.id.send_btn);
        assertTrue("底部发送键必须是图纸的弓形 BowSendButton", send instanceof BowSendButton);
    }

    @Test
    public void collapsedByDefault() {
        View root = inflate();
        assertEquals("收起态输入区应 GONE", View.GONE,
                root.findViewById(R.id.layout_input_box).getVisibility());
        assertEquals("收起态弓形键应 VISIBLE", View.VISIBLE,
                root.findViewById(R.id.send_btn).getVisibility());
    }

    @Test
    public void threeAuxButtonsSameRow() {
        View root = inflate();
        View pic = root.findViewById(R.id.pic_new_btn);
        View emote = root.findViewById(R.id.emote_new_btn);
        View newline = root.findViewById(R.id.newline_new_btn);
        assertEquals("图片/表情/换行须同一父容器（图纸同一行）",
                pic.getParent(), emote.getParent());
        assertEquals("表情/换行须同一父容器", emote.getParent(), newline.getParent());
        assertEquals("图纸三钮容器应为 layout_extra_new", R.id.layout_extra_new,
                ((View) pic.getParent()).getId());
    }

    @Test
    public void bowAspectMatchesBlueprint() {
        //图纸弓形 path：弦半宽 92.1、控制点外扩 106.1、弧半径 163、弓高 163-123.7=39.3
        //弦 y=343.7（相对圆心 123.7），弧端 (90.2,135.8)
        float expected = 39.3f / 212.2f;   // 弓高 / 控制点跨度
        assertEquals("弓形比例应等于图纸", expected, BowSendButton.ASPECT, 0.002f);
        assertEquals("图纸弦半宽（312.1-220）", 92.1f, BowSendButton.CHORD_HALF, 0.01f);
        assertEquals("图纸控制点半宽（326.1-220）", 106.1f, BowSendButton.CTRL_HALF, 0.01f);
        assertEquals("图纸弦相对圆心 y（343.7-220）", 123.7f, BowSendButton.CHORD_Y, 0.01f);
        assertEquals("图纸弧端 x（310.2-220）", 90.2f, BowSendButton.ARC_END_X, 0.01f);
        assertEquals("图纸弧端 y（355.8-220）", 135.8f, BowSendButton.ARC_END_Y, 0.01f);
        assertEquals("图纸弧半径 ra=R-12", 163f, BowSendButton.R_ARC, 0.01f);
        assertEquals("图纸弓高", 163f - 123.7f, BowSendButton.BOW_HEIGHT, 0.01f);
    }

    @Test
    public void hintTextMatchesBlueprint() {
        Context ctx = ApplicationProvider.getApplicationContext();
        assertEquals("图纸输入框占位应为「点击输入文本」",
                "点击输入文本", ctx.getString(R.string.hint_private_message));
    }

    @Test
    public void blueprintLineIconsExist() {
        //图纸为线稿风格：图片(相框+太阳+山)/表情(笑脸)/换行(↵)/加号(细十字)
        int[] icons = {
                R.drawable.icon_pm_image_line, R.drawable.icon_pm_emote_line,
                R.drawable.icon_pm_newline_line, R.drawable.icon_pm_plus_line
        };
        for (int res : icons) {
            assertNotNull("图纸线稿图标资源缺失 res=" + res,
                    ApplicationProvider.getApplicationContext().getDrawable(res));
        }
    }
}
