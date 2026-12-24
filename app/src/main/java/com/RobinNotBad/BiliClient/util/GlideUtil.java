package com.RobinNotBad.BiliClient.util;


import android.graphics.drawable.Drawable;
import android.widget.ImageView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.TransitionOptions;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.resource.bitmap.CenterCrop;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions;
import com.bumptech.glide.request.RequestOptions;
import com.bumptech.glide.request.transition.DrawableCrossFadeFactory;
import com.RobinNotBad.BiliClient.ui.widget.RatioImageView;

public class GlideUtil {
    public static final int QUALITY_HIGH = 80;
    public static final int QUALITY_LOW = 25;
    public static final int MAX_W_HIGH = 1024;
    public static final int MAX_W_LOW = 512;
    //新版美学封面：16:10 裁切 + 6dp 圆角
    public static final float COVER_RATIO = 1.6f;
    /**
     * 封面圆角。注意<b>不能</b>取 10dp（= card_round_new）：列表封面在卡片内左右各内缩 10dp，
     * 与卡片自己的 10dp 圆角形成"套弧"。左缘两道弧相距只有 10dp，看上去就是左边被放大了一圈，
     * 右缘没有外弧作参照反而显小——用户反馈的"推荐封面 R 角左边大右边小"（2026-11-29）。
     * 6dp 让封面弧明显小于卡片弧，左右两侧看到的都是一道 6dp 内弧，观感一致。
     * （内容图/动态图不走卡片嵌套，仍按 P1-6 统一 10dp，见各 ImageFilterView 的 app:round。）
     */
    public static final int COVER_ROUND_DP = 6;

    public static String url(String url) {
        //接口字段缺失（Reply.sender.avatar、VideoCard.cover 等为 null）是常态而非异常，
        //调用方遍布各 Adapter 且大多没有 try 包裹：null 直接 NPE 崩列表
        if (url == null || url.isEmpty()) return "";
        if (!url.startsWith("http") || url.endsWith("gif") || url.contains("@") || url.contains("afdian"))
            return url;
        if (SharedPreferencesUtil.getBoolean("image_request_jpg", false)) {
            if (url.endsWith("jpeg") || url.endsWith("jpg")) return url;
            return url + "@0e_"
                    + QUALITY_LOW + "q_"
                    //+ MAX_H_LOW + "h_"
                    + MAX_W_LOW + "w.jpeg";
        } else {
            if (url.endsWith("webp")) return url;
            return url + "@0e_"
                    + QUALITY_LOW + "q_"
                    //+ MAX_H_LOW + "h_"
                    + MAX_W_LOW + "w.webp";
        }
    }

    public static String url_hq(String url) {
        if (url == null || url.isEmpty()) return "";
        if (!url.startsWith("http") || url.endsWith("gif") || url.contains("@") || url.contains("afdiancdn.com"))
            return url;
        if (SharedPreferencesUtil.getBoolean("image_request_jpg", false)) {
            if (url.endsWith("jpeg") || url.endsWith("jpg")) return url;
            return url + "@0e_"
                    + QUALITY_HIGH + "q_"
                    //+ MAX_H_HIGH + "h_"
                    + MAX_W_HIGH + "w.jpeg";
        } else {
            if (url.endsWith("webp")) return url;
            return url + "@0e_"
                    + QUALITY_HIGH + "q_"
                    //+ MAX_H_HIGH + "h_"
                    + MAX_W_HIGH + "w.webp";
        }
    }

    /**
     * 加载前的最后一道判活。
     *
     * <p>{@code Glide.with(view)} 拿到的是 View 的 context，只要宿主 Activity 已经
     * destroy（网络回调比页面活得久），Glide 内部 {@code assertNotDestroyed} 会直接抛
     * {@code IllegalArgumentException: You cannot start a load for a destroyed activity}。
     * 这类崩溃本身没有任何业务含义——图不要了就行，不能让它把进程带走。
     *
     * <p>只在入口判活、不改调用方语义：真正的修法是各页面回调里也判活（见各 Activity 的
     * observe 回调），这里是最广的一层兜底（列表/详情/评论区共 40+ 个调用点）。
     */
    private static boolean skipIfHostDead(ImageView view) {
        return view == null || !ToolsUtil.isHostAlive(view.getContext());
    }

