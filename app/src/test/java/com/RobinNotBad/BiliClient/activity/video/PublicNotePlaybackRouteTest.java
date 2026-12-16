package com.RobinNotBad.BiliClient.activity.video;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.api.NoteApi;
import com.RobinNotBad.BiliClient.api.PublicVideoNotesApi;
import com.RobinNotBad.BiliClient.model.Note;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import java.util.Arrays;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class, shadows = {
        PublicNotePlaybackRouteTest.FixtureNotes.class,
        PublicNotePlaybackRouteTest.SynchronousPool.class
})
public class PublicNotePlaybackRouteTest {
    @Test public void validPublicMarkerStartsTheExistingPlayerRouteAtTheSelectedPartAndTime()
            throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        Context previousContext = BiliTerminal.context;
        android.content.SharedPreferences previousPrefs = SharedPreferencesUtil.sharedPreferences;
        BiliTerminal.context = app;
        SharedPreferencesUtil.sharedPreferences =
                app.getSharedPreferences("public-note-route-fixture", Context.MODE_PRIVATE);
        try {
            VideoInfo info = new VideoInfo();
            info.aid = 42;
            info.title = "Offline fixture";
            info.cids.addAll(Arrays.asList(10L, 11L));
            info.pagenames.addAll(Arrays.asList("P1", "P2"));
            String content = "[{\"insert\":{\"tag\":{\"cid\":99,\"seconds\":4,\"title\":\"Other part\"}}},"
                    + "{\"insert\":{\"tag\":{\"cid\":11,\"seconds\":12,\"title\":\"P2 marker\"}}}]";
            FixtureNotes.result = NoteApi.parseNoteDetail(new JSONObject()
                    .put("title", "Public fixture").put("content", content)
                    .put("arc", new JSONObject().put("oid", 42)));
            Intent detail = NoteActivity.publicDetail(app, 42, 123, info)
                    .setClass(app, SynchronousNoteActivity.class);
            try (ActivityController<SynchronousNoteActivity> activity =
                         Robolectric.buildActivity(SynchronousNoteActivity.class, detail).setup()) {
                LinearLayout contentViews = activity.get().findViewById(R.id.noteContainer);
                assertEquals(2, contentViews.getChildCount());
                View unknownPart = contentViews.getChildAt(0);
                assertFalse(unknownPart.performClick());
                assertNull(Shadows.shadowOf(app).getNextStartedActivity());

                View validMarker = contentViews.getChildAt(1);
                assertTrue(validMarker.performClick());
                Intent launch = Shadows.shadowOf(app).getNextStartedActivity();
                assertNotNull(launch);
                assertEquals(JumpToPlayerActivity.class.getName(), launch.getComponent().getClassName());
                PlayerData data = launch.getParcelableExtra("data");
                assertNotNull(data);
                assertEquals(42, data.aid);
                assertEquals(11, data.cid);
                assertEquals(1, data.currentPageIndex);
                assertEquals(12000, data.forceProgressMs);
                assertEquals(12000, data.progress);
            }
        } finally {
            FixtureNotes.result = null;
            SharedPreferencesUtil.sharedPreferences = previousPrefs;
            BiliTerminal.context = previousContext;
        }
    }

    /** Makes layout inflation deterministic without substituting its layout or NoteActivity code. */
    public static class SynchronousNoteActivity extends NoteActivity {
        @Override protected void onCreate(Bundle state) {
            setTheme(R.style.Theme_BiliClient);
            super.onCreate(state);
        }
        @Override protected void asyncInflate(int layout, InflateCallBack callback) {
            View root = getLayoutInflater().inflate(layout, null);
            setContentView(root);
            callback.finishInflate(root, layout);
        }
    }

    @Implements(PublicVideoNotesApi.class)
    public static class FixtureNotes {
        static Note result;
        @Implementation public static Note detail(long aid, long cvid) {
            assertEquals(42, aid);
            assertEquals(123, cvid);
            assertNotNull(result);
            return result;
        }
    }

    @Implements(CenterThreadPool.class)
    public static class SynchronousPool {
        @Implementation public static void run(Runnable task) {
            task.run();
        }
    }
}
