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