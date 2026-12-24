package com.RobinNotBad.BiliClient.adapter.favorite;

import static org.junit.Assert.assertEquals;

import com.RobinNotBad.BiliClient.model.FavoriteFolder;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;

/**
 * 收藏夹适配器只读模式回归用例。
 *
 * <p>背景：查看他人公开收藏夹时，适配器必须隐藏「创建收藏夹」入口与「图文收藏夹」入口，
 * 只能保留夹子行；自己的收藏页保留创建、全部收藏、图文入口。
 */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class FavoriteFolderAdapterTest {

    private static final int TYPE_CREATE = 0;
    private static final int TYPE_FOLDER = 1;
    private static final int TYPE_OPUS = 2;
    private static final int TYPE_AGGREGATE = 3;
    private static final int TYPE_SUBSCRIPTIONS = 4;

    @Test
    public void readOnlyAdapterOnlyKeepsFolderRows() {
        FavoriteFolderAdapter adapter = new FavoriteFolderAdapter(null, folders(2), 1L, true);

        assertEquals("只读模式应只有 2 个夹子行", 2, adapter.getItemCount());
        assertEquals("第 0 项应是夹子", TYPE_FOLDER, adapter.getItemViewType(0));
        assertEquals("第 1 项应是夹子", TYPE_FOLDER, adapter.getItemViewType(1));
    }

    @Test
    public void editableAdapterKeepsCreateAggregateAndOpusRows() {
        FavoriteFolderAdapter adapter = new FavoriteFolderAdapter(null, folders(2), 1L, false);

        assertEquals("自建收藏夹前后保留创建、全部收藏和图文入口", 5, adapter.getItemCount());
        assertEquals("第 0 项应是创建入口", TYPE_CREATE, adapter.getItemViewType(0));
        assertEquals("第 1 项应是只读聚合入口", TYPE_AGGREGATE, adapter.getItemViewType(1));
        assertEquals("夹子从第 2 项开始", TYPE_FOLDER, adapter.getItemViewType(2));
        assertEquals("末项应是图文收藏入口", TYPE_OPUS, adapter.getItemViewType(4));
    }

    @Test
    public void emptyAdapterCountsMatchMode() {
        FavoriteFolderAdapter readOnly = new FavoriteFolderAdapter(null, new ArrayList<>(), 1L, true);
        assertEquals("只读空列表不应再有创建/图文入口", 0, readOnly.getItemCount());

        FavoriteFolderAdapter editable = new FavoriteFolderAdapter(null, new ArrayList<>(), 1L, false);
        assertEquals("自己的空收藏页仍保留创建、全部收藏与图文入口", 3, editable.getItemCount());
        assertEquals(TYPE_CREATE, editable.getItemViewType(0));
        assertEquals(TYPE_AGGREGATE, editable.getItemViewType(1));
        assertEquals(TYPE_OPUS, editable.getItemViewType(2));
    }

    @Test
    public void subscriptionsUsesFirstScrollingPositionAndDoesNotReplaceOtherEntries() {
        FavoriteFolderAdapter adapter = new FavoriteFolderAdapter(null, folders(2), 1L, false, () -> {});
        assertEquals(6, adapter.getItemCount());
        assertEquals(TYPE_SUBSCRIPTIONS, adapter.getItemViewType(0));
        assertEquals(TYPE_CREATE, adapter.getItemViewType(1));
        assertEquals(TYPE_AGGREGATE, adapter.getItemViewType(2));
        assertEquals(TYPE_FOLDER, adapter.getItemViewType(3));
        assertEquals(TYPE_FOLDER, adapter.getItemViewType(4));
        assertEquals(TYPE_OPUS, adapter.getItemViewType(5));
    }

    @Test
    public void emptyOwnFoldersKeepSubscriptionAndOtherAccountCannotAdvertiseIt() {
        FavoriteFolderAdapter editable = new FavoriteFolderAdapter(null, new ArrayList<>(), 1L, false, () -> {});
        assertEquals(4, editable.getItemCount());
        assertEquals(TYPE_SUBSCRIPTIONS, editable.getItemViewType(0));
        assertEquals(TYPE_CREATE, editable.getItemViewType(1));
        assertEquals(TYPE_AGGREGATE, editable.getItemViewType(2));
        assertEquals(TYPE_OPUS, editable.getItemViewType(3));

        FavoriteFolderAdapter readOnly = new FavoriteFolderAdapter(null, folders(2), 1L, true, () -> {});
        assertEquals(2, readOnly.getItemCount());
        assertEquals(TYPE_FOLDER, readOnly.getItemViewType(0));
        assertEquals(TYPE_FOLDER, readOnly.getItemViewType(1));

        FavoriteFolderAdapter guest = new FavoriteFolderAdapter(null, folders(2), 0L, false, () -> {});
        assertEquals(4, guest.getItemCount());
        assertEquals(TYPE_CREATE, guest.getItemViewType(0));
        assertEquals(TYPE_FOLDER, guest.getItemViewType(1));
    }

    @Test
    public void firstLoadExposesOnlyOriginalSubscriptionUntilSuccessfulRowsBecomeAvailable() {
        ArrayList<FavoriteFolder> data = folders(2);
        FavoriteFolderAdapter own = new FavoriteFolderAdapter(null, data, 1L, false, () -> {}, false);
        // Even if the list object contains values, an unfinished/failed first load
        // may only advertise what the old fixed subscription action advertised.
        assertEquals(1, own.getItemCount());
        assertEquals(TYPE_SUBSCRIPTIONS, own.getItemViewType(0));
        own.markFoldersLoaded();
        assertEquals(6, own.getItemCount());
        assertEquals(TYPE_SUBSCRIPTIONS, own.getItemViewType(0));
        assertEquals(TYPE_CREATE, own.getItemViewType(1));
        assertEquals(TYPE_AGGREGATE, own.getItemViewType(2));
        assertEquals(TYPE_FOLDER, own.getItemViewType(3));
        assertEquals(TYPE_OPUS, own.getItemViewType(5));
        // Reapplying after a later successful refresh cannot offset the rows again.
        own.markFoldersLoaded();
        assertEquals(6, own.getItemCount());

        FavoriteFolderAdapter guest = new FavoriteFolderAdapter(null, data, 0L, false, null, false);
        assertEquals(0, guest.getItemCount());
        guest.markFoldersLoaded();
        assertEquals(4, guest.getItemCount());
        assertEquals(TYPE_CREATE, guest.getItemViewType(0));

        FavoriteFolderAdapter readOnly = new FavoriteFolderAdapter(null, data, 1L, true, () -> {}, false);
        assertEquals(0, readOnly.getItemCount());
        readOnly.markFoldersLoaded();
        assertEquals(2, readOnly.getItemCount());
        assertEquals(TYPE_FOLDER, readOnly.getItemViewType(0));
    }

    private static ArrayList<FavoriteFolder> folders(int count) {
        ArrayList<FavoriteFolder> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            FavoriteFolder folder = new FavoriteFolder();
            folder.mediaId = i + 1L;
            folder.name = "夹子" + (i + 1);
            list.add(folder);
        }
        return list;
    }
}