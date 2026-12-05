package com.RobinNotBad.BiliClient.api;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/**
 * 收藏夹 attr 位标志回归。
 *
 * <p>公开位是 bit0（{@code attr & 1 == 0}），不是 {@code attr == 0}。
 * 公开非默认夹常见 attr=22 / 258；若只看 attr==0，会只剩默认收藏夹。
 */
@RunWith(RobolectricTestRunner.class)
public class FavoriteApiAttrTest {

    @Test
    public void publicFoldersIncludeNonZeroAttrs() {
        assertTrue("attr=0 是公开默认夹", FavoriteApi.isPublicFolder(0));
        assertTrue("attr=22 是公开非默认夹", FavoriteApi.isPublicFolder(22));
        assertTrue("attr=258 是公开非默认夹", FavoriteApi.isPublicFolder(258));
    }

    @Test
    public void privateBitIsDetected() {
        assertFalse("bit0=1 是私密", FavoriteApi.isPublicFolder(1));
        assertFalse("22 加上私密位应为私密", FavoriteApi.isPublicFolder(23));
    }

    @Test
    public void defaultFolderUsesBit1() {
        assertTrue("attr=0 是默认夹", FavoriteApi.isDefaultFolder(0));
        assertFalse("attr=2 是非默认夹", FavoriteApi.isDefaultFolder(2));
        assertFalse("attr=22 是非默认夹", FavoriteApi.isDefaultFolder(22));
        assertFalse("attr=258 是非默认夹", FavoriteApi.isDefaultFolder(258));
    }
}