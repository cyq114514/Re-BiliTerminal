package com.RobinNotBad.BiliClient.adapter.video;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.PressFeedback;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;

import java.util.Locale;

public class VideoCardHolder extends RecyclerView.ViewHolder {
    /** 封面卡片标题默认字号（与 cell_video_list_cover.xml 的 13sp 一致）；设置-界面设置可调 */
    public static final int COVER_TITLE_SIZE_DEFAULT = 13;
    /** 可调范围：再小压在封面上的白字就读不出来了，再大会盖掉半个封面 */
    public static final int COVER_TITLE_SIZE_MIN = 10;
    public static final int COVER_TITLE_SIZE_MAX = 24;
    TextView title, upName, viewCount, duration;
    ProgressBar progressLine;
    ImageView cover;
    String lastCoverUrl;   //包私有：同包 Adapter 在 onViewRecycled 时复位去重标记
    /** qookie 封面铺满样式：封面定比 centerCrop，标题单行跑马灯 */
    private final boolean coverStyle;

    public VideoCardHolder(@NonNull View itemView) {
        super(itemView);
        title = itemView.findViewById(R.id.text_title);
        upName = itemView.findViewById(R.id.text_upname);
        viewCount = itemView.findViewById(R.id.text_viewcount);
        duration = itemView.findViewById(R.id.text_duration);
        progressLine = itemView.findViewById(R.id.progress_line);
        cover = itemView.findViewById(R.id.img_cover);
        //是否为封面布局由实际布局决定（封面布局有独有遮罩 cover_shade）：
        //这样不管开关状态如何变化，复用视图都不会错配。
        coverStyle = itemView.findViewById(R.id.cover_shade) != null;
        if (coverStyle && cover instanceof com.RobinNotBad.BiliClient.ui.widget.RatioImageView) {
            ((com.RobinNotBad.BiliClient.ui.widget.RatioImageView) cover).setRatio(GlideUtil.COVER_RATIO);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        }
        PressFeedback.install(itemView);
    }

    /** 封面卡片标题字号（sp）：缺省取 13，越界按范围夹住——SP 可能被备份文件改坏 */
    public static int coverTitleSize() {
        int size = SharedPreferencesUtil.getInt(
                SharedPreferencesUtil.QOOKIE_COVER_TITLE_SIZE, COVER_TITLE_SIZE_DEFAULT);
        if (size < COVER_TITLE_SIZE_MIN) return COVER_TITLE_SIZE_MIN;
        return Math.min(size, COVER_TITLE_SIZE_MAX);
    }

