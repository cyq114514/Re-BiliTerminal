package com.RobinNotBad.BiliClient.adapter.message;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.PrivateMessage;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.ui.theme.UiAlpha;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.google.android.material.card.MaterialCardView;

import org.json.JSONArray;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;

/**
 * 私信气泡卡片外观的回归用例。
 *
 * <p>背景（2026-12-05 反馈）：进入私信页时部分气泡颜色/透明度不一致，上下滑动、
 * holder 复用后自行恢复，退出重进稳定复现。根因是 {@link UiAlpha} 把首次见到的
 * 卡片底色缓存在 tag 里、幂等 key 又不含底色；adapter 在 bind 里按「自己/对方」
 * 重设底色后，轻则沿用旧缓存，重则整次 apply 被跳过，留下未折算透明度的原始底色。
 *
 * <p>这里钉住两件事：
 * <ol>
 *   <li>新 bind 的气泡在 bind 结束时就已套上全局透明度，不依赖 attach / 滑动时机；</li>
 *   <li>同一个 holder 从「自己」重绑为「对方」时，必须按新底色重新折算，不能沿用旧颜色/旧 alpha。</li>
 * </ol>
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PrivateMsgBubbleStyleTest {

    private static final long SELF_UID = 1001L;
    private static final long OTHER_UID = 2002L;
    /** 与设置页同一个透明度 key：40 = 卡片底保留 60% alpha */
    private static final int ALPHA_PERCENT = 40;

    private SharedPreferences sp;
    private SharedPreferences previous;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        sp = context.getSharedPreferences("private_msg_bubble_style_test", Context.MODE_PRIVATE);
        sp.edit().clear().commit();
        previous = SharedPreferencesUtil.sharedPreferences;
        SharedPreferencesUtil.sharedPreferences = sp;
        sp.edit()
                .putLong(SharedPreferencesUtil.mid, SELF_UID)
                .putInt(SharedPreferencesUtil.UI_PANEL_ALPHA, ALPHA_PERCENT)
                .putInt(SharedPreferencesUtil.UI_CARD_COLOR, 0)
                .commit();
    }

    @After
    public void tearDown() {
        sp.edit().clear().commit();
        SharedPreferencesUtil.sharedPreferences = previous;
    }

    @Test
    public void newBindAlreadyHasGlobalAlpha() throws Exception {
        PrivateMsgAdapter.ViewHolder holder = newHolder();
        PrivateMsgAdapter adapter = newAdapter(holder);

        adapter.onBindViewHolder(holder, 0);

        MaterialCardView card = holder.itemView.findViewById(R.id.msg_type_text_card);
        assertEquals("新绑定的自己气泡必须在 bind 结束时就套用透明度，不能等 attach",
                UiAlpha.fade(ThemeManager.getPrimary(), ALPHA_PERCENT), cardColor(card));
    }

    @Test
    public void rebindUsesNewBaseColorInsteadOfStaleCache() throws Exception {
        PrivateMsgAdapter.ViewHolder holder = newHolder();
        PrivateMsgAdapter adapter = newAdapter(holder);

        adapter.onBindViewHolder(holder, 0);
        MaterialCardView card = holder.itemView.findViewById(R.id.msg_type_text_card);
        //模拟首屏 attach：旧实现靠这一下才套透明度；新实现 bind 内已经做过，幂等跳过
        UiAlpha.apply(card);

        adapter.onBindViewHolder(holder, 1);

        assertEquals("自己 → 对方重绑后必须按对方底色重新折算，不能沿用旧缓存或原始 alpha",
                UiAlpha.fade(ThemeManager.getSurfaceContainerHigh(), ALPHA_PERCENT), cardColor(card));
    }

    @Test
    public void customCardColorPreservesBothThemeBubbleColors() throws Exception {
        int custom = 0x4D336699;
        sp.edit().putInt(SharedPreferencesUtil.UI_CARD_COLOR, custom).commit();

        PrivateMsgAdapter.ViewHolder holder = newHolder();
        PrivateMsgAdapter adapter = newAdapter(holder);
        MaterialCardView card = holder.itemView.findViewById(R.id.msg_type_text_card);

        adapter.onBindViewHolder(holder, 0);
        assertEquals(UiAlpha.fade(ThemeManager.getPrimary(), ALPHA_PERCENT), cardColor(card));
        UiAlpha.apply(card);
        assertEquals(UiAlpha.fade(ThemeManager.getPrimary(), ALPHA_PERCENT), cardColor(card));

        adapter.onBindViewHolder(holder, 1);
        assertEquals(UiAlpha.fade(ThemeManager.getSurfaceContainerHigh(), ALPHA_PERCENT), cardColor(card));
    }

    private PrivateMsgAdapter.ViewHolder newHolder() {
        Context context = ApplicationProvider.getApplicationContext();
        Context themed = new ContextThemeWrapper(context, R.style.Theme_BiliClient);
        View row = LayoutInflater.from(themed).inflate(R.layout.cell_private_msg, null);
        return new PrivateMsgAdapter.ViewHolder(row);
    }

    private PrivateMsgAdapter newAdapter(PrivateMsgAdapter.ViewHolder holder) {
        ArrayList<PrivateMessage> list = new ArrayList<>();
        list.add(systemMessage(SELF_UID));
        list.add(systemMessage(OTHER_UID));
        return new PrivateMsgAdapter(list, new JSONArray(),
                holder.itemView.getContext(), OTHER_UID);
    }

    /** 用 TYPE_SYSTEM 避免 TEXT 分支里的表情替换后台线程，颜色逻辑在类型分支之前已执行 */
    private static PrivateMessage systemMessage(long uid) {
        PrivateMessage msg = new PrivateMessage();
        msg.uid = uid;
        msg.type = PrivateMessage.TYPE_SYSTEM;
        msg.name = "user_" + uid;
        msg.content_array = new JSONArray();
        return msg;
    }

    private static int cardColor(MaterialCardView card) {
        return card.getCardBackgroundColor().getDefaultColor();
    }
}