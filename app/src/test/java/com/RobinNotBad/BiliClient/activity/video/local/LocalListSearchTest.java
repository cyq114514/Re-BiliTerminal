package com.RobinNotBad.BiliClient.activity.video.local;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.inputmethod.EditorInfo;

import androidx.appcompat.view.ContextThemeWrapper;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.adapter.video.LocalVideoAdapter;
import com.RobinNotBad.BiliClient.model.DownloadSection;
import com.RobinNotBad.BiliClient.model.LocalVideo;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class, qualifiers = "w192dp-h192dp-round-watch-mdpi")
public class LocalListSearchTest {
    @Test public void searchesCacheAndEpisodeWithoutChangingOrderOrObjects() {
        LocalVideo first = cache("中文标题", "课程 Episode 02");
        LocalVideo second = cache("EPISODE 手表", null);
        LocalVideo other = cache("不同内容", null);
        List<LocalVideo> source = Arrays.asList(first, other, second);

        assertEquals(Arrays.asList(first, second), LocalListSearch.cacheResults(source, " EPISODE "));
        assertEquals(Collections.singletonList(first), LocalListSearch.cacheResults(source, "中文"));
        assertEquals(source, LocalListSearch.cacheResults(source, " "));
        assertTrue(LocalListSearch.cacheResults(source, "no match").isEmpty());
    }

    @Test public void downloadResultsPreserveIdentityEvenForSameTitleDifferentEpisode() {
        DownloadSection first = download(1, "手表视频", "分集1");
        DownloadSection second = download(2, "手表视频", "P2");
        List<DownloadSection> source = Arrays.asList(first, second);

        assertEquals(Collections.singletonList(second), LocalListSearch.downloadResults(source, " p2 "));
        assertEquals(source, LocalListSearch.downloadResults(source, "手表"));
        assertEquals(source, LocalListSearch.downloadResults(source, ""));
        assertEquals(1L, source.get(0).id);
        assertEquals(2L, source.get(1).id);
    }

    @Test public void cacheSearchIconOpensDialogAndClearRestoresFullList() {
        searchFromHeader(false);
    }

    @Test
    @Config(qualifiers = "w192dp-h192dp-notround-watch-mdpi")
    public void audioSearchIconDoesNotReplacePlayAll() {
        searchFromHeader(true);
    }

    @Test
    public void blockedCacheShowsReachablePermissionActionsInsteadOfEmptyOrSearchResults() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        ContextThemeWrapper context = new ContextThemeWrapper(activity, R.style.Theme_BiliClient);
        LocalVideoAdapter adapter = new LocalVideoAdapter(context, new ArrayList<>());
        AtomicInteger permissionRequests = new AtomicInteger();
        AtomicInteger settingsLaunches = new AtomicInteger();
        adapter.setStoragePermissionActions(permissionRequests::incrementAndGet, settingsLaunches::incrementAndGet);
        adapter.setOnSearchClickListener(() -> {});
        RecyclerView.ViewHolder header = adapter.onCreateViewHolder(new FrameLayout(context), 1);
        adapter.setListState("保留的搜索词", false, false, true);
        adapter.onBindViewHolder(header, 0);

        assertEquals(View.VISIBLE, header.itemView.findViewById(R.id.cache_storage_permission).getVisibility());
        assertEquals(View.GONE, header.itemView.findViewById(R.id.local_empty).getVisibility());
        assertEquals(View.GONE, header.itemView.findViewById(R.id.local_cache_search).getVisibility());
        assertEquals(View.GONE, header.itemView.findViewById(R.id.local_audio_entry).getVisibility());
        assertEquals(View.VISIBLE, header.itemView.findViewById(R.id.downloadListCard).getVisibility());
        assertTrue(header.itemView.findViewById(R.id.cache_storage_permission_request).performClick());
        assertTrue(header.itemView.findViewById(R.id.cache_storage_permission_settings).performClick());
        assertEquals(1, permissionRequests.get());
        assertEquals(1, settingsLaunches.get());

