package com.RobinNotBad.BiliClient.ui.theme;

import android.app.Dialog;
import android.view.Window;

import com.RobinNotBad.BiliClient.R;

/**
 * 弹窗视觉/动效的统一挂载点。
 *
 * <p>弹窗的底色、圆角、描边已经在布局与主题里（{@code dialog_bg} / 10dp / 0.5dp），
 * 这里只补两件以前没有统一的事情：
 * <ol>
 *   <li>出现/退出的窗口动效（{@code re_dialog_enter/exit}）；</li>
 *   <li>用户关掉「界面过渡动画」时<b>不</b>挂动效。</li>
 * </ol>
 *
 * <p><b>不改任何尺寸计算</b>：{@code AdaptiveDialog.applySize()} 的圆屏几何属于另一个窗口的
 * 责任范围，本类只碰 window animation 属性。
 */
public final class DialogStyle {

    private DialogStyle() {
    }

    /**
     * 给已创建的 Dialog 挂统一动效。可重复调用（幂等）。
     */
    public static void apply(Dialog dialog) {
        if (dialog == null) return;
        try {
            Window window = dialog.getWindow();
            if (window == null) return;
            if (DesignTokens.duration(DesignTokens.DURATION_ENTER_MS) <= 0) {
                window.setWindowAnimations(0);
                return;
            }
            window.setWindowAnimations(R.style.Animation_ReDialog);
        } catch (Throwable ignored) {
            //动效挂载失败只影响观感，不能让弹窗打不开
        }
    }
}
