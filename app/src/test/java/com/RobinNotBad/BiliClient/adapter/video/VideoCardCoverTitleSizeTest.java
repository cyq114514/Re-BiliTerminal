package com.RobinNotBad.BiliClient.adapter.video;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.VideoCard;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/**
 * 封面卡片标题字号：「设置 → 界面设置 → 封面卡片标题字号」改完必须立刻反映到列表。
 *
 * <p>回归背景：字号原先只在 {@link VideoCardHolder} 构造函数里设一次，而 holder 由 RecyclerView
 * 复用、改设置返回列表不会重建，用户看到的一直是旧字号（要退出列表重进才生效）。
 * 这里钉住"每次绑定都按当前设置重设"，以及越界值被夹住。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 33)
public class VideoCardCoverTitleSizeTest {

    private static final String KEY = SharedPreferencesUtil.QOOKIE_COVER_TITLE_SIZE;

    @After
    public void clearSize() {
        SharedPreferencesUtil.removeValue(KEY);
    }

    private static Context themedContext() {
        return new ContextThemeWrapper(ApplicationProvider.getApplicationContext(),
                R.style.Theme_BiliClient);
    }

    private static VideoCardHolder coverHolder(Context context) {
        View root = LayoutInflater.from(context).inflate(R.layout.cell_video_list_cover, null);
        return new VideoCardHolder(root);
    }

    private static float spToPx(Context context, int sp) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp,
                context.getResources().getDisplayMetrics());
    }

    @Test
    public void newSizeTakesEffectOnNextBindWithoutRecreatingHolder() {
        Context context = themedContext();
        VideoCardHolder holder = coverHolder(context);
        VideoCard card = new VideoCard("标题", "UP", "1 万观看", "", 1L, "BV1", "video");

        SharedPreferencesUtil.putInt(KEY, 20);
        holder.showVideoCard(card, context);
        TextView title = holder.itemView.findViewById(R.id.text_title);
        assertEquals("绑定时应按当前设置设 20sp", spToPx(context, 20), title.getTextSize(), 0.6f);

        //同一个 holder 再绑一次（模拟用户回设置页改小后返回列表，holder 没被重建）
        SharedPreferencesUtil.putInt(KEY, 11);
        holder.showVideoCard(card, context);
        assertEquals("改小后同一次绑定就要生效", spToPx(context, 11), title.getTextSize(), 0.6f);
    }

    @Test
    public void defaultSizeIsThirteen() {
        Context context = themedContext();
        VideoCardHolder holder = coverHolder(context);
        holder.showVideoCard(new VideoCard("标题", "UP", "", "", 1L, "BV1", "video"), context);
        TextView title = holder.itemView.findViewById(R.id.text_title);
        assertEquals("缺省应为 13sp（与 cell_video_list_cover.xml 一致）",
                spToPx(context, VideoCardHolder.COVER_TITLE_SIZE_DEFAULT), title.getTextSize(), 0.6f);
    }

    @Test
    public void outOfRangeStoredValueIsClamped() {
        Context context = themedContext();
        VideoCardHolder holder = coverHolder(context);
        VideoCard card = new VideoCard("标题", "UP", "", "", 1L, "BV1", "video");

        //备份文件可能是手改的，SP 里的越界值不能直接把标题撑爆
        SharedPreferencesUtil.putInt(KEY, 200);
        holder.showVideoCard(card, context);
        TextView title = holder.itemView.findViewById(R.id.text_title);
        assertEquals("超过上限按 24sp 夹住", spToPx(context, VideoCardHolder.COVER_TITLE_SIZE_MAX),
                title.getTextSize(), 0.6f);

        SharedPreferencesUtil.putInt(KEY, 1);
        holder.showVideoCard(card, context);
        assertEquals("低于下限按 10sp 夹住", spToPx(context, VideoCardHolder.COVER_TITLE_SIZE_MIN),
                title.getTextSize(), 0.6f);
    }
}
