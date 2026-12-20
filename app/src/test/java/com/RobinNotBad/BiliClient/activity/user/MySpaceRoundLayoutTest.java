package com.RobinNotBad.BiliClient.activity.user;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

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

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 「我的」圆形按钮版的布局回归（2026-12-05 复审 P1：Release 构建被 lint 阻断）。
 *
 * <p>13 张卡片里的名字标签都叫 {@code @id/btn_label}，这是刻意的——卡片容器 id 唯一，
 * 标签只在各自卡片子树内按 {@code card.findViewById} 取，从不在整页按 id 查找。
 * 但 Lint 只看「同一 id 声明多次」就报 {@code DuplicateIds}，{@code lintVitalRelease}
 * 会把 {@code assembleRelease} 判失败，而 CI 的 test-apk / release 两个 job 都跑它。
 *
 * <p>所以布局里加了 {@code tools:ignore="DuplicateIds"}，同时用本测试把抑制的范围钉死：
 * 允许重复的只有 {@code btn_label}，其它任何 id 重名都会红——避免这条 ignore 变成
 * 掩盖新问题的万能开关。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class MySpaceRoundLayoutTest {

    /** 圆形入口卡片数量（与 MySpaceActivity.applyRoundLabelVisibility 的数组一致） */
    private static final int LABEL_COUNT = 13;

    /** 13 个入口卡片的容器 id，与布局完全对应 */
    private static final int[] CARD_IDS = {
            R.id.follow, R.id.watchlater, R.id.favorite, R.id.bangumi,
            R.id.history, R.id.blacklist, R.id.creative, R.id.vip, R.id.login_record,
            R.id.coin_log, R.id.exp_log, R.id.edit_sign, R.id.logout
    };

    private static final Pattern ID_DECL = Pattern.compile("android:id=\"@\\+?id/(\\w+)\"");

    private static Context themed() {
        return new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
    }

    private static File layoutFile() {
        //Gradle 单测的工作目录是模块目录（app/），兜底再试仓库根
        String[] candidates = {
                "src/main/res/layout/activity_myspace_round.xml",
                "app/src/main/res/layout/activity_myspace_round.xml"
        };
        for (String candidate : candidates) {
            File file = new File(candidate);
            if (file.isFile()) return file;
        }
        fail("找不到 activity_myspace_round.xml，工作目录是 " + new File(".").getAbsolutePath());
        return null;
    }

    private static String readLayout() {
        try {
            return new String(Files.readAllBytes(layoutFile().toPath()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            fail("读取布局失败：" + e);
            return "";
        }
    }

    @Test
    public void onlyCardLabelsShareAnId() {
        String xml = readLayout();
        Map<String, Integer> counts = new LinkedHashMap<>();
        Matcher matcher = ID_DECL.matcher(xml);
        while (matcher.find()) {
            counts.merge(matcher.group(1), 1, Integer::sum);
        }

        List<String> duplicated = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (entry.getValue() > 1) duplicated.add(entry.getKey());
        }

        assertEquals("除每张卡片的名字标签外，不允许任何 id 重复；发现：" + duplicated,
                1, duplicated.size());
        assertEquals("btn_label", duplicated.get(0));
        assertEquals("卡片数量变了就要同步改 MySpaceActivity 的数组与 lint 说明",
                Integer.valueOf(LABEL_COUNT), counts.get("btn_label"));
    }

    @Test
    public void rootSuppressesDuplicateIdsLint() {
        String xml = readLayout();
        int rootStart = xml.indexOf("<RelativeLayout");
        int rootEnd = xml.indexOf('>', rootStart);
        assertTrue("布局根节点必须是 RelativeLayout", rootStart >= 0 && rootEnd > rootStart);

        String rootTag = xml.substring(rootStart, rootEnd);
        assertTrue("根节点缺少 tools:ignore=\"DuplicateIds\"，assembleRelease 会被 lintVitalRelease 阻断",
                rootTag.contains("tools:ignore=\"DuplicateIds\""));
        assertTrue("用 tools:ignore 必须先声明 tools 命名空间",
                rootTag.contains("xmlns:tools=") || xml.contains("xmlns:tools="));
    }

    @Test
    public void everyCardFindsItsOwnLabelInsideItsSubtree() {
        View root = LayoutInflater.from(themed()).inflate(R.layout.activity_myspace_round, null);

        for (int cardId : CARD_IDS) {
            View card = root.findViewById(cardId);
            String name = root.getResources().getResourceEntryName(cardId);
            assertNotNull("缺少卡片：" + name, card);

            //与 MySpaceActivity.applyRoundLabelVisibility 完全同一种查法：限定在卡片子树内
            TextView label = card.findViewById(R.id.btn_label);
            assertNotNull("卡片 " + name + " 里找不到名字标签 btn_label", label);
            assertFalse("卡片 " + name + " 的名字不能为空", label.getText().toString().trim().isEmpty());
        }
    }

    @Test
    public void labelsAreDistinctSoCopyPasteCannotShipDuplicates() {
        View root = LayoutInflater.from(themed()).inflate(R.layout.activity_myspace_round, null);

        List<String> names = new ArrayList<>();
        for (int cardId : CARD_IDS) {
            View card = root.findViewById(cardId);
            assertNotNull(card);
            TextView label = card.findViewById(R.id.btn_label);
            assertNotNull(label);
            String text = label.getText().toString().trim();
            assertFalse("入口名字重复：" + text + "（复制粘贴改漏了" + "）", names.contains(text));
            names.add(text);
        }
        assertEquals("13 个入口的名字应各不相同", LABEL_COUNT, names.size());
    }
}
