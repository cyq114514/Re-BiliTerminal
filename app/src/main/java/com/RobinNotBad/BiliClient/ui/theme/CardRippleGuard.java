package com.RobinNotBad.BiliClient.ui.theme;

import android.app.ActivityManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;

import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.util.Logu;
import com.google.android.material.card.MaterialCardView;

/**
 * 低内存设备（手表/低端机）上摘掉卡片的按压涟漪，避免 mask 位图 OOM。
 *
 * <p><b>为什么必须摘</b>：MaterialCardView 在 API 23+ 把涟漪做成 foreground，
 * mask 是卡片自身的 MaterialShapeDrawable（圆角形状）。RippleDrawable 拿不到 shape 的
 * shader 时会走 {@code updateMaskShaderIfNeeded}，在按下瞬间用
 * {@code Bitmap.createBitmap} 把<b>整张卡片的 bounds</b> 画成一张 mask 位图。
 * 卡片很高、设备堆又小的时候，这一下就足以 OOM ——
 * 2026-11-29 上报（OWW251 / Wear OS / SDK 30）在 VideoInfoActivity 连续两次：
 * {@code Bitmap.nativeCreate ← RippleDrawable.updateMaskShaderIfNeeded}。
 *
 * <p><b>为什么可以摘</b>：新版美学下卡片涟漪色本来就是 {@code @android:color/transparent}，
 * 按下没有可见反馈；旧版只有一层很淡的高亮。手表上按钮点击另有缩放/状态反馈，
 * 摘掉涟漪的观感损失远小于整页 OOM。
 *
 * <p><b>生效范围</b>：仅 {@code ActivityManager.isLowRamDevice()} 或 UI 形态为手表时，
 * 普通手机完全不碰（零遍历、零行为变化）。
 */
public final class CardRippleGuard {

    private static Boolean disabled;

    private CardRippleGuard() {
    }

    /** 当前设备是否需要摘涟漪（按进程缓存：形态与内存等级不会中途变化） */
    public static boolean isDisabled(Context context) {
        if (disabled != null) return disabled;
        boolean result = false;
        try {
            if (context != null) {
                ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                result = am != null && am.isLowRamDevice();
                if (!result) {
                    int uiMode = context.getResources().getConfiguration().uiMode
                            & Configuration.UI_MODE_TYPE_MASK;
                    result = uiMode == Configuration.UI_MODE_TYPE_WATCH;
                }
            }
        } catch (Throwable ignored) {
            //取不到就不动：宁可保留涟漪，也不要因为一次异常把页面拖崩
        }
        disabled = result;
        if (result) Logu.d("ripple", "低内存/手表形态：已摘除卡片按压涟漪（防 mask 位图 OOM）");
        return result;
    }

    /** 遍历整棵树摘涟漪；重复调用幂等（打过 tag 的卡片直接跳过） */
    public static void apply(View root) {
        if (root == null || !isDisabled(root.getContext())) return;
        applyTree(root);
    }

    /**
     * 给树里的 RecyclerView 装「子项 attach 即摘涟漪」的监听（幂等）。
     *
     * <p>评论/动态等列表的卡片是滚动中后挂的，只在页面 inflate 时遍历一次会漏掉。
     */
    public static void installOnLists(View root) {
        if (root == null || !isDisabled(root.getContext())) return;
        if (root instanceof RecyclerView) {
            final RecyclerView list = (RecyclerView) root;
            if (list.getTag(R.id.card_ripple_guard_list_installed) == null) {
                list.setTag(R.id.card_ripple_guard_list_installed, Boolean.TRUE);
                list.addOnChildAttachStateChangeListener(
                        new RecyclerView.OnChildAttachStateChangeListener() {
                            @Override
                            public void onChildViewAttachedToWindow(View view) {
                                apply(view);
                            }

                            @Override
                            public void onChildViewDetachedFromWindow(View view) {
                            }
                        });
            }
            for (int i = 0; i < list.getChildCount(); i++) apply(list.getChildAt(i));
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) installOnLists(group.getChildAt(i));
        }
    }

    private static void applyTree(View view) {
        applyTo(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                applyTree(group.getChildAt(i));
            }
        }
    }

    private static void applyTo(View view) {
        if (!(view instanceof MaterialCardView)) return;
        if (view.getTag(R.id.card_ripple_guard_applied) != null) return;
        view.setTag(R.id.card_ripple_guard_applied, Boolean.TRUE);
        MaterialCardView card = (MaterialCardView) view;
        try {
            //1) 涟漪色设成真透明（0x00000000）：RippleDrawable.tryRippleEnter 会直接返回，
            //   连 mask shader 都不会建
            card.setRippleColor(ColorStateList.valueOf(Color.TRANSPARENT));
            //2) API 23+ 的 foreground 就是那张涟漪层，直接摘掉；旧版卡片走 background 涟漪，
            //   颜色已透明，不会进入 ripple
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                card.setForeground(null);
            }
        } catch (Throwable ignored) {
            //个别 ROM 的 setForeground(null) 可能抛 NPE（Material 内部缓存未清），
            //此时保留原涟漪也比崩溃好
        }
    }
}