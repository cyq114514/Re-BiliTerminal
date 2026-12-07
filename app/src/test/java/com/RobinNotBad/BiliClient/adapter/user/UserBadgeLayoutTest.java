package com.RobinNotBad.BiliClient.adapter.user;

import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 互关徽章布局回归：钉住 cell_user_list.xml 的「头像 → 徽章 → 名字」横向顺序，
 * 以及徽章 GONE 时 {@code goneMarginStart=0dp} 生效、名字紧贴头像不留空档（与
 * UserListAdapter / FollowGroupAdapter 里 bind 时的显隐口径一致）。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class UserBadgeLayoutTest {

    private static final int SCREEN_DP = 320;

    @Test
    public void badgeSitsBetweenAvatarAndName() {
        View root = inflate();
        showBadge(root, true);
        measure(root);

        View avatar = root.findViewById(R.id.userAvatar);
        View badge = root.findViewById(R.id.userBadge);
        View name = root.findViewById(R.id.userName);

        assertTrue("徽章应排在头像右侧",
                badge.getLeft() >= avatar.getRight());
        assertTrue("名字应排在徽章右侧，而不是头像右侧",
                name.getLeft() >= badge.getRight());
    }

    @Test
    public void nameMovesLeftWhenBadgeHidden() {
        View root = inflate();
        View avatar = root.findViewById(R.id.userAvatar);
        View name = root.findViewById(R.id.userName);

        showBadge(root, true);
        measure(root);
        int nameLeftWithBadge = name.getLeft();

        showBadge(root, false);
        measure(root);
        int nameLeftWithoutBadge = name.getLeft();
        int gap = nameLeftWithoutBadge - avatar.getRight();

        //徽章 GONE 时 goneMarginStart=0dp 生效，名字应明显左移并贴向头像；
        //不能停留在给徽章留位的位置。上限留 8dp 容纳 GONE 视图自身 margin 的锚点。
        assertTrue("徽章隐藏后名字应左移，带徽章=" + nameLeftWithBadge
                        + "，隐藏后=" + nameLeftWithoutBadge,
                nameLeftWithoutBadge < nameLeftWithBadge - dp(4));
        assertTrue("徽章隐藏后名字应贴向头像，实际间距=" + gap + "px",
                gap >= 0 && gap <= dp(8));
    }

    private static void showBadge(View root, boolean visible) {
        root.findViewById(R.id.userBadge).setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private static View inflate() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        return LayoutInflater.from(context).inflate(R.layout.cell_user_list, null);
    }

    private static void measure(View root) {
        int width = dp(SCREEN_DP);
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
    }

    private static int dp(int value) {
        return (int) (value * ApplicationProvider.getApplicationContext()
                .getResources().getDisplayMetrics().density);
    }
}