    public static void request(ImageView view, String url, int placeholder) {
        if (skipIfHostDead(view)) return;
        Glide.with(view).asDrawable().load(url(url))
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .format(DecodeFormat.PREFER_RGB_565)
                .transition(GlideUtil.getTransitionOptions())
                .placeholder(placeholder)
                .error(placeholder)
                .into(view);
    }

    public static void requestRound(ImageView view, String url, int placeholder) {
        if (skipIfHostDead(view)) return;
        Glide.with(view).asDrawable().load(url(url))
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .format(DecodeFormat.PREFER_RGB_565)
                .transition(GlideUtil.getTransitionOptions())
                .placeholder(placeholder)
                .error(placeholder)
                .apply(RequestOptions.circleCropTransform())
                .into(view);
    }

    /**
     * 外站头像的圆形加载：地址原样加载，不拼 B 站 CDN 后缀。
     *
     * <p>{@link #requestRound} 会经 {@link #url(String)} 追加 {@code @0e_..q_..w.webp}，
     * 外站（如 HiWear 头像）会直接 404，因此单独提供不加工地址的圆形入口。
     */
    public static void requestRoundRaw(ImageView view, String rawUrl, int placeholder) {
        if (skipIfHostDead(view)) return;
        Glide.with(view).asDrawable().load(rawUrl == null ? "" : rawUrl)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .format(DecodeFormat.PREFER_RGB_565)
                .transition(GlideUtil.getTransitionOptions())
                .placeholder(placeholder)
                .error(placeholder)
                .apply(RequestOptions.circleCropTransform())
                .into(view);
    }

    /**
     * 原始 URL 加载：与 {@link #request} 同一道宿主判活，但<b>不做 B 站 CDN 后缀拼接</b>。
     *
     * <p>第三方源 / Bangumi 的封面是外站原图，走 {@link #url(String)} 会被拼上
     * {@code @0e_..q_..w.webp}，B 站 CDN 参数在外站必然 404（表现是永远占位图）。
     * 这里直接用调用方给的原始地址，同时补上此前绕过的 destroyed/activity 判活。
     */
    public static void requestRaw(ImageView view, String rawUrl, int placeholder) {
        if (skipIfHostDead(view)) return;
        Glide.with(view).asDrawable().load(rawUrl)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .format(DecodeFormat.PREFER_RGB_565)
                .transition(GlideUtil.getTransitionOptions())
                .placeholder(placeholder)
                .error(placeholder)
                .centerCrop()
                .into(view);
    }

    //封面 RequestOptions 按模式缓存：每次绑定都 new 太浪费（Glide 官方建议复用）。
    //volatile + synchronized 双检：万一未来从池线程调用也不会读到半初始化状态
    private static volatile RequestOptions coverOptionsNew;
    private static volatile RequestOptions coverOptionsClassic;

    private static RequestOptions coverOptions(boolean newUi) {
        if (newUi) {
            RequestOptions options = coverOptionsNew;
            if (options == null) {
                synchronized (GlideUtil.class) {
                    if (coverOptionsNew == null)
                        coverOptionsNew = new RequestOptions().transforms(
                                new CenterCrop(), new RoundedCorners(ToolsUtil.dp2px(COVER_ROUND_DP)));
                    options = coverOptionsNew;
                }
            }
            return options;
        }
        RequestOptions options = coverOptionsClassic;
        if (options == null) {
            synchronized (GlideUtil.class) {
                if (coverOptionsClassic == null)
                    coverOptionsClassic = RequestOptions.bitmapTransform(new RoundedCorners(ToolsUtil.dp2px(5)));
                options = coverOptionsClassic;
            }
        }
        return options;
    }

