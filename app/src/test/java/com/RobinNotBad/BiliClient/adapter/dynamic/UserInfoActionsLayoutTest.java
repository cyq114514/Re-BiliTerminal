package com.RobinNotBad.BiliClient.adapter.dynamic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.adapter.dynamic.UserDynamicAdapter.UserInfoHolder;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.google.android.material.button.MaterialButton;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 用户主页操作按钮行布局回归。
 *
 * <p>关注独占一行，私信与收藏夹另起一行平分宽度；三者都是 0dp 宽，私信与收藏夹都可能按状态 GONE。
 * 这里钉住：任一种显隐组合下，仍在显示的按钮都拿得到宽度，不会因为 GONE 元素把链断成 0。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class UserInfoActionsLayoutTest {

    private static final int SCREEN_DP = 320;

    @Test
    public void allButtonsKeepWidth() {
        View root = inflate();
        show(root, true, true, true);
        measure(root);

        assertPositiveWidths(root, true, true, true);
    }

    @Test
    public void followOwnsItsRowAndMessageSharesRowWithFavorites() {
        //本轮改动的核心几何：关注独占一行，私信与收藏夹另起一行平分宽度。
        //只断言 measuredWidth>0 钉不住这个关系——三按钮挤回一行时宽度照样>0。
        View root = inflate();
        show(root, true, true, true);
        measure(root);

        int followTop = root.findViewById(R.id.followBtn).getTop();
        int msgTop = root.findViewById(R.id.msgBtn).getTop();
        int favTop = root.findViewById(R.id.favBtn).getTop();

        assertTrue("关注必须独占一行，顶部应高于私信：" + followTop + " vs " + msgTop,
                followTop < msgTop);
        assertTrue("私信与收藏夹必须同行，顶部应一致：" + msgTop + " vs " + favTop,
                Math.abs(msgTop - favTop) <= 1);
    }

    @Test
    public void messageStaysVisibleWhenNotFollowed() {
        //测29：未关注也能私信——setFollowed(false) 不再把 msgBtn 隐藏。
        View root = inflate();
        UserInfoHolder holder = new UserInfoHolder(root);
        holder.setFollowed(false, false);
        assertEquals("未关注时私信按钮应仍显示",
                View.VISIBLE, root.findViewById(R.id.msgBtn).getVisibility());
    }

    @Test
    public void messageAndFavoritesFollowThemePrimary() {
        //测29：关注按钮下方的私信/收藏夹跟随主题强调色（不再写死 bili_pink）。
        View root = inflate();
        UserInfoHolder holder = new UserInfoHolder(root);
        holder.setFollowed(false, false);
        ColorStateList msgTint = ((MaterialButton) root.findViewById(R.id.msgBtn)).getBackgroundTintList();
        ColorStateList favTint = ((MaterialButton) root.findViewById(R.id.favBtn)).getBackgroundTintList();
        assertNotNull("私信按钮应有底色", msgTint);
        assertNotNull("收藏夹按钮应有底色", favTint);
        assertEquals("私信应跟随主题强调色", ThemeManager.getPrimary(), msgTint.getDefaultColor());
        assertEquals("收藏夹应跟随主题强调色", ThemeManager.getPrimary(), favTint.getDefaultColor());
    }

    @Test
    public void followAndFavoritesSurviveHiddenMessage() {
        View root = inflate();
        show(root, true, false, true);
        measure(root);

        assertPositiveWidths(root, true, false, true);
    }

    @Test
    public void favoritesUsesFullWidthWhenLoggedOutStyleButtonsHidden() {
        View root = inflate();
        show(root, false, false, true);
        measure(root);

        assertPositiveWidths(root, false, false, true);
    }

    @Test
    public void messageAndFollowSurviveHiddenFavorites() {
        View root = inflate();
        show(root, true, true, false);
        measure(root);

        assertPositiveWidths(root, true, true, false);
    }

    private static View inflate() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        return LayoutInflater.from(context).inflate(R.layout.cell_user_info, null);
    }

    private static void show(View root, boolean follow, boolean message, boolean favorites) {
        root.findViewById(R.id.followBtn).setVisibility(follow ? View.VISIBLE : View.GONE);
        root.findViewById(R.id.msgBtn).setVisibility(message ? View.VISIBLE : View.GONE);
        root.findViewById(R.id.favBtn).setVisibility(favorites ? View.VISIBLE : View.GONE);
    }

    private static void measure(View root) {
        int width = (int) (SCREEN_DP * root.getResources().getDisplayMetrics().density);
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
    }

    private static void assertPositiveWidths(View root, boolean follow, boolean message, boolean favorites) {
        assertWidth(root, R.id.followBtn, follow);
        assertWidth(root, R.id.msgBtn, message);
        assertWidth(root, R.id.favBtn, favorites);
    }

    private static void assertWidth(View root, int id, boolean visible) {
        View view = root.findViewById(id);
        if (!visible) return;
        assertTrue(root.getResources().getResourceEntryName(id) + " 应仍有宽度",
                view.getMeasuredWidth() > 0);
    }
}