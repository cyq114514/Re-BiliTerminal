package com.RobinNotBad.BiliClient.activity.music;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.EditText;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.AudioQueue;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class, qualifiers = "w192dp-h192dp-round-watch-mdpi")
public class MusicHomeActivityTest {
    @Test public void favoriteSurvivesReopenAndTypingDoesNotStartPlayback() {
        Context app = ApplicationProvider.getApplicationContext();
        Context old = BiliTerminal.context;
        SharedPreferences previous = SharedPreferencesUtil.sharedPreferences;
        BiliTerminal.context = app;
        SharedPreferencesUtil.sharedPreferences = app.getSharedPreferences("music_test", 0);
        SharedPreferences saved = app.getSharedPreferences("music_au_favorites", 0);
        saved.edit().clear().commit();
        long generation = AudioQueue.get().generation();
        try {
            try (var controller = Robolectric.buildActivity(MusicHomeActivity.class).setup()) {
                MusicHomeActivity screen = controller.get();
                ((EditText) screen.findViewById(R.id.musicQuery)).setText("AU42");
                longPressFirst(screen);
                assertEquals("音频 au42", saved.getString("42", ""));
            }
            try (var controller = Robolectric.buildActivity(MusicHomeActivity.class).setup()) {
                longPressFirst(controller.get());
                assertFalse(saved.contains("42"));
                assertEquals(generation, AudioQueue.get().generation());
            }
        } finally {
            saved.edit().clear().commit();
            SharedPreferencesUtil.sharedPreferences = previous;
            BiliTerminal.context = old;
        }
    }

    private static void longPressFirst(MusicHomeActivity screen) {
        RecyclerView list = screen.findViewById(R.id.recycler);
        RecyclerView.Adapter adapter = list.getAdapter();
        RecyclerView.ViewHolder holder = adapter.createViewHolder(list, adapter.getItemViewType(0));
        adapter.bindViewHolder(holder, 0);
        assertTrue(holder.itemView.performLongClick());
    }
}
