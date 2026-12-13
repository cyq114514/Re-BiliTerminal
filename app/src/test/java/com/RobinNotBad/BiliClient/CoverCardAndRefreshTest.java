package com.RobinNotBad.BiliClient;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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

/** 测51：封面卡片去 qookie 依赖 + 仅推荐页开关 + 消息页刷新按钮 + ScrollView 屏正中的回归。 */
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
    public void adapterViewTypeFollowsCoverStyle() {
        //测52/P2-3：adapter 必须按封面开关给出不同 viewType，否则 holder 复用会新旧布局混排
        VideoCardAdapter adapter = new VideoCardAdapter(ctx(), new java.util.ArrayList<>());
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.QOOKIE_COVER_CARD_STYLE, false);
        assertEquals("普通样式应为 viewType 0", 0, adapter.getItemViewType(0));
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.QOOKIE_COVER_CARD_STYLE, true);
        assertEquals("封面样式应为 viewType 1", 1, adapter.getItemViewType(0));
    }

    @Test
    public void uiSettingsHasBothCoverSwitches() {
        View root = inflate(R.layout.activity_setting_ui);
        assertNotNull("应有封面样式开关", root.findViewById(R.id.switch_cover_card));
        assertNotNull("应有仅推荐页开关", root.findViewById(R.id.switch_cover_only_recommend));
    }

    @Test
    public void messageLayoutsHaveRefreshChip() {
        assertNotNull("新版消息主页应有刷新 chip",
                inflate(R.layout.activity_message).findViewById(R.id.scroll_refresh_chip));
        assertNotNull("经典消息主页应有刷新 chip",
                inflate(R.layout.activity_message_legacy).findViewById(R.id.scroll_refresh_chip));
    }

    @Test
    public void privateMsgLayoutsHaveNoRefreshChip() {
        //刷新按钮在消息主页，不在私信详情页（测50 加错页，测51 纠正）
        assertNull("qookie 私信页不应有刷新 chip",
                inflate(R.layout.activity_private_msg).findViewById(R.id.scroll_refresh_chip));
        assertNull("经典私信页不应有刷新 chip",
                inflate(R.layout.activity_private_msg_classic).findViewById(R.id.scroll_refresh_chip));
    }

    @Test
    public void scrollViewPagesHaveScrollView() {
        //设置主页与视频简介页用 ScrollView/NestedScrollView（非 RecyclerView），
        //屏正中滚动靠 ScreenCenterScroll.applyScrollView 覆盖，先钉住布局确有该容器。
        assertNotNull("设置主页应有 scrollView",
                inflate(R.layout.activity_setting_main).findViewById(R.id.scrollView));
        assertNotNull("视频简介页应有 scrollView",
                inflate(R.layout.fragment_video_info).findViewById(R.id.scrollView));
    }
}
