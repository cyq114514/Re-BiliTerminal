package com.RobinNotBad.BiliClient.util;

/**
 * qookie 环形菜单的翻页算术（纯函数，无 Android 依赖，可直接 JVM 单测）。
 *
 * <p>轮盘一共 8 个槽位（{@link com.RobinNotBad.BiliClient.ui.widget.WheelMenuView#BUTTON_COUNT}），
 * 角度为 {@code -90 + i*45}：0 号在正上方、4 号在正下方。翻页键固定占这两格：
 * <pre>
 *   slot 0  上一页（arrow_up）
 *   slot 1-3 / 5-7  内容，共 6 个
 *   slot 4  下一页（arrow_down）
 * </pre>
 *
 * <p>为什么要两个键：旧实现每页只放一个翻页槽，语义是"非末页=下一页，末页=上一页"。
 * 一旦总项数超过 2 页（登录状态默认 16 项 → 3 页），中间页就只剩"下一页"，
 * 于是 2↔3 来回、第 1 页永远回不去。两个键都常驻 + 循环翻页后，任意页任意方向都可达，
 * 且键位固定不动（不会因为翻到末页就把"下一页"变成"上一页"）。
 */
public final class QookieWheelPaging {

    /** 轮盘槽位总数，与 WheelMenuView.BUTTON_COUNT 一致。 */
    public static final int SLOTS = 8;
    /** 上一页键的槽位：正上方。 */
    public static final int PREV_SLOT = 0;
    /** 下一页键的槽位：正下方。 */
    public static final int NEXT_SLOT = 4;
    /** 每页能放的内容项数：8 个槽位去掉两个翻页键。 */
    public static final int PER_PAGE = SLOTS - 2;

    /** 内容槽位（自上而下绕一圈，跳过两个翻页键）：1、2、3、5、6、7。 */
    public static final int[] CONTENT_SLOTS = {1, 2, 3, 5, 6, 7};

    private QookieWheelPaging() {
    }

    public static boolean shouldUseWheel(boolean round, boolean themeEnabled,
                                         boolean enabled, boolean touchExploration) {
        return round && themeEnabled && enabled && !touchExploration;
    }

    /** 总页数：不足一页按 1 页算；含 0 项也返回 1（空菜单仍要能显示取消键）。 */
    public static int pageCount(int total) {
        if (total <= PER_PAGE) return 1;
        return (total + PER_PAGE - 1) / PER_PAGE;
    }

    /** 该页在总列表里的项下标（升序，长度 0..PER_PAGE）。 */
    public static int[] contentIndices(int page, int total) {
        int pages = pageCount(total);
        int clamped = clampPage(page, pages);
        int start = clamped * PER_PAGE;
        int end = Math.min(start + PER_PAGE, total);
        if (end <= start) return new int[0];
        int[] out = new int[end - start];
        for (int i = 0; i < out.length; i++) out[i] = start + i;
        return out;
    }

    /** 下一页（末页回到首页）。 */
    public static int nextPage(int page, int pages) {
        int safePages = Math.max(1, pages);
        int clamped = clampPage(page, safePages);
        return (clamped + 1) % safePages;
    }

    /** 上一页（首页回到末页）。 */
    public static int prevPage(int page, int pages) {
        int safePages = Math.max(1, pages);
        int clamped = clampPage(page, safePages);
        return (clamped - 1 + safePages) % safePages;
    }

    /** 把越界页码夹回 [0, pages-1]——翻页中途菜单项被改（设置里拖排序）也不会崩。 */
    public static int clampPage(int page, int pages) {
        int safePages = Math.max(1, pages);
        if (page < 0) return 0;
        if (page >= safePages) return safePages - 1;
        return page;
    }

    /** 内容槽位是否承载真实内容（该页不足 6 项时尾部槽位空置，不画按钮）。 */
    public static boolean hasContentAt(int page, int total, int slot) {
        int pages = pageCount(total);
        int clamped = clampPage(page, pages);
        int start = clamped * PER_PAGE;
        int end = Math.min(start + PER_PAGE, total);
        for (int i = 0; i < CONTENT_SLOTS.length; i++) {
            if (CONTENT_SLOTS[i] != slot) continue;
            return start + i < end;
        }
        return false;
    }
}
