package com.RobinNotBad.BiliClient.util;

import android.animation.AnimatorInflater;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.View;
import android.widget.ImageView;

import androidx.annotation.DrawableRes;
import androidx.vectordrawable.graphics.drawable.VectorDrawableCompat;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;

import java.lang.reflect.Field;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

//2023-07-25

public class ToolsUtil {

    public static int dp2px(float dpValue) {
        final float scale = BiliTerminal.context.getResources().getDisplayMetrics().density;
        return (int) (dpValue * scale + 0.5f);
    }

    public static int sp2px(float spValue) {
        final float fontScale = BiliTerminal.context.getResources()
                .getDisplayMetrics().scaledDensity;
        return (int) (spValue * fontScale + 0.5f);
    }

    /** 出厂密度解析结果缓存：进程生命周期内不会变；0 表示尚未解析（解析结果一定 &gt; 0）。 */
    private static int cachedStableDensityDpi = 0;

    /**
     * 出厂密度（{@code ro.sf.lcd_density} 对应的 dpi），用来把屏幕像素还原成「物理 dp」，
     * 不受应用内「界面缩放」影响。
     *
     * <p><b>为什么不能读当前 Resources 的 densityDpi</b>：本应用的「界面缩放」就是改
     * {@code configuration.densityDpi}（见 {@link BiliTerminal#getFitDisplayContext} 与
     * {@code BaseActivity#setDensity}），拿它折算等于把判定阈值一起放大，结论会随缩放漂移。
     *
     * <p><b>为什么不能直接写 {@link DisplayMetrics#DENSITY_DEVICE_STABLE}</b>：这个字段是
     * <b>API 24（Android 7.0）才加的公开 API</b>，而本项目 minSdk=19。compileSdk 33 的
     * android.jar 里有它，所以编译能过；但 4.4~6.0 的 framework.jar 里没有，运行时第一次执行到
     * 那条 getstatic 就抛 {@link NoSuchFieldError}——它是 {@link Error}，
     * {@code catch (Exception)} 兜不住，直接闪退。1.4.4 在 Android 4.4 上打开播放页必崩
     * （{@code No static field DENSITY_DEVICE_STABLE ... at
     * PlayerActivity.isCompactLandscapeScreen}）。
     *
     * <p>所以这里一律走反射：API 24+ 读 {@code DENSITY_DEVICE_STABLE}，19~23 读老名字
     * {@code DENSITY_DEVICE}（KitKat 起就有，取值同样是 {@code ro.sf.lcd_density}）。
     * 个别裁剪 ROM 把这两个静态字段都删了时逐级退：{@code Resources.getSystem()} 的
     * densityDpi（4.4 的系统资源未初始化、读到 0 会继续往下退）、当前 Context 的 densityDpi，
     * 最后按 160 处理——宁可把矮屏判成普通屏，也不能再崩。
     *
     * @param context 可选；为 null 时用 {@link BiliTerminal#context} 兜底
     */
    public static int getStableDensityDpi(Context context) {
        int cached = cachedStableDensityDpi;
        if (cached > 0) return cached;

        int fromStableField = readStaticIntField(DisplayMetrics.class, "DENSITY_DEVICE_STABLE");
        int fromLegacyField = readStaticIntField(DisplayMetrics.class, "DENSITY_DEVICE");
        int fromSystemResources = 0;
        try {
            fromSystemResources = Resources.getSystem().getDisplayMetrics().densityDpi;
        } catch (Throwable ignored) {
            //读个密度而已，拿不到就继续退下一档，绝不能把页面带崩
        }
        int fromAppResources = 0;
        try {
            Context ctx = context != null ? context : BiliTerminal.context;
            if (ctx != null) fromAppResources = ctx.getResources().getDisplayMetrics().densityDpi;
        } catch (Throwable ignored) {
            //同上：任何异常都在这里吞掉
        }

        int dpi = resolveStableDensityDpi(fromStableField, fromLegacyField,
                fromSystemResources, fromAppResources);
        cachedStableDensityDpi = dpi;
        Logu.d("density", "出厂密度=" + dpi + "dpi（stable=" + fromStableField
                + " legacy=" + fromLegacyField + " system=" + fromSystemResources
                + " app=" + fromAppResources + "）");
        return dpi;
    }

