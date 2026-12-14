package com.RobinNotBad.BiliClient.ui.theme;

import android.app.ActivityManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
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
 * <p><b>不能整块摘 foreground</b>：Material 1.9 的卡片描边不是画在 background 上，而是
 * {@code foregroundContentDrawable}——foreground 是
 * {@code LayerDrawable[RippleDrawable, foregroundContentDrawable, 选中图标]}，
 * {@code setStrokeColor/Width} 只改其中的描边层。此前 guard 直接
 * {@code card.setForeground(null)}，把描边层一起摘了：手表/低内存设备上所有卡片描边消失，
 * 收藏夹选中行的强调色高亮也画不出来（2026-12-05 Android 9 手表反馈，一加 13 不触发 guard 故正常）。
 * 现在只把 LayerDrawable 里的 {@link RippleDrawable} 换成透明层，描边层留在 foreground 上。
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
        MaterialCardView card = (MaterialCardView) view;
        if (view.getTag(R.id.card_ripple_guard_applied) != null) return;
        //涟漪层是 Material 在 setClickable(true) 时才建的（foreground 换成带 RippleDrawable 的
        //LayerDrawable）。不可点时先不打 tag，等它可点后的 onStart/子项 attach 再处理；
        //若此刻就打 tag，之后才 setOnClickListener 的卡片会带着涟漪层永远漏掉。
        if (!card.isClickable()) return;
        view.setTag(R.id.card_ripple_guard_applied, Boolean.TRUE);
        try {
            //1) 涟漪色设成真透明：兼容 API<23（那时没有 foreground 层，涟漪是 compat drawable）
            card.setRippleColor(ColorStateList.valueOf(Color.TRANSPARENT));
            //2) API 23+ 只摘 LayerDrawable 里的 RippleDrawable 层；描边层必须留下
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                stripRippleLayer(card);
            }
        } catch (Throwable ignored) {
            //个别 ROM 上 Material 内部缓存未清时换层可能抛异常，此时保留原涟漪也比崩溃好
        }
    }

    /** 把卡片 foreground 里的涟漪层换成透明层，保留描边/选中图标层。 */
    @androidx.annotation.RequiresApi(23)
    private static void stripRippleLayer(MaterialCardView card) {
        Drawable foreground = card.getForeground();
        if (foreground instanceof InsetDrawable) {
            foreground = ((InsetDrawable) foreground).getDrawable();
        }
        if (!(foreground instanceof LayerDrawable)) return;
        LayerDrawable layers = (LayerDrawable) foreground;
        for (int i = 0; i < layers.getNumberOfLayers(); i++) {
            if (layers.getDrawable(i) instanceof RippleDrawable) {
                layers.setDrawable(i, new ColorDrawable(Color.TRANSPARENT));
            }
        }
    }
}