package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 关于页分支成员卡片回归（2026-12-06）。
 *
 * <p>维护者决定：你滴勋宗 = 分支发起者；qcumber100 与紫色空灵 = 分支贡献者。
 * 原有三张卡片走现有内嵌 MaterialCardView + bindMaintainerCard 的单接口取昵称/头像，
 * 这里钉住卡片存在、静态兜底文案与角色文案，避免以后改布局时把某张卡漏掉。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class AboutContributorsLayoutTest {

    private static View inflate() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        return LayoutInflater.from(context).inflate(R.layout.activity_setting_about, null);
    }

    @Test
    public void allContributorCardsExist() {
        View root = inflate();
        assertNotNull("缺少分支发起者卡片", root.findViewById(R.id.cyq_card));
        assertNotNull("缺少 qcumber100 卡片", root.findViewById(R.id.qcumber_card));
        assertNotNull("缺少紫色空灵卡片", root.findViewById(R.id.zise_card));
        assertNotNull("缺少 yueqianxinxu 卡片", root.findViewById(R.id.yueqianxinxu_card));
    }

    @Test
    public void staticNamesAndRolesMatchDecision() {
        View root = inflate();
        assertEquals("你滴勋宗", ((TextView) root.findViewById(R.id.cyqName)).getText().toString());
        assertEquals("qcumber100", ((TextView) root.findViewById(R.id.qcumberName)).getText().toString());
        assertEquals("紫色空灵", ((TextView) root.findViewById(R.id.ziseName)).getText().toString());
        assertEquals("yueqianxinxu", ((TextView) root.findViewById(R.id.yueqianxinxu_name)).getText().toString());
        assertEquals("Re：哔哩终端 分支贡献者",
                ((TextView) root.findViewById(R.id.yueqianxinxu_role)).getText().toString());

        assertEquals("Re：哔哩终端 分支发起者",
                ((TextView) root.findViewById(R.id.cyqDesc)).getText().toString());
        assertEquals("Re：哔哩终端 分支贡献者",
                ((TextView) root.findViewById(R.id.qcumberDesc)).getText().toString());
        assertEquals("Re：哔哩终端 分支贡献者",
                ((TextView) root.findViewById(R.id.ziseDesc)).getText().toString());
    }
}