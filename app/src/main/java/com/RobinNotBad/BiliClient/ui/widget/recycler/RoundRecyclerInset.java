package com.RobinNotBad.BiliClient.ui.widget.recycler;

import android.view.ViewGroup;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.ScreenProfile;

/**
 * 圆屏列表适配：把列表的内容列与首尾边界收进圆内。
 *
 * <p>菜单等页面通过 bindScrollEnds 只调整首尾留白，保留用户设置的内容宽度。
 * 需要同时约束列宽的列表可使用 apply。
 *
 * <p><b>为什么不照抄 Orbit 的缩放/透视</b>：{@code TransformingLazyColumn} 靠随滚动位置
 * 改变缩放与透明度来「贴合圆弧」，那会动到玻璃卡片的背景透明度与描边观感
 * （DESIGN.md 明确卡片材质只有一套），且每帧回调在手表上掉帧明显。
 * 这里只用一次性的 padding 调整把内容摆进安全带：滚动期零回调、零对象分配。
 *
 * <p>幂等：原始 padding 存在 {@code R.id.round_list_original_padding} 上，
 * 重复调用永远从原始值重算，不会累加。
 */
public final class RoundRecyclerInset {

    private RoundRecyclerInset() {
    }

    /**
     * 按屏幕形态校正列表内缩。幂等，可重复调用（尺寸变化时会再次调用）。
     *
     * @param recyclerView 目标列表
     * @param profile      {@link ScreenProfile#current(android.content.Context)} 或页面快照
     */
    public static void apply(RecyclerView recyclerView, ScreenProfile.Profile profile) {
        apply(recyclerView, profile, true);
    }

    /** 在首次布局前绑定，列表尺寸或顶栏高度变化时重新计算，滚动时不重排。 */
    public static void bindScrollEnds(ViewGroup list, ScreenProfile.Profile profile) {
        if (list == null || profile == null || !profile.roundUi) return;
        list.setClipToPadding(false);
        list.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) ->
                apply(list, profile, false));
    }

    private static void apply(ViewGroup recyclerView, ScreenProfile.Profile profile, boolean limitWidth) {
        if (recyclerView == null) return;

        int[] original = (int[]) recyclerView.getTag(R.id.round_list_original_padding);
        if (original == null) {
            original = new int[]{recyclerView.getPaddingLeft(), recyclerView.getPaddingTop(),
                    recyclerView.getPaddingRight(), recyclerView.getPaddingBottom()};
            recyclerView.setTag(R.id.round_list_original_padding, original);
        }

        if (profile == null || !profile.roundUi) {
            //退出圆屏布局（切了方屏/关了开关）时必须能还原，否则边距会留在页面上
            if (recyclerView.getPaddingLeft() != original[0]
                    || recyclerView.getPaddingTop() != original[1]
                    || recyclerView.getPaddingRight() != original[2]
                    || recyclerView.getPaddingBottom() != original[3]) {
                recyclerView.setPadding(original[0], original[1], original[2], original[3]);
            }
            return;
        }

        int width = recyclerView.getWidth();
        int height = recyclerView.getHeight();
        //还没完成布局：等 onSizeChanged 再来，这里不能猜尺寸
        if (width <= 0 || height <= 0) return;

        int padLeft = original[0];
        int padTop = original[1];
        int padRight = original[2];
        int padBottom = original[3];

        //横向：内容列宽超过安全列宽才收，多出来的左右均分
        int contentWidth = width - padLeft - padRight;
        if (limitWidth && contentWidth > profile.contentWidth) {
            int extra = contentWidth - profile.contentWidth;
            padLeft += extra / 2;
            padRight += extra - extra / 2;
        }

        //纵向：内容区 padding 通常已经让出了首尾安全带，只有列表边缘仍在线外时才补差值
        if (profile.bandHeight > 0) {
            int bandTop = profile.heightPx / 2 - profile.bandHeight / 2;
            int bandBottom = profile.heightPx / 2 + profile.bandHeight / 2;
            int[] location = new int[2];
            recyclerView.getLocationInWindow(location);
            int listTop = location[1];
            int listBottom = location[1] + height;
            int overTop = bandTop - listTop;
            int overBottom = listBottom - bandBottom;
            if (limitWidth) {
                // Keep the established behavior of existing callers of apply().
                padTop += Math.max(0, overTop);
                padBottom += Math.max(0, overBottom);
            } else {
                padTop = Math.max(padTop, overTop);
                padBottom = Math.max(padBottom, overBottom);
            }
        }

        if (padLeft == recyclerView.getPaddingLeft()
                && padTop == recyclerView.getPaddingTop()
                && padRight == recyclerView.getPaddingRight()
                && padBottom == recyclerView.getPaddingBottom()) {
            return;
        }
        //只有在补了纵向安全带时才放开裁剪：否则首尾卡片会被 padding 边界硬切一刀。
        //横向收缩不碰裁剪模式，避免顺带改变 XML 里原有的上下 padding 观感
        boolean verticalAdded = padTop > original[1] || padBottom > original[3];
        if (verticalAdded) recyclerView.setClipToPadding(false);
        recyclerView.setPadding(padLeft, padTop, padRight, padBottom);
    }
}
