package com.RobinNotBad.BiliClient.ui;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.text.Layout;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.collection.LruCache;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleCallback;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitor;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.Until;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.MenuActivity;
import com.RobinNotBad.BiliClient.activity.CopyTextActivity;
import com.RobinNotBad.BiliClient.activity.cast.CastRemoteActivity;
import com.RobinNotBad.BiliClient.cast.CastSession;
import com.RobinNotBad.BiliClient.cast.DlnaDevice;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.widget.WheelMenuView;
import com.RobinNotBad.BiliClient.activity.video.local.DownloadListActivity;
import com.RobinNotBad.BiliClient.activity.player.AudioQueueActivity;
import com.RobinNotBad.BiliClient.activity.search.SearchActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingMainActivity;
import com.RobinNotBad.BiliClient.activity.settings.SettingTerminalPlayerActivity;
import com.RobinNotBad.BiliClient.adapter.SettingsAdapter;
import com.RobinNotBad.BiliClient.model.SettingSection;
import com.RobinNotBad.BiliClient.util.VolumeGainPanel;
import com.RobinNotBad.BiliClient.activity.user.favorite.FavoriteFolderListActivity;
import com.RobinNotBad.BiliClient.activity.user.favorite.FavoriteVideoListActivity;
import com.RobinNotBad.BiliClient.activity.video.BangumiActivity;
import com.RobinNotBad.BiliClient.activity.video.BgmSubjectActivity;
import com.RobinNotBad.BiliClient.activity.video.RecommendActivity;
import com.RobinNotBad.BiliClient.activity.video.info.VideoInfoActivity;
import com.RobinNotBad.BiliClient.api.BgmCache;
import com.RobinNotBad.BiliClient.model.AudioQueue;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.model.ContentType;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.Stats;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.util.RoundQookie;
import com.RobinNotBad.BiliClient.util.RotaryScrollHelper;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.lang.reflect.Field;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * 多屏幕 UI 冒烟：只验证页面能启动、根视图可见且未越界、重建后不崩，并收集截图。
 *
 * <p>测试不登录、不写任何业务数据；启动前由 host 脚本写入：
 * setup=true（跳过首次设置）、crash_report_enabled_v2=false、usage_stats_enabled_v2=false，
 * 圆屏设备额外 player_ui_round=true。这里再兜底设置一次，避免 host 注入失败时污染生产上报。
 *
 * <p>为什么用 ActivityScenario 而不是从桌面一路点进去：本仓库入口依赖网络/登录态，
 * 直接启动目标 Activity 才能稳定区分「页面自身布局问题」与「首页网络加载问题」。
 */
@RunWith(AndroidJUnit4.class)
public class UiSmokeTest {

    private Context context;
    private UiDevice device;
    private File shotDir;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
        try {
            device.wakeUp();
        } catch (android.os.RemoteException ignored) {
            // 部分 Wear 镜像不支持唤醒；host 已通过 KEYCODE_WAKEUP/dismiss-keyguard 兜底
        }
        device.waitForIdle(1000);
        // Wear 的 sys.boot_completed 可能早于系统启动遮罩消失，首个用例会被表盘抢走焦点。
        if (context.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_WATCH)) {
            assertTrue("Wear OS 启动画面未消失", device.wait(Until.gone(By.textStartsWith("Starting")), 45000));
        }

        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        boolean round = context.getResources().getConfiguration().isScreenRound();
        String today = new SimpleDateFormat("yyyyMMdd", Locale.CHINA).format(new Date());
        SharedPreferences.Editor edit = prefs.edit()
                .putBoolean("setup", true)
                .putBoolean("crash_report_enabled_v2", false)
                .putBoolean("crash_report_notice_v2", true)
                .putBoolean("crash_report_notice_121", true)
                .putBoolean("tutorial_pager_SearchActivity", false)
                .putBoolean("search_suggestions_enable", false)
                .putBoolean("tutorial_pager_VideoInfoActivity", false)
                .putBoolean("tutorial_pager_BangumiActivity", false)
                .putBoolean("usage_stats_enabled_v2", false)
                //隔离启动弹窗：免责声明/深夜提醒在圆屏深夜时段会压住目标页导致误判不可见，
                //标记已展示 + 关闭深夜提醒，保留各页面自身的可见性验证目标。
                .putBoolean("disclaimer_shown", true)
                .putBoolean("night_reminder_enable", false)
                .putString("usage_stats_last_day", today)
                .putBoolean("player_ui_round", round)
                .putBoolean(SharedPreferencesUtil.TOPBAR_REFRESH_ENABLE, true)
                .putFloat("dpi", 1.0F);
        // 教程是独立 TutorialActivity；不预置已读会让它盖在目标页上，后续页面全部误判不可见。
        for (String tag : new String[]{"recommend", "video", "space", "update_install",
                "search", "message", "dynamic", "dynamic_info", "article"}) {
            edit.putInt("tutorial_ver_" + tag, 999);
        }
        try {
            // 首次进入菜单会因 last_version 为空自动打开 UpdateLogActivity，盖住菜单页。
            String versionName = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
            edit.putString("last_version", versionName);
        } catch (Exception ignored) {
        }
        edit.commit();

