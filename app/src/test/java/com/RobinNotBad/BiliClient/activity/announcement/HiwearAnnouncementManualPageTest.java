package com.RobinNotBad.BiliClient.activity.announcement;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.HiwearAnnouncement;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.util.ArrayList;
import java.util.List;

/** 手动公告页：旧公告/无附件公告也有查看原文、点赞与放大缩小按钮，正文契约不变。 */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 33, qualifiers = "w192dp-h320dp-round-xhdpi",
        shadows = HiwearAnnouncementManualPageTest.Offline.class)
public class HiwearAnnouncementManualPageTest {
    @Implements(value = CenterThreadPool.class, isInAndroidSdk = false)
    public static class Offline {
        @Implementation
        protected static void run(Runnable job) {
        }
    }

    private Context previous;
    private SharedPreferences previousPrefs;
    private SharedPreferences prefs;

    @Before
    public void setUp() {
        previous = BiliTerminal.context;
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        Context app = androidx.test.core.app.ApplicationProvider.getApplicationContext();
        BiliTerminal.context = app;
        prefs = app.getSharedPreferences("manual_announcement_page", Context.MODE_PRIVATE);
        SharedPreferencesUtil.sharedPreferences = prefs;
        prefs.edit().clear().putBoolean("setup", true)
                .putBoolean("crash_report_enabled_v2", false)
                .putString("last_version", BuildConfig.VERSION_NAME)
                .putBoolean(SharedPreferencesUtil.ASYNC_INFLATE_ENABLE, false)
                .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, true)
                .putBoolean(SharedPreferencesUtil.SCREEN_CENTER_SCROLL_ENABLE, true)
                .putInt(SharedPreferencesUtil.SCREEN_CENTER_GAP_DP, 40)
                .putBoolean(SharedPreferencesUtil.PAGE_ECHO_TIPS, false).commit();
    }

    @After
    public void tearDown() {
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
        BiliTerminal.context = previous;
    }

    @Test
    public void oldAnnouncementWithoutAttachmentGetsOriginalLikeAndZoomButtons() {
        try (var controller = Robolectric.buildActivity(HiwearAnnouncementActivity.class).setup()) {
            HiwearAnnouncementActivity page = controller.get();
            // 旧公告：只有主题 id，无帖子楼层、无附件、无编号。
            HiwearAnnouncement old = new HiwearAnnouncement();
            old.topicId = 6087L;
            old.formatValid = true;
            old.title = "之前发布的公告";
            old.authorName = "Qcumber100";
            old.scope = "全版本";
            old.body = "之前发布的公告正文";
            List<HiwearAnnouncement> list = new ArrayList<>();
            list.add(old);
            page.renderAnnouncements(list, false);
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            TextView body = page.findViewById(R.id.hiwear_announcement_body);
            String text = body.getText().toString();
            assertTrue(text.contains("公告 · 之前发布的公告"));
            assertTrue(text.contains("论坛作者：Qcumber100"));
            assertTrue(text.contains("之前发布的公告正文"));
            assertEquals("正文不能带可执行链接", 0, body.getUrls().length);

            LinearLayoutProbe controls = controls(page);
            assertNotNull("旧公告也应有「查看原文」", controls.find("查看原文"));
            assertNotNull("旧公告也应有「点赞」", controls.find("点赞"));
            assertNotNull("应有缩小文字按钮", controls.find("缩小文字"));
            assertNotNull("应有放大文字按钮", controls.find("放大文字"));

            float before = body.getTextSize();
            controls.find("放大文字").performClick();
            assertTrue("放大按钮应增大正文字号", body.getTextSize() > before);
            controls.find("缩小文字").performClick();
            assertEquals("缩小后回到原始字号", before, body.getTextSize(), 0.01f);
        }
    }

    @Test
    public void eachAnnouncementGetsItsOwnLikeAndOriginalRow() {
        try (var controller = Robolectric.buildActivity(HiwearAnnouncementActivity.class).setup()) {
            HiwearAnnouncementActivity page = controller.get();
            HiwearAnnouncement first = new HiwearAnnouncement();
            first.topicId = 6087L;
            first.postId = 34807L;
            first.title = "第一条";
            first.authorName = "Qcumber100";
            first.scope = "全版本";
            first.body = "第一条正文";
            HiwearAnnouncement second = new HiwearAnnouncement();
            second.topicId = 6087L;
            second.postId = 34808L;
            second.title = "第二条";
            second.authorName = "Qcumber100";
            second.scope = "全版本";
            second.body = "第二条正文";
            List<HiwearAnnouncement> list = new ArrayList<>();
            list.add(first);
            list.add(second);
            page.renderAnnouncements(list, false);
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            LinearLayoutProbe controls = controls(page);
            assertEquals(2, controls.count("查看原文"));
            assertEquals(2, controls.count("点赞"));
            assertEquals(1, controls.count("缩小文字"));
            assertEquals(1, controls.count("放大文字"));
        }
    }

    @Test
    public void emptyFilteredListKeepsNoControlsVisible() {
        try (var controller = Robolectric.buildActivity(HiwearAnnouncementActivity.class).setup()) {
            HiwearAnnouncementActivity page = controller.get();
            HiwearAnnouncement other = new HiwearAnnouncement();
            other.topicId = 6087L;
            other.title = "不适用版本";
            other.scope = "9.9.9";
            other.body = "正文";
            List<HiwearAnnouncement> list = new ArrayList<>();
            list.add(other);
            page.renderAnnouncements(list, false);
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            TextView body = page.findViewById(R.id.hiwear_announcement_body);
            assertTrue(body.getText().toString().contains("暂无适用于当前版本的公告"));
            assertEquals(View.GONE, page.findViewById(
                    R.id.hiwear_announcement_attachment_actions).getVisibility());
        }
    }

    private static LinearLayoutProbe controls(Activity page) {
        return new LinearLayoutProbe(page.findViewById(
                R.id.hiwear_announcement_attachment_actions));
    }

    private static final class LinearLayoutProbe {
        private final ViewGroup root;

        LinearLayoutProbe(ViewGroup root) {
            this.root = root;
        }

        TextView find(String label) {
            View found = find(root, label);
            return found instanceof TextView ? (TextView) found : null;
        }

        int count(String label) {
            return count(root, label);
        }

        private static View find(View view, String label) {
            if (view instanceof TextView && ((TextView) view).getText().toString().contains(label)) {
                return view;
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    View found = find(group.getChildAt(i), label);
                    if (found != null) return found;
                }
            }
            return null;
        }

        private static int count(View view, String label) {
            int total = 0;
            if (view instanceof TextView && ((TextView) view).getText().toString().contains(label)) {
                total++;
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    total += count(group.getChildAt(i), label);
                }
            }
            return total;
        }
    }
}
