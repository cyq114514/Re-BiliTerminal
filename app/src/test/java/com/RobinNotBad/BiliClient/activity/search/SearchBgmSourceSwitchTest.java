package com.RobinNotBad.BiliClient.activity.search;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 番剧搜索页「番剧库补漏」开关的契约。
 *
 * <p>两件事必须钉住：①默认必须是开（等于 2026-11 引入补漏时的历史行为，老用户升级后
 * 不会突然看不到番剧库条目）；②开关就是 {@code search_bgm_source} 这一个布尔键，
 * 关了就是关了（读回来必须为 false，不能被默认值兜回来）。
 *
 * <p>只测静态读值，不实例化 Fragment：{@link SearchBangumiFragment#isBgmMergeEnabled()}
 * 是纯 SP 读，界面侧的互斥显示与即时生效由真机回归覆盖。
 */
@RunWith(RobolectricTestRunner.class)
public class SearchBgmSourceSwitchTest {

    private SharedPreferences sp;
    private SharedPreferences previous;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        sp = context.getSharedPreferences("search_bgm_source_test", Context.MODE_PRIVATE);
        sp.edit().clear().commit();
        previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = sp;
    }

    @After
    public void tearDown() {
        sp.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test
    public void enabledByDefault() {
        assertTrue("番剧库补漏必须默认开启（等于历史行为）", SearchBangumiFragment.isBgmMergeEnabled());
    }

    @Test
    public void switchOffIsPersisted() {
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.SEARCH_BGM_SOURCE, false);
        assertFalse("关掉后必须读回 false", SearchBangumiFragment.isBgmMergeEnabled());

        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.SEARCH_BGM_SOURCE, true);
        assertTrue("再打开必须读回 true", SearchBangumiFragment.isBgmMergeEnabled());
    }
}
