package com.RobinNotBad.BiliClient;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.adapter.video.VideoCardAdapter;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** 测50：封面卡片去 qookie 依赖 + 仅推荐页开关 + 私信刷新按钮的回归。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class CoverCardAndRefreshTest {

    private static Context ctx() {
        return ApplicationProvider.getApplicationContext();
    }

    private static View inflate(int layout) {
        return LayoutInflater.from(new ContextThemeWrapper(ctx(), R.style.Theme_BiliClient))
                .inflate(layout, null);
    }

    @After
    public void tearDown() {
        //每个用例后恢复默认，避免污染其它测试
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false);
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.QOOKIE_COVER_CARD_STYLE, false);
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.QOOKIE_COVER_ONLY_RECOMMEND, false);
    }

    @Test
    public void coverStyleNoLongerNeedsQookieTheme() {
        //封面开关开、qookie 主题全局关，仍应启用封面样式（去 qookie 依赖）
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.PLAYER_QOOKIE_GLOBAL_ENABLE, false);
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.QOOKIE_COVER_CARD_STYLE, true);
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.QOOKIE_COVER_ONLY_RECOMMEND, false);
        assertTrue("封面样式不再依赖 qookie 主题", VideoCardAdapter.coverStyleEnabled());
    }

    @Test
    public void onlyRecommendGateNeedsRecommendContext() {
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.QOOKIE_COVER_CARD_STYLE, true);
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.QOOKIE_COVER_ONLY_RECOMMEND, true);
        //未开「仅推荐页」限制外的 context（传 null）时，带 context 的判断应拒绝
        assertFalse("仅推荐页开启时非推荐上下文不启用", VideoCardAdapter.coverStyleEnabled(null));
        //无参方法只看封面开关本身，不受仅推荐页影响（供 holder/旧调用）
        assertTrue(VideoCardAdapter.coverStyleEnabled());
    }

    @Test
    public void uiSettingsHasBothCoverSwitches() {
        View root = inflate(R.layout.activity_setting_ui);
        assertNotNull("应有封面样式开关", root.findViewById(R.id.switch_cover_card));
        assertNotNull("应有仅推荐页开关", root.findViewById(R.id.switch_cover_only_recommend));
    }

    @Test
    public void privateMsgLayoutsHaveRefreshChip() {
        assertNotNull("qookie 私信页应有刷新 chip",
                inflate(R.layout.activity_private_msg).findViewById(R.id.scroll_refresh_chip));
        assertNotNull("经典私信页应有刷新 chip",
                inflate(R.layout.activity_private_msg_classic).findViewById(R.id.scroll_refresh_chip));
    }
}
