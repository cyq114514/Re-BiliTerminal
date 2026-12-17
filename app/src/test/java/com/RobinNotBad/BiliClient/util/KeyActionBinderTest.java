package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.KeyEvent;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

/**
 * 联动按键的纯逻辑回归：事件消费策略、映射表解析、按键名。
 *
 * <p>重点是 `handle()` 的三条策略，每条都对应一次线上/自查发现的问题：
 * 1. 长按重复事件只消费不执行——否则把键绑成「返回」会一口气退掉好几层，
 *    绑成「退出」会反复走一遍清理流程（本轮修的 P1）；
 * 2. 抬起事件也要吃掉，否则系统会拿 ACTION_UP 走默认行为（音量键仍会调音量）；
 * 3. 未绑定/开关关闭时一律不消费，把按键还给系统。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class KeyActionBinderTest {

    private static final int KEY = KeyEvent.KEYCODE_HEADSETHOOK;

    private SharedPreferences previousPrefs;
    private SharedPreferences prefs;

    @Before
    public void setUp() {
        previousPrefs = SharedPreferencesUtil.sharedPreferences;
        prefs = ApplicationProvider.getApplicationContext()
                .getSharedPreferences("default", Context.MODE_PRIVATE);
        assertTrue(prefs.edit().clear().commit());
        SharedPreferencesUtil.sharedPreferences = prefs;
    }

    @After
    public void tearDown() {
        prefs.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previousPrefs;
    }

    private void enableBinding(boolean enabled) {
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.REFIX_KEY_BINDING_ENABLE, enabled);
    }

    private static KeyEvent event(int action, int repeat) {
        return new KeyEvent(0L, 0L, action, KEY, repeat);
    }

    @Test
    public void repeatDownIsConsumedButDoesNotFireAgain() {
        enableBinding(true);
        KeyActionBinder.bind(KEY, KeyActionBinder.ACTION_MENU);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();

        //第一次按下：消费并真的触发一次跳转
        assertTrue(KeyActionBinder.handle(activity, KEY, event(KeyEvent.ACTION_DOWN, 0)));
        assertNotNull("按下第一下必须触发动作", Shadows.shadowOf(activity).getNextStartedActivity());

        //长按重复：消费（返回 true），但绝不能再触发一次
        assertTrue(KeyActionBinder.handle(activity, KEY, event(KeyEvent.ACTION_DOWN, 1)));
        assertNull("长按重复事件不得再触发动作", Shadows.shadowOf(activity).getNextStartedActivity());
        assertTrue(KeyActionBinder.handle(activity, KEY, event(KeyEvent.ACTION_DOWN, 5)));
        assertNull("持续长按仍在重复事件里，不得触发", Shadows.shadowOf(activity).getNextStartedActivity());
    }

    @Test
    public void upEventIsSwallowed() {
        enableBinding(true);
        KeyActionBinder.bind(KEY, KeyActionBinder.ACTION_MENU);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();

        assertTrue("抬起事件必须消费掉，否则系统会走默认行为",
                KeyActionBinder.handle(activity, KEY, event(KeyEvent.ACTION_UP, 0)));
        assertNull("抬起事件不得触发动作", Shadows.shadowOf(activity).getNextStartedActivity());
    }

    @Test
    public void unboundKeyIsHandedBackToSystem() {
        enableBinding(true);
        KeyActionBinder.bind(KEY, KeyActionBinder.ACTION_MENU);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();

        assertFalse("没绑定的键必须还给系统",
                KeyActionBinder.handle(activity, KeyEvent.KEYCODE_F4, event(KeyEvent.ACTION_DOWN, 0)));
    }

    @Test
    public void disabledSwitchHandsEveryKeyBack() {
        enableBinding(false);
        KeyActionBinder.bind(KEY, KeyActionBinder.ACTION_MENU);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();

        assertFalse("开关关闭时不得拦截任何按键",
                KeyActionBinder.handle(activity, KEY, event(KeyEvent.ACTION_DOWN, 0)));
        assertNull(Shadows.shadowOf(activity).getNextStartedActivity());
    }

    @Test
    public void dirtyMappingRowsAreSkipped() {
        enableBinding(true);
        //第二条键码不是数字（脏数据/旧格式），必须跳过而不是让整张表失效
        SharedPreferencesUtil.putString(SharedPreferencesUtil.REFIX_KEY_BINDING_MAP,
                "av:back;" + KEY + ":menu;" + KeyEvent.KEYCODE_F1 + ":top");

        String desc = KeyActionBinder.describeBindings();
        assertTrue("脏数据应被跳过：" + desc, desc.contains("耳机键 → 打开主菜单"));
        assertTrue("合法行不应被脏数据连累：" + desc, desc.contains("F1 → 返回顶部"));
        //只剩两条合法映射：分隔符「；」出现 1 次
        assertEquals("非法键码行必须丢弃：" + desc, 1, desc.split("；").length - 1);
    }

    @Test
    public void describeKeyUsesReadableNames() {
        assertEquals("音量+", KeyActionBinder.describeKey(KeyEvent.KEYCODE_VOLUME_UP));
        assertEquals("音量-", KeyActionBinder.describeKey(KeyEvent.KEYCODE_VOLUME_DOWN));
        assertEquals("耳机键", KeyActionBinder.describeKey(KeyEvent.KEYCODE_HEADSETHOOK));
        assertEquals("F2", KeyActionBinder.describeKey(KeyEvent.KEYCODE_F2));
        assertEquals("键码 " + KeyEvent.KEYCODE_POWER,
                KeyActionBinder.describeKey(KeyEvent.KEYCODE_POWER));
    }

    @Test
    public void actionListsStayAlignedAndNeverEmpty() {
        String[] labels = KeyActionBinder.actionLabels();
        assertEquals("动作键与动作名必须一一对应", 17, labels.length);
        for (int i = 0; i < labels.length; i++) {
            assertNotNull("动作名不能为 null：" + i, labels[i]);
            assertFalse("动作名不能为空串：" + i, labels[i].isEmpty());
            assertNotNull("动作键不能为 null：" + i, KeyActionBinder.actionKey(i));
        }
        //越界一律退到「返回上一级」，不能返回 null 让设置页崩
        assertEquals(KeyActionBinder.ACTION_BACK, KeyActionBinder.actionKey(-1));
        assertEquals(KeyActionBinder.ACTION_BACK, KeyActionBinder.actionKey(labels.length));
    }

    @Test
    public void mediaPlaybackActionsAreBindable() {
        //耳机/实体键控制视频与音乐：三个媒体动作必须在可选列表里、有可读名称、键位对齐
        String[] labels = KeyActionBinder.actionLabels();
        boolean hasPlay = false, hasNext = false, hasPrev = false;
        for (String label : labels) {
            if ("播放/暂停".equals(label)) hasPlay = true;
            if ("下一集/下一曲".equals(label)) hasNext = true;
            if ("上一集/上一曲".equals(label)) hasPrev = true;
        }
        assertTrue("应有「播放/暂停」动作", hasPlay);
        assertTrue("应有「下一集/下一曲」动作", hasNext);
        assertTrue("应有「上一集/上一曲」动作", hasPrev);

        //label 与 actionKey 按下标一一对应：媒体动作在 11/12/13 位（音量动作在其后 14/15）
        assertEquals(KeyActionBinder.ACTION_PLAY_PAUSE, KeyActionBinder.actionKey(11));
        assertEquals(KeyActionBinder.ACTION_NEXT_TRACK, KeyActionBinder.actionKey(12));
        assertEquals(KeyActionBinder.ACTION_PREV_TRACK, KeyActionBinder.actionKey(13));
        assertEquals(KeyActionBinder.ACTION_VOLUME_UP, KeyActionBinder.actionKey(14));
        assertEquals(KeyActionBinder.ACTION_VOLUME_DOWN, KeyActionBinder.actionKey(15));

        //键→动作映射照样能显示中文描述（含新动作）
        enableBinding(true);
        KeyActionBinder.bind(KEY, KeyActionBinder.ACTION_PLAY_PAUSE);
        assertTrue("描述里应有中文动作名：",
                KeyActionBinder.describeBindings().contains("耳机键 → 播放/暂停"));
    }

    @Test
    public void quickPanelActionIsBindable() {
        //本轮：联动按键可呼出 qookie 快捷入口，动作在列表末尾、有中文名、映射可展示。
        String[] labels = KeyActionBinder.actionLabels();
        boolean hasQuick = false;
        for (String label : labels) {
            if ("快捷入口".equals(label)) hasQuick = true;
        }
        assertTrue("应有「快捷入口」动作", hasQuick);
        assertEquals(KeyActionBinder.ACTION_QUICK_PANEL, KeyActionBinder.actionKey(16));
        assertTrue(KeyActionBinder.quickPanelAction(KeyActionBinder.ACTION_QUICK_PANEL));
        assertFalse(KeyActionBinder.quickPanelAction(KeyActionBinder.ACTION_BACK));

        enableBinding(true);
        KeyActionBinder.bind(KEY, KeyActionBinder.ACTION_QUICK_PANEL);
        assertTrue("描述里应有中文动作名：",
                KeyActionBinder.describeBindings().contains("耳机键 → 快捷入口"));
    }

    @Test
    public void volumeActionsAreBindableAndModeDriven() {
        String[] labels = KeyActionBinder.actionLabels();
        boolean hasUp = false, hasDown = false;
        for (String label : labels) {
            if ("音量+".equals(label)) hasUp = true;
            if ("音量-".equals(label)) hasDown = true;
        }
        assertTrue("应有「音量+」动作", hasUp);
        assertTrue("应有「音量-」动作", hasDown);
        assertTrue(KeyActionBinder.volumeAction(KeyActionBinder.ACTION_VOLUME_UP));
        assertTrue(KeyActionBinder.volumeAction(KeyActionBinder.ACTION_VOLUME_DOWN));
        assertFalse(KeyActionBinder.volumeAction(KeyActionBinder.ACTION_BACK));
        //模式：默认无极，开关打开后为系统
        assertFalse("音量模式默认应为无极", KeyActionBinder.volumeModeIsSystem());
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.REFIX_KEY_BINDING_VOLUME_SYSTEM, true);
        assertTrue("开关打开后应为系统模式", KeyActionBinder.volumeModeIsSystem());
    }

    @Test
    public void oneActionCanBindMultipleKeys() {
        enableBinding(true);
        //同一动作绑多个键：两条不同键码指向同一动作，都保留
        KeyActionBinder.bind(KeyEvent.KEYCODE_HEADSETHOOK, KeyActionBinder.ACTION_PLAY_PAUSE);
        KeyActionBinder.bind(KeyEvent.KEYCODE_CAMERA, KeyActionBinder.ACTION_PLAY_PAUSE);
        String desc = KeyActionBinder.describeBindings();
        assertTrue("耳机键映射应保留：" + desc, desc.contains("耳机键 → 播放/暂停"));
        assertTrue("相机键映射应保留：" + desc, desc.contains("相机键 → 播放/暂停"));
        assertEquals("两条映射分隔符应出现 1 次", 1, desc.split("；").length - 1);
    }

    @Test
    public void systemVolumeModeOnlyHandsRealVolumeKeysBackToSystem() {
        enableBinding(true);
        KeyActionBinder.bind(KEY, KeyActionBinder.ACTION_VOLUME_UP);
        KeyActionBinder.bind(KeyEvent.KEYCODE_VOLUME_UP, KeyActionBinder.ACTION_VOLUME_UP);
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.REFIX_KEY_BINDING_VOLUME_SYSTEM, true);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        //普通实体键绑成音量动作仍应生效：系统模式只放行真正的音量键
        assertTrue("耳机键等普通实体键绑音量动作仍应生效",
                KeyActionBinder.handle(activity, KEY, event(KeyEvent.ACTION_DOWN, 0)));
        assertFalse("真正的音量键才透传给系统",
                KeyActionBinder.handle(activity, KeyEvent.KEYCODE_VOLUME_UP,
                        new KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 0)));
        assertTrue(KeyActionBinder.shouldDeferVolumeKeyToSystem(
                KeyEvent.KEYCODE_VOLUME_DOWN, KeyActionBinder.ACTION_VOLUME_DOWN, true));
        assertFalse(KeyActionBinder.shouldDeferVolumeKeyToSystem(
                KeyEvent.KEYCODE_HEADSETHOOK, KeyActionBinder.ACTION_VOLUME_UP, true));
        assertFalse(KeyActionBinder.shouldDeferVolumeKeyToSystem(
                KeyEvent.KEYCODE_VOLUME_UP, KeyActionBinder.ACTION_BACK, true));
    }

    /** qookie 菜单简称：仅四个菜单项缩短，其余保持全名（不影响排序设置/传统菜单）。 */
    @Test
    public void qookieMenuShortLabels() {
        assertEquals("总排", com.RobinNotBad.BiliClient.activity.MenuActivity.qookieShortLabel("ranking", "全站排行榜"));
        assertEquals("短片", com.RobinNotBad.BiliClient.activity.MenuActivity.qookieShortLabel("short_video", "短视频"));
        assertEquals("必刷", com.RobinNotBad.BiliClient.activity.MenuActivity.qookieShortLabel("precious", "入站必刷"));
        assertEquals("追更", com.RobinNotBad.BiliClient.activity.MenuActivity.qookieShortLabel("follow_videos", "关注投稿"));
        // 其余菜单项不变
        assertEquals("推荐", com.RobinNotBad.BiliClient.activity.MenuActivity.qookieShortLabel("recommend", "推荐"));
        assertEquals("我的", com.RobinNotBad.BiliClient.activity.MenuActivity.qookieShortLabel("myspace", "我的"));
    }

}