    //列表封面统一入口：新版美学下 16:10 CenterCrop + 10dp 圆角（Re-WearBili 语言）；
    //关闭新版时恢复旧版 fitCenter 自适应 + 5dp 圆角
    public static void requestCover(ImageView view, String url, int placeholder) {
        requestCoverInternal(view, url(url), placeholder);
    }

    /**
     * 第三方源/本地文件封面：地址原样加载。
     *
     * <p>{@link #requestCover} 会调用 {@link #url(String)} 给 http 图片追加 B 站处理参数
     * （{@code @...q_...w.webp}），源站图会直接 404；第三方封面必须走这个入口。
     */
    public static void requestCoverRaw(ImageView view, String url, int placeholder) {
        requestCoverInternal(view, url == null ? "" : url, placeholder);
    }

    private static void requestCoverInternal(ImageView view, String modelUrl, int placeholder) {
        if (skipIfHostDead(view)) return;
        boolean newUi = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.NEW_UI_DESIGN, true);
        if (view instanceof RatioImageView) {
            ((RatioImageView) view).setRatio(newUi ? COVER_RATIO : 0f);
        }
        if (newUi) {
            view.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Glide.with(view).asDrawable().load(modelUrl)
                    .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                    .format(DecodeFormat.PREFER_RGB_565)
                    .transition(GlideUtil.getTransitionOptions())
                    .placeholder(placeholder)
                .error(placeholder)
                    .apply(coverOptions(true))
                    .into(view);
        } else {
            //旧版观感：fitCenter 自适应 + 5dp 圆角（与历史版本各封面调用点的 RoundedCorners(5) 一致）
            view.setScaleType(ImageView.ScaleType.FIT_CENTER);
            Glide.with(view).asDrawable().load(modelUrl)
                    .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                    .format(DecodeFormat.PREFER_RGB_565)
                    .transition(GlideUtil.getTransitionOptions())
                    .placeholder(placeholder)
                .error(placeholder)
                    .apply(coverOptions(false))
                    .into(view);
        }
    }

    /**
     * 带圆角的普通加载。
     *
     * <p>{@code roundCorners <= 0} 时不能套 {@link RoundedCorners}：它的构造器要求半径大于 0，
     * 传 0 会抛 {@code IllegalArgumentException: roundingRadius must be greater than 0}
     * （短视频全屏封面就是这么崩的）。0 现在表示"不要圆角"。
     */
    public static void request(ImageView view, String url, int roundCorners, int placeholder) {
        if (skipIfHostDead(view)) return;
        if (roundCorners <= 0) {
            Glide.with(view).asDrawable().load(url(url))
                    .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                    .format(DecodeFormat.PREFER_RGB_565)
                    .transition(GlideUtil.getTransitionOptions())
                    .placeholder(placeholder)
                .error(placeholder)
                    .into(view);
            return;
        }
        Glide.with(view).asDrawable().load(url(url))
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .format(DecodeFormat.PREFER_RGB_565)
                .transition(GlideUtil.getTransitionOptions())
                .placeholder(placeholder)
                .error(placeholder)
                .apply(RequestOptions.bitmapTransform(new RoundedCorners(ToolsUtil.dp2px(roundCorners))))
                .into(view);
    }

    //淡入工厂复用（Glide 官方建议）：每图 new 一个此前是纯浪费；开关两态懒初始化
    private static volatile DrawableCrossFadeFactory crossFadeFactory;

    public static TransitionOptions<?, ? super Drawable> getTransitionOptions() {
        if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.LOAD_TRANSITION, true)) {
            DrawableCrossFadeFactory factory = crossFadeFactory;
            if (factory == null) {
                synchronized (GlideUtil.class) {
                    if (crossFadeFactory == null)
                        crossFadeFactory = new DrawableCrossFadeFactory.Builder(300).setCrossFadeEnabled(true).build();
                    factory = crossFadeFactory;
                }
            }
            return DrawableTransitionOptions.with(factory);
        } else {
            return new DrawableTransitionOptions();
        }
    }
}
