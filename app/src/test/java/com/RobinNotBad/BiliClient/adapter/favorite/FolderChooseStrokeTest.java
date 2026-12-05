package com.RobinNotBad.BiliClient.adapter.favorite;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.theme.UiAlpha;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.card.MaterialCardView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.GraphicsMode;

import java.lang.reflect.Method;
import java.util.ArrayList;

/**
 * 收藏夹选择页描边回归用例。
 *
 * <p>背景（2026-12-05 手表反馈）：收藏成功后，夹子描边不变成主题强调色。
 * 根因之一是 {@link UiAlpha} 把首次见到的描边色缓存在 tag 里；adapter 在点击后
 * 把描边从灰色改成强调色，但没有刷新缓存，下一次 onStart/子项 attach 的 apply
 * 会把强调色还原成旧灰色。
 *
 * <p>这里钉住：选中态切到强调色后，即使 UiAlpha 再次 apply，也不能回到旧描边。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class FolderChooseStrokeTest {

    private static final int ALPHA_PERCENT = 40;

    private SharedPreferences sp;
    private SharedPreferences previous;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        sp = context.getSharedPreferences("folder_choose_stroke_test", Context.MODE_PRIVATE);
        sp.edit().clear().commit();
        previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = sp;
        sp.edit()
                .putInt(SharedPreferencesUtil.UI_PANEL_ALPHA, ALPHA_PERCENT)
                .putInt(SharedPreferencesUtil.UI_CARD_STROKE, 100)
                .putInt(SharedPreferencesUtil.UI_CARD_RADIUS, 10)
                .putInt(SharedPreferencesUtil.UI_CARD_COLOR, 0)
                .commit();
    }

    @After
    public void tearDown() {
        sp.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test
    public void selectedStrokeSurvivesUiAlphaReapply() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        Context themed = new ContextThemeWrapper(context, R.style.Theme_BiliClient);
        View row = LayoutInflater.from(themed).inflate(R.layout.cell_choose, null);
        MaterialCardView card = (MaterialCardView) row;

        //模拟首帧：UiAlpha 先看到未选中的灰色描边并缓存
        card.setStrokeColor(context.getResources().getColor(R.color.gray));
        UiAlpha.apply(card);

        ArrayList<String> names = new ArrayList<>();
        names.add("默认收藏夹");
        ArrayList<Long> ids = new ArrayList<>();
        ids.add(1L);
        ArrayList<Boolean> states = new ArrayList<>();
        states.add(false);
        FolderChooseAdapter adapter = new FolderChooseAdapter(themed, names, ids, states, 1L);

        //模拟请求成功：setCardView(true) 内部会 refreshCard，把强调色重新写入缓存
        Method setCardView = FolderChooseAdapter.class.getDeclaredMethod(
                "setCardView", MaterialCardView.class, boolean.class);
        setCardView.setAccessible(true);
        setCardView.invoke(adapter, card, true);
        assertEquals(UiAlpha.fade(ThemeManager.getPrimary(), ALPHA_PERCENT), card.getStrokeColor());

        //模拟 onStart 再次 apply：不能把强调色还原成 UiAlpha 首次缓存的灰色
        sp.edit().putInt(SharedPreferencesUtil.UI_PANEL_ALPHA, 0).commit();
        UiAlpha.apply(card);
        assertEquals(ThemeManager.getPrimary(), card.getStrokeColor());
    }
}
