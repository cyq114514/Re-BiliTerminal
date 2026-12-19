package com.RobinNotBad.BiliClient.util;

/**
 * qookie 环形菜单的翻页算术（纯函数，无 Android 依赖，可直接 JVM 单测）。
 *
 * <p>轮盘一共 8 个槽位（{@link com.RobinNotBad.BiliClient.ui.widget.WheelMenuView#BUTTON_COUNT}），
 * 角度为 {@code -90 + i*45}：0 号在正上方、4 号在正下方。翻页键固定占这两格：
 * <pre>
 *   slot 0  上翻（arrow_up）
 *   slot 1-3 / 5-7  内容，共 6 个
 *   slot 4  下翻（arrow_down）
 * </pre>
 *
 * <p>为什么要两个键：旧实现每页只放一个翻页槽，语义是"非末页=下翻，末页=上翻"。
 * 一旦总项数超过 2 页（登录状态默认 16 项 → 3 页），中间页就只剩"下翻"，
 * 于是 2↔3 来回、第 1 页永远回不去。两个键都常驻 + 循环翻页后，任意页任意方向都可达，
 * 且键位固定不动（不会因为翻到末页就把"下翻"变成"上翻"）。
 */
public final class QookieWheelPaging {

    /** 轮盘槽位总数，与 WheelMenuView.BUTTON_COUNT 一致。 */
    public static final int SLOTS = 8;
    /** 上翻键的槽位：正上方。 */
    public static final int PREV_SLOT = 0;
    /** 下翻键的槽位：正下方。 */
    public static final int NEXT_SLOT = 4;
    /** 每页能放的内容项数：8 个槽位去掉两个翻页键（仅多于 8 项、需要翻页时才用）。 */
    public static final int PER_PAGE = SLOTS - 2;
    /**
     * 单页最多能直接展示的按钮数：轮盘共 8 格，≤ 此值时不分页、不留翻页键、也不用空白占位，
     * 8 个按钮全部落在第一页（用户要求「8 个按钮不放第二页」）。只有超过 8 项才启用翻页键分页。
     */
    public static final int SINGLE_PAGE_CAPACITY = SLOTS;

    /** 内容槽位（自上而下绕一圈，跳过两个翻页键）：1、2、3、5、6、7。 */
    public static final int[] CONTENT_SLOTS = {1, 2, 3, 5, 6, 7};

    private QookieWheelPaging() {
    }

    /**
     * 是否使用 qookie 环形菜单。
     *
     * <p>不再要求圆屏：主题总开关（themeEnabled）作为许可，用户再主动开启菜单样式（enabled）
     * 即可在非圆屏使用；仍保留触控探索的无障碍回退（开启触控探索时不用轮盘）。
     */
    public static boolean shouldUseWheel(boolean themeEnabled, boolean enabled,
                                         boolean touchExploration) {
        return themeEnabled && enabled && !touchExploration;
    }

    /** 总页数：≤8 项一页全放（不分页）；含 0 项也返回 1（空菜单仍要能显示取消键）。 */
    public static int pageCount(int total) {
        if (total <= SINGLE_PAGE_CAPACITY) return 1;
        //超过单页容量才分页，此时每页用 PER_PAGE(=6) 个内容槽 + 2 个翻页键
        return (total + PER_PAGE - 1) / PER_PAGE;
    }

    /** 该页在总列表里的项下标（升序，长度 0..单页容量）。 */
    public static int[] contentIndices(int page, int total) {
        int pages = pageCount(total);
        int clamped = clampPage(page, pages);
        //单页（≤8 项）：一页全放，没有翻页键占用的槽
        if (pages == 1) {
            int[] out = new int[Math.min(total, SINGLE_PAGE_CAPACITY)];
            for (int i = 0; i < out.length; i++) out[i] = i;
            return out;
        }
        int start = clamped * PER_PAGE;
        int end = Math.min(start + PER_PAGE, total);
        if (end <= start) return new int[0];
        int[] out = new int[end - start];
        for (int i = 0; i < out.length; i++) out[i] = start + i;
        return out;
    }

    /** 下翻（末页回到首页）。 */
    public static int nextPage(int page, int pages) {
        int safePages = Math.max(1, pages);
        int clamped = clampPage(page, safePages);
        return (clamped + 1) % safePages;
    }

    /** 上翻（首页回到末页）。 */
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

    /** 内容槽位是否承载真实内容（该页不足时尾部槽位空置，不画按钮）。 */
    public static boolean hasContentAt(int page, int total, int slot) {
        int pages = pageCount(total);
        int clamped = clampPage(page, pages);
        //单页：8 个槽全给内容，按顺序填到 total 为止
        if (pages == 1) {
            return slot >= 0 && slot < Math.min(total, SINGLE_PAGE_CAPACITY);
        }
        int start = clamped * PER_PAGE;
        int end = Math.min(start + PER_PAGE, total);
        for (int i = 0; i < CONTENT_SLOTS.length; i++) {
            if (CONTENT_SLOTS[i] != slot) continue;
            return start + i < end;
        }
        return false;
    }
}