    /**
     * {@link #getStableDensityDpi} 的纯函数部分：按「出厂字段 → 老字段 → 系统资源 → 应用资源」
     * 取第一个正值，全都没有时按 {@link DisplayMetrics#DENSITY_MEDIUM}（160）处理。
     *
     * <p>抽出来是为了 JVM 单测能直接断言候选顺序——Robolectric 只有 API 33 的 framework，
     * 造不出「4.4 没有 DENSITY_DEVICE_STABLE」的现场，但候选顺序本身是可以断言的。
     */
    static int resolveStableDensityDpi(int stableFieldDpi, int legacyFieldDpi,
                                       int systemResourcesDpi, int appResourcesDpi) {
        if (stableFieldDpi > 0) return stableFieldDpi;
        if (legacyFieldDpi > 0) return legacyFieldDpi;
        if (systemResourcesDpi > 0) return systemResourcesDpi;
        if (appResourcesDpi > 0) return appResourcesDpi;
        return DisplayMetrics.DENSITY_MEDIUM;
    }

    /**
     * 反射读一个 {@code public static int} 字段；读不到（字段不存在 / 隐藏 API 策略拦截 /
     * 类型不符）一律返回 0，交给调用方退下一档。
     *
     * <p>必须 {@code catch (Throwable)}：低版本 framework.jar 里缺字段时抛的是
     * {@link NoSuchFieldError}（Error），另外还有 {@link IllegalAccessError}、
     * Android 9+ 隐藏 API 拦截等非 Exception 分支。
     */
    private static int readStaticIntField(Class<?> owner, String fieldName) {
        try {
            Field field = owner.getField(fieldName);
            Object value = field.get(null);
            if (value instanceof Integer) {
                int dpi = (Integer) value;
                if (dpi > 0) return dpi;
            }
        } catch (Throwable ignored) {
            //拿不到就当没有，由调用方逐级兜底
        }
        return 0;
    }

    /**
     * 加载矢量图标。
     *
     * <p>API 24 以下必须走 {@link VectorDrawableCompat}：framework 的 VectorDrawable 在
     * 21~23 不认 {@code android:fillType="evenOdd"}，投币/收藏这类「圆底 + 镂空字形」的图标
     * 会把镂空处一起填实，渲染成一块实心圆盘（2026-11-21 反馈：sdk21 投币/收藏后的图标）。
     * API 24+ 直接 setImageResource，与原实现完全一致。
     */
    /**
     * 互动按钮的激活态图标原本把 {@code @color/bili_pink} 写死在矢量里，
     * 自定义主题下点赞/投币/收藏会残留旧粉。这里按统一入口运行时着色；
     * 切回未激活图标时清掉 filter，避免 ImageView 复用时把旧色带到其它状态。
     */
    private static boolean isActiveActionIcon(@DrawableRes int resId) {
        return resId == R.drawable.icon_like_1
                || resId == R.drawable.icon_coin_1
                || resId == R.drawable.icon_fav_1
                || resId == R.drawable.icon_reply_like1;
    }

    private static boolean isInactiveActionIcon(@DrawableRes int resId) {
        return resId == R.drawable.icon_like_0
                || resId == R.drawable.icon_coin_0
                || resId == R.drawable.icon_fav_0
                || resId == R.drawable.icon_reply_like0;
    }

    private static void applyActionIconTint(ImageView view, @DrawableRes int resId) {
        if (isActiveActionIcon(resId)) {
            view.setColorFilter(ThemeManager.getPrimary(), PorterDuff.Mode.SRC_IN);
        } else if (isInactiveActionIcon(resId)) {
            view.clearColorFilter();
        }
    }

    public static void setVectorIcon(ImageView view, @DrawableRes int resId) {
        if (view == null) return;
        if (Build.VERSION.SDK_INT >= 24) {
            view.setImageResource(resId);
            applyActionIconTint(view, resId);
            return;
        }
        //API 19~23 的兜底：VectorDrawableCompat 内部走 Resources.getXml()，如果这个 ID
        //在该设备/资源优化下解析成了 PNG（AAPT 会给 fillType 等 API24 属性生成 v24-only
        //矢量 + 低版本 PNG），会抛 Resources$NotFoundException。图标加载失败绝不能把
        //整个页面带崩，退回 setImageResource 至少还能显示 PNG。
        try {
            Drawable compat = VectorDrawableCompat.create(
                    view.getResources(), resId, view.getContext().getTheme());
            if (compat != null) {
                view.setImageDrawable(compat);
                applyActionIconTint(view, resId);
                return;
            }
        } catch (Throwable t) {
            Logu.e("vector", "compat 加载失败，回退 PNG：" + t);
        }
        view.setImageResource(resId);
        applyActionIconTint(view, resId);
    }

