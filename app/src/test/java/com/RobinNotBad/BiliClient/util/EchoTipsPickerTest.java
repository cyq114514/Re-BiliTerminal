package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Random;

/** 测35：留白 tips 取回声洞文案的纯逻辑单测（优先未读 / 看完循环 / 不重复 / 摘要）。 */
public class EchoTipsPickerTest {

    @Test
    public void prefersUnseenWhenSomeUnread() {
        //10 条，已看 6 条：未看过的是 6..9，两条都应落在未看区
        int[] picked = EchoTipsPicker.pickIndices(10, 6, new Random(1), 2);
        assertEquals(2, picked.length);
        for (int idx : picked) {
            assertTrue("应优先未看过的（>=6），实际=" + idx, idx >= 6 && idx < 10);
        }
        assertTrue(picked[0] != picked[1]);
    }

    @Test
    public void fallsBackToAllWhenAllSeen() {
        //全看完：仍随机给出 count 条，落在 [0,10)，不重复
        int[] picked = EchoTipsPicker.pickIndices(10, 10, new Random(2), 3);
        assertEquals(3, picked.length);
        boolean[] seen = new boolean[10];
        for (int idx : picked) {
            assertTrue(idx >= 0 && idx < 10);
            assertTrue("同批不应重复", !seen[idx]);
            seen[idx] = true;
        }
    }

    @Test
    public void clampsSeenAndCount() {
        //seenCount 越界夹取；count 超过总数夹取
        int[] over = EchoTipsPicker.pickIndices(3, 99, new Random(3), 10);
        assertEquals(3, over.length);
        assertEquals(3, new java.util.HashSet<>(toList(over)).size());
        int[] under = EchoTipsPicker.pickIndices(3, -5, new Random(4), 2);
        assertEquals(2, under.length);
        for (int idx : under) assertTrue(idx >= 0 && idx < 3);
    }

    @Test
    public void emptyInputsReturnEmpty() {
        assertEquals(0, EchoTipsPicker.pickIndices(0, 0, new Random(5), 2).length);
        assertEquals(0, EchoTipsPicker.pickIndices(5, 0, new Random(5), 0).length);
    }

    @Test
    public void tipLineTakesFirstRealLine() {
        String egg = "\n  #投稿者：某人\n*注释行\n  欢迎来到回声洞喵~  \n第二段正文\n#来源：网络";
        assertEquals("欢迎来到回声洞喵~", EchoTipsPicker.tipLine(egg));
    }

    @Test
    public void tipLineFallsBackWhenOnlyMeta() {
        assertEquals("#只有署名", EchoTipsPicker.tipLine("  \n#只有署名\n*注释"));
        assertEquals("", EchoTipsPicker.tipLine(null));
        assertEquals("", EchoTipsPicker.tipLine(""));
    }

    @Test
    public void differentSeedsRotate() {
        //不同随机种子大概率给出不同组合（轮换到位）
        int[] a = EchoTipsPicker.pickIndices(20, 0, new Random(10), 2);
        int[] b = EchoTipsPicker.pickIndices(20, 0, new Random(11), 2);
        assertArrayEquals(new int[]{a[0], a[1]}, EchoTipsPicker.pickIndices(20, 0, new Random(10), 2));
        assertTrue("不同种子应轮换出不同结果", a[0] != b[0] || a[1] != b[1]);
    }

    @Test
    public void rotatingExcludesRecentlyShown() {
        //全部看过(seen=10)时，排除最近展示的 0/1：结果应避开它们，落在 2..9
        int[] picked = EchoTipsPicker.pickIndicesRotating(10, 10, new int[]{0, 1}, new Random(7), 2);
        assertEquals(2, picked.length);
        for (int idx : picked) {
            assertTrue("应避开最近展示过的 0/1，实际=" + idx, idx >= 2 && idx < 10);
        }
        assertTrue(picked[0] != picked[1]);
    }

    @Test
    public void rotatingPrefersUnseenThenAvoidsShown() {
        //10 条看过 4 条，最近展示过 4/5：优先未看且未展示 → 6..9
        int[] picked = EchoTipsPicker.pickIndicesRotating(10, 4, new int[]{4, 5, 6}, new Random(9), 2);
        assertEquals(2, picked.length);
        for (int idx : picked) assertTrue("应落在 6..9，实际=" + idx, idx >= 6 && idx < 10);
    }

    @Test
    public void rotatingFallsBackWhenPoolExhausted() {
        //只有 3 条、已展示全部：仍能给出 count 条不重复（兜底层生效）
        int[] picked = EchoTipsPicker.pickIndicesRotating(3, 3, new int[]{0, 1, 2}, new Random(1), 2);
        assertEquals(2, picked.length);
        assertEquals(2, new java.util.HashSet<>(toList(picked)).size());
    }

    @Test
    public void repeatedTipIsNotImmediatelyEvictedFromHistory() {
        assertEquals("2,3,4,5,6,7,0,8", EchoTipsPicker.updateShownHistory(
                new int[]{0,1,2,3,4,5,6,7}, new int[]{0,8}));
    }

    private static java.util.List<Integer> toList(int[] arr) {
        java.util.List<Integer> l = new java.util.ArrayList<>();
        for (int v : arr) l.add(v);
        return l;
    }
}
