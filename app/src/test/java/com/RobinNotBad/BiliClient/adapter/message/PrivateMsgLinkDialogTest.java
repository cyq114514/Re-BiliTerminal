package com.RobinNotBad.BiliClient.adapter.message;

import static org.junit.Assert.*;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Robolectric;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import static org.robolectric.Shadows.shadowOf;


import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** The clickable span must expose all actions synchronously, including when offline. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = android.app.Application.class)
public class PrivateMsgLinkDialogTest {

    private static final String REL = "adapter/message/PrivateMsgAdapter.java";

    @Test
    public void linkColorUsesPickerNotPrimaryDirectly() {
        //链接色必须走 pickLinkColor（内部选 tertiary + 兜底），不能退回 getPrimary() 直接上色。
        String src = readSource(REL);
        assertTrue("链接色必须调用 pickLinkColor", src.contains("pickLinkColor("));
        assertTrue("链接色必须传入 tertiary 作为错开色", src.contains("ThemeManager.getTertiary()"));
    }

    @Test public void videoRequiresConfirmationAndCanBeCopiedWithoutFetchingMetadata() {
        assertActions("BV1GJ411x7h7", "打开视频", "去看看");
    }

    @Test public void externalLinkWarnsBeforeLeavingAndCanBeCopiedOrCanceled() {
        assertActions("https://example.test/read", "请勿相信任何不明链接，避免上当受骗", "用浏览器打开");
    }

    private static void assertActions(String raw, String title, String openLabel) {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        SharedPreferences prefs = SharedPreferencesUtil.sharedPreferences;
        Context before = BiliTerminal.context;
        try {
            BiliTerminal.context = activity.getApplicationContext();
            SharedPreferencesUtil.sharedPreferences = activity.getSharedPreferences("pr208-link", 0);
            PrivateMsgAdapter.LinkClickSpan span = new PrivateMsgAdapter.LinkClickSpan(raw, activity);
            span.onClick(new View(activity));
            Dialog dialog = ShadowDialog.getLatestDialog();
            assertNotNull("Dialog must be shown before the click returns", dialog);
            assertTrue(dialog.isShowing());
            assertEquals(title, ((TextView) dialog.findViewById(R.id.dialog_title)).getText().toString());
            assertEquals(raw, ((TextView) dialog.findViewById(R.id.dialog_message)).getText().toString());
            assertNotNull(button(dialog, openLabel));
            assertTrue(button(dialog, "复制").performClick());
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            assertEquals(raw, cm.getPrimaryClip().getItemAt(0).getText().toString());
            assertFalse(dialog.isShowing());
            span.onClick(new View(activity));
            dialog = ShadowDialog.getLatestDialog();
            assertTrue(button(dialog, "取消").performClick());
            assertFalse(dialog.isShowing());
            assertNull("Neither copying nor canceling may open another screen",
                    shadowOf(activity).getNextStartedActivity());
        } finally {
            BiliTerminal.context = before;
            SharedPreferencesUtil.sharedPreferences = prefs;
            activity.finish();
        }
    }

    private static TextView button(Dialog dialog, String label) {
        LinearLayout bar = dialog.findViewById(R.id.dialog_buttons);
        for (int i = 0; i < bar.getChildCount(); i++) {
            TextView item = (TextView) bar.getChildAt(i);
            if (label.contentEquals(item.getText())) return item;
        }
        throw new AssertionError("Missing dialog action: " + label);
    }

    private static String readSource(String relPath) {
        String full = "src/main/java/com/RobinNotBad/BiliClient/" + relPath;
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
        fail("找不到源码文件：" + relPath + "，user.dir=" + System.getProperty("user.dir"));
        return "";
    }
}