    /**
     * 给自绘卡片补上「按压缩放」反馈（0.9 倍 / 150ms，与 CardStyle 的卡片同一套）。
     *
     * <p><b>为什么必须走代码而不是 XML</b>：{@code android:stateListAnimator} 是 API 21 引入的属性，
     * 本项目 minSdk=19，AAPT2 在 link 阶段会把它从 layout XML 里剥掉——实测 dump APK 后
     * {@code cell_menu_grid} 与 {@code cell_episode_card} 里都没有该属性，而 styles.xml 的
     * CardStyle 里保留了（style 不参与这层剥离）。所以布局里写了也等于没写。
     *
     * <p><b>为什么 API&lt;23 不走 stateListAnimator</b>：Android 5.x 上加载「selector item 是 &lt;set&gt;」的
     * stateListAnimator 会命中 AnimatorSet.clone 共享 Node.mTmpClone 的平台竞态 NPE
     * （1.3.9 的 Android 5.1 SettingMainActivity 闪退，见 notes/platform.md §1）。
     * 样式侧已在 values-v21 把 CardStyle/ButtonStyle 的 animator 关掉，代码侧从 23 起才启用；
     * 19~22 退回 {@link PressFeedback} 的触摸缩放（不用平台 AnimatorSet）。
     *
     * @param view 已经可点的卡片根视图
     */
    public static void applyPressScale(View view) {
        if (view == null) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            PressFeedback.install(view);
            return;
        }
        try {
            view.setStateListAnimator(AnimatorInflater.loadStateListAnimator(
                    view.getContext(), R.animator.press_scale));
        } catch (Throwable t) {
            //拿不到动画就维持无反馈，绝不影响点击；留一条日志便于真机排查
            Logu.e("press-scale", "加载按压缩放失败：" + t);
        }
    }

    public static String md5(String plainText) {
        byte[] secretBytes;
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            md.update(plainText.getBytes(java.nio.charset.StandardCharsets.UTF_8));   //平台默认字符集下不同设备签名结果可能不同
            secretBytes = md.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("没有md5这个算法！");
        }
        //必须补足 32 位：MD5 首字节 <0x10 时 BigInteger.toString(16) 会少 0（甚至少两位），
        //而 B 站 sign/w_rid 是定长 32 位小写十六进制，少一位签名就随机失效。
        //原实现用 `i < 32 - md5code.length()` 边插边改长度，最多只补一个 0（实测 0832… 仍 31 位）。
        String hex = new BigInteger(1, secretBytes).toString(16);
        while (hex.length() < 32) {
            hex = "0" + hex;
        }
        return hex;
    }


    /**关于页"更新细节"：显示当前版本（日志数据第一条）的更新条目，数据源见 {@link UpdateLog}。*/
    public static String getUpdateLog(Context context) {
        StringBuilder str = new StringBuilder();
        String[] logItems = UpdateLog.currentItems();
        for (int i = 0; i < logItems.length; i++)
            str.append("\n").append((i + 1)).append(".").append(logItems[i]);
        return str.toString();
    }

    public static boolean isDebugBuild() {
        return BuildConfig.BETA;
    }

    /**
     * 宿主 Activity 是否还活着（未 finish、未 destroy）。
     *
     * <p>用来在异步回调里做最后一次判活：Glide 的 {@code with(view)} 一旦拿到已销毁的 Activity
     * 会直接抛 {@code IllegalArgumentException}（"You cannot start a load for a destroyed activity"），
     * 而这类崩溃全部来自「网络回来了、页面已经没了」的回调。
     *
     * <p>沿 {@link ContextWrapper} 链往上找 Activity（View 的 context 常常是包了 Activity 的
     * ContextThemeWrapper，直接 instanceof 判断会漏）；找不到 Activity（Application 上下文、
     * ApplicationContext 包装等）一律视为可用，交给 Glide 自己处理。
     */
    public static boolean isHostAlive(Context context) {
        Context current = context;
        //防御性上限：正常的包装层级不会超过 3~4 层，防止异常的自引用 Context 死循环
        for (int depth = 0; current != null && depth < 8; depth++) {
            if (current instanceof Activity) {
                Activity activity = (Activity) current;
                if (activity.isDestroyed()) return false;
                return !activity.isFinishing();
            }
            if (!(current instanceof ContextWrapper)) return true;
            current = ((ContextWrapper) current).getBaseContext();
        }
        return true;
    }

    /**把 ARGB 颜色转成弹幕协议的 RGB888 整数（白色应为 16777215）。*/
    public static int getRgb888(int color) {
        return ((color >> 16) & 0xff) << 16 | ((color >> 8) & 0xff) << 8 | (color & 0xff);
    }

}
