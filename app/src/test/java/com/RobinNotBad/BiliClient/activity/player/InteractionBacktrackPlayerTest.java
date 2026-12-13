package com.RobinNotBad.BiliClient.activity.player;

import android.os.Looper;
import android.view.View;
import android.widget.GridLayout;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.api.PlayerApi;
import com.RobinNotBad.BiliClient.model.PlayerData;
import com.RobinNotBad.BiliClient.model.InteractionVideoData;
import com.RobinNotBad.BiliClient.model.InteractionVideoData.InteractionChoice;
import com.RobinNotBad.BiliClient.model.InteractionVideoData.InteractionHiddenVar;
import com.RobinNotBad.BiliClient.model.InteractionVideoData.InteractionQuestion;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.util.ReflectionHelpers;

import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.Collections;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** 点真实「更多」入口，走同片段的状态与选项 UI；该测试不拉流、不加载 Ijk native。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class InteractionBacktrackPlayerTest {
    @Test
    public void sameClipReopensPreviousQuestionAndReevaluatesConditions() {
        assertBacktrackInLayout(R.layout.activity_player, false);
    }

    @Test
    public void legacyMoreEntryAlsoReopensThePreviousQuestion() {
        assertBacktrackInLayout(R.layout.activity_player_legacy, false);
    }

    @Test
    @Config(shadows = UnavailableMedia.class, instrumentedPackages = "com.RobinNotBad.BiliClient.api")
    public void crossClipFetchFailureKeepsTheCurrentNodeAndAllowsRetry() {
        UnavailableMedia.requested = null;
        assertBacktrackInLayout(R.layout.activity_player, true);
        PlayerData request = UnavailableMedia.requested;
        assertNotNull("应命中模拟的跨片段取流失败", request);
        assertEquals(11L, request.cid);
        assertEquals(80, request.requestedQn);
        assertEquals(80, request.qn);
        assertEquals(0, request.actualQn);
    }

    @Test
    public void recoverySnapshotKeepsTheOriginalQualityAndAddress() {
        PlayerActivity player = Robolectric.buildActivity(PlayerActivity.class).get();
        ReflectionHelpers.setField(player, "cid", 10L);
        ReflectionHelpers.setField(player, "requestedQuality", 80);
        ReflectionHelpers.setField(player, "actualQuality", 64);
        ReflectionHelpers.setField(player, "currentQuality", 64);
        ReflectionHelpers.setField(player, "video_url", "https://example.org/old.mp4");
        Object snapshot = ReflectionHelpers.callInstanceMethod(player, "snapshotInteractionOrigin");
        PlayerData original = ReflectionHelpers.getField(snapshot, "media");
        assertEquals(10L, original.cid);
        assertEquals(80, original.requestedQn);
        assertEquals(64, original.actualQn);
        assertEquals(64, original.qn);
        assertEquals("https://example.org/old.mp4", original.videoUrl);
    }

    @Implements(value = PlayerApi.class, isInAndroidSdk = false)
    public static class UnavailableMedia {
        static volatile PlayerData requested;

        @Implementation
        protected static void getOnlineVideo(PlayerData data) throws IOException {
            requested = data;
            throw new IOException("simulated offline response");
        }
    }

    private void assertBacktrackInLayout(int layout, boolean crossClip) {
        SharedPreferencesUtil.getSharedPreferences().edit().putBoolean("player_interaction_portrait", false).commit();
        PlayerActivity player = Robolectric.buildActivity(PlayerActivity.class).get();
        player.setContentView(layout);
        View entry = player.findViewById(R.id.interaction_backtrack_btn);
        InteractionVideoData before = new InteractionVideoData();
        before.edgeId = 2;
        InteractionHiddenVar keys = new InteractionHiddenVar();
        keys.idV2 = "keys";
        before.hiddenVars = Collections.singletonList(keys);
        InteractionChoice locked = new InteractionChoice();
        locked.option = "打开门";
        locked.condition = "keys > 0";
        InteractionChoice retry = new InteractionChoice();
        retry.option = "找钥匙";
        InteractionQuestion question = new InteractionQuestion();
        question.type = 1;
        question.choices = Arrays.asList(locked, retry);
        InteractionBacktrack state = ReflectionHelpers.getField(player, "interactionBacktrack");
        InteractionBacktrack.Checkpoint saved = InteractionBacktrack.capture(1, crossClip ? 11 : 10, 3, 3500, before, question);
        keys.value = 1;
        InteractionVideoData after = new InteractionVideoData();
        after.edgeId = 3;
        after.hiddenVars = Collections.singletonList(keys);
        state.record(saved, after);
        ReflectionHelpers.setField(player, "aid", 1L);
        ReflectionHelpers.setField(player, "cid", 10L);
        ReflectionHelpers.setField(player, "requestedQuality", 80);
        ReflectionHelpers.setField(player, "actualQuality", 64);
        ReflectionHelpers.setField(player, "currentQuality", 64);
        ReflectionHelpers.setField(player, "interactionGraphVersion", 3L);
        ReflectionHelpers.setField(player, "isPrepared", true);
        ReflectionHelpers.setField(player, "interactionData", after);
        ReflectionHelpers.setField(player, "currentEdgeId", 3L);
        ReflectionHelpers.setField(player, "interactionBacktrackButton", entry);
        entry.setOnClickListener(v -> ReflectionHelpers.callInstanceMethod(player, "rewindInteractionChoice"));

        after.noBacktracking = 1;
        ReflectionHelpers.callInstanceMethod(player, "updateInteractionBacktrackVisibility");
        assertEquals(View.GONE, entry.getVisibility());
        after.noBacktracking = 0;
        ReflectionHelpers.callInstanceMethod(player, "updateInteractionBacktrackVisibility");
        assertEquals(View.VISIBLE, entry.getVisibility());
        assertTrue(entry.performClick());
        if (crossClip) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
            while (entry.getVisibility() != View.VISIBLE && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle();
                java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
            }
            assertSame(after, ReflectionHelpers.getField(player, "interactionData"));
            assertEquals(10L, ((Long) ReflectionHelpers.getField(player, "cid")).longValue());
            assertSame(saved, state.available(1, 3, after));
            assertEquals(View.VISIBLE, entry.getVisibility());
            return;
        }
        assertSame(question, ReflectionHelpers.getField(player, "currentQuestion"));
        assertEquals(2L, ((Long) ReflectionHelpers.getField(player, "currentEdgeId")).longValue());
        InteractionVideoData restored = ReflectionHelpers.getField(player, "interactionData");
        assertEquals(0L, restored.hiddenVars.get(0).value);
        GridLayout choices = ReflectionHelpers.getField(player, "interactionChoiceLayout");
        assertEquals(1, choices.getChildCount());
        assertEquals("找钥匙", ((TextView) choices.getChildAt(0)).getText().toString());
        assertEquals(View.GONE, entry.getVisibility());
    }
}
