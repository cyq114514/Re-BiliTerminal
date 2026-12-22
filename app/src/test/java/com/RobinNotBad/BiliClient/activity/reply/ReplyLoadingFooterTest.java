package com.RobinNotBad.BiliClient.activity.reply;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.view.View;
import android.widget.TextView;

import androidx.fragment.app.FragmentActivity;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.api.ReplyApi;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class ReplyLoadingFooterTest {
    @Test public void videoRetryKeepsPageAndSpinnerWithoutReservingFooterSpace() {
        try (var host = Robolectric.buildActivity(FragmentActivity.class)) {
            host.get().setTheme(R.style.Theme_BiliClient);
            FragmentActivity activity = host.setup().get();
            ReplyFragment replies = ReplyFragment.newInstance(1L, ReplyApi.REPLY_TYPE_VIDEO, true);
            activity.getSupportFragmentManager().beginTransaction()
                    .add(android.R.id.content, replies).commitNow();
            AtomicInteger requested = new AtomicInteger();
            replies.setOnLoadMoreListener(requested::set);
            TextView tip = replies.requireView().findViewById(R.id.loadMoreTip);

            replies.markLoadFailed(2);
            assertEquals(View.VISIBLE, tip.getVisibility());
            assertTrue(tip.performClick());
            assertEquals(2, requested.get());
            assertTrue(replies.isRefreshing());
            assertEquals(View.GONE, tip.getVisibility());
            assertEquals("", tip.getText().toString());

            replies.setBottom(true);
            replies.setRefreshing(false);
            assertEquals(View.VISIBLE, tip.getVisibility());
            assertEquals(activity.getString(R.string.load_more_no_more), tip.getText().toString());
        }
    }
}
