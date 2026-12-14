package com.RobinNotBad.BiliClient.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * qookie 轮盘分页算术的回归测试。
 *
 * <p>核心回归目标：登录状态默认 16 个菜单项 → 3 页。旧实现每页只有一个翻页槽
 * （非末页=下一页、末页=上一页），于是第 2 页没有"上一页"，2↔3 来回、第 1 页永远回不去。
 * 下面 {@link #everyPageReachableInBothDirections()} 就是钉这件事的。
 */
public class QookieWheelPagingTest {

    @Test
    public void wheelIsOptInAndClassicMenuRemainsAccessible() {
        assertTrue(QookieWheelPaging.shouldUseWheel(true, true, true, false));
        assertFalse(QookieWheelPaging.shouldUseWheel(true, true, false, false));
        assertFalse(QookieWheelPaging.shouldUseWheel(false, true, true, false));
        assertFalse(QookieWheelPaging.shouldUseWheel(true, false, true, false));
        assertFalse(QookieWheelPaging.shouldUseWheel(true, true, true, true));
    }


    @Test
    public void pageCountRoundsUp() {
        assertEquals("空菜单也要能显示（至少 1 页）", 1, QookieWheelPaging.pageCount(0));
        assertEquals(1, QookieWheelPaging.pageCount(1));
        assertEquals("正好 6 项 = 1 页", 1, QookieWheelPaging.pageCount(6));
        assertEquals("7 项仍一页放下（右侧不填空、不拆第二页）", 1, QookieWheelPaging.pageCount(7));
        assertEquals("8 项正好 8 格全部第一页，不拆第二页", 1, QookieWheelPaging.pageCount(8));
        assertEquals("9 项超出单页容量才分 2 页", 2, QookieWheelPaging.pageCount(9));
        assertEquals(2, QookieWheelPaging.pageCount(12));
        assertEquals(3, QookieWheelPaging.pageCount(13));
        assertEquals("登录状态默认 15 项 + exit = 16 → 3 页", 3, QookieWheelPaging.pageCount(16));
        assertEquals(3, QookieWheelPaging.pageCount(18));
        assertEquals(4, QookieWheelPaging.pageCount(19));
    }

    @Test
    public void everyPageReachableInBothDirections() {
        // 关键回归：任何页数下，沿 next 走 pages 步能回到原点，沿 prev 走 pages 步也能回到原点，
        // 且 pages 步内覆盖全部页码——即任意页双向可达（旧实现 3 页时第 0 页不可达）。
        for (int total : new int[]{7, 12, 13, 16, 19, 24, 30}) {
            int pages = QookieWheelPaging.pageCount(total);
            for (int start = 0; start < pages; start++) {
                Set<Integer> forward = new HashSet<>();
                int p = start;
                for (int i = 0; i < pages; i++) {
                    forward.add(p);
                    p = QookieWheelPaging.nextPage(p, pages);
                }
                assertEquals("total=" + total + " 从第 " + start + " 页向下一页应回到起点", start, p);
                assertEquals("total=" + total + " 从第 " + start + " 页向后应覆盖全部页",
                        pages, forward.size());

                Set<Integer> backward = new HashSet<>();
                p = start;
                for (int i = 0; i < pages; i++) {
                    backward.add(p);
                    p = QookieWheelPaging.prevPage(p, pages);
                }
                assertEquals("total=" + total + " 从第 " + start + " 页向上一页应回到起点", start, p);
                assertEquals("total=" + total + " 从第 " + start + " 页向前应覆盖全部页",
                        pages, backward.size());
            }
        }
    }

    @Test
    public void threePagesCanReachFirstPageFromSecond() {
        // 旧 bug 的最小复现：3 页时第 2 页（下标 1）必须能回到第 1 页（下标 0）。
        assertEquals(0, QookieWheelPaging.prevPage(1, 3));
        // 同时第 3 页（下标 2）按下"下一页"回到第 1 页，不再是死循环。
        assertEquals(0, QookieWheelPaging.nextPage(2, 3));
    }

    @Test
    public void contentIndicesCoverEveryKeyExactlyOnce() {
        for (int total : new int[]{0, 1, 6, 7, 12, 13, 16, 19, 25}) {
            int pages = QookieWheelPaging.pageCount(total);
            List<Integer> all = new ArrayList<>();
            for (int page = 0; page < pages; page++) {
                int[] idx = QookieWheelPaging.contentIndices(page, total);
                assertTrue("单页最多 " + QookieWheelPaging.SINGLE_PAGE_CAPACITY + " 项",
                        idx.length <= QookieWheelPaging.SINGLE_PAGE_CAPACITY);
                for (int v : idx) all.add(v);
            }
            assertEquals("total=" + total + " 的分页应刚好覆盖每个菜单项一次", total, all.size());
            Set<Integer> unique = new HashSet<>(all);
            assertEquals("total=" + total + " 不应有重复项", total, unique.size());
            for (int i = 0; i < total; i++) {
                assertTrue("total=" + total + " 漏掉了第 " + i + " 项", unique.contains(i));
            }
        }
    }

    @Test
    public void singlePageHasNoPagerSlots() {
        // 单页时 MenuActivity 不走分页分支（8 格全给内容），contentIndices 一页给满全部项。
        assertEquals(6, QookieWheelPaging.contentIndices(0, 6).length);
        assertEquals(0, QookieWheelPaging.contentIndices(0, 0).length);
    }

    @Test
    public void eightButtonsFitOnFirstPageWithoutPlaceholder() {
        // 任务10/任务4：8 个按钮全部落在第一页，不拆第二页；单页下 8 个槽都是内容槽，
        // 不存在给翻页键/空白占位让位的情况（MenuActivity 单页分支只 add 真实按钮）。
        assertEquals("8 项一页", 1, QookieWheelPaging.pageCount(8));
        assertEquals("8 项一页放满 8 个", 8, QookieWheelPaging.contentIndices(0, 8).length);
        for (int slot = 0; slot < 8; slot++) {
            assertTrue("单页时槽 " + slot + " 是内容槽", QookieWheelPaging.hasContentAt(0, 8, slot));
        }
        // 不足 8 项时右侧槽位为空置，不会有空白按键（hasContentAt 为 false，MenuActivity 不占位）
        assertFalse("5 项时槽 5 空置", QookieWheelPaging.hasContentAt(0, 5, 5));
        assertTrue("5 项时槽 4 有内容", QookieWheelPaging.hasContentAt(0, 5, 4));
    }

    @Test
    public void pageIndexIsClampedInsteadOfCrashing() {
        // 菜单项数量在用户拖排序时会变，页码可能瞬时越界。
        assertEquals(0, QookieWheelPaging.clampPage(-3, 3));
        assertEquals(2, QookieWheelPaging.clampPage(9, 3));
        assertEquals(0, QookieWheelPaging.clampPage(9, 1));
        int[] idx = QookieWheelPaging.contentIndices(99, 16);
        assertEquals("越界页自动夹到末页（16 → 末页 4 项）", 4, idx.length);
        assertEquals(12, idx[0]);
    }

    @Test
    public void lastPageTailSlotsAreEmpty() {
        // 16 项 3 页：末页 4 项，槽位 5..7 里的后两个空置（不画按钮）。
        assertTrue("槽 1 有内容", QookieWheelPaging.hasContentAt(2, 16, 1));
        assertTrue("槽 3 有内容（末页第 3 项）", QookieWheelPaging.hasContentAt(2, 16, 3));
        assertTrue("槽 5 有内容（末页第 4 项）", QookieWheelPaging.hasContentAt(2, 16, 5));
        assertFalse("槽 6 空置", QookieWheelPaging.hasContentAt(2, 16, 6));
        assertFalse("槽 7 空置", QookieWheelPaging.hasContentAt(2, 16, 7));
        assertFalse("翻页槽不是内容槽", QookieWheelPaging.hasContentAt(2, 16, 0));
        assertFalse("翻页槽不是内容槽", QookieWheelPaging.hasContentAt(2, 16, 4));
    }

    @Test
    public void pagerSlotsDoNotOverlapContentSlots() {
        Set<Integer> slots = new HashSet<>();
        for (int s : QookieWheelPaging.CONTENT_SLOTS) slots.add(s);
        assertEquals("内容槽应去重", QookieWheelPaging.CONTENT_SLOTS.length, slots.size());
        assertEquals("8 格 = 6 内容 + 2 翻页", QookieWheelPaging.SLOTS,
                QookieWheelPaging.PER_PAGE + 2);
        assertFalse(slots.contains(QookieWheelPaging.PREV_SLOT));
        assertFalse(slots.contains(QookieWheelPaging.NEXT_SLOT));
        assertEquals("上一页在正上方", 0, QookieWheelPaging.PREV_SLOT);
        assertEquals("下一页在正下方", 4, QookieWheelPaging.NEXT_SLOT);
    }
}