    public void showVideoCard(VideoCard videoCard, Context context) {
        if (coverStyle) {
            //标题字号只对封面卡片样式生效（左图右文的老布局仍用 XML 里的字号）。
            //必须每次绑定都设：holder 由 RecyclerView 复用，改完设置返回列表不会重建 holder，
            //只在构造函数里设会一直是旧字号，要退出列表重进才生效（用户反馈"改完没反应"）。
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, coverTitleSize());
        }
        showVideoCard(videoCard, context, null);
    }

    @SuppressLint("SetTextI18n")
    public void showVideoCard(VideoCard videoCard, Context context, String highlightKeyword) {
        String str_upName = videoCard.upName;
        if (str_upName == null || str_upName.isEmpty()) {
            upName.setVisibility(View.GONE);
        } else {
            //置 GONE 的分支必须有 VISIBLE 恢复：ViewHolder 复用后 UP 主名会永久消失
            upName.setVisibility(View.VISIBLE);
            upName.setText(str_upName);
        }

        String str_viewCount = videoCard.view;
        if (videoCard.progress > 0) {
            //观看进度优先展示（历史/稍后再看），覆盖播放量文案
            viewCount.setVisibility(View.VISIBLE);
            viewCount.setText("看到" + StringUtil.toTime(videoCard.progress));
        } else if (str_viewCount == null || str_viewCount.isEmpty()) {
            viewCount.setVisibility(View.GONE);
        } else {
            viewCount.setVisibility(View.VISIBLE);
            viewCount.setText(str_viewCount);
        }

        //时长角标：模型里 0 表示未知（搜索/部分来源解析不到），不显示占位
        if (duration != null) {
            if (videoCard.duration > 0) {
                duration.setVisibility(View.VISIBLE);
                duration.setText(StringUtil.toTime(videoCard.duration));
            } else {
                duration.setVisibility(View.GONE);
            }
        }
        //观看进度线：只有同时有 progress 和 duration 才算得出比例
        if (progressLine != null) {
            if (videoCard.progress > 0 && videoCard.duration > 0) {
                int percent = Math.min(100,
                        Math.round(videoCard.progress * 100f / videoCard.duration));
                progressLine.setProgress(percent);
                progressLine.setVisibility(View.VISIBLE);
            } else {
                progressLine.setProgress(0);
                progressLine.setVisibility(View.GONE);
            }
        }

        try {
            //第三方源条目没有封面：直接占位图，不走 GlideUtil.url（它会无条件拼 B 站 CDN 后缀，
            //对空地址会生成一个必然 404 的 URL，每次绑定都白发一次请求）
            if (videoCard.cover == null || videoCard.cover.isEmpty()) {
                lastCoverUrl = null;
                cover.setImageResource(R.mipmap.placeholder);
            } else if (videoCard.type != null && videoCard.type.startsWith("third")) {
                //第三方/Bangumi 封面是原始 URL：GlideUtil.request 内部仍会调 url() 拼 B 站 CDN 后缀
                //（实测表现就是「卡片一直是占位图」），这里必须直接走 Glide
                if (!videoCard.cover.equals(lastCoverUrl)) {
                    lastCoverUrl = videoCard.cover;
                    com.bumptech.glide.Glide.with(cover)
                            .load(videoCard.cover)
                            .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.AUTOMATIC)
                            .placeholder(R.mipmap.placeholder)
                            .error(R.mipmap.placeholder)
                            .centerCrop()
                            .into(cover);
                }
            } else {
                String coverUrl = GlideUtil.url(videoCard.cover);
                if (!coverUrl.equals(lastCoverUrl)) {
                    lastCoverUrl = coverUrl;
                    if (coverStyle) {
                        //qookie 封面样式：16:10 铺满、不要图片自身圆角（圆角交给卡片容器），
                        //不走 requestCover（它会按 NEW_UI_DESIGN 把 ratio/scaleType 改回去）
                        GlideUtil.request(cover, videoCard.cover, 0, R.mipmap.placeholder);
                    } else {
                        //新版美学：16:10 CenterCrop + 10dp 圆角；旧版 fitCenter（requestCover 内按开关切换）
                        GlideUtil.requestCover(cover, videoCard.cover, R.mipmap.placeholder);
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }

        title.setText(buildTitle(videoCard, highlightKeyword));
    }

    /** 标题前缀（直播/系列/第三方）与搜索命中词共用一套 span，避免两套 setSpan 互相覆盖 */
    private CharSequence buildTitle(VideoCard videoCard, String highlightKeyword) {
        String raw = StringUtil.htmlToString(videoCard.title);
        String prefix = null;
        switch (videoCard.type == null ? "" : videoCard.type) {
            case "live":
                prefix = "[直播]";
                break;
            case "series":
                prefix = "[系列]";
                break;
            case "third_source":
                //第三方源条目：标题前加标记，避免和 B 站结果混淆（用户点进去才知道是外站）
                prefix = "[第三方] ";
                break;
            case "third_bgm":
                //Bangumi 条目补漏：B 站没有的番剧，点进去再选站点片源
                prefix = "[番剧库] ";
                break;
            default:
                break;
        }

        boolean hasHighlight = highlightKeyword != null && !highlightKeyword.trim().isEmpty();
        //普通列表（无前缀、无命中词）直接返回纯文本，不额外构造 Spannable
        if (prefix == null && !hasHighlight) return raw;

        String full = prefix == null ? raw : prefix + raw;
        SpannableString span = new SpannableString(full);
        int primary = ThemeManager.getPrimary();
        if (prefix != null) {
            span.setSpan(new ForegroundColorSpan(primary), 0, prefix.length(),
                    Spanned.SPAN_INCLUSIVE_EXCLUSIVE);
        }
        if (hasHighlight) {
            String lower = full.toLowerCase(Locale.US);
            String key = highlightKeyword.trim().toLowerCase(Locale.US);
            int from = 0;
            while (from <= lower.length() - key.length()) {
                int index = lower.indexOf(key, from);
                if (index < 0) break;
                span.setSpan(new ForegroundColorSpan(primary), index, index + key.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                from = index + key.length();
            }
        }
        return span;
    }
}
