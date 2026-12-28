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
    public static final int COVER_TITLE_SIZE_DEFAULT = 13;
    private final boolean coverStyle;
    private final boolean fixedCoverRatio;

    public static int clampCoverTitleSize(int size) {
        return Math.max(10, Math.min(size, 24));
    }

    public static int coverTitleSize() {
        return clampCoverTitleSize(SharedPreferencesUtil.getInt(
                SharedPreferencesUtil.QOOKIE_COVER_TITLE_SIZE, COVER_TITLE_SIZE_DEFAULT));
    }

    TextView title, upName, viewCount, duration;
    ProgressBar progressLine;
    ImageView cover;
    String lastCoverUrl;   //包私有：同包 Adapter 在 onViewRecycled 时复位去重标记

    public VideoCardHolder(@NonNull View itemView) {
        super(itemView);
        title = itemView.findViewById(R.id.text_title);
        upName = itemView.findViewById(R.id.text_upname);
        viewCount = itemView.findViewById(R.id.text_viewcount);
        duration = itemView.findViewById(R.id.text_duration);
        progressLine = itemView.findViewById(R.id.progress_line);
        cover = itemView.findViewById(R.id.img_cover);
        coverStyle = itemView.findViewById(R.id.cover_shade) != null;
        if (coverStyle) fitAuthorIcon(upName);
        fixedCoverRatio = coverStyle || itemView.findViewById(R.id.grid_cover_frame) != null;
        PressFeedback.install(itemView);
    }

    // A 240px cover at 1.8x can leave only 19px for a 20px author glyph.
    // Reclaim the decorative icon first. Keep both strings and the user's marquee settings.
    static void fitAuthorIcon(TextView author) {
        android.graphics.drawable.Drawable icon = author.getCompoundDrawablesRelative()[0];
        if (icon == null) return;
        author.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            int withIcon = r - l - author.getPaddingLeft() - author.getPaddingRight()
                    - icon.getBounds().width() - author.getCompoundDrawablePadding();
            android.graphics.drawable.Drawable wanted = withIcon < 2 * author.getTextSize() ? null : icon;
            if (author.getCompoundDrawablesRelative()[0] != wanted)
                author.setCompoundDrawablesRelative(wanted, null, null, null);
        });
    }

    public void showVideoCard(VideoCard videoCard, Context context) {
        showVideoCard(videoCard, context, null);
    }

    @SuppressLint("SetTextI18n")
    public void showVideoCard(VideoCard videoCard, Context context, String highlightKeyword) {
        // VideoCardAdapter uses this overload (including highlighted search results).
        if (coverStyle) title.setTextSize(TypedValue.COMPLEX_UNIT_SP, coverTitleSize());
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
                    if (fixedCoverRatio) {
                        // The cover layout owns the aspect ratio and clips its corners.
                        GlideUtil.request(cover, videoCard.cover, 0, R.mipmap.placeholder);
                    } else {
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