        adapter.setListState("保留的搜索词", false, true, false);
        adapter.onBindViewHolder(header, 0);
        assertEquals(View.GONE, header.itemView.findViewById(R.id.cache_storage_permission).getVisibility());
        assertEquals(View.GONE, header.itemView.findViewById(R.id.local_empty).getVisibility());

        adapter.setListState("保留的搜索词", false, false, false);
        adapter.onBindViewHolder(header, 0);
        assertEquals(View.VISIBLE, header.itemView.findViewById(R.id.local_cache_search).getVisibility());
        TextView empty = header.itemView.findViewById(R.id.local_empty);
        assertEquals(View.VISIBLE, empty.getVisibility());
        assertEquals(context.getString(R.string.local_list_search_no_results), empty.getText().toString());
        activity.finish();
    }

    private static void searchFromHeader(boolean audioOnly) {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        ContextThemeWrapper context = new ContextThemeWrapper(activity, R.style.Theme_BiliClient);
        ArrayList<LocalVideo> all = new ArrayList<>(Arrays.asList(cache("第一个", "音乐"),
                cache("第二个", "分集")));
        ArrayList<LocalVideo> displayed = new ArrayList<>(all);
        AtomicReference<String> query = new AtomicReference<>("");
        LocalVideoAdapter adapter = new LocalVideoAdapter(context, displayed, audioOnly);
        adapter.setOnSearchClickListener(() -> LocalListSearch.show(context,
                audioOnly ? R.string.local_list_search_audio : R.string.local_list_search_cache,
                query.get(), value -> {
                    query.set(value);
                    displayed.clear();
                    displayed.addAll(LocalListSearch.cacheResults(all, value));
                    adapter.setListState(value, true, false, false);
                }));
        FrameLayout parent = new FrameLayout(context);
        RecyclerView.ViewHolder header = adapter.onCreateViewHolder(parent, 1);
        adapter.onBindViewHolder(header, 0);
        View search = header.itemView.findViewById(audioOnly
                ? R.id.local_audio_search : R.id.local_cache_search);
        assertEquals(View.VISIBLE, search.getVisibility());
        assertEquals(View.VISIBLE, header.itemView.findViewById(R.id.local_audio_entry).getVisibility());
        assertTrue(search.performClick());
        Dialog first = ShadowDialog.getLatestDialog();
        assertNotNull(first);
        FrameLayout container = first.findViewById(R.id.dialog_custom);
        EditText input = (EditText) container.getChildAt(0);
        input.setText(" 分集 ");
        input.onEditorAction(EditorInfo.IME_ACTION_SEARCH);
        assertEquals("分集", query.get());
        assertEquals(2, adapter.getItemCount());
        assertEquals("第二个", displayed.get(0).title);

        assertTrue(search.performClick());
        Dialog second = ShadowDialog.getLatestDialog();
        assertNotNull(second);
        LinearLayout buttons = second.findViewById(R.id.dialog_buttons);
        boolean usedClear = false;
        for (int i = 0; i < buttons.getChildCount(); i++) {
            TextView button = (TextView) buttons.getChildAt(i);
            if (activity.getString(R.string.local_list_search_clear).contentEquals(button.getText()))
                usedClear = button.performClick();
        }
        assertTrue(usedClear);
        assertEquals("", query.get());
        assertEquals(3, adapter.getItemCount());
        activity.finish();
    }

    private static LocalVideo cache(String title, String page) {
        LocalVideo item = new LocalVideo();
        item.title = title;
        if (page != null) item.pageList = new ArrayList<>(Collections.singletonList(page));
        return item;
    }

    private static DownloadSection download(long id, String title, String child) {
        DownloadSection item = new DownloadSection();
        item.id = id;
        item.title = title;
        item.child = child;
        return item;
    }
}