shotDir = new File(context.getExternalFilesDir(null), "ui-shots");
        if (!shotDir.exists() && !shotDir.mkdirs()) {
            throw new AssertionError("无法创建截图目录：" + shotDir);
        }
        //下载页会请求存储权限；权限弹窗会把 Activity 压到 STOPPED，ActivityScenario 等到超时。
        //CI 的 host 脚本也会授权，这里再兜底一次，保证本地单跑同样稳。
        grantStoragePermission("android.permission.READ_EXTERNAL_STORAGE");
        grantStoragePermission("android.permission.WRITE_EXTERNAL_STORAGE");
    }

    private void grantStoragePermission(String permission) {
        if (Build.VERSION.SDK_INT < 28) return;
        try {
            InstrumentationRegistry.getInstrumentation().getUiAutomation()
                    .grantRuntimePermission(context.getPackageName(), permission);
        } catch (Throwable ignored) {
            //部分镜像把 WRITE 标成 restricted；授权失败就交给 host 脚本/系统弹窗，不阻断测试
        }
    }

    @After
    public void tearDown() {
        AudioQueue.get().clear();
    }

    @Test(timeout = 240000)
    public void playerMoreSortViaActualSettingsAndDrag() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        PlayerMoreSortTouch.runSettings(inst,1.0f,false);
        PlayerMoreSortTouch.runSettings(inst,1.8f,false);
    }

    @Test(timeout = 240000)
    public void settingsHomeLayoutUsesActualSearchAndTouch() throws Exception {
        SettingsHomeLayoutContract.run(InstrumentationRegistry.getInstrumentation());
    }

    @Test(timeout = 45000)
    public void notificationSettingsOptInViaActualTouch() throws Exception {
        NotificationSettingsDeviceContract.run();
    }

    @Test(timeout = 90000)
    public void crownPagingRespectsTheOwnedListAndInitialLoad() throws Exception {
        CrownPagingContract.run();
    }

    @Test(timeout = 180000)
    public void favoriteSubscriptionCardScrollsAndOpens() throws Exception {
        FavoriteSubscriptionScrollContract.run();
    }

    @Test(timeout = 160000)
    public void watchLaterMenuOptionsAreReachable() throws Exception {
        WatchLaterMenuContract.standard(InstrumentationRegistry.getInstrumentation(), false);
    }

    @Test(timeout = 240000)
    public void watchLaterMenuRetiresOnlyRemovedItem() throws Exception {
        WatchLaterMenuContract.standard(InstrumentationRegistry.getInstrumentation(), true);
    }

    @Test(timeout = 60000)
    public void honestCommentCountOnNormalPaging() throws Exception {
        ReplyLoadedCountContract.run();
    }

    @Test(timeout = 100000)
    public void commentPreferenceSwitchesAreRealAndIndependent() throws Exception {
        ReplyPreferencesDeviceContract.settings();
    }

    @Test(timeout = 180000)
    public void legacyCommentPagingUsesSelectedGenerationAndStopsOnDenial() throws Exception {
        ReplyPreferencesDeviceContract.paging();
    }

    @Test(timeout = 60000)
    public void commentReadDenialStopsAlternateRequests() throws Exception {
        ReplyReadDenialContract.run();
    }

    @Test(timeout = 45000)
    public void switchingEpisodeNeverWritesToPreviousCommentTarget() throws Exception {
        ReplyEpisodeTargetContract.run();
    }

    @Test(timeout = 45000)
    public void replyComposerEntryByTouch() throws Exception {
        ReplyComposerTouchContract.run();
    }

    // The standard offline fixture explicitly selects UiSmokeTest. Keep the two actual
    // surfaces visible as separate XML verdicts instead of accepting a screenshot alone.
    @Test(timeout = 60000)
    public void legacyMenuRefreshesAccountOwnedBadges() throws Exception {
        MenuBadgeRefreshTest.verifyOpenMenu(false);
    }

    @Test(timeout = 60000)
    public void defaultGridRefreshesAccountOwnedBadges() throws Exception {
        MenuBadgeRefreshTest.verifyOpenMenu(true);
    }

    @Test(timeout = 180000)
    public void menuPage() {
        smokePage("menu", MenuActivity.class, new Intent(context, MenuActivity.class));
    }

    @Test(timeout = 30000)
    public void crownDispatchKeepsEditorFocusAndScrollsCopyPage() {
        final String rotaryKey = "ui_rotatory_enable";
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        boolean hadSetting = prefs.contains(rotaryKey);
        boolean oldValue = prefs.getBoolean(rotaryKey, true);
        assertTrue(prefs.edit().putBoolean(rotaryKey, true).commit());
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 100; i++) text.append("离线表冠测试 ").append(i).append('\n');
        Intent intent = new Intent(context, CopyTextActivity.class).putExtra("content", text.toString());
        try (ActivityScenario<CopyTextActivity> scenario = ActivityScenario.launch(intent)) {
            scenario.onActivity(activity -> {
                EditText editor = activity.findViewById(R.id.content);
                assertNotNull(editor);
                View current = editor;
                while (current != null && !(current instanceof ScrollView)) {
                    current = current.getParent() instanceof View ? (View) current.getParent() : null;
                }
                assertNotNull("copy editor must be inside the page's ScrollView", current);
                ScrollView page = (ScrollView) current;
                assertTrue("multiline editor focus", editor.requestFocus());
                editor.setSelection(0);
                page.scrollTo(0, 0);
                assertTrue("copy page must have vertically overflowing content",
                        page.canScrollVertically(1));
                MotionEvent rotary = copyScrollEvent(InputDevice.SOURCE_ROTARY_ENCODER,
                        MotionEvent.AXIS_SCROLL, -1f);
                MotionEvent mouse = copyScrollEvent(InputDevice.SOURCE_MOUSE,
                        MotionEvent.AXIS_VSCROLL, -1f);
                try {
                    assertTrue("real Activity rotary dispatch", activity.dispatchGenericMotionEvent(rotary));
                    assertTrue("crown moved the outer copy page", page.getScrollY() > 0);
                    assertTrue("the editor kept its focus", editor.isFocused());
                    assertTrue("anonymous mouse wheel is not a crown",
                            !RotaryScrollHelper.isRotaryScroll(mouse));
                    EditText number = activity.findViewById(R.id.begin_index);
                    assertNotNull(number);
                    assertTrue("single-line number field focus", number.requestFocus());
                    activity.dispatchGenericMotionEvent(rotary);
                    assertTrue("system dispatch kept the number field focused", number.isFocused());
                    assertTrue(prefs.edit().putBoolean(rotaryKey, false).commit());
                    activity.dispatchGenericMotionEvent(mouse);
                    activity.dispatchGenericMotionEvent(rotary);
                    assertTrue("disabled setting didn't crash or move focus", number.isFocused());
                } finally {
                    rotary.recycle();
                    mouse.recycle();
                }
            });
        } finally {
            SharedPreferences.Editor undo = prefs.edit();
            if (hadSetting) undo.putBoolean(rotaryKey, oldValue);
            else undo.remove(rotaryKey);
            undo.commit();
        }
    }

    @Test(timeout = 45000)
    public void settingsCrownAdjustsOnlyFocusedSoftwareGain() {
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        String gain = VolumeGainPanel.KEY, rotary = "ui_rotatory_enable";
        String sensitivity = SharedPreferencesUtil.ROTARY_SENSITIVITY, other = "player_swipe_seek_scale";
        Map<String, ?> before = prefs.getAll();
        try {
            assertTrue(prefs.edit().putBoolean(rotary, true).putInt(sensitivity, 100)
                    .putFloat(gain, 41.5f).putFloat(other, 1f).commit());
            Intent intent = new Intent(context, SettingTerminalPlayerActivity.class)
                    .putExtra("settings_group", "音量与音频");
            try (ActivityScenario<SettingTerminalPlayerActivity> page = ActivityScenario.launch(intent)) {
                assertTrue(device.wait(Until.hasObject(By.res(context.getResources()
                        .getResourceName(R.id.setting_input_edittext))), 8000));
                page.onActivity(activity -> {
                    RecyclerView list = activity.findViewById(R.id.recyclerView);
                    RecyclerView.ViewHolder row = list.findViewHolderForAdapterPosition(0);
                    assertTrue(row instanceof SettingsAdapter.InputHolder);
                    EditText input = row.itemView.findViewById(R.id.setting_input_edittext);
                    assertTrue(input.requestFocus());
                    android.media.AudioManager audio = (android.media.AudioManager)
                            activity.getSystemService(Context.AUDIO_SERVICE);
                    assertNotNull(audio);
                    int systemLevel = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
                    assertEquals("initial focused gain", "41.5", input.getText().toString());
                    assertEquals(.415f, VolumeGainPanel.currentGain(), 0.00001f);
                    gainScroll(activity, 1f);
                    assertEquals("one focused crown step should preserve the fraction", "42.5", input.getText().toString());
                    assertEquals(.425f, VolumeGainPanel.currentGain(), 0.00001f);
                    gainScroll(activity, -.5f);
                    assertEquals(42.5f, prefs.getFloat(gain, -1f), 0f);
                    assertTrue(((View) input.getParent()).requestFocus());
                    assertTrue(!input.isFocused());
                    gainScroll(activity, 1f); // ordinary list scroll must not edit an unfocused row
                    assertEquals(42.5f, prefs.getFloat(gain, -1f), 0f);
                    assertTrue(input.requestFocus());
                    gainScroll(activity, -.5f); // pre-blur half-step must not carry over
                    assertEquals(42.5f, prefs.getFloat(gain, -1f), 0f);
                    gainScroll(activity, -.5f);
                    assertEquals(41.5f, prefs.getFloat(gain, -1f), 0f);
                    input.setText(""); // do not overwrite a partially edited value
                    gainScroll(activity, 1f);
                    assertEquals("", input.getText().toString());
                    assertEquals(41.5f, prefs.getFloat(gain, -1f), 0f);
                    input.setText("99");
                    gainScroll(activity, 1f);
                    gainScroll(activity, 1f);
                    assertEquals(100f, prefs.getFloat(gain, -1f), 0f);
                    input.setText("1");
                    gainScroll(activity, -1f);
                    gainScroll(activity, -1f);
                    assertEquals(0f, prefs.getFloat(gain, -1f), 0f);
                    prefs.edit().putBoolean(rotary, false).apply();
                    gainScroll(activity, 1f);
                    assertEquals(0f, prefs.getFloat(gain, -1f), 0f);
                    prefs.edit().putBoolean(rotary, true).apply();
                    gainScroll(activity, .5f); // partial step before rebinding must be discarded
                    assertEquals(0f, prefs.getFloat(gain, -1f), 0f);
                    // Rebind the actual row, as the adapter does when reusing it for a numeric preference.
                    ((SettingsAdapter.InputHolder) row).bind(new SettingSection(
                            "input_float", "横滑调进度灵敏度", other, "", "1.0"));
                    gainScroll(activity, 1f);
                    assertEquals(1f, prefs.getFloat(other, -1f), 0f);
                    assertEquals(0f, prefs.getFloat(gain, -1f), 0f);
                    ((SettingsAdapter.InputHolder) row).bind(new SettingSection(
                            "input_float", "软件音量增益", gain, "", "100"));
                    assertTrue(input.requestFocus());
                    gainScroll(activity, .5f);
                    assertEquals(0f, prefs.getFloat(gain, -1f), 0f);
                    gainScroll(activity, .5f);
                    assertEquals(1f, prefs.getFloat(gain, -1f), 0f);
                    assertEquals(systemLevel, audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC));
                });
            }
        } finally {
            SharedPreferences.Editor restore = prefs.edit();
            for (String k : new String[]{gain, rotary, sensitivity, other}) {
                Object v = before.get(k);
                if (v == null) restore.remove(k);
                else if (v instanceof Boolean) restore.putBoolean(k, (Boolean) v);
                else if (v instanceof Integer) restore.putInt(k, (Integer) v);
                else if (v instanceof Float) restore.putFloat(k, (Float) v);
                else throw new AssertionError("unexpected preference type: " + k);
            }
            assertTrue(restore.commit());
        }
    }

    private static void gainScroll(Activity activity, float delta) {
        MotionEvent event = copyScrollEvent(InputDevice.SOURCE_ROTARY_ENCODER, MotionEvent.AXIS_SCROLL, delta);
        try {
            activity.dispatchGenericMotionEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static MotionEvent copyScrollEvent(int source, int axis, float delta) {
        MotionEvent.PointerProperties props = new MotionEvent.PointerProperties();
        props.id = 0;
        props.toolType = MotionEvent.TOOL_TYPE_UNKNOWN;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.setAxisValue(axis, delta);
        long now = SystemClock.uptimeMillis();
        return MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[]{props}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1f, 1f, 0, 0, source, 0);
    }

    /** A real Android window with test-only playback callbacks. No live session/media needed. */
    @Test(timeout = 70000)
    public void qookieHudTextAndPlayCoordinate() throws Exception {
        java.util.concurrent.atomic.AtomicInteger play = new java.util.concurrent.atomic.AtomicInteger();
        List<String> actions = java.util.Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean locked = new AtomicBoolean();
        com.RobinNotBad.BiliClient.activity.player.QookieHudView[] hud =
                new com.RobinNotBad.BiliClient.activity.player.QookieHudView[1];
        Class<com.RobinNotBad.BiliClient.activity.settings.PlayerLayoutEditorActivity> activityClass =
                com.RobinNotBad.BiliClient.activity.settings.PlayerLayoutEditorActivity.class;
        try (ActivityScenario<com.RobinNotBad.BiliClient.activity.settings.PlayerLayoutEditorActivity> scenario =
                     ActivityScenario.launch(activityClass)) {
            scenario.onActivity(activity -> {
                android.widget.FrameLayout host = new android.widget.FrameLayout(activity);
                hud[0] = new com.RobinNotBad.BiliClient.activity.player.QookieHudView(activity);
                hud[0].setActions((com.RobinNotBad.BiliClient.activity.player.QookieHudView.QookieActions)
                        java.lang.reflect.Proxy.newProxyInstance(
                                com.RobinNotBad.BiliClient.activity.player.QookieHudView.QookieActions.class.getClassLoader(),
                                new Class<?>[]{com.RobinNotBad.BiliClient.activity.player.QookieHudView.QookieActions.class},
                                (proxy, method, args) -> {
                                    String name = method.getName();
                                    if ("qookiePlayPause".equals(name)) play.incrementAndGet();
                                    if (!"qookieScrollActive".equals(name)) actions.add(name);
                                    if ("qookieToggleLock".equals(name)) {
                                        locked.set(!locked.get());
                                        hud[0].setLocked(locked.get());
                                    }
                                    return null;
                                }));
                hud[0].setOrbitUnits(148f);
                hud[0].setOnlineShown(true);
                hud[0].setProgressText("01:24:35/12:34:56");
                hud[0].setOnline("123456\n正在观看");
                hud[0].setProgress(30000, 60000);
                host.addView(hud[0], new android.widget.FrameLayout.LayoutParams(-1, -1));
                activity.setContentView(host);
            });
            Field playField = com.RobinNotBad.BiliClient.activity.player.QookieHudView.class.getDeclaredField("btnPlay");
            playField.setAccessible(true);
            int[] point = new int[2];
            AtomicBoolean ready = new AtomicBoolean();
            long deadline = SystemClock.uptimeMillis() + 8000;
            while (!ready.get() && SystemClock.uptimeMillis() < deadline) {
                wake();
                scenario.onActivity(activity -> {
                    if (!activity.hasWindowFocus() || hud[0].getWidth() == 0) return;
                    try {
                        QookieGeometryEvidence.assertHud(hud[0]);
                        View button = (View) playField.get(hud[0]);
                        safeQookiePoint(hud[0], button, point);
                        ready.set(true);
                    } catch (Exception e) { throw new AssertionError(e); }
                });
                if (!ready.get()) SystemClock.sleep(100);
            }
            assertTrue("HUD not rendered in a focused window", ready.get());
            capture("qookie-hud-two-line");
            assertTrue(device.click(point[0], point[1]));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals("the displayed play button must receive exactly its own action", 1, play.get());
            Field lockField = hud[0].getClass().getDeclaredField("btnLock"); lockField.setAccessible(true);
            Field slotsField = hud[0].getClass().getDeclaredField("moreSlots"); slotsField.setAccessible(true);
            for (int side = 0; side <= 1; side++) {
                final int actualSide = side;
                scenario.onActivity(activity -> { hud[0].setMoreSide(actualSide); hud[0].setMoreOpened(true); });
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                device.waitForIdle(1000);
                int[] slotPoint = new int[2], lockPoint = new int[2];
                scenario.onActivity(activity -> {
                    try {
                        View lock = (View) lockField.get(hud[0]);
                        View[] slots = (View[]) slotsField.get(hud[0]);
                        View first = null;
                        for (View slot : slots) if (slot.getVisibility()==View.VISIBLE && Integer.valueOf(0).equals(slot.getTag())) first=slot;
                        assertNotNull("first More action must be exposed",first);
                        safeQookiePoint(hud[0],first,slotPoint);
                        safeQookiePoint(hud[0],lock,lockPoint);
                        int[] origin=new int[2];hud[0].getLocationOnScreen(origin);
                        float center=origin[0]+hud[0].getWidth()/2f;
                        assertTrue("More side did not mirror",actualSide==1?slotPoint[0]<center:slotPoint[0]>center);
                        assertTrue("canonical lock must be on the unused side",actualSide==1?lockPoint[0]>center:lockPoint[0]<center);
                    } catch (Exception ex) { throw new AssertionError(ex); }
                });
                capture("qookie-more-side-"+side);
                actions.clear();assertTrue(device.click(slotPoint[0],slotPoint[1]));
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                assertEquals(java.util.Collections.singletonList("qookieShowInfo"),new ArrayList<>(actions));
                if (side==1) {
                    actions.clear();assertTrue(device.click(lockPoint[0],lockPoint[1]));
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                    assertEquals(java.util.Collections.singletonList("qookieToggleLock"),new ArrayList<>(actions));
                    assertTrue(locked.get());
                    scenario.onActivity(activity -> {
                        assertTrue(!hud[0].isMoreOpened()&&!hud[0].onCrownScroll(1));
                    });
                    actions.clear();assertTrue(device.click(slotPoint[0],slotPoint[1]));
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                    assertTrue("old menu target not allowed while locked",actions.isEmpty());
                    scenario.onActivity(activity -> hud[0].peekLockButton());
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                    actions.clear();assertTrue(device.click(lockPoint[0],lockPoint[1]));
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                    assertEquals(java.util.Collections.singletonList("qookieToggleLock"),new ArrayList<>(actions));
                    assertTrue(!locked.get());
                }
            }
            // Regression: custom lock in -142° slot used to mirror exactly onto plusTop(-38°).
            scenario.onActivity(activity -> {
                hud[0].setMoreOpened(false);
                hud[0].setButtonOrder("lock,plusTop,menu,volAdd,play,volCut,plusBottom,back");
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();device.waitForIdle(1000);
            int[] reordered=new int[2],neighbor=new int[2];
            scenario.onActivity(activity -> {
                try {
                    Field topField=hud[0].getClass().getDeclaredField("btnPlusTop");topField.setAccessible(true);
                    safeQookiePoint(hud[0],(View)lockField.get(hud[0]),reordered);
                    safeQookiePoint(hud[0],(View)topField.get(hud[0]),neighbor);
                    assertTrue(reordered[0]!=neighbor[0]&&Math.abs(reordered[0]-neighbor[0])>hud[0].getWidth()/4);
                }catch(Exception ex){throw new AssertionError(ex);}
            });
            capture("qookie-reordered-lock");
            actions.clear();assertTrue(device.click(neighbor[0],neighbor[1]));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals(java.util.Collections.singletonList("qookieToggleDanmaku"),new ArrayList<>(actions));
            actions.clear();assertTrue(device.click(reordered[0],reordered[1]));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals(java.util.Collections.singletonList("qookieToggleLock"),new ArrayList<>(actions));
            assertTrue(locked.get());
        }
        verifyQookieEditorLockCoordinate();
    }

    private static void safeQookiePoint(View root, View button, int[] point) {
        Rect bounds=new Rect();assertTrue(button.getVisibility()==View.VISIBLE && button.getGlobalVisibleRect(bounds));
        int[] base=new int[2], local=new int[2], origin=new int[2];
        root.getRootView().getLocationOnScreen(base);bounds.offset(base[0],base[1]);
        button.getLocationOnScreen(local);root.getLocationOnScreen(origin);
        point[0]=local[0]+button.getWidth()/2;point[1]=local[1]+button.getHeight()/2;
        assertTrue("physical touch point must be visible",bounds.contains(point[0],point[1]));
        assertTrue("touch is outside the wheel",Math.hypot(point[0]-origin[0]-root.getWidth()/2f,
                point[1]-origin[1]-root.getHeight()/2f)<Math.min(root.getWidth(),root.getHeight())/2f);
    }

    private void verifyQookieEditorLockCoordinate() throws Exception {
        SharedPreferences prefs=context.getSharedPreferences("default",Context.MODE_PRIVATE);
        String orderKey=SharedPreferencesUtil.PLAYER_QOOKIE_BUTTON_ORDER,sideKey=SharedPreferencesUtil.PLAYER_QOOKIE_MORE_SIDE,
                radiusKey=SharedPreferencesUtil.PLAYER_QOOKIE_ORBIT_RADIUS;
        Map<String,?> old=prefs.getAll();
        try {
            for (int slot : new int[]{7,0}) {
                String order = slot==7?com.RobinNotBad.BiliClient.activity.player.QookieHudView.DEFAULT_BUTTON_ORDER:
                        "lock,plusTop,menu,volAdd,play,volCut,plusBottom,back";
                assertTrue(prefs.edit().putInt(sideKey,1).putFloat(radiusKey,135f).putString(orderKey,order).commit());
                try(ActivityScenario<com.RobinNotBad.BiliClient.activity.settings.QookieLayoutEditorActivity> editor=
                            ActivityScenario.launch(com.RobinNotBad.BiliClient.activity.settings.QookieLayoutEditorActivity.class)) {
                    Field boardField=com.RobinNotBad.BiliClient.activity.settings.PlayerLayoutEditorActivity.class.getDeclaredField("board");
                    Field selectedField=com.RobinNotBad.BiliClient.activity.settings.PlayerLayoutEditorActivity.class.getDeclaredField("selected");
                    boardField.setAccessible(true);selectedField.setAccessible(true);
                    int[] tap=new int[2];
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync();device.waitForIdle(1000);
                    editor.onActivity(a -> {
                        try {
                            View board=(View)boardField.get(a);int[] origin=new int[2];board.getLocationOnScreen(origin);
                            float orbit=com.RobinNotBad.BiliClient.activity.player.QookieHudView.orbitRadius(135f,Math.min(board.getWidth(),board.getHeight()));
                            float logical=com.RobinNotBad.BiliClient.activity.player.QookieHudView.slotAngle(slot);
                            // Independent expected geometry; do not use production mirror helper to compute the tap.
                            double angle=Math.toRadians(slot==7?0:logical);
                            tap[0]=origin[0]+Math.round(board.getWidth()/2f+(float)Math.cos(angle)*orbit);
                            tap[1]=origin[1]+Math.round(board.getHeight()/2f+(float)Math.sin(angle)*orbit);
                        }catch(Exception ex){throw new AssertionError(ex);}
                    });
                    assertTrue(device.click(tap[0],tap[1]));InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                    editor.onActivity(a->{try{assertEquals(slot,selectedField.getInt(a));}catch(Exception ex){throw new AssertionError(ex);}});
                    capture("qookie-editor-lock-slot-"+slot);
                    assertEquals(order,prefs.getString(orderKey,"")); // selection alone must not save a draft
                }
            }
        } finally {
            SharedPreferences.Editor edit=prefs.edit();
            for(String k:new String[]{orderKey,sideKey,radiusKey}) {
                Object v=old.get(k);if(v instanceof String) edit.putString(k,(String)v);
                else if(v instanceof Integer) edit.putInt(k,(Integer)v);
                else if(v instanceof Float) edit.putFloat(k,(Float)v);else edit.remove(k);
            }
            edit.commit();
        }
    }

    /** The standard-menu fixture leaves the wheel disabled. Exercise a new theme selection separately. */
    @Test(timeout = 180000)
    public void qookieMenuPagesAndOpensSettingsOnRoundOnly() throws Exception {
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        Map<String, ?> before = prefs.getAll();
        boolean round = context.getResources().getConfiguration().isScreenRound();
        String name = round ? "qookie-wheel" : "qookie-square-menu";
        String[] fixtureKeys = {
                SharedPreferencesUtil.QOOKIE_MENU_ENABLE, SharedPreferencesUtil.QOOKIE_MENU_STYLE,
                SharedPreferencesUtil.QOOKIE_MENU_SHOW_LABELS, SharedPreferencesUtil.QOOKIE_MENU_LABEL_RADIUS,
                SharedPreferencesUtil.QOOKIE_MENU_BUTTON_RING, SharedPreferencesUtil.QOOKIE_MENU_LABEL_SP,
                SharedPreferencesUtil.QOOKIE_PM_COMPOSE_ENABLE, SharedPreferencesUtil.PLAYER_UI_STYLE,
                SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, SharedPreferencesUtil.NEW_UI_DESIGN,
                ScreenProfile.KEY_ROUND_ENABLED, ScreenProfile.KEY_MODE, SharedPreferencesUtil.MENU_SORT,
                SharedPreferencesUtil.UPDATE_LOG_SEEN_CODE, SharedPreferencesUtil.mid, "menu_popular", "menu_hotsearch", "menu_short_video", "menu_bangumi"
        };
        try {
            // Guest login occupies index 0; Settings is first on page 2, after five public pages.
            //主题总许可与菜单样式分开写：setStyle 只管播放器样式，不再顺带写许可位。
            assertTrue(prefs.edit().putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, true)
                    .putBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, true)
                    .putInt(SharedPreferencesUtil.QOOKIE_MENU_STYLE, 0)
                    .putBoolean(SharedPreferencesUtil.QOOKIE_MENU_SHOW_LABELS, true)
                    .putFloat(SharedPreferencesUtil.QOOKIE_MENU_LABEL_RADIUS, 8f)
                    .putFloat(SharedPreferencesUtil.QOOKIE_MENU_BUTTON_RING, 113f)
                    .putFloat(SharedPreferencesUtil.QOOKIE_MENU_LABEL_SP, 18f)
                    .putBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true)
                    .putBoolean(ScreenProfile.KEY_ROUND_ENABLED, true)
                    .putString(ScreenProfile.KEY_MODE, ScreenProfile.MODE_NAME_AUTO)
                    .putInt(SharedPreferencesUtil.UPDATE_LOG_SEEN_CODE, Integer.MAX_VALUE)
                    .putLong(SharedPreferencesUtil.mid, 0)
                    .putString(SharedPreferencesUtil.MENU_SORT,
                            "recommend;popular;hotsearch;short_video;bangumi;settings;search;local")
                    .putBoolean("menu_popular", true).putBoolean("menu_hotsearch", true)
                    .putBoolean("menu_short_video", true).putBoolean("menu_bangumi", true)
                    .commit());
            RoundQookie.setStyle(prefs, 2);
            //主题总开关只作许可；菜单样式由用户在设置页主动开启（此处显式打开）。
            assertTrue("主题许可 + 主动开启菜单样式后应启用轮盘",
                    prefs.getBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, false));
            Intent intent = new Intent(context, MenuActivity.class);
            //新语义：非圆屏也能用轮盘，不再按 round 分流，统一验证轮盘交互。
            try (ActivityScenario<MenuActivity> scenario = ActivityScenario.launch(intent)) {
                Field page = MenuActivity.class.getDeclaredField("wheelPage");
                page.setAccessible(true);
                int[] target = new int[2];
                int[] next = new int[2];
                int[] prev = new int[2];
                long deadline = SystemClock.uptimeMillis() + 8000;
                AtomicBoolean ready = new AtomicBoolean();
                while (!ready.get() && SystemClock.uptimeMillis() < deadline) {
                    wake();
                    scenario.onActivity(activity -> {
                        WheelMenuView wheel = findWheel(activity.getWindow().getDecorView());
                        if (wheel == null || !wheel.isShown() || wheel.getWidth() <= 0
                                || wheel.getHeight() <= 0 || wheel.getScaleX() < .995f) return;
                        assertTrue("轮盘启用后不显示普通菜单", !activity.findViewById(R.id.menu_grid).isShown());
                        assertTrue("全屏轮盘不显示原顶栏", !activity.findViewById(R.id.top).isShown());
                        wheelSlotCenter(wheel, 4, next);
                        wheelSlotCenter(wheel, 0, prev);
                        wheelSlotCenter(wheel, 1, target);
                        ready.set(true);
                    });
                    if (!ready.get()) SystemClock.sleep(100);
                }
                assertTrue("圆屏 Qookie 轮盘未就绪", ready.get());
                assertWheelPage(scenario, page, 0);
                awaitMenuFrame(scenario);
                capture(name + "-first");
                scenario.onActivity(activity -> findWheel(activity.getWindow().getDecorView()).setShowLabels(false));
                awaitMenuFrame(scenario);
                capture(name + "-labels-off");
                scenario.onActivity(activity -> findWheel(activity.getWindow().getDecorView()).setShowLabels(true));
                assertTrue("无法点击下翻", device.click(next[0], next[1]));
                assertWheelPage(scenario, page, 1);
                awaitMenuFrame(scenario);
                capture(name + "-second");
                assertTrue("无法点击上翻", device.click(prev[0], prev[1]));
                assertWheelPage(scenario, page, 0);
                assertTrue("无法再次下翻", device.click(next[0], next[1]));
                assertWheelPage(scenario, page, 1);
                assertTrue("无法点击第二页设置", device.click(target[0], target[1]));
                ActivityLifecycleMonitor monitor = ActivityLifecycleMonitorRegistry.getInstance();
                AtomicBoolean routed = new AtomicBoolean();
                long routeDeadline = SystemClock.uptimeMillis() + 5000;
                while (!routed.get() && SystemClock.uptimeMillis() < routeDeadline) {
                    wake();
                    InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                        for (Activity activity : monitor.getActivitiesInStage(Stage.RESUMED)) {
                            if (activity instanceof SettingMainActivity) {
                                routed.set(true);
                                activity.finish();
                                break;
                            }
                        }
                    });
                    if (!routed.get()) SystemClock.sleep(100);
                }
                assertTrue("轮盘第二页点选未进入设置", routed.get());
            }

            prefs.edit().putBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, false).commit();
            RoundQookie.setStyle(prefs, 2);
            assertTrue("切主题不能覆盖显式关闭",
                    !prefs.getBoolean(SharedPreferencesUtil.QOOKIE_MENU_ENABLE, true));
            if (!round) {
                assertSquareStandardMenu(name + "-disabled");
            } else try (ActivityScenario<MenuActivity> scenario = ActivityScenario.launch(intent)) {
                assertRootVisible(name + "-disabled", scenario, 8000);
                scenario.onActivity(activity -> {
                    assertTrue("关闭轮盘后恢复普通菜单", activity.findViewById(R.id.menu_grid).isShown());
                    assertTrue("关闭轮盘后恢复顶栏", activity.findViewById(R.id.top).isShown());
                });
            }
        } catch (Throwable failure) {
            dumpFailure(name);
            capture(name + "-FAILED");
            throw failure;
        } finally {
            SharedPreferences.Editor edit = prefs.edit();
            for (String key : fixtureKeys) {
                Object value = before.get(key);
                if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
                else if (value instanceof Integer) edit.putInt(key, (Integer) value);
                else if (value instanceof Long) edit.putLong(key, (Long) value);
                else if (value instanceof Float) edit.putFloat(key, (Float) value);
                else if (value instanceof String) edit.putString(key, (String) value);
                else edit.remove(key);
            }
            edit.commit();
        }
    }

    /**
     * Launch the actual square menu without ActivityScenario's intermediate EmptyActivity,
     * which can leave the Wear emulator's Starting window on top of an already resumed menu.
     */
    private void assertSquareStandardMenu(String name) throws InterruptedException {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        ActivityLifecycleMonitor lifecycle = ActivityLifecycleMonitorRegistry.getInstance();
        AtomicReference<Activity> resumed = new AtomicReference<>();
        ActivityLifecycleCallback watch = (activity, stage) -> {
            if (!(activity instanceof MenuActivity)) return;
            if (stage == Stage.RESUMED) resumed.set(activity);
            else if (stage == Stage.PAUSED || stage == Stage.DESTROYED) resumed.compareAndSet(activity, null);
        };
        inst.runOnMainSync(() -> lifecycle.addLifecycleCallback(watch));
        try {
            wake();
            context.startActivity(new Intent(context, MenuActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Activity menu = awaitRenderedFrame(name, resumed, null);
            PageActionRunner actions = renderedPageMainThread(resumed, menu);
            assertRootVisible(name, actions, 8000);
            CountDownLatch rendered = new CountDownLatch(1);
            actions.run(activity -> {
                View decor = activity.getWindow().getDecorView();
                View grid = activity.findViewById(R.id.menu_grid);
                assertTrue("方屏菜单没有使用轮盘", findWheel(decor) == null);
                assertTrue("方屏标准菜单必须真实可见", grid.isShown() && grid.getGlobalVisibleRect(new Rect()));
                assertTrue("方屏标准标题栏必须可见", activity.findViewById(R.id.top).isShown());
                decor.postOnAnimation(() -> decor.postOnAnimation(() -> {
                    if (decor.hasWindowFocus() && grid.isShown()) rendered.countDown();
                }));
            });
            assertTrue("方屏菜单未保持焦点直至绘制", rendered.await(3, TimeUnit.SECONDS));
            capture(name);
        } catch (Throwable t) {
            dumpFailure(name);
            capture(name + "-FAILED");
            throw t;
        } finally {
            inst.runOnMainSync(() -> {
                lifecycle.removeLifecycleCallback(watch);
                Activity current = resumed.get();
                if (current != null) current.finish();
            });
        }
    }

    private void awaitMenuFrame(ActivityScenario<MenuActivity> scenario) throws InterruptedException {
        long deadline = SystemClock.elapsedRealtime() + 5000;
        while (SystemClock.elapsedRealtime() < deadline) {
            wake();
            CountDownLatch frames = new CountDownLatch(1);
            scenario.onActivity(activity -> {
                View decor = activity.getWindow().getDecorView();
                if (decor.hasWindowFocus()) {
                    decor.postOnAnimation(() -> decor.postOnAnimation(() -> {
                        if (decor.hasWindowFocus()) frames.countDown();
                    }));
                }
            });
            if (frames.await(200, TimeUnit.MILLISECONDS)) return;
        }
        throw new AssertionError("菜单窗口未获得焦点或未完成绘制");
    }

    private static WheelMenuView findWheel(View view) {
        if (view instanceof WheelMenuView) return (WheelMenuView) view;
        if (view instanceof ViewGroup) {
            ViewGroup children = (ViewGroup) view;
            for (int i = 0; i < children.getChildCount(); i++) {
                WheelMenuView found = findWheel(children.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void wheelSlotCenter(WheelMenuView wheel, int slot, int[] point) {
        wheel.getLocationOnScreen(point);
        double angle = Math.toRadians(WheelMenuView.START_ANGLE + slot * WheelMenuView.STEP_ANGLE);
        float radius = Math.min(wheel.getWidth(), wheel.getHeight()) * WheelMenuView.MENU_SCALE_BOOST
                * wheel.getButtonRing() / WheelMenuView.DESIGN;
        point[0] += Math.round(wheel.getWidth() / 2f + radius * (float) Math.cos(angle));
        point[1] += Math.round(wheel.getHeight() / 2f + radius * (float) Math.sin(angle));
    }

    private static void assertWheelPage(ActivityScenario<MenuActivity> scenario, Field page, int expected) {
        scenario.onActivity(activity -> {
            try {
                assertTrue("轮盘页码应为 " + expected, page.getInt(activity) == expected);
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        });
    }

    @Test(timeout = 180000)
    public void homeRecommendPage() {
        smokePage("home", RecommendActivity.class, new Intent(context, RecommendActivity.class));
    }

    @Test(timeout = 180000)
    public void bangumiPage() {
        smokeRenderedPage("bangumi", BangumiActivity.class);
    }

    private void smokeRenderedPage(String name, Class<? extends Activity> page) {
        wake();
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        ActivityLifecycleMonitor lifecycle = ActivityLifecycleMonitorRegistry.getInstance();
        AtomicReference<Activity> resumed = new AtomicReference<>();
        ActivityLifecycleCallback watch = (activity, stage) -> {
            if (activity.getClass() != page) return;
            if (stage == Stage.RESUMED) resumed.set(activity);
            else if (stage == Stage.PAUSED || stage == Stage.DESTROYED) resumed.compareAndSet(activity, null);
        };
        instrumentation.runOnMainSync(() -> lifecycle.addLifecycleCallback(watch));
        try {
            // Some Wear runs never deliver startActivitySync's idle signal despite a RESUMED
            // activity. Drive the same rendering and recreation assertions from its lifecycle.
            context.startActivity(new Intent(context, page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Activity first = awaitRenderedFrame(name, resumed, null);
            assertRootVisible(name, renderedPageMainThread(resumed, first), 8000);
            capture(name);
            instrumentation.runOnMainSync(first::recreate);
            Activity second = awaitRenderedFrame(name, resumed, first);
            assertRootVisible(name + "（重建后）", renderedPageMainThread(resumed, second), 8000);
            capture(name + "-recreated");
        } catch (Throwable t) {
            dumpFailure(name);
            capture(name + "-FAILED");
            throw t;
        } finally {
            instrumentation.runOnMainSync(() -> {
                lifecycle.removeLifecycleCallback(watch);
                Activity current = resumed.get();
                if (current != null) current.finish();
            });
        }
    }

    private Activity awaitRenderedFrame(String name, AtomicReference<Activity> resumed, Activity previous) {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        long deadline = SystemClock.uptimeMillis() + 8000;
        AtomicReference<Activity> ready = new AtomicReference<>();
        do {
            wake();
            instrumentation.runOnMainSync(() -> {
                Activity activity = resumed.get();
                if (activity == null || activity == previous) return;
                View decor = activity.getWindow().getDecorView();
                if (decor.hasWindowFocus() && decor.getWidth() > 0 && decor.getHeight() > 0) ready.set(activity);
            });
            if (ready.get() != null) return ready.get();
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError(name + (previous == null ? "没有启动并绘制" : "重建后没有绘制新页面"));
    }

    private interface PageAction { void run(Activity activity); }

    private interface PageActionRunner { void run(PageAction action); }

    private PageActionRunner renderedPageMainThread(AtomicReference<Activity> resumed, Activity expected) {
        return action -> {
            AtomicReference<Throwable> error = new AtomicReference<>();
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                try {
                    assertTrue("测试页面已失去前台", resumed.get() == expected);
                    action.run(expected);
                } catch (Throwable t) {
                    error.set(t);
                }
            });
            if (error.get() != null) throw new AssertionError(error.get());
        };
    }

    @Test(timeout = 180000)
    public void bgmDetailPage() {
        // 固定走应用真实缓存和渲染路径，不让线上 subject=1 的响应抢先关闭待重建页面。
        long fixtureId = 2_000_000_001L;
        String fixtureKey = "subject_" + fixtureId;
        BgmCache.put(fixtureKey, "{\"id\":2000000001,\"name\":\"UI smoke fixture\",\"type\":2}");
        try {
            Intent intent = new Intent(context, BgmSubjectActivity.class);
            intent.putExtra("bgmId", fixtureId);
            smokePage("bgm-detail", BgmSubjectActivity.class, intent);
        } finally {
            BgmCache.remove(fixtureKey);
        }
    }

    @Test(timeout = 180000)
    public void videoDetailPage() throws Exception {
        VideoInfo info = new VideoInfo() {
            @Override public PlayerData toPlayerData(int index) {
                PlayerData data = super.toPlayerData(index);
                data.videoUrl = "https://example.invalid/watch-fixture.mp4";
                data.timeStamp = System.currentTimeMillis();
                return data;
            }
        };
        info.aid = 2_000_000_002L;
        info.bvid = "BV1Fixture01";
        info.epid = -1;
        info.title = "视频详情测试";
        info.description = "";
        info.cover = "";
        info.duration = "04:32";
        info.timeDesc = "";
        info.argueMsg = "";
        info.stats = new Stats();
        info.cids.add(2_000_000_003L);
        info.pagenames.add(info.title);

        Field field = TerminalContext.class.getDeclaredField("contentLruCache");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        LruCache<String, Object> cache = (LruCache<String, Object>) field.get(TerminalContext.getInstance());
        String key = ContentType.Video.getTypeCode() + "_" + info.aid;
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        ActivityLifecycleMonitor monitor = ActivityLifecycleMonitorRegistry.getInstance();
        ActivityLifecycleCallback seed = (activity, stage) -> {
            if (activity instanceof VideoInfoActivity && stage == Stage.PRE_ON_CREATE) cache.put(key, info);
        };
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        String[] keys = {"tags_enable", "related_enable"};
        java.util.Map<String, ?> previous = prefs.getAll();
        SharedPreferences.Editor overrides = prefs.edit();
        for (String pref : keys) overrides.putBoolean(pref, false);
        assertTrue(overrides.commit());
        instrumentation.runOnMainSync(() -> monitor.addLifecycleCallback(seed));
        try {
            Intent intent = new Intent(context, VideoInfoActivity.class).putExtra("aid", info.aid);
            wake();
            try (ActivityScenario<VideoInfoActivity> scenario = ActivityScenario.launch(intent)) {
                try {
                    for (int pass = 0; pass < 2; pass++) {
                        assertTrue("视频详情应从离线样本加载",
                                device.wait(Until.hasObject(By.res(context.getPackageName(), "durationText")
                                        .text(info.duration)), 8000));
                        scenario.onActivity(this::assertVideoDetailHero);
                        assertRootVisible("video-detail", scenario, 8000);
                        capture(pass == 0 ? "video-detail" : "video-detail-recreated");
                        if (pass == 0) scenario.recreate();
                    }
                } catch (Throwable failure) {
                    // Capture the detail page before ActivityScenario returns to the watch face.
                    dumpFailure("video-detail");
                    capture("video-detail-FAILED");
                    throw failure;
                }
            }
        } finally {
            instrumentation.runOnMainSync(() -> monitor.removeLifecycleCallback(seed));
            cache.remove(key);
            SharedPreferences.Editor restore = prefs.edit();
            for (String pref : keys) {
                Object value = previous.get(pref);
                if (value instanceof Boolean) restore.putBoolean(pref, (Boolean) value);
                else restore.remove(pref);
            }
            restore.commit();
        }
    }

    private void assertVideoDetailHero(VideoInfoActivity activity) {
        View cover = activity.findViewById(R.id.img_cover);
        View column = activity.findViewById(R.id.video_detail_column);
        assertNotNull(cover);
        assertNotNull(column);
        if (!ScreenProfile.isRoundUi(activity)) {
            assertTrue("方屏详情封面应保留原可用宽度",
                    cover.getWidth() == column.getWidth() - column.getPaddingLeft() - column.getPaddingRight());
            return;
        }
        View decor = activity.getWindow().getDecorView();
        int cx = decor.getWidth() / 2, cy = decor.getHeight() / 2;
        int radius = Math.min(cx, cy);
        for (int id : new int[]{R.id.img_cover, R.id.durationText, R.id.text_title}) {
            View child = activity.findViewById(id);
            assertNotNull(child);
            Rect rect = new Rect();
            assertTrue("圆屏详情控件应完整显示：" + id,
                    child.getGlobalVisibleRect(rect) && rect.width() == child.getWidth()
                            && rect.height() == child.getHeight()
                            && maxCornerDepth(rect, cx, cy, radius) <= 2f * activity.getResources().getDisplayMetrics().density);
        }
    }

    @Test(timeout = 180000)
    public void searchPage() {
        smokePage("search", new Intent(context, SearchActivity.class), false);
    }

    @Test(timeout = 30000)
    public void searchHeaderKeepsInputReachableAfterTranslatedLayout() throws Exception {
        java.lang.reflect.Method fit = SearchActivity.class.getDeclaredMethod("fitRoundSearchRow");
        fit.setAccessible(true);
        try (ActivityScenario<SearchActivity> scenario = ActivityScenario.launch(SearchActivity.class)) {
            assertRootVisible("search-header-reopen", scenario, 8000);
            assertTrue("Search input did not finish inflating", device.wait(Until.hasObject(
                    By.res(context.getPackageName(), "keywordInput")), 8000));
            device.waitForIdle(1500);
            AtomicReference<Rect> tap = new AtomicReference<>();
            int[] expandedWidth = new int[1];
            scenario.onActivity(activity -> {
                // Wear's stock IME opens a first-use PermissionsActivity after the
                // editor takes focus. Use hardware-key injection in this test window
                // without letting the system IME take over; keep the real tap handler.
                activity.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
                View header = activity.findViewById(R.id.search_header);
                View row = activity.findViewById(R.id.searchbar);
                activity.findViewById(R.id.history_recyclerview).setVisibility(View.GONE);
                activity.findViewById(R.id.clear_history).setVisibility(View.GONE);
                activity.findViewById(R.id.suggestions_recyclerview).setVisibility(View.GONE);
                assertTrue("Search row not laid out", row.getWidth() > 0 && row.getHeight() > 0);
                ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) row.getLayoutParams();
                int expandedInset = margins.leftMargin;
                expandedWidth[0] = row.getWidth();
                // Force the layout callback at the most vulnerable phase. Waiting for a
                // real animation frame to coincide with a relayout makes this test flaky.
                header.setTranslationY(-header.getHeight());
                try {
                    fit.invoke(activity);
                    assertEquals("Mid-animation layout overwrote the expanded circle inset",
                            expandedInset, margins.leftMargin);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                } finally {
                    header.setTranslationY(0);
                }
                activity.onScrolled(256, true);
            });
            awaitSearchHeader(scenario, View.GONE);
            scenario.onActivity(SearchActivity::showHeaderOnPull);
            awaitSearchHeader(scenario, View.VISIBLE);
            scenario.onActivity(activity -> {
                View row = activity.findViewById(R.id.searchbar);
                View input = activity.findViewById(R.id.keywordInput);
                assertEquals("Search row should keep its expanded width", expandedWidth[0], row.getWidth());
                int[] location = new int[2];
                input.getLocationOnScreen(location);
                View submit = activity.findViewById(R.id.search);
                int editableWidth = input.getWidth() - submit.getWidth();
                assertTrue("Submit overlay covers the editable area", editableWidth > 0);
                int x = location[0] + (input.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL
                        ? submit.getWidth() : 0);
                tap.set(new Rect(x, location[1], x + editableWidth, location[1] + input.getHeight()));
            });
            Rect editable = tap.get();
            assertTrue("Could not tap the search input", device.click(editable.centerX(), editable.centerY()));
            assertTrue("Search input did not take focus after expansion", device.wait(Until.hasObject(
                    By.res(context.getPackageName(), "keywordInput").focused(true)), 3000));
            assertTrue("Could not inject a printable key", device.pressKeyCode(android.view.KeyEvent.KEYCODE_A));
            assertTrue("The focused input did not receive the key", device.wait(Until.hasObject(
                    By.res(context.getPackageName(), "keywordInput").text(java.util.regex.Pattern.compile("(?i)a"))), 3000));
        }
    }

    private void awaitSearchHeader(ActivityScenario<SearchActivity> scenario, int visibility) {
        long deadline = SystemClock.elapsedRealtime() + 5000L;
        AtomicBoolean settled = new AtomicBoolean();
        do {
            scenario.onActivity(activity -> {
                View header = activity.findViewById(R.id.search_header);
                settled.set(header.getVisibility() == visibility
                        && (visibility == View.GONE || (Math.abs(header.getTranslationY()) < .01f
                        && !header.isLayoutRequested())));
            });
            if (settled.get()) return;
            SystemClock.sleep(50L);
        } while (SystemClock.elapsedRealtime() < deadline);
        assertTrue("Search header did not settle at visibility " + visibility, settled.get());
    }

    @Test(timeout = 180000)
    public void downloadsPage() {
        smokePage("downloads", DownloadListActivity.class, new Intent(context, DownloadListActivity.class));
    }

    @Test(timeout = 180000)
    public void settingsPage() {
        smokePage("settings", SettingMainActivity.class, new Intent(context, SettingMainActivity.class));
    }

    @Test(timeout = 180000)
    public void audioQueuePage() {
        smokePage("audio-queue", AudioQueueActivity.class, new Intent(context, AudioQueueActivity.class));
    }

    /** 仅注入本地显示数据，保留空控制器，不连接电视。 */
    @Test(timeout = 180000)
    public void castRemotePage() throws Exception {
        CastSession session = CastSession.get();
        Field state = CastSession.class.getDeclaredField("state");
        Field target = CastSession.class.getDeclaredField("device");
        Field title = CastSession.class.getDeclaredField("title");
        state.setAccessible(true);
        target.setAccessible(true);
        title.setAccessible(true);
        assertTrue("需要空闲投屏会话", session.getState() == CastSession.State.IDLE && target.get(session) == null);
        Object oldTitle = title.get(session);
        int seed = SharedPreferencesUtil.getInt(ThemeManager.KEY_SEED, 0);
        DlnaDevice tv = new DlnaDevice();
        tv.friendlyName = "客厅电视";
        try {
            target.set(session, tv);
            title.set(session, "城市漫游 · 沿着江边看日落");
            state.set(session, CastSession.State.PAUSED);
            try (ActivityScenario<Activity> scenario = ActivityScenario.launch(new Intent(context, CastRemoteActivity.class))) {
                assertRootVisible("cast-remote", scenario, 8000);
                scenario.onActivity(activity -> {
                    View play = activity.findViewById(R.id.cast_remote_play);
                    android.widget.ScrollView scroll = (android.widget.ScrollView)
                            activity.findViewById(R.id.cast_remote_content).getParent();
                    View row = (View) play.getParent();
                    View stop = activity.findViewById(R.id.cast_remote_stop);
                    int space = scroll.getHeight() - (stop.getBottom() - row.getTop());
                    scroll.scrollTo(0, row.getTop() - Math.max(0, space / 2));
                    for (int id : new int[]{R.id.cast_remote_back10, R.id.cast_remote_forward10}) {
                        TextView action = activity.findViewById(id);
                        assertTrue("跳转文字被裁切", action.getPaint().measureText(action.getText().toString())
                                <= action.getWidth() - action.getCompoundPaddingLeft() - action.getCompoundPaddingRight());
                    }
                });
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                SystemClock.sleep(400);
                capture("cast-remote");
                scenario.onActivity(activity -> {
                    int before = ThemeManager.getPrimary();
                    ThemeManager.setSeed(0xFF65C8FF);
                    assertTrue("主题色没有变化", ThemeManager.getPrimary() != before);
                    android.widget.ImageButton button = activity.findViewById(R.id.cast_remote_play);
                    android.graphics.drawable.GradientDrawable bg =
                            (android.graphics.drawable.GradientDrawable) button.getBackground();
                    if (Build.VERSION.SDK_INT >= 24) {
                        assertTrue("播放键未跟随主题", bg.getColor().getDefaultColor() == ThemeManager.getPrimary());
                    }
                    assertNotNull("播放图标未着色", button.getColorFilter());
                });
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                SystemClock.sleep(400);
                capture("cast-remote-blue");
            }
        } finally {
            state.set(session, CastSession.State.IDLE);
            target.set(session, null);
            title.set(session, oldTitle);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                if (seed == 0) ThemeManager.resetToDefault();
                else ThemeManager.setSeed(seed);
            });
        }
    }

    @Test(timeout = 180000)
    public void rotationSmoke() throws Exception {
        // 真实手表不支持横竖屏切换，记为 SKIP（报告中可见），手机设备必须通过。
        Assume.assumeFalse("Wear OS 不执行横竖屏测试",
                context.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_WATCH));
        SharedPreferences prefs = context.getSharedPreferences("default", Context.MODE_PRIVATE);
        boolean hadKey = prefs.contains("ui_landscape");
        boolean previous = prefs.getBoolean("ui_landscape", false);
        try {
            prefs.edit().putBoolean("ui_landscape", true).commit();
            device.setOrientationLeft();
            wake();
            SystemClock.sleep(1200);
            Intent intent = new Intent(context, SettingMainActivity.class);
            try (ActivityScenario<Activity> scenario = ActivityScenario.launch(intent)) {
                assertRootVisible("settings-landscape", scenario, 8000);
                assertTrue("设置页未切到横屏", device.getDisplayWidth() > device.getDisplayHeight());
                capture("settings-landscape");
            }
        } catch (Throwable t) {
            capture("settings-landscape-FAILED");
            throw t;
        } finally {
            if (hadKey) prefs.edit().putBoolean("ui_landscape", previous).commit();
            else prefs.edit().remove("ui_landscape").commit();
            try {
                device.setOrientationNatural();
                device.unfreezeRotation();
            } catch (Throwable ignored) {
            }
        }
    }

    @Test(timeout = 180000)
    public void favoriteFolderPage() {
        smokeRenderedPage("favorites", FavoriteFolderListActivity.class);
    }

    /**
     * 收藏夹内容页：搜索在空态仍可用，装入离线数据后要随列表头滚出屏幕，不能压住标题。
     */
    @Test(timeout = 180000)
    public void favoriteVideoPage() {
        Intent intent = new Intent(context, FavoriteVideoListActivity.class);
        intent.putExtra("mid", 0L);
        intent.putExtra("fid", 0L);
        intent.putExtra("name", "默认收藏夹");
        try (ActivityScenario<Activity> scenario = ActivityScenario.launch(intent)) {
            assertRootVisible("favorite-video", scenario, 8000);
            scenario.onActivity(activity -> {
                // 隔离启动时的异步 API 响应，避免它覆盖离线空态或弹出错误提示。
                FavoriteVideoListActivity favorite = (FavoriteVideoListActivity) activity;
                invalidateFavoriteRequest(favorite);
                favorite.setBottom(true);
                favorite.setRefreshing(false);
                favorite.showEmptyView(context.getString(R.string.favorite_search_no_results));
                assertTrue(activity.findViewById(R.id.favoriteSearchEmptyTip).isShown());
                assertTrue(activity.findViewById(R.id.favoriteSearchButton).isShown());
                assertTrue(activity.findViewById(R.id.filterBar).getVisibility() == View.GONE);
                activity.findViewById(R.id.favoriteSearchButton).performClick();
            });
            assertTrue("空态也能打开搜索输入", device.wait(Until.hasObject(
                    By.clazz("android.widget.EditText")), 6000));
            device.pressBack();
            if (device.hasObject(By.clazz("android.widget.EditText"))) device.pressBack();
            assertTrue("搜索弹窗关闭", device.wait(Until.gone(By.clazz("android.widget.EditText")), 6000));

            device.waitForIdle(1500);
            scenario.onActivity(this::injectFakeFavorites);
            // 键盘收起和数据刷新会改变表头锚点，初始定位与回顶都只用触摸。
            device.waitForIdle(1500);
            swipeFavoriteListUntil(scenario, true);
            awaitFavoriteSearchVisibility(scenario, true);
            scenario.onActivity(activity -> {
                assertRoundSafe("favorite-video-header", activity);
                RecyclerView list = activity.findViewById(R.id.recyclerView);
                View search = activity.findViewById(R.id.favoriteSearchButton);
                assertNotNull(search);
                RecyclerView.ViewHolder holder = list.findContainingViewHolder(search);
                assertNotNull("搜索应属于 RecyclerView 头部", holder);
                assertTrue(holder.getAdapterPosition() == 0);
                assertTrue(search.getGlobalVisibleRect(new Rect()));
            });
            capture("favorite-video-header");

            // 用真实触摸验证，避免 LinearLayoutManager 的程序滚动与焦点回填掩盖用户行为。
            swipeFavoriteListUntil(scenario, false);
            awaitFavoriteSearchVisibility(scenario, false);
            scenario.onActivity(activity -> {
                assertTrue(favoriteLayout(activity).findFirstVisibleItemPosition() > 0);
                View search = activity.findViewById(R.id.favoriteSearchButton);
                assertTrue("滚下去以后搜索不能悬在顶部",
                        search == null || !search.getGlobalVisibleRect(new Rect()));
                assertTrue(activity.findViewById(R.id.pageName).isShown());
            });
            swipeFavoriteListUntil(scenario, true);
            awaitFavoriteSearchVisibility(scenario, true);
            scenario.onActivity(activity -> {
                View search = activity.findViewById(R.id.favoriteSearchButton);
                assertNotNull("回到顶部后搜索按钮应恢复", search);
                assertTrue(search.getGlobalVisibleRect(new Rect()));
                RecyclerView list = activity.findViewById(R.id.recyclerView);
                TextView title = activity.findViewById(R.id.pageName);
                assertTrue("收藏夹标题只剩箭头或文字不完整"+titleGeometry(title), "默认收藏夹".contentEquals(title.getText())
                        && title.getLayout().getEllipsisCount(0) == 0
                        && title.getWidth() - title.getCompoundPaddingLeft() - title.getCompoundPaddingRight()
                        >= Math.floor(title.getPaint().measureText(title.getText().toString())));
                assertTrue("必须回到列表上边界，而不是仅滑回半个表头", !list.canScrollVertically(-1));
            });
            capture("favorite-video-header-return");
        } catch (Throwable t) {
            if (!new File(shotDir, "favorite-video-header-FAILED.png").exists()) {
                capture("favorite-video-header-FAILED");
            }
            throw t;
        }
    }

    /** 在列表可见范围内沿屏幕中线拖动（圆屏不碰圆角），不改焦点、布局或滚动位置。 */
    private void swipeFavoriteListUntil(ActivityScenario<Activity> scenario, boolean toTop) {
        int stable = 0;
        int swipes = 0;
        long deadline = SystemClock.uptimeMillis() + 40000;
        int fineDrag = Math.max(1, Math.round(context.getResources().getDisplayMetrics().density * 38));
        while (SystemClock.uptimeMillis() < deadline) {
            AtomicBoolean reached = new AtomicBoolean();
            AtomicBoolean settled = new AtomicBoolean();
            Rect bounds = new Rect();
            int[] returnDrag = {fineDrag};
            scenario.onActivity(activity -> {
                RecyclerView list = activity.findViewById(R.id.recyclerView);
                View search = activity.findViewById(R.id.favoriteSearchButton);
                boolean shown = search != null && search.getGlobalVisibleRect(new Rect());
                int first = favoriteLayout(activity).findFirstVisibleItemPosition();
                boolean searchingForTop = first == 0 && shown && !list.canScrollVertically(-1);
                boolean pastHeader = first > 0 && !shown;
                settled.set(list.getScrollState() == RecyclerView.SCROLL_STATE_IDLE
                        && !list.isComputingLayout() && !list.isLayoutRequested() && !list.isAnimating());
                reached.set(settled.get() && (toTop ? searchingForTop : pastHeader));
                View header = favoriteLayout(activity).findViewByPosition(0);
                android.util.Log.i("FavoriteGesture", "top=" + toTop + " first=" + first
                        + " shown=" + shown + " settled=" + settled.get() + " padding=" + list.getPaddingTop()
                        + " header=" + (header == null ? "none" : header.getTop())
                        + " canUp=" + list.canScrollVertically(-1));
                assertTrue("列表应在屏幕内可触摸", list.getGlobalVisibleRect(bounds));
                if (toTop) {
                    int hiddenHeader = header == null ? -1 : list.getPaddingTop() - header.getTop();
                    returnDrag[0] = favoriteReturnDrag(bounds.height(), fineDrag, first, hiddenHeader);
                }
            });
            if (reached.get()) {
                if (++stable == 3) return;
                SystemClock.sleep(125);
                continue;
            }
            stable = 0;
            // Wait for layout without spending the physical swipe budget.
            if (!settled.get()) {
                SystemClock.sleep(125);
                continue;
            }
            if (swipes >= 32) break;
            int x = bounds.centerX();
            // 方屏上长距离下拉会越过列表起点进入下拉刷新，释放后表头仍偏移数像素。
            // 远离表头时按视口回滑；接近起点后保持短划，避免进入下拉刷新。
            int upper = toTop ? bounds.centerY() : bounds.top + bounds.height() / 5;
            int lower = toTop ? Math.min(bounds.bottom - 2, upper + returnDrag[0])
                    : bounds.bottom - bounds.height() / 6;
            int steps = toTop ? Math.max(8, Math.round(8f * (lower - upper) / fineDrag)) : 55;
            assertTrue("触摸滑动应被系统注入", device.swipe(x, toTop ? upper : lower,
                    x, toTop ? lower : upper, steps));
            swipes++;
            device.waitForIdle(1000);
        }
        capture("favorite-video-header-FAILED");
        throw new AssertionError((toTop ? "真实下滑未稳定到达收藏列表顶部" : "真实上滑未稳定滚出表头")
                + "（已执行 " + swipes + " 次触摸手势）");
    }

    private static int favoriteReturnDrag(int viewportHeight, int fineDrag, int first, int hiddenHeader) {
        if (hiddenHeader < 0 && first > 0) {
            return Math.max(fineDrag, Math.min(viewportHeight / 6, fineDrag * 2));
        }
        return Math.max(fineDrag, Math.min(viewportHeight / 5, hiddenHeader / 2));
    }

    private LinearLayoutManager favoriteLayout(Activity activity) {
        RecyclerView list = activity.findViewById(R.id.recyclerView);
        return (LinearLayoutManager) list.getLayoutManager();
    }

    private void awaitFavoriteSearchVisibility(ActivityScenario<Activity> scenario, boolean visible) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        AtomicBoolean ready = new AtomicBoolean();
        do {
            scenario.onActivity(activity -> {
                View search = activity.findViewById(R.id.favoriteSearchButton);
                boolean shown = search != null && search.getGlobalVisibleRect(new Rect());
                int first = favoriteLayout(activity).findFirstVisibleItemPosition();
                ready.set(visible ? shown && first == 0 : !shown && first > 0);
            });
            if (ready.get()) return;
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        scenario.onActivity(activity -> {
            RecyclerView list = activity.findViewById(R.id.recyclerView);
            View header = favoriteLayout(activity).findViewByPosition(0);
            View search = activity.findViewById(R.id.favoriteSearchButton);
            System.out.println("FAVORITE_HEADER listHeight=" + list.getHeight()
                    + " topPadding=" + list.getPaddingTop()
                    + " first=" + favoriteLayout(activity).findFirstVisibleItemPosition()
                    + " headerTop=" + (header == null ? "detached" : header.getTop())
                    + " searchAttached=" + (search != null && search.isAttachedToWindow()));
        });
        capture("favorite-video-header-FAILED");
        assertTrue(visible ? "列表回顶后搜索必须可见" : "列表滚下去后搜索必须滚出视口", ready.get());
    }

    private void invalidateFavoriteRequest(Activity activity) {
        try {
            Field generation = FavoriteVideoListActivity.class.getDeclaredField("requestGeneration");
            generation.setAccessible(true);
            generation.setInt(activity, generation.getInt(activity) + 1);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("无法隔离网络响应", e);
        }
    }

    /** 测试专用：注入足够多的离线卡片，各种屏幕都能滚出列表头。 */
    private void injectFakeFavorites(Activity activity) {
        if (!(activity instanceof FavoriteVideoListActivity)) return;
        try {
            Field listField = FavoriteVideoListActivity.class.getDeclaredField("videoList");
            listField.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<VideoCard> list = (List<VideoCard>) listField.get(activity);
            Field adapterField = FavoriteVideoListActivity.class.getDeclaredField("videoCardAdapter");
            adapterField.setAccessible(true);
            androidx.recyclerview.widget.RecyclerView.Adapter<?> adapter =
                    (androidx.recyclerview.widget.RecyclerView.Adapter<?>) adapterField.get(activity);
            assertNotNull(list);
            assertNotNull(adapter);
            list.clear();
            for (int i = 1; i <= 14; i++) {
                list.add(new VideoCard("收藏夹滚动测试 " + i,
                        "测试 UP 主", "12.3万", "", 1000 + i, "BV1test00" + i, 1L));
            }
            FavoriteVideoListActivity favorite = (FavoriteVideoListActivity) activity;
            favorite.setBottom(true);
            favorite.setRefreshing(false);
            favorite.hideEmptyView();
            adapter.notifyDataSetChanged();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("无法注入离线收藏测试数据", e);
        }
    }

    private void smokePage(String name, Class<? extends Activity> activityClass, Intent intent) {
        smokePage(name, intent, true);
    }

    private void awaitTitleFocus(String name, ActivityScenario<Activity> scenario) {
        long deadline = SystemClock.elapsedRealtime() + 30000;
        AtomicBoolean focused = new AtomicBoolean();
        do {
            wake();
            if (context.getPackageName().equals(device.getCurrentPackageName())) {
                scenario.onActivity(activity -> {
                    View title = activity.findViewById(R.id.pageName);
                    focused.set(title != null && title.hasWindowFocus() && title.getGlobalVisibleRect(new Rect()));
                });
                if (focused.get()) return;
            }
            SystemClock.sleep(200);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError(name + "：标题未获得窗口焦点，当前前台包 " + device.getCurrentPackageName());
    }

    private void smokePage(String name, Intent intent, boolean recreate) {
        boolean checkBack = "downloads".equals(name) || "audio-queue".equals(name);
        wake();
        try (ActivityScenario<Activity> scenario = ActivityScenario.launch(intent)) {
            // 页面里有 asyncInflate / 网络空态；固定等 1.2s 会误判「根视图不可见」。
            assertRootVisible(name, scenario, 8000);
            if (checkBack) awaitTitleFocus(name, scenario);
            capture(name);

            if (recreate) {
                try {
                    scenario.recreate();
                    assertRootVisible(name + "（重建后）", scenario, 8000);
                    if (checkBack) awaitTitleFocus(name, scenario);
                    capture(name + "-recreated");
                    if (checkBack) {
                        awaitTitleFocus(name, scenario);
                        Rect title = new Rect();
                        scenario.onActivity(activity -> assertTrue(name + "：标题不可点击",
                                activity.findViewById(R.id.pageName).getGlobalVisibleRect(title)));
                        assertTrue(name + "：点击失败", device.click(title.centerX(), title.centerY()));
                        long deadline = SystemClock.elapsedRealtime() + 5000;
                        while (scenario.getState() != androidx.lifecycle.Lifecycle.State.DESTROYED
                                && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(100);
                        assertTrue(name + "：点击标题后页面未退出",
                                scenario.getState() == androidx.lifecycle.Lifecycle.State.DESTROYED);
                    }
                } catch (Throwable t) {
                    dumpFailure(name + "-recreate");
                    throw t;
                }
            }
        } catch (Throwable t) {
            dumpFailure(name);
            capture(name + "-FAILED");
            throw t;
        }
    }

    private void wake() {
        try {
            device.wakeUp();
        } catch (android.os.RemoteException ignored) {
        }
    }

    private void dumpFailure(String name) {
        try {
            device.dumpWindowHierarchy(new File(shotDir, name + "-FAILED.xml"));
            System.out.println("UI_DUMP=" + new File(shotDir, name + "-FAILED.xml").getAbsolutePath());
            System.out.println("UI_CURRENT_PACKAGE=" + device.getCurrentPackageName());
        } catch (Throwable ignored) {
        }
    }

    private void assertRootVisible(String name, ActivityScenario<? extends Activity> scenario, long timeoutMs) {
        assertRootVisible(name, action -> scenario.onActivity(action::run), timeoutMs);
    }

    private void assertRootVisible(String name, PageActionRunner onActivity, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        AtomicBoolean visible = new AtomicBoolean(false);
        AtomicBoolean destroyed = new AtomicBoolean(false);
        while (System.currentTimeMillis() < deadline) {
            // Wear 镜像可能进入 ambient/关屏，isShown 会瞬间变 false；轮询期间持续唤醒。
            wake();
            try {
                onActivity.run(activity -> {
                    // 用 decor content 作为根：部分页面（Wear 菜单/搜索）会隐藏/替换 topbar，
                    // 页面是否真的渲染出来应由 content 判断；页面内的 pageName 另行校验。
                    View root = activity.findViewById(android.R.id.content);
                    TextView pageName = activity.findViewById(R.id.pageName);
                    Rect bounds = new Rect();
                    visible.set(root != null && root.isShown() && root.getGlobalVisibleRect(bounds)
                            && (pageName == null || (pageName.isShown() && pageName.getLayout() != null
                            && !activity.getString(R.string.pagename_loading).contentEquals(pageName.getText()))));
                });
            } catch (Throwable t) {
                destroyed.set(true);
                break;
            }
            if (visible.get()) {
                onActivity.run(activity -> {
                    assertNotNull(name + "：页面未启动（Activity 为空）", activity);
                    View root = activity.findViewById(android.R.id.content);
                    assertNotNull(name + "：根视图缺失（android.R.id.content）", root);
                    Rect rect = new Rect();
                    assertTrue(name + "：根视图没有可见区域", root.getGlobalVisibleRect(rect));
                    assertTrue(name + "：根视图宽度为 0", rect.width() > 0);
                    assertTrue(name + "：根视图高度为 0", rect.height() > 0);
                    assertTrue(name + "：根视图超出屏幕左边界", rect.left >= 0);
                    assertTrue(name + "：根视图超出屏幕右边界", rect.right <= root.getRootView().getWidth());
                    assertTrue(name + "：根视图超出屏幕上边界", rect.top >= 0);
                    assertTrue(name + "：根视图超出屏幕下边界", rect.bottom <= root.getRootView().getHeight());
                    TextView pageName = activity.findViewById(R.id.pageName);
                    if (pageName != null) assertTrue(name + "：pageName 不可见", pageName.isShown());
                    if (activity instanceof DownloadListActivity || activity instanceof VideoInfoActivity) {
                        boolean downloads = activity instanceof DownloadListActivity;
                        View actions = activity.findViewById(downloads ? R.id.download_actions : R.id.home_btn);
                        if (actions != null && actions.isShown()) {
                            Rect label = new Rect(), buttons = new Rect();
                            assertTrue(name + "：标题或操作区不可见", pageName.getGlobalVisibleRect(label)
                                    && actions.getGlobalVisibleRect(buttons));
                            assertTrue(name + "：标题与操作区重叠", !Rect.intersects(label, buttons));
                            if (downloads) assertTrue("下载列表标题被截断"+titleGeometry(pageName),
                                    pageName.getLayout().getEllipsisCount(0) == 0);
                        }
                    }
                    assertRoundSafe(name, activity);
                    if (activity instanceof RecommendActivity) {
                        assertRecommendRefreshControls(activity);
                    }
                });
                return;
            }
            SystemClock.sleep(250);
        }
        if (destroyed.get()) throw new AssertionError(name + "：Activity 在根视图可见前被销毁（检查页面启动参数/服务状态）");
        throw new AssertionError(name + "：根视图或标题在 " + timeoutMs + "ms 内仍不可见");
    }

    /**
     * 圆屏几何门禁：可见文字 / 叶子控件（不可再分的按钮）不得有角落在内接圆外。
     *
     * <p>只做几何判定，容忍 2dp——圆边本身有表圈/抗锯齿；超过 2dp 基本就是肉眼可见的裁切。
     * 容器类（RelativeLayout、RecyclerView、MaterialCardView）不判定，避免把全宽顶栏/卡片背景
     * 当成"出圆"误报；真正影响可读性的是文字和可点击控件。
     */
    private void assertRoundSafe(String name, Activity activity) {
        //判定走 ScreenProfile 而不是裸读 Configuration：强制方屏模式下内容本就铺满全屏，
        //这里若仍按「设备是圆屏」判，会把预期行为误报成出圆（2026-11-27 圆屏模拟器实测）。
        if (!ScreenProfile.isRoundUi(activity)) return;
        View decor = activity.getWindow().getDecorView();
        int screenW = decor.getWidth();
        int screenH = decor.getHeight();
        if (screenW <= 0 || screenH <= 0) return;
        int cx = screenW / 2;
        int cy = screenH / 2;
        int radius = Math.min(screenW, screenH) / 2;
        float tolerance = 2f * activity.getResources().getDisplayMetrics().density;
        ArrayList<String> bad = new ArrayList<>();
        collectRoundBad(decor, activity, cx, cy, radius, tolerance, bad);
        assertTrue(name + "：圆屏出圆（>2dp）：" + bad, bad.isEmpty());

        if (activity instanceof DownloadListActivity) {
            assertRoundActionLabel(activity, R.id.btn_batch);
            View search = activity.findViewById(R.id.download_search);
            assertNotNull("下载列表缺少搜索入口", search);
            assertTrue("圆屏搜索入口不可见", search.isShown());
            assertTrue("搜索与批量操作应复用同一行",
                    activity.findViewById(R.id.btn_batch).getParent() == search.getParent());
        }
    }

    private void assertRecommendRefreshControls(Activity activity) {
        View refresh = activity.findViewById(R.id.btn_refresh);
        assertNotNull("推荐页缺少刷新控件", refresh);
        if (ScreenProfile.isRoundLayoutEnabled(activity)) {
            assertTrue("圆屏推荐页应隐藏易误触的一键刷新", refresh.getVisibility() == View.GONE);
            assertTrue("圆屏推荐页应保留下拉刷新", activity.findViewById(R.id.swipeRefreshLayout).isEnabled());
            assertTrue("圆屏推荐页应保留长按时钟刷新", activity.findViewById(R.id.timeText).isLongClickable());
            assertTrue("圆屏推荐页应支持长按标题栏刷新", activity.findViewById(R.id.top).isLongClickable());
        } else {
            assertTrue("方屏推荐页应显示已开启的一键刷新", refresh.isShown());
        }
    }

    private void assertRoundActionLabel(Activity activity, int actionId) {
        TextView action = activity.findViewById(actionId);
        TextView title = activity.findViewById(R.id.pageName);
        assertNotNull("圆屏顶栏没有操作按钮", action);
        assertNotNull("圆屏顶栏没有标题", title);
        assertTrue("圆屏顶栏操作按钮不可见", action.isShown());
        int[] actionLocation = new int[2], titleLocation = new int[2];
        action.getLocationOnScreen(actionLocation);
        title.getLocationOnScreen(titleLocation);
        assertTrue("操作按钮应完整显示在标题下方",
                actionLocation[1] >= titleLocation[1] + title.getHeight());
        int textWidth = action.getWidth() - action.getCompoundPaddingLeft() - action.getCompoundPaddingRight();
        assertTrue("操作按钮文案被裁切：" + action.getText(),
                textWidth >= Math.ceil(Layout.getDesiredWidth(action.getText(), action.getPaint())));
    }

    private void collectRoundBad(View view, Activity activity, int cx, int cy, int radius,
                                 float tolerance, List<String> out) {
        if (out.size() >= 8 || view.getVisibility() != View.VISIBLE) return;
        //随列表滚动的内容（卡片/头部项）豁免：贴弧滚动是批次 0 定稿设计——容器底部余量
        //移进 RecyclerView 后，卡片"滚动中自然铺进底部弧区、被圆弧逐行裁掉"（见
        //BaseActivity.applyRoundListEdgeToEdge javadoc），出圆是设计内形态而非回归。
        //门禁继续覆盖所有固定件：顶栏、筛选/排序行、空态、Snackbar、弹窗等。
        if (hasRecyclerViewAncestor(view)) return;
        boolean text = view instanceof TextView;
        boolean leafControl = view.isClickable() && !(view instanceof ViewGroup);
        if (text || leafControl) {
            Rect rect = new Rect();
            if (view.getGlobalVisibleRect(rect) && !rect.isEmpty()) {
                View root = view.getRootView();
                //整屏遮罩/根容器（例如教程 scrim）不算"控件出圆"，内容由文字节点自己判定
                boolean fullScreen = rect.width() >= root.getWidth() * 0.98f
                        && rect.height() >= root.getHeight() * 0.98f;
                if (!fullScreen) {
                    float depth = maxCornerDepth(rect, cx, cy, radius);
                    if (depth > tolerance && (activity instanceof MenuActivity
                            || activity instanceof SettingMainActivity
                            || activity instanceof BgmSubjectActivity
                            || activity instanceof VideoInfoActivity)) {
                        depth = depthAfterScroll(view, cx, cy, radius, depth);
                    }
                    if (depth > tolerance) {
                        String id = "";
                        try {
                            id = activity.getResources().getResourceEntryName(view.getId());
                        } catch (Exception ignored) {
                        }
                        float density = activity.getResources().getDisplayMetrics().density;
                        out.add(view.getClass().getSimpleName() + (id.isEmpty() ? "" : "#" + id)
                                + rect.toShortString() + " 出圆 " + Math.round(depth / density) + "dp");
                        return;
                    }
                }
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectRoundBad(group.getChildAt(i), activity, cx, cy, radius, tolerance, out);
                if (out.size() >= 8) return;
            }
        }
    }

    /** 可滚动页面必须实际滚到可读位置，固定件保持原判定。 */
    private static float depthAfterScroll(View view, int cx, int cy, int radius, float original) {
        for (android.view.ViewParent parent = view.getParent(); parent != null; parent = parent.getParent()) {
            if (!(parent instanceof ScrollView) && !(parent instanceof NestedScrollView)) continue;
            View scroll = (View) parent;
            int oldY = scroll.getScrollY();
            int[] location = new int[2];
            view.getLocationOnScreen(location);
            try {
                scroll.scrollBy(0, location[1] + view.getHeight() / 2 - cy);
                Rect rect = new Rect();
                if (!view.getGlobalVisibleRect(rect) || rect.height() != view.getHeight()
                        || rect.width() != view.getWidth()) return original;
                return maxCornerDepth(rect, cx, cy, radius);
            } finally {
                scroll.scrollTo(scroll.getScrollX(), oldY);
            }
        }
        return original;
    }

    private static boolean hasRecyclerViewAncestor(View view) {
        for (View p = view.getParent() instanceof View ? (View) view.getParent() : null;
             p != null;
             p = p.getParent() instanceof View ? (View) p.getParent() : null) {
            if (p instanceof RecyclerView) return true;
        }
        return false;
    }

    /**
     * 测试进程不依赖 App 的 util 类：apk 的 secondary dex 在仪器化进程里不一定可见
     * （实测 test APK 引用 RoundGeometry 会 ClassNotFoundException），这里内联同一套四角判定。
     */
    private static float maxCornerDepth(Rect rect, int cx, int cy, int radius) {
        float max = 0f;
        max = Math.max(max, (float) Math.hypot(rect.left - cx, rect.top - cy));
        max = Math.max(max, (float) Math.hypot(rect.right - cx, rect.top - cy));
        max = Math.max(max, (float) Math.hypot(rect.left - cx, rect.bottom - cy));
        max = Math.max(max, (float) Math.hypot(rect.right - cx, rect.bottom - cy));
        return max - radius;
    }

    /** Fully local values only. The existing title assertions remain unchanged, including
     * complete actual text and no ellipsis; record actual dimensions/density on a failure. */
    private static String titleGeometry(TextView title) {
        android.graphics.Rect r=new android.graphics.Rect();title.getGlobalVisibleRect(r);
        android.text.Layout l=title.getLayout();
        return " density="+title.getResources().getDisplayMetrics().densityDpi
                +" configDensity="+title.getResources().getConfiguration().densityDpi
                +" appDensity="+title.getContext().getApplicationContext().getResources().getDisplayMetrics().densityDpi
                +" width="+title.getWidth()+" padding="+title.getCompoundPaddingLeft()+"/"+title.getCompoundPaddingRight()
                +" textPixels="+title.getPaint().measureText(title.getText().toString())
                +" layoutWidth="+(l==null?-1:l.getWidth())+" ellipsis="+(l==null||l.getLineCount()==0?-1:l.getEllipsisCount(0))
                +" visible="+r+" focus="+title.hasWindowFocus();
    }

    private void capture(String name) {
        File file = new File(shotDir, name + ".png");
        boolean diagnostic = name.endsWith("-FAILED");
        for (int attempt = 0; attempt < 3; attempt++) {
            if (!diagnostic) {
                wake();
                SystemClock.sleep(500);
            }
            if (device.takeScreenshot(file) && (diagnostic || hasVisiblePixels(file))) {
                System.out.println("UI_SCREENSHOT=" + file.getAbsolutePath());
                return;
            }
            if (diagnostic) break;
        }
        System.out.println("UI_SCREENSHOT_FAILED=" + file.getAbsolutePath());
        assertTrue(name + "：连续三次截图失败或全黑", diagnostic);
    }

    private boolean hasVisiblePixels(File file) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 8;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        if (bitmap == null) return false;
        try {
            for (int y = 0; y < bitmap.getHeight(); y++) {
                for (int x = 0; x < bitmap.getWidth(); x++) {
                    if ((bitmap.getPixel(x, y) & 0x00e0e0e0) != 0) return true;
                }
            }
            return false;
        } finally {
            bitmap.recycle();
        }
    }

    @Test(timeout = 60000)
    public void commentEndHintFollowsViewport() throws Exception {
        new EndHintDeviceContract(InstrumentationRegistry.getInstrumentation(), false).run();
    }

    @Test(timeout = 60000)
    public void dynamicEndHintFollowsViewport() throws Exception {
        new EndHintDeviceContract(InstrumentationRegistry.getInstrumentation(), true).run();
    }
}
