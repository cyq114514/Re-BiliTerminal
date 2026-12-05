package com.RobinNotBad.BiliClient.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardHolder;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.StringUtil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 视频卡封面信息层：duration 角标与 progress 细线按模型显示/隐藏。
 *
 * <p>布局新增了 ProgressBar 与角标，这里同时验证 inflate 与绑定逻辑，
 * 避免“有字段但控件没接上”或 0 时长仍然显示 00:00 的回归。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class VideoCardDurationLayoutTest {

    private VideoCardHolder holder() {
        Context context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        View root = LayoutInflater.from(context).inflate(R.layout.cell_video_list, null);
        return new VideoCardHolder(root);
    }

    @Test
    public void knownDurationAndProgressAreShown() {
        VideoCardHolder holder = holder();
        Context context = ApplicationProvider.getApplicationContext();
        VideoCard card = new VideoCard("标题", "UP", "1 万观看", "", 1L, "BV1", "video");
        card.duration = 754;   // 12:34
        card.progress = 377;   // 50%

        holder.showVideoCard(card, context);

        TextView duration = holder.itemView.findViewById(R.id.text_duration);
        ProgressBar progress = holder.itemView.findViewById(R.id.progress_line);
        assertEquals(View.VISIBLE, duration.getVisibility());
        assertEquals(StringUtil.toTime(754), duration.getText().toString());
        assertEquals(View.VISIBLE, progress.getVisibility());
        assertEquals(50, progress.getProgress());
    }

    @Test
    public void unknownDurationHidesBadgeAndProgress() {
        VideoCardHolder holder = holder();
        Context context = ApplicationProvider.getApplicationContext();
        VideoCard card = new VideoCard("标题", "UP", "1 万观看", "", 2L, "BV2", "video");
        card.duration = 0;
        card.progress = 30;

        holder.showVideoCard(card, context);

        TextView duration = holder.itemView.findViewById(R.id.text_duration);
        ProgressBar progress = holder.itemView.findViewById(R.id.progress_line);
        assertEquals(View.GONE, duration.getVisibility());
        assertEquals(View.GONE, progress.getVisibility());
        assertTrue(progress.getProgress() == 0);
    }
}