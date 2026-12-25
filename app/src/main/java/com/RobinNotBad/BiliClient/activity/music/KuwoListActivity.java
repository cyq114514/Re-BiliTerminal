package com.RobinNotBad.BiliClient.activity.music;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.adapter.KuwoListAdapter;
import com.RobinNotBad.BiliClient.api.KuwoApi;
import com.RobinNotBad.BiliClient.model.KuwoAlbum;
import com.RobinNotBad.BiliClient.model.KuwoArtist;
import com.RobinNotBad.BiliClient.model.KuwoPlaylist;
import com.RobinNotBad.BiliClient.model.KuwoSong;
import com.RobinNotBad.BiliClient.ui.widget.ReSegmentedButton;
import com.RobinNotBad.BiliClient.ui.widget.recycler.CustomLinearManager;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideUtil;
import com.RobinNotBad.BiliClient.util.KuwoDownloadDialogs;
import com.RobinNotBad.BiliClient.util.KuwoFavoriteDialogs;
import com.RobinNotBad.BiliClient.util.KuwoPlayback;
import com.RobinNotBad.BiliClient.util.MsgUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 酷我音乐列表通用页：一套布局/适配器承载 4 种入口。
 *
 * <ul>
 *   <li>{@code search}：关键词搜索结果，页签切换 单曲 / 歌手 / 专辑 / 歌单；</li>
 *   <li>{@code playlist}：歌单详情头部 + 歌曲列表；</li>
 *   <li>{@code album}：专辑详情头部 + 歌曲列表；</li>
 *   <li>{@code artist}：歌手头部 + 歌曲 / 专辑页签。</li>
 * </ul>
 *
 * <p>点歌曲只播选中的这一首（{@link KuwoPlayback#playSingle}，与 au 外链同样的单曲队列）；
 * 头部「播放全部」才把当前已加载列表整表入队。收藏夹内仍整夹入队
 * （{@link KuwoPlayback#play}）。长按歌曲可收藏到收藏夹或下载；点歌手/专辑/歌单进入对应列表页。
 */
public class KuwoListActivity extends BaseActivity {

    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_KEYWORD = "keyword";
    public static final String EXTRA_ID = "id";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_SUBTITLE = "subtitle";
    public static final String EXTRA_COVER = "cover";

    private static final String MODE_SEARCH = "search";
    private static final String MODE_PLAYLIST = "playlist";
    private static final String MODE_ALBUM = "album";
    private static final String MODE_ARTIST = "artist";

    private static final int PAGE_SIZE = 20;
    private static final String[] SEARCH_TABS = {"单曲", "歌手", "专辑", "歌单"};
    private static final String[] ARTIST_TABS = {"歌曲", "专辑"};

    private String mode = "";
    private String keyword = "";
    private String targetId = "";
    private int tab = 0;
    private int page = 0;
    private boolean loading = false;
    private boolean hasMore = true;
    private int loadGeneration = 0;

    private final List<KuwoListAdapter.Row> rows = new ArrayList<>();
    private final List<KuwoSong> loadedSongs = new ArrayList<>();
    private KuwoListAdapter adapter;

    private RecyclerView recyclerView;
    private LinearLayoutManager layoutManager;
    private TextView emptyTip, loadMoreTip, headerTitle, headerMeta, headerPlay;
    private ImageView headerCover;
    private View headerBox;
    private ReSegmentedButton tabs;

    // ==================== 入口 ====================

    public static void startSearch(Context context, String keyword) {
        if (context == null) return;
        Intent intent = new Intent(context, KuwoListActivity.class);
        intent.putExtra(EXTRA_MODE, MODE_SEARCH);
        intent.putExtra(EXTRA_KEYWORD, keyword == null ? "" : keyword);
        context.startActivity(intent);
    }

    public static void startPlaylist(Context context, KuwoPlaylist playlist) {
        if (context == null || playlist == null || playlist.id.isEmpty()) return;
        Intent intent = new Intent(context, KuwoListActivity.class);
        intent.putExtra(EXTRA_MODE, MODE_PLAYLIST);
        intent.putExtra(EXTRA_ID, playlist.id);
        intent.putExtra(EXTRA_TITLE, playlist.name);
        intent.putExtra(EXTRA_COVER, playlist.coverUrl);
        context.startActivity(intent);
    }

    public static void startAlbum(Context context, KuwoAlbum album) {
        if (context == null || album == null || album.id.isEmpty()) return;
        Intent intent = new Intent(context, KuwoListActivity.class);
        intent.putExtra(EXTRA_MODE, MODE_ALBUM);
        intent.putExtra(EXTRA_ID, album.id);
        intent.putExtra(EXTRA_TITLE, album.name);
        intent.putExtra(EXTRA_COVER, album.coverUrl);
        context.startActivity(intent);
    }

    public static void startArtist(Context context, KuwoArtist artist) {
        if (context == null || artist == null || artist.id <= 0) return;
        Intent intent = new Intent(context, KuwoListActivity.class);
        intent.putExtra(EXTRA_MODE, MODE_ARTIST);
        intent.putExtra(EXTRA_ID, String.valueOf(artist.id));
        intent.putExtra(EXTRA_TITLE, artist.name);
        intent.putExtra(EXTRA_SUBTITLE, artistMeta(artist));
        intent.putExtra(EXTRA_COVER, artist.coverUrl);
        context.startActivity(intent);
    }

    // ==================== 生命周期 ====================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_kuwo_list);
        setTopbarExit();

        Intent intent = getIntent();
        mode = intent.getStringExtra(EXTRA_MODE);
        if (mode == null) mode = "";
        keyword = intent.getStringExtra(EXTRA_KEYWORD);
        if (keyword == null) keyword = "";
        targetId = intent.getStringExtra(EXTRA_ID);
        if (targetId == null) targetId = "";

        recyclerView = findViewById(R.id.recyclerView);
        emptyTip = findViewById(R.id.emptyTip);
        loadMoreTip = findViewById(R.id.loadMoreTip);
        headerBox = findViewById(R.id.headerBox);
        headerCover = findViewById(R.id.headerCover);
        headerTitle = findViewById(R.id.headerTitle);
        headerMeta = findViewById(R.id.headerMeta);
        headerPlay = findViewById(R.id.headerPlay);
        tabs = findViewById(R.id.tabs);

        adapter = new KuwoListAdapter(rows, this::onRowClicked, this::onRowLongClicked);
        layoutManager = new CustomLinearManager(this);
        recyclerView.setLayoutManager(layoutManager);
        recyclerView.setAdapter(adapter);
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy <= 0 || loading || !hasMore) return;
                int lastVisible = layoutManager.findLastVisibleItemPosition();
                if (lastVisible >= rows.size() - 3) loadNextPage();
            }
        });

        headerPlay.setOnClickListener(v -> {
            if (!loadedSongs.isEmpty()) KuwoPlayback.play(this, loadedSongs, 0);
        });

        TextView pageName = findViewById(R.id.pageName);
        switch (mode) {
            case MODE_SEARCH:
                pageName.setText(keyword.isEmpty() ? "音乐搜索" : keyword);
                break;
            case MODE_PLAYLIST:
                pageName.setText("歌单");
                bindHeader(intent.getStringExtra(EXTRA_TITLE), "", intent.getStringExtra(EXTRA_COVER));
                break;
            case MODE_ALBUM:
                pageName.setText("专辑");
                bindHeader(intent.getStringExtra(EXTRA_TITLE), "", intent.getStringExtra(EXTRA_COVER));
                break;
            case MODE_ARTIST:
                pageName.setText("歌手");
                bindHeader(intent.getStringExtra(EXTRA_TITLE), intent.getStringExtra(EXTRA_SUBTITLE),
                        intent.getStringExtra(EXTRA_COVER));
                break;
            default:
                MsgUtil.showMsg("未知的音乐页面");
                finish();
                return;
        }

        if (MODE_SEARCH.equals(mode) || MODE_ARTIST.equals(mode)) {
            tabs.setVisibility(View.VISIBLE);
            final String[] labels = MODE_SEARCH.equals(mode) ? SEARCH_TABS : ARTIST_TABS;
            tabs.setItems(labels, 0);
            tabs.setOnSegmentChangedListener((group, index, label) -> {
                if (index == tab) return;
                tab = index;
                resetAndLoad();
            });
        }
        resetAndLoad();
    }

    // ==================== 加载 ====================

    private void resetAndLoad() {
        loadGeneration++;
        loading = false;
        rows.clear();
        loadedSongs.clear();
        adapter.notifyDataSetChanged();
        page = 0;
        hasMore = true;
        hideEmpty();
        loadMoreTip.setVisibility(View.GONE);
        loadNextPage();
    }

    private void loadNextPage() {
        if (loading || !hasMore) return;
        loading = true;
        final int generation = loadGeneration;
        final int requestPage = page + 1;
        final int requestTab = tab;
        loadMoreTip.setText("加载中…");
        loadMoreTip.setVisibility(View.VISIBLE);
        CenterThreadPool.run(() -> {
            try {
                FetchResult result = fetch(requestTab, requestPage);
                runOnUiThread(() -> {
                    if (generation != loadGeneration || isDestroyed() || isFinishing()) return;
                    loading = false;
                    applyResult(result, requestPage == 1);
                });
            } catch (final Exception e) {
                runOnUiThread(() -> {
                    if (generation != loadGeneration || isDestroyed() || isFinishing()) return;
                    loading = false;
                    updateFooter();
                    if (rows.isEmpty()) {
                        showEmpty("加载失败，点此重试", true);
                    }
                    MsgUtil.showMsg("加载失败：" + (e.getMessage() == null ? "网络异常" : e.getMessage()));
                });
            }
        });
    }

    private void applyResult(FetchResult result, boolean firstPage) {
        if (result.playlist != null) bindPlaylist(result.playlist);
        if (result.album != null) bindAlbum(result.album);
        if (firstPage) {
            rows.clear();
            loadedSongs.clear();
        }
        rows.addAll(result.rows);
        loadedSongs.addAll(result.songs);
        page = result.page;
        hasMore = result.hasMore;
        adapter.notifyDataSetChanged();
        if (rows.isEmpty()) {
            showEmpty("啥都木有~", false);
        } else {
            hideEmpty();
        }
        headerPlay.setVisibility(loadedSongs.isEmpty() ? View.GONE : View.VISIBLE);
        updateFooter();
    }

    private void updateFooter() {
        if (loading) {
            loadMoreTip.setText("加载中…");
            loadMoreTip.setVisibility(View.VISIBLE);
        } else if (hasMore && !rows.isEmpty()) {
            loadMoreTip.setText("上滑加载更多");
            loadMoreTip.setVisibility(View.VISIBLE);
        } else {
            loadMoreTip.setVisibility(View.GONE);
        }
    }

    private void showEmpty(String text, boolean retryable) {
        emptyTip.setText(text);
        emptyTip.setVisibility(View.VISIBLE);
        if (retryable) {
            emptyTip.setOnClickListener(v -> resetAndLoad());
            emptyTip.setClickable(true);
        } else {
            emptyTip.setOnClickListener(null);
            emptyTip.setClickable(false);
        }
    }

    private void hideEmpty() {
        emptyTip.setVisibility(View.GONE);
        emptyTip.setOnClickListener(null);
        emptyTip.setClickable(false);
    }

    /** 一次网络取数结果：列表行 + 可用于播放的歌曲 + 头部信息（仅首页返回）。 */
    private static class FetchResult {
        KuwoPlaylist playlist;
        KuwoAlbum album;
        final List<KuwoListAdapter.Row> rows = new ArrayList<>();
        final List<KuwoSong> songs = new ArrayList<>();
        boolean hasMore;
        int page;
    }

    private FetchResult fetch(int requestTab, int requestPage) throws Exception {
        FetchResult out = new FetchResult();
        out.page = requestPage;
        if (MODE_SEARCH.equals(mode)) {
            if (requestTab == 0) {
                KuwoApi.Page<KuwoSong> result = KuwoApi.searchSongs(keyword, requestPage, PAGE_SIZE);
                appendSongs(out, result);
            } else if (requestTab == 1) {
                KuwoApi.Page<KuwoArtist> result = KuwoApi.searchArtists(keyword, requestPage, PAGE_SIZE);
                for (KuwoArtist artist : result.items) out.rows.add(artistRow(artist));
                out.hasMore = result.hasMore;
            } else if (requestTab == 2) {
                KuwoApi.Page<KuwoAlbum> result = KuwoApi.searchAlbums(keyword, requestPage, PAGE_SIZE);
                for (KuwoAlbum album : result.items) out.rows.add(albumRow(album));
                out.hasMore = result.hasMore;
            } else {
                KuwoApi.Page<KuwoPlaylist> result = KuwoApi.searchPlaylists(keyword, requestPage, PAGE_SIZE);
                for (KuwoPlaylist playlist : result.items) out.rows.add(playlistRow(playlist));
                out.hasMore = result.hasMore;
            }
        } else if (MODE_PLAYLIST.equals(mode)) {
            KuwoApi.PlaylistResult result = KuwoApi.fetchPlaylist(targetId, requestPage, PAGE_SIZE);
            if (requestPage == 1) out.playlist = result.playlist;
            appendSongs(out, result.songs);
        } else if (MODE_ALBUM.equals(mode)) {
            KuwoApi.AlbumResult result = KuwoApi.fetchAlbum(targetId, requestPage, PAGE_SIZE);
            if (requestPage == 1) out.album = result.album;
            appendSongs(out, result.songs);
        } else if (MODE_ARTIST.equals(mode)) {
            long artistId = parseId(targetId);
            if (requestTab == 0) {
                KuwoApi.Page<KuwoSong> result = KuwoApi.fetchArtistSongs(artistId, requestPage, PAGE_SIZE);
                appendSongs(out, result);
            } else {
                KuwoApi.Page<KuwoAlbum> result = KuwoApi.fetchArtistAlbums(artistId, requestPage, PAGE_SIZE);
                for (KuwoAlbum album : result.items) out.rows.add(albumRow(album));
                out.hasMore = result.hasMore;
            }
        }
        return out;
    }

    private void appendSongs(FetchResult out, KuwoApi.Page<KuwoSong> result) {
        for (KuwoSong song : result.items) {
            out.rows.add(KuwoListAdapter.songRow(song));
            out.songs.add(song);
        }
        out.hasMore = result.hasMore;
    }

    // ==================== 头部 ====================

    private void bindHeader(String title, String meta, String cover) {
        headerBox.setVisibility(View.VISIBLE);
        headerTitle.setText(title == null || title.isEmpty() ? "加载中…" : title);
        headerMeta.setText(meta == null ? "" : meta);
        if (cover != null && !cover.isEmpty()) {
            GlideUtil.requestRaw(headerCover, cover, R.mipmap.akari);
        } else {
            headerCover.setImageResource(R.mipmap.akari);
        }
        headerPlay.setVisibility(View.GONE);
    }

    private void bindPlaylist(KuwoPlaylist playlist) {
        if (playlist == null) return;
        StringBuilder meta = new StringBuilder();
        if (!playlist.creator.isEmpty()) meta.append(playlist.creator);
        if (playlist.songCount > 0) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(playlist.songCount).append("首");
        }
        if (playlist.playCount > 0) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(formatCount(playlist.playCount)).append("播放");
        }
        bindHeader(playlist.name, meta.toString(), playlist.coverUrl);
    }

    private void bindAlbum(KuwoAlbum album) {
        if (album == null) return;
        StringBuilder meta = new StringBuilder();
        if (!album.artist.isEmpty()) meta.append(album.artist);
        if (!album.publishDate.isEmpty()) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(album.publishDate);
        }
        if (album.songCount > 0) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(album.songCount).append("首");
        }
        bindHeader(album.name, meta.toString(), album.coverUrl);
    }

    // ==================== 行数据 ====================

    private static String artistMeta(KuwoArtist artist) {
        StringBuilder meta = new StringBuilder();
        if (artist.alias != null && !artist.alias.isEmpty()) meta.append(artist.alias);
        if (artist.region != null && !artist.region.isEmpty()) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(artist.region);
        }
        if (artist.songCount > 0) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(artist.songCount).append("首歌曲");
        }
        return meta.toString();
    }

    private static KuwoListAdapter.Row artistRow(KuwoArtist artist) {
        return new KuwoListAdapter.Row(artist.name, artistMeta(artist), artist.coverUrl, "", artist);
    }

    private static KuwoListAdapter.Row albumRow(KuwoAlbum album) {
        StringBuilder subtitle = new StringBuilder();
        if (album.artist != null && !album.artist.isEmpty()) subtitle.append(album.artist);
        if (album.publishDate != null && !album.publishDate.isEmpty()) {
            if (subtitle.length() > 0) subtitle.append(" · ");
            subtitle.append(album.publishDate);
        }
        return new KuwoListAdapter.Row(album.name, subtitle.toString(), album.coverUrl,
                album.songCount > 0 ? album.songCount + "首" : "", album);
    }

    private static KuwoListAdapter.Row playlistRow(KuwoPlaylist playlist) {
        StringBuilder subtitle = new StringBuilder();
        if (playlist.creator != null && !playlist.creator.isEmpty()) subtitle.append(playlist.creator);
        if (playlist.songCount > 0) {
            if (subtitle.length() > 0) subtitle.append(" · ");
            subtitle.append(playlist.songCount).append("首");
        }
        return new KuwoListAdapter.Row(playlist.name, subtitle.toString(), playlist.coverUrl,
                playlist.playCount > 0 ? formatCount(playlist.playCount) + "播放" : "", playlist);
    }

    // ==================== 交互 ====================

    private void onRowClicked(KuwoListAdapter.Row row) {
        if (row == null || row.tag == null) return;
        Object tag = row.tag;
        if (tag instanceof KuwoSong) {
            playSong((KuwoSong) tag);
        } else if (tag instanceof KuwoArtist) {
            startArtist(this, (KuwoArtist) tag);
        } else if (tag instanceof KuwoAlbum) {
            startAlbum(this, (KuwoAlbum) tag);
        } else if (tag instanceof KuwoPlaylist) {
            startPlaylist(this, (KuwoPlaylist) tag);
        }
    }

    /** 点歌曲：只播选中的这一首（与 B 站 au 外链一致的单曲队列），不把整页都进队列。 */
    private void playSong(KuwoSong clicked) {
        if (clicked == null) return;
        KuwoPlayback.playSingle(this, clicked);
    }

    /** 长按歌曲：收藏到收藏夹 / 下载。 */
    private boolean onRowLongClicked(KuwoListAdapter.Row row) {
        if (row == null || !(row.tag instanceof KuwoSong)) return false;
        final KuwoSong song = (KuwoSong) row.tag;
        new AdaptiveDialog.Builder(this)
                .setTitle(song.name)
                .setItems(new String[]{"收藏到收藏夹", "下载"}, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == 0) {
                        KuwoFavoriteDialogs.pickFolderAndAdd(this, song);
                    } else {
                        KuwoDownloadDialogs.chooseDownloadQuality(this, song);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
        return true;
    }

    // ==================== 小工具 ====================

    private static long parseId(String text) {
        if (text == null) return 0;
        try {
            return Long.parseLong(text.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String formatCount(long count) {
        if (count >= 100_000_000L) {
            return String.format(Locale.US, "%.1f亿", count / 100_000_000.0);
        }
        if (count >= 10_000L) {
            return String.format(Locale.US, "%.1f万", count / 10_000.0);
        }
        return String.valueOf(count);
    }
}
