package com.RobinNotBad.BiliClient.activity.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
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
 * 关于页「版本代号」入口卡片回归（2026-12-20）。
 *
 * <p>钉住入口的位置（版本名/版本号下方、开源仓库上方）、默认隐藏、与相邻卡片同一套材质与间距，
 * 以及两行文案的层级；避免以后改关于页时把入口挪位或换成别的卡片语言。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class AboutCodenameEntryTest {

    private static View inflate() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        return LayoutInflater.from(context).inflate(R.layout.activity_setting_about, null);
    }

    @Test
    public void entryCardSitsBetweenVersionCardsAndRepoCard() {
        View root = inflate();
        View card = root.findViewById(R.id.codename_card);
        assertNotNull("缺少版本代号入口卡片", card);
        ViewGroup content = (ViewGroup) card.getParent();
        int at = content.indexOfChild(card);
        View versionRow = (View) root.findViewById(R.id.version_name_card).getParent();
        assertEquals("入口必须紧跟在版本名/版本号那一行之后", content.indexOfChild(versionRow) + 1, at);
        assertEquals("开源仓库卡片必须紧跟在入口之后", at + 1,
                content.indexOfChild(root.findViewById(R.id.github_repo_card)));
        assertEquals("入口占满整行", LinearLayout.LayoutParams.MATCH_PARENT,
                card.getLayoutParams().width);
    }

    @Test
    public void entryCardStaysHiddenUntilBound() {
        assertEquals("没有登记代号的版本不能露出空卡片", View.GONE,
                inflate().findViewById(R.id.codename_card).getVisibility());
    }

    @Test
    public void entryCardReusesRepoCardMaterialAndSpacing() {
        View root = inflate();
        View card = root.findViewById(R.id.codename_card);
        View repo = root.findViewById(R.id.github_repo_card);
        assertEquals("与开源仓库卡片同一种卡片", repo.getClass(), card.getClass());
        ViewGroup.MarginLayoutParams entry = (ViewGroup.MarginLayoutParams) card.getLayoutParams();
        ViewGroup.MarginLayoutParams reference = (ViewGroup.MarginLayoutParams) repo.getLayoutParams();
        assertEquals(reference.topMargin, entry.topMargin);
        assertEquals(reference.bottomMargin, entry.bottomMargin);
        assertEquals(reference.leftMargin, entry.leftMargin);
        assertEquals(reference.rightMargin, entry.rightMargin);
    }

    @Test
    public void entryTextsMatchSpec() {
        View root = inflate();
        TextView title = root.findViewById(R.id.codename_card_title);
        TextView hint = root.findViewById(R.id.codename_card_hint);
        assertNotNull(title);
        assertNotNull(hint);

        Context context = root.getContext();
        assertEquals("Re：哔哩终端 1.6.0 Vinland",
                context.getString(R.string.about_codename_entry_title,
                        context.getString(R.string.app_name), "1.6.0", "Vinland"));
        assertEquals("点击查看版本彩蛋", hint.getText().toString());
        assertTrue("第二行字号更小", hint.getTextSize() < title.getTextSize());
        assertTrue("第二行视觉权重更低", hint.getAlpha() < title.getAlpha());
    }
}
