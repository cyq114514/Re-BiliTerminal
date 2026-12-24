package com.RobinNotBad.BiliClient.activity.video.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.adapter.video.LocalVideoAdapter;
import com.RobinNotBad.BiliClient.model.LocalVideo;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

/** 缓存页「刷视频」入口：卡片存在、只有主页有视频缓存时显示、点击回调宿主。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class OfflineFeedEntryTest {

    @Test
    public void feedEntryCardExistsBelowListenVideoEntry() {
        ContextThemeWrapper context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(), R.style.Theme_BiliClient);
        View header = LayoutInflater.from(context).inflate(R.layout.cell_local_header, null);
        View feed = header.findViewById(R.id.local_feed_entry);
        assertNotNull("列表头必须有刷视频入口", feed);
        assertNotNull("刷视频卡内层标题必须能从自己的根找到", feed.findViewById(R.id.audioEntryTitle));
        assertNotNull("听视频入口不能丢", header.findViewById(R.id.local_video_entry));
    }

    @Test
    public void feedEntryVisibleOnMainListAndHiddenInAudioOnlyMode() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        ContextThemeWrapper context = new ContextThemeWrapper(activity, R.style.Theme_BiliClient);
        ArrayList<LocalVideo> items = new ArrayList<>(Collections.singletonList(new LocalVideo()));
        LocalVideoAdapter adapter = new LocalVideoAdapter(context, items);
        AtomicInteger clicks = new AtomicInteger();
        adapter.setOnFeedEntryClickListener(clicks::incrementAndGet);
        adapter.setOnSearchClickListener(() -> {});
        adapter.setListState("", true, false, false);
        RecyclerView.ViewHolder header = adapter.onCreateViewHolder(new FrameLayout(context), 1);
        adapter.onBindViewHolder(header, 0);

        View feed = header.itemView.findViewById(R.id.local_feed_entry);
        assertEquals(View.VISIBLE, feed.getVisibility());
        assertTrue(feed.performClick());
        assertEquals(1, clicks.get());

        LocalVideoAdapter audioAdapter = new LocalVideoAdapter(context, items, true);
        RecyclerView.ViewHolder audioHeader = audioAdapter.onCreateViewHolder(new FrameLayout(context), 1);
        audioAdapter.onBindViewHolder(audioHeader, 0);
        assertEquals(View.GONE, audioHeader.itemView.findViewById(R.id.local_feed_entry).getVisibility());
        activity.finish();
    }
}
